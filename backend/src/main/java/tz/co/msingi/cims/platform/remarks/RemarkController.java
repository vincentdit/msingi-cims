package tz.co.msingi.cims.platform.remarks;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** b186: built-in suggestions for remark, reason and note fields (staff). */
@Tag(name = "Remark suggestions")
@RestController
@RequestMapping("/api/remarks")
@RequiredArgsConstructor
public class RemarkController {

    private final RemarkService service;

    public record UsedRequest(List<RemarkService.Used> items) {
    }

    public record HideRequest(String field, String text) {
    }

    @Operation(summary = "Suggestions for a remark field; other query parameters are the record's context")
    @GetMapping("/suggestions")
    @PreAuthorize("isAuthenticated() and !hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER')")
    public List<RemarkService.Suggestion> suggest(@RequestParam String field, @RequestParam Map<String, String> params) {
        Map<String, String> ctx = new HashMap<>(params);
        ctx.remove("field");
        return service.suggest(field, ctx);
    }

    @Operation(summary = "Remember remarks that went out with a saved form")
    @PostMapping("/used")
    @PreAuthorize("isAuthenticated() and !hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER')")
    public Map<String, Integer> used(@RequestBody UsedRequest r) {
        return Map.of("remembered", service.used(r.items()));
    }

    @Operation(summary = "Stop offering a suggestion in a field")
    @PostMapping("/hide")
    @PreAuthorize("isAuthenticated() and !hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER')")
    public void hide(@RequestBody HideRequest r) {
        service.hide(r.field(), r.text());
    }
}
