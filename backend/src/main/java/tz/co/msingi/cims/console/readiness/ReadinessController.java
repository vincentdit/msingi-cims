package tz.co.msingi.cims.console.readiness;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Go-live checks per college in the platform console (b85). */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
@PreAuthorize(PlatformAccess.STAFF)
public class ReadinessController {

    private final ReadinessService readiness;

    @Operation(summary = "Every college with its go-live verdict and counts (without the HTTPS checks)")
    @GetMapping("/api/platform/readiness")
    public List<ReadinessService.Summary> all() {
        return readiness.summaries();
    }

    @Operation(summary = "A college's go-live check: what is in place, what is missing and where to put it right")
    @GetMapping("/api/platform/institutions/{id}/readiness")
    public ReadinessService.Report one(@PathVariable Long id, @RequestParam(defaultValue = "true") boolean https) {
        return readiness.report(id, https);
    }
}
