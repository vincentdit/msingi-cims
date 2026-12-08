package tz.co.msingi.cims.finance.nmb;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.platform.imports.ImportService;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.List;
import java.util.Map;

/** b253: NMB Bank: the college's settings (Bursar, administrator), its credits for the bursary, and the address NMB calls. */
@Tag(name = "NMB Bank")
@RestController
@RequiredArgsConstructor
public class NmbController {

    private static final String SETUP = "hasAnyRole('INSTITUTION_ADMIN','BURSAR')";
    private static final String BURSARY = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT')";

    private final NmbService nmb;
    private final NmbJob job;

    public record SendRequest(@NotEmpty List<NmbService.SendLine> lines) {
    }

    public record AsideRequest(@Size(max = 300) String reason) {
    }

    @GetMapping("/api/finance/nmb")
    @PreAuthorize(BURSARY)
    public NmbService.View view() {
        return nmb.view();
    }

    @PutMapping("/api/finance/nmb")
    @PreAuthorize(SETUP)
    public NmbService.View save(@Valid @RequestBody NmbService.SaveRequest req) {
        return nmb.save(req);
    }

    @PostMapping("/api/finance/nmb/test")
    @PreAuthorize(SETUP)
    public NmbService.View test() {
        return nmb.test();
    }

    @PostMapping("/api/finance/nmb/notify-address")
    @PreAuthorize(SETUP)
    public NmbService.View newAddress() {
        return nmb.newNotifyAddress();
    }

    @PostMapping("/api/finance/nmb/fetch")
    @PreAuthorize(BURSARY)
    public NmbService.Fetched fetch() {
        return nmb.fetch();
    }

    @GetMapping("/api/finance/nmb/credits")
    @PreAuthorize(BURSARY)
    public List<NmbService.Line> credits(@RequestParam(required = false) String status) {
        return nmb.lines(status);
    }

    @PostMapping("/api/finance/nmb/credits/send")
    @PreAuthorize(BURSARY)
    public ImportService.BatchView send(@Valid @RequestBody SendRequest req) {
        return nmb.send(req.lines());
    }

    @PostMapping("/api/finance/nmb/credits/{id}/aside")
    @PreAuthorize(BURSARY)
    public Map<String, String> aside(@PathVariable Long id, @Valid @RequestBody AsideRequest req) {
        nmb.setAside(id, req.reason());
        return Map.of("status", "SET_ASIDE");
    }

    /**
     * NMB's call when money reaches the college's account (https://{college}/api/integrations/nmb/{token}). What it says is not believed:
     * CIMS reads the account from NMB itself, at once, in the background.
     */
    @Operation(summary = "NMB tells the college that money reached its account")
    @PostMapping("/api/integrations/nmb/{token}")
    public ResponseEntity<Map<String, Object>> nudge(@PathVariable String token, @RequestBody(required = false) String ignored) {
        if (!nmb.tokenMatches(token)) return ResponseEntity.status(403).body(Map.of("status", "REJECTED"));
        job.nudge(TenantContext.require());
        return ResponseEntity.ok(Map.of("status", "ACCEPTED"));
    }
}
