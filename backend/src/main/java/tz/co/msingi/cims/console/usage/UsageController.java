package tz.co.msingi.cims.console.usage;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Usage reports per college in the platform console (b87). */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
@PreAuthorize(PlatformAccess.STAFF)
public class UsageController {

    private final UsageService usage;

    @Operation(summary = "Every college's use of CIMS in a month (yyyy-MM; this month when not given), with the month before")
    @GetMapping("/api/platform/usage")
    public UsageService.Month month(@RequestParam(required = false) String month) {
        return usage.month(month);
    }

    @Operation(summary = "One college's use of CIMS month by month")
    @GetMapping("/api/platform/institutions/{id}/usage")
    public UsageService.Trend trend(@PathVariable Long id, @RequestParam(required = false) String month, @RequestParam(defaultValue = "12") int months) {
        return usage.trend(id, month, months);
    }
}
