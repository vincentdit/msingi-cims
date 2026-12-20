package tz.co.msingi.cims.console.billing;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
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
import tz.co.msingi.cims.finance.crdb.CrdbEndpoint;
import tz.co.msingi.cims.finance.crdb.CrdbProtocol;
import tz.co.msingi.cims.finance.crdb.CrdbService;

import java.util.List;
import java.util.Map;

/** b348: Msingi as a CRDB biller in the console (Billing › Payment collection), and the addresses CRDB calls for Msingi invoices. */
@RestController
@RequiredArgsConstructor
public class MsingiCrdbController {


    private final MsingiCrdbService crdb;
    private final CrdbEndpoint endpoint;

    public record TryRequest(@NotBlank @Size(max = 40) String reference) {
    }

    public record AsideRequest(@Size(max = 300) String reason) {
    }

    @GetMapping("/api/platform/billing/crdb")
    @PreAuthorize(PlatformAccess.FINANCE)
    public CrdbService.View view() {
        return crdb.view();
    }

    @PutMapping("/api/platform/billing/crdb")
    @PreAuthorize(PlatformAccess.ADMIN)
    public CrdbService.View save(@Valid @RequestBody CrdbService.SaveRequest req) {
        return crdb.save(req);
    }

    @PostMapping("/api/platform/billing/crdb/key")
    @PreAuthorize(PlatformAccess.ADMIN)
    public CrdbService.View newKey() {
        return crdb.newKey();
    }

    @PostMapping("/api/platform/billing/crdb/address")
    @PreAuthorize(PlatformAccess.ADMIN)
    public CrdbService.View newAddress() {
        return crdb.newAddress();
    }

    @PostMapping("/api/platform/billing/crdb/try")
    @PreAuthorize(PlatformAccess.FINANCE)
    public Map<String, Object> tryReference(@Valid @RequestBody TryRequest req) {
        return CrdbProtocol.answerOf(crdb.verify(req.reference().replaceAll("[\\s-]", "")));
    }

    @GetMapping("/api/platform/billing/crdb/transactions")
    @PreAuthorize(PlatformAccess.FINANCE)
    public List<CrdbService.Line> transactions(@RequestParam(required = false) String status) {
        return crdb.lines(status);
    }

    @PostMapping("/api/platform/billing/crdb/transactions/{id}/aside")
    @PreAuthorize(PlatformAccess.FINANCE)
    public Map<String, String> aside(@PathVariable Long id, @Valid @RequestBody AsideRequest req) {
        crdb.setAside(id, req.reason());
        return Map.of("status", "SET_ASIDE");
    }

    @Operation(summary = "CRDB asks whether a Msingi payment reference can be paid")
    @PostMapping("/api/integrations/msingi-collections/crdb/{token}/verify")
    public ResponseEntity<String> verify(@PathVariable String token, @RequestBody(required = false) String body, HttpServletRequest req,
                                         @RequestHeader(name = "X-Signature", required = false) String signature,
                                         @RequestHeader(name = "X-Api-Key", required = false) String apiKey) {
        return call(token, CrdbEndpoint.Op.VERIFY, body, req, signature, apiKey);
    }

    @Operation(summary = "CRDB tells Msingi of a payment")
    @PostMapping("/api/integrations/msingi-collections/crdb/{token}/payment")
    public ResponseEntity<String> payment(@PathVariable String token, @RequestBody(required = false) String body, HttpServletRequest req,
                                          @RequestHeader(name = "X-Signature", required = false) String signature,
                                          @RequestHeader(name = "X-Api-Key", required = false) String apiKey) {
        return call(token, CrdbEndpoint.Op.PAYMENT, body, req, signature, apiKey);
    }

    @Operation(summary = "CRDB asks what became of a transaction paid to Msingi")
    @PostMapping("/api/integrations/msingi-collections/crdb/{token}/status")
    public ResponseEntity<String> status(@PathVariable String token, @RequestBody(required = false) String body, HttpServletRequest req,
                                         @RequestHeader(name = "X-Signature", required = false) String signature,
                                         @RequestHeader(name = "X-Api-Key", required = false) String apiKey) {
        return call(token, CrdbEndpoint.Op.STATUS, body, req, signature, apiKey);
    }

    private ResponseEntity<String> call(String token, CrdbEndpoint.Op op, String body, HttpServletRequest req, String signature, String apiKey) {
        CrdbEndpoint.Settings s = crdb.settings(token);
        ResponseEntity<String> r = endpoint.handle(null, s, op, body, signature, apiKey, req.getRemoteAddr(), crdb);
        if (s.found() && r.getStatusCode().value() != 401 && r.getStatusCode().value() != 403) crdb.touched();
        return r;
    }
}
