package tz.co.msingi.cims.console.readiness;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

/** The college's own go-live check, for its administrator (b87). */
@Tag(name = "Institution")
@RestController
@RequiredArgsConstructor
public class CollegeReadinessController {

    private final ReadinessService readiness;

    @Operation(summary = "What the college still has to put in place before going live, and where")
    @GetMapping("/api/admin/readiness")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public ReadinessService.Report mine() {
        return readiness.forCollege(TenantContext.requireTenantId());
    }
}
