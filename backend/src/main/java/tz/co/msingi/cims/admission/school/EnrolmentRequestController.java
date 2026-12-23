package tz.co.msingi.cims.admission.school;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** b447: a parent's request for a place at a school (public), and the school's office deciding and enrolling. */
@RestController
@RequiredArgsConstructor
@Tag(name = "School enrolment")
public class EnrolmentRequestController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','ADMISSIONS_OFFICER','MANAGEMENT_VIEWER')";
    private static final String WRITE = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','ADMISSIONS_OFFICER')";

    private final EnrolmentRequestService service;
    // b460: the public form (30 an hour) and its status check (30 a minute) are limited per caller address, so references cannot be tried
    // one after another; generous, as parents on one mobile network can share an address
    private final tz.co.msingi.cims.common.web.RateLimiter sends = new tz.co.msingi.cims.common.web.RateLimiter(30, 60 * 60_000, java.time.Clock.systemUTC());
    private final tz.co.msingi.cims.common.web.RateLimiter looks = new tz.co.msingi.cims.common.web.RateLimiter(30, 60_000, java.time.Clock.systemUTC());

    private static void limit(tz.co.msingi.cims.common.web.RateLimiter l, jakarta.servlet.http.HttpServletRequest req) {
        if (!l.tryAcquire(req.getRemoteAddr())) {
            throw new tz.co.msingi.cims.common.exception.TooManyRequestsException("Too many requests. Please wait a little and try again.");
        }
    }

    // ---------------------------------------------------------------- public: parents

    @Operation(summary = "Whether the school takes requests for places now, for which year, and its classes")
    @GetMapping("/api/public/enrolment")
    public EnrolmentRequestService.PublicInfo info() {
        return service.publicInfo();
    }

    @Operation(summary = "A parent asks for a place for a child, with the birth certificate and (for a transfer) the transfer letter and school report")
    @PostMapping(value = "/api/public/enrolment", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public EnrolmentRequestService.Submitted submit(@RequestPart("request") EnrolmentRequestService.RequestInput request,
                                                    @RequestPart(value = "birthCertificate", required = false) MultipartFile birthCertificate,
                                                    @RequestPart(value = "transferLetter", required = false) MultipartFile transferLetter,
                                                    @RequestPart(value = "schoolReport", required = false) MultipartFile schoolReport,
                                                    @RequestPart(value = "photo", required = false) MultipartFile photo,
                                                    jakarta.servlet.http.HttpServletRequest req) throws IOException {
        limit(sends, req);
        Map<String, MultipartFile> files = new LinkedHashMap<>();
        files.put("BIRTH_CERTIFICATE", birthCertificate);
        files.put("TRANSFER_LETTER", transferLetter);
        files.put("SCHOOL_REPORT", schoolReport);
        files.put("PHOTO", photo);
        return service.submit(request, files);
    }

    @Operation(summary = "A parent checks a request by its reference and the phone it was made with")
    @GetMapping("/api/public/enrolment/status")
    public EnrolmentRequestService.PublicStatus status(@RequestParam String reference, @RequestParam String phone, jakarta.servlet.http.HttpServletRequest req) {
        limit(looks, req);
        return service.status(reference, phone);
    }

    // ---------------------------------------------------------------- the school's office

    @GetMapping("/api/enrolment-requests/settings")
    @PreAuthorize(READ)
    public EnrolmentRequestService.Settings settings() {
        return service.settings();
    }

    @PutMapping("/api/enrolment-requests/settings")
    @PreAuthorize(WRITE)
    public EnrolmentRequestService.Settings saveSettings(@RequestBody EnrolmentRequestService.SettingsInput in) {
        return service.saveSettings(in);
    }

    @GetMapping("/api/enrolment-requests")
    @PreAuthorize(READ)
    public List<EnrolmentRequestService.Row> list(@RequestParam(required = false) String status, @RequestParam(required = false) Long classId,
                                                  @RequestParam(required = false) String q) {
        return service.list(status, classId, q);
    }

    @GetMapping("/api/enrolment-requests/{id}")
    @PreAuthorize(READ)
    public EnrolmentRequestService.Detail get(@PathVariable Long id) {
        return service.get(id);
    }

    @GetMapping("/api/enrolment-requests/{id}/documents/{documentId}")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> document(@PathVariable Long id, @PathVariable Long documentId) {
        EnrolmentRequestService.FileContent f = service.document(id, documentId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(f.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(f.data());
    }

    @PostMapping("/api/enrolment-requests/{id}/decision")
    @PreAuthorize(WRITE)
    public EnrolmentRequestService.Detail decide(@PathVariable Long id, @RequestBody EnrolmentRequestService.DecisionInput in) {
        return service.decide(id, in);
    }

    public record EnrolInput(Long intakeId) {
    }

    @PostMapping("/api/enrolment-requests/{id}/enrol")
    // b460: the Enrolment Officer enrols the children they offered places to (the manual and the training kit say so)
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','PRINCIPAL','ADMISSIONS_OFFICER')")
    public EnrolmentRequestService.Detail enrol(@PathVariable Long id, @RequestBody(required = false) EnrolInput in) {
        return service.enrol(id, in == null ? null : in.intakeId());
    }
}
