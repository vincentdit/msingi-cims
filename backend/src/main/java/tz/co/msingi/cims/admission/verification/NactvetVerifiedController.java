package tz.co.msingi.cims.admission.verification;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Filter;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Options;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Pull;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.RowPage;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService.Summary;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** The college's applicants as NACTVET's verification lists them, with their SVIDs, pulled from NACTVET by the college (b103). */
@RestController
@RequestMapping("/api/admission/nactvet-verified")
@RequiredArgsConstructor
public class NactvetVerifiedController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','MANAGEMENT_VIEWER')";
    private static final String OFFICE = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','REGISTRAR')";

    private final NactvetVerifiedService service;

    public record PullRequest(List<String> years, List<String> intakes) {
    }

    @GetMapping("/options")
    @PreAuthorize(READ)
    public Options options() {
        return service.options();
    }

    @GetMapping("/pulls")
    @PreAuthorize(READ)
    public List<Pull> pulls(@RequestParam(defaultValue = "20") int limit) {
        return service.pulls(limit);
    }

    @PostMapping("/pulls")
    @PreAuthorize(OFFICE)
    public List<Pull> start(@RequestBody PullRequest req) {
        return service.start(req.years(), req.intakes());
    }

    @PostMapping("/pulls/{id}/resume")
    @PreAuthorize(OFFICE)
    public Pull resume(@PathVariable Long id) {
        return service.resume(id);
    }

    @PostMapping("/pulls/stop")
    @PreAuthorize(OFFICE)
    public Map<String, Integer> stop() {
        return Map.of("stopped", service.stop());
    }

    @GetMapping("/summary")
    @PreAuthorize(READ)
    public List<Summary> summary() {
        return service.summaries();
    }

    @GetMapping
    @PreAuthorize(READ)
    public RowPage rows(@RequestParam(required = false) String year, @RequestParam(required = false) String intake,
                        @RequestParam(required = false) String outcome, @RequestParam(required = false) String match,
                        @RequestParam(required = false) Long programmeId, @RequestParam(required = false) String q,
                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.rows(new Filter(year, intake, outcome, match, programmeId, q), page, size);
    }

    @GetMapping(value = "/export.csv", produces = "text/csv")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> csv(@RequestParam(required = false) String year, @RequestParam(required = false) String intake,
                                      @RequestParam(required = false) String outcome, @RequestParam(required = false) String match,
                                      @RequestParam(required = false) Long programmeId, @RequestParam(required = false) String q) {
        byte[] body = service.csv(new Filter(year, intake, outcome, match, programmeId, q)).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"nactvet-verified.csv\"").body(body);
    }
}
