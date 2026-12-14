package tz.co.msingi.cims.finance.crdb;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tz.co.msingi.cims.integration.log.IntegrationCallRecorder;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * b348: one call from CRDB, for a college or for Msingi: the caller's address and key are checked, the message read, the biller asked,
 * and the answer signed (X-Signature: HMAC-SHA256 of the answer with the same key). Every call is logged under Integrations.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrdbEndpoint {

    private final IntegrationCallRecorder calls;

    public record Settings(boolean found, boolean active, String key, String allowedIps) {
    }

    public enum Op { VERIFY, PAYMENT, STATUS }

    public ResponseEntity<String> handle(Long tenantId, Settings s, Op op, String body, String signature, String apiKey, String ip,
                                         CrdbProtocol.Biller biller) {
        long start = System.nanoTime();
        if (!s.found()) return plain(404, Map.of("status", "REJECTED", "code", "UNKNOWN_ADDRESS", "message", "No CRDB biller at this address"), null);
        if (!CrdbProtocol.ipAllowed(s.allowedIps(), ip)) {
            log(tenantId, op, false, start, null, "Rejected: call from " + ip + ", not one of CRDB's addresses");
            return plain(403, Map.of("status", "REJECTED", "code", "ADDRESS_NOT_ALLOWED", "message", "Calls are taken from CRDB's addresses only"), null);
        }
        if (!CrdbProtocol.authentic(body, signature, apiKey, s.key())) {
            log(tenantId, op, false, start, null, "Rejected: wrong or missing signature/key");
            return plain(401, Map.of("status", "REJECTED", "code", "NOT_AUTHENTIC", "message", "Sign the body (X-Signature) or send the key (X-Api-Key)"), null);
        }
        if (!s.active()) {
            log(tenantId, op, false, start, null, "Rejected: CRDB collection is switched off");
            return plain(503, Map.of("status", "REJECTED", "code", "SWITCHED_OFF", "message", "Collection through CRDB is switched off"), s.key());
        }
        JsonNode n;
        try {
            n = CrdbProtocol.JSON.readTree(body == null || body.isBlank() ? "{}" : body);
        } catch (RuntimeException e) {
            log(tenantId, op, false, start, null, "Rejected: not JSON");
            return plain(400, Map.of("status", "REJECTED", "code", "BAD_MESSAGE", "message", "The body must be JSON"), s.key());
        }
        try {
            switch (op) {
                case VERIFY -> {
                    String ref = CrdbProtocol.reference(n);
                    if (ref == null) return bad(tenantId, op, start, s, "reference is required");
                    CrdbProtocol.Bill b = biller.verify(ref);
                    log(tenantId, op, true, start, ref, "Verify " + ref + ": " + b.status() + (b.amountDue() == null ? "" : ", due " + b.amountDue()));
                    return plain(200, CrdbProtocol.answer(b), s.key());
                }
                case PAYMENT -> {
                    CrdbProtocol.Payment p = CrdbProtocol.payment(n);
                    if (p.reference() == null || p.transactionId() == null) return bad(tenantId, op, start, s, "reference and transactionId are required");
                    if (p.amount() == null || p.amount().signum() <= 0) return bad(tenantId, op, start, s, "amount must be above zero");
                    if (p.currency() != null && !"TZS".equalsIgnoreCase(p.currency())) return bad(tenantId, op, start, s, "only TZS is taken");
                    CrdbProtocol.Outcome o = biller.pay(p);
                    log(tenantId, op, !"REJECTED".equals(o.status()), start, p.reference(),
                            "Payment " + p.transactionId() + " of " + p.amount() + " for " + p.reference() + ": " + o.status() + (o.code() == null ? "" : " " + o.code()));
                    return plain(200, CrdbProtocol.answer(o), s.key());
                }
                default -> {
                    String id = CrdbProtocol.transactionId(n);
                    if (id == null) return bad(tenantId, op, start, s, "transactionId is required");
                    CrdbProtocol.Outcome o = biller.status(id);
                    log(tenantId, op, true, start, o.reference(), "Status " + id + ": " + o.status());
                    return plain(200, CrdbProtocol.answer(o), s.key());
                }
            }
        } catch (RuntimeException e) {
            log.warn("CRDB {} failed: {}", op, e.getMessage());
            log(tenantId, op, false, start, null, "Failed: " + e.getMessage());
            return plain(500, Map.of("status", "ERROR", "code", "TRY_AGAIN", "message", "CIMS could not answer now; try again"), s.key());
        }
    }

    private ResponseEntity<String> bad(Long tenantId, Op op, long start, Settings s, String why) {
        log(tenantId, op, false, start, null, "Rejected: " + why);
        return plain(400, Map.of("status", "REJECTED", "code", "BAD_MESSAGE", "message", why), s.key());
    }

    private static ResponseEntity<String> plain(int status, Map<String, Object> body, String key) {
        String json = CrdbProtocol.JSON.writeValueAsString(new LinkedHashMap<>(body));
        var r = ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
        if (key != null) r = r.header("X-Signature", CrdbProtocol.sign(json, key));
        return r.body(json);
    }

    private void log(Long tenantId, Op op, boolean ok, long start, String reference, String detail) {
        try {
            calls.record(tenantId, IntegrationCallRecorder.ExternalSystem.CRDB, op.name().toLowerCase(), true, true,
                    ok ? IntegrationCallRecorder.Outcome.SUCCESS : IntegrationCallRecorder.Outcome.FAILURE, (System.nanoTime() - start) / 1_000_000,
                    reference == null ? null : "reference " + reference, CrdbProtocol.cut(detail, 300));
        } catch (RuntimeException e) {
            log.debug("CRDB call not logged: {}", e.getMessage());
        }
    }
}
