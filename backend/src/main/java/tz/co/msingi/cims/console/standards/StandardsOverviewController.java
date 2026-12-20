package tz.co.msingi.cims.console.standards;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** NACTVET standards across the colleges, in the platform console (b135). */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
@PreAuthorize(PlatformAccess.SUPPORT)
public class StandardsOverviewController {

    private final StandardsOverviewService overview;

    @Operation(summary = "Each college's latest NACTVET standards self-assessment: scores per criterion, items not assessed, overdue actions, expiries")
    @GetMapping("/api/platform/standards")
    public StandardsOverviewService.Overview overview() {
        return overview.overview();
    }
}
