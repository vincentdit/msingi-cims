package tz.co.msingi.cims.registry.nactvet;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetSubmissionClient;
import tz.co.msingi.cims.integration.settings.IntegrationSettingsService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * NACTVET student registration (FR-REG-07, BR-07): the Registrar sends the year's newly registered students (active, entered
 * this academic year, not yet registered with NACTVET or queried before) as one batch; NACTVET's outcome for each student is
 * fetched and kept, and queried students can be corrected and sent again in a later batch.
 */
@Service
@RequiredArgsConstructor
public class NactvetRegistrationService {

    private final JdbcTemplate jdbc;
    private final NactvetSubmissionClient nactvet;
    private final IntegrationSettingsService settings;
    private final AuditService audit;
    private final NactvetStudentService students;
    private final tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository programmes;
    private final tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter curricula;

    /** {@code leftOut} and {@code answer}: on sending only, the students not sent (and why) and NACTVET's answer. */
    public record Batch(Long id, String academicYear, String batchRef, String status, int students, int registered, int queried,
                        String submittedByName, OffsetDateTime submittedAt, OffsetDateTime checkedAt, List<String> leftOut, String answer) {
    }

    public record Item(Long studentId, String registrationNo, String name, String programmeCode, String status, String reason) {
    }

    public record Overview(Long academicYearId, String academicYear, int waiting, int withoutVerification, List<Batch> batches) {
    }

    private static final String WAITING = """
            from students s join programmes p on p.id = s.programme_id left join applicants a on a.id = s.applicant_id
            where s.status = 'ACTIVE' and s.entry_academic_year_id = ? and (s.nactvet_reg_status is null or s.nactvet_reg_status = 'QUERIED')""";

    @Transactional(readOnly = true)
    public Overview overview(Long academicYearId) {
        Map<String, Object> y = year(academicYearId);
        Long yid = (Long) y.get("id");
        Integer waiting = jdbc.queryForObject("select count(*) " + WAITING, Integer.class, yid);
        Integer noVerif = jdbc.queryForObject("select count(*) " + WAITING + " and s.nactvet_verification_no is null", Integer.class, yid);
        return new Overview(yid, (String) y.get("code"), waiting == null ? 0 : waiting, noVerif == null ? 0 : noVerif, batches());
    }

    /**
     * Registers the waiting students with NACTVET (api/registerstudent, as NOAS sends it): each by its NACTVET verification id, its
     * programme's NACTVET id, the intake (SEPTEMBER or MARCH) and the application year. Students without a verification id, or whose
     * programme has no NACTVET programme id, cannot be registered and are left out and listed. NACTVET takes the request; a student
     * counts as registered once their NACTVET registration number is known (from NACTVET numbers, or given by the Registrar).
     */
    @Transactional
    public Batch submit(Long academicYearId) {
        Map<String, Object> y = year(academicYearId);
        Long yid = (Long) y.get("id");
        String account = students.userAccount();
        if (account == null) {
            throw new BusinessRuleException("NACTVET_USER_ACCOUNT_REQUIRED", "Give the college's user account at NACTVET first (Administration › Integrations › NACTVET registration › NACTVET user account)");
        }
        Map<Long, String> programmeIds = new HashMap<>();
        programmes.findAll().forEach(p -> curricula.nactvetIdOf(p).ifPresent(id -> programmeIds.put(p.getId(), id)));
        List<Long> ids = new java.util.ArrayList<>();
        List<String> leftOut = new java.util.ArrayList<>();
        List<NactvetStudentClient.Registration> list = new java.util.ArrayList<>();
        jdbc.query("""
                select s.id, s.registration_no, s.nactvet_verification_no, p.id, p.code, i.name, i.code, i.start_month, ay.start_date
                """ + WAITING.replace("left join applicants a on a.id = s.applicant_id",
                "left join applicants a on a.id = s.applicant_id left join intakes i on i.id = s.intake_id join academic_years ay on ay.id = s.entry_academic_year_id")
                + " order by s.registration_no", rs -> {
            String verification = rs.getString(3);
            String programmeId = programmeIds.get(rs.getLong(4));
            if (verification == null || verification.isBlank()) {
                leftOut.add(rs.getString(2) + ": no NACTVET admission verification number");
                return;
            }
            if (programmeId == null) {
                leftOut.add(rs.getString(2) + ": " + rs.getString(5) + " has no NACTVET programme ID");
                return;
            }
            String intakeName = ((rs.getString(6) == null ? "" : rs.getString(6)) + " " + (rs.getString(7) == null ? "" : rs.getString(7))).toUpperCase(java.util.Locale.ROOT);
            int month = rs.getObject(8) == null ? 9 : rs.getInt(8);
            String intake = intakeName.contains("MAR") ? "MARCH" : intakeName.contains("SEP") ? "SEPTEMBER" : month >= 7 ? "SEPTEMBER" : "MARCH";
            java.time.LocalDate start = rs.getObject(9, java.time.LocalDate.class);
            int appYear = month > 0 && month < start.getMonthValue() ? start.getYear() + 1 : start.getYear();
            ids.add(rs.getLong(1));
            list.add(new NactvetStudentClient.Registration(verification.trim(), programmeId, intake, String.valueOf(appYear)));
        }, yid);
        if (list.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_SEND", leftOut.isEmpty()
                    ? "Every active student who entered in " + y.get("code") + " is already registered with NACTVET or waiting for its answer."
                    : "None can be registered yet: " + String.join("; ", leftOut));
        }
        NactvetStudentClient.Answer a = students.client().register(account, list);
        if (!a.ok()) throw new BusinessRuleException("NACTVET_REFUSED", "NACTVET did not take the registration (" + a.code() + ": " + a.message() + ")");
        String ref = "REGISTERSTUDENT " + java.time.LocalDateTime.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).withNano(0).toString().replace('T', ' ');
        Long batchId = jdbc.queryForObject("""
                insert into nactvet_registration_batches (tenant_id, academic_year_id, batch_ref, students, submitted_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?) returning id""", Long.class, yid, ref, list.size(), CurrentUser.name());
        for (Long sid : ids) {
            jdbc.update("insert into nactvet_registration_items (tenant_id, batch_id, student_id) values (cims_current_tenant(), ?, ?)", batchId, sid);
            jdbc.update("update students set nactvet_reg_status = 'SUBMITTED' where id = ?", sid);
        }
        audit.record("NACTVET_REGISTRATION_SENT", "NactvetRegistrationBatch", batchId, Map.of("year", y.get("code"), "students", list.size(),
                "leftOut", leftOut.size(), "answer", a.code() + " " + a.message()));
        Batch b = refresh(batchId);
        return new Batch(b.id(), b.academicYear(), b.batchRef(), b.status(), b.students(), b.registered(), b.queried(), b.submittedByName(), b.submittedAt(),
                b.checkedAt(), leftOut, a.message());
    }

    /**
     * NACTVET's outcome so far. A batch sent with registerstudent: a student is registered once their NACTVET registration number is
     * known. An older batch: as NACTVET's batch status says.
     */
    @Transactional
    public Batch refresh(Long batchId) {
        Batch b = batch(batchId);
        if (b.batchRef() != null && b.batchRef().startsWith("REGISTERSTUDENT")) {
            jdbc.update("""
                    update nactvet_registration_items i set status = 'REGISTERED', decided_at = coalesce(decided_at, now())
                    from students s where s.id = i.student_id and i.batch_id = ? and i.status = 'SUBMITTED' and s.nactvet_reg_no is not null""", batchId);
            jdbc.update("""
                    update students s set nactvet_reg_status = 'REGISTERED' from nactvet_registration_items i
                    where i.student_id = s.id and i.batch_id = ? and i.status = 'REGISTERED' and s.nactvet_reg_status = 'SUBMITTED'""", batchId);
            return finish(b, batchId);
        }
        NactvetSubmissionClient.Status st = nactvet.registrationStatus(b.batchRef());
        Map<String, Long> byReg = new HashMap<>();
        jdbc.query("select s.registration_no, s.id, s.nactvet_reg_no from nactvet_registration_items i join students s on s.id = i.student_id where i.batch_id = ?",
                rs -> {
                    byReg.put(rs.getString(1).toUpperCase(), rs.getLong(2));
                    if (rs.getString(3) != null) byReg.put(rs.getString(3).toUpperCase(), rs.getLong(2));
                }, batchId);
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        var progressItems = st.items();
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (NactvetSubmissionClient.ItemStatus i : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            Long sid = i.registrationNo() == null ? null : byReg.get(i.registrationNo().toUpperCase());
            if (sid == null || !List.of("REGISTERED", "QUERIED").contains(i.status())) continue;
            jdbc.update("""
                    update nactvet_registration_items set status = ?, reason = ?, decided_at = coalesce(decided_at, now())
                    where batch_id = ? and student_id = ? and status = 'SUBMITTED'""", i.status(), cut(i.reason()), batchId, sid);
            jdbc.update("update students set nactvet_reg_status = ? where id = ? and nactvet_reg_status = 'SUBMITTED'", i.status(), sid);
            // NACTVET gives its own registration number for a registered student: kept unless the student already has one
            if ("REGISTERED".equals(i.status()) && i.nactvetNumber() != null && !i.nactvetNumber().isBlank()) {
                String n = i.nactvetNumber().trim().toUpperCase(java.util.Locale.ROOT);
                if (n.length() <= 40) {
                    jdbc.update("""
                            update students set nactvet_reg_no = ? where id = ? and nactvet_reg_no is null
                              and not exists (select 1 from students o where upper(o.nactvet_reg_no) = ? and o.id <> ?)""", n, sid, n, sid);
                }
            }
        }
        return finish(b, batchId);
    }

    private Batch finish(Batch b, Long batchId) {
        // registered at NACTVET with a number: NACTVET knows the student by it from now on
        jdbc.update("""
                update students s set nactvet_reg_no_confirmed_at = now() from nactvet_registration_items i
                where i.student_id = s.id and i.batch_id = ? and s.nactvet_reg_status = 'REGISTERED' and s.nactvet_reg_no is not null
                  and s.nactvet_reg_no_confirmed_at is null""", batchId);
        jdbc.update("""
                update nactvet_registration_batches b set checked_at = now(),
                  registered = (select count(*) from nactvet_registration_items i where i.batch_id = b.id and i.status = 'REGISTERED'),
                  queried = (select count(*) from nactvet_registration_items i where i.batch_id = b.id and i.status = 'QUERIED'),
                  status = case when exists (select 1 from nactvet_registration_items i where i.batch_id = b.id and i.status = 'SUBMITTED')
                                then 'SUBMITTED' else 'COMPLETED' end
                where id = ?""", batchId);
        Batch after = batch(batchId);
        if ("COMPLETED".equals(after.status()) && !"COMPLETED".equals(b.status())) {
            audit.record("NACTVET_REGISTRATION_OUTCOMES", "NactvetRegistrationBatch", batchId,
                    Map.of("registered", after.registered(), "queried", after.queried()));
        }
        return after;
    }

    @Transactional(readOnly = true)
    public List<Item> items(Long batchId) {
        batch(batchId);
        return jdbc.query("""
                select s.id, s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname), p.code, i.status, i.reason
                from nactvet_registration_items i join students s on s.id = i.student_id join programmes p on p.id = s.programme_id
                where i.batch_id = ? order by i.status desc, s.registration_no""",
                (rs, n) -> new Item(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)), batchId);
    }

    private List<Batch> batches() {
        return jdbc.query(SELECT + " order by b.submitted_at desc, b.id desc limit 30", (rs, i) -> row(rs));
    }

    private Batch batch(Long id) {
        List<Batch> l = jdbc.query(SELECT + " where b.id = ?", (rs, i) -> row(rs), id);
        if (l.isEmpty()) throw new NotFoundException("NACTVET registration batch", id);
        return l.get(0);
    }

    private static final String SELECT = """
            select b.id, y.code, b.batch_ref, b.status, b.students, b.registered, b.queried, b.submitted_by_name, b.submitted_at, b.checked_at
            from nactvet_registration_batches b join academic_years y on y.id = b.academic_year_id""";

    private static Batch row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Batch(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getString(8),
                rs.getObject(9, OffsetDateTime.class), rs.getObject(10, OffsetDateTime.class), List.of(), null);
    }

    private Map<String, Object> year(Long id) {
        List<Map<String, Object>> l = id != null ? jdbc.queryForList("select id, code from academic_years where id = ?", id)
                : jdbc.queryForList("select id, code from academic_years order by (current_date between start_date and end_date) desc, start_date desc limit 1");
        if (l.isEmpty()) throw new NotFoundException("Academic year", id);
        Map<String, Object> m = new HashMap<>(l.get(0));
        m.put("id", ((Number) m.get("id")).longValue());
        return m;
    }

    private static String cut(String s) {
        return s == null ? null : s.length() <= 300 ? s : s.substring(0, 300);
    }
}
