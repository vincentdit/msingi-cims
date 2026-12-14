package tz.co.msingi.cims.finance.crdb;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * b348: CIMS's biller interface for CRDB Bank, shared by the colleges and by Msingi. Three calls, each a JSON POST:
 * <ul>
 *   <li><b>verify</b> {reference}: is this a bill CRDB may take money for? Answers the payer's name, what it is for and the amount due.</li>
 *   <li><b>payment</b> {reference, transactionId, amount, paidAt, channel, payerName, payerPhone}: money was taken; CIMS records it
 *       once (a repeated transactionId is answered DUPLICATE with the first receipt).</li>
 *   <li><b>status</b> {transactionId}: what CIMS did with a transaction, for CRDB's reconciliation and retries.</li>
 * </ul>
 * Each call carries the key CIMS gave CRDB: the body's HMAC-SHA256 (hex) in X-Signature, or the key itself in X-Api-Key. CIMS signs
 * each answer the same way (X-Signature). Field names CRDB's own specifications use (billReference, controlNumber, bankReference,
 * transactionDate, ...) are read too, so CRDB can map its message onto these without CIMS changing.
 */
public final class CrdbProtocol {

    private CrdbProtocol() {
    }

    static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId EAT = ZoneId.of("Africa/Dar_es_Salaam");

    /** A bill as CRDB is told about it. status: VALID, PAID, EXPIRED, CANCELLED or INVALID. */
    public record Bill(String status, String reference, String payerName, String description, String institution, String currency,
                       BigDecimal totalAmount, BigDecimal paidAmount, BigDecimal amountDue, boolean partialPaymentAllowed, OffsetDateTime expiresAt) {
        public static Bill invalid(String reference) {
            return new Bill("INVALID", reference, null, null, null, "TZS", null, null, null, false, null);
        }
    }

    public record Payment(String reference, String transactionId, BigDecimal amount, String currency, OffsetDateTime paidAt, String channel,
                          String payerName, String payerPhone) {
    }

    /** What became of a payment. status: ACCEPTED, DUPLICATE or REJECTED (code: UNKNOWN_REFERENCE, INVALID_BILL, ...). */
    public record Outcome(String status, String code, String message, String receiptNo, String reference, BigDecimal amount) {
    }

    /** One side of the interface: a college or Msingi. */
    public interface Biller {
        Bill verify(String reference);

        Outcome pay(Payment p);

        Outcome status(String transactionId);
    }

    // ------------------------------------------------------------------ reading CRDB's messages

    public static String reference(JsonNode n) {
        String r = text(n, "reference", "billReference", "billRef", "controlNumber", "controlNo", "referenceNumber", "paymentReference", "customerReference");
        return r == null ? null : r.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    public static Payment payment(JsonNode n) {
        return new Payment(reference(n), text(n, "transactionId", "transactionRef", "bankReference", "transactionReference", "receiptNo", "crdbReference"),
                amount(n, "amount", "paidAmount", "amountPaid", "transactionAmount"), text(n, "currency", "ccy"),
                time(text(n, "paidAt", "transactionDate", "paymentDate", "valueDate", "timestamp")), text(n, "channel", "paymentChannel", "channelName"),
                text(n, "payerName", "customerName", "payer", "depositorName"), text(n, "payerPhone", "msisdn", "phone", "customerPhone", "mobileNumber"));
    }

    public static String transactionId(JsonNode n) {
        return text(n, "transactionId", "transactionRef", "bankReference", "transactionReference", "receiptNo", "crdbReference");
    }

    static String text(JsonNode n, String... names) {
        if (n == null) return null;
        for (String name : names) {
            JsonNode v = n.get(name);
            if (v != null && !v.isNull() && v.isValueNode()) {
                String s = v.asString().trim();
                if (!s.isEmpty()) return s;
            }
        }
        return null;
    }

    static BigDecimal amount(JsonNode n, String... names) {
        for (String name : names) {
            JsonNode v = n == null ? null : n.get(name);
            if (v == null || v.isNull()) continue;
            try {
                return v.isNumber() ? v.decimalValue() : new BigDecimal(v.asString().trim().replace(",", ""));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** 2026-12-14T10:05:00+03:00, 2026-12-14T10:05:00 or 2026-12-14 10:05:00 (East Africa time when no offset is given). */
    static OffsetDateTime time(String s) {
        if (s == null) return null;
        String t = s.trim().replace(' ', 'T');
        try {
            return OffsetDateTime.parse(t);
        } catch (DateTimeParseException e) {
            try {
                return LocalDateTime.parse(t).atZone(EAT).toOffsetDateTime();
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }

    // ------------------------------------------------------------------ keys, signatures, addresses

    public static String sign(String body, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The call proves it knows the key: the body's signature (any case of hex), or the key itself. */
    public static boolean authentic(String body, String signature, String apiKey, String key) {
        if (key == null || key.isBlank()) return false;
        if (signature != null && !signature.isBlank()) {
            String s = signature.trim().toLowerCase(Locale.ROOT).replaceFirst("^sha256=", "");
            return MessageDigest.isEqual(sign(body == null ? "" : body, key).getBytes(StandardCharsets.UTF_8), s.getBytes(StandardCharsets.UTF_8));
        }
        return apiKey != null && MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), apiKey.trim().getBytes(StandardCharsets.UTF_8));
    }

    /** Empty list: any address. Otherwise the caller's address must be one of them (an entry ending in "." or "*" is a prefix). */
    public static boolean ipAllowed(String list, String ip) {
        if (list == null || list.isBlank()) return true;
        if (ip == null) return false;
        return Arrays.stream(list.split("[,\\s]+")).map(String::trim).filter(s -> !s.isEmpty())
                .anyMatch(a -> a.endsWith("*") || a.endsWith(".") ? ip.startsWith(a.replaceAll("\\*$", "")) : a.equals(ip));
    }

    // ------------------------------------------------------------------ answers

    /** What CRDB is told for a bill (also shown to the bursary when it tries a reference). */
    public static Map<String, Object> answerOf(Bill b) {
        return answer(b);
    }

    static Map<String, Object> answer(Bill b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", b.status());
        m.put("reference", b.reference());
        if (!"INVALID".equals(b.status())) {
            m.put("payerName", b.payerName());
            m.put("description", b.description());
            m.put("institution", b.institution());
            m.put("currency", b.currency());
            m.put("totalAmount", b.totalAmount());
            m.put("paidAmount", b.paidAmount());
            m.put("amountDue", b.amountDue());
            m.put("partialPaymentAllowed", b.partialPaymentAllowed());
            if (b.expiresAt() != null) m.put("expiresAt", b.expiresAt().toString());
        }
        m.put("message", switch (b.status()) {
            case "VALID" -> "The bill can be paid";
            case "PAID" -> "The bill is already paid in full";
            case "EXPIRED" -> "The payment reference has expired";
            case "CANCELLED" -> "The bill was cancelled";
            default -> "No such bill";
        });
        return m;
    }

    static Map<String, Object> answer(Outcome o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", o.status());
        if (o.code() != null) m.put("code", o.code());
        if (o.receiptNo() != null) m.put("receiptNo", o.receiptNo());
        if (o.reference() != null) m.put("reference", o.reference());
        if (o.amount() != null) m.put("amount", o.amount());
        m.put("message", o.message());
        return m;
    }

    static String cut(String s, int n) {
        return s == null ? null : s.length() > n ? s.substring(0, n) : s;
    }
}
