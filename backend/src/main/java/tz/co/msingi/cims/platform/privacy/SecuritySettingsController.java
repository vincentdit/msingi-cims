package tz.co.msingi.cims.platform.privacy;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Security settings")
@RestController
@RequestMapping("/api/security-settings")
@RequiredArgsConstructor
@PreAuthorize("hasRole('INSTITUTION_ADMIN')")
public class SecuritySettingsController {

    private final SecuritySettingsService service;

    @Operation(summary = "MFA policy, idle sign-out and retention periods")
    @GetMapping
    public SecuritySettingsService.Settings get() {
        return service.get();
    }

    @Operation(summary = "Staff and two-step sign-in: who has set it up, and who a required rule would cover (b421)")
    @GetMapping("/two-step")
    public SecuritySettingsService.TwoStep twoStep() {
        return service.twoStep();
    }

    @PutMapping
    public SecuritySettingsService.Settings save(@Valid @RequestBody SecuritySettingsService.Settings s) {
        return service.save(s);
    }
}
