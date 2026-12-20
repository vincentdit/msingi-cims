package tz.co.msingi.cims.admission.verification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.Particulars;
import tz.co.msingi.cims.common.Csv;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.BIO_COLUMNS;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.COMPLETE;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.JOINS;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.REGISTERED;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.WAITING;

/**
 * Each college's applicants as NACTVET's verification lists them, with the student verification id (SVID) of each approved one,
 * and their registration at NACTVET (b103, b104).
 * <ul>
 *   <li><b>Pull</b> ({@code verifiedresultsall}, as NOAS): the college's rows of NACTVET's national results for the years and intakes
 *       chosen, linked to its applicants, applications and students.</li>
 *   <li><b>Check at NACTVET</b>: NACTVET gives a registration number only once it registers a student, so who is registered is read
 *       from NACTVET's list of the college's enrolled students for the year and intake, never assumed.</li>
 *   <li><b>Particulars</b>: NACTVET needs the same particulars NOAS checks before registering. What CIMS does not have is completed
 *       by the admissions office, or by the applicant or student in their portal after an SMS asking them to.</li>
 *   <li><b>Register</b>: only the approved and eligible applicants NACTVET has not registered, whose particulars are complete, and
 *       only after a check at NACTVET in the last day: their particulars are sent ({@code updatebiodata}), then the registration
 *       ({@code registerstudent}) by SVID; a check at NACTVET follows to pick up the registration numbers.</li>
 * </ul>
 * The work runs as background jobs ({@link NactvetVerifiedJobs}).
 */
@Slf4j
@Service
public class NactvetVerifiedService {

    public static final List<String> INTAKES = List.of("SEPT", "MARCH");
    /** How many years back a college can pull, besides the current one. */
    public static final int YEARS_BACK = 5;
    /** How recent the check at NACTVET has to be before registering. */
    static final int CHECK_FRESH_HOURS = 24;

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final NactvetVerifiedJobs jobs;
    private final Messaging messaging;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    @org.springframework.beans.factory.annotation.Autowired
    private tz.co.msingi.cims.admission.domain.AdmissionRepositories.AdmissionWindowRepository windows;   // b274

    public NactvetVerifiedService(JdbcTemplate jdbc, AuditService audit, NactvetVerifiedJobs jobs, Messaging messaging, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.jobs = jobs;
        this.messaging = messaging;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    /** Tests read in small pages to go through the paging. */
    void pageSize(int size) {
        jobs.pageSize(size);
    }

    void byInstitution(boolean on) {
        jobs.byInstitution(on);
    }

    // ------------------------------------------------------------------ views

    public record Options(List<String> years, List<String> intakes, boolean linked, String jobs, String store, String cache, boolean nightly) {
    }

    /**
     * A background job. FEEDBACK: read, this college's, new, changed, linked. ENROLMENT: enrolment rows read, this college's, newly
     * found registered, registered in all. REGISTER: waiting, sent, failed, particulars sent.
     */
    public record Pull(Long id, String kind, String academicYear, String intake, String intakeSent, String status, int nextPage, Integer totalPages,
                       Long totalRecords, int read, int ours, int created, int changed, Integer matched, String message, String institutionsSeen,
                       String archiveKey, String requestedByName, OffsetDateTime requestedAt, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record Summary(String academicYear, String intake, long total, long verified, long queried, long rejected, long pending,
                          long matched, long students, long registered, long missing, long ready, long needDetails, long sent,
                          OffsetDateTime lastPulledAt, OffsetDateTime lastCheckedAt) {
    }

    public record Row(Long id, String academicYear, String intake, String indexNumber, String verificationId, String fullName, String sex,
                      LocalDate dateOfBirth, String programme, Long programmeId, String nactvetProgrammeId, String verificationStatus,
                      String eligibility, String multipleSelection, String remarks, String outcome, Long applicantId, Long applicationId,
                      String applicationRef, Long studentId, String registrationNo, String nactvetRegNo, boolean registeredAtNactvet,
                      String regState, String regAnswer, OffsetDateTime regSentAt, List<String> missing, OffsetDateTime changedAt,
                      String nactvetRegYear, boolean registeredOtherYear) {   // b286: the year NACTVET registered under, and whether it differs
    }

    public record RowPage(List<Row> content, long totalElements, int page, int size) {
    }

    /** {@code registration}: READY, NEEDS_DETAILS, SENT or FAILED (among those not registered yet). */
    public record Filter(String year, String intake, String outcome, String match, Long programmeId, String q, String registration) {
        public Filter(String year, String intake, String outcome, String match, Long programmeId, String q) {
            this(year, intake, outcome, match, programmeId, q, null);
        }
    }

    /** The particulars NACTVET needs for one applicant: what will be sent, what is missing, and who gave them. */
    public record Biodata(Long verifiedId, String fullName, String indexNumber, String verificationId, String programme, String academicYear,
                          String intake, boolean registered, String nactvetRegNo, Particulars particulars, List<String> missing, String givenBy,
                          String givenByName, OffsetDateTime updatedAt, OffsetDateTime sentAt, OffsetDateTime askedAt) {
    }

    /** What the office, applicant or student writes; empty values leave what CIMS has. */
    public record BiodataRequest(LocalDate dateOfBirth, String impairment, String gender, String email, String mobile, String nationality,
                                 String nextOfKinName, String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone,
                                 String nextOfKinRelationship, String nextOfKinRegion) {
    }

    public static final List<String> IMPAIRMENTS = List.of("None", "Cognitive Impairments", "Language Impairments", "Physical Impairments",
            "Sensory Impairments", "Specific Learning Difficulties", "Speech Impairments");

    /** For the menu (b112): approved applicants ready to register at NACTVET, and those NACTVET registered who are not CIMS students yet. */
    public record Waiting(long ready, long notStudents) {
    }

    public Waiting waiting() {
        Map<String, Object> r = jdbc.queryForMap("select count(*) filter (where" + NactvetVerifiedSql.WAITING + " and" + NactvetVerifiedSql.COMPLETE + ") as ready,"
                + " count(*) filter (where v.student_id is null and v.nactvet_reg_no is not null and v.programme_id is not null) as not_students"
                + " from nactvet_verified_applicants v" + NactvetVerifiedSql.JOINS);
        return new Waiting(((Number) r.get("ready")).longValue(), ((Number) r.get("not_students")).longValue());
    }

    public Options options() {
        int now = Year.now().getValue();
        List<String> years = new ArrayList<>();
        for (int y = now; y >= now - YEARS_BACK; y--) years.add(String.valueOf(y));
        return new Options(years, INTAKES, !jobs.refs().isEmpty(), jobs.busMode(), jobs.storeMode(), jobs.cacheMode(), nightlyOn());
    }

    public List<Pull> pulls(int limit) {
        jobs.failStale();
        return read.execute(x -> jdbc.query("select * from nactvet_verified_pulls order by requested_at desc, id desc limit ?",
                (rs, i) -> pull(rs), Math.max(1, Math.min(limit, 100))));
    }

    public List<Summary> summaries() {
        return read.execute(x -> jdbc.query("""
                select v.academic_year, v.intake, count(*) as total,
                       count(*) filter (where v.outcome = 'VERIFIED') as verified,
                       count(*) filter (where v.outcome = 'QUERIED') as queried,
                       count(*) filter (where v.outcome = 'REJECTED') as rejected,
                       count(*) filter (where v.outcome = 'PENDING') as pending,
                       count(*) filter (where v.applicant_id is not null) as matched,
                       count(*) filter (where v.student_id is not null) as students,
                       count(*) filter (where v.outcome = 'VERIFIED' and""" + REGISTERED + """
                       ) as registered,
                       count(*) filter (where v.outcome = 'VERIFIED' and not""" + REGISTERED + """
                       ) as missing,
                       count(*) filter (where""" + WAITING + " and" + COMPLETE + """
                       ) as ready,
                       count(*) filter (where""" + WAITING + " and not" + COMPLETE + """
                       ) as need_details,
                       count(*) filter (where v.outcome = 'VERIFIED' and not""" + REGISTERED + """
                        and v.reg_state = 'SENT') as sent,
                       (select max(p.finished_at) from nactvet_verified_pulls p where p.kind = 'FEEDBACK' and p.academic_year = v.academic_year
                          and p.intake = v.intake and p.status = 'DONE') as last_pulled,
                       (select max(p.finished_at) from nactvet_verified_pulls p where p.kind = 'ENROLMENT' and p.academic_year = v.academic_year
                          and p.intake = v.intake and p.status = 'DONE') as last_checked
                from nactvet_verified_applicants v""" + JOINS + """
                group by v.academic_year, v.intake order by v.academic_year desc, v.intake desc""",
                (rs, i) -> new Summary(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                        rs.getLong(8), rs.getLong(9), rs.getLong(10), rs.getLong(11), rs.getLong(12), rs.getLong(13), rs.getLong(14),
                        time(rs.getTimestamp(15)), time(rs.getTimestamp(16)))));
    }

    private static final String ROW_SELECT = """
            select v.*, coalesce(p.name, np.name) as programme_name, ap.reference_no, s.registration_no, coalesce(v.nactvet_reg_no, s.nactvet_reg_no) as reg_no,
                   """ + REGISTERED + " as registered," + BIO_COLUMNS + """

            from nactvet_verified_applicants v
            left join programmes p on p.id = v.programme_id
            left join lateral (select n.name from nactvet_programmes n where v.nactvet_programme_id <> ''
                               and lower(n.nactvet_programme_id) = lower(v.nactvet_programme_id) limit 1) np on true
            left join applications ap on ap.id = v.application_id""" + JOINS;

    private static final String COUNT_FROM = "select count(*) from nactvet_verified_applicants v" + JOINS;

    public RowPage rows(Filter f, int page, int size) {
        int sz = Math.max(1, Math.min(size, 200));
        int pg = Math.max(0, page);
        List<Object> args = new ArrayList<>();
        String where = where(f, args);
        return read.execute(x -> {
            Long total = jdbc.queryForObject(COUNT_FROM + where, Long.class, args.toArray());
            List<Object> a = new ArrayList<>(args);
            a.add(sz);
            a.add((long) pg * sz);
            List<Row> content = jdbc.query(ROW_SELECT + where + " order by v.academic_year desc, v.intake, v.surname, v.first_name, v.id limit ? offset ?",
                    (rs, i) -> row(rs), a.toArray());
            return new RowPage(content, total == null ? 0 : total, pg, sz);
        });
    }

    public String csv(Filter f) {
        List<Object> args = new ArrayList<>();
        String where = where(f, args);
        StringBuilder out = new StringBuilder("academic_year,intake,index_number,svid,name,sex,date_of_birth,programme,nactvet_programme_id,"
                + "verification_status,eligibility,multiple_selection,outcome,application,registration_no,nactvet_reg_no,registered_at_nactvet,"
                + "registration,missing_particulars,remarks,nactvet_registered_year\n");
        read.execute(x -> {
            jdbc.query(ROW_SELECT + where + " order by v.academic_year desc, v.intake, v.surname, v.first_name, v.id", rs -> {
                Row r = row(rs);
                out.append(String.join(",", Csv.cell(r.academicYear()), Csv.cell(r.intake()), Csv.cell(r.indexNumber()), Csv.cell(r.verificationId()),
                        Csv.cell(r.fullName()), Csv.cell(r.sex()), Csv.cell(r.dateOfBirth() == null ? null : r.dateOfBirth().toString()),
                        Csv.cell(r.programme()), Csv.cell(r.nactvetProgrammeId()), Csv.cell(r.verificationStatus()), Csv.cell(r.eligibility()),
                        Csv.cell(r.multipleSelection()), Csv.cell(r.outcome()), Csv.cell(r.applicationRef()), Csv.cell(r.registrationNo()),
                        Csv.cell(r.nactvetRegNo()), r.registeredAtNactvet() ? "yes" : "no", Csv.cell(r.regState()),
                        Csv.cell(String.join("; ", r.missing())), Csv.cell(r.remarks()), Csv.cell(r.nactvetRegYear()))).append('\n');
            }, args.toArray());
            return null;
        });
        return out.toString();
    }

    private static String where(Filter f, List<Object> args) {
        StringBuilder w = new StringBuilder(" where true");
        if (f == null) return w.toString();
        if (notBlank(f.year())) {
            w.append(" and v.academic_year = ?");
            args.add(f.year().trim());
        }
        if (notBlank(f.intake())) {
            w.append(" and v.intake = ?");
            args.add(f.intake().trim().toUpperCase(Locale.ROOT));
        }
        if (notBlank(f.outcome())) {
            String o = f.outcome().trim().toUpperCase(Locale.ROOT);
            switch (o) {
                case "MISSING" -> w.append(" and v.outcome = 'VERIFIED' and not").append(REGISTERED);
                case "REGISTERED" -> w.append(" and v.outcome = 'VERIFIED' and").append(REGISTERED);
                case "VERIFIED", "QUERIED", "REJECTED", "PENDING" -> {
                    w.append(" and v.outcome = ?");
                    args.add(o);
                }
                default -> throw new BusinessRuleException("OUTCOME_INVALID", "Outcome is VERIFIED, QUERIED, REJECTED, PENDING, MISSING or REGISTERED");
            }
        }
        if (notBlank(f.registration())) {
            switch (f.registration().trim().toUpperCase(Locale.ROOT)) {
                case "READY" -> w.append(" and").append(WAITING).append(" and").append(COMPLETE);
                case "NEEDS_DETAILS" -> w.append(" and").append(WAITING).append(" and not").append(COMPLETE);
                case "SENT" -> w.append(" and v.outcome = 'VERIFIED' and not").append(REGISTERED).append(" and v.reg_state = 'SENT'");
                case "FAILED" -> w.append(" and v.outcome = 'VERIFIED' and not").append(REGISTERED).append(" and v.reg_state = 'FAILED'");
                case "OTHER_YEAR" -> w.append(" and v.outcome = 'VERIFIED' and").append(OTHER_YEAR);
                default -> throw new BusinessRuleException("REGISTRATION_INVALID", "Registration is READY, NEEDS_DETAILS, SENT, FAILED or OTHER_YEAR");
            }
        }
        if (notBlank(f.match())) {
            switch (f.match().trim().toUpperCase(Locale.ROOT)) {
                case "MATCHED" -> w.append(" and v.applicant_id is not null");
                case "UNMATCHED" -> w.append(" and v.applicant_id is null");
                case "STUDENT" -> w.append(" and v.student_id is not null");
                default -> throw new BusinessRuleException("MATCH_INVALID", "Match is MATCHED, UNMATCHED or STUDENT");
            }
        }
        if (f.programmeId() != null) {
            w.append(" and v.programme_id = ?");
            args.add(f.programmeId());
        }
        if (notBlank(f.q())) {
            String q = "%" + f.q().trim().toUpperCase(Locale.ROOT) + "%";
            w.append(" and (upper(coalesce(v.user_id, '')) like ? or upper(coalesce(v.verification_id, '')) like ? or v.index_key like ?"
                    + " or upper(coalesce(v.nactvet_reg_no, '')) like ? or upper(concat_ws(' ', v.first_name, v.middle_name, v.surname)) like ?)");
            args.add(q);
            args.add(q);
            args.add("%" + NactvetVerifiedJobs.key(f.q()) + "%");
            args.add(q);
            args.add(q);
        }
        return w.toString();
    }

    // ------------------------------------------------------------------ starting, resuming and stopping jobs

    /** Queues a pull of the verification results for each year and intake chosen; they are read one after the other. */
    public List<Pull> start(List<String> yearsIn, List<String> intakesIn) {
        Options o = requireLinked();
        Set<String> years = new LinkedHashSet<>();
        for (String y : yearsIn == null ? List.<String>of() : yearsIn) years.add(year(o, y));
        Set<String> intakes = new LinkedHashSet<>();
        for (String i : intakesIn == null ? List.<String>of() : intakesIn) intakes.add(intake(i));
        if (years.isEmpty() || intakes.isEmpty()) throw new BusinessRuleException("NOTHING_CHOSEN", "Choose at least one year and one intake");
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        jobs.failStale();
        List<Long> ids = write.execute(x -> {
            requireIdle();
            List<Long> made = new ArrayList<>();
            for (String y : years) for (String i : intakes) made.add(jobs.queue("FEEDBACK", y, i, CurrentUser.name()));
            audit.record("NACTVET_VERIFIED_PULL_STARTED", "NactvetVerifiedPull", made.get(0),
                    Map.of("years", String.join(", ", years), "intakes", String.join(", ", intakes)));
            return made;
        });
        jobs.kick(tenant);
        return read.execute(x -> jdbc.query("select * from nactvet_verified_pulls where id = any(?) order by id",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", ids.toArray())), (rs, i) -> pull(rs)));
    }

    /** Asks NACTVET which of the year's and intake's approved applicants it has registered, with their registration numbers. */
    public Pull check(String yearIn, String intakeIn) {
        Options o = requireLinked();
        String y = year(o, yearIn), i = intake(intakeIn);
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        jobs.failStale();
        Long id = write.execute(x -> {
            requireIdle();
            Long made = jobs.queue("ENROLMENT", y, i, CurrentUser.name());
            audit.record("NACTVET_REGISTRATION_CHECK_STARTED", "NactvetVerifiedPull", made, Map.of("year", y, "intake", i));
            return made;
        });
        jobs.kick(tenant);
        return pull(id);
    }

    /**
     * Registers at NACTVET the year's and intake's approved and eligible applicants it has not registered, whose particulars are
     * complete. Refused without a check at NACTVET in the last day, or with nothing ready.
     */
    public Pull register(String yearIn, String intakeIn) {
        Options o = requireLinked();
        String y = year(o, yearIn), i = intake(intakeIn);
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        jobs.failStale();
        Long id = write.execute(x -> {
            requireIdle();
            Boolean fresh = jdbc.queryForObject("""
                    select exists (select 1 from nactvet_verified_pulls where kind = 'ENROLMENT' and academic_year = ? and intake = ? and status = 'DONE'
                                   and finished_at > now() - make_interval(hours => ?)
                                   and finished_at > coalesce((select max(finished_at) from nactvet_verified_pulls r where r.kind = 'REGISTER'
                                                               and r.academic_year = ? and r.intake = ? and r.ours_count > 0), '-infinity'))""",
                    Boolean.class, y, i, CHECK_FRESH_HOURS, y, i);
            if (!Boolean.TRUE.equals(fresh)) {
                throw new BusinessRuleException("CHECK_AT_NACTVET_FIRST", "Check at NACTVET first: CIMS registers only those NACTVET has not registered,"
                        + " and NACTVET's list must have been read in the last " + CHECK_FRESH_HOURS + " hours and after the last registration.");
            }
            Integer ready = jdbc.queryForObject("select count(*) from nactvet_verified_applicants v" + JOINS
                    + " where v.academic_year = ? and v.intake = ? and" + WAITING + " and" + COMPLETE, Integer.class, y, i);
            if (ready == null || ready == 0) {
                throw new BusinessRuleException("NOTHING_TO_REGISTER", "No approved applicant of " + y + " " + i
                        + " is waiting to be registered with complete particulars. Complete the particulars of those marked Needs details.");
            }
            Long made = jobs.queue("REGISTER", y, i, CurrentUser.name());
            audit.record("NACTVET_REGISTRATION_STARTED", "NactvetVerifiedPull", made, Map.of("year", y, "intake", i, "ready", ready));
            return made;
        });
        jobs.kick(tenant);
        return pull(id);
    }

    /** Puts a failed or stopped job back in the queue; it carries on from where it stopped. */
    public Pull resume(Long id) {
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        jobs.failStale();
        write.execute(x -> {
            String status = jdbc.queryForList("select status from nactvet_verified_pulls where id = ?", String.class, id).stream().findFirst()
                    .orElseThrow(() -> new NotFoundException("NACTVET verification pull", id));
            if (!status.equals("FAILED") && !status.equals("STOPPED")) {
                throw new BusinessRuleException("PULL_NOT_RESUMABLE", "Only a pull that failed or was stopped can be resumed");
            }
            requireIdle();
            jdbc.update("update nactvet_verified_pulls set status = 'QUEUED', message = null, finished_at = null where id = ?", id);
            return null;
        });
        jobs.kick(tenant);
        return pull(id);
    }

    /** Stops the running job and takes the queued ones off the queue; what was done is kept. */
    public int stop() {
        return write.execute(x -> jdbc.update("""
                update nactvet_verified_pulls set status = 'STOPPED', finished_at = now(), message = 'Stopped by ' || ?
                where status in ('QUEUED', 'RUNNING')""", CurrentUser.name()));
    }

    public Pull pull(Long id) {
        return read.execute(x -> jdbc.query("select * from nactvet_verified_pulls where id = ?", rs -> {
            if (!rs.next()) throw new NotFoundException("NACTVET verification pull", id);
            return pull(rs);
        }, id));
    }

    // ------------------------------------------------------------------ b274: refreshed every night

    private boolean nightlyOn() {
        List<Boolean> v = read.execute(x -> jdbc.queryForList("select nactvet_nightly_pull from integration_settings", Boolean.class));
        return v == null || v.isEmpty() || Boolean.TRUE.equals(v.get(0));
    }

    /** b274: switches the nightly refresh of the college's NACTVET lists on or off. */
    public Options setNightly(boolean on) {
        write.execute(x -> {
            int n = jdbc.update("update integration_settings set nactvet_nightly_pull = ?, updated_by_name = ?, updated_at = now()", on, CurrentUser.name());
            if (n == 0) {
                jdbc.update("insert into integration_settings (tenant_id, nactvet_nightly_pull, updated_by_name) values (cims_current_tenant(), ?, ?)",
                        on, CurrentUser.name());
            }
            audit.record(on ? "NACTVET_NIGHTLY_ON" : "NACTVET_NIGHTLY_OFF", "Institution", TenantContext.requireTenantId(), Map.of());
            return null;
        });
        return options();
    }

    /**
     * b274: the nightly refresh, for the college in context: when it is linked to NACTVET, the refresh is on and nothing is running, it
     * queues a pull of NACTVET's verification results for each year and intake CIMS is working on (a published admission window, or
     * applicants still waiting for, queried or not verified by NACTVET), and a check of NACTVET's registrations where applicants were
     * sent for registration and wait for their numbers. Nothing is recorded or sent from it: the offices see the fresh lists in the
     * morning and decide (Record them, Send corrections). Returns how many jobs it queued.
     */
    public int nightly() {
        if (jobs.refs().isEmpty() || !nightlyOn()) return 0;
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        jobs.failStale();
        Integer made = write.execute(x -> {
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from nactvet_verified_pulls where status in ('QUEUED', 'RUNNING'))", Boolean.class))) {
                return 0;
            }
            Set<String> pairs = new LinkedHashSet<>();
            // b436 (review N-10): NACTVET answers a feedback request with 400 for a year and intake it holds nothing on, every night for
            // a college that verifies elsewhere or not yet (BIHAS). Ask only where CIMS sent a batch or NACTVET's feedback already came.
            Set<Long> sentWindows = new java.util.HashSet<>(jdbc.queryForList(
                    "select distinct window_id from nactvet_submissions where withdrawn_at is null", Long.class));
            Set<String> known = new java.util.HashSet<>(jdbc.queryForList(
                    "select distinct academic_year || '|' || intake from nactvet_verified_applicants", String.class));
            int skipped = 0;
            List<Long> windowIds = jdbc.queryForList("""
                    select w.id from admission_windows w where w.status = 'PUBLISHED'
                       or exists (select 1 from applications a where a.window_id = w.id and a.status in ('PENDING_VERIFICATION', 'QUERIED', 'NACTVET_REJECTED'))
                    order by w.id""", Long.class);
            for (Long id : windowIds) {
                var win = windows.findById(id);
                if (win.isEmpty()) continue;
                var w = win.get();
                String pair;
                try {
                    pair = VerificationService.applicationYear(w) + "|" + intake(VerificationService.nactvetIntake(w));
                } catch (RuntimeException e) {
                    log.debug("window {} left out of the nightly refresh: {}", id, e.getMessage());
                    continue;
                }
                if (sentWindows.contains(id) || known.contains(pair)) pairs.add(pair);
                else skipped++;
            }
            if (skipped > 0) log.info("NACTVET nightly refresh of {}: {} window(s) without a batch sent or feedback received left out", tenant.code(), skipped);
            int n = 0;
            for (String p : pairs) {
                String[] k = p.split("\\|");
                jobs.queue("FEEDBACK", k[0], k[1], NIGHTLY);
                n++;
            }
            List<Map<String, Object>> sent = jdbc.queryForList("""
                    select distinct academic_year, intake from nactvet_verified_applicants where reg_state = 'SENT' and nactvet_reg_no is null""");
            for (Map<String, Object> r : sent) {
                jobs.queue("ENROLMENT", String.valueOf(r.get("academic_year")), String.valueOf(r.get("intake")), NIGHTLY);
                n++;
            }
            if (n > 0) audit.recordAs(null, NIGHTLY, "NACTVET_NIGHTLY_QUEUED", "Institution", TenantContext.requireTenantId(), Map.of("jobs", n));
            return n;
        });
        if (made != null && made > 0) jobs.kick(tenant);
        return made == null ? 0 : made;
    }

    static final String NIGHTLY = "CIMS (every night)";

    private void requireIdle() {
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from nactvet_verified_pulls where status in ('QUEUED', 'RUNNING'))", Boolean.class))) {
            throw new BusinessRuleException("PULL_RUNNING", "CIMS is already working with NACTVET for this college: wait for it to finish or stop it");
        }
    }

    private Options requireLinked() {
        Options o = options();
        if (!o.linked()) {
            throw new BusinessRuleException("NOT_LINKED_TO_NACTVET", "This college is not linked to its NACTVET institution record, so CIMS cannot"
                    + " tell its applicants from other colleges' in NACTVET's list. Msingi links it in the console: Institutions › this college.");
        }
        return o;
    }

    private static String year(Options o, String y) {
        String t = y == null ? "" : y.trim();
        if (t.matches("20\\d\\d/20\\d\\d")) t = t.substring(0, 4);
        if (!o.years().contains(t)) {
            throw new BusinessRuleException("YEAR_INVALID", "Choose years from " + o.years().get(o.years().size() - 1) + " to " + o.years().get(0));
        }
        return t;
    }

    private static String intake(String i) {
        String t = i == null ? "" : i.trim().toUpperCase(Locale.ROOT);
        if (t.startsWith("SEP")) t = "SEPT";
        if (t.startsWith("MAR")) t = "MARCH";
        if (!INTAKES.contains(t)) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        return t;
    }

    // ------------------------------------------------------------------ particulars

    private static final String BIODATA_SELECT = """
            select v.id, v.first_name, v.middle_name, v.surname, v.user_id, v.verification_id, v.nactvet_programme_id, v.academic_year, v.intake,
                   coalesce(p.name, np.name) as programme_name, coalesce(v.nactvet_reg_no, s.nactvet_reg_no) as reg_no, """ + REGISTERED + """
             as registered,
                   b.given_by, b.given_by_name, b.updated_at, b.sent_at, b.asked_at,""" + BIO_COLUMNS + """

            from nactvet_verified_applicants v
            left join programmes p on p.id = v.programme_id
            left join lateral (select n.name from nactvet_programmes n where v.nactvet_programme_id <> ''
                               and lower(n.nactvet_programme_id) = lower(v.nactvet_programme_id) limit 1) np on true""" + JOINS;

    public Biodata biodata(Long verifiedId) {
        return read.execute(x -> jdbc.query(BIODATA_SELECT + " where v.id = ?", rs -> {
            if (!rs.next()) throw new NotFoundException("NACTVET verification result", verifiedId);
            return biodata(rs);
        }, verifiedId));
    }

    /** The office completes or corrects an applicant's particulars for NACTVET. */
    public Biodata saveBiodata(Long verifiedId, BiodataRequest req) {
        write.execute(x -> {
            requireWaiting(verifiedId);
            save(verifiedId, req, "OFFICE", CurrentUser.name());
            audit.record("NACTVET_PARTICULARS_SAVED", "NactvetVerifiedApplicant", verifiedId, Map.of("by", "office"));
            return null;
        });
        return biodata(verifiedId);
    }

    /**
     * Asks by SMS the applicants and students of the year and intake whose particulars are incomplete to complete them in their portal
     * (once a day at most for each). Returns how many were asked.
     */
    public int askToComplete(String yearIn, String intakeIn) {
        Options o = options();
        String y = year(o, yearIn), i = intake(intakeIn);
        String by = CurrentUser.name();
        return write.execute(x -> {
            List<Object[]> who = jdbc.query("select v.id, bio.mobile, coalesce(p.name, '') as programme," + BIO_COLUMNS + ", v.verification_id, v.nactvet_programme_id"
                            + " from nactvet_verified_applicants v left join programmes p on p.id = v.programme_id" + JOINS
                            + " where v.academic_year = ? and v.intake = ? and" + WAITING + " and not" + COMPLETE
                            + " and (v.applicant_id is not null or v.student_id is not null) and bio.mobile is not null"
                            + " and (b.asked_at is null or b.asked_at < now() - interval '1 day')",
                    (rs, n) -> new Object[]{rs.getLong(1), rs.getString(2), rs.getString(3),
                            String.join(", ", Particulars.from(rs).missing(rs.getString("verification_id"), rs.getString("nactvet_programme_id")))},
                    y, i);
            var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
            var progressItems = who;
            int progressDone = 0;
            progressJob.at(0, progressItems.size(), null);
            for (Object[] w : progressItems) {
                progressJob.at(progressDone++, progressItems.size(), null);
                messaging.event("NACTVET_DETAILS_NEEDED", (String) w[1], Map.of("programme", w[2], "fields", w[3]));
                jdbc.update("""
                        insert into nactvet_verified_biodata (verified_id, tenant_id, given_by, given_by_name, asked_at)
                        values (?, cims_current_tenant(), 'OFFICE', ?, now())
                        on conflict (verified_id) do update set asked_at = now()""", w[0], by);
            }
            audit.record("NACTVET_PARTICULARS_ASKED", "NactvetVerifiedPull", null, Map.of("year", y, "intake", i, "asked", who.size()));
            return who.size();
        });
    }

    /** The applicant's own approved results that NACTVET has not registered yet, with their particulars. */
    public List<Biodata> mine(boolean student) {
        Long me = me(student);
        return read.execute(x -> jdbc.query(BIODATA_SELECT + " where " + (student ? "v.student_id" : "v.applicant_id") + " = ? and" + WAITING
                + " order by v.academic_year desc, v.intake", (rs, i) -> biodata(rs), me));
    }

    /** The applicant or student completes their own particulars for NACTVET. */
    public Biodata saveMine(boolean student, Long verifiedId, BiodataRequest req) {
        Long me = me(student);
        write.execute(x -> {
            Integer owns = jdbc.queryForObject("select count(*) from nactvet_verified_applicants where id = ? and " + (student ? "student_id" : "applicant_id")
                    + " = ?", Integer.class, verifiedId, me);
            if (owns == null || owns == 0) throw new NotFoundException("NACTVET verification result", verifiedId);
            requireWaiting(verifiedId);
            save(verifiedId, req, student ? "STUDENT" : "APPLICANT", CurrentUser.name());
            audit.record("NACTVET_PARTICULARS_SAVED", "NactvetVerifiedApplicant", verifiedId, Map.of("by", student ? "student" : "applicant"));
            return null;
        });
        return biodata(verifiedId);
    }

    private Long me(boolean student) {
        Long user = CurrentUser.id().orElseThrow(() -> new NotFoundException("Signed-in user", null));
        return read.execute(x -> jdbc.queryForList((student ? "select id from students" : "select id from applicants") + " where user_id = ?", Long.class, user)
                .stream().findFirst().orElseThrow(() -> new NotFoundException(student ? "Student" : "Applicant", user)));
    }

    private void requireWaiting(Long verifiedId) {
        Boolean waiting = jdbc.queryForObject("select exists (select 1 from nactvet_verified_applicants v" + JOINS + " where v.id = ? and"
                + " v.outcome = 'VERIFIED' and not" + REGISTERED + ")", Boolean.class, verifiedId);
        if (!Boolean.TRUE.equals(waiting)) {
            Integer exists = jdbc.queryForObject("select count(*) from nactvet_verified_applicants where id = ?", Integer.class, verifiedId);
            if (exists == null || exists == 0) throw new NotFoundException("NACTVET verification result", verifiedId);
            throw new BusinessRuleException("NOT_WAITING", "NACTVET has registered this applicant, or did not approve them: their particulars are no longer"
                    + " sent from CIMS");
        }
    }

    private void save(Long verifiedId, BiodataRequest r, String givenBy, String name) {
        if (r == null) throw new BusinessRuleException("NOTHING_GIVEN", "Give the particulars to keep");
        String gender = clean(r.gender(), 10);
        if (gender != null) {
            String g = gender.toUpperCase(Locale.ROOT);
            gender = g.startsWith("M") ? "Male" : g.startsWith("F") ? "Female" : null;
            if (gender == null) throw new BusinessRuleException("GENDER_INVALID", "Sex is Male or Female");
        }
        String impairment = clean(r.impairment(), 60);
        if (impairment != null) {
            impairment = IMPAIRMENTS.stream().filter(m -> m.equalsIgnoreCase(r.impairment().trim())).findFirst()
                    .orElseThrow(() -> new BusinessRuleException("IMPAIRMENT_INVALID", "Impairment is one of " + String.join(", ", IMPAIRMENTS)));
        }
        String email = clean(r.email(), 120);
        if (email != null && !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw new BusinessRuleException("EMAIL_INVALID", "The email address is not valid");
        String nokEmail = clean(r.nextOfKinEmail(), 120);
        if (nokEmail != null && !nokEmail.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new BusinessRuleException("EMAIL_INVALID", "The next of kin's email address is not valid");
        }
        String mobile = phone(r.mobile(), "mobile number"), nokPhone = phone(r.nextOfKinPhone(), "next of kin's phone");
        if (r.dateOfBirth() != null && (r.dateOfBirth().isAfter(LocalDate.now().minusYears(12)) || r.dateOfBirth().isBefore(LocalDate.of(1940, 1, 1)))) {
            throw new BusinessRuleException("DATE_OF_BIRTH_INVALID", "The date of birth is not plausible");
        }
        jdbc.update("""
                insert into nactvet_verified_biodata (verified_id, tenant_id, date_of_birth, impairment, gender, email, mobile, nationality, next_of_kin_name,
                  next_of_kin_address, next_of_kin_email, next_of_kin_phone, next_of_kin_relationship, next_of_kin_region, given_by, given_by_name, updated_at)
                values (?, cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (verified_id) do update set
                  date_of_birth = coalesce(excluded.date_of_birth, nactvet_verified_biodata.date_of_birth),
                  impairment = coalesce(excluded.impairment, nactvet_verified_biodata.impairment),
                  gender = coalesce(excluded.gender, nactvet_verified_biodata.gender),
                  email = coalesce(excluded.email, nactvet_verified_biodata.email),
                  mobile = coalesce(excluded.mobile, nactvet_verified_biodata.mobile),
                  nationality = coalesce(excluded.nationality, nactvet_verified_biodata.nationality),
                  next_of_kin_name = coalesce(excluded.next_of_kin_name, nactvet_verified_biodata.next_of_kin_name),
                  next_of_kin_address = coalesce(excluded.next_of_kin_address, nactvet_verified_biodata.next_of_kin_address),
                  next_of_kin_email = coalesce(excluded.next_of_kin_email, nactvet_verified_biodata.next_of_kin_email),
                  next_of_kin_phone = coalesce(excluded.next_of_kin_phone, nactvet_verified_biodata.next_of_kin_phone),
                  next_of_kin_relationship = coalesce(excluded.next_of_kin_relationship, nactvet_verified_biodata.next_of_kin_relationship),
                  next_of_kin_region = coalesce(excluded.next_of_kin_region, nactvet_verified_biodata.next_of_kin_region),
                  given_by = excluded.given_by, given_by_name = excluded.given_by_name, updated_at = now()""",
                verifiedId, r.dateOfBirth(), impairment, gender, email, mobile, clean(r.nationality(), 60), clean(r.nextOfKinName(), 150),
                clean(r.nextOfKinAddress(), 200), nokEmail, nokPhone, clean(r.nextOfKinRelationship(), 40), clean(r.nextOfKinRegion(), 60), givenBy, name);
        // particulars changed after a failed registration: the applicant is waiting again
        jdbc.update("update nactvet_verified_applicants set reg_state = 'NOT_SENT', reg_answer = null where id = ? and reg_state = 'FAILED'", verifiedId);
    }

    /** A Tanzanian mobile number as NACTVET writes it (0700345678); +255… and 255… are turned into it. */
    private static String phone(String p, String what) {
        String v = clean(p, 20);
        if (v == null) return null;
        String d = v.replaceAll("[\\s-]", "");
        if (d.startsWith("+")) d = d.substring(1);
        if (d.startsWith("255") && d.length() == 12) d = "0" + d.substring(3);
        if (!d.matches("^0[67]\\d{8}$")) throw new BusinessRuleException("PHONE_INVALID", "The " + what + " is not a Tanzanian mobile number like 0700345678");
        return d;
    }

    private static Biodata biodata(java.sql.ResultSet rs) throws java.sql.SQLException {
        Particulars p = Particulars.from(rs);
        String name = String.join(" ", java.util.stream.Stream.of(rs.getString("first_name"), rs.getString("middle_name"), rs.getString("surname"))
                .filter(s -> s != null && !s.isBlank()).toList());
        boolean registered = rs.getBoolean("registered");
        return new Biodata(rs.getLong("id"), name, rs.getString("user_id"), rs.getString("verification_id"), rs.getString("programme_name"),
                rs.getString("academic_year"), rs.getString("intake"), registered, rs.getString("reg_no"), p,
                registered ? List.of() : p.missing(rs.getString("verification_id"), rs.getString("nactvet_programme_id")), rs.getString("given_by"),
                rs.getString("given_by_name"), time(rs.getTimestamp("updated_at")), time(rs.getTimestamp("sent_at")), time(rs.getTimestamp("asked_at")));
    }

    // ------------------------------------------------------------------ helpers

    private static Pull pull(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Pull(rs.getLong("id"), rs.getString("kind"), rs.getString("academic_year"), rs.getString("intake"), rs.getString("intake_sent"),
                rs.getString("status"), rs.getInt("next_page"), (Integer) rs.getObject("total_pages", Integer.class),
                (Long) rs.getObject("total_records", Long.class), rs.getInt("read_count"), rs.getInt("ours_count"), rs.getInt("created_count"),
                rs.getInt("changed_count"), (Integer) rs.getObject("matched_count", Integer.class), rs.getString("message"),
                rs.getString("institutions_seen"), rs.getString("archive_key"), rs.getString("requested_by_name"),
                time(rs.getTimestamp("requested_at")), time(rs.getTimestamp("started_at")), time(rs.getTimestamp("finished_at")));
    }

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        String name = String.join(" ", java.util.stream.Stream.of(rs.getString("first_name"), rs.getString("middle_name"), rs.getString("surname"))
                .filter(s -> s != null && !s.isBlank()).toList());
        boolean registered = rs.getBoolean("registered");
        String outcome = rs.getString("outcome");
        List<String> missing = registered || !"VERIFIED".equals(outcome) ? List.of()
                : Particulars.from(rs).missing(rs.getString("verification_id"), rs.getString("nactvet_programme_id"));
        return new Row(rs.getLong("id"), rs.getString("academic_year"), rs.getString("intake"), rs.getString("user_id"), rs.getString("verification_id"),
                name, rs.getString("sex"), rs.getObject("date_of_birth", LocalDate.class), rs.getString("programme_name"),
                (Long) rs.getObject("programme_id", Long.class), rs.getString("nactvet_programme_id"), rs.getString("verification_status"),
                rs.getString("eligibility"), rs.getString("multiple_selection"), rs.getString("remarks"), outcome,
                (Long) rs.getObject("applicant_id", Long.class), (Long) rs.getObject("application_id", Long.class), rs.getString("reference_no"),
                (Long) rs.getObject("student_id", Long.class), rs.getString("registration_no"), rs.getString("reg_no"), registered,
                registered ? "REGISTERED" : rs.getString("reg_state"), rs.getString("reg_answer"), time(rs.getTimestamp("reg_sent_at")), missing,
                time(rs.getTimestamp("changed_at")), rs.getString("nactvet_reg_year"), registered && otherYear(rs.getString("academic_year"),
                        rs.getString("intake"), rs.getString("nactvet_reg_year")));
    }

    /** b286: registered at NACTVET under another academic year than the list's (September 2025 is 2025/2026, March 2026 is 2025/2026). */
    static boolean otherYear(String listYear, String intake, String regYear) {
        if (regYear == null || listYear == null || !listYear.matches("\\d{4}")) return false;
        return !regYear.equals(NactvetVerifiedJobs.academicYear(listYear, intake));
    }

    /** The same in SQL, for the filter. */
    static final String OTHER_YEAR = " (v.nactvet_reg_year is not null and v.academic_year ~ '^[0-9]{4}$' and v.nactvet_reg_year <> case when v.intake = 'MARCH'"
            + " then (v.academic_year::int - 1) || '/' || v.academic_year else v.academic_year || '/' || (v.academic_year::int + 1) end)";

    static OffsetDateTime time(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String clean(String s, int max) {
        if (!notBlank(s)) return null;
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }
}
