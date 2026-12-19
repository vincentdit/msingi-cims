package tz.co.msingi.cims.exams.nactvet;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.SemesterRepository;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.curriculum.Semester;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ExamAccess;
import tz.co.msingi.cims.integration.nactvet.NactvetMarksClient;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Students' marks from NACTVET (FR-EXM-16): for a semester and programme, CIMS asks NACTVET's ca-components and se-results services for
 * each student (by registration number, at the NTA level of their year of study), keeps what NACTVET answered, and on request puts the
 * marks into the module mark sheets not yet submitted. Examination marks are used only when NACTVET has confirmed them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NactvetMarksService {

    /** Students asked about in one request; the screen sends a programme's students in batches of this size. */
    public static final int BATCH = 20;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final NactvetMarksClient nactvet;
    private final NactvetCurriculumImporter curricula;
    private final SemesterRepository semesters;
    private final ProgrammeRepository programmes;
    private final tz.co.msingi.cims.exams.OutsideMarks outsideMarks;   // b414 (R-10): was OfferingService
    private final ExamAccess access;
    private final AuditService audit;
    private final PlatformTransactionManager txm;

    public record ProgrammeRow(Long id, String code, String name, String nactvetProgrammeId, int students, int fetched, int applied) {
    }

    public record Overview(Long semesterId, String semester, String academicYear, String nactvetSemester, List<ProgrammeRow> programmes, String note) {
    }

    public record ModuleMarks(String moduleCode, String moduleName, BigDecimal ca, Map<String, BigDecimal> caItems, BigDecimal attendance,
                              String caStatus, BigDecimal se, BigDecimal written, BigDecimal practical, String seStatus, OffsetDateTime appliedAt) {
    }

    public record StudentRow(Long studentId, String registrationNo, String nactvetRegNo, String name, int yearOfStudy, String level, String examNumber,
                             OffsetDateTime fetchedAt, List<ModuleMarks> modules) {
    }

    public record FetchOutcome(Long studentId, String registrationNo, int caModules, int seModules, String message, boolean failed) {
    }

    public record ApplyResult(int modules, int students, int marks, int kept, int seNotConfirmed, List<String> skipped) {
    }

    // ------------------------------------------------------------------ what there is

    public Overview overview(Long semesterId) {
        access.require("get marks from NACTVET", ExamAccess.EXAMS_OFFICE);
        return read(x -> {
            Semester sem = semester(semesterId);
            List<ProgrammeRow> rows = new ArrayList<>();
            List<Map<String, Object>> counts = jdbc.queryForList("""
                    select s.programme_id, count(*) as students,
                           count(*) filter (where exists (select 1 from nactvet_student_marks n where n.student_id = s.id and n.semester_id = sr.semester_id)) as fetched,
                           count(*) filter (where exists (select 1 from nactvet_student_marks n where n.student_id = s.id and n.semester_id = sr.semester_id
                                                          and n.applied_at is not null)) as applied
                    from semester_registrations sr join students s on s.id = sr.student_id
                    where sr.semester_id = ? and sr.status = 'APPROVED' group by s.programme_id""", semesterId);
            for (Map<String, Object> c : counts) {
                Programme p = programmes.findById(((Number) c.get("programme_id")).longValue()).orElse(null);
                if (p == null || p.getAwardFamily() != Programme.AwardFamily.NTA) continue;
                rows.add(new ProgrammeRow(p.getId(), p.getCode(), p.getName(), curricula.nactvetIdOf(p).orElse(null), ((Number) c.get("students")).intValue(),
                        ((Number) c.get("fetched")).intValue(), ((Number) c.get("applied")).intValue()));
            }
            rows.sort((a, b) -> a.code().compareToIgnoreCase(b.code()));
            String ns = nactvetSemester(sem);
            return new Overview(sem.getId(), sem.getName(), NactvetCurriculumImporter.nactvetYear(sem.getAcademicYear()), ns, rows,
                    ns == null ? "NACTVET has semesters ONE and TWO only" : null);
        });
    }

    /** The programme's students registered for the semester, with what NACTVET last gave for each. */
    public List<StudentRow> students(Long semesterId, Long programmeId) {
        access.require("get marks from NACTVET", ExamAccess.EXAMS_OFFICE);
        return read(x -> {
            Semester sem = semester(semesterId);
            Programme p = programmes.findById(programmeId).orElseThrow(() -> new NotFoundException("Programme", programmeId));
            List<String> levels = NactvetCurriculumImporter.levels(p);
            Map<Long, List<ModuleMarks>> marks = new HashMap<>();
            Map<Long, Object[]> meta = new HashMap<>();
            jdbc.query("""
                    select n.* from nactvet_student_marks n join students s on s.id = n.student_id
                    where n.semester_id = ? and s.programme_id = ? order by n.module_code""", rs -> {
                long sid = rs.getLong("student_id");
                marks.computeIfAbsent(sid, k -> new ArrayList<>()).add(new ModuleMarks(rs.getString("module_code"), rs.getString("module_name"),
                        rs.getBigDecimal("ca_total"), items(rs.getString("ca_components")), rs.getBigDecimal("ca_attendance"), rs.getString("ca_status"),
                        rs.getBigDecimal("se_total"), rs.getBigDecimal("se_written"), rs.getBigDecimal("se_practical"), rs.getString("se_status"),
                        time(rs.getTimestamp("applied_at"))));
                OffsetDateTime at = latest(time(rs.getTimestamp("ca_fetched_at")), time(rs.getTimestamp("se_fetched_at")));
                Object[] m = meta.get(sid);
                if (m == null || (at != null && (m[1] == null || at.isAfter((OffsetDateTime) m[1])))) {
                    meta.put(sid, new Object[]{rs.getString("exam_number"), at});
                }
            }, sem.getId(), programmeId);
            return jdbc.query("""
                    select s.id, s.registration_no, s.nactvet_reg_no, concat_ws(' ', s.first_name, s.middle_name, s.surname) as name, sr.year_of_study
                    from semester_registrations sr join students s on s.id = sr.student_id
                    where sr.semester_id = ? and sr.status = 'APPROVED' and s.programme_id = ? order by s.registration_no""", (rs, i) -> {
                long sid = rs.getLong("id");
                int y = rs.getInt("year_of_study");
                Object[] m = meta.getOrDefault(sid, new Object[]{null, null});
                return new StudentRow(sid, rs.getString("registration_no"), rs.getString("nactvet_reg_no"), rs.getString("name"), y, level(levels, y), (String) m[0],
                        (OffsetDateTime) m[1], marks.getOrDefault(sid, List.of()));
            }, sem.getId(), programmeId);
        });
    }

    // ------------------------------------------------------------------ asking NACTVET

    /**
     * Asks NACTVET for the CA components and SE results of up to {@link #BATCH} students of the programme and keeps the answers. NACTVET
     * is asked outside any database transaction; a student NACTVET cannot answer for is reported and the others go on.
     */
    public List<FetchOutcome> fetch(Long semesterId, Long programmeId, String intakeIn, List<Long> studentIds) {
        access.require("get marks from NACTVET", ExamAccess.EXAMS_OFFICE);
        if (studentIds == null || studentIds.isEmpty()) throw new BusinessRuleException("NO_STUDENTS", "Choose the students to ask NACTVET about");
        if (studentIds.size() > BATCH) throw new BusinessRuleException("TOO_MANY", "Ask NACTVET about at most " + BATCH + " students at a time");
        String intake = intakeIn == null ? "SEPT" : intakeIn.trim().toUpperCase(Locale.ROOT);
        if (!intake.equals("SEPT") && !intake.equals("MARCH")) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        record Ask(Long id, String regNo, String level) {
        }
        record Ctx(String programmeId, String year, String semester, List<Ask> asks) {
        }
        Ctx ctx = read(x -> {
            Semester sem = semester(semesterId);
            String ns = nactvetSemester(sem);
            if (ns == null) throw new BusinessRuleException("SEMESTER_NOT_AT_NACTVET", "NACTVET has semesters ONE and TWO only");
            Programme p = programmes.findById(programmeId).orElseThrow(() -> new NotFoundException("Programme", programmeId));
            if (p.getAwardFamily() != Programme.AwardFamily.NTA) throw new BusinessRuleException("NOT_NTA", p.label() + " is not an NTA programme");
            String pid = curricula.nactvetIdOf(p).orElseThrow(() -> new BusinessRuleException("NACTVET_ID_MISSING",
                    p.label() + " has no NACTVET programme ID: give it under Curricula → Get from NACTVET"));
            List<String> levels = NactvetCurriculumImporter.levels(p);
            Set<Long> wanted = Set.copyOf(studentIds);
            List<Ask> asks = jdbc.query("""
                    select s.id, coalesce(nullif(s.nactvet_reg_no, ''), s.registration_no) as registration_no, sr.year_of_study
                    from semester_registrations sr join students s on s.id = sr.student_id
                    where sr.semester_id = ? and sr.status = 'APPROVED' and s.programme_id = ? order by s.registration_no""",
                    (rs, i) -> new Ask(rs.getLong("id"), rs.getString("registration_no"), level(levels, rs.getInt("year_of_study"))), semesterId, programmeId)
                    .stream().filter(a -> wanted.contains(a.id())).toList();
            return new Ctx(pid, NactvetCurriculumImporter.nactvetYear(sem.getAcademicYear()), ns, asks);
        });

        List<FetchOutcome> out = new ArrayList<>();
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        progressJob.stage("Asking NACTVET for each student's marks", 0, 99);
        var progressItems = ctx.asks();
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (Ask a : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            if (a.regNo() == null || a.regNo().isBlank()) {
                out.add(new FetchOutcome(a.id(), a.regNo(), 0, 0, "No registration number", true));
                continue;
            }
            NactvetMarksClient.Answer ca, se;
            try {
                ca = nactvet.caComponents(ctx.programmeId(), ctx.year(), a.regNo(), a.level(), ctx.semester(), intake);
                se = nactvet.seResults(ctx.programmeId(), ctx.year(), a.regNo(), a.level(), ctx.semester(), intake);
            } catch (NactvetUnavailableException e) {
                out.add(new FetchOutcome(a.id(), a.regNo(), 0, 0, e.getMessage(), true));
                continue;
            } catch (RuntimeException e) {
                log.warn("NACTVET marks for {} failed: {}", a.regNo(), e.getMessage());
                out.add(new FetchOutcome(a.id(), a.regNo(), 0, 0, "NACTVET could not be asked: " + e.getMessage(), true));
                continue;
            }
            String msg = ca.rows().isEmpty() && se.rows().isEmpty()
                    ? (ca.message() != null ? ca.message() : se.message() != null ? se.message() : "NACTVET has no marks for this student") : null;
            write(x -> {
                keep(a.id(), semesterId, a.level(), ca, se);
                asked(a.id(), semesterId, false, msg);
                return null;
            });
            out.add(new FetchOutcome(a.id(), a.regNo(), ca.rows().size(), se.rows().size(), msg, false));
        }
        write(x -> {
            audit.record("NACTVET_MARKS_FETCHED", "Semester", semesterId, Map.of("programme", programmeId, "students", out.size(),
                    "failed", out.stream().filter(FetchOutcome::failed).count()));
            return null;
        });
        return out;
    }

    /** Notes that NACTVET was asked about the student for the semester (b108), with its message when it had nothing or failed. */
    void asked(Long studentId, Long semesterId, boolean failed, String message) {
        jdbc.update("""
                insert into nactvet_marks_asked (tenant_id, semester_id, student_id, asked_at, failed, message)
                values (cims_current_tenant(), ?, ?, now(), ?, ?)
                on conflict (semester_id, student_id) do update set asked_at = now(), failed = excluded.failed, message = excluded.message""",
                semesterId, studentId, failed, cut(message, 500));
    }

    void keep(Long studentId, Long semesterId, String level, NactvetMarksClient.Answer ca, NactvetMarksClient.Answer se) {
        Map<String, NactvetMarksClient.Row> byCa = ca.rows().stream().collect(Collectors.toMap(NactvetMarksClient.Row::moduleCode, r -> r, (x, y) -> x, TreeMap::new));
        Map<String, NactvetMarksClient.Row> bySe = se.rows().stream().collect(Collectors.toMap(NactvetMarksClient.Row::moduleCode, r -> r, (x, y) -> x, TreeMap::new));
        String exam = ca.examNumber() != null ? ca.examNumber() : se.examNumber();
        // modules NACTVET no longer gives for the student are no longer at NACTVET
        java.util.Set<String> given = new java.util.TreeSet<>(byCa.keySet());
        given.addAll(bySe.keySet());
        jdbc.update("delete from nactvet_student_marks where student_id = ? and semester_id = ? and not (module_code = any(?))", studentId, semesterId,
                given.stream().map(c -> cut(c, 20)).toArray(String[]::new));
        for (NactvetMarksClient.Row r : byCa.values()) {
            jdbc.update("""
                    insert into nactvet_student_marks (tenant_id, student_id, semester_id, module_code, module_name, level, ca_total, ca_components,
                                                       ca_attendance, ca_status, exam_number, ca_fetched_at)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, now())
                    on conflict (student_id, semester_id, module_code) do update set module_name = coalesce(excluded.module_name, nactvet_student_marks.module_name),
                        level = excluded.level, ca_total = excluded.ca_total, ca_components = excluded.ca_components, ca_attendance = excluded.ca_attendance,
                        ca_status = excluded.ca_status, exam_number = coalesce(excluded.exam_number, nactvet_student_marks.exam_number), ca_fetched_at = now()""",
                    studentId, semesterId, cut(r.moduleCode(), 20), cut(r.moduleName(), 200), level, r.ca(), json(r.caItems()), r.attendance(),
                    cut(r.status(), 20), cut(exam, 60));
        }
        for (NactvetMarksClient.Row r : bySe.values()) {
            jdbc.update("""
                    insert into nactvet_student_marks (tenant_id, student_id, semester_id, module_code, module_name, level, ca_total, se_total, se_written,
                                                       se_practical, se_status, exam_number, se_fetched_at)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                    on conflict (student_id, semester_id, module_code) do update set module_name = coalesce(nactvet_student_marks.module_name, excluded.module_name),
                        level = excluded.level, ca_total = coalesce(nactvet_student_marks.ca_total, excluded.ca_total), se_total = excluded.se_total,
                        se_written = excluded.se_written, se_practical = excluded.se_practical, se_status = excluded.se_status,
                        exam_number = coalesce(nactvet_student_marks.exam_number, excluded.exam_number), se_fetched_at = now()""",
                    studentId, semesterId, cut(r.moduleCode(), 20), cut(r.moduleName(), 200), level, r.ca(), r.se(), r.written(), r.practical(),
                    cut(r.status(), 20), cut(exam, 60));
        }
    }

    // ------------------------------------------------------------------ into the mark sheets

    /**
     * Puts the kept NACTVET marks of the programme's students into the semester's mark sheets that are not yet submitted. A module must
     * be set up for the semester (Exams → Modules) and the student registered for it. Examination marks NACTVET has not confirmed are
     * left out; marks already in CIMS are kept unless {@code replace}.
     */
    public ApplyResult apply(Long semesterId, Long programmeId, boolean replace) {
        access.require("get marks from NACTVET", ExamAccess.EXAMS_OFFICE);
        record Line(Long markId, Long offeringId, String offeringStatus, String moduleCode, Long moduleRegistrationId, BigDecimal ca, BigDecimal se,
                    BigDecimal written, BigDecimal practical, String seStatus) {
        }
        List<Line> lines = read(x -> {
            semester(semesterId);
            return jdbc.query("""
                    select n.id, n.module_code, o.id as offering_id, o.status as offering_status, mr.id as module_registration_id,
                           n.ca_total, n.se_total, n.se_written, n.se_practical, n.se_status
                    from nactvet_student_marks n
                    join students s on s.id = n.student_id
                    left join modules m on upper(m.code) = upper(n.module_code)
                    left join module_offerings o on o.semester_id = n.semester_id and o.module_id = m.id
                    left join semester_registrations sr on sr.student_id = n.student_id and sr.semester_id = n.semester_id and sr.status = 'APPROVED'
                    left join module_registrations mr on mr.semester_registration_id = sr.id and mr.module_id = m.id
                    where n.semester_id = ? and s.programme_id = ? order by n.module_code""", (rs, i) -> new Line(rs.getLong("id"),
                    (Long) rs.getObject("offering_id", Long.class), rs.getString("offering_status"), rs.getString("module_code"),
                    (Long) rs.getObject("module_registration_id", Long.class), rs.getBigDecimal("ca_total"), rs.getBigDecimal("se_total"),
                    rs.getBigDecimal("se_written"), rs.getBigDecimal("se_practical"), rs.getString("se_status")), semesterId, programmeId);
        });
        if (lines.isEmpty()) throw new BusinessRuleException("NOTHING_FETCHED", "Get the students' marks from NACTVET first");
        Map<String, Set<String>> skipped = new TreeMap<>();
        Map<Long, List<Line>> byOffering = new LinkedHashMap<>();
        int notConfirmed = 0;
        for (Line l : lines) {
            if (l.offeringId() == null) skipped.computeIfAbsent("not set up for this semester", k -> new java.util.TreeSet<>()).add(l.moduleCode());
            else if (!"DRAFT".equals(l.offeringStatus())) skipped.computeIfAbsent("results already submitted", k -> new java.util.TreeSet<>()).add(l.moduleCode());
            else if (l.moduleRegistrationId() == null) skipped.computeIfAbsent("some students not registered for it", k -> new java.util.TreeSet<>()).add(l.moduleCode());
            else byOffering.computeIfAbsent(l.offeringId(), k -> new ArrayList<>()).add(l);
            if (l.se() != null && !confirmed(l.seStatus())) notConfirmed++;
        }
        int modules = 0, students = 0, marks = 0, kept = 0;
        List<Long> applied = new ArrayList<>();
        for (Map.Entry<Long, List<Line>> e : byOffering.entrySet()) {
            List<tz.co.msingi.cims.exams.OutsideMarks.NactvetEntry> entries = e.getValue().stream().map(l -> {
                boolean se = l.se() != null && confirmed(l.seStatus());
                return new tz.co.msingi.cims.exams.OutsideMarks.NactvetEntry(l.moduleRegistrationId(), l.ca(), se ? l.se() : null, se ? l.written() : null, se ? l.practical() : null);
            }).toList();
            tz.co.msingi.cims.exams.OutsideMarks.NactvetApplied r = write(x -> outsideMarks.applyNactvetMarks(e.getKey(), entries, replace));
            modules++;
            students += r.students();
            marks += r.marks();
            kept += r.kept();
            e.getValue().forEach(l -> applied.add(l.markId()));
        }
        String by = CurrentUser.name();
        int m0 = modules, s0 = students, k0 = marks, kp = kept, nc = notConfirmed;
        write(x -> {
            if (!applied.isEmpty()) {
                jdbc.update("update nactvet_student_marks set applied_at = now(), applied_by_name = ? where id = any(?)", by, applied.toArray(new Long[0]));
            }
            audit.record("NACTVET_MARKS_APPLIED", "Semester", semesterId, Map.of("programme", programmeId, "modules", m0, "students", s0, "marks", k0,
                    "kept", kp, "seNotConfirmed", nc, "replace", replace));
            return null;
        });
        List<String> notes = skipped.entrySet().stream().map(e -> String.join(", ", e.getValue()) + ": " + e.getKey()).toList();
        return new ApplyResult(modules, students, marks, kept, notConfirmed, notes);
    }

    // ------------------------------------------------------------------ helpers

    private Semester semester(Long id) {
        return semesters.findById(id == null ? -1L : id).orElseThrow(() -> new NotFoundException("Semester", id));
    }

    static String nactvetSemester(Semester s) {
        return s.getSemesterNo() == 1 ? "ONE" : s.getSemesterNo() == 2 ? "TWO" : null;
    }

    static String level(List<String> levels, int yearOfStudy) {
        if (levels.isEmpty()) return null;
        return levels.get(Math.max(0, Math.min(levels.size(), yearOfStudy) - 1));
    }

    static boolean confirmed(String status) {
        return status != null && status.trim().equalsIgnoreCase("CONFIRMED");
    }

    private String json(Map<String, BigDecimal> items) {
        try {
            return mapper.writeValueAsString(items == null ? Map.of() : items);
        } catch (RuntimeException e) {
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, BigDecimal> items(String json) {
        if (json == null) return Map.of();
        try {
            Map<String, Object> raw = mapper.readValue(json, LinkedHashMap.class);
            Map<String, BigDecimal> out = new LinkedHashMap<>();
            raw.forEach((k, v) -> out.put(k, v instanceof Number n ? new BigDecimal(n.toString()) : null));
            return out;
        } catch (RuntimeException e) {
            log.warn("Stored NACTVET marks could not be read: {}", e.toString());   // b408 (R-13)
            return Map.of();
        }
    }

    private static OffsetDateTime time(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }

    private static OffsetDateTime latest(OffsetDateTime a, OffsetDateTime b) {
        return a == null ? b : b == null ? a : a.isAfter(b) ? a : b;
    }

    static String cut(String s, int n) {
        return s == null ? null : s.length() <= n ? s : s.substring(0, n);
    }

    private <T> T read(org.springframework.transaction.support.TransactionCallback<T> work) {
        TransactionTemplate t = new TransactionTemplate(txm);
        t.setReadOnly(true);
        return t.execute(work);
    }

    private <T> T write(org.springframework.transaction.support.TransactionCallback<T> work) {
        return new TransactionTemplate(txm).execute(work);
    }
}
