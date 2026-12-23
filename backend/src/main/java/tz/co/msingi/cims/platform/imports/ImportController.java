package tz.co.msingi.cims.platform.imports;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Tag(name = "Data import")
@RestController
@RequestMapping("/api/imports")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','EXAMINATIONS_OFFICER','BURSAR','ACCOUNTANT','ADMISSIONS_OFFICER','AUDITOR')")
public class ImportController {

    private final ImportService service;
    private final ToFixWorkbook toFix;
    private final DetailsWorkbook detailsWorkbook;

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    public record Decision(String note) {
    }

    @Operation(summary = "Upload a CSV or Excel file: it is checked and kept until signed off")
    @PostMapping(value = "/{kind}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImportService.BatchView upload(@PathVariable ImportService.Kind kind, @RequestPart("file") MultipartFile file,
                                          @RequestParam(required = false) Long windowId, @RequestParam(required = false) String externalBody,
                                          @RequestParam(defaultValue = "false") boolean checkEligibility) throws IOException {
        return service.upload(kind, file.getOriginalFilename(), file.getBytes(), windowId, externalBody, checkEligibility);
    }

    @GetMapping
    public List<ImportService.BatchView> list(@RequestParam(required = false) ImportService.Kind kind) {
        return service.list(kind);
    }

    @GetMapping("/external-bodies")
    public List<String> bodies() {
        return service.externalBodies();
    }

    @GetMapping("/batches/{id}")
    public ImportService.BatchView get(@PathVariable Long id) {
        return service.get(id);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Sign the file off in the background; follow it with /progress (b126)")
    @PostMapping("/batches/{id}/sign-off")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    public Map<String, Object> signOff(@PathVariable Long id, @RequestBody(required = false) Decision d) {
        return service.startApply(id, d == null ? null : d.note());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Where signing the file off has got to: percentage, stage and what is being done")
    @org.springframework.web.bind.annotation.GetMapping("/batches/{id}/progress")
    public Map<String, Object> progress(@PathVariable Long id) {
        return service.progress(id);
    }

    @PostMapping("/batches/{id}/apply")
    public ImportService.BatchView apply(@PathVariable Long id, @RequestBody(required = false) Decision d) {
        return service.apply(id, d == null ? null : d.note());
    }

    @PostMapping("/batches/{id}/check")   // b464
    public ImportService.BatchView recheck(@PathVariable Long id) {
        return service.recheck(id);
    }

    @PostMapping("/batches/{id}/discard")
    public ImportService.BatchView discard(@PathVariable Long id, @RequestBody(required = false) Decision d) {
        return service.discard(id, d == null ? null : d.note());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b218: the Bursar approves an opening balances file; the Internal Auditor then signs it off")
    @PostMapping("/batches/{id}/approve")
    public ImportService.BatchView approve(@PathVariable Long id, @RequestBody(required = false) Decision d) {
        return service.approve(id, d == null ? null : d.note());
    }

    @GetMapping(value = "/batches/{id}/errors.csv", produces = "text/csv")
    public ResponseEntity<byte[]> errors(@PathVariable Long id) {
        return csv("import-problems-" + id + ".csv", service.errorReport(id));
    }

    @GetMapping(value = "/templates/{kind}", produces = "text/csv")
    public ResponseEntity<byte[]> template(@PathVariable ImportService.Kind kind) {
        return csv(kind.name().toLowerCase() + "-template.csv", ImportService.template(kind));
    }

    @Operation(summary = "The Excel sheet for applicants selected by another body: every column of the online application, for a window and optionally one programme")
    @GetMapping(value = "/templates/SELECTIONS/xlsx", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<byte[]> selectionTemplate(@RequestParam Long windowId, @RequestParam(required = false) Long programmeId) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"selected-applicants" + (programmeId == null ? "" : "-programme-" + programmeId) + ".xlsx\"")
                .body(service.selectionTemplate(windowId, programmeId));
    }

    @Operation(summary = "What to fix (b129): a signed-off selections file, every row with where its applicant stands and what to correct")
    @GetMapping(value = "/batches/{id}/to-fix.xlsx", produces = XLSX)
    public ResponseEntity<byte[]> toFix(@PathVariable Long id) {
        return xlsx("what-to-fix-" + id + ".xlsx", toFix.forBatch(id));
    }

    @Operation(summary = "What to fix (b129): the window's applicants selected by other bodies not yet eligible, from all its files")
    @GetMapping(value = "/to-fix.xlsx", produces = XLSX)
    public ResponseEntity<byte[]> toFixWindow(@RequestParam Long windowId) {
        return xlsx("what-to-fix-window-" + windowId + ".xlsx", toFix.forWindow(windowId));
    }

    @Operation(summary = "b270: how many students lack a phone, an email or their next of kin")
    @GetMapping("/student-details/missing")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')")
    public DetailsWorkbook.Counts missingDetails() {
        return detailsWorkbook.counts();
    }

    @Operation(summary = "b270: the students lacking a detail, as a Student details import ready to fill in")
    @GetMapping(value = "/student-details/to-fill.xlsx", produces = XLSX)
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')")
    public ResponseEntity<byte[]> detailsToFill(@RequestParam(defaultValue = "PHONE") DetailsWorkbook.Missing missing,
                                                @RequestParam(required = false) Long programmeId) {
        return xlsx("students-missing-" + missing.name().toLowerCase().replace('_', '-') + ".xlsx", detailsWorkbook.build(missing, programmeId));
    }

    private static ResponseEntity<byte[]> xlsx(String name, byte[] body) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"").body(body);
    }

    private static ResponseEntity<byte[]> csv(String name, String body) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .body(("﻿" + body).getBytes(StandardCharsets.UTF_8));
    }
}
