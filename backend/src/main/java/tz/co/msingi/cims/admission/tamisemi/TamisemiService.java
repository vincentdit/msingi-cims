package tz.co.msingi.cims.admission.tamisemi;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.Csv;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.integration.tamisemi.TamisemiClient;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.imports.ImportService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * TAMISEMI selections (FR-INT-08, BR-08), live through NACTVET as NOAS reads them. NACTVET answers every student TAMISEMI selected in
 * the country for a year, page by page, so the reading runs in the background and keeps the college's own (by its NACTVET institution
 * id), each matched to a CIMS programme by NACTVET programme ID. The Admissions Officer then puts them through the same checked import
 * as a selections file (Data import › Selections) for an admission window: students with a problem are left out and listed, someone
 * else signs off, and applicant accounts and SELECTED applications are created with an SMS to each student.
 */
@Slf4j
@Service
public class TamisemiService {

    static final ZoneId EAT = ZoneId.of("Africa/Dar_es_Salaam");
    public static final int PAGE_SIZE = 100;
    private static final long STALE_HOURS = 6;

    private final TamisemiClient tamisemi;
    private final ImportService imports;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ProgrammeRepository programmes;
    private final NactvetCurriculumImporter curricula;
    private final TransactionTemplate write, read;
    private int pageSize = PAGE_SIZE;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tamisemi-selections");
        t.setDaemon(true);
        return t;
    });

    public TamisemiService(TamisemiClient tamisemi, ImportService imports, JdbcTemplate jdbc, AuditService audit, ProgrammeRepository programmes,
                           NactvetCurriculumImporter curricula, PlatformTransactionManager txm) {
        this.tamisemi = tamisemi;
        this.imports = imports;
        this.jdbc = jdbc;
        this.audit = audit;
        this.programmes = programmes;
        this.curricula = curricula;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** For tests: smaller pages. */
    void pageSize(int n) {
        this.pageSize = n;
    }

    public record Scan(Long id, int year, String status, String institutionRef, int pageNumber, Integer totalPages, Long totalRecords, int read,
                       int ours, int ready, String message, String startedByName, OffsetDateTime startedAt, OffsetDateTime finishedAt,
                       Long importBatchId, String importBatchNo, String importStatus) {
    }

    public record Line(Long id, String outcome, String indexNumber, String name, String sex, String dateOfBirth, String phone, String programmeName,
                       String programmeCode, String region, String district) {
    }

    public record Brought(Long importBatchId, String batchNo, int rows, List<String> left) {
    }

    /** A selections import made from TAMISEMI (the history the TAMISEMI tab shows). */
    public record Fetch(Long id, int year, int selections, Long importBatchId, String batchNo, String summary, String doneByName, OffsetDateTime doneAt) {
    }

    // ------------------------------------------------------------------ reading NACTVET's list

    /** Starts reading TAMISEMI's selections for the year (this year when not given) in the background. */
    public Scan start(Integer yearIn) {
        int year = yearIn != null ? yearIn : LocalDate.now(EAT).getYear();
        if (year < 2015 || year > LocalDate.now(EAT).getYear() + 1) throw new BusinessRuleException("YEAR_INVALID", "Choose a year from 2015 to next year");
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        Long userId = CurrentUser.id().orElse(null);
        String by = CurrentUser.name();
        Object[] made = write.execute(x -> {
            jdbc.update("""
                    update tamisemi_scans set status = 'FAILED', message = 'Stopped when the server restarted', finished_at = now()
                    where status = 'RUNNING' and started_at < now() - make_interval(hours => ?)""", (int) STALE_HOURS);
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from tamisemi_scans where status = 'RUNNING')", Boolean.class))) {
                throw new BusinessRuleException("SCAN_RUNNING", "CIMS is already reading TAMISEMI's selections: wait for it to finish or stop it");
            }
            Set<String> refs = new HashSet<>();
            String id = null;
            for (Map<String, Object> r : jdbc.queryForList("select nactvet_id, code, nactvet_key from nactvet_institutions where tenant_id = cims_current_tenant()")) {
                for (String k : List.of("nactvet_id", "code", "nactvet_key")) {
                    if (r.get(k) != null && !r.get(k).toString().isBlank()) refs.add(r.get(k).toString().trim().toUpperCase(Locale.ROOT));
                }
                if (r.get("nactvet_id") != null) id = r.get("nactvet_id").toString().trim();
            }
            if (id == null) {
                throw new BusinessRuleException("NOT_LINKED_TO_NACTVET", "This college is not linked to its NACTVET institution record, so CIMS cannot tell"
                        + " its selected students from others. Msingi links it in the console: Institutions › this college › Programmes from NACTVET.");
            }
            Map<String, String[]> byNactvetId = new HashMap<>();
            for (Programme p : programmes.findAll()) {
                curricula.nactvetIdOf(p).ifPresent(pid -> byNactvetId.put(pid.toLowerCase(Locale.ROOT), new String[]{p.getCode(), p.getName()}));
            }
            Long scanId = jdbc.queryForObject("""
                    insert into tamisemi_scans (tenant_id, year, status, institution_ref, started_by_name) values (cims_current_tenant(), ?, 'RUNNING', ?, ?)
                    returning id""", Long.class, year, id, by);
            return new Object[]{scanId, refs, byNactvetId};
        });
        Long scanId = (Long) made[0];
        @SuppressWarnings("unchecked") Set<String> refs = (Set<String>) made[1];
        @SuppressWarnings("unchecked") Map<String, String[]> byNactvetId = (Map<String, String[]>) made[2];
        executor.submit(() -> TenantContext.runAs(tenant, () -> run(scanId, year, refs, byNactvetId, userId, by)));
        return scan(scanId);
    }

    private void run(Long scanId, int year, Set<String> refs, Map<String, String[]> byNactvetId, Long userId, String by) {
        try {
            Set<String> seen = new HashSet<>();
            int page = 1;
            while (true) {
                if (!"RUNNING".equals(read.execute(x -> jdbc.queryForObject("select status from tamisemi_scans where id = ?", String.class, scanId)))) return;
                TamisemiClient.Page p = tamisemi.received(year, page, pageSize);
                List<TamisemiClient.Selected> ours = p.students().stream()
                        .filter(s -> s.institutionId() != null && refs.contains(s.institutionId().trim().toUpperCase(Locale.ROOT)))
                        .filter(s -> seen.add(s.username().trim().toUpperCase(Locale.ROOT))).toList();
                int pageNo = page;
                write.executeWithoutResult(x -> {
                    int ready = 0;
                    for (TamisemiClient.Selected s : ours) {
                        String[] prog = s.programmeId() == null ? null : byNactvetId.get(s.programmeId().trim().toLowerCase(Locale.ROOT));
                        if (prog != null) ready++;
                        String[] names = split(s.fullName());
                        jdbc.update("""
                                insert into tamisemi_lines (tenant_id, scan_id, outcome, index_number, full_name, first_name, middle_name, surname, sex,
                                  date_of_birth, phone, email, region, district, nactvet_programme_id, programme_name, programme_code)
                                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                                scanId, prog == null ? "NO_PROGRAMME" : "READY", cut(s.username().trim().toUpperCase(Locale.ROOT), 40), cut(s.fullName(), 200),
                                cut(names[0], 60), cut(names[1], 60), cut(names[2], 60), cut(sex(s.sex()), 10), cut(s.dateOfBirth(), 20), cut(s.phone(), 30),
                                cut(s.email(), 150), cut(s.region(), 100), cut(s.district(), 100), cut(s.programmeId(), 80),
                                cut(prog == null ? s.programmeName() : prog[1], 250), prog == null ? null : prog[0]);
                    }
                    jdbc.update("""
                            update tamisemi_scans set page_number = ?, total_pages = ?, total_records = ?, read = read + ?, ours = ours + ?, ready = ready + ?
                            where id = ?""", pageNo, p.totalPages(), p.totalRecords(), p.students().size(), ours.size(), ready, scanId);
                });
                if (p.students().isEmpty() || page >= p.totalPages()) break;
                page++;
            }
            write.executeWithoutResult(x -> {
                jdbc.update("update tamisemi_scans set status = 'DONE', finished_at = now() where id = ? and status = 'RUNNING'", scanId);
                Map<String, Object> c = jdbc.queryForMap("select read, ours, ready from tamisemi_scans where id = ?", scanId);
                audit.recordAs(userId, by, "TAMISEMI_SELECTIONS_READ", "TamisemiScan", scanId, Map.of("year", year, "read", c.get("read"),
                        "ours", c.get("ours"), "ready", c.get("ready")));
            });
        } catch (RuntimeException e) {
            log.warn("TAMISEMI reading {} failed: {}", scanId, e.getMessage());
            String m = e instanceof NactvetUnavailableException ? e.getMessage() : "The reading stopped: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            write.executeWithoutResult(x -> jdbc.update("update tamisemi_scans set status = 'FAILED', message = ?, finished_at = now() where id = ? and status = 'RUNNING'",
                    cut(m, 1000), scanId));
        }
    }

    public Scan latest() {
        Long id = read.execute(x -> jdbc.queryForList("select id from tamisemi_scans order by started_at desc, id desc limit 1", Long.class)
                .stream().findFirst().orElse(null));
        return id == null ? null : scan(id);
    }

    public Scan scan(Long id) {
        return read.execute(x -> jdbc.query("""
                select s.*, b.batch_no, b.status as import_status from tamisemi_scans s left join import_batches b on b.id = s.import_batch_id where s.id = ?""", rs -> {
            if (!rs.next()) throw new NotFoundException("Reading of TAMISEMI selections", id);
            return new Scan(rs.getLong("id"), rs.getInt("year"), rs.getString("status"), rs.getString("institution_ref"), rs.getInt("page_number"),
                    rs.getObject("total_pages", Integer.class), rs.getObject("total_records", Long.class), rs.getInt("read"), rs.getInt("ours"),
                    rs.getInt("ready"), rs.getString("message"), rs.getString("started_by_name"), rs.getObject("started_at", OffsetDateTime.class),
                    rs.getObject("finished_at", OffsetDateTime.class), rs.getObject("import_batch_id", Long.class), rs.getString("batch_no"),
                    rs.getString("import_status"));
        }, id));
    }

    public List<Line> lines(Long scanId) {
        return read.execute(x -> jdbc.query("""
                select id, outcome, index_number, coalesce(nullif(trim(concat_ws(' ', first_name, middle_name, surname)), ''), full_name), sex, date_of_birth, phone,
                       programme_name, programme_code, region, district
                from tamisemi_lines where scan_id = ? order by outcome desc, programme_code, index_number""",
                (rs, i) -> new Line(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11)), scanId));
    }

    public Scan stop(Long id) {
        write.executeWithoutResult(x -> jdbc.update("update tamisemi_scans set status = 'STOPPED', message = ?, finished_at = now() where id = ? and status = 'RUNNING'",
                "Stopped by " + CurrentUser.name(), id));
        return scan(id);
    }

    // ------------------------------------------------------------------ into Data import

    /**
     * The college's selected students with a programme in CIMS, as a selections import for the admission window, from TAMISEMI. Students
     * with a problem (no date of birth or phone, the programme not offered in the window, already applied or a student) are left out and
     * listed, so the file can be signed off.
     */
    public Brought bringIn(Long scanId, Long windowId) {
        if (windowId == null) throw new BusinessRuleException("WINDOW_REQUIRED", "Choose the admission window the selected students join");
        Scan sc = scan(scanId);
        if (!"DONE".equals(sc.status())) throw new BusinessRuleException("SCAN_NOT_DONE", "Wait for the reading of TAMISEMI's selections to finish");
        if (sc.importBatchId() != null && "VALIDATED".equals(sc.importStatus())) {
            throw new BusinessRuleException("ALREADY_BROUGHT", "These students are already in Data import file " + sc.importBatchNo() + ": sign it off or discard it there first");
        }
        List<String> left = new ArrayList<>();
        List<Map<String, String>> rows = read.execute(x -> {
            Map<String, Integer> missing = new TreeMap<>();
            List<Map<String, String>> out = new ArrayList<>();
            jdbc.query("select * from tamisemi_lines where scan_id = ? order by programme_code, index_number", rs -> {
                if (!"READY".equals(rs.getString("outcome"))) {
                    missing.merge(rs.getString("programme_name") == null ? "a programme NACTVET did not name" : rs.getString("programme_name"), 1, Integer::sum);
                    return;
                }
                Map<String, String> r = new LinkedHashMap<>();
                r.put("index_number", rs.getString("index_number"));
                r.put("exam_year", "");
                r.put("first_name", rs.getString("first_name"));
                r.put("middle_name", rs.getString("middle_name"));
                r.put("surname", rs.getString("surname"));
                r.put("sex", rs.getString("sex"));
                r.put("date_of_birth", rs.getString("date_of_birth"));
                r.put("nationality", "Tanzanian");
                r.put("phone", rs.getString("phone"));
                r.put("programme_code", rs.getString("programme_code"));
                r.put("reference", "TAMISEMI " + sc.year());
                out.add(r);
            }, scanId);
            missing.forEach((name, n) -> left.add(n + (n == 1 ? " student" : " students") + " of " + name + ": the programme is not in CIMS"
                    + " (or has no NACTVET programme ID)"));
            return out;
        });
        if (rows.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_BRING", left.isEmpty() ? "TAMISEMI selected none of this college's students in " + sc.year()
                    : "None can be brought in: " + String.join("; ", left));
        }
        ImportService.Checked checked = imports.precheck(ImportService.Kind.SELECTIONS, csv(rows), windowId);
        Map<Integer, List<String>> problems = new TreeMap<>();
        checked.errors().forEach(p -> problems.computeIfAbsent(p.row(), k -> new ArrayList<>()).add(p.field() + ": " + p.message()));
        List<Map<String, String>> clean = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            List<String> wrong = problems.get(i + 2);                    // row 1 is the header
            if (wrong == null) clean.add(rows.get(i));
            else left.add(rows.get(i).get("index_number") + " " + rows.get(i).get("first_name") + " " + rows.get(i).get("surname")
                    + " (" + String.join("; ", wrong) + ")");
        }
        if (clean.isEmpty()) throw new BusinessRuleException("NOTHING_TO_BRING", "None can be brought in: " + String.join("; ", left));
        ImportService.BatchView b = imports.upload(ImportService.Kind.SELECTIONS, "TAMISEMI selections " + sc.year() + ".csv", csv(clean), windowId, "TAMISEMI");
        String summary = clean.size() + " selected student(s) from TAMISEMI through NACTVET" + (left.isEmpty() ? "" : "; " + left.size() + " left out");
        write.executeWithoutResult(x -> {
            jdbc.update("update tamisemi_scans set import_batch_id = ? where id = ?", b.id(), scanId);
            jdbc.update("""
                    insert into external_exchanges (tenant_id, system, kind, external_ref, sent, accepted, summary, import_batch_id, done_by_name)
                    values (cims_current_tenant(), 'TAMISEMI', 'SELECTIONS', ?, ?, ?, ?, ?, ?)""",
                    sc.institutionRef() + "/" + sc.year(), rows.size(), clean.size(), cut(summary, 500), b.id(), CurrentUser.name());
            audit.record("TAMISEMI_SELECTIONS_FETCHED", "ImportBatch", b.id(), Map.of("year", sc.year(), "selections", clean.size(), "leftOut", left.size()));
        });
        return new Brought(b.id(), b.batchNo(), clean.size(), left);
    }

    public List<Fetch> history() {
        return read.execute(x -> jdbc.query("""
                select e.id, e.external_ref, e.sent, e.import_batch_id, b.batch_no, e.summary, e.done_by_name, e.done_at
                from external_exchanges e left join import_batches b on b.id = e.import_batch_id
                where e.system = 'TAMISEMI' order by e.done_at desc limit 20""",
                (rs, i) -> new Fetch(rs.getLong(1), year(rs.getString(2)), rs.getInt(3), rs.getObject(4, Long.class), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getObject(8, OffsetDateTime.class))));
    }

    // ------------------------------------------------------------------ helpers

    private static final List<String> COLUMNS = List.of("index_number", "exam_year", "first_name", "middle_name", "surname", "sex", "date_of_birth",
            "nationality", "phone", "programme_code", "reference");

    private static byte[] csv(List<Map<String, String>> rows) {
        StringBuilder b = new StringBuilder(Csv.line(COLUMNS.toArray()));
        Function<String, Object> blank = v -> v == null ? "" : v;
        for (Map<String, String> r : rows) b.append(Csv.line(COLUMNS.stream().map(k -> blank.apply(r.get(k))).toArray()));
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** First name, middle names, surname from NACTVET's full name ("ASHA JUMA MWINYI"), in title case. */
    static String[] split(String full) {
        if (full == null || full.isBlank()) return new String[]{null, null, null};
        String[] w = full.trim().replaceAll("\\s+", " ").split(" ");
        for (int i = 0; i < w.length; i++) w[i] = title(w[i]);
        if (w.length == 1) return new String[]{w[0], null, w[0]};
        String middle = w.length > 2 ? String.join(" ", java.util.Arrays.copyOfRange(w, 1, w.length - 1)) : null;
        return new String[]{w[0], middle, w[w.length - 1]};
    }

    private static String title(String s) {
        if (s.isEmpty()) return s;
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        boolean up = true;
        for (char c : lower.toCharArray()) {
            b.append(up ? Character.toUpperCase(c) : c);
            up = c == '-' || c == '\'';
        }
        return b.toString();
    }

    private static String sex(String s) {
        if (s == null || s.isBlank()) return null;
        char c = Character.toUpperCase(s.trim().charAt(0));
        return c == 'M' || c == 'F' ? String.valueOf(c) : s.trim();
    }

    private static int year(String ref) {
        try {
            return Integer.parseInt(ref.substring(ref.lastIndexOf('/') + 1));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String cut(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n);
    }
}
