package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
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
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Biodata;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.BiodataRequest;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Filter;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Options;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Pull;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.RowPage;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Summary;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * The college's applicants as NACTVET's verification lists them, with their SVIDs (b103), and their registration at NACTVET with
 * the particulars it needs (b104); the applicant's and student's own particulars in their portals.
 */
@RestController
@RequiredArgsConstructor
public class NactvetVerifiedController {

    private static final String BASE = "/api/admission/nactvet-verified";
    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','MANAGEMENT_VIEWER')";
    private static final String OFFICE = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')";

    private final tz.co.msingi.cims.platform.jobs.JobService jobService;
    private final NactvetVerifiedService service;
    private final NactvetVerifiedRegistry registry;
    private final NactvetVerifiedJobs jobs;
    /** Making students is the registry's (as a Students file of Data import, b111). */
    private static final String REGISTRY = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')";

    public record PullRequest(List<String> years, List<String> intakes) {
    }

    public record YearIntake(String year, String intake) {
    }

    @GetMapping(BASE + "/options")
    @PreAuthorize(READ)
    public Options options() {
        return service.options();
    }

    @GetMapping(BASE + "/pulls")
    @PreAuthorize(READ)
    public List<Pull> pulls(@RequestParam(defaultValue = "20") int limit) {
        return service.pulls(limit);
    }

    @PostMapping(BASE + "/pulls")
    @PreAuthorize(OFFICE)
    public List<Pull> start(@RequestBody PullRequest req) {
        return service.start(req.years(), req.intakes());
    }

    public record NightlyRequest(boolean on) {
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b274: switch the nightly refresh of the college's NACTVET lists on or off")
    @PutMapping(BASE + "/nightly")
    @PreAuthorize(OFFICE)
    public Options nightly(@RequestBody NightlyRequest req) {
        return service.setNightly(req.on());
    }

    @PostMapping(BASE + "/pulls/{id}/resume")
    @PreAuthorize(OFFICE)
    public Pull resume(@PathVariable Long id) {
        return service.resume(id);
    }

    @PostMapping(BASE + "/pulls/stop")
    @PreAuthorize(OFFICE)
    public Map<String, Integer> stop() {
        return Map.of("stopped", service.stop());
    }

    @PostMapping(BASE + "/checks")
    @PreAuthorize(OFFICE)
    public Pull check(@RequestBody YearIntake req) {
        return service.check(req.year(), req.intake());
    }

    @PostMapping(BASE + "/registrations")
    @PreAuthorize(OFFICE)
    public Pull register(@RequestBody YearIntake req) {
        return service.register(req.year(), req.intake());
    }

    @GetMapping(BASE + "/students")
    @PreAuthorize(REGISTRY)
    public NactvetVerifiedRegistry.Preview studentsPreview(@RequestParam String year, @RequestParam String intake) {
        return registry.preview(year, intake);
    }

    @PostMapping(BASE + "/students")
    @PreAuthorize(REGISTRY)
    public NactvetVerifiedRegistry.Brought students(@RequestBody YearIntake req) {
        return registry.bring(req.year(), req.intake());
    }

    @PostMapping(BASE + "/biodata/ask")
    @PreAuthorize(OFFICE)
    public org.springframework.http.ResponseEntity<Object> ask(@RequestBody YearIntake req, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobService.respond(background, "Asking applicants to complete their details", () -> Map.of("asked", service.askToComplete(req.year(), req.intake())));
    }

    @GetMapping(BASE + "/summary")
    @PreAuthorize(READ)
    public List<Summary> summary() {
        return service.summaries();
    }

    @GetMapping(BASE)
    @PreAuthorize(READ)
    public RowPage rows(@RequestParam(required = false) String year, @RequestParam(required = false) String intake,
                        @RequestParam(required = false) String outcome, @RequestParam(required = false) String match,
                        @RequestParam(required = false) Long programmeId, @RequestParam(required = false) String q,
                        @RequestParam(required = false) String registration,
                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.rows(new Filter(year, intake, outcome, match, programmeId, q, registration), page, size);
    }

    @GetMapping(value = BASE + "/export.csv", produces = "text/csv")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> csv(@RequestParam(required = false) String year, @RequestParam(required = false) String intake,
                                      @RequestParam(required = false) String outcome, @RequestParam(required = false) String match,
                                      @RequestParam(required = false) Long programmeId, @RequestParam(required = false) String q,
                                      @RequestParam(required = false) String registration) {
        byte[] body = service.csv(new Filter(year, intake, outcome, match, programmeId, q, registration)).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"nactvet-verified.csv\"").body(body);
    }

    @GetMapping(BASE + "/{id}/biodata")
    @PreAuthorize(READ)
    public Biodata biodata(@PathVariable Long id) {
        return service.biodata(id);
    }

    /** b250: one applicant's particulars sent to NACTVET in each layout until NACTVET takes them; the layout is kept for the college. */
    @PostMapping(BASE + "/{id}/try-biodata")
    @PreAuthorize(OFFICE)
    public NactvetVerifiedJobs.Trial tryBiodata(@PathVariable Long id) {
        return jobs.tryBiodata(id);
    }

    @PutMapping(BASE + "/{id}/biodata")
    @PreAuthorize(OFFICE)
    public Biodata saveBiodata(@PathVariable Long id, @RequestBody BiodataRequest req) {
        return service.saveBiodata(id, req);
    }

    // the applicant's and the student's own particulars for NACTVET

    @GetMapping("/api/applicant/nactvet-details")
    @PreAuthorize("hasRole('APPLICANT')")
    public List<Biodata> applicantDetails() {
        return service.mine(false);
    }

    @PutMapping("/api/applicant/nactvet-details/{id}")
    @PreAuthorize("hasRole('APPLICANT')")
    public Biodata saveApplicantDetails(@PathVariable Long id, @RequestBody BiodataRequest req) {
        return service.saveMine(false, id, req);
    }

    @GetMapping("/api/student/nactvet-details")
    @PreAuthorize("hasRole('STUDENT')")
    public List<Biodata> studentDetails() {
        return service.mine(true);
    }

    @PutMapping("/api/student/nactvet-details/{id}")
    @PreAuthorize("hasRole('STUDENT')")
    public Biodata saveStudentDetails(@PathVariable Long id, @RequestBody BiodataRequest req) {
        return service.saveMine(true, id, req);
    }
}
