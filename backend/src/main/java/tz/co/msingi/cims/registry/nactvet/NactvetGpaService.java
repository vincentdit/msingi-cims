package tz.co.msingi.cims.registry.nactvet;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Students' GPAs at NACTVET compared with CIMS's for an academic year (resultdetails, as NOAS reads it): one request per student with a
 * NACTVET registration number and results in the year, in the background. A semester GPA that differs by more than 0.05, or that one
 * side has and the other does not, is listed for the examinations office to look into.
 */
@Slf4j
@Service
public class NactvetGpaService {

    private static final BigDecimal TOLERANCE = new BigDecimal("0.05");

    private final JdbcTemplate jdbc;
    private final NactvetStudentClient nactvet;
    private final AcademicYearRepository years;
    private final AuditService audit;
    private final TransactionTemplate write, read;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nactvet-gpa");
        t.setDaemon(true);
        return t;
    });

    public NactvetGpaService(JdbcTemplate jdbc, NactvetStudentClient nactvet, AcademicYearRepository years, AuditService audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.nactvet = nactvet;
        this.years = years;
        this.audit = audit;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    public record Check(Long id, String academicYear, String status, int students, int checked, int same, int different, int missing, String message,
                        String startedByName, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record Line(Long id, Long studentId, String registrationNo, String nactvetRegNo, String name, String outcome, BigDecimal cimsSem1,
                       BigDecimal cimsSem2, String nactvetSem1, String nactvetSem2, String nactvetOverall, String nactvetClass, String nactvetStatus,
                       String level, String reason) {
    }

    private record Student(long id, String nactvetRegNo, BigDecimal sem1, BigDecimal sem2) {
    }

    public Check start(Long academicYearId) {
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        Long userId = CurrentUser.id().orElse(null);
        String by = CurrentUser.name();
        Object[] made = write.execute(x -> {
            var y = years.findById(academicYearId == null ? -1L : academicYearId).orElseThrow(() -> new NotFoundException("Academic year", academicYearId));
            jdbc.update("update nactvet_gpa_checks set status = 'FAILED', message = 'Stopped when the server restarted', finished_at = now()"
                    + " where status = 'RUNNING' and started_at < now() - interval '3 hours'");
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from nactvet_gpa_checks where status = 'RUNNING')", Boolean.class))) {
                throw new BusinessRuleException("CHECK_RUNNING", "CIMS is already comparing GPAs with NACTVET: wait for it to finish or stop it");
            }
            List<Student> list = jdbc.query("""
                    select s.id, s.nactvet_reg_no,
                           max(r.gpa) filter (where m.semester_no = 1) as sem1, max(r.gpa) filter (where m.semester_no = 2) as sem2
                    from semester_results r join result_sheets h on h.id = r.result_sheet_id join semesters m on m.id = h.semester_id
                    join students s on s.id = r.student_id
                    where m.academic_year_id = ? and s.nactvet_reg_no is not null
                    group by s.id, s.nactvet_reg_no order by s.nactvet_reg_no""", (rs, i) -> new Student(rs.getLong(1), rs.getString(2),
                    rs.getBigDecimal(3), rs.getBigDecimal(4)), y.getId());
            if (list.isEmpty()) {
                throw new BusinessRuleException("NOTHING_TO_CHECK", "No student with a NACTVET registration number has results in " + y.getCode());
            }
            Long id = jdbc.queryForObject("""
                    insert into nactvet_gpa_checks (tenant_id, academic_year_id, academic_year, status, students, started_by_name)
                    values (cims_current_tenant(), ?, ?, 'RUNNING', ?, ?) returning id""", Long.class, y.getId(), y.getCode(), list.size(), by);
            return new Object[]{id, NactvetCurriculumImporter.nactvetYear(y), list};
        });
        Long id = (Long) made[0];
        @SuppressWarnings("unchecked") List<Student> list = (List<Student>) made[2];
        String year = (String) made[1];
        executor.submit(() -> TenantContext.runAs(tenant, () -> run(id, year, list, userId, by)));
        return check(id);
    }

    private void run(Long id, String year, List<Student> list, Long userId, String by) {
        try {
            for (Student s : list) {
                if (!"RUNNING".equals(read.execute(x -> jdbc.queryForObject("select status from nactvet_gpa_checks where id = ?", String.class, id)))) return;
                NactvetStudentClient.Gpa g;
                String outcome;
                List<String> why = new ArrayList<>();
                try {
                    g = nactvet.resultDetails(s.nactvetRegNo(), year);
                } catch (NactvetUnavailableException e) {
                    g = null;
                    why.add(e.getMessage());
                }
                if (g == null) outcome = "FAILED";
                else if (!g.found()) {
                    outcome = "MISSING";
                    why.add("NACTVET has no results for " + year + (g.message() == null ? "" : " (" + g.message() + ")"));
                } else {
                    compare("Semester 1", s.sem1(), g.semesterOneGpa(), why);
                    compare("Semester 2", s.sem2(), g.semesterTwoGpa(), why);
                    outcome = why.isEmpty() ? "SAME" : "DIFFERENT";
                }
                NactvetStudentClient.Gpa gg = g;
                String o = outcome;
                write.executeWithoutResult(x -> {
                    if (!o.equals("SAME")) {
                        jdbc.update("""
                                insert into nactvet_gpa_lines (tenant_id, check_id, student_id, outcome, cims_sem1, cims_sem2, nactvet_sem1, nactvet_sem2,
                                  nactvet_overall, nactvet_class, nactvet_status, level, reason) values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                                id, s.id(), o, s.sem1(), s.sem2(), gg == null ? null : cut(gg.semesterOneGpa(), 10), gg == null ? null : cut(gg.semesterTwoGpa(), 10),
                                gg == null ? null : cut(gg.overallGpa(), 10), gg == null ? null : cut(gg.overallClass(), 60), gg == null ? null : cut(gg.studentStatus(), 40),
                                gg == null ? null : cut(gg.level(), 10), cut(String.join("; ", why), 300));
                    }
                    jdbc.update("""
                            update nactvet_gpa_checks set checked = checked + 1, same = same + ?, different = different + ?, missing = missing + ? where id = ?""",
                            o.equals("SAME") ? 1 : 0, o.equals("DIFFERENT") ? 1 : 0, o.equals("MISSING") || o.equals("FAILED") ? 1 : 0, id);
                });
            }
            write.executeWithoutResult(x -> {
                jdbc.update("update nactvet_gpa_checks set status = 'DONE', finished_at = now() where id = ? and status = 'RUNNING'", id);
                Map<String, Object> c = jdbc.queryForMap("select checked, same, different, missing from nactvet_gpa_checks where id = ?", id);
                audit.recordAs(userId, by, "NACTVET_GPAS_CHECKED", "NactvetGpaCheck", id, Map.of("year", year, "checked", c.get("checked"),
                        "same", c.get("same"), "different", c.get("different"), "missing", c.get("missing")));
            });
        } catch (RuntimeException e) {
            log.warn("NACTVET GPA check {} failed: {}", id, e.getMessage());
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            write.executeWithoutResult(x -> jdbc.update("update nactvet_gpa_checks set status = 'FAILED', message = ?, finished_at = now() where id = ? and status = 'RUNNING'",
                    cut(m, 1000), id));
        }
    }

    /** One semester: the same when both have a GPA within 0.05 of each other, or neither has one. */
    static void compare(String which, BigDecimal cims, String nactvetText, List<String> why) {
        BigDecimal n = number(nactvetText);
        if (cims == null && n == null) return;
        if (cims == null) why.add(which + ": NACTVET has " + n.stripTrailingZeros().toPlainString() + ", CIMS has no GPA");
        else if (n == null) why.add(which + ": CIMS has " + cims.stripTrailingZeros().toPlainString() + ", NACTVET has no GPA yet");
        else if (cims.subtract(n).abs().compareTo(TOLERANCE) > 0) {
            why.add(which + ": CIMS " + cims.setScale(2, RoundingMode.HALF_UP).toPlainString() + ", NACTVET " + n.setScale(2, RoundingMode.HALF_UP).toPlainString());
        }
    }

    private static BigDecimal number(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return new BigDecimal(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public Check latest() {
        Long id = read.execute(x -> jdbc.queryForList("select id from nactvet_gpa_checks order by started_at desc, id desc limit 1", Long.class)
                .stream().findFirst().orElse(null));
        return id == null ? null : check(id);
    }

    public Check check(Long id) {
        return read.execute(x -> jdbc.query("select * from nactvet_gpa_checks where id = ?", rs -> {
            if (!rs.next()) throw new NotFoundException("GPA check", id);
            return new Check(rs.getLong("id"), rs.getString("academic_year"), rs.getString("status"), rs.getInt("students"), rs.getInt("checked"),
                    rs.getInt("same"), rs.getInt("different"), rs.getInt("missing"), rs.getString("message"), rs.getString("started_by_name"),
                    rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class));
        }, id));
    }

    public List<Line> lines(Long id) {
        return read.execute(x -> jdbc.query("""
                select l.*, s.registration_no, s.nactvet_reg_no, concat_ws(' ', s.first_name, s.middle_name, s.surname) as name
                from nactvet_gpa_lines l join students s on s.id = l.student_id where l.check_id = ?
                order by case l.outcome when 'DIFFERENT' then 0 when 'MISSING' then 1 else 2 end, s.registration_no""", (rs, i) -> new Line(rs.getLong("id"),
                rs.getLong("student_id"), rs.getString("registration_no"), rs.getString("nactvet_reg_no"), rs.getString("name"), rs.getString("outcome"),
                rs.getBigDecimal("cims_sem1"), rs.getBigDecimal("cims_sem2"), rs.getString("nactvet_sem1"), rs.getString("nactvet_sem2"),
                rs.getString("nactvet_overall"), rs.getString("nactvet_class"), rs.getString("nactvet_status"), rs.getString("level"), rs.getString("reason")), id));
    }

    public Check stop(Long id) {
        write.executeWithoutResult(x -> jdbc.update("update nactvet_gpa_checks set status = 'STOPPED', message = 'Stopped by ' || ?, finished_at = now() where id = ? and status = 'RUNNING'",
                CurrentUser.name(), id));
        return check(id);
    }

    private static String cut(String s, int n) {
        return s == null ? null : s.length() <= n ? s : s.substring(0, n);
    }
}
