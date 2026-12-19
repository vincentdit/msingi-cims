package tz.co.msingi.cims.admission.verification;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import java.util.Map;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.admission.verification.VerificationDtos.ApplicantRow;
import tz.co.msingi.cims.admission.verification.VerificationDtos.ImportRequest;
import tz.co.msingi.cims.admission.verification.VerificationDtos.OutcomeResult;
import tz.co.msingi.cims.admission.verification.VerificationDtos.Overview;
import tz.co.msingi.cims.admission.verification.VerificationDtos.ResolveQueryRequest;
import tz.co.msingi.cims.admission.verification.VerificationDtos.SubmissionView;
import tz.co.msingi.cims.admission.verification.VerificationDtos.SubmitRequest;
import tz.co.msingi.cims.admission.verification.VerificationDtos.WithdrawRequest;

import java.nio.charset.StandardCharsets;

/** NACTVET admission verification and offer tracking for an admission window (BP-04). */
@Tag(name = "Admissions office — NACTVET verification")
@RestController
@RequestMapping("/api/admission")
@RequiredArgsConstructor
public class VerificationController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','MANAGEMENT_VIEWER')";
    private static final String OFFICE = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER')";

    private final tz.co.msingi.cims.platform.jobs.JobService jobs;
    private final VerificationService service;
    private final NactvetCorrectionService corrections;   // b410 (R-10)
    private final ApplicantContactsService contacts;      // b410 (R-10)
    private final NactvetContactsWorkbook workbook;
    private final NactvetUploadKeyService uploadKey;
    private final tz.co.msingi.cims.admission.offer.OfferService offers;

    public record UploadKeyRequest(String key) {
    }

    @Operation(summary = "b146: exactly what Submit by API would send NACTVET, one programme per entry, without the key")
    @GetMapping("/windows/{windowId}/nactvet-upload-preview")
    @PreAuthorize(OFFICE)
    public List<Map<String, Object>> uploadPreview(@PathVariable Long windowId, @RequestParam(required = false) String paymentReference,
                                                   @RequestParam(required = false) List<Long> applicationIds) {
        return service.uploadPreview(windowId, paymentReference, applicationIds);
    }

    @Operation(summary = "b145: whether the institution's own NACTVET upload key is set (never the key itself)")
    @GetMapping("/nactvet-upload-key")
    @PreAuthorize(READ)
    public NactvetUploadKeyService.KeyStatus uploadKey() {
        return uploadKey.status();
    }

    @Operation(summary = "b145: set the institution's own NACTVET upload key (kept encrypted, never shown again)")
    @PutMapping("/nactvet-upload-key")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public NactvetUploadKeyService.KeyStatus setUploadKey(@RequestBody UploadKeyRequest req) {
        return uploadKey.save(req.key());
    }

    @Operation(summary = "b145: remove the institution's own NACTVET upload key")
    @DeleteMapping("/nactvet-upload-key")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public NactvetUploadKeyService.KeyStatus removeUploadKey() {
        return uploadKey.clear();
    }

    @Operation(summary = "b165: whether the college's NACTVET payment key (for checking the verification fee's balance) is set")
    @GetMapping("/nactvet-payment-key")
    @PreAuthorize(READ)
    public NactvetUploadKeyService.KeyStatus paymentKey() {
        return uploadKey.status(NactvetUploadKeyService.Purpose.PAYMENT);
    }

    @Operation(summary = "b165: set the college's NACTVET payment key (kept encrypted, never shown again)")
    @PutMapping("/nactvet-payment-key")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public NactvetUploadKeyService.KeyStatus setPaymentKey(@RequestBody UploadKeyRequest req) {
        return uploadKey.save(NactvetUploadKeyService.Purpose.PAYMENT, req.key());
    }

    @Operation(summary = "b165: remove the college's NACTVET payment key")
    @DeleteMapping("/nactvet-payment-key")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public NactvetUploadKeyService.KeyStatus removePaymentKey() {
        return uploadKey.clear(NactvetUploadKeyService.Purpose.PAYMENT);
    }

    @Operation(summary = "b265: whether the college's NACTVET services key or api_code (status changes, next levels) is set")
    @GetMapping("/nactvet-service-key/{part}")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN', 'REGISTRAR')")
    public NactvetUploadKeyService.KeyStatus serviceKey(@PathVariable String part) {
        return uploadKey.status(servicePart(part));
    }

    @Operation(summary = "b265: set the college's NACTVET services key or api_code (kept encrypted, never shown again)")
    @PutMapping("/nactvet-service-key/{part}")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public NactvetUploadKeyService.KeyStatus setServiceKey(@PathVariable String part, @RequestBody UploadKeyRequest req) {
        return uploadKey.save(servicePart(part), req.key());
    }

    @Operation(summary = "b265: remove the college's NACTVET services key or api_code")
    @DeleteMapping("/nactvet-service-key/{part}")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public NactvetUploadKeyService.KeyStatus removeServiceKey(@PathVariable String part) {
        return uploadKey.clear(servicePart(part));
    }

    private static NactvetUploadKeyService.Purpose servicePart(String part) {
        return switch (part) {
            case "key" -> NactvetUploadKeyService.Purpose.SERVICE;
            case "code" -> NactvetUploadKeyService.Purpose.APICODE;
            default -> throw new tz.co.msingi.cims.common.exception.BusinessRuleException("UNKNOWN_KEY", "The part is key or code");
        };
    }

    @Operation(summary = "Verification overview: applicants ready to submit, submissions, outcomes and offers")
    @GetMapping("/windows/{windowId}/verification")
    @PreAuthorize(READ)
    public Overview overview(@PathVariable Long windowId) {
        return service.overview(windowId);
    }

    @Operation(summary = "Submit selected applicants that pass pre-validation to NACTVET (API or file)")
    @PostMapping("/windows/{windowId}/nactvet-submissions")
    @PreAuthorize(OFFICE)
    public SubmissionView submit(@PathVariable Long windowId, @Valid @RequestBody SubmitRequest req) {
        return service.submit(windowId, req.channel(), req.paymentReference(), req.applicationIds());
    }

    @Operation(summary = "How far the submission to NACTVET running for this window has got, in per cent (b169)")
    @GetMapping("/windows/{windowId}/nactvet-submit-progress")
    @PreAuthorize(OFFICE)
    public SubmitProgress.Progress submitProgress(@PathVariable Long windowId) {
        return service.submitProgress(windowId);
    }

    @Operation(summary = "Take NACTVET's verification for the selected applicants NACTVET has already verified and approved (b168)")
    @PostMapping("/windows/{windowId}/nactvet-verification-taken")
    @PreAuthorize(OFFICE)
    public org.springframework.http.ResponseEntity<Object> takeNactvetVerification(@PathVariable Long windowId, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Taking NACTVET's verification", () -> Map.of("offered", service.takeNactvetVerification(windowId)));
    }

    @Operation(summary = "b269: what NACTVET's lists (as last pulled) decide for the applicants sent and still waiting")
    @GetMapping("/windows/{windowId}/nactvet-list-outcomes")
    @PreAuthorize(OFFICE)
    public VerificationService.ListOutcomes listOutcomes(@PathVariable Long windowId) {
        return service.listOutcomesPreview(windowId);
    }

    @Operation(summary = "b269: record NACTVET's decisions from its lists for the applicants sent and still waiting")
    @PostMapping("/windows/{windowId}/nactvet-list-outcomes")
    @PreAuthorize(OFFICE)
    public org.springframework.http.ResponseEntity<Object> takeListOutcomes(@PathVariable Long windowId, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Recording NACTVET's decisions", () -> service.takeListOutcomes(windowId));
    }

    @Operation(summary = "Withdraw a batch NACTVET has answered for none of its applicants; they go back to Ready to submit")
    @PostMapping("/nactvet-submissions/{id}/withdraw")
    @PreAuthorize(OFFICE)
    public SubmissionView withdraw(@PathVariable Long id, @Valid @RequestBody WithdrawRequest req) {
        return service.withdraw(id, req.reason());
    }

    @Operation(summary = "Fetch outcomes of an API submission from NACTVET")
    @PostMapping("/nactvet-submissions/{id}/fetch-outcomes")
    @PreAuthorize(OFFICE)
    public org.springframework.http.ResponseEntity<Object> fetch(@PathVariable Long id, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Fetching NACTVET's outcomes", () -> service.fetchOutcomes(id));
    }

    @Operation(summary = "Import NACTVET's outcome file (CSV: reference,index_number,outcome,reason,verification_no,multiple_admission)")
    @PostMapping("/nactvet-submissions/{id}/outcomes")
    @PreAuthorize(OFFICE)
    public org.springframework.http.ResponseEntity<Object> importOutcomes(@PathVariable Long id, @Valid @RequestBody ImportRequest req, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Importing NACTVET's outcomes", () -> service.importOutcomes(id, req.csv()));
    }

    @Operation(summary = "Download the submission (NACTVET template) or a pre-filled outcome template")
    @GetMapping(value = "/nactvet-submissions/{id}/file", produces = "text/csv")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> file(@PathVariable Long id, @RequestParam(defaultValue = "submission") String kind) {
        boolean outcomes = "outcomes".equals(kind);
        String csv = outcomes ? service.outcomeTemplate(id) : service.submissionFile(id);
        String name = (outcomes ? "nactvet-outcomes-" : "nactvet-submission-") + id + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(("﻿" + csv).getBytes(StandardCharsets.UTF_8));
    }

    @Operation(summary = "b163: what is left of the NACTVET verification fee paid under a payment reference")
    @GetMapping("/nactvet-payment-balance")
    @PreAuthorize(OFFICE)
    public tz.co.msingi.cims.integration.nactvet.NactvetGateway.PaymentBalance paymentBalance(@RequestParam String reference) {
        return corrections.paymentBalance(reference);
    }

    @Operation(summary = "b157: the contacts NACTVET needs, for the applicants waiting to be submitted, as a coloured workbook to fill in")
    @GetMapping("/windows/{windowId}/nactvet-contacts.xlsx")
    @PreAuthorize(OFFICE)
    public ResponseEntity<byte[]> contactsWorkbook(@PathVariable Long windowId, @RequestParam(defaultValue = "false") boolean all) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"nactvet-contacts-" + windowId + ".xlsx\"")
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(workbook.download(windowId, all));
    }

    @Operation(summary = "b157: load the filled-in contacts workbook; rows with a wrong value are reported and left as they were")
    @PostMapping(value = "/windows/{windowId}/nactvet-contacts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(OFFICE)
    public ApplicantContactsService.ContactsImport loadContacts(@PathVariable Long windowId,
                                                           @org.springframework.web.bind.annotation.RequestPart("file") org.springframework.web.multipart.MultipartFile file) {
        return workbook.load(windowId, file);
    }

    @Operation(summary = "b151: the contacts and next of kin NACTVET needs, as CIMS has them")
    @GetMapping("/applications/{applicationId}/nactvet-contacts")
    @PreAuthorize(OFFICE)
    public ApplicantContactsService.Contacts contacts(@PathVariable Long applicationId) {
        return contacts.contacts(applicationId);
    }

    @Operation(summary = "b151: complete the contacts and next of kin NACTVET needs (an empty field keeps what CIMS has)")
    @PutMapping("/applications/{applicationId}/nactvet-contacts")
    @PreAuthorize(OFFICE)
    public ApplicantContactsService.Contacts saveContacts(@PathVariable Long applicationId, @RequestBody ApplicantContactsService.Contacts c) {
        return contacts.saveContacts(applicationId, c);
    }

    @Operation(summary = "Record how a NACTVET query was resolved; the applicant is included in the next submission")
    @PostMapping("/applications/{applicationId}/resolve-query")
    @PreAuthorize(OFFICE)
    public ApplicantRow resolve(@PathVariable Long applicationId, @Valid @RequestBody ResolveQueryRequest req) {
        return service.resolveQuery(applicationId, req.remarks());
    }

    public record CorrectionRequest(@jakarta.validation.constraints.Size(max = 40) String paymentReference,
                                    @jakarta.validation.constraints.Size(max = 500) String note) {
    }

    @Operation(summary = "b267: what a NACTVET correction of the applicant would go with, and the corrections sent before")
    @GetMapping("/applications/{applicationId}/nactvet-correction")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')")
    public NactvetCorrectionService.CorrectionDraft correction(@PathVariable Long applicationId) {
        return corrections.correctionDraft(applicationId);
    }

    @Operation(summary = "b273: the request a correction of the applicant sends to NACTVET, with the upload key left out")
    @GetMapping("/applications/{applicationId}/nactvet-correction/payload")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')")
    public Map<String, Object> correctionPayload(@PathVariable Long applicationId, @RequestParam(required = false) String paymentReference) {
        return corrections.correctionPayload(applicationId, paymentReference);
    }

    @Operation(summary = "b268: the applicants of a year and intake whose corrections can be sent to NACTVET at once")
    @GetMapping("/nactvet-corrections/candidates")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')")
    public List<NactvetCorrectionService.CorrectionCandidate> correctionCandidates(@RequestParam(required = false) String year,
                                                                             @RequestParam(required = false) String intake) {
        return corrections.correctionCandidates(year, intake);
    }

    @Operation(summary = "b267: send the applicant's corrected particulars to NACTVET (api-out-service/error-correction)")
    @PostMapping("/applications/{applicationId}/nactvet-correction")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')")
    public NactvetCorrectionService.CorrectionDraft sendCorrection(@PathVariable Long applicationId, @Valid @RequestBody CorrectionRequest req) {
        return corrections.sendCorrection(applicationId, req.paymentReference(), req.note());
    }

    // ------------------------------------------------------------------ b385: the office answers an offer for the applicant

    private static final String OFFERS = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')";

    public record OfficeAcceptRequest(@jakarta.validation.constraints.NotNull tz.co.msingi.cims.admission.offer.OfferService.AnsweredHow how,
                                      @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 500) String note,
                                      @jakarta.validation.constraints.Size(max = 40) String confirmationCode) {
    }

    public record OfficeDeclineRequest(@jakarta.validation.constraints.NotNull tz.co.msingi.cims.admission.offer.OfferService.AnsweredHow how,
                                       @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 500) String note,
                                       @jakarta.validation.constraints.Size(max = 300) String reason) {
    }

    public record ExtendRequest(int days, @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 300) String reason) {
    }

    @Operation(summary = "b385: record the applicant's acceptance of the offer on their behalf (phone, visit, letter, email)")
    @PostMapping("/applications/{applicationId}/offer/accept-for-applicant")
    @PreAuthorize(OFFERS)
    public ResponseEntity<Void> acceptForApplicant(@PathVariable Long applicationId, @Valid @RequestBody OfficeAcceptRequest req) {
        offers.acceptForApplicant(applicationId, req.how(), req.note(), req.confirmationCode());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "b385: record that the applicant declines the offer, on their behalf")
    @PostMapping("/applications/{applicationId}/offer/decline-for-applicant")
    @PreAuthorize(OFFERS)
    public ResponseEntity<Void> declineForApplicant(@PathVariable Long applicationId, @Valid @RequestBody OfficeDeclineRequest req) {
        offers.declineForApplicant(applicationId, req.how(), req.note(), req.reason());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "b385: give the applicant more days to answer the offer (a lapsed offer opens again)")
    @PostMapping("/applications/{applicationId}/offer/extend")
    @PreAuthorize(OFFERS)
    public ResponseEntity<Void> extendOffer(@PathVariable Long applicationId, @Valid @RequestBody ExtendRequest req) {
        offers.extend(applicationId, req.days(), req.reason());
        return ResponseEntity.noContent().build();
    }
}
