package tz.co.msingi.cims.exams;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.exams.ExamDtos.ComputeRequest;
import tz.co.msingi.cims.exams.ExamDtos.DecisionRequest;
import tz.co.msingi.cims.exams.ExamDtos.MarksWindowRequest;
import tz.co.msingi.cims.exams.ExamDtos.NoteRequest;
import tz.co.msingi.cims.exams.ExamDtos.OfferingSummary;
import tz.co.msingi.cims.exams.ExamDtos.OfferingView;
import tz.co.msingi.cims.exams.ExamDtos.OptionalNote;
import tz.co.msingi.cims.exams.ExamDtos.PlanRequest;
import tz.co.msingi.cims.exams.ExamDtos.RegulationRequest;
import tz.co.msingi.cims.exams.ExamDtos.RegulationView;
import tz.co.msingi.cims.exams.ExamDtos.ScoresRequest;
import tz.co.msingi.cims.exams.ExamDtos.SettingsView;
import tz.co.msingi.cims.exams.ExamDtos.SetupRequest;
import tz.co.msingi.cims.exams.ExamDtos.SetupResult;
import tz.co.msingi.cims.exams.ExamDtos.SheetSummary;
import tz.co.msingi.cims.exams.ExamDtos.SheetView;
import tz.co.msingi.cims.exams.ExamDtos.StaffOption;
import tz.co.msingi.cims.exams.ExamDtos.StaffRequest;
import tz.co.msingi.cims.exams.ExamDtos.StudentResults;
import tz.co.msingi.cims.exams.ExamDtos.UploadResult;
import tz.co.msingi.cims.exams.ExamDtos.AmendmentRequest;
import tz.co.msingi.cims.exams.ExamDtos.AmendmentView;
import tz.co.msingi.cims.exams.ExamDtos.DocumentView;
import tz.co.msingi.cims.exams.ExamDtos.ResitMarksView;
import tz.co.msingi.cims.exams.ExamDtos.ResitRegisterRequest;
import tz.co.msingi.cims.exams.ExamDtos.ResitScoresRequest;
import tz.co.msingi.cims.exams.ExamDtos.SessionRequest;
import tz.co.msingi.cims.exams.ExamDtos.SessionView;
import tz.co.msingi.cims.exams.ExamDtos.StudentModuleRecord;
import tz.co.msingi.cims.exams.ExamDtos.StudentResits;
import tz.co.msingi.cims.exams.ExamDtos.SubmissionRequest;
import tz.co.msingi.cims.exams.ExamDtos.SubmissionResponse;
import tz.co.msingi.cims.exams.ExamDtos.SubmissionView;
import org.springframework.http.CacheControl;

import java.util.List;

/** Examinations and results (FR-ACA-05, FR-EXM-01/02/03/05/06/07/10, BP-08). */
@Tag(name = "Examinations and results")
@RestController
@RequiredArgsConstructor
public class ExamController {

    private static final String STAFF = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','HEAD_OF_DEPARTMENT','PROGRAMME_COORDINATOR',"
            + "'EXAMINATIONS_OFFICER','LECTURER','ASSESSOR','MANAGEMENT_VIEWER')";
    private static final String RESULTS = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','HEAD_OF_DEPARTMENT','EXAMINATIONS_OFFICER',"
            + "'MANAGEMENT_VIEWER')";
    private static final String REGULATORS = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','EXAMINATIONS_OFFICER')";
    private static final String ALLOCATORS = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','HEAD_OF_DEPARTMENT','EXAMINATIONS_OFFICER')";
    private static final String EXAMS_OFFICE = "hasAnyRole('INSTITUTION_ADMIN','EXAMINATIONS_OFFICER')";
    private static final String COMMITTEE = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC')";
    private static final String STAGE_ROLES = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','HEAD_OF_DEPARTMENT','EXAMINATIONS_OFFICER','MANAGEMENT_VIEWER','PROGRAMME_COORDINATOR')";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final tz.co.msingi.cims.platform.jobs.JobService jobs;
    private final RegulationService regulations;
    private final ApprovalStageService approvalStages;
    private final ResultTrendsService trends;
    private final OfferingService offerings;
    private final MarkSheetWorkbook markSheets;   // b410 (R-10)
    private final PlanTemplateService templates;
    private final CaReportService caReports;
    private final ResultSheetService sheets;
    private final ResitService resits;
    private final AmendmentService amendments;
    private final TranscriptService transcripts;
    private final NactvetResultsService nactvet;

    // ------------------------------------------------------------------ regulations

    @GetMapping("/api/exams/regulations")
    @PreAuthorize(STAFF)
    public List<RegulationView> regulations() {
        return regulations.list();
    }

    @GetMapping("/api/exams/regulations/{id}")
    @PreAuthorize(STAFF)
    public RegulationView regulation(@PathVariable Long id) {
        return regulations.get(id);
    }

    @PostMapping("/api/exams/regulations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(REGULATORS)
    public RegulationView createRegulation(@Valid @RequestBody RegulationRequest req) {
        RegulationView v = regulations.create(req);
        offerings.realign();   // b200: modules not yet marked follow the new set when it is theirs
        return regulations.get(v.id());
    }

    @PutMapping("/api/exams/regulations/{id}")
    @PreAuthorize(REGULATORS)
    public RegulationView updateRegulation(@PathVariable Long id, @Valid @RequestBody RegulationRequest req) {
        regulations.update(id, req);
        offerings.realign();   // b200: modules not yet marked follow the changed set (or another one, if it no longer covers them)
        return regulations.get(id);
    }

    @GetMapping("/api/exams/settings")
    @PreAuthorize(STAFF)
    public SettingsView settings() {
        return RegulationService.settingsView(regulations.settings());
    }

    @PutMapping("/api/exams/settings")
    @PreAuthorize(COMMITTEE)
    public SettingsView updateSettings(@RequestBody SettingsView req) {
        return regulations.updateSettings(req);
    }

    @GetMapping("/api/exams/settings/eligibility-departments")
    @PreAuthorize(STAFF)
    public List<RegulationService.DepartmentRuleView> eligibilityByDepartment() {
        return regulations.departmentRules();
    }

    @PutMapping("/api/exams/settings/eligibility-departments/{departmentId}")
    @PreAuthorize(COMMITTEE)
    public List<RegulationService.DepartmentRuleView> saveEligibilityForDepartment(@PathVariable Long departmentId,
                                                                                  @RequestBody RegulationService.DepartmentRuleRequest req) {
        return regulations.saveDepartmentRule(departmentId, req);
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/api/exams/settings/eligibility-departments/{departmentId}")
    @PreAuthorize(COMMITTEE)
    public List<RegulationService.DepartmentRuleView> clearEligibilityForDepartment(@PathVariable Long departmentId) {
        return regulations.clearDepartmentRule(departmentId);
    }

    // ------------------------------------------------------------------ offerings, plans and marks

    @PostMapping("/api/exams/offerings/setup")
    @PreAuthorize(ALLOCATORS)
    public SetupResult setup(@Valid @RequestBody SetupRequest req) {
        return offerings.setup(req.semesterId());
    }

    /** b201: the modules of a semester (not yet marked) follow the regulations of their programme's department, or the college's, again. */
    @PostMapping("/api/exams/semesters/{id}/apply-regulations")
    @PreAuthorize(ALLOCATORS)
    public org.springframework.http.ResponseEntity<Object> applyRegulations(@PathVariable Long id, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Applying the regulations", () -> offerings.realign(id));
    }

    /** Offerings for the modules the approved curricula place in the semester, before students register (to allocate and timetable). */
    @PostMapping("/api/exams/offerings/from-curricula")
    @PreAuthorize(ALLOCATORS)
    public SetupResult fromCurricula(@Valid @RequestBody SetupRequest req) {
        return offerings.fromCurricula(req.semesterId());
    }

    @PutMapping("/api/exams/semesters/{id}/marks-window")
    @PreAuthorize(EXAMS_OFFICE)
    public void marksWindow(@PathVariable Long id, @RequestBody MarksWindowRequest req) {
        offerings.marksWindow(id, req.marksEntryOpens(), req.marksEntryCloses());
    }

    @GetMapping("/api/exams/staff")
    @PreAuthorize(ALLOCATORS)
    public List<StaffOption> staff() {
        return offerings.staffOptions();
    }

    @GetMapping("/api/exams/offerings")
    @PreAuthorize(STAFF)
    public List<OfferingSummary> offerings(@RequestParam Long semesterId, @RequestParam(defaultValue = "false") boolean mine) {
        return offerings.list(semesterId, mine);
    }

    @GetMapping("/api/exams/offerings/{id}")
    @PreAuthorize(STAFF)
    public OfferingView offering(@PathVariable Long id) {
        return offerings.get(id);
    }

    @PutMapping("/api/exams/offerings/{id}/staff")
    @PreAuthorize(ALLOCATORS)
    public OfferingView assign(@PathVariable Long id, @Valid @RequestBody StaffRequest req) {
        return offerings.assign(id, req.userIds());
    }

    @PutMapping("/api/exams/offerings/{id}/plan")
    @PreAuthorize(STAFF)
    public OfferingView plan(@PathVariable Long id, @Valid @RequestBody PlanRequest req) {
        return offerings.savePlan(id, req.components());
    }

    @PutMapping("/api/exams/offerings/{id}/scores")
    @PreAuthorize(STAFF)
    public OfferingView scores(@PathVariable Long id, @Valid @RequestBody ScoresRequest req) {
        return offerings.saveScores(id, req.entries());
    }

    @GetMapping("/api/exams/offerings/{id}/marks-template")
    @PreAuthorize(STAFF)
    public ResponseEntity<byte[]> template(@PathVariable Long id) {
        OfferingView o = offerings.get(id);
        String name = (o.code() + " " + o.semesterName() + " marks.xlsx").replaceAll("[^A-Za-z0-9 ._-]", "");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .contentType(MediaType.parseMediaType(XLSX))
                .body(markSheets.template(id));
    }

    /** b214: the module's CA in NACTVET's upload template (.xls): groups with their weights, items by NACTVET code, CWA. */
    @GetMapping("/api/exams/offerings/{id}/nactvet-ca")
    @PreAuthorize(STAFF)
    public ResponseEntity<byte[]> nactvetCa(@PathVariable Long id) {
        OfferingView o = offerings.get(id);
        String name = (o.code() + " " + o.semesterName() + " CA for NACTVET.xls").replaceAll("[^A-Za-z0-9 ._-]", "");
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.ms-excel")).body(caReports.caUpload(id));
    }

    /** b214: Form 2, Summary of Results for the Module (PDF), as NACTVET prints it. */
    @GetMapping("/api/exams/offerings/{id}/form2")
    @PreAuthorize(STAFF)
    public ResponseEntity<byte[]> form2(@PathVariable Long id) {
        OfferingView o = offerings.get(id);
        String name = (o.code() + " " + o.semesterName() + " Form 2.pdf").replaceAll("[^A-Za-z0-9 ._-]", "");
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .contentType(MediaType.APPLICATION_PDF).body(caReports.form2(id));
    }

    @PostMapping(value = "/api/exams/offerings/{id}/marks-upload", consumes = {XLSX, MediaType.APPLICATION_OCTET_STREAM_VALUE})
    @PreAuthorize(STAFF)
    public UploadResult upload(@PathVariable Long id, @RequestBody byte[] file) {
        return markSheets.upload(id, file);
    }

    @PostMapping("/api/exams/offerings/{id}/submit")
    @PreAuthorize(STAFF)
    public OfferingView submit(@PathVariable Long id) {
        return offerings.submit(id);
    }

    @PostMapping("/api/exams/offerings/{id}/hod-approve")
    @PreAuthorize(ALLOCATORS)
    public OfferingView hodApprove(@PathVariable Long id) {
        return offerings.hodApprove(id);
    }

    @PostMapping("/api/exams/offerings/{id}/board-approve")
    @PreAuthorize(ALLOCATORS)
    public OfferingView boardApprove(@PathVariable Long id) {
        return offerings.boardApprove(id);
    }

    @PostMapping("/api/exams/offerings/{id}/approve-stage")
    @PreAuthorize(STAGE_ROLES)
    public OfferingView approveStage(@PathVariable Long id, @Valid @RequestBody(required = false) OptionalNote req) {
        return offerings.approveStage(id, req == null ? null : req.note());
    }

    // ------------------------------------------------------------------ assessment plan: curriculum, approval, templates (b213)

    @GetMapping("/api/exams/offerings/{id}/plan/suggestion")
    @PreAuthorize(STAFF)
    public ExamDtos.PlanSuggestion planSuggestion(@PathVariable Long id) {
        return offerings.suggestion(id);
    }

    @PostMapping("/api/exams/offerings/{id}/plan/submit")
    @PreAuthorize(STAFF)
    public OfferingView submitPlan(@PathVariable Long id) {
        return offerings.submitPlan(id);
    }

    @PostMapping("/api/exams/offerings/{id}/plan/approve")
    @PreAuthorize(STAFF)
    public OfferingView approvePlan(@PathVariable Long id, @Valid @RequestBody(required = false) ExamDtos.PlanNote req) {
        return offerings.approvePlan(id, req == null ? null : req.note());
    }

    @PostMapping("/api/exams/offerings/{id}/plan/return")
    @PreAuthorize(STAFF)
    public OfferingView returnPlan(@PathVariable Long id, @Valid @RequestBody ExamDtos.PlanNote req) {
        return offerings.returnPlan(id, req.note());
    }

    /** b215: coursework closed; semester examination marks follow, for the students it clears. */
    @PostMapping("/api/exams/offerings/{id}/coursework/close")
    @PreAuthorize(STAFF)
    public OfferingView closeCoursework(@PathVariable Long id) {
        return offerings.closeCoursework(id);
    }

    @PostMapping("/api/exams/offerings/{id}/coursework/reopen")
    @PreAuthorize(STAFF)
    public OfferingView reopenCoursework(@PathVariable Long id, @Valid @RequestBody(required = false) ExamDtos.PlanNote req) {
        return offerings.reopenCoursework(id, req == null ? null : req.note());
    }

    /** b371: the groups the college named on its assessment plans, to add to other plans. */
    @GetMapping("/api/exams/assessment-groups")
    @PreAuthorize(STAFF)
    public List<OfferingService.NamedGroup> assessmentGroups() {
        return offerings.namedGroups();
    }

    @GetMapping("/api/exams/plan-templates")
    @PreAuthorize(STAFF)
    public List<ExamDtos.TemplateView> planTemplates() {
        return templates.list();
    }

    @PostMapping("/api/exams/plan-templates")
    @PreAuthorize(STAFF)
    public List<ExamDtos.TemplateView> savePlanTemplate(@Valid @RequestBody ExamDtos.TemplateRequest req) {
        return templates.save(req);
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/api/exams/plan-templates/{id}")
    @PreAuthorize(STAFF)
    public List<ExamDtos.TemplateView> deletePlanTemplate(@PathVariable Long id) {
        return templates.delete(id);
    }

    @PutMapping("/api/exams/semesters/{id}/component-windows")
    @PreAuthorize(EXAMS_OFFICE)
    public java.util.Map<String, Integer> componentWindows(@PathVariable Long id, @RequestBody ExamDtos.ComponentWindowRequest req) {
        return java.util.Map.of("items", offerings.componentWindow(id, req.offeringId(), req.componentId(), req.name(), req.opens(), req.closes()));
    }

    @GetMapping("/api/exams/approval-stages")
    @PreAuthorize(RESULTS)
    public ApprovalStageService.Routes approvalStages() {
        return approvalStages.routes();
    }

    @PutMapping("/api/exams/approval-stages/{flow}")
    @PreAuthorize(EXAMS_OFFICE)
    public ApprovalStageService.Routes saveApprovalStages(@PathVariable ApprovalStageService.Flow flow,
                                                          @Valid @RequestBody java.util.List<ApprovalStageService.StageRequest> stages) {
        return approvalStages.save(flow, stages);
    }

    @GetMapping("/api/exams/analytics/trends")
    @PreAuthorize(RESULTS)
    public ResultTrendsService.Trends trends(@RequestParam(required = false) Long programmeId, @RequestParam(required = false) Integer yearOfStudy) {
        return trends.trends(programmeId, yearOfStudy);
    }

    @PostMapping("/api/exams/offerings/{id}/return")
    @PreAuthorize(ALLOCATORS)
    public OfferingView returnToLecturer(@PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        return offerings.returnToLecturer(id, req.note());
    }

    // ------------------------------------------------------------------ class result sheets

    @GetMapping("/api/exams/sheets")
    @PreAuthorize(RESULTS)
    public List<SheetSummary> sheets(@RequestParam Long semesterId) {
        return sheets.list(semesterId);
    }

    @GetMapping("/api/exams/sheets/{id}")
    @PreAuthorize(RESULTS)
    public SheetView sheet(@PathVariable Long id) {
        return sheets.get(id);
    }

    @PostMapping("/api/exams/sheets/compute")
    @PreAuthorize(EXAMS_OFFICE)
    public SheetView compute(@Valid @RequestBody ComputeRequest req) {
        return sheets.compute(req);
    }

    @PutMapping("/api/exams/sheets/{id}/students/{studentId}/decision")
    @PreAuthorize(COMMITTEE)
    public SheetView decide(@PathVariable Long id, @PathVariable Long studentId, @Valid @RequestBody DecisionRequest req) {
        return sheets.decide(id, studentId, req);
    }

    @PostMapping("/api/exams/sheets/{id}/recommend")
    @PreAuthorize(COMMITTEE)
    public SheetView recommend(@PathVariable Long id, @Valid @RequestBody(required = false) OptionalNote req) {
        return sheets.recommend(id, req == null ? null : req.note());
    }

    @PostMapping("/api/exams/sheets/{id}/approve-stage")
    @PreAuthorize(STAGE_ROLES)
    public SheetView approveSheetStage(@PathVariable Long id, @Valid @RequestBody(required = false) OptionalNote req) {
        return sheets.approveStage(id, req == null ? null : req.note());
    }

    @PostMapping("/api/exams/sheets/{id}/confirm")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public SheetView confirm(@PathVariable Long id) {
        return sheets.confirm(id);
    }

    @PostMapping("/api/exams/sheets/{id}/return")
    @PreAuthorize(STAGE_ROLES)
    public SheetView returnSheet(@PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        return sheets.returnSheet(id, req.note());
    }

    @PostMapping("/api/exams/sheets/{id}/publish")
    @PreAuthorize(EXAMS_OFFICE)
    public SheetView publish(@PathVariable Long id) {
        return sheets.publish(id);
    }

    // ------------------------------------------------------------------ supplementary and special examinations (FR-EXM-08)

    @GetMapping("/api/exams/resit-sessions")
    @PreAuthorize(STAFF)
    public ResponseEntity<SessionView> resitSession(@RequestParam Long semesterId) {
        SessionView v = resits.get(semesterId);
        return v == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(v);
    }

    @PutMapping("/api/exams/semesters/{semesterId}/resit-session")
    @PreAuthorize(EXAMS_OFFICE)
    public SessionView openResits(@PathVariable Long semesterId, @Valid @RequestBody SessionRequest req) {
        return resits.open(semesterId, req);
    }

    @GetMapping("/api/exams/offerings/{id}/resits")
    @PreAuthorize(STAFF)
    public ResitMarksView resitMarks(@PathVariable Long id) {
        return resits.marks(id);
    }

    @PutMapping("/api/exams/offerings/{id}/resits")
    @PreAuthorize(STAFF)
    public ResitMarksView saveResitMarks(@PathVariable Long id, @Valid @RequestBody ResitScoresRequest req) {
        return resits.save(id, req.entries());
    }

    @PostMapping("/api/exams/offerings/{id}/resits/submit")
    @PreAuthorize(STAFF)
    public ResitMarksView submitResits(@PathVariable Long id) {
        return resits.submit(id);
    }

    @PostMapping("/api/exams/offerings/{id}/resits/approve")
    @PreAuthorize(ALLOCATORS)
    public ResitMarksView approveResits(@PathVariable Long id) {
        return resits.approve(id);
    }

    @PostMapping("/api/exams/offerings/{id}/resits/return")
    @PreAuthorize(ALLOCATORS)
    public ResitMarksView returnResits(@PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        return resits.returnMarks(id, req.note());
    }

    @GetMapping("/api/student/resits")
    @PreAuthorize("hasRole('STUDENT')")
    public StudentResits myResits() {
        return resits.mine();
    }

    @PostMapping("/api/student/resits")
    @PreAuthorize("hasRole('STUDENT')")
    public StudentResits registerResits(@Valid @RequestBody ResitRegisterRequest req) {
        return resits.register(req.sessionId(), req.moduleResultIds());
    }

    // ------------------------------------------------------------------ amendments to confirmed results

    @GetMapping("/api/exams/amendments")
    @PreAuthorize(COMMITTEE + " or hasRole('EXAMINATIONS_OFFICER')")
    public List<AmendmentView> amendments() {
        return amendments.list();
    }

    @GetMapping("/api/exams/students/{studentId}/module-results")
    @PreAuthorize(EXAMS_OFFICE)
    public List<StudentModuleRecord> moduleResults(@PathVariable Long studentId) {
        return amendments.records(studentId);
    }

    @PostMapping("/api/exams/amendments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EXAMS_OFFICE)
    public AmendmentView requestAmendment(@Valid @RequestBody AmendmentRequest req) {
        return amendments.request(req);
    }

    @PostMapping("/api/exams/amendments/{id}/approve")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public AmendmentView approveAmendment(@PathVariable Long id, @Valid @RequestBody(required = false) OptionalNote req) {
        return amendments.approve(id, req == null ? null : req.note());
    }

    @PostMapping("/api/exams/amendments/{id}/reject")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public AmendmentView rejectAmendment(@PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        return amendments.reject(id, req.note());
    }

    // ------------------------------------------------------------------ statements of results (FR-EXM-13)

    private static final String ISSUERS = "hasAnyRole('INSTITUTION_ADMIN','EXAMINATIONS_OFFICER','REGISTRAR')";

    @GetMapping("/api/exams/students/{studentId}/transcripts")
    @PreAuthorize(ISSUERS)
    public List<DocumentView> transcripts(@PathVariable Long studentId) {
        return transcripts.list(studentId);
    }

    @PostMapping(value = "/api/exams/students/{studentId}/transcript", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize(ISSUERS)
    public ResponseEntity<byte[]> issueTranscript(@PathVariable Long studentId) {
        return pdf(transcripts.issueForStaff(studentId));
    }

    @GetMapping(value = "/api/exams/transcripts/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize(ISSUERS)
    public ResponseEntity<byte[]> transcriptPdf(@PathVariable Long id) {
        return pdf(transcripts.pdf(id));
    }

    @PostMapping("/api/exams/transcripts/{id}/revoke")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','EXAMINATIONS_OFFICER')")
    public DocumentView revokeTranscript(@PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        return transcripts.revoke(id, req.note());
    }

    @GetMapping(value = "/api/student/transcript", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<byte[]> myTranscript() {
        return pdf(transcripts.issueForStudent());
    }

    private static ResponseEntity<byte[]> pdf(TranscriptService.Download d) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.filename()).build().toString())
                .cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF).body(d.content());
    }

    // ------------------------------------------------------------------ NACTVET results submission (FR-EXM-11)

    @GetMapping("/api/exams/sheets/{id}/nactvet-file")
    @PreAuthorize(EXAMS_OFFICE)
    public ResponseEntity<byte[]> nactvetFile(@PathVariable Long id) {
        NactvetResultsService.File f = nactvet.file(id);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.filename()).build().toString())
                .contentType(MediaType.parseMediaType(XLSX)).body(f.content());
    }

    @PostMapping("/api/exams/sheets/{id}/nactvet-submissions")
    @PreAuthorize(EXAMS_OFFICE)
    public SubmissionView nactvetSubmit(@PathVariable Long id, @Valid @RequestBody SubmissionRequest req) {
        return nactvet.submit(id, req.reference(), req.note());
    }

    @GetMapping("/api/exams/sheets/{id}/nactvet-api/preview")
    @PreAuthorize(EXAMS_OFFICE)
    public NactvetResultsService.Preview nactvetPreview(@PathVariable Long id, @RequestParam(required = false) String intake) {
        return nactvet.preview(id, intake);
    }

    @PostMapping("/api/exams/sheets/{id}/nactvet-api")
    @PreAuthorize(EXAMS_OFFICE)
    public SubmissionView nactvetSendOnline(@PathVariable Long id, @RequestParam(required = false) String intake) {
        return nactvet.submitOnline(id, intake);
    }

    @PostMapping("/api/exams/nactvet-submissions/{id}/refresh")
    @PreAuthorize(EXAMS_OFFICE)
    public org.springframework.http.ResponseEntity<Object> nactvetRefresh(@PathVariable Long id, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Asking NACTVET about the results", () -> nactvet.refreshOnline(id));
    }

    @PutMapping("/api/exams/nactvet-submissions/{id}")
    @PreAuthorize(EXAMS_OFFICE)
    public SubmissionView nactvetRespond(@PathVariable Long id, @Valid @RequestBody SubmissionResponse req) {
        return nactvet.respond(id, req.status(), req.note());
    }

    // ------------------------------------------------------------------ student portal

    @GetMapping("/api/student/results")
    @PreAuthorize("hasRole('STUDENT')")
    public StudentResults myResults() {
        return sheets.mine();
    }
}
