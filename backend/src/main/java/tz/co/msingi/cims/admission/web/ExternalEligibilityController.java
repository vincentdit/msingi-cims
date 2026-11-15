package tz.co.msingi.cims.admission.web;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.admission.service.ExternalEligibilityService;
import tz.co.msingi.cims.admission.service.ExternalEligibilityService.Detail;
import tz.co.msingi.cims.admission.service.ExternalEligibilityService.Listing;
import tz.co.msingi.cims.admission.service.ExternalEligibilityService.NectaRequest;
import tz.co.msingi.cims.admission.service.ExternalEligibilityService.NtaRequest;

import java.util.Map;

/** Eligibility of applicants selected by other bodies, checked before NACTVET verification, and their corrections (b107). */
@RestController
@RequestMapping("/api/admission/external-eligibility")
@RequiredArgsConstructor
public class ExternalEligibilityController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','MANAGEMENT_VIEWER','AUDITOR')";
    private static final String WRITE = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER')";

    private final ExternalEligibilityService service;

    @GetMapping
    @PreAuthorize(READ)
    public Listing list(@RequestParam Long windowId, @RequestParam(required = false) String state, @RequestParam(required = false) String q) {
        return service.list(windowId, state, q);
    }

    @PostMapping("/windows/{windowId}/check")
    @PreAuthorize(WRITE)
    public Map<String, Integer> checkWindow(@PathVariable Long windowId) {
        return Map.of("checking", service.checkWindow(windowId));
    }

    @GetMapping("/{applicationId}")
    @PreAuthorize(READ)
    public Detail detail(@PathVariable Long applicationId) {
        return service.detail(applicationId);
    }

    @PostMapping("/{applicationId}/check")
    @PreAuthorize(WRITE)
    public Detail recheck(@PathVariable Long applicationId) {
        return service.recheck(applicationId);
    }

    @PostMapping("/{applicationId}/necta")
    @PreAuthorize(WRITE)
    public Detail necta(@PathVariable Long applicationId, @RequestBody NectaRequest req) {
        return service.fetchNecta(applicationId, req);
    }

    @PostMapping("/{applicationId}/nta-award")
    @PreAuthorize(WRITE)
    public Detail nta(@PathVariable Long applicationId, @RequestBody NtaRequest req) {
        return service.lookupNta(applicationId, req);
    }

    @DeleteMapping("/{applicationId}/qualifications/{qualificationId}")
    @PreAuthorize(WRITE)
    public Detail remove(@PathVariable Long applicationId, @PathVariable Long qualificationId) {
        return service.removeQualification(applicationId, qualificationId);
    }
}
