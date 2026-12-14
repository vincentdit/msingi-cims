package tz.co.msingi.cims.admission.web;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.admission.document.ApplicationDocumentService;
import tz.co.msingi.cims.admission.service.AdmissionDtos;
import tz.co.msingi.cims.admission.service.OtherAwardFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** b335: the certificate and transcript scans of another (non-NTA) award. */
@RestController
@RequiredArgsConstructor
public class OtherAwardFilesController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','MANAGEMENT_VIEWER','AUDITOR')";

    private final OtherAwardFiles files;

    @Operation(summary = "Upload the certificate or transcript scan of another award (kind CERTIFICATE or TRANSCRIPT)")
    @PutMapping(value = "/api/applicant/qualifications/{id}/files/{kind}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public AdmissionDtos.QualificationView upload(@PathVariable Long id, @PathVariable String kind, @RequestPart("file") MultipartFile file) throws IOException {
        return files.upload(id, kind, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/api/applicant/qualifications/{id}/files/{kind}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> mine(@PathVariable Long id, @PathVariable String kind) {
        return send(files.mine(id, kind));
    }

    @Operation(summary = "b363: the office uploads the certificate of a teacher certificate or diploma NECTA does not have (kind CERTIFICATE)")
    @PutMapping(value = "/api/admission/qualifications/{id}/files/{kind}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER')")
    public AdmissionDtos.QualificationView uploadByOffice(@PathVariable Long id, @PathVariable String kind, @RequestPart("file") MultipartFile file) throws IOException {
        return files.uploadByOffice(id, kind, file.getOriginalFilename(), file.getBytes());
    }

    @Operation(summary = "Open the certificate or transcript scan of an applicant's other award")
    @GetMapping("/api/admission/qualifications/{id}/files/{kind}")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> forOffice(@PathVariable Long id, @PathVariable String kind) {
        return send(files.forOffice(id, kind));
    }

    @Operation(summary = "b345: what CIMS reads in the scans of another award (name, award, country, institution, number, modules): suggestions to check")
    @GetMapping("/api/admission/qualifications/{id}/reading")
    @PreAuthorize(READ)
    public tz.co.msingi.cims.admission.service.OtherAwardReading.Reading reading(@PathVariable Long id) {
        return files.reading(id);
    }

    private static ResponseEntity<byte[]> send(ApplicationDocumentService.FileContent f) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(f.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(f.data());
    }
}
