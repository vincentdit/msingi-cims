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

/** NACTVET Standards for TVET (2025), phases 1 and 2 (b132). */
@Tag(name = "NACTVET standards")
@RestController
@RequestMapping("/api/standards")
@RequiredArgsConstructor
public class StandardsController {

    static final String READ = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','MANAGEMENT_VIEWER','AUDITOR',"
            + "'HEAD_OF_DEPARTMENT','HR_OFFICER','IPT_COORDINATOR','EXAMINATIONS_OFFICER')";
    static final String QA = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER')";
    static final String CAPACITY = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC')";
    static final String TRAINERS = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','HR_OFFICER')";
    static final String EXAMINERS = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','EXAMINATIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC')";
    static final String ATTACHMENT = "hasAnyRole('INSTITUTION_ADMIN','QUALITY_ASSURANCE_OFFICER','IPT_COORDINATOR')";

    private final StandardsService service;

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

    @Operation(summary = "Section 1.2.13: NACTVET's quality assurance fee for the academic year")
    @GetMapping("/qa-fee")
    @PreAuthorize(READ)
    public StandardsService.QaFee qaFee(@RequestParam(required = false) Long academicYearId) {
        return service.qaFee(academicYearId);
    }
}
