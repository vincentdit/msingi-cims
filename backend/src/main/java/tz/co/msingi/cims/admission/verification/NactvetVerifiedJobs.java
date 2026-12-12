package tz.co.msingi.cims.admission.verification;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.Particulars;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.FeedbackPage;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.FeedbackRow;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.infra.JobBus;
import tz.co.msingi.cims.platform.infra.JobHandler;
import tz.co.msingi.cims.platform.infra.ObjectStore;
import tz.co.msingi.cims.platform.infra.SharedCache;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.registry.nactvet.NactvetStudentService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.BIO_COLUMNS;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.COMPLETE;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.JOINS;
import static tz.co.msingi.cims.admission.verification.NactvetVerifiedSql.WAITING;

/**
 * The background jobs of the verification results page (b103, b104), one college's queue at a time, handed out by the {@link JobBus}
 * (Kafka or this server's workers). Each job keeps its state and the next page to read in the database, so a job that stops, fails or
 * dies with the server carries on where it was; a lock in the {@link SharedCache} (Redis) keeps two instances off one college's queue.
 * <ul>
 *   <li>FEEDBACK: NACTVET's verification results, read a few pages ahead in parallel; national pages are shared for a few hours in
 *       the cache so the next college reading the same year asks NACTVET less.</li>
 *   <li>ENROLMENT: NACTVET's list of the college's enrolled students gives the registration number of each one it registered.</li>
 *   <li>REGISTER: the particulars, then the registration by SVID, per programme in batches; what is sent and answered is kept in
 *       the object store (MinIO); a check at NACTVET follows.</li>
 * </ul>
 */
@Slf4j
@Component
public class NactvetVerifiedJobs implements JobHandler {

    public static final String KIND = "nactvet-verified";
    private static final int STALE_MINUTES = 15;
    private static final int MAX_PAGES = 5000;
    private static final int AHEAD = 3;
    private static final int BATCH = 50;
    private static final Duration PAGE_TTL = Duration.ofHours(6);

    private final JdbcTemplate jdbc;
    private final NactvetGateway nactvet;
    private final NactvetEnrolmentClient enrolment;
    private final NactvetStudentService students;
    private final AuditService audit;
    private final JobBus bus;
    private final SharedCache cache;
    private final ObjectStore store;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final JsonMapper json = JsonMapper.builder().build();
    private final ExecutorService fetchers;
    private volatile int pageSize;
    /** b137: ask NACTVET for this college's applicants only (institution_id), rather than the whole country's pages. */
    private volatile boolean byInstitution;
    /** A page another college read this long before a pull was asked for is still good for it. */
    private final long sharedPageMillis;

    public NactvetVerifiedJobs(JdbcTemplate jdbc, NactvetGateway nactvet, NactvetEnrolmentClient enrolment, @Lazy NactvetStudentService students,
                               AuditService audit, @Lazy JobBus bus, SharedCache cache, ObjectStore store, PlatformTransactionManager txm,
                               @Value("${cims.nactvet.verification.feedback-page-size:500}") int pageSize,
                               @Value("${cims.nactvet.verification.fetchers:4}") int fetchers,
                               @Value("${cims.nactvet.verification.shared-page-minutes:15}") int sharedPageMinutes,
                               @Value("${cims.nactvet.verification.feedback-by-institution:true}") boolean byInstitution) {
        this.byInstitution = byInstitution;
        this.sharedPageMillis = Math.max(0, sharedPageMinutes) * 60_000L;
        this.jdbc = jdbc;
        this.nactvet = nactvet;
        this.enrolment = enrolment;
        this.students = students;
        this.audit = audit;
        this.bus = bus;
        this.cache = cache;
        this.store = store;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
        this.pageSize = Math.max(1, Math.min(pageSize, 1000));
        AtomicInteger n = new AtomicInteger();
        this.fetchers = Executors.newFixedThreadPool(Math.max(1, fetchers), r -> {
            Thread t = new Thread(r, "nactvet-fetch-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    void byInstitution(boolean on) {
        this.byInstitution = on;
    }

    void pageSize(int size) {
        this.pageSize = size;
    }

    @PreDestroy
    void shutdown() {
        fetchers.shutdownNow();
    }

    String busMode() {
        return bus.mode();
    }

    String storeMode() {
        return store.mode();
    }

    String cacheMode() {
        return cache.mode();
    }

    // ------------------------------------------------------------------ the queue

    Long queue(String kind, String year, String intake, String by) {
        // b137: a college with one NACTVET institution id asks for its own applicants only; with several (or none), the country's pages
        String inst = null;
        if (kind.equals("FEEDBACK") && byInstitution) {
            List<String> ids = jdbc.queryForList("""
                    select distinct trim(nactvet_id) from nactvet_institutions where tenant_id = cims_current_tenant() and coalesce(trim(nactvet_id), '') <> ''""",
                    String.class);
            if (ids.size() == 1) inst = ids.get(0);
        }
        return jdbc.queryForObject("""
                insert into nactvet_verified_pulls (tenant_id, kind, academic_year, intake, status, page_size, requested_by_name, institution_id)
                values (cims_current_tenant(), ?, ?, ?, 'QUEUED', ?, ?, ?) returning id""", Long.class, kind, year, intake,
                kind.equals("FEEDBACK") ? pageSize : 100, by, inst);
    }

    void kick(TenantContext.TenantInfo tenant) {
        bus.publish(KIND, tenant, "");
    }

    /** A RUNNING job whose heartbeat stopped died with the server: it is marked failed so it can be resumed. */
    void failStale() {
        write.execute(x -> jdbc.update("""
                update nactvet_verified_pulls set status = 'FAILED', finished_at = now(),
                  message = 'Stopped when the server restarted. Resume to carry on from where it stopped.'
                where status = 'RUNNING' and coalesce(heartbeat_at, started_at, requested_at) < now() - make_interval(mins => ?)""", STALE_MINUTES));
    }

    @Override
    public String kind() {
        return KIND;
    }

    /** Works through the college's queue; one worker per college across instances. */
    @Override
    public void handle(String payload) {
        TenantContext.TenantInfo tenant = TenantContext.require();
        String lock = "nactvet-verified:" + tenant.id();
        Optional<String> token = cache.lock(lock, Duration.ofHours(4));
        if (token.isEmpty()) return;     // another worker has this college's queue
        try {
            drain();
        } finally {
            cache.unlock(lock, token.get());
        }
        // a job queued while this worker was finishing
        Boolean more = read.execute(x -> jdbc.queryForObject("select exists (select 1 from nactvet_verified_pulls where status = 'QUEUED')", Boolean.class));
        if (Boolean.TRUE.equals(more)) kick(tenant);
    }

    private void drain() {
        while (!Thread.currentThread().isInterrupted()) {
            Map<String, Object> next = write.execute(x -> {
                List<Map<String, Object>> q = jdbc.queryForList(
                        "select id, kind from nactvet_verified_pulls where status = 'QUEUED' order by id limit 1 for update skip locked");
                if (q.isEmpty()) return null;
                jdbc.update("""
                        update nactvet_verified_pulls set status = 'RUNNING', started_at = coalesce(started_at, now()), heartbeat_at = now()
                        where id = ?""", q.get(0).get("id"));
                return q.get(0);
            });
            if (next == null) return;
            Long id = ((Number) next.get("id")).longValue();
            try {
                switch ((String) next.get("kind")) {
                    case "ENROLMENT" -> runEnrolment(id);
                    case "REGISTER" -> runRegister(id);
                    default -> runFeedback(id);
                }
            } catch (RuntimeException e) {
                Throwable c = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
                log.warn("NACTVET job {} failed: {}", id, c.getMessage());
                String m = c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage();
                write.execute(x -> jdbc.update("""
                        update nactvet_verified_pulls set status = 'FAILED', finished_at = now(), message = ? where id = ? and status = 'RUNNING'""",
                        (m.length() > 900 ? m.substring(0, 900) : m) + " Resume to carry on from where it stopped.", id));
            }
        }
    }

    private Map<String, Object> job(Long id) {
        return read.execute(x -> jdbc.queryForMap("select * from nactvet_verified_pulls where id = ?", id));
    }

    private boolean running(Long id) {
        return "RUNNING".equals(read.execute(x -> jdbc.queryForObject("select status from nactvet_verified_pulls where id = ?", String.class, id)));
    }

    // ------------------------------------------------------------------ FEEDBACK

    private void runFeedback(Long id) {
        Map<String, Object> p = job(id);
        String year = (String) p.get("academic_year");
        String intake = (String) p.get("intake");
        String sent = p.get("intake_sent") == null ? intake : (String) p.get("intake_sent");
        int size = ((Number) p.get("page_size")).intValue();
        int page = Math.max(1, ((Number) p.get("next_page")).intValue());
        String inst = (String) p.get("institution_id");
        Set<String> refs = refs();
        Set<String> ourKeys = applicantKeys();
        Map<String, Integer> elsewhere = new HashMap<>();
        TenantContext.TenantInfo tenant = TenantContext.require();
        long since = ((java.sql.Timestamp) p.get("requested_at")).getTime() - sharedPageMillis;
        Map<Integer, CompletableFuture<FeedbackPage>> ahead = new HashMap<>();
        try {
            for (int guard = 0; guard < MAX_PAGES; guard++) {
                if (!running(id)) return;
                String asked = sent;
                int pageNo = page;
                CompletableFuture<FeedbackPage> f = ahead.remove(page);
                FeedbackPage fp = f != null ? f.join() : fetch(tenant, since, year, asked, pageNo, size, inst);
                // b137: NACTVET having nothing under the college's institution id on the first page: the country's pages instead, as before
                if (page == 1 && inst != null && fp.totalRecords() == 0 && fp.rows().isEmpty()) {
                    FeedbackPage national = fetch(tenant, since, year, asked, 1, size, null);
                    if (national.totalRecords() > 0 || !national.rows().isEmpty()) {
                        log.info("NACTVET verification {} {}: nothing under institution {}; reading the country's pages", year, asked, inst);
                        inst = null;
                        fp = national;
                        Long pull = id;
                        write.execute(x -> jdbc.update("update nactvet_verified_pulls set institution_id = null where id = ?", pull));
                    }
                }
                // NOAS asks for SEPT; some of NACTVET's services answer to SEPTEMBER: tried once when SEPT gives nothing at all
                if (page == 1 && fp.totalRecords() == 0 && fp.rows().isEmpty() && "SEPT".equals(sent)) {
                    FeedbackPage alt = fetch(tenant, since, year, "SEPTEMBER", 1, size, inst);
                    if (alt.totalRecords() > 0 || !alt.rows().isEmpty()) {
                        sent = "SEPTEMBER";
                        fp = alt;
                    }
                }
                String intakeSent = sent;
                String instSent = inst;
                FeedbackPage got = fp;
                for (int q = page + 1; q <= Math.min(got.totalPages(), page + AHEAD); q++) {
                    int qq = q;
                    ahead.computeIfAbsent(q, k -> CompletableFuture.supplyAsync(() -> fetch(tenant, since, year, intakeSent, qq, size, instSent), fetchers));
                }
                boolean last = got.rows().isEmpty() || page >= got.totalPages();
                write.execute(x -> {
                    int[] counts = storeFeedback(id, year, intake, got.rows(), refs, ourKeys, elsewhere);
                    jdbc.update("""
                            update nactvet_verified_pulls set intake_sent = ?, next_page = ?, total_pages = ?, total_records = ?, heartbeat_at = now(),
                              read_count = read_count + ?, ours_count = ours_count + ?, created_count = created_count + ?, changed_count = changed_count + ?
                            where id = ? and status = 'RUNNING'""", intakeSent, pageNo + 1, got.totalPages(), got.totalRecords(), got.rows().size(),
                            counts[0], counts[1], counts[2], id);
                    return null;
                });
                if (last) break;
                page++;
            }
        } finally {
            ahead.values().forEach(x -> x.cancel(true));
        }
        write.execute(x -> {
            match();
            Integer matched = jdbc.queryForObject("""
                    select count(*) from nactvet_verified_applicants where academic_year = ? and intake = ? and applicant_id is not null""",
                    Integer.class, year, intake);
            String seen = elsewhere.isEmpty() ? null : toJson(top(elsewhere, 10));
            String hint = elsewhere.isEmpty() ? "" : " NACTVET lists " + elsewhere.values().stream().mapToInt(Integer::intValue).sum()
                    + " of this college's applicants under institution id(s) " + String.join(", ", top(elsewhere, 3).keySet())
                    + "; if this college is one of them, ask Msingi to check the college's NACTVET link.";
            int done = jdbc.update("""
                    update nactvet_verified_pulls set status = 'DONE', finished_at = now(), heartbeat_at = now(), matched_count = ?, institutions_seen = cast(? as jsonb),
                      message = case when ours_count = 0 then 'NACTVET''s verification lists none of this college''s applicants for '
                                     || academic_year || ' ' || intake || '.' || ? end
                    where id = ? and status = 'RUNNING'""", matched, seen, hint, id);
            if (done > 0) {
                Map<String, Object> s = jdbc.queryForMap("select read_count, ours_count, created_count, changed_count, requested_by_name from nactvet_verified_pulls where id = ?", id);
                audit.recordAs(null, (String) s.get("requested_by_name"), "NACTVET_VERIFIED_PULLED", "NactvetVerifiedPull", id,
                        Map.of("academicYear", year, "intake", intake, "read", s.get("read_count"), "ours", s.get("ours_count"),
                                "created", s.get("created_count"), "changed", s.get("changed_count"), "matched", matched == null ? 0 : matched));
            }
            return null;
        });
    }

    /**
     * A national page, from the shared cache when another college read it lately (after {@code since}), else from NACTVET (and then
     * shared). A cached value is the time it was read (8 bytes) and the page as gzipped JSON.
     */
    private FeedbackPage fetch(TenantContext.TenantInfo tenant, long since, String year, String intake, int page, int size, String institutionId) {
        // a college's own pages are kept under its institution id; the country's pages stay shared between colleges
        String key = "nactvet:feedback:" + year + ":" + intake + ":" + size + ":" + page + (institutionId == null ? "" : ":i:" + institutionId.toUpperCase(Locale.ROOT));
        Optional<byte[]> hit = cache.get(key);
        if (hit.isPresent() && hit.get().length > 8) {
            try {
                java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(hit.get());
                long readAt = b.getLong();
                if (readAt >= since) {
                    return json.readValue(gunzip(java.util.Arrays.copyOfRange(hit.get(), 8, hit.get().length)), FeedbackPage.class);
                }
            } catch (RuntimeException | IOException e) {
                log.debug("Cached NACTVET page {} unreadable: {}", key, e.getMessage());
            }
        }
        long now = System.currentTimeMillis();
        FeedbackPage fp = TenantContext.callAs(tenant, () -> nactvet.feedbackPage(year, intake, page, size, institutionId));
        try {
            byte[] z = gzip(json.writeValueAsBytes(fp));
            cache.put(key, java.nio.ByteBuffer.allocate(8 + z.length).putLong(now).put(z).array(), PAGE_TTL);
        } catch (RuntimeException | IOException e) {
            log.debug("NACTVET page {} not shared: {}", key, e.getMessage());
        }
        return fp;
    }

    /**
     * Keeps the page's rows of this college in one statement (an upsert from arrays); returns {ours, created, changed}. Rows of the
     * college's applicants listed under another institution are only counted, by institution id, to show a wrong link.
     */
    private int[] storeFeedback(Long pullId, String year, String intake, List<FeedbackRow> rows, Set<String> refs, Set<String> ourKeys,
                                Map<String, Integer> elsewhere) {
        Map<String, FeedbackRow> ours = new LinkedHashMap<>();
        for (FeedbackRow r : rows) {
            String k = key(notBlank(r.userId()) ? r.userId() : r.verificationId());
            if (k.isEmpty()) continue;
            if (r.institutionId() == null || !refs.contains(r.institutionId().trim().toUpperCase(Locale.ROOT))) {
                if (ourKeys.contains(k) || (k.length() > 4 && ourKeys.contains(k.substring(0, k.length() - 4)))) {
                    elsewhere.merge(r.institutionId() == null ? "(none)" : r.institutionId().trim(), 1, Integer::sum);
                }
                continue;
            }
            ours.put(k + "|" + prog(r.programmeId()), r);
        }
        if (ours.isEmpty()) return new int[]{0, 0, 0};
        int n = ours.size();
        String[][] cols = new String[16][n];
        int i = 0;
        for (Map.Entry<String, FeedbackRow> e : ours.entrySet()) {
            FeedbackRow r = e.getValue();
            NactvetGateway.Result res = NactvetGateway.classify(r.status(), r.eligibility());
            String[] v = {e.getKey().substring(0, e.getKey().indexOf('|')), prog(r.programmeId()), cut(r.userId(), 60),
                    cut(notBlank(r.verificationId()) ? r.verificationId() : r.userId(), 80), cut(r.firstName(), 80), cut(r.middleName(), 80), cut(r.surname(), 80), cut(r.sex(), 10),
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

    /**
     * b287: approved applicants NACTVET registered who did not come through CIMS's online application (imported from the old system,
     * admitted before CIMS) are linked to the CIMS student who is the same person: the same NACTVET registration number, else, for a
     * student with no NACTVET number yet, the same first name, surname and date of birth in the same programme, when exactly one
     * student fits. A row already linked keeps its link. Returns how many were linked.
     */
    int linkStudents() {
        int byNumber = jdbc.update("""
                update nactvet_verified_applicants v set student_id = s.id from students s
                where v.student_id is null and v.nactvet_reg_no is not null and s.nactvet_reg_no is not null
                  and upper(s.nactvet_reg_no) = upper(v.nactvet_reg_no)""");
        int byName = jdbc.update("""
                update nactvet_verified_applicants v set student_id = s.id from students s
                where v.student_id is null and v.nactvet_reg_no is not null and v.programme_id is not null and v.date_of_birth is not null
                  and s.nactvet_reg_no is null and s.programme_id = v.programme_id and s.date_of_birth = v.date_of_birth
                  and upper(btrim(s.first_name)) = upper(btrim(v.first_name)) and upper(btrim(s.surname)) = upper(btrim(v.surname))
                  and not exists (select 1 from students o where o.id <> s.id and o.programme_id = s.programme_id and o.date_of_birth = s.date_of_birth
                                  and upper(btrim(o.first_name)) = upper(btrim(s.first_name)) and upper(btrim(o.surname)) = upper(btrim(s.surname)))
                  and not exists (select 1 from nactvet_verified_applicants w where w.id <> v.id and w.student_id = s.id
                                  and upper(coalesce(w.nactvet_reg_no, '')) <> upper(v.nactvet_reg_no))""");
        return byNumber + byName;
    }

    /** Links rows to the college's applicants, programmes, applications and students; rows already linked keep their links. */
    private void match() {
        String applicantKey = " upper(regexp_replace(a.necta_index_number, '[^A-Za-z0-9]', '', 'g'))";
        jdbc.update("""
                update nactvet_verified_applicants v set applicant_id = a.id from applicants a
                where v.applicant_id is null and a.necta_index_number is not null and a.necta_exam_year is not null
                  and""" + applicantKey + " || a.necta_exam_year = v.index_key");
        jdbc.update("""
                update nactvet_verified_applicants v set applicant_id = a.id from applicants a
                where v.applicant_id is null and a.necta_index_number is not null and""" + applicantKey + """
                 = v.index_key
                  and (select count(*) from applicants b where upper(regexp_replace(b.necta_index_number, '[^A-Za-z0-9]', '', 'g')) = v.index_key) = 1""");
        jdbc.update("""
                update nactvet_verified_applicants v set applicant_id = a.id from applicants a
                where v.applicant_id is null and v.date_of_birth is not null and v.first_name is not null and v.surname is not null
                  and a.date_of_birth = v.date_of_birth and upper(a.first_name) = upper(v.first_name) and upper(a.surname) = upper(v.surname)
                  and not exists (select 1 from applicants b where b.id <> a.id and b.date_of_birth = a.date_of_birth
                                  and upper(b.first_name) = upper(a.first_name) and upper(b.surname) = upper(a.surname))""");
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

    // ------------------------------------------------------------------ ENROLMENT: who NACTVET has registered

    /** NACTVET's academic year for an application year and intake: September 2025 is 2025/2026, March 2026 is 2025/2026. */
    static String academicYear(String year, String intake) {
        int y = Integer.parseInt(year);
        return "MARCH".equals(intake) ? (y - 1) + "/" + y : y + "/" + (y + 1);
    }

    private void runEnrolment(Long id) {
        Map<String, Object> p = job(id);
        String year = (String) p.get("academic_year");
        String intake = (String) p.get("intake");
        int size = ((Number) p.get("page_size")).intValue();
        int page = Math.max(1, ((Number) p.get("next_page")).intValue());
        String institution = institutionId();
        if (institution == null) {
            throw new IllegalStateException("This college has no NACTVET institution id, so NACTVET cannot be asked for its students.");
        }
        Set<String> refs = refs();
        String nactvetYear = academicYear(year, intake);
        for (int guard = 0; guard < MAX_PAGES; guard++) {
            if (!running(id)) return;
            NactvetEnrolmentClient.Page ep = enrolment.enrolled(institution, nactvetYear, intake, page, size);
            int pageNo = page;
            boolean last = ep.students().isEmpty() || page >= ep.totalPages();
            write.execute(x -> {
                List<NactvetEnrolmentClient.Enrolled> ours = ep.students().stream()
                        .filter(e -> e.institutionId() == null || refs.contains(e.institutionId().trim().toUpperCase(Locale.ROOT))).toList();
                int found = registeredFound(year, intake, ours);
                tz.co.msingi.cims.registry.nactvet.NactvetEnrolmentRecorder.record(jdbc, ours, nactvetYear, intake);   // b292
                jdbc.update("""
                        update nactvet_verified_pulls set next_page = ?, total_pages = ?, total_records = ?, heartbeat_at = now(),
                          read_count = read_count + ?, ours_count = ours_count + ?, changed_count = changed_count + ?
                        where id = ? and status = 'RUNNING'""", pageNo + 1, ep.totalPages(), ep.totalRecords(), ep.students().size(), ours.size(), found, id);
                return null;
            });
            if (last) break;
            page++;
        }
        write.execute(x -> {
            int linked = linkStudents();   // b287
            // the college's students NACTVET registered: CIMS records the number on the student (confirmed: it can no longer change)
            jdbc.update("""
                    update students s set nactvet_reg_no = v.nactvet_reg_no, nactvet_reg_no_confirmed_at = coalesce(s.nactvet_reg_no_confirmed_at, now()),
                      nactvet_reg_status = 'REGISTERED'
                    from nactvet_verified_applicants v
                    where v.student_id = s.id and v.nactvet_reg_no is not null and s.nactvet_reg_no is null
                      and not exists (select 1 from students o where upper(o.nactvet_reg_no) = upper(v.nactvet_reg_no))""");
            // and a student CIMS already knows NACTVET registered counts as registered on their result
            jdbc.update("""
                    update nactvet_verified_applicants v set nactvet_reg_no = s.nactvet_reg_no, reg_state = 'REGISTERED',
                      registered_at = coalesce(v.registered_at, now())
                    from students s where v.student_id = s.id and v.nactvet_reg_no is null and s.nactvet_reg_no is not null
                      and v.academic_year = ? and v.intake = ?""", year, intake);
            Integer registered = jdbc.queryForObject("""
                    select count(*) from nactvet_verified_applicants where academic_year = ? and intake = ? and outcome = 'VERIFIED'
                      and nactvet_reg_no is not null""", Integer.class, year, intake);
            jdbc.update("""
                    update nactvet_verified_pulls set status = 'DONE', finished_at = now(), heartbeat_at = now(), matched_count = ?,
                      message = case when ours_count = 0 then 'NACTVET''s enrolment list has none of this college''s students for ' || ? || ' ' || intake || '.' end
                    where id = ? and status = 'RUNNING'""", registered, nactvetYear, id);
            audit.recordAs(null, (String) p.get("requested_by_name"), "NACTVET_REGISTRATION_CHECKED", "NactvetVerifiedPull", id,
                    Map.of("academicYear", year, "intake", intake, "registered", registered == null ? 0 : registered, "linkedToStudents", linked));
            return null;
        });
    }

    /**
     * Gives the approved applicants of the year and intake that NACTVET lists as enrolled their registration numbers: by Form Four
     * index number (with or without the exam year), else by first name, surname and date of birth (and the programme when both
     * sides have it). Returns how many were newly found.
     */
    private int registeredFound(String year, String intake, List<NactvetEnrolmentClient.Enrolled> list) {
        if (list.isEmpty()) return 0;
        int n = list.size();
        String[][] cols = new String[7][n];
        for (int i = 0; i < n; i++) {
            NactvetEnrolmentClient.Enrolled e = list.get(i);
            cols[0][i] = cut(e.registrationNumber(), 40);
            cols[1][i] = key(e.indexNumber());
            cols[2][i] = e.firstName() == null ? "" : e.firstName().trim().toUpperCase(Locale.ROOT);
            cols[3][i] = e.surname() == null ? "" : e.surname().trim().toUpperCase(Locale.ROOT);
            cols[4][i] = e.dateOfBirth() == null ? "" : e.dateOfBirth().toString();
            cols[5][i] = prog(e.programmeId());
            cols[6][i] = e.academicYear() == null ? "" : e.academicYear();   // b286
        }
        AtomicInteger found = new AtomicInteger();
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    with e(reg, k, fn, sn, dob, prog, yr) as (select * from unnest(?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[]))
                    update nactvet_verified_applicants v set nactvet_reg_no = e.reg, reg_state = 'REGISTERED', registered_at = coalesce(v.registered_at, now()),
                      nactvet_reg_year = nullif(e.yr, '')
                    from e
                    where v.academic_year = ? and v.intake = ? and v.outcome = 'VERIFIED' and v.nactvet_reg_no is null and e.reg is not null
                      and (e.prog = '' or v.nactvet_programme_id = '' or v.nactvet_programme_id = e.prog)
                      and ((e.k <> '' and (v.index_key = e.k or (length(e.k) >= 9 and left(v.index_key, length(e.k)) = e.k and length(v.index_key) = length(e.k) + 4)))
                           or (e.k = '' and e.dob <> '' and upper(v.first_name) = e.fn and upper(v.surname) = e.sn and v.date_of_birth = e.dob::date))
                      and not exists (select 1 from nactvet_verified_applicants o where upper(o.nactvet_reg_no) = upper(e.reg))
                    returning v.id""");
            for (int c = 0; c < 7; c++) ps.setArray(1 + c, con.createArrayOf("text", cols[c]));
            ps.setString(8, year);
            ps.setString(9, intake);
            return ps;
        }, rs -> {
            found.incrementAndGet();
        });
        // b286: applicants found on an earlier check get the year NACTVET registered them under, from whichever list they are on
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    with e(reg, yr) as (select * from unnest(?::text[], ?::text[]))
                    update nactvet_verified_applicants v set nactvet_reg_year = e.yr
                    from e
                    where e.yr <> '' and v.nactvet_reg_no is not null and upper(v.nactvet_reg_no) = upper(e.reg)
                      and v.nactvet_reg_year is distinct from e.yr""");
            ps.setArray(1, con.createArrayOf("text", cols[0]));
            ps.setArray(2, con.createArrayOf("text", cols[6]));
            return ps;
        });
        return found.get();
    }

    // ------------------------------------------------------------------ what NACTVET's student services take (b252)

    private static final java.util.regex.Pattern REG_NO = java.util.regex.Pattern.compile("registration_number-\\s*([A-Za-z0-9]+/\\d+/\\d{4})");

    /** b258: the registration number in NACTVET's answer ("Successfully enrolled-registration_number-NS2083/0067/2025"), or null. */
    static String registrationNumber(NactvetStudentClient.Answer a) {
        if (a == null || !a.ok() || a.message() == null) return null;
        java.util.regex.Matcher m = REG_NO.matcher(a.message());
        return m.find() ? m.group(1).toUpperCase(java.util.Locale.ROOT) : null;
    }

    /** b255: NACTVET's updatebiodata takes the intake as SEPT or MARCH (its own working request). */
    static String nactvetIntake(String raw) {
        return raw != null && raw.trim().toUpperCase(java.util.Locale.ROOT).startsWith("MAR") ? "MARCH" : "SEPT";
    }

    /** b255: the particulars in NACTVET's terms, the student's own address, region and district included. */
    static NactvetStudentClient.Particulars toNactvet(String verificationId, Particulars q) {
        return new NactvetStudentClient.Particulars(verificationId, q.dateOfBirth().toString(), q.impairment(), q.gender(), q.email(), q.mobile(),
                q.nationality(), q.nextOfKinName(), q.nextOfKinAddress(), q.nextOfKinEmail(), q.nextOfKinPhone(), q.nextOfKinRelationship(),
                q.nextOfKinRegion(), q.address(), q.region(), q.district());
    }

    /** b252: NACTVET's student registration takes the application year as an academic year (2026/2027); the verification lists give 2026. */
    static String academicYear(String year) {
        if (year == null || !year.trim().matches("\\d{4}")) return year;
        int y = Integer.parseInt(year.trim());
        return y + "/" + (y + 1);
    }

    // ------------------------------------------------------------------ TRY ONE (b250)

    public record Attempt(String format, String intake, String answer, boolean crashed, boolean accepted) {
    }

    public record Trial(Long id, String name, String verificationId, List<Attempt> attempts, String chosen, String outcome) {
    }

    /**
     * b250: one applicant's particulars sent to NACTVET in each layout in turn, until NACTVET takes them or answers with a reason of its own
     * (rather than crashing). The layout it takes is kept for the college, and every Register job uses it from then on. Only that one
     * applicant's particulars reach NACTVET; nobody is registered here.
     */
    public Trial tryBiodata(Long verifiedId) {
        List<Candidate> one = read.execute(x -> jdbc.query("select v.id, v.verification_id, v.nactvet_programme_id, v.academic_year, v.intake,"
                + " concat_ws(' ', v.first_name, v.surname) as name," + BIO_COLUMNS + " from nactvet_verified_applicants v" + JOINS
                + " where v.id = ? and" + WAITING + " and" + COMPLETE, (rs, i) -> new Candidate(rs.getLong("id"), rs.getString("verification_id"),
                rs.getString("nactvet_programme_id"), Particulars.from(rs), rs.getString("name") + "|" + rs.getString("academic_year") + "|" + rs.getString("intake")),
                verifiedId));
        if (one.isEmpty()) {
            throw new tz.co.msingi.cims.common.exception.BusinessRuleException("NOT_READY",
                    "Choose an approved applicant who is not registered at NACTVET and whose particulars are complete");
        }
        String account = students.readUserAccount();
        if (account == null) {
            throw new tz.co.msingi.cims.common.exception.BusinessRuleException("NO_ACCOUNT",
                    "Give the college's user account at NACTVET first (Administration › Integrations › NACTVET registration › NACTVET user account)");
        }
        Candidate c = one.get(0);
        String[] meta = c.name().split("\\|");
        String name = meta[0];
        // b255: as NACTVET's own working request: the year as listed (2026), the intake SEPT or MARCH, the college's user account in the heading
        String year = meta[1], intakeText = nactvetIntake(meta[2]);
        NactvetStudentClient.BiodataBatch bio = new NactvetStudentClient.BiodataBatch(c.programmeId(), year, intakeText, List.of(toNactvet(c.verificationId(), c.particulars())), account);
        NactvetStudentClient.BiodataFormat f = NactvetStudentClient.BiodataFormat.ARRAY_WRAPPED;
        NactvetStudentClient.Answer a = call(() -> students.client().updateBiodata(List.of(bio), f));
        boolean crashed = !a.ok() && a.code() == 0;
        List<Attempt> attempts = List.of(new Attempt(f.name(), intakeText, describe(a), crashed, a.ok()));
        String chosen = a.ok() ? f.name() : null;
        String outcome;
        if (a.ok()) {
            long id = c.id();
            String answer = describe(a);
            write.execute(x -> jdbc.update("update nactvet_verified_biodata set sent_at = now(), sent_answer = ? where verified_id = ?", cut(answer, 1000), id));
            outcome = "NACTVET took the particulars. Register sends the others the same way.";
        } else if (crashed) {
            outcome = "NACTVET could not take the particulars: " + describe(a) + ".";
        } else {
            outcome = "NACTVET read the request and answered: " + describe(a) + ". Correct what it says, then try again.";
        }
        String tenantCode = TenantContext.require().code();
        archive("tenant/" + tenantCode + "/nactvet/registration/trials/" + verifiedId + "-" + System.currentTimeMillis() + ".json",
                Map.of("applicant", verifiedId, "biodata", bio, "attempts", attempts, "chosen", String.valueOf(chosen)));
        audit.record("NACTVET_BIODATA_TRIED", "NactvetVerifiedApplicant", verifiedId, Map.of("chosen", String.valueOf(chosen), "attempts", attempts.size()));
        return new Trial(c.id(), name, c.verificationId(), attempts, chosen, outcome);
    }

    // ------------------------------------------------------------------ REGISTER

    private record Candidate(long id, String verificationId, String programmeId, Particulars particulars, String name) {
    }

    private void runRegister(Long id) {
        Map<String, Object> p = job(id);
        String year = (String) p.get("academic_year");
        String intake = (String) p.get("intake");
        String account = students.readUserAccount();
        if (account == null) {
            throw new IllegalStateException("Give the college's user account at NACTVET first (Administration › Integrations › NACTVET registration › NACTVET user account).");
        }
        String tenantCode = TenantContext.require().code();
        // b255: NACTVET's own working layout (a list, each student's "particulars" wrapped), whatever an earlier trial kept
        NactvetStudentClient.BiodataFormat format = NactvetStudentClient.BiodataFormat.ARRAY_WRAPPED;
        List<Candidate> candidates = read.execute(x -> jdbc.query("select v.id, v.verification_id, v.nactvet_programme_id, concat_ws(' ', v.first_name, v.surname) as name,"
                        + BIO_COLUMNS + " from nactvet_verified_applicants v" + JOINS + " where v.academic_year = ? and v.intake = ? and" + WAITING
                        + " and" + COMPLETE + " order by v.nactvet_programme_id, v.id",
                (rs, i) -> new Candidate(rs.getLong("id"), rs.getString("verification_id"), rs.getString("nactvet_programme_id"), Particulars.from(rs),
                        rs.getString("name")), year, intake));
        Map<String, List<Candidate>> byProgramme = new LinkedHashMap<>();
        candidates.forEach(c -> byProgramme.computeIfAbsent(c.programmeId(), k -> new ArrayList<>()).add(c));
        int batches = byProgramme.values().stream().mapToInt(l -> (l.size() + BATCH - 1) / BATCH).sum();   // b257: batches go per programme
        write.execute(x -> jdbc.update("update nactvet_verified_pulls set total_records = ?, total_pages = ?, heartbeat_at = now() where id = ?",
                candidates.size(), batches, id));
        String biodataIntake = nactvetIntake(intake);
        String archivePrefix = "tenant/" + tenantCode + "/nactvet/registration/" + year + "-" + intake + "/job-" + id;
        int batchNo = 0;
        String[] halted = {null};
        outer:
        for (Map.Entry<String, List<Candidate>> e : byProgramme.entrySet()) {
            List<Candidate> all = e.getValue();
            for (int from = 0; from < all.size(); from += BATCH) {
                if (!running(id)) return;
                if (halted[0] != null) break outer;
                List<Candidate> batch = all.subList(from, Math.min(all.size(), from + BATCH));
                batchNo++;
                List<NactvetStudentClient.Particulars> particulars = batch.stream().map(c -> toNactvet(c.verificationId(), c.particulars())).toList();
                String code = e.getKey();   // NACTVET's programme id in full
                NactvetStudentClient.BiodataBatch bio = new NactvetStudentClient.BiodataBatch(code, year, biodataIntake, particulars, account);
                NactvetStudentClient.Answer bioAnswer = call(() -> students.client().updateBiodata(List.of(bio), format));
                // b258: NACTVET answers a registration request with one message, so each applicant goes in a request of their own and gets
                // their own answer (and registration number)
                List<NactvetStudentClient.Registration> registrations = new ArrayList<>();
                List<NactvetStudentClient.Answer> regAnswers = new ArrayList<>();
                for (Candidate c : batch) {
                    NactvetStudentClient.Registration r = new NactvetStudentClient.Registration(c.verificationId(), code, intake, year);   // b257: the year as listed
                    registrations.add(r);
                    if (!bioAnswer.ok()) {
                        regAnswers.add(new NactvetStudentClient.Answer(0, "Not sent: NACTVET did not take the particulars (" + describe(bioAnswer) + ")"));
                    } else {
                        if (!running(id)) return;
                        regAnswers.add(call(() -> students.client().register(account, List.of(r))));
                    }
                }
                List<Map<String, Object>> regLog = new ArrayList<>();
                for (int k = 0; k < registrations.size(); k++) {
                    regLog.add(Map.of("svid", nz(registrations.get(k).verificationId()), "code", regAnswers.get(k).code(), "message", nz(regAnswers.get(k).message())));
                }
                // b249: NACTVET failing the first batch as a service (HTTP error, wrong key, no answer) fails every batch the same way: stop there,
                // leaving the other applicants ready to send rather than marking them all "not taken"
                if (batchNo == 1 && !bioAnswer.ok() && bioAnswer.code() == 0) halted[0] = describe(bioAnswer);
                String key = archivePrefix + "/batch-" + batchNo + ".json";
                String archived = archive(key, Map.of("job", id, "batch", batchNo, "programmeId", e.getKey(), "applicationYear", year, "intake", intake,
                        "uploadUser", account, "biodata", bio, "biodataAnswer", Map.of("code", bioAnswer.code(), "message", nz(bioAnswer.message())),
                        "registrations", regLog));
                long[] ids = batch.stream().mapToLong(Candidate::id).toArray();
                write.execute(x -> {
                    Long[] boxed = java.util.Arrays.stream(ids).boxed().toArray(Long[]::new);
                    if (bioAnswer.ok()) {
                        jdbc.update(con -> {
                            PreparedStatement ps = con.prepareStatement(
                                    "update nactvet_verified_biodata set sent_at = now(), sent_answer = ? where verified_id = any(?)");
                            ps.setString(1, cut(describe(bioAnswer), 1000));
                            ps.setArray(2, con.createArrayOf("bigint", boxed));
                            return ps;
                        });
                    }
                    int ok = 0;
                    for (int k = 0; k < batch.size(); k++) {
                        NactvetStudentClient.Answer ans = regAnswers.get(k);
                        if (ans.ok()) ok++;
                        String regNo = registrationNumber(ans);
                        long vid = batch.get(k).id();
                        jdbc.update("""
                                update nactvet_verified_applicants set reg_state = ?, reg_answer = ?, reg_sent_at = now(), reg_job_id = ?
                                where id = ? and reg_state in ('NOT_SENT', 'FAILED')""", ans.ok() ? "SENT" : "FAILED", cut(describe(ans), 1000), id, vid);
                        if (regNo != null) {
                            // b258: NACTVET gave this applicant's registration number in its answer: recorded at once (the check at NACTVET confirms it)
                            jdbc.update("""
                                    update nactvet_verified_applicants v set nactvet_reg_no = ?, reg_state = 'REGISTERED', registered_at = coalesce(v.registered_at, now())
                                    where v.id = ? and v.nactvet_reg_no is null
                                      and not exists (select 1 from nactvet_verified_applicants o where o.id <> v.id and upper(o.nactvet_reg_no) = upper(?))""",
                                    regNo, vid, regNo);
                        }
                    }
                    jdbc.update("""
                            update nactvet_verified_pulls set heartbeat_at = now(), next_page = next_page + 1, read_count = read_count + ?,
                              ours_count = ours_count + ?, changed_count = changed_count + ?, matched_count = coalesce(matched_count, 0) + ?, archive_key = ?
                            where id = ? and status = 'RUNNING'""", batch.size(), ok, batch.size() - ok,
                            bioAnswer.ok() ? batch.size() : 0, archived == null ? null : archivePrefix, id);
                    return null;
                });
            }
        }
        write.execute(x -> {
            Map<String, Object> s = jdbc.queryForMap("select ours_count, changed_count from nactvet_verified_pulls where id = ?", id);
            int sent = ((Number) s.get("ours_count")).intValue(), failed = ((Number) s.get("changed_count")).intValue();
            String message;
            if (halted[0] != null) {
                message = "Stopped after the first " + failed + ": NACTVET did not take the particulars (" + halted[0] + "). The other "
                        + Math.max(0, candidates.size() - failed) + " were not sent and stay ready. Run Register again once NACTVET accepts the college's key and particulars.";
            } else if (sent == 0) {
                String usual = jdbc.queryForList("""
                        select reg_answer from nactvet_verified_applicants where reg_job_id = ? and reg_state = 'FAILED' and reg_answer is not null
                        group by reg_answer order by count(*) desc limit 1""", String.class, id).stream().findFirst().orElse("see each applicant");
                message = "Nothing was registered: " + failed + " not taken. NACTVET's answer: " + usual;
            } else {
                message = sent + " sent to NACTVET" + (failed > 0 ? ", " + failed + " not taken (see each applicant)" : "")
                        + ". Their registration numbers appear once NACTVET registers them: CIMS checks at NACTVET now, and the check can be run again later.";
            }
            jdbc.update("""
                    update nactvet_verified_pulls set status = 'DONE', finished_at = now(), heartbeat_at = now(), message = ?
                    where id = ? and status = 'RUNNING'""", message.length() > 1000 ? message.substring(0, 1000) : message, id);
            audit.recordAs(null, (String) p.get("requested_by_name"), "NACTVET_REGISTRATION_SENT", "NactvetVerifiedPull", id,
                    Map.of("academicYear", year, "intake", intake, "sent", sent, "failed", failed));
            if (sent > 0) {
                jdbc.update("""
                        insert into nactvet_verified_pulls (tenant_id, kind, academic_year, intake, status, page_size, requested_by_name)
                        values (cims_current_tenant(), 'ENROLMENT', ?, ?, 'QUEUED', 100, ?) on conflict do nothing""", year, intake, p.get("requested_by_name"));
            }
            return null;
        });
    }

    private NactvetStudentClient.Answer call(java.util.function.Supplier<NactvetStudentClient.Answer> request) {
        try {
            NactvetStudentClient.Answer a = request.get();
            return a == null ? new NactvetStudentClient.Answer(0, "NACTVET gave no answer") : a;
        } catch (NactvetUnavailableException e) {
            return new NactvetStudentClient.Answer(0, e.getMessage());
        }
    }

    /** Keeps what was sent and answered in the object store; the key, or null when it could not be kept (the job goes on). */
    private String archive(String key, Object content) {
        try {
            store.put(key, json.writeValueAsBytes(content), "application/json");
            return key;
        } catch (RuntimeException e) {
            log.warn("NACTVET exchange {} not kept in the object store: {}", key, e.getMessage());
            return null;
        }
    }

    private static String describe(NactvetStudentClient.Answer a) {
        return (a.code() == 0 ? "" : a.code() + " · ") + nz(a.message());
    }

    // ------------------------------------------------------------------ helpers

    /** The college's NACTVET ids, in capitals: its applicants' rows carry one of them as institution_id. */
    Set<String> refs() {
        Set<String> refs = new HashSet<>();
        read.execute(x -> {
            for (Map<String, Object> r : jdbc.queryForList("select nactvet_id, code, nactvet_key from nactvet_institutions where tenant_id = cims_current_tenant()")) {
                r.values().forEach(v -> { if (v != null && !v.toString().isBlank()) refs.add(v.toString().trim().toUpperCase(Locale.ROOT)); });
            }
            return null;
        });
        return refs;
    }

    private String institutionId() {
        return read.execute(x -> jdbc.queryForList("select nactvet_id from nactvet_institutions where tenant_id = cims_current_tenant() and nactvet_id is not null",
                String.class).stream().findFirst().orElse(null));
    }

    /** The college's applicants' index numbers in letters and digits, with and without the exam year. */
    private Set<String> applicantKeys() {
        Set<String> keys = new HashSet<>();
        read.execute(x -> {
            jdbc.query("select necta_index_number, necta_exam_year from applicants where necta_index_number is not null", rs -> {
                String k = key(rs.getString(1));
                keys.add(k);
                if (rs.getObject(2) != null) keys.add(k + rs.getInt(2));
            });
            return null;
        });
        return keys;
    }

    private static Map<String, Integer> top(Map<String, Integer> counts, int n) {
        Map<String, Integer> out = new LinkedHashMap<>();
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(n).forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    private String toJson(Object o) {
        return new String(json.writeValueAsBytes(o), StandardCharsets.UTF_8);
    }

    /** An index number in letters and digits only, in capitals: S0101/0001/2020 and s0101.0001.2020 are the same. */
    static String key(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static String prog(String id) {
        String t = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        return t.length() > 64 ? t.substring(0, 64) : t;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String cut(String s, int max) {
        if (!notBlank(s)) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(data);
        }
        return out.toByteArray();
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        try (GZIPInputStream z = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return z.readAllBytes();
        }
    }
}
