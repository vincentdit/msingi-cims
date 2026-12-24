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
    private final tz.co.msingi.cims.platform.imports.ImportService imports;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nactvet-numbers");
        t.setDaemon(true);
        return t;
    });

    public NactvetNumberService(JdbcTemplate jdbc, NactvetEnrolmentClient nactvet, AcademicYearRepository years, AuditService audit,
                                tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository programmes, NactvetCurriculumImporter curricula,
                                tz.co.msingi.cims.platform.imports.ImportService imports, PlatformTransactionManager txm) {
        this.imports = imports;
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

    /** NEW_LEVEL (b289): a CIMS student NACTVET lists in a higher-level programme for the year: brought in as a new record at that level. */
    public enum Outcome { FILLED, SUGGESTED, DIFFERENT, TAKEN, NOT_IN_CIMS, NEW_LEVEL, EARLIER_LEVEL }

    public record Scan(Long id, String academicYear, String intake, String status, String institutionRef, Boolean filteredByNactvet, int pageNumber,
                       Integer totalPages, Long totalRecords, int read, int ours, int filled, int same, String message, String startedByName,
                       OffsetDateTime startedAt, OffsetDateTime finishedAt, Long importBatchId, String importStatus, Integer importErrorRows) {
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
                        String nactvetProgrammeId, int awardLevel) {
    }

    /** b289: NACTVET lists the student in another programme of a higher NTA level than the CIMS record's programme leads to. */
    /**
     * b464: NACTVET lists the student, in this (earlier) year, at a level below the one CIMS has them at, in another programme, and no
     * record of theirs in CIMS is at that level yet: the level before, brought in as completed.
     */
    private boolean earlierLevel(Ours ours, Enrolled e, String number) {
        if (!earlierLevel(ours.nactvetProgrammeId(), ours.awardLevel(), e.programmeId(), e.level())) return false;
        int theirs = levelNumber(e.level());
        return Boolean.FALSE.equals(jdbc.queryForObject("""
                select exists (select 1 from students s join programmes p on p.id = s.programme_id
                               where (upper(s.nactvet_reg_no) = ? or upper(s.earlier_nactvet_reg_no) = ?) and p.award_level = ?)""",
                Boolean.class, number, number, theirs));
    }

    static boolean earlierLevel(String ourNactvetProgrammeId, int ourAwardLevel, String theirProgrammeId, String theirLevel) {
        if (theirProgrammeId == null || ourNactvetProgrammeId == null || theirProgrammeId.equalsIgnoreCase(ourNactvetProgrammeId)) return false;
        int theirs = levelNumber(theirLevel);
        return theirs > 0 && ourAwardLevel > 0 && theirs < ourAwardLevel;
    }

    private static int levelNumber(String level) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(level == null ? "" : level);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    static boolean newLevel(String ourNactvetProgrammeId, int ourAwardLevel, String theirProgrammeId, String theirLevel) {
        if (theirProgrammeId == null || ourNactvetProgrammeId == null || theirProgrammeId.equalsIgnoreCase(ourNactvetProgrammeId)) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(theirLevel == null ? "" : theirLevel);
        return m.find() && ourAwardLevel > 0 && Integer.parseInt(m.group(1)) > ourAwardLevel;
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
        return tx(read, x -> jdbc.query("""
                select n.*, b.status as import_status, b.error_rows as import_error_rows from nactvet_number_scans n left join import_batches b on b.id = n.import_batch_id where n.id = ?""", rs -> {
            if (!rs.next()) throw new NotFoundException("NACTVET number scan", id);
            return new Scan(rs.getLong("id"), rs.getString("academic_year"), rs.getString("intake"), rs.getString("status"), rs.getString("institution_ref"),
                    (Boolean) rs.getObject("filtered_by_nactvet"), rs.getInt("page_number"), (Integer) rs.getObject("total_pages"),
                    (Long) rs.getObject("total_records"), rs.getInt("read_count"), rs.getInt("ours_count"), rs.getInt("filled"), rs.getInt("same"),
                    rs.getString("message"), rs.getString("started_by_name"), time(rs.getTimestamp("started_at")), time(rs.getTimestamp("finished_at")),
                    (Long) rs.getObject("import_batch_id", Long.class), rs.getString("import_status"),
                    (Integer) rs.getObject("import_error_rows", Integer.class));
        }, id));
    }

    public List<Line> lines(Long scanId) {
        return tx(read, x -> jdbc.query("""
                select l.*, s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname) as name, s.nactvet_reg_no as now_reg_no
                from nactvet_number_lines l left join students s on s.id = l.student_id where l.scan_id = ?
                order by case l.outcome when 'SUGGESTED' then 0 when 'DIFFERENT' then 1 when 'TAKEN' then 2 when 'NEW_LEVEL' then 3 when 'NOT_IN_CIMS' then 4 else 5 end, l.id""",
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

    // ------------------------------------------------------------------ bringing students CIMS does not have into CIMS

    public record Brought(Long batchId, String batchNo, int rows, int errorRows, List<String> left,
                          tz.co.msingi.cims.platform.imports.LeftOut.Report leftOut, int completed) {
    }

    /**
     * The students the scan found at NACTVET but not in CIMS, as a Students import (Administration › Data import): NACTVET's number as
     * both the registration number and the NACTVET number, names, sex, date of birth, the CIMS programme with the same NACTVET
     * programme id, the year of study from the NTA level, the entry year and the intake. The import is checked and signed off by
     * someone other than the person who made it, as every import is. Students whose programme is not in CIMS are left out and listed.
     */
    public Brought bringIn(Long scanId) {
        Map<String, Object> scan = tx(read, x -> jdbc.queryForMap("select academic_year, intake, status, import_batch_id from nactvet_number_scans where id = ?", scanId));
        if (!"DONE".equals(scan.get("status"))) throw new BusinessRuleException("SCAN_NOT_DONE", "Wait for the reading of NACTVET's list to finish");
        if (scan.get("import_batch_id") != null) {
            Long earlier = ((Number) scan.get("import_batch_id")).longValue();
            Map<String, Object> b = tx(read, x -> jdbc.queryForMap("select status, error_rows from import_batches where id = ?", earlier));
            if ("VALIDATED".equals(b.get("status"))) {
                // a file with problems cannot be signed off: it is replaced by one without the students who have problems
                if (((Number) b.get("error_rows")).intValue() > 0) imports.discard(earlier);
                else throw new BusinessRuleException("ALREADY_BROUGHT", "These students are already in a Data import file: sign it off or discard it there first");
            }
        }
        String year = (String) scan.get("academic_year");
        int firstYear = Integer.parseInt(year.substring(0, 4));
        List<String> left = new ArrayList<>();
        List<Map<String, String>> rows = tx(read, x -> {
            Map<String, tz.co.msingi.cims.academic.domain.Programme> byNactvetId = new HashMap<>();
            programmes.findAll().forEach(p -> curricula.nactvetIdOf(p).ifPresent(id -> byNactvetId.put(id.toLowerCase(Locale.ROOT), p)));
            int month = "MARCH".equals(scan.get("intake")) ? 3 : 9;
            String intakeCode = jdbc.queryForList("select code from intakes where start_month = ? and active order by id limit 1", String.class, month)
                    .stream().findFirst().orElse(null);
            if (intakeCode == null) {
                throw new BusinessRuleException("NO_INTAKE", "Add the " + (month == 3 ? "March" : "September") + " intake on the academic calendar first");
            }
            List<Map<String, String>> out = new ArrayList<>();
            Map<String, Integer> missingProgrammes = new java.util.TreeMap<>();
            jdbc.query("""
                    select l.*, e.registration_no as continues from nactvet_number_lines l left join students e on e.id = l.student_id and l.outcome = 'NEW_LEVEL'
                    where l.scan_id = ?
                      and ((l.outcome = 'NOT_IN_CIMS' and l.student_id is null
                            and not exists (select 1 from students s where upper(s.registration_no) = upper(l.nactvet_reg_no) or upper(s.nactvet_reg_no) = upper(l.nactvet_reg_no)))
                        -- b464: the level before one CIMS has: the import places it before the later record
                        or l.outcome = 'EARLIER_LEVEL'
                        -- b289: continuing at a new level: the earlier record still holds the number and no record continues it yet
                        or (l.outcome = 'NEW_LEVEL' and upper(coalesce(e.nactvet_reg_no, '')) = upper(l.nactvet_reg_no)
                            and not exists (select 1 from students c where c.continued_from_student_id = e.id)))
                    order by l.nactvet_reg_no""", rs -> {
                String pid = rs.getString("nactvet_programme_id");
                tz.co.msingi.cims.academic.domain.Programme p = pid == null ? null : byNactvetId.get(pid.toLowerCase(Locale.ROOT));
                if (p == null) {
                    missingProgrammes.merge(rs.getString("programme") == null ? "a programme NACTVET did not name" : rs.getString("programme"), 1, Integer::sum);
                    return;
                }
                List<String> levels = NactvetCurriculumImporter.levels(p);
                int yos = Math.max(1, levels.indexOf(rs.getString("level")) + 1);
                Map<String, String> r = new java.util.LinkedHashMap<>();
                r.put("registration_no", null);   // b222: CIMS gives the college number at sign-off; NACTVET's number stays the NACTVET number
                r.put("first_name", rs.getString("first_name"));
                r.put("middle_name", rs.getString("middle_name"));
                r.put("surname", rs.getString("surname"));
                r.put("sex", rs.getString("sex"));
                r.put("date_of_birth", rs.getObject("date_of_birth", LocalDate.class) == null ? null : rs.getObject("date_of_birth", LocalDate.class).toString());
                r.put("programme_code", p.getCode());
                int entry = firstYear - (yos - 1);
                r.put("entry_year", entry + "/" + (entry + 1));
                r.put("intake_code", intakeCode);
                // b426: a list of an earlier year (TEAPC's 2023/2024: 1,262 students) holds students who have since finished: those past the
                // end of their programme today come in as COMPLETED, for the Registry to graduate or correct, never as current students
                int[] now = yearNow(yos, Math.max(1, levels.size()), firstYear, month, LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")));
                r.put("year_of_study", String.valueOf(now[0]));
                r.put("status", now[1] == 1 ? "COMPLETED" : "ACTIVE");
                r.put("nactvet_reg_no", rs.getString("nactvet_reg_no"));
                r.put("continues_registration_no", rs.getString("continues"));   // b289
                out.add(r);
            }, scanId);
            missingProgrammes.forEach((name, n) -> left.add(n + (n == 1 ? " student" : " students") + " of " + name + ": the programme is not in CIMS"
                    + " (or has no NACTVET programme ID)"));
            return out;
        });
        tz.co.msingi.cims.platform.imports.LeftOut out = new tz.co.msingi.cims.platform.imports.LeftOut();   // b424
        left.forEach(out::programme);
        if (rows.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_BRING", left.isEmpty() ? "Every student NACTVET listed is already in CIMS"
                    : out.summary(true), left.isEmpty() ? null : out.report());
        }
        // students with a problem (a missing date of birth or sex, say) are left out and listed, so the file can be signed off
        tz.co.msingi.cims.platform.imports.ImportService.Checked checked = imports.precheck(tz.co.msingi.cims.platform.imports.ImportService.Kind.STUDENTS,
                csv(rows).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Map<Integer, List<String>> problems = new java.util.TreeMap<>();
        checked.errors().forEach(p -> problems.computeIfAbsent(p.row(), k -> new ArrayList<>()).add(p.field() + ": " + p.message()));
        List<Map<String, String>> clean = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            List<String> wrong = problems.get(i + 2);                    // row 1 is the header
            if (wrong == null) clean.add(rows.get(i));
            else out.student(rows.get(i), wrong);
        }
        if (clean.isEmpty()) throw new BusinessRuleException("NOTHING_TO_BRING", out.summary(true), out.report());
        String csvText = csv(clean);
        String name = "NACTVET " + year.replace('/', '-') + " " + scan.get("intake") + ".csv";
        tz.co.msingi.cims.platform.imports.ImportService.BatchView b = imports.upload(tz.co.msingi.cims.platform.imports.ImportService.Kind.STUDENTS,
                name, csvText.getBytes(java.nio.charset.StandardCharsets.UTF_8), null, null);
        tx(write, x -> jdbc.update("update nactvet_number_scans set import_batch_id = ? where id = ?", b.id(), scanId));
        return new Brought(b.id(), b.batchNo(), b.totalRows(), b.errorRows(), out.lines(), out.isEmpty() ? null : out.report(),
                (int) clean.stream().filter(r -> "COMPLETED".equals(r.get("status"))).count());
    }

    private static final List<String> COLUMNS = List.of("registration_no", "first_name", "middle_name", "surname", "sex", "date_of_birth", "programme_code",
            "entry_year", "intake_code", "year_of_study", "status", "nactvet_reg_no", "continues_registration_no");

    private static String csv(List<Map<String, String>> rows) {
        StringBuilder csv = new StringBuilder(String.join(",", COLUMNS)).append('\n');
        for (Map<String, String> r : rows) csv.append(String.join(",", COLUMNS.stream().map(k -> csvCell(r.get(k))).toList())).append('\n');
        return csv.toString();
    }

    private static String csvCell(String v) {
        if (v == null) return "";
        return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    // ------------------------------------------------------------------ the scan

    private void run(Long scanId, String year, String intake, Institution inst, Long userId, String by) {
        try {
            Map<String, List<Ours>> byIndex = new HashMap<>();
            Map<String, Long> byNumber = new HashMap<>();
            List<Ours> everyone = new ArrayList<>();
            tx(read, x -> {
                Map<Long, String> programmeIds = new HashMap<>();
                Map<Long, Integer> awardLevels = new HashMap<>();
                programmes.findAll().forEach(p -> {
                    curricula.nactvetIdOf(p).ifPresent(id -> programmeIds.put(p.getId(), id.toLowerCase(Locale.ROOT)));
                    awardLevels.put(p.getId(), (int) p.getAwardLevel());
                });
                jdbc.query("""
                        select s.id, s.registration_no, s.first_name, s.middle_name, s.surname, s.date_of_birth, s.nactvet_reg_no,
                               a.necta_index_number, a.necta_exam_year, s.programme_id
                        from students s left join applicants a on a.id = s.applicant_id""", rs -> {
                    Ours o = new Ours(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class),
                            rs.getString(8), (Integer) rs.getObject(9, Integer.class), programmeIds.get(rs.getLong(10)), awardLevels.getOrDefault(rs.getLong(10), 0));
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
                    // b292: what NACTVET's list shows for the college's students, after the numbers have been filled in
                    NactvetEnrolmentRecorder.record(jdbc, p.students().stream()
                            .filter(e -> e.institutionId() == null || inst.refs().contains(e.institutionId().trim().toUpperCase(Locale.ROOT))).toList(), year, intake);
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
        for (Enrolled given : p.students()) {
            Enrolled e = plausibleBirthDate(given);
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
                } else if (named.isEmpty()) {
                    // b423: NACTVET and CIMS often write a name differently (TEAPC's 2022 and 2024 lists): the same surname and date of birth,
                    // the names the other way round, or a middle name used as the first name. One such student is suggested for the Registrar
                    // to accept, never filled in; several are left for a person to sort out and kept out of "bring in", so nobody is brought in twice
                    List<Ours> near = everyone.stream().filter(o -> nearName(o, e) != null).toList();
                    if (near.size() == 1) {
                        match = near.get(0);
                        sure = false;
                        why = nearName(match, e) + ": CIMS has " + String.join(" ", Stream.of(match.first(), match.middle(), match.surname())
                                .filter(x -> x != null && !x.isBlank()).toList()) + " (" + match.regNo() + ")";
                    } else if (near.size() > 1) {
                        line(scanId, Outcome.NOT_IN_CIMS, number, nName, e, near.get(0).id(), null, near.size()
                                + " students in CIMS have a similar name and the same date of birth: check them before bringing this student in");
                        continue;
                    } else {
                        line(scanId, Outcome.NOT_IN_CIMS, number, nName, e, null, null, "No student in CIMS with these names and date of birth");
                        continue;
                    }
                } else {
                    line(scanId, Outcome.NOT_IN_CIMS, number, nName, e, null, null, named.size() + " students in CIMS have these names");
                    continue;
                }
            }
            if (match == null) {           // the number is already a CIMS student's
                Ours h = everyone.stream().filter(o -> o.id() == holder).findFirst().orElse(null);
                if (h != null && newLevel(h.nactvetProgrammeId(), h.awardLevel(), e.programmeId(), e.level())) {
                    line(scanId, Outcome.NEW_LEVEL, number, nName, e, h.id(), number, "Continuing at " + e.level() + " in " + e.programmeName()
                            + "; CIMS has them as " + h.regNo() + " at the level before");
                    continue;
                }
                if (h != null && earlierLevel(h, e, number)) {
                    line(scanId, Outcome.EARLIER_LEVEL, number, nName, e, h.id(), number, e.level() + " in " + e.programmeName()
                            + ", before the level CIMS has them at (" + h.regNo() + ")");
                    continue;
                }
                same++;
                jdbc.update("update students set nactvet_reg_no_confirmed_at = now() where upper(nactvet_reg_no) = ? and nactvet_reg_no_confirmed_at is null", number);
                continue;
            }
            String current = jdbc.queryForObject("select nactvet_reg_no from students where id = ?", String.class, match.id());
            if (number.equalsIgnoreCase(current == null ? "" : current)) {
                if (newLevel(match.nactvetProgrammeId(), match.awardLevel(), e.programmeId(), e.level())) {
                    line(scanId, Outcome.NEW_LEVEL, number, nName, e, match.id(), number, "Continuing at " + e.level() + " in " + e.programmeName()
                            + "; CIMS has them as " + match.regNo() + " at the level before");
                    continue;
                }
                if (earlierLevel(match, e, number)) {
                    line(scanId, Outcome.EARLIER_LEVEL, number, nName, e, match.id(), number, e.level() + " in " + e.programmeName()
                            + ", before the level CIMS has them at (" + match.regNo() + ")");
                    continue;
                }
                same++;
                jdbc.update("update students set nactvet_reg_no_confirmed_at = now() where id = ? and nactvet_reg_no_confirmed_at is null", match.id());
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
                jdbc.update("update students set nactvet_reg_no = ?, nactvet_reg_no_confirmed_at = now(), updated_at = now() where id = ? and nactvet_reg_no is null",
                        number, sid);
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
        String sex = e.sex() == null ? null : e.sex().trim().toUpperCase(Locale.ROOT);
        sex = sex == null || sex.isEmpty() ? null : sex.startsWith("M") ? "M" : sex.startsWith("F") ? "F" : null;
        jdbc.update("""
                insert into nactvet_number_lines (tenant_id, scan_id, outcome, nactvet_reg_no, nactvet_name, programme, level, student_id,
                  current_nactvet_reg_no, reason, first_name, middle_name, surname, sex, date_of_birth, nactvet_programme_id)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", scanId, outcome.name(), cut(number, 40),
                cut(nName, 200), cut(e.programmeName(), 200), cut(e.level(), 10), studentId, current, cut(reason, 300), cut(e.firstName(), 60),
                cut(e.middleName(), 60), cut(e.surname(), 60), sex, e.dateOfBirth(), cut(e.programmeId(), 64));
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

    /** The CIMS student with this Form Four index number (and year, when NACTVET gives it), as S9999/0023 or S9999/0023/2020. */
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

    /**
     * b426: the year of study a student on NACTVET's list of {@code listStart}/.. (in year {@code yos} then) is in today, and 1 when they are
     * past the end of a programme of {@code years} years (so finished), 0 when not. NACTVET's year of a March intake runs from March to
     * February: its 2026/2027 March list is the year March 2026 to February 2027 (b480: TEAPC's March students of 2024/2025 are enrolled
     * at NACTVET under 2024/2025, 2025/2026 and 2026/2027 as they go up, and 115 are on the 2026/2027 March list in December 2026).
     * So {@code listStart} is the calendar year the list's year began in, for either intake.
     */
    public static int[] yearNow(int yos, int years, int listStart, int intakeMonth, LocalDate today) {
        int currentStart = today.getMonthValue() >= intakeMonth ? today.getYear() : today.getYear() - 1;
        int y = yos + Math.max(0, currentStart - listStart);
        return new int[] {Math.min(y, years), y > years ? 1 : 0};
    }

    /**
     * b425: NACTVET's enrolment list gives 1 March 2025 for most of TEAPC's students, and nothing for others: a date that makes someone
     * under 10 or over 90 is no date of birth. Kept, it made a student CIMS has under the same names look new (the dates never agreed)
     * and stopped every one being brought in; read as unknown, the names are suggested for the Registrar to confirm instead.
     */
    static Enrolled plausibleBirthDate(Enrolled e) {
        LocalDate d = e.dateOfBirth();
        LocalDate today = LocalDate.now();
        if (d == null || (!d.isAfter(today.minusYears(10)) && !d.isBefore(today.minusYears(90)))) return e;
        return new Enrolled(e.registrationNumber(), e.indexNumber(), e.firstName(), e.middleName(), e.surname(), e.sex(), null, e.programmeId(),
                e.programmeName(), e.level(), e.institutionId(), e.status(), e.academicYear());
    }

    /** b423: why a CIMS student whose names differ from NACTVET's may still be the same person, or null when they are not. */
    static String nearName(Ours o, Enrolled e) {
        String f = norm(e.firstName()), m = norm(e.middleName()), sn = norm(e.surname());
        String of = norm(o.first()), om = norm(o.middle()), os = norm(o.surname());
        if (f.isEmpty() || sn.isEmpty() || of.isEmpty() || os.isEmpty()) return null;
        boolean bothDob = o.dob() != null && e.dateOfBirth() != null;
        if (bothDob && !o.dob().equals(e.dateOfBirth())) return null;
        if (of.equals(sn) && os.equals(f)) return "First name and surname the other way round";
        if (os.equals(sn) && ((!m.isEmpty() && of.equals(m)) || (!om.isEmpty() && om.equals(f)))) return "A middle name used as the first name";
        if (bothDob && os.equals(sn)) return "Same surname and date of birth; the first name differs";
        return null;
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
