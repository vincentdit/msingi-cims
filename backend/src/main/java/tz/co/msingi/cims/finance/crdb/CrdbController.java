package tz.co.msingi.cims.finance.crdb;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.List;
import java.util.Map;

/**
 * b348: CRDB Bank as the college's biller: its settings (Bursar, administrator), the transactions CRDB reported, and the three addresses
 * CRDB calls (https://{college}/api/integrations/crdb/{secret}/verify, /payment and /status).
 */
@Tag(name = "CRDB Bank")
@RestController
@RequiredArgsConstructor
public class CrdbController {

    private static final String SETUP = "hasAnyRole('INSTITUTION_ADMIN','BURSAR')";
    private static final String BURSARY = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT')";

    private final CrdbService crdb;
    private final CrdbEndpoint endpoint;

    public record TryRequest(@NotBlank @Size(max = 30) String reference) {
    }

    public record AsideRequest(@Size(max = 300) String reason) {
    }

    @GetMapping("/api/finance/crdb")
    @PreAuthorize(BURSARY)
    public CrdbService.View view() {
        return crdb.view();
    }

    @PutMapping("/api/finance/crdb")
    @PreAuthorize(SETUP)
    public CrdbService.View save(@Valid @RequestBody CrdbService.SaveRequest req) {
        return crdb.save(req);
    }

    @PostMapping("/api/finance/crdb/key")
    @PreAuthorize(SETUP)
    public CrdbService.View newKey() {
        return crdb.newKey();
    }

    @PostMapping("/api/finance/crdb/address")
    @PreAuthorize(SETUP)
    public CrdbService.View newAddress() {
        return crdb.newAddress();
    }

    @Operation(summary = "What CRDB is told when it verifies a payment reference (nothing is recorded)")
    @PostMapping("/api/finance/crdb/try")
    @PreAuthorize(BURSARY)
    public Map<String, Object> tryReference(@Valid @RequestBody TryRequest req) {
        return CrdbProtocol.answerOf(crdb.verify(req.reference().replaceAll("[\\s-]", "")));
    }

    @GetMapping("/api/finance/crdb/transactions")
    @PreAuthorize(BURSARY)
    public List<CrdbService.Line> transactions(@RequestParam(required = false) String status) {
        return crdb.lines(status);
    }

    @PostMapping("/api/finance/crdb/transactions/{id}/aside")
    @PreAuthorize(BURSARY)
    public Map<String, String> aside(@PathVariable Long id, @Valid @RequestBody AsideRequest req) {
        crdb.setAside(id, req.reason());
        return Map.of("status", "SET_ASIDE");
    }

    // ------------------------------------------------------------------ CRDB's calls

    @Operation(summary = "CRDB asks whether a payment reference can be paid")
    @PostMapping("/api/integrations/crdb/{token}/verify")
    public ResponseEntity<String> verify(@PathVariable String token, @RequestBody(required = false) String body, HttpServletRequest req,
                                         @RequestHeader(name = "X-Signature", required = false) String signature,
                                         @RequestHeader(name = "X-Api-Key", required = false) String apiKey) {
        return call(token, CrdbEndpoint.Op.VERIFY, body, req, signature, apiKey);
    }

    @Operation(summary = "CRDB tells the college of a payment")
    @PostMapping("/api/integrations/crdb/{token}/payment")
    public ResponseEntity<String> payment(@PathVariable String token, @RequestBody(required = false) String body, HttpServletRequest req,
                                          @RequestHeader(name = "X-Signature", required = false) String signature,
                                          @RequestHeader(name = "X-Api-Key", required = false) String apiKey) {
        return call(token, CrdbEndpoint.Op.PAYMENT, body, req, signature, apiKey);
    }

    @Operation(summary = "CRDB asks what became of a transaction")
    @PostMapping("/api/integrations/crdb/{token}/status")
    public ResponseEntity<String> status(@PathVariable String token, @RequestBody(required = false) String body, HttpServletRequest req,
                                         @RequestHeader(name = "X-Signature", required = false) String signature,
                                         @RequestHeader(name = "X-Api-Key", required = false) String apiKey) {
        return call(token, CrdbEndpoint.Op.STATUS, body, req, signature, apiKey);
    }

    private ResponseEntity<String> call(String token, CrdbEndpoint.Op op, String body, HttpServletRequest req, String signature, String apiKey) {
        CrdbEndpoint.Settings s = crdb.settings(token);
        ResponseEntity<String> r = endpoint.handle(TenantContext.require().id(), s, op, body, signature, apiKey, req.getRemoteAddr(), crdb);
        if (s.found() && r.getStatusCode().value() != 401 && r.getStatusCode().value() != 403) crdb.touched();
        return r;
    }
}
