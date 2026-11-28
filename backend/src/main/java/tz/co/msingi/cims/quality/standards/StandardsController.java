package tz.co.msingi.cims.quality.standards;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** NACTVET Standards for TVET (2025), phases 1 and 2 (b132). */
@Tag(name = "NACTVET standards")
@RestController
@RequestMapping("/api/standards")
@RequiredArgsConstructor
public class StandardsController {

    static final String READ = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','MANAGEMENT_VIEWER','AUDITOR',"
            + "'HEAD_OF_DEPARTMENT','HR_OFFICER','IPT_COORDINATOR','EXAMINATIONS_OFFICER','BURSAR','ACCOUNTANT')";
    static final String QA = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER')";
    static final String CAPACITY = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC')";
    static final String TRAINERS = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','HR_OFFICER')";
    static final String EXAMINERS = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','EXAMINATIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC')";
    static final String ATTACHMENT = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','IPT_COORDINATOR')";
    /** The registers check their own writers (QA office; IPT coordinator too for employer feedback). */
    static final String REGISTER_WRITE = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','IPT_COORDINATOR','HR_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC',"
            + "'BURSAR','ACCOUNTANT')";

    private final StandardsService service;
    private final StandardsAssessmentService assessments;
    private final AnnualReturnsService returns;
    private final StandardsEvidenceService evidence;
    private final StandardsRegisters registers;
    private final StandardsEvidencePack pack;

    @Operation(summary = "Where the institution stands on the standards CIMS measures")
    @GetMapping("/summary")
    @PreAuthorize(READ)
    public StandardsService.Summary summary() {
        return service.summary();
    }

    @GetMapping("/settings")
    @PreAuthorize(READ)
    public StandardsService.Settings settings() {
        return service.settings();
    }

    @Operation(summary = "The figures the standards give (ratios, terms, the QA fee), changed when NACTVET says")
    @PutMapping("/settings")
    @PreAuthorize(QA)
    public StandardsService.Settings saveSettings(@RequestBody StandardsService.Settings r) {
        return service.saveSettings(r);
    }

    @GetMapping("/semesters")
    @PreAuthorize(READ)
    public List<StandardsService.SemesterOption> semesters() {
        return service.semesters();
    }

    @Operation(summary = "Appendix 3: each programme's admission capacity, its four limits and the one that binds")
    @GetMapping("/capacity")
    @PreAuthorize(READ)
    public List<StandardsService.CapacityRow> capacity(@RequestParam(required = false) Long semesterId) {
        return service.capacity(semesterId);
    }

    @PutMapping("/capacity/{programmeId}")
    @PreAuthorize(CAPACITY)
    public List<StandardsService.CapacityRow> saveCapacity(@PathVariable Long programmeId, @RequestBody StandardsService.CapacityRequest r) {
        return service.saveCapacity(programmeId, r);
    }

    @Operation(summary = "Std 2: trainees per trainer by programme and per technician by department")
    @GetMapping("/ratios")
    @PreAuthorize(READ)
    public StandardsService.Ratios ratios(@RequestParam(required = false) Long semesterId) {
        return service.ratios(semesterId);
    }

    @Operation(summary = "Std 2: the trainer compliance register")
    @GetMapping("/trainers")
    @PreAuthorize(READ)
    public List<StandardsService.Trainer> trainers(@RequestParam(required = false) Long semesterId) {
        return service.trainers(semesterId);
    }

    @PutMapping("/trainers/{staffId}")
    @PreAuthorize(TRAINERS)
    public List<StandardsService.Trainer> saveTrainer(@PathVariable Long staffId, @RequestBody StandardsService.TrainerRequest r) {
        service.saveTrainer(staffId, r);
        return service.trainers(null);
    }

    @GetMapping("/trainers/{staffId}/development")
    @PreAuthorize(READ)
    public List<StandardsService.Development> development(@PathVariable Long staffId) {
        return service.development(staffId);
    }

    @PostMapping("/trainers/{staffId}/development")
    @PreAuthorize(TRAINERS)
    public List<StandardsService.Development> addDevelopment(@PathVariable Long staffId, @RequestBody StandardsService.DevelopmentRequest r) {
        return service.addDevelopment(staffId, r);
    }

    @DeleteMapping("/development/{id}")
    @PreAuthorize(TRAINERS)
    public List<StandardsService.Development> deleteDevelopment(@PathVariable Long id) {
        return service.deleteDevelopment(id);
    }

    @Operation(summary = "Std 3 Part III: external examiners, their terms and yearly reports")
    @GetMapping("/examiners")
    @PreAuthorize(READ)
    public List<StandardsService.Examiner> examiners() {
        return service.examiners();
    }

    @PostMapping("/examiners")
    @PreAuthorize(EXAMINERS)
    public List<StandardsService.Examiner> addExaminer(@RequestBody StandardsService.ExaminerRequest r) {
        return service.saveExaminer(null, r);
    }

    @PutMapping("/examiners/{id}")
    @PreAuthorize(EXAMINERS)
    public List<StandardsService.Examiner> saveExaminer(@PathVariable Long id, @RequestBody StandardsService.ExaminerRequest r) {
        return service.saveExaminer(id, r);
    }

    @PostMapping(value = "/examiners/{id}/reports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(EXAMINERS)
    public List<StandardsService.Examiner> addReport(@PathVariable Long id, @RequestParam String academicYear,
                                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate receivedOn,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate sentToNactvetOn,
                                                     @RequestParam(required = false) String note,
                                                     @RequestParam(required = false) MultipartFile file) {
        return service.addReport(id, academicYear, receivedOn, sentToNactvetOn, note, file);
    }

    @GetMapping("/examiner-reports/{id}/file")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> reportFile(@PathVariable Long id) {
        var f = service.reportFile(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType() == null ? "application/octet-stream" : f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + (f.fileName() == null ? "report" : f.fileName().replace("\"", "")) + "\"")
                .body(f.data());
    }

    @Operation(summary = "Std 3 Part II: MoUs and places of placement organisations, and the insurance of the latest period's placements")
    @GetMapping("/attachment")
    @PreAuthorize(READ)
    public StandardsService.Attachment attachment() {
        return service.attachment();
    }

    @PutMapping("/attachment/organisations/{id}")
    @PreAuthorize(ATTACHMENT)
    public StandardsService.Attachment saveMou(@PathVariable Long id, @RequestBody StandardsService.MouRequest r) {
        return service.saveMou(id, r);
    }

    @PutMapping("/attachment/placements/{id}")
    @PreAuthorize(ATTACHMENT)
    public StandardsService.Attachment saveInsurance(@PathVariable Long id, @RequestBody StandardsService.InsuranceRequest r) {
        return service.saveInsurance(id, r);
    }

    // ------------------------------------------------------------------ b133: the self-assessment (phase 3)

    @Operation(summary = "Self-assessment rounds, newest first, with their overall score")
    @GetMapping("/assessments")
    @PreAuthorize(READ)
    public List<StandardsAssessmentService.Round> rounds() {
        return assessments.rounds();
    }

    public record StartRequest(String title) {
    }

    @Operation(summary = "Start a self-assessment: the checklist by NACTVET's 8 audit criteria, CIMS's items measured at once")
    @PostMapping("/assessments")
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment start(@RequestBody(required = false) StartRequest r) {
        return assessments.start(r == null ? null : r.title());
    }

    @GetMapping("/assessments/{id}")
    @PreAuthorize(READ)
    public StandardsAssessmentService.Assessment assessment(@PathVariable Long id) {
        return assessments.get(id);
    }

    @Operation(summary = "Measure CIMS's items again from today's records")
    @PostMapping("/assessments/{id}/refresh")
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment refresh(@PathVariable Long id) {
        return assessments.refresh(id);
    }

    @Operation(summary = "Close the round: every item assessed, every criterion below 75% with an action plan")
    @PostMapping("/assessments/{id}/close")
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment close(@PathVariable Long id) {
        return assessments.close(id);
    }

    @PutMapping("/assessment-items/{id}")
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment saveItem(@PathVariable Long id, @RequestBody StandardsAssessmentService.ItemRequest r) {
        return assessments.saveItem(id, r);
    }

    @PostMapping(value = "/assessment-items/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment evidence(@PathVariable Long id, @RequestParam MultipartFile file) {
        return assessments.attach(id, file);
    }

    @GetMapping("/assessment-items/{id}/evidence")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> evidenceFile(@PathVariable Long id) {
        var f = assessments.evidence(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType() == null ? "application/octet-stream" : f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + (f.fileName() == null ? "evidence" : f.fileName().replace("\"", "")) + "\"")
                .body(f.data());
    }

    @PostMapping("/assessments/{id}/actions")
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment addAction(@PathVariable Long id, @RequestBody StandardsAssessmentService.ActionRequest r) {
        return assessments.addAction(id, r);
    }

    @PutMapping("/actions/{id}")
    @PreAuthorize(QA)
    public StandardsAssessmentService.Assessment saveAction(@PathVariable Long id, @RequestBody StandardsAssessmentService.ActionRequest r) {
        return assessments.saveAction(id, r);
    }

    // ------------------------------------------------------------------ b133: annual returns (section 1.2.7)

    @Operation(summary = "The annual returns NACTVET asks for (section 1.2.7), as one workbook from CIMS's records")
    @GetMapping(value = "/annual-returns.xlsx", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> annualReturns(@RequestParam(required = false) Long academicYearId) {
        var r = returns.workbook(academicYearId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + r.fileName() + "\"").body(r.data());
    }

    @GetMapping("/annual-returns/years")
    @PreAuthorize(READ)
    public List<Map<String, Object>> years() {
        return returns.years();
    }

    @Operation(summary = "Section 1.2.13: NACTVET's quality assurance fee for the academic year")
    @GetMapping("/qa-fee")
    @PreAuthorize(READ)
    public StandardsService.QaFee qaFee(@RequestParam(required = false) Long academicYearId) {
        return service.qaFee(academicYearId);
    }

    // ------------------------------------------------------------------ b134: governance, the QA committee, evidence

    @Operation(summary = "The further figures the standards give: curriculum shares, digital library, results upload, Board, plans, Std 6")
    @GetMapping("/thresholds")
    @PreAuthorize(READ)
    public StandardsService.Thresholds thresholds() {
        return service.thresholds();
    }

    @PutMapping("/thresholds")
    @PreAuthorize(QA)
    public StandardsService.Thresholds saveThresholds(@RequestBody StandardsService.Thresholds r) {
        return service.saveThresholds(r);
    }

    @Operation(summary = "Std 1: the Board, the required committees and the approved documents, against the standards")
    @GetMapping("/governance")
    @PreAuthorize(READ)
    public StandardsEvidenceService.Governance governance() {
        return evidence.governance();
    }

    @Operation(summary = "The quality assurance committee's workspace at a glance")
    @GetMapping("/qa")
    @PreAuthorize(READ)
    public StandardsEvidenceService.Qa qa() {
        return evidence.qa();
    }

    @Operation(summary = "Std 3 Part I: practical and soft-skills shares of each programme's curriculum, from module hours")
    @GetMapping("/curriculum-hours")
    @PreAuthorize(READ)
    public List<StandardsEvidenceService.CurriculumHours> curriculumHours() {
        return evidence.curriculumHours();
    }

    @PutMapping("/curriculum-hours/{programmeId}/hospitality")
    @PreAuthorize(CAPACITY)
    public List<StandardsEvidenceService.CurriculumHours> hospitality(@PathVariable Long programmeId, @RequestBody Map<String, Boolean> body) {
        return evidence.saveHospitality(programmeId, Boolean.TRUE.equals(body.get("hospitality")));
    }

    @Operation(summary = "b139: facilities, safety and ICT checks, appraisal, information online, research and links, other income, QA fee paid")
    @GetMapping("/more-evidence")
    @PreAuthorize(READ)
    public Map<String, StandardsAssessmentService.Measured> moreEvidence() {
        return evidence.more();
    }

    @Operation(summary = "Std 4 Part II: the information trainees need and whether it is online")
    @GetMapping("/online-info")
    @PreAuthorize(READ)
    public StandardsEvidenceService.OnlineInfo onlineInfo() {
        return evidence.onlineInfo();
    }

    @Operation(summary = "Std 6: the vocational centre category the records meet")
    @GetMapping("/vtc")
    @PreAuthorize(READ)
    public StandardsEvidenceService.Vtc vtc() {
        return evidence.vtc();
    }

    @Operation(summary = "A register: board-members, committees, committee-members, meetings, documents, work-plan, audits, audit-actions, employer-feedback; "
            + "(b139) staff-appraisals, research-projects, industry-links, other-income, qa-fee-payments, facility-details, facility-checks, trainee-documents")
    @GetMapping("/registers/{register}")
    @PreAuthorize(READ)
    public List<Map<String, Object>> register(@PathVariable String register, @RequestParam(required = false) String parent) {
        return registers.list(register, parent);
    }

    @PostMapping("/registers/{register}")
    @PreAuthorize(REGISTER_WRITE)
    public List<Map<String, Object>> addToRegister(@PathVariable String register, @RequestBody Map<String, Object> body) {
        return registers.create(register, body);
    }

    @PutMapping("/registers/{register}/{id}")
    @PreAuthorize(REGISTER_WRITE)
    public List<Map<String, Object>> changeInRegister(@PathVariable String register, @PathVariable Long id, @RequestBody Map<String, Object> body) {
        return registers.update(register, id, body);
    }

    @DeleteMapping("/registers/{register}/{id}")
    @PreAuthorize(REGISTER_WRITE)
    public List<Map<String, Object>> removeFromRegister(@PathVariable String register, @PathVariable Long id) {
        return registers.delete(register, id);
    }

    @PostMapping(value = "/registers/{register}/{id}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(REGISTER_WRITE)
    public List<Map<String, Object>> attachToRegister(@PathVariable String register, @PathVariable Long id, @RequestParam MultipartFile file) {
        return registers.attach(register, id, file);
    }

    @GetMapping("/registers/{register}/{id}/file")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> registerFile(@PathVariable String register, @PathVariable Long id) {
        var f = registers.file(register, id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType() == null ? "application/octet-stream" : f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + (f.fileName() == null ? "file" : f.fileName().replace("\"", "")) + "\"")
                .body(f.data());
    }

    // ------------------------------------------------------------------ b135: for NACTVET's auditors

    @Operation(summary = "The self-assessment report as a PDF: scores, action plan, governance and QA, every item with its evidence")
    @GetMapping("/assessments/{id}/report.pdf")
    @PreAuthorize(QA)
    public ResponseEntity<byte[]> assessmentReport(@PathVariable Long id) {
        return file(pack.report(id));
    }

    @Operation(summary = "The evidence pack: the report, the annual returns and every evidence file CIMS holds, with an index, as a ZIP")
    @GetMapping("/assessments/{id}/evidence.zip")
    @PreAuthorize(QA)
    public ResponseEntity<byte[]> evidencePack(@PathVariable Long id) {
        return file(pack.zip(id));
    }

    @Operation(summary = "Std 2 Part I: each trainer's timetabled hours a week in the semester")
    @GetMapping("/workload")
    @PreAuthorize(READ)
    public List<StandardsEvidenceService.Workload> workload(@RequestParam(required = false) Long semesterId) {
        return evidence.workload(semesterId);
    }

    private static ResponseEntity<byte[]> file(StandardsEvidencePack.PackFile f) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment()
                        .filename(f.fileName(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .body(f.data());
    }
}
