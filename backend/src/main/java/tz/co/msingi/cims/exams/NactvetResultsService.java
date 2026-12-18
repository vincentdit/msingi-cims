package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ExamDtos.SheetModule;
import tz.co.msingi.cims.exams.ExamDtos.SheetRow;
import tz.co.msingi.cims.exams.ExamDtos.SheetView;
import tz.co.msingi.cims.exams.ExamDtos.SubmissionView;
import tz.co.msingi.cims.exams.ExamRepositories.NactvetResultSubmissionRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * NACTVET results submission (FR-EXM-11): an Excel file per confirmed result sheet, and a record of each submission and NACTVET's
 * response. The column layout follows the information NACTVET asks institutions for (student identity, verification number,
 * module grades, GPA and remark); it is to be aligned with NACTVET's current template when the institution provides it.
 */
@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class NactvetResultsService {

    private final ResultSheetService sheets;
    private final NactvetResultSubmissionRepository submissions;
    private final StudentRepository students;
    private final TenantRepository tenants;
    private final ExamAccess access;
    private final AuditService audit;
    private final tz.co.msingi.cims.integration.nactvet.NactvetSubmissionClient api;
    private final tz.co.msingi.cims.integration.settings.IntegrationSettingsService settings;
    private final tz.co.msingi.cims.integration.nactvet.NactvetExamsClient examsApi;
    private final tz.co.msingi.cims.admission.verification.NactvetUploadKeyService keys;
    private final tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter curricula;
    private final RegulationService regulations;
    private final tz.co.msingi.cims.exams.layout.ExportLayoutService layouts;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();

    public record File(String filename, byte[] content) {
    }

    @Transactional
    public File file(Long sheetId) {
        access.require("export results for NACTVET", ExamAccess.EXAMS_OFFICE);
        ResultSheet s = sheets.require(sheetId);
        if (!ResultSheetService.FINAL.contains(s.getStatus())) {
            throw new BusinessRuleException("NOT_CONFIRMED", "Only results confirmed by the Governing Board can be sent to NACTVET");
        }
        SheetView v = sheets.view(s);
        Map<Long, Student> people = students.findAllById(v.rows().stream().map(SheetRow::studentId).toList()).stream()
                .collect(Collectors.toMap(Student::getId, Function.identity()));
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        // b321: the columns the Examinations Office set for NACTVET's current template, else CIMS's own
        var kind = tz.co.msingi.cims.exams.layout.ExportLayoutService.Kind.NACTVET_RESULTS;
        var layout = layouts.current(kind);
        Map<Long, String> index = tz.co.msingi.cims.exams.layout.PersonFields.indexNumbers(
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc), people.keySet());
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            List<String[]> meta = List.of(
                    new String[]{"Institution", t.getName()}, new String[]{"NACTVET registration no.", nz(t.getNactvetRegNo())},
                    new String[]{"Programme", s.getProgramme().getName()}, new String[]{"Programme code (NACTVET)", nz(s.getProgramme().getNactvetCode())},
                    new String[]{"NTA level", String.valueOf(s.getProgramme().getAwardLevel())}, new String[]{"Academic year", s.getSemester().getAcademicYear().getCode()},
                    new String[]{"Semester", s.getSemester().getName()}, new String[]{"Year of study", String.valueOf(s.getYearOfStudy())},
                    new String[]{"Results", s.getRound() == ResultSheet.Round.RESIT ? "After supplementary and special examinations" : "Semester examinations"},
                    new String[]{"Confirmed by the Governing Board", s.getConfirmedAt() == null ? "" : s.getConfirmedAt().toLocalDate().toString()});
            List<tz.co.msingi.cims.exams.layout.LayoutSheet.Module> mods = v.modules().stream()
                    .map(m -> new tz.co.msingi.cims.exams.layout.LayoutSheet.Module(m.code())).toList();
            int[] serial = {0};
            tz.co.msingi.cims.exams.layout.LayoutSheet.write(wb, "Results", layout, kind, meta, mods, v.rows(), sr -> {
                int n = ++serial[0];
                Student st = people.get(sr.studentId());
                return (field, module) -> {
                    Object pv = tz.co.msingi.cims.exams.layout.PersonFields.value(field, n, st, index.get(sr.studentId()), s.getProgramme());
                    if (pv != tz.co.msingi.cims.exams.layout.PersonFields.NOT_A_PERSON_FIELD) return pv;
                    return switch (field) {
                        case "NTA_LEVEL" -> (int) s.getProgramme().getAwardLevel();
                        case "ACADEMIC_YEAR" -> s.getSemester().getAcademicYear().getCode();
                        case "SEMESTER" -> s.getSemester().getName();
                        case "YEAR_OF_STUDY" -> (int) s.getYearOfStudy();
                        case "MODULE_GRADES" -> {
                            var cellv = sr.cells().get(module.code());
                            yield cellv == null ? "" : cellv.grade() != null ? cellv.grade() : "ABSENT".equals(cellv.remark()) ? "ABS" : "I";
                        }
                        case "MODULE_MARKS" -> {
                            var cellv = sr.cells().get(module.code());
                            yield cellv == null || cellv.total() == null ? null : cellv.total();
                        }
                        case "CREDITS" -> sr.creditsRegistered();
                        case "GPA" -> sr.gpa();
                        case "REMARK" -> ResultSheetService.decisionText(SemesterResult.Decision.valueOf(sr.decision()));
                        default -> null;
                    };
                };
            });
            tz.co.msingi.cims.common.ProgrammeCodes.scrub(wb);
            wb.write(out);
            audit.record("NACTVET_RESULTS_FILE_EXPORTED", "ResultSheet", s.getId(), Map.of("programme", s.getProgramme().getCode(), "students", v.rows().size()));
            String name = ("NACTVET results " + s.getProgramme().label() + " Y" + s.getYearOfStudy() + " " + s.getSemester().getName() + " "
                    + s.getSemester().getAcademicYear().getCode().replace('/', '-') + (s.getRound() == ResultSheet.Round.RESIT ? " resits" : "") + ".xlsx")
                    .replaceAll("[^A-Za-z0-9 ._-]", "");
            return new File(name, out.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the NACTVET results file", e);
        }
    }

    @Transactional
    public SubmissionView submit(Long sheetId, String reference, String note) {
        access.require("record a NACTVET submission", ExamAccess.EXAMS_OFFICE);
        ResultSheet s = sheets.require(sheetId);
        if (!ResultSheetService.FINAL.contains(s.getStatus())) {
            throw new BusinessRuleException("NOT_CONFIRMED", "Only results confirmed by the Governing Board can be sent to NACTVET");
        }
        NactvetResultSubmission x = new NactvetResultSubmission();
        x.setSheet(s);
        x.setReference(blank(reference));
        x.setNote(blank(note));
        x.setStudents(s.getResults().size());
        x.setSubmittedByName(CurrentUser.name());
        submissions.save(x);
        audit.record("NACTVET_RESULTS_SUBMITTED", "ResultSheet", s.getId(), Map.of("reference", String.valueOf(x.getReference()), "students", x.getStudents()));
        return view(x);
    }

    @Transactional
    public SubmissionView respond(Long submissionId, NactvetResultSubmission.Status status, String note) {
        access.require("record NACTVET's response", ExamAccess.EXAMS_OFFICE);
        NactvetResultSubmission x = submissions.findById(submissionId).orElseThrow(() -> new NotFoundException("Submission", submissionId));
        if (status == NactvetResultSubmission.Status.SUBMITTED) throw new BusinessRuleException("INVALID_STATUS", "Record NACTVET's acceptance or query");
        x.setStatus(status);
        if (note != null && !note.isBlank()) x.setNote(note.trim());
        x.setResponseByName(CurrentUser.name());
        x.setResponseAt(OffsetDateTime.now());
        audit.record("NACTVET_RESULTS_RESPONSE", "ResultSheet", x.getSheet().getId(), Map.of("status", status.name(), "note", String.valueOf(note)));
        return view(x);
    }

    /** One upload to NACTVET, or the students left out of it and why (b129). */
    public record Plan(Map<tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload, java.util.List<tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Student>> uploads,
                       java.util.List<Map<String, String>> left) {
    }

    /**
     * Which of NACTVET's uploads each module of the sheet goes with (b129), as NACTVET's exams service sorts them: on the semester
     * sheet, modules taken the first time go with the semester results (CA and SE) and repeated or carried-over modules as repeats
     * (CA and SE); a module the student was absent from, or has no examination mark in, waits for the special examination. On the
     * resit sheet, supplementary examinations go as supplementary (SE), a special examination after an absence as absent (CA and SE)
     * and one after incomplete coursework as incomplete (SE). Marks are each out of their weight, as NACTVET gives them back.
     */
    static Plan plan(ResultSheet.Round round, java.util.List<ResultSheetService.UploadLine> lines, Map<Long, String> regNos) {
        var U = tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload.class;
        Map<tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload, Map<String, java.util.List<tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Mark>>> by =
                new java.util.EnumMap<>(U);
        java.util.List<Map<String, String>> left = new java.util.ArrayList<>();
        for (ResultSheetService.UploadLine l : lines) {
            String reg = regNos.get(l.studentId());
            if (reg == null || reg.isBlank()) {
                left.add(Map.of("registrationNo", "student " + l.studentId(), "reason", "No registration number: not sent"));
                continue;
            }
            tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload kind;
            if (round == ResultSheet.Round.MAIN) {
                if (l.attempt() == tz.co.msingi.cims.registry.semester.ModuleRegistration.Attempt.REPEAT
                        || l.attempt() == tz.co.msingi.cims.registry.semester.ModuleRegistration.Attempt.CARRY_OVER) {
                    kind = tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload.REPEAT;
                } else if (l.remark() == ModuleResult.Remark.ABSENT) {
                    left.add(Map.of("registrationNo", reg, "reason", l.moduleCode() + ": absent; goes with the special examination (resit sheet)"));
                    continue;
                } else {
                    kind = tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload.SEMESTER;
                }
            } else {
                if (l.resit() == null) continue; // sent with the semester results
                kind = l.resit() == Resit.Kind.SUPPLEMENTARY ? tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload.SUPPLEMENTARY
                        : l.first() == ModuleResult.Remark.INCOMPLETE ? tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload.INCOMPLETE
                        : tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload.ABSENT;
            }
            if (l.se() == null || (kind.withCa && l.ca() == null)) {
                left.add(Map.of("registrationNo", reg, "reason", l.moduleCode() + ": no " + (l.se() == null ? "examination (SE)" : "coursework (CA)")
                        + " mark; not sent"));
                continue;
            }
            by.computeIfAbsent(kind, k -> new java.util.LinkedHashMap<>()).computeIfAbsent(reg, k -> new java.util.ArrayList<>())
                    .add(new tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Mark(l.moduleCode(), kind.withCa ? l.ca() : null, l.se()));
        }
        Map<tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload, java.util.List<tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Student>> uploads =
                new java.util.EnumMap<>(U);
        by.forEach((k, v) -> uploads.put(k, v.entrySet().stream()
                .map(e -> new tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Student(e.getKey(), e.getValue())).toList()));
        return new Plan(uploads, left);
    }

    /**
     * Sends a confirmed result sheet of an NTA programme to NACTVET's exams service (FR-EXM-11, b129): each student's coursework and
     * examination marks per module, as semester results, repeats, supplementary, incomplete or absent ({@link #plan}). Students
     * NACTVET does not list as candidates of the class are not sent. NACTVET answers at once; its answer is kept with the submission.
     */
    /** A sheet made ready for NACTVET's exams service: the heading, the uploads and who NACTVET lists as candidates (b131). */
    record Prepared(ResultSheet sheet, tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Heading heading, Plan plan,
                    java.util.Optional<java.util.Set<String>> listed) {
    }

    private Prepared prepare(Long sheetId, String intakeIn) {
        ResultSheet s = sheets.require(sheetId);
        if (!ResultSheetService.FINAL.contains(s.getStatus())) {
            throw new BusinessRuleException("NOT_CONFIRMED", "Only results confirmed by the Governing Board can be sent to NACTVET");
        }
        var p = s.getProgramme();
        if (p.getAwardFamily() != tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA) {
            throw new BusinessRuleException("NOT_NTA", "NACTVET's exams service takes NTA programmes only: send the results file instead.");
        }
        String pid = curricula.nactvetIdOf(p).orElseThrow(() -> new BusinessRuleException("NACTVET_ID_MISSING",
                "This programme has no NACTVET programme ID: give it under Curricula → Get from NACTVET."));
        String semester = s.getSemester().getSemesterNo() == 1 ? "ONE" : s.getSemester().getSemesterNo() == 2 ? "TWO" : null;
        if (semester == null) throw new BusinessRuleException("SEMESTER_NOT_AT_NACTVET", "NACTVET has semesters ONE and TWO only");
        String intake = intakeIn == null || intakeIn.isBlank() ? "SEPT" : intakeIn.trim().toUpperCase(java.util.Locale.ROOT);
        if (!intake.equals("SEPT") && !intake.equals("MARCH")) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        java.util.List<String> levels = tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter.levels(p);
        String level = levels.get(Math.max(0, Math.min(levels.size(), s.getYearOfStudy()) - 1)).replace("NTA", "");
        int year = Integer.parseInt(tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter.nactvetYear(s.getSemester().getAcademicYear()).substring(5));
        java.math.BigDecimal att = regulations.settings().getMinAttendancePercent();
        String attendance = (att == null ? java.math.BigDecimal.valueOf(75) : att).movePointLeft(2).stripTrailingZeros().toPlainString();
        var lines = sheets.uploadLines(s);
        Map<Long, String> regNos = students.findAllById(lines.stream().map(ResultSheetService.UploadLine::studentId).distinct().toList()).stream()
                .collect(Collectors.toMap(Student::getId, st -> st.nactvetNumber() == null ? "" : st.nactvetNumber()));
        Plan plan = plan(s.getRound(), lines, regNos);
        // b177: with the college's own NACTVET key (the one it uploads applicants with), as NACTVET refuses the shared one for uploads
        String own = keys.current();
        var listed = examsApi.candidates(pid, year, semester, level, intake, own);
        var heading = new tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Heading(pid, level, semester, year, intake, attendance, CurrentUser.name(), own);
        return new Prepared(s, heading, plan, listed);
    }

    /** One upload as it would go: how many students and module marks. */
    public record UploadPreview(String kind, String label, int students, int marks) {
    }

    /**
     * What Send to NACTVET would do, without sending (b131): the uploads with their students and marks, and the students that would
     * be left out (no registration number, a missing mark, absent, not among NACTVET's candidates) to correct first.
     */
    public record Preview(String programmeId, String level, String semester, int academicYear, String intake, String attendance,
                          boolean candidatesChecked, java.util.List<UploadPreview> uploads, java.util.List<Map<String, String>> leftOut, boolean alreadySent) {
    }

    @Transactional(readOnly = true)
    public Preview preview(Long sheetId, String intakeIn) {
        access.require("send results to NACTVET", ExamAccess.EXAMS_OFFICE);
        Prepared pr = prepare(sheetId, intakeIn);
        java.util.List<Map<String, String>> left = new java.util.ArrayList<>(pr.plan().left());
        java.util.List<UploadPreview> ups = new java.util.ArrayList<>();
        for (var e : pr.plan().uploads().entrySet()) {
            var batch = e.getValue();
            if (pr.listed().isPresent()) {
                java.util.Set<String> ok = pr.listed().get();
                batch.stream().filter(x -> !ok.contains(x.regNumber().toUpperCase(java.util.Locale.ROOT))).forEach(x -> left.add(Map.of("registrationNo",
                        x.regNumber(), "reason", "Not among NACTVET's candidates for this class (" + e.getKey().label.toLowerCase(java.util.Locale.ROOT) + ")")));
                batch = batch.stream().filter(x -> ok.contains(x.regNumber().toUpperCase(java.util.Locale.ROOT))).toList();
            }
            ups.add(new UploadPreview(e.getKey().name(), e.getKey().label, batch.size(), batch.stream().mapToInt(x -> x.results().size()).sum()));
        }
        var h = pr.heading();
        boolean sent = submissions.findBySheetIdOrderBySubmittedAtDesc(sheetId).stream()
                .anyMatch(x -> "API".equals(x.getChannel()) && x.getStatus() != NactvetResultSubmission.Status.QUERIED);
        return new Preview(h.programmeId(), h.level(), h.semester(), h.academicYear(), h.intake(), h.attendance(), pr.listed().isPresent(), ups, left, sent);
    }

    @Transactional
    public SubmissionView submitOnline(Long sheetId) {
        return submitOnline(sheetId, null);
    }

    @Transactional
    public SubmissionView submitOnline(Long sheetId, String intakeIn) {
        access.require("send results to NACTVET", ExamAccess.EXAMS_OFFICE);
        if (submissions.findBySheetIdOrderBySubmittedAtDesc(sheetId).stream()
                .anyMatch(x -> "API".equals(x.getChannel()) && x.getStatus() != NactvetResultSubmission.Status.QUERIED)) {
            throw new BusinessRuleException("ALREADY_SENT", "These results are already with NACTVET.");
        }
        Prepared pr = prepare(sheetId, intakeIn);
        ResultSheet s = pr.sheet();
        Plan plan = pr.plan();
        var listed = pr.listed();
        var heading = pr.heading();
        int year = heading.academicYear();
        String semester = heading.semester();
        String intake = heading.intake();
        java.util.List<Map<String, String>> queries = new java.util.ArrayList<>(plan.left());
        java.util.List<String> said = new java.util.ArrayList<>();
        boolean refused = false;
        int sent = 0;
        java.util.Set<String> studentsSent = new java.util.HashSet<>();
        for (var e : plan.uploads().entrySet()) {
            var batch = e.getValue();
            if (listed.isPresent()) {
                java.util.Set<String> ok = listed.get();
                batch.stream().filter(x -> !ok.contains(x.regNumber().toUpperCase(java.util.Locale.ROOT))).forEach(x -> queries.add(Map.of("registrationNo",
                        x.regNumber(), "reason", "Not among NACTVET's candidates for this class (" + e.getKey().label.toLowerCase(java.util.Locale.ROOT) + "): not sent")));
                batch = batch.stream().filter(x -> ok.contains(x.regNumber().toUpperCase(java.util.Locale.ROOT))).toList();
            }
            if (batch.isEmpty()) continue;
            var answer = examsApi.upload(e.getKey(), heading, batch);
            said.add(e.getKey().label + " (" + batch.size() + "): " + (answer.accepted() ? "accepted" : "refused") + (answer.message() == null
                    || answer.message().isBlank() ? "" : ", " + answer.message()));
            if (answer.accepted()) {
                sent += batch.size();
                batch.forEach(x -> studentsSent.add(x.regNumber()));
            } else {
                refused = true;
                batch.forEach(x -> queries.add(Map.of("registrationNo", x.regNumber(), "reason", e.getKey().label + " refused by NACTVET: "
                        + answer.code() + " " + answer.message())));
            }
        }
        if (said.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_SEND", queries.isEmpty() ? "No marks on this sheet to send to NACTVET."
                    : "Nothing could be sent: " + queries.get(0).get("registrationNo") + " " + queries.get(0).get("reason")
                    + (queries.size() > 1 ? " (and " + (queries.size() - 1) + " more)" : ""));
        }
        NactvetResultSubmission x = new NactvetResultSubmission();
        x.setSheet(s);
        x.setChannel("API");
        String ref = "NTA " + String.join("+", plan.uploads().keySet().stream().map(k -> k.path).toList()) + " " + year + " " + semester + " " + intake;
        x.setExternalRef(ref);
        x.setReference(ref);
        x.setStudents(studentsSent.size());
        x.setSubmittedByName(CurrentUser.name());
        x.setStatus(refused ? NactvetResultSubmission.Status.QUERIED : NactvetResultSubmission.Status.ACCEPTED);
        x.setResponseByName("NACTVET");
        x.setResponseAt(OffsetDateTime.now());
        String note = String.join("; ", said) + (plan.left().isEmpty() && queries.isEmpty() ? "" : ". " + queries.size() + " not sent or refused: see the list");
        x.setNote(note.length() > 1000 ? note.substring(0, 997) + "…" : note);
        try {
            x.setQueries(queries.isEmpty() ? null : JSON.writeValueAsString(queries));
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException(ex);
        }
        submissions.save(x);
        audit.record("NACTVET_RESULTS_SENT", "ResultSheet", s.getId(), Map.of("uploads", ref, "students", studentsSent.size(), "marks", sent,
                "refused", refused, "notSent", queries.size()));
        return view(x);
    }

    /** Fetches NACTVET's answer on results sent by API: accepted, or queried with the students concerned. */
    @Transactional
    public SubmissionView refreshOnline(Long submissionId) {
        access.require("check NACTVET's answer", ExamAccess.EXAMS_OFFICE);
        NactvetResultSubmission x = submissions.findById(submissionId).orElseThrow(() -> new NotFoundException("Submission", submissionId));
        if (!"API".equals(x.getChannel())) throw new BusinessRuleException("NOT_API", "This submission was a file; record NACTVET's answer by hand.");
        // b129: NACTVET's exams service answers at once; its answer is already kept
        if (x.getExternalRef() != null && x.getExternalRef().startsWith("NTA ")) return view(x);
        return refresh(x);
    }

    private SubmissionView refresh(NactvetResultSubmission x) {
        var st = api.resultStatus(x.getExternalRef());
        if ("ACCEPTED".equals(st.state()) || "QUERIED".equals(st.state())) {
            x.setStatus(NactvetResultSubmission.Status.valueOf(st.state()));
            x.setResponseByName("NACTVET");
            x.setResponseAt(OffsetDateTime.now());
            java.util.List<Map<String, String>> q = st.items().stream().filter(i -> "QUERIED".equals(i.status()))
                    .map(i -> Map.of("registrationNo", String.valueOf(i.registrationNo()), "reason", String.valueOf(i.reason()))).toList();
            try {
                x.setQueries(q.isEmpty() ? null : JSON.writeValueAsString(q));
            } catch (tools.jackson.core.JacksonException e) {
                throw new IllegalStateException(e);
            }
            x.setNote(q.isEmpty() ? "Accepted by NACTVET" : q.size() + " student(s) queried by NACTVET");
            audit.record("NACTVET_RESULTS_RESPONSE", "ResultSheet", x.getSheet().getId(), Map.of("status", st.state(), "queried", q.size()));
        }
        submissions.save(x);
        return view(x);
    }

    static SubmissionView view(NactvetResultSubmission x) {
        java.util.List<Map<String, String>> q = java.util.List.of();
        if (x.getQueries() != null) {
            try {
                q = JSON.readValue(x.getQueries(), new tools.jackson.core.type.TypeReference<>() {
                });
            } catch (tools.jackson.core.JacksonException e) {
                log.warn("Stored NACTVET queries of a results upload could not be read: {}", e.toString());   // b408 (R-13)
                q = java.util.List.of();
            }
        }
        return new SubmissionView(x.getId(), x.getStatus().name(), x.getReference(), x.getNote(), x.getStudents(), x.getSubmittedByName(),
                x.getSubmittedAt(), x.getResponseByName(), x.getResponseAt(), x.getChannel(), x.getExternalRef(), q);
    }

    private static void cell(Row r, int i, String v, CellStyle style) {
        Cell c = r.createCell(i);
        c.setCellValue(v);
        c.setCellStyle(style);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
