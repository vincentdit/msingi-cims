package tz.co.msingi.cims.console.billing;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.platform.jobs.JobLock;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** b254: Msingi's NMB account in the console (Billing › Payment collection), the address NMB calls, and the reading every five minutes. */
@Slf4j
@RestController
@RequiredArgsConstructor
public class MsingiNmbController {

    private final MsingiNmbService nmb;
    private final JobLock jobLock;
    private final ExecutorService nudged = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "msingi-nmb-nudge");
        t.setDaemon(true);
        return t;
    });

    public record AsideRequest(@Size(max = 300) String reason) {
    }

    @GetMapping("/api/platform/billing/nmb")
    @PreAuthorize(PlatformAccess.FINANCE)
    public MsingiNmbService.View view() {
        return nmb.view();
    }

    @PutMapping("/api/platform/billing/nmb")
    @PreAuthorize(PlatformAccess.ADMIN)
    public MsingiNmbService.View save(@Valid @RequestBody MsingiNmbService.SaveRequest req) {
        return nmb.save(req);
    }

    @PostMapping("/api/platform/billing/nmb/test")
    @PreAuthorize(PlatformAccess.FINANCE)
    public MsingiNmbService.View test() {
        return nmb.test();
    }

    @PostMapping("/api/platform/billing/nmb/notify-address")
    @PreAuthorize(PlatformAccess.ADMIN)
    public MsingiNmbService.View newAddress() {
        return nmb.newNotifyAddress();
    }

    @PostMapping("/api/platform/billing/nmb/fetch")
    @PreAuthorize(PlatformAccess.FINANCE)
    public MsingiNmbService.Fetched fetch() {
        return nmb.fetch();
    }

    @GetMapping("/api/platform/billing/nmb/credits")
    @PreAuthorize(PlatformAccess.FINANCE)
    public List<MsingiNmbService.Line> credits() {
        return nmb.lines();
    }

    @PostMapping("/api/platform/billing/nmb/credits/{id}/aside")
    @PreAuthorize(PlatformAccess.FINANCE)
    public Map<String, String> aside(@PathVariable Long id, @Valid @RequestBody AsideRequest req) {
        nmb.setAside(id, req.reason());
        return Map.of("status", "SET_ASIDE");
    }

    /** NMB tells Msingi that money reached its account: the account is read from NMB at once; what the call says is not believed. */
    @Operation(summary = "NMB tells Msingi that money reached its account")
    @PostMapping("/api/integrations/msingi-collections/nmb/{token}")
    public ResponseEntity<Map<String, Object>> nudge(@PathVariable String token, @RequestBody(required = false) String ignored) {
        if (!nmb.tokenMatches(token)) return ResponseEntity.status(403).body(Map.of("status", "REJECTED"));
        nudged.submit(this::readIfActive);
        return ResponseEntity.ok(Map.of("status", "ACCEPTED"));
    }

    @Scheduled(fixedDelayString = "${CIMS_NMB_FETCH_MS:300000}", initialDelay = 120000)
    public void scheduled() {
        jobLock.runOnce("msingi-nmb-fetch", Duration.ofMinutes(10), Duration.ofSeconds(30), this::readIfActive);
    }

    private void readIfActive() {
        try {
            if (nmb.active()) nmb.fetch();
        } catch (RuntimeException e) {
            log.warn("Msingi NMB reading failed: {}", e.getMessage());
        }
    }
}
