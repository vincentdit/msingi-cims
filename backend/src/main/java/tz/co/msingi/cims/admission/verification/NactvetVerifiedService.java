package tz.co.msingi.cims.admission.verification;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.Csv;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.FeedbackPage;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.FeedbackRow;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Each college's applicants as NACTVET's verification lists them, with the student verification id (SVID) of each verified one
 * ({@code api-out-service/verifiedresultsall}, read as NOAS reads it: authorization, api_code, page_number, page_size, year, intake).
 * <ul>
 *   <li>A college pulls its own data: the pull runs for the signed-in college, and of NACTVET's national pages only rows whose
 *       institution_id is one of the college's NACTVET ids are kept.</li>
 *   <li>Several application years (this year and the five before) and intakes are queued at once and read one after the other in
 *       the background; a small shared pool serves all colleges so neither the server nor NACTVET is flooded.</li>
 *   <li>Each page is written in its own transaction with one statement, and the pull remembers the next page: a failed or stopped
 *       pull resumes where it stopped, and a pull whose server died is noticed by its heartbeat.</li>
 *   <li>NACTVET pages are retried by the gateway; a refusal (wrong key, bad year) stops the pull with NACTVET's reason.</li>
 *   <li>Rows are matched to the college's applicants (index number with or without the exam year, else names and date of birth
 *       when only one applicant has them), programmes, applications and students, so registration at NACTVET can take the
 *       verified and eligible applicants not yet registered.</li>
 * </ul>
 */
@Slf4j
@Service
public class NactvetVerifiedService {

    public static final List<String> INTAKES = List.of("SEPT", "MARCH");
    /** How many years back a college can pull, besides the current one. */
    public static final int YEARS_BACK = 5;
    /** A RUNNING pull whose heartbeat is older than this died with the server. */
    private static final int STALE_MINUTES = 15;
    private static final int MAX_PAGES = 5000;

    private final JdbcTemplate jdbc;
    private final NactvetGateway nactvet;
    private final AuditService audit;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final ExecutorService pool;
    /** Colleges whose queue is being worked on, so one college never has two workers. */
    private final Set<Long> working = ConcurrentHashMap.newKeySet();
    private volatile int pageSize;

    public NactvetVerifiedService(JdbcTemplate jdbc, NactvetGateway nactvet, AuditService audit, PlatformTransactionManager txm,
                                  @Value("${cims.nactvet.verification.feedback-page-size:500}") int pageSize,
                                  @Value("${cims.nactvet.verification.pull-workers:2}") int workers) {
        this.jdbc = jdbc;
        this.nactvet = nactvet;
        this.audit = audit;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
        this.pageSize = Math.max(1, Math.min(pageSize, 1000));
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(Math.max(1, workers), r -> {
            Thread t = new Thread(r, "nactvet-verified-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** Tests read in small pages to go through the paging. */
    void pageSize(int size) {
        this.pageSize = size;
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    // ------------------------------------------------------------------ views

    public record Options(List<String> years, List<String> intakes, boolean linked) {
    }

    public record Pull(Long id, String academicYear, String intake, String intakeSent, String status, int nextPage, Integer totalPages,
                       Long totalRecords, int read, int ours, int created, int changed, Integer matched, String message,
                       String requestedByName, OffsetDateTime requestedAt, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record Summary(String academicYear, String intake, long total, long verified, long queried, long rejected, long pending,
                          long matched, long students, long registered, long missing, OffsetDateTime lastPulledAt) {
    }

    public record Row(Long id, String academicYear, String intake, String indexNumber, String verificationId, String fullName, String sex,
                      LocalDate dateOfBirth, String programme, Long programmeId, String nactvetProgrammeId, String verificationStatus,
                      String eligibility, String multipleSelection, String remarks, String outcome, Long applicantId, Long applicationId,
                      String applicationRef, Long studentId, String registrationNo, String nactvetRegNo, boolean registeredAtNactvet,
                      OffsetDateTime changedAt) {
    }

    public record RowPage(List<Row> content, long totalElements, int page, int size) {
    }

    public record Filter(String year, String intake, String outcome, String match, Long programmeId, String q) {
    }

    /** The years a college can pull (this one and the five before, newest first), the intakes, and whether it can pull at all. */
    public Options options() {
        int now = Year.now().getValue();
        List<String> years = new ArrayList<>();
        for (int y = now; y >= now - YEARS_BACK; y--) years.add(String.valueOf(y));
        return new Options(years, INTAKES, !refs().isEmpty());
    }

    public List<Pull> pulls(int limit) {
        failStale();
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
                       count(*) filter (where v.outcome = 'VERIFIED' and """ + REGISTERED + """
                       ) as registered,
                       count(*) filter (where v.outcome = 'VERIFIED' and not """ + REGISTERED + """
                       ) as missing,
                       (select max(p.finished_at) from nactvet_verified_pulls p where p.academic_year = v.academic_year and p.intake = v.intake
                          and p.status = 'DONE') as last_pulled
                from nactvet_verified_applicants v left join students s on s.id = v.student_id
                group by v.academic_year, v.intake order by v.academic_year desc, v.intake desc""",
                (rs, i) -> new Summary(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                        rs.getLong(8), rs.getLong(9), rs.getLong(10), rs.getLong(11), time(rs.getTimestamp(12)))));
    }

    /** Registered at NACTVET: the student has NACTVET's registration number or NACTVET registered them. */
    private static final String REGISTERED = " coalesce(s.nactvet_reg_no is not null or s.nactvet_reg_status = 'REGISTERED', false)";

    private static final String ROW_SELECT = """
            select v.*, coalesce(p.name, np.name) as programme_name, ap.reference_no, s.registration_no, s.nactvet_reg_no,
                   """ + REGISTERED + """
             as registered
            from nactvet_verified_applicants v
            left join programmes p on p.id = v.programme_id
            left join lateral (select n.name from nactvet_programmes n where v.nactvet_programme_id <> ''
                               and lower(n.nactvet_programme_id) = lower(v.nactvet_programme_id) limit 1) np on true
            left join applications ap on ap.id = v.application_id
            left join students s on s.id = v.student_id
            """;

    public RowPage rows(Filter f, int page, int size) {
        int sz = Math.max(1, Math.min(size, 200));
        int pg = Math.max(0, page);
        List<Object> args = new ArrayList<>();
        String where = where(f, args);
        return read.execute(x -> {
            Long total = jdbc.queryForObject("select count(*) from nactvet_verified_applicants v left join students s on s.id = v.student_id" + where,
                    Long.class, args.toArray());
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
                + "verification_status,eligibility,multiple_selection,outcome,application,registration_no,nactvet_reg_no,registered_at_nactvet,remarks\n");
        read.execute(x -> {
            jdbc.query(ROW_SELECT + where + " order by v.academic_year desc, v.intake, v.surname, v.first_name, v.id", rs -> {
                Row r = row(rs);
                out.append(String.join(",", Csv.cell(r.academicYear()), Csv.cell(r.intake()), Csv.cell(r.indexNumber()), Csv.cell(r.verificationId()),
                        Csv.cell(r.fullName()), Csv.cell(r.sex()), Csv.cell(r.dateOfBirth() == null ? null : r.dateOfBirth().toString()),
                        Csv.cell(r.programme()), Csv.cell(r.nactvetProgrammeId()), Csv.cell(r.verificationStatus()), Csv.cell(r.eligibility()),
                        Csv.cell(r.multipleSelection()), Csv.cell(r.outcome()), Csv.cell(r.applicationRef()), Csv.cell(r.registrationNo()),
                        Csv.cell(r.nactvetRegNo()), r.registeredAtNactvet() ? "yes" : "no", Csv.cell(r.remarks()))).append('\n');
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
                case "MISSING" -> w.append(" and v.outcome = 'VERIFIED' and not ").append(REGISTERED);
                case "REGISTERED" -> w.append(" and v.outcome = 'VERIFIED' and ").append(REGISTERED);
                case "VERIFIED", "QUERIED", "REJECTED", "PENDING" -> {
                    w.append(" and v.outcome = ?");
                    args.add(o);
                }
                default -> throw new BusinessRuleException("OUTCOME_INVALID", "Outcome is VERIFIED, QUERIED, REJECTED, PENDING, MISSING or REGISTERED");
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
                    + " or upper(concat_ws(' ', v.first_name, v.middle_name, v.surname)) like ?)");
            args.add(q);
            args.add(q);
            args.add("%" + key(f.q()) + "%");
            args.add(q);
        }
        return w.toString();
    }

    // ------------------------------------------------------------------ starting, resuming and stopping

    /** Queues a pull for each year and intake chosen and starts reading them in the background, one after the other. */
    public List<Pull> start(List<String> yearsIn, List<String> intakesIn) {
        Options o = options();
        if (!o.linked()) {
            throw new BusinessRuleException("NOT_LINKED_TO_NACTVET", "This college is not linked to its NACTVET institution record, so CIMS cannot"
                    + " tell its applicants from other colleges' in NACTVET's list. Msingi links it in the console: Institutions › this college.");
        }
        Set<String> years = new java.util.LinkedHashSet<>();
        for (String y : yearsIn == null ? List.<String>of() : yearsIn) {
            String t = y == null ? "" : y.trim();
            if (t.matches("20\\d\\d/20\\d\\d")) t = t.substring(0, 4);
            if (!o.years().contains(t)) {
                throw new BusinessRuleException("YEAR_INVALID", "Choose years from " + o.years().get(o.years().size() - 1) + " to " + o.years().get(0));
            }
            years.add(t);
        }
        Set<String> intakes = new java.util.LinkedHashSet<>();
        for (String i : intakesIn == null ? List.<String>of() : intakesIn) {
            String t = i == null ? "" : i.trim().toUpperCase(Locale.ROOT);
            if (t.startsWith("SEP")) t = "SEPT";
            if (t.startsWith("MAR")) t = "MARCH";
            if (!INTAKES.contains(t)) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
            intakes.add(t);
        }
        if (years.isEmpty() || intakes.isEmpty()) throw new BusinessRuleException("NOTHING_CHOSEN", "Choose at least one year and one intake");
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        String by = CurrentUser.name();
        failStale();
        List<Long> ids = write.execute(x -> {
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from nactvet_verified_pulls where status in ('QUEUED', 'RUNNING'))", Boolean.class))) {
                throw new BusinessRuleException("PULL_RUNNING", "CIMS is already reading NACTVET's verification results: wait for it to finish or stop it");
            }
            List<Long> made = new ArrayList<>();
            for (String y : years) {
                for (String i : intakes) {
                    made.add(jdbc.queryForObject("""
                            insert into nactvet_verified_pulls (tenant_id, academic_year, intake, status, page_size, requested_by_name)
                            values (cims_current_tenant(), ?, ?, 'QUEUED', ?, ?) returning id""", Long.class, y, i, pageSize, by));
                }
            }
            audit.record("NACTVET_VERIFIED_PULL_STARTED", "NactvetVerifiedPull", made.get(0),
                    Map.of("years", String.join(", ", years), "intakes", String.join(", ", intakes)));
            return made;
        });
        kick(tenant);
        return read.execute(x -> jdbc.query("select * from nactvet_verified_pulls where id = any(?) order by id",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", ids.toArray())), (rs, i) -> pull(rs)));
    }

    /** Puts a failed or stopped pull back in the queue; it carries on from the page where it stopped. */
    public Pull resume(Long id) {
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        failStale();
        write.execute(x -> {
            String status = jdbc.queryForList("select status from nactvet_verified_pulls where id = ?", String.class, id).stream().findFirst()
                    .orElseThrow(() -> new NotFoundException("NACTVET verification pull", id));
            if (!status.equals("FAILED") && !status.equals("STOPPED")) {
                throw new BusinessRuleException("PULL_NOT_RESUMABLE", "Only a pull that failed or was stopped can be resumed");
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from nactvet_verified_pulls where status in ('QUEUED', 'RUNNING'))", Boolean.class))) {
                throw new BusinessRuleException("PULL_RUNNING", "CIMS is already reading NACTVET's verification results: wait for it to finish or stop it");
            }
            jdbc.update("update nactvet_verified_pulls set status = 'QUEUED', message = null, finished_at = null where id = ?", id);
            return null;
        });
        kick(tenant);
        return pull(id);
    }

    /** Stops the running pull and takes the queued ones off the queue; what was read is kept. */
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

    /** A RUNNING pull whose heartbeat stopped died with the server: it is marked failed so it can be resumed. */
    private void failStale() {
        write.execute(x -> jdbc.update("""
                update nactvet_verified_pulls set status = 'FAILED', finished_at = now(),
                  message = 'Stopped when the server restarted. Resume to carry on from page ' || next_page || '.'
                where status = 'RUNNING' and coalesce(heartbeat_at, started_at, requested_at) < now() - make_interval(mins => ?)""", STALE_MINUTES));
    }

    // ------------------------------------------------------------------ the background work

    /** Starts working on the college's queue unless a worker already is. */
    private void kick(TenantContext.TenantInfo tenant) {
        if (!working.add(tenant.id())) return;
        pool.submit(() -> {
            try {
                TenantContext.runAs(tenant, this::drain);
            } finally {
                working.remove(tenant.id());
            }
            // a pull queued while this worker was finishing
            Boolean more = TenantContext.callAs(tenant, () -> read.execute(x -> jdbc.queryForObject(
                    "select exists (select 1 from nactvet_verified_pulls where status = 'QUEUED')", Boolean.class)));
            if (Boolean.TRUE.equals(more)) kick(tenant);
        });
    }

    private void drain() {
        Set<String> refs = refs();
        while (!Thread.currentThread().isInterrupted()) {
            Long id = write.execute(x -> {
                Long next = jdbc.queryForList("select id from nactvet_verified_pulls where status = 'QUEUED' order by id limit 1 for update skip locked",
                        Long.class).stream().findFirst().orElse(null);
                if (next != null) {
                    jdbc.update("""
                            update nactvet_verified_pulls set status = 'RUNNING', started_at = coalesce(started_at, now()), heartbeat_at = now()
                            where id = ?""", next);
                }
                return next;
            });
            if (id == null) return;
            run(id, refs);
        }
    }

    private void run(Long id, Set<String> refs) {
        Map<String, Object> p = read.execute(x -> jdbc.queryForMap("select academic_year, intake, intake_sent, next_page, page_size from nactvet_verified_pulls where id = ?", id));
        String year = (String) p.get("academic_year");
        String intake = (String) p.get("intake");
        String sent = p.get("intake_sent") == null ? intake : (String) p.get("intake_sent");
        int size = ((Number) p.get("page_size")).intValue();
        int page = Math.max(1, ((Number) p.get("next_page")).intValue());
        try {
            for (int guard = 0; guard < MAX_PAGES; guard++) {
                if (!"RUNNING".equals(read.execute(x -> jdbc.queryForObject("select status from nactvet_verified_pulls where id = ?", String.class, id)))) {
                    return;     // stopped
                }
                FeedbackPage fp = nactvet.feedbackPage(year, sent, page, size);
                // NOAS asks for SEPT; some of NACTVET's services answer to SEPTEMBER: tried once when SEPT gives nothing at all
                if (page == 1 && fp.totalRecords() == 0 && fp.rows().isEmpty() && "SEPT".equals(sent)) {
                    FeedbackPage alt = nactvet.feedbackPage(year, "SEPTEMBER", 1, size);
                    if (alt.totalRecords() > 0 || !alt.rows().isEmpty()) {
                        sent = "SEPTEMBER";
                        fp = alt;
                    }
                }
                FeedbackPage got = fp;
                int pageNo = page;
                String asked = sent;
                boolean last = got.rows().isEmpty() || pageNo >= got.totalPages();
                write.execute(x -> {
                    int[] counts = store(id, year, intake, got.rows(), refs);
                    jdbc.update("""
                            update nactvet_verified_pulls set intake_sent = ?, next_page = ?, total_pages = ?, total_records = ?, heartbeat_at = now(),
                              read_count = read_count + ?, ours_count = ours_count + ?, created_count = created_count + ?, changed_count = changed_count + ?
                            where id = ? and status = 'RUNNING'""", asked, pageNo + 1, got.totalPages(), got.totalRecords(), got.rows().size(),
                            counts[0], counts[1], counts[2], id);
                    return null;
                });
                if (last) break;
                page++;
            }
            write.execute(x -> {
                match();
                Integer matched = jdbc.queryForObject("""
                        select count(*) from nactvet_verified_applicants where academic_year = ? and intake = ? and applicant_id is not null""",
                        Integer.class, year, intake);
                int done = jdbc.update("""
                        update nactvet_verified_pulls set status = 'DONE', finished_at = now(), heartbeat_at = now(), matched_count = ?,
                          message = case when ours_count = 0 then 'NACTVET''s verification lists none of this college''s applicants for '
                                         || academic_year || ' ' || intake end
                        where id = ? and status = 'RUNNING'""", matched, id);
                if (done > 0) {
                    Map<String, Object> s = jdbc.queryForMap("select read_count, ours_count, created_count, changed_count, requested_by_name from nactvet_verified_pulls where id = ?", id);
                    audit.recordAs(null, (String) s.get("requested_by_name"), "NACTVET_VERIFIED_PULLED", "NactvetVerifiedPull", id,
                            Map.of("academicYear", year, "intake", intake, "read", s.get("read_count"), "ours", s.get("ours_count"),
                                    "created", s.get("created_count"), "changed", s.get("changed_count"), "matched", matched == null ? 0 : matched));
                }
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("NACTVET verification pull {} ({} {}) failed: {}", id, year, intake, e.getMessage());
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            write.execute(x -> jdbc.update("""
                    update nactvet_verified_pulls set status = 'FAILED', finished_at = now(), message = ? where id = ? and status = 'RUNNING'""",
                    (m.length() > 900 ? m.substring(0, 900) : m) + " Resume to carry on from the page it stopped at.", id));
        }
    }

    /**
     * Keeps the page's rows of this college in one statement (an upsert from arrays); returns {ours, created, changed}. A row
     * NACTVET sends again unchanged is only touched; its changed time stays.
     */
    private int[] store(Long pullId, String year, String intake, List<FeedbackRow> rows, Set<String> refs) {
        Map<String, FeedbackRow> ours = new LinkedHashMap<>();
        for (FeedbackRow r : rows) {
            if (r.institutionId() == null || !refs.contains(r.institutionId().trim().toUpperCase(Locale.ROOT))) continue;
            String k = key(notBlank(r.userId()) ? r.userId() : r.verificationId());
            if (k.isEmpty()) continue;
            ours.put(k + "|" + prog(r.programmeId()), r);   // the last of a row NACTVET repeats on the page
        }
        if (ours.isEmpty()) return new int[]{0, 0, 0};
        int n = ours.size();
        String[][] cols = new String[16][n];
        int i = 0;
        for (Map.Entry<String, FeedbackRow> e : ours.entrySet()) {
            FeedbackRow r = e.getValue();
            NactvetGateway.Result res = NactvetGateway.classify(r.status(), r.eligibility());
            String[] v = {e.getKey().substring(0, e.getKey().indexOf('|')), prog(r.programmeId()), cut(r.userId(), 60),
                    cut(blankNull(r.verificationId()), 80), cut(r.firstName(), 80), cut(r.middleName(), 80), cut(r.surname(), 80), cut(r.sex(), 10),
                    r.dateOfBirth() == null ? null : r.dateOfBirth().toString(), cut(r.disability(), 100), cut(r.institutionId(), 80),
                    cut(r.status(), 80), cut(r.eligibility(), 80), cut(r.multipleSelection(), 40), cut(r.remarks(), 1000),
                    res == null ? "PENDING" : res.name()};
            for (int c = 0; c < 16; c++) cols[c][i] = v[c];
            i++;
        }
        int[] counts = {n, 0, 0};
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    insert into nactvet_verified_applicants as v (tenant_id, academic_year, intake, index_key, nactvet_programme_id, user_id,
                      verification_id, first_name, middle_name, surname, sex, date_of_birth, disability, institution_ref, verification_status,
                      eligibility, multiple_selection, remarks, outcome, pull_id)
                    select cims_current_tenant(), ?, ?, t.k, t.prog, t.uid, t.svid, t.fn, t.mn, t.sn, t.sex, t.dob::date, t.dis, t.inst, t.st, t.el,
                           t.ms, t.rem, t.outcome, ?
                    from unnest(?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[],
                                ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[])
                         as t(k, prog, uid, svid, fn, mn, sn, sex, dob, dis, inst, st, el, ms, rem, outcome)
                    on conflict (tenant_id, academic_year, intake, index_key, nactvet_programme_id) do update set
                      user_id = excluded.user_id, verification_id = coalesce(excluded.verification_id, v.verification_id),
                      first_name = excluded.first_name, middle_name = excluded.middle_name, surname = excluded.surname, sex = excluded.sex,
                      date_of_birth = excluded.date_of_birth, disability = excluded.disability, institution_ref = excluded.institution_ref,
                      verification_status = excluded.verification_status, eligibility = excluded.eligibility,
                      multiple_selection = excluded.multiple_selection, remarks = excluded.remarks, outcome = excluded.outcome,
                      pull_id = excluded.pull_id, last_seen_at = now(),
                      changed_at = case when (v.user_id, v.verification_id, v.first_name, v.middle_name, v.surname, v.sex, v.date_of_birth,
                                               v.verification_status, v.eligibility, v.multiple_selection, v.remarks, v.outcome)
                                          is distinct from (excluded.user_id, coalesce(excluded.verification_id, v.verification_id), excluded.first_name,
                                               excluded.middle_name, excluded.surname, excluded.sex, excluded.date_of_birth, excluded.verification_status,
                                               excluded.eligibility, excluded.multiple_selection, excluded.remarks, excluded.outcome)
                                        then now() else v.changed_at end
                    returning (xmax = 0) as created, (changed_at = now()) as changed""");
            ps.setString(1, year);
            ps.setString(2, intake);
            ps.setLong(3, pullId);
            for (int c = 0; c < 16; c++) {
                Array a = con.createArrayOf("text", cols[c]);
                ps.setArray(4 + c, a);
            }
            return ps;
        }, rs -> {
            if (rs.getBoolean(1)) counts[1]++;
            else if (rs.getBoolean(2)) counts[2]++;
        });
        return counts;
    }

    /** Links rows to the college's applicants, programmes, applications and students; rows already linked keep their links. */
    private void match() {
        String applicantKey = " upper(regexp_replace(a.necta_index_number, '[^A-Za-z0-9]', '', 'g'))";
        // the index number with its exam year, as NACTVET writes user_id (S0101/0001/2020)
        jdbc.update("""
                update nactvet_verified_applicants v set applicant_id = a.id from applicants a
                where v.applicant_id is null and a.necta_index_number is not null and a.necta_exam_year is not null
                  and """ + applicantKey + " || a.necta_exam_year = v.index_key");
        // the index number alone, when only one applicant has it
        jdbc.update("""
                update nactvet_verified_applicants v set applicant_id = a.id from applicants a
                where v.applicant_id is null and a.necta_index_number is not null and """ + applicantKey + """
                 = v.index_key
                  and (select count(*) from applicants b where upper(regexp_replace(b.necta_index_number, '[^A-Za-z0-9]', '', 'g')) = v.index_key) = 1""");
        // names and date of birth, when only one applicant has them
        jdbc.update("""
                update nactvet_verified_applicants v set applicant_id = a.id from applicants a
                where v.applicant_id is null and v.date_of_birth is not null and v.first_name is not null and v.surname is not null
                  and a.date_of_birth = v.date_of_birth and upper(a.first_name) = upper(v.first_name) and upper(a.surname) = upper(v.surname)
                  and not exists (select 1 from applicants b where b.id <> a.id and b.date_of_birth = a.date_of_birth
                                  and upper(b.first_name) = upper(a.first_name) and upper(b.surname) = upper(a.surname))""");
        // the programme, by NACTVET's id (a programme imported early kept its first 30 characters)
        jdbc.update("""
                update nactvet_verified_applicants v set programme_id = p.id from programmes p
                where v.programme_id is null and v.nactvet_programme_id <> '' and p.nactvet_programme_id is not null
                  and length(p.nactvet_programme_id) >= 30 and v.nactvet_programme_id like lower(p.nactvet_programme_id) || '%'""");
        jdbc.update("""
                update nactvet_verified_applicants v set application_id = (select max(ap.id) from applications ap
                                                                          where ap.applicant_id = v.applicant_id and ap.status <> 'DRAFT')
                where v.application_id is null and v.applicant_id is not null""");
        jdbc.update("""
                update nactvet_verified_applicants v set student_id = s.id from students s
                where v.student_id is null and v.applicant_id is not null and s.applicant_id = v.applicant_id""");
    }

    // ------------------------------------------------------------------ helpers

    /** The college's NACTVET ids, in capitals: the rows of its applicants carry one of them as institution_id. */
    private Set<String> refs() {
        Set<String> refs = new HashSet<>();
        read.execute(x -> {
            for (Map<String, Object> r : jdbc.queryForList("select nactvet_id, code, nactvet_key from nactvet_institutions where tenant_id = cims_current_tenant()")) {
                r.values().forEach(v -> { if (v != null && !v.toString().isBlank()) refs.add(v.toString().trim().toUpperCase(Locale.ROOT)); });
            }
            return null;
        });
        return refs;
    }

    /** An index number in letters and digits only, in capitals: S0101/0001/2020 and s0101.0001.2020 are the same. */
    static String key(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static Pull pull(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Pull(rs.getLong("id"), rs.getString("academic_year"), rs.getString("intake"), rs.getString("intake_sent"), rs.getString("status"),
                rs.getInt("next_page"), (Integer) rs.getObject("total_pages", Integer.class), (Long) rs.getObject("total_records", Long.class),
                rs.getInt("read_count"), rs.getInt("ours_count"), rs.getInt("created_count"), rs.getInt("changed_count"),
                (Integer) rs.getObject("matched_count", Integer.class), rs.getString("message"), rs.getString("requested_by_name"),
                time(rs.getTimestamp("requested_at")), time(rs.getTimestamp("started_at")), time(rs.getTimestamp("finished_at")));
    }

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        String name = String.join(" ", java.util.stream.Stream.of(rs.getString("first_name"), rs.getString("middle_name"), rs.getString("surname"))
                .filter(s -> s != null && !s.isBlank()).toList());
        return new Row(rs.getLong("id"), rs.getString("academic_year"), rs.getString("intake"), rs.getString("user_id"), rs.getString("verification_id"),
                name, rs.getString("sex"), rs.getObject("date_of_birth", LocalDate.class), rs.getString("programme_name"),
                (Long) rs.getObject("programme_id", Long.class), rs.getString("nactvet_programme_id"), rs.getString("verification_status"),
                rs.getString("eligibility"), rs.getString("multiple_selection"), rs.getString("remarks"), rs.getString("outcome"),
                (Long) rs.getObject("applicant_id", Long.class), (Long) rs.getObject("application_id", Long.class), rs.getString("reference_no"),
                (Long) rs.getObject("student_id", Long.class), rs.getString("registration_no"), rs.getString("nactvet_reg_no"),
                rs.getBoolean("registered"), time(rs.getTimestamp("changed_at")));
    }

    private static OffsetDateTime time(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String blankNull(String s) {
        return notBlank(s) ? s.trim() : null;
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    /** NACTVET's programme id as kept: lower case, never null (a row without one keeps ''). */
    private static String prog(String id) {
        String t = nz(id).toLowerCase(Locale.ROOT);
        return t.length() > 64 ? t.substring(0, 64) : t;
    }

    private static String cut(String s, int max) {
        if (!notBlank(s)) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
