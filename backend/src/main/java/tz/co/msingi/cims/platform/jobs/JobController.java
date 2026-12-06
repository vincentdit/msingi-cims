package tz.co.msingi.cims.platform.jobs;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** b225: how far work started in the background has got (percentage, stage, what it is doing) and, when done, its result. */
@RestController
@RequiredArgsConstructor
public class JobController {

    private final JobService jobs;

    @Operation(summary = "How far a background job has got, for its progress bar; the result once it is done")
    @GetMapping({"/api/jobs/{id}", "/api/platform/jobs/{id}"})
    @PreAuthorize("isAuthenticated()")
    public JobService.JobView get(@PathVariable String id) {
        return jobs.get(id);
    }
}
