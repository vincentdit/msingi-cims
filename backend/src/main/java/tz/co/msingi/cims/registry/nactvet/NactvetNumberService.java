package tz.co.msingi.cims.registry.nactvet;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient.Enrolled;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Students' NACTVET registration numbers from NACTVET's list of the institution's enrolled students (FR-REG-07,
 * {@code enrollement-by-institution}, page by page for an academic year and intake, asked with the institution's NACTVET id). The
 * reading runs on the server in the background. NACTVET gives names, date of birth and programme, no Form Four index number: a
 * student whose first name, surname and date of birth are the same as one CIMS student's (the programme settling students with the
 * same names) gets the number when they have none; a weaker match (a date of birth missing on one side, or different middle names)
 * is suggested for the Registrar to accept; a different number already in CIMS is reported, never overwritten.
 */
@Slf4j
@Service
public class NactvetNumberService {

    public static final int PAGE_SIZE = 100;
    /** A scan still RUNNING after this long is taken to have died with the server. */
    private static final long STALE_HOURS = 3;

    private final JdbcTemplate jdbc;
    private final NactvetEnrolmentClient nactvet;
    private final AcademicYearRepository years;
    private final AuditService audit;
    private final tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository programmes;
    private final NactvetCurriculumImporter curricula;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nactvet-numbers");
        t.setDaemon(true);
        return t;
    });

    public NactvetNumberService(JdbcTemplate jdbc, NactvetEnrolmentClient nactvet, AcademicYearRepository years, AuditService audit,
                                tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository programmes, NactvetCurriculumImporter curricula,
                                PlatformTransactionManager txm) {
        this.programmes = programmes;
        this.curricula = curricula;
        this.jdbc = jdbc;
        this.nactvet = nactvet;
        this.years = years;
        this.audit = audit;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    private volatile int pageSize = PAGE_SIZE;

    /** Tests read NACTVET's list in small pages to go through the paging. */
    void pageSize(int size) {
        this.pageSize = size;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    public enum Outcome { FILLED, SUGGESTED, DIFFERENT, TAKEN, NOT_IN_CIMS }

    public record Scan(Long id, String academicYear, String intake, String status, String institutionRef, Boolean filteredByNactvet, int pageNumber,
                       Integer totalPages, Long totalRecords, int read, int ours, int filled, int same, String message, String startedByName,
                       OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    /** {@code accepted}: a suggestion the Registrar has since accepted (the student now has this number). */
    public record Line(Long id, Outcome outcome, String nactvetRegNo, String nactvetName, String programme, String level, Long studentId,
                       String registrationNo, String name, String currentNactvetRegNo, String reason, boolean accepted) {
    }

    private record Institution(Set<String> refs, String id, String code) {
        boolean has(String ref) {
            return ref != null && refs.contains(ref.trim().toUpperCase(Locale.ROOT));
        }
    }

    private record Ours(long id, String regNo, String first, String middle, String surname, LocalDate dob, String index, Integer indexYear,
                        String nactvetProgrammeId) {
    }

    // ------------------------------------------------------------------ starting, following and stopping a scan

    /** Starts reading NACTVET's enrolled students for the academic year and intake in the background. */
    public Scan start(Long academicYearId, String intakeIn) {
        String intake = intakeIn == null ? "SEPT" : intakeIn.trim().toUpperCase(Locale.ROOT);
        if (!intake.equals("SEPT") && !intake.equals("MARCH")) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        Long userId = CurrentUser.id().orElse(null);
        String by = CurrentUser.name();
        Object[] made = tx(write, x -> {
            String year = NactvetCurriculumImporter.nactvetYear(years.findById(academicYearId == null ? -1L : academicYearId)
                    .orElseThrow(() -> new NotFoundException("Academic year", academicYearId)));
            jdbc.update("""
                    update nactvet_number_scans set status = 'FAILED', message = 'Stopped when the server restarted', finished_at = now()
                    where status = 'RUNNING' and started_at < now() - make_interval(hours => ?)""", (int) STALE_HOURS);
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from nactvet_number_scans where status = 'RUNNING')", Boolean.class))) {
                throw new BusinessRuleException("SCAN_RUNNING", "CIMS is already reading NACTVET's list: wait for it to finish or stop it");
            }
            Institution inst = institution();
            if (inst.id() == null) {
                throw new BusinessRuleException("NOT_LINKED_TO_NACTVET", "This college is not linked to its NACTVET institution record, so CIMS cannot ask"
                        + " NACTVET for its students. Msingi links it in the console: Institutions › this college › Programmes from NACTVET.");
            }
            Long id = jdbc.queryForObject("""
                    insert into nactvet_number_scans (tenant_id, academic_year, intake, status, institution_ref, started_by_name)
                    values (cims_current_tenant(), ?, ?, 'RUNNING', ?, ?) returning id""", Long.class, year, intake, inst.id(), by);
            return new Object[]{id, year, inst};
        });
        Long scanId = (Long) made[0];
        String year = (String) made[1];
        Institution inst = (Institution) made[2];
        executor.submit(() -> TenantContext.runAs(tenant, () -> run(scanId, year, intake, inst, userId, by)));
        return scan(scanId);
    }

    /** The latest scan, or null when there has been none. */
    public Scan latest() {
        Long id = tx(read, x -> jdbc.queryForList("select id from nactvet_number_scans order by started_at desc, id desc limit 1", Long.class)
                .stream().findFirst().orElse(null));
        return id == null ? null : scan(id);
    }

    public Scan scan(Long id) {
        return tx(read, x -> jdbc.query("select * from nactvet_number_scans where id = ?", rs -> {
            if (!rs.next()) throw new NotFoundException("NACTVET number scan", id);
            return new Scan(rs.getLong("id"), rs.getString("academic_year"), rs.getString("intake"), rs.getString("status"), rs.getString("institution_ref"),
                    (Boolean) rs.getObject("filtered_by_nactvet"), rs.getInt("page_number"), (Integer) rs.getObject("total_pages"),
                    (Long) rs.getObject("total_records"), rs.getInt("read_count"), rs.getInt("ours_count"), rs.getInt("filled"), rs.getInt("same"),
                    rs.getString("message"), rs.getString("started_by_name"), time(rs.getTimestamp("started_at")), time(rs.getTimestamp("finished_at")));
        }, id));
    }

    public List<Line> lines(Long scanId) {
        return tx(read, x -> jdbc.query("""
                select l.*, s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname) as name, s.nactvet_reg_no as now_reg_no
                from nactvet_number_lines l left join students s on s.id = l.student_id where l.scan_id = ?
                order by case l.outcome when 'SUGGESTED' then 0 when 'DIFFERENT' then 1 when 'TAKEN' then 2 when 'NOT_IN_CIMS' then 3 else 4 end, l.id""",
                (rs, i) -> {
                    String now = rs.getString("now_reg_no");
                    Outcome o = Outcome.valueOf(rs.getString("outcome"));
                    return new Line(rs.getLong("id"), o, rs.getString("nactvet_reg_no"), rs.getString("nactvet_name"), rs.getString("programme"),
                            rs.getString("level"), (Long) rs.getObject("student_id", Long.class), rs.getString("registration_no"), rs.getString("name"),
                            o == Outcome.FILLED ? rs.getString("current_nactvet_reg_no") : now, rs.getString("reason"),
                            o == Outcome.SUGGESTED && rs.getString("nactvet_reg_no").equalsIgnoreCase(now == null ? "" : now));
                }, scanId));
    }

    public Scan stop(Long scanId) {
        tx(write, x -> jdbc.update("update nactvet_number_scans set status = 'STOPPED', message = 'Stopped by ' || ?, finished_at = now() where id = ? and status = 'RUNNING'",
                CurrentUser.name(), scanId));
        return scan(scanId);
    }

    // ------------------------------------------------------------------ the scan

    private void run(Long scanId, String year, String intake, Institution inst, Long userId, String by) {
        try {
            Map<String, List<Ours>> byIndex = new HashMap<>();
            Map<String, Long> byNumber = new HashMap<>();
            List<Ours> everyone = new ArrayList<>();
            tx(read, x -> {
                Map<Long, String> programmeIds = new HashMap<>();
                programmes.findAll().forEach(p -> curricula.nactvetIdOf(p).ifPresent(id -> programmeIds.put(p.getId(), id.toLowerCase(Locale.ROOT))));
                jdbc.query("""
                        select s.id, s.registration_no, s.first_name, s.middle_name, s.surname, s.date_of_birth, s.nactvet_reg_no,
                               a.necta_index_number, a.necta_exam_year, s.programme_id
                        from students s left join applicants a on a.id = s.applicant_id""", rs -> {
                    Ours o = new Ours(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class),
                            rs.getString(8), (Integer) rs.getObject(9, Integer.class), programmeIds.get(rs.getLong(10)));
                    if (o.index() != null) byIndex.computeIfAbsent(o.index().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(o);
                    if (rs.getString(7) != null) byNumber.put(rs.getString(7).toUpperCase(Locale.ROOT), o.id());
                    everyone.add(o);
                });
                return null;
            });
            Set<String> seen = new HashSet<>();
            int page = 1;
            while (true) {
                if (!"RUNNING".equals(tx(read, x -> jdbc.queryForObject("select status from nactvet_number_scans where id = ?", String.class, scanId)))) return;
                NactvetEnrolmentClient.Page p = nactvet.enrolled(inst.id(), year, intake, page, pageSize);
                int pageNo = page;
                boolean last = p.students().isEmpty() || page >= p.totalPages();
                tx(write, x -> {
                    match(scanId, pageNo, p, inst, byIndex, byNumber, everyone, seen, year, intake, userId, by);
                    return null;
                });
                if (last) break;
                page++;
            }
            tx(write, x -> {
                jdbc.update("""
                        update nactvet_number_scans set status = 'DONE', finished_at = now(),
                          message = coalesce(message, case when ours_count = 0 then 'NACTVET listed none of this college''s students for this year and intake' end)
                        where id = ? and status = 'RUNNING'""", scanId);
                Map<String, Object> s = jdbc.queryForMap("select read_count, ours_count, filled from nactvet_number_scans where id = ?", scanId);
                audit.recordAs(userId, by, "NACTVET_NUMBERS_SCANNED", "NactvetNumberScan", scanId, Map.of("academicYear", year, "intake", intake,
                        "read", s.get("read_count"), "ours", s.get("ours_count"), "filled", s.get("filled")));
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("NACTVET number scan {} failed: {}", scanId, e.getMessage());
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            tx(write, x -> jdbc.update("update nactvet_number_scans set status = 'FAILED', message = ?, finished_at = now() where id = ? and status = 'RUNNING'",
                    m.length() > 1000 ? m.substring(0, 1000) : m, scanId));
        }
    }

    private void match(Long scanId, int pageNo, NactvetEnrolmentClient.Page p, Institution inst, Map<String, List<Ours>> byIndex,
                       Map<String, Long> byNumber, List<Ours> everyone, Set<String> seen, String year, String intake, Long userId, String by) {
        int ours = 0, filled = 0, same = 0, rowsOfOthers = 0;
        for (Enrolled e : p.students()) {
            boolean ourInstitution = inst.has(e.institutionId());
            if (e.institutionId() != null && !ourInstitution) rowsOfOthers++;
            Ours match = byIndex(e, byIndex);
            if (!ourInstitution && match == null) continue;              // another institution's student
            String number = e.registrationNumber().toUpperCase(Locale.ROOT);
            if (!seen.add(number)) continue;
            ours++;
            String nName = String.join(" ", Stream.of(e.firstName(), e.middleName(), e.surname()).filter(Objects::nonNull).toList());
            Long holder = byNumber.get(number);
            String why = "Same Form Four index number";
            boolean sure = match != null;
            if (match == null && holder == null) {
                // NACTVET gives no index number here: names and date of birth, the programme settling students with the same names
                List<Ours> named = everyone.stream().filter(o -> sameName(o, e)).toList();
                if (named.size() > 1 && e.programmeId() != null) {
                    List<Ours> inProgramme = named.stream().filter(o -> e.programmeId().equalsIgnoreCase(o.nactvetProgrammeId() == null ? "" : o.nactvetProgrammeId())).toList();
                    if (!inProgramme.isEmpty()) named = inProgramme;
                }
                if (named.size() == 1) {
                    match = named.get(0);
                    boolean dob = match.dob() != null && e.dateOfBirth() != null;
                    sure = dob && middleAgrees(match, e);
                    why = !dob ? "Same names; no date of birth " + (match.dob() == null ? "in CIMS" : "from NACTVET") + " to confirm"
                            : !middleAgrees(match, e) ? "Same first name, surname and date of birth; middle names differ"
                            : "Same names and date of birth";
                } else {
                    line(scanId, Outcome.NOT_IN_CIMS, number, nName, e, null, null, named.isEmpty()
                            ? "No student in CIMS with these names and date of birth" : named.size() + " students in CIMS have these names");
                    continue;
                }
            }
            if (match == null) {           // the number is already a CIMS student's
                same++;
                continue;
            }
            String current = jdbc.queryForObject("select nactvet_reg_no from students where id = ?", String.class, match.id());
            if (number.equalsIgnoreCase(current == null ? "" : current)) {
                same++;
            } else if (current != null && !sure) {
                line(scanId, Outcome.NOT_IN_CIMS, number, nName, e, null, null, "The CIMS student with these names (" + match.regNo() + ") already has "
                        + current + "; not confirmed by date of birth");
            } else if (current != null) {
                line(scanId, Outcome.DIFFERENT, number, nName, e, match.id(), current, "CIMS has " + current + "; NACTVET lists " + number + " (" + why.toLowerCase(Locale.ROOT) + ")");
            } else if (holder != null && holder != match.id()) {
                line(scanId, Outcome.TAKEN, number, nName, e, match.id(), null, number + " is already the NACTVET number of another student in CIMS");
            } else if (!sure) {
                line(scanId, Outcome.SUGGESTED, number, nName, e, match.id(), null, why);
            } else {
                long sid = match.id();
                jdbc.update("update students set nactvet_reg_no = ?, updated_at = now() where id = ? and nactvet_reg_no is null", number, sid);
                audit.recordAs(userId, by, "STUDENT_NACTVET_NUMBER_SET", "Student", sid, Map.of("to", number, "from",
                        "NACTVET enrolment " + year + " " + intake));
                byNumber.put(number, sid);
                filled++;
                line(scanId, Outcome.FILLED, number, nName, e, sid, number, why);
            }
        }
        Boolean filtered = pageNo == 1 && !p.students().isEmpty() ? rowsOfOthers == 0 : null;
        jdbc.update("""
                update nactvet_number_scans set page_number = ?, total_pages = ?, total_records = ?, read_count = read_count + ?, ours_count = ours_count + ?,
                  filled = filled + ?, same = same + ?, filtered_by_nactvet = coalesce(?, filtered_by_nactvet), message = coalesce(?, message)
                where id = ?""", pageNo, p.totalPages(), p.totalRecords(), p.students().size(), ours, filled, same, filtered,
                p.students().isEmpty() ? p.message() : null, scanId);
    }

    private void line(Long scanId, Outcome outcome, String number, String nName, Enrolled e, Long studentId, String current, String reason) {
        jdbc.update("""
                insert into nactvet_number_lines (tenant_id, scan_id, outcome, nactvet_reg_no, nactvet_name, programme, level, student_id,
                  current_nactvet_reg_no, reason) values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?)""", scanId, outcome.name(), cut(number, 40),
                cut(nName, 200), cut(e.programmeName(), 200), cut(e.level(), 10), studentId, current, cut(reason, 300));
    }

    // ------------------------------------------------------------------ helpers

    /** This institution as NACTVET knows it, from its link to NACTVET's catalogue (Msingi console › Institutions). */
    private Institution institution() {
        List<Map<String, Object>> rows = jdbc.queryForList("select nactvet_id, code, nactvet_key from nactvet_institutions where tenant_id = cims_current_tenant()");
        Set<String> refs = new HashSet<>();
        String id = null, code = null;
        for (Map<String, Object> r : rows) {
            for (String k : List.of("nactvet_id", "code", "nactvet_key")) {
                Object v = r.get(k);
                if (v != null && !v.toString().isBlank()) refs.add(v.toString().trim().toUpperCase(Locale.ROOT));
            }
            if (r.get("nactvet_id") != null) id = r.get("nactvet_id").toString().trim();
            if (r.get("code") != null) code = r.get("code").toString().trim();
        }
        return new Institution(refs, id, code);
    }

    private static final Pattern INDEX = Pattern.compile("^([SP]\\d{4}/\\d{4})(?:/(\\d{4}))?$");

    /** The CIMS student with this Form Four index number (and year, when NACTVET gives it), as S0101/0023 or S0101/0023/2020. */
    private static Ours byIndex(Enrolled e, Map<String, List<Ours>> byIndex) {
        if (e.indexNumber() == null) return null;
        Matcher m = INDEX.matcher(e.indexNumber().trim().toUpperCase(Locale.ROOT).replace('-', '/').replace('.', '/'));
        if (!m.matches()) return null;
        Integer year = m.group(2) == null ? null : Integer.valueOf(m.group(2));
        List<Ours> same = byIndex.getOrDefault(m.group(1), List.of()).stream()
                .filter(o -> year == null || o.indexYear() == null || o.indexYear().equals(year)).toList();
        return same.size() == 1 ? same.get(0) : null;
    }

    /** Middle names agree when either is missing, one is the other's initial, or they are the same. */
    private static boolean middleAgrees(Ours o, Enrolled e) {
        String a = norm(o.middle()), b = norm(e.middleName());
        return a.isEmpty() || b.isEmpty() || a.equals(b) || (a.length() == 1 && b.startsWith(a)) || (b.length() == 1 && a.startsWith(b));
    }

    private static boolean sameName(Ours o, Enrolled e) {
        if (e.firstName() == null || e.surname() == null) return false;
        if (!norm(o.first()).equals(norm(e.firstName())) || !norm(o.surname()).equals(norm(e.surname()))) return false;
        return o.dob() == null || e.dateOfBirth() == null || o.dob().equals(e.dateOfBirth());
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
    }

    private static String cut(String s, int n) {
        return s == null ? null : s.length() <= n ? s : s.substring(0, n);
    }

    private static OffsetDateTime time(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }

    private static <T> T tx(TransactionTemplate t, TransactionCallback<T> work) {
        return t.execute(work);
    }
}
