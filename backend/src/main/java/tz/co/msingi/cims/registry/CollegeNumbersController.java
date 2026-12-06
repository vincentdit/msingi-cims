package tz.co.msingi.cims.registry;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** b222: college registration numbers for students who came in from NACTVET with NACTVET's number as theirs. */
@RestController
@RequestMapping("/api/registry/college-numbers")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')")
public class CollegeNumbersController {

    private final CollegeNumbersService service;
    private final tz.co.msingi.cims.platform.jobs.JobService jobs;

    @Operation(summary = "How many students have NACTVET's number as their registration number, with examples")
    @GetMapping
    public CollegeNumbersService.Preview preview() {
        return service.preview();
    }

    @Operation(summary = "Give them college registration numbers in the CIMS format; NACTVET's number stays their NACTVET number")
    @PostMapping
    public org.springframework.http.ResponseEntity<?> give(@org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b225: in the background, with a progress bar (GET /api/jobs/{id}); the result is the job's result
        if (background) return org.springframework.http.ResponseEntity.accepted().body(jobs.start("Giving college registration numbers", service::give));
        return org.springframework.http.ResponseEntity.ok(service.give());
    }
}
