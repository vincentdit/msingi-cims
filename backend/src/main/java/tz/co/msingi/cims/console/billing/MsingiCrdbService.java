package tz.co.msingi.cims.console.billing;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.finance.crdb.CrdbEndpoint;
import tz.co.msingi.cims.finance.crdb.CrdbProtocol;
import tz.co.msingi.cims.finance.crdb.CrdbService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * b348: Msingi as a CRDB Bank biller. Institutions pay Msingi invoices (licences, usage, SMS bundles) at a CRDB branch, agent, on
 * SimBanking or internet banking with the invoice's payment reference (or its BillPay control number); CRDB verifies it with CIMS and
 * tells CIMS of the payment, which is recorded against the invoice once and delivers what was paid for.
 */
@Slf4j
@Service
public class MsingiCrdbService implements CrdbProtocol.Biller {

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final MsingiBillingService billing;
    private final MsingiCollectionService collection;
    private final PlatformAuditService audit;
    private final TransactionTemplate tx;
    private final SecureRandom random = new SecureRandom();

    @Value("${cims.sms.callback-base-url:https://app.cims.ac.tz}")
    private String platformBase;

    public MsingiCrdbService(JdbcTemplate jdbc, SecretCipher cipher, MsingiBillingService billing, MsingiCollectionService collection,
                             PlatformAuditService audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.billing = billing;
        this.collection = collection;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    @Transactional(readOnly = true)
    public CrdbService.View view() {
        return view(null);
    }

    private CrdbService.View view(String newKey) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbc.query("select status, count(*) from msingi_crdb_transactions group by status", rs -> {
            counts.put(rs.getString(1), rs.getInt(2));
        });
        Map<String, Object> r = row();
        boolean set = r.get("key_enc") != null;
        String key = set ? cipher.decrypt((String) r.get("key_enc")) : null;
        return new CrdbService.View(set, Boolean.TRUE.equals(r.get("active")), (String) r.get("biller_code"), (String) r.get("biller_name"),
                (String) r.get("account_number"), (String) r.get("allowed_ips"), set ? addresses(r) : null, key == null ? null : "…" + key.substring(key.length() - 4),
                time(r.get("last_call_at")), counts, false, newKey);
    }

    @Transactional
    public CrdbService.View save(CrdbService.SaveRequest req) {
        if (req.active() && (blank(req.billerCode()) == null || blank(req.accountNumber()) == null)) {
            throw new BusinessRuleException("CRDB_INCOMPLETE", "Give the biller code CRDB assigned and Msingi's CRDB collection account before switching it on.");
        }
        String ips = CrdbService.normaliseIps(req.allowedIps());
        String newKey = row().get("key_enc") == null ? secret(32) : null;
        jdbc.update("""
                update msingi_crdb_biller set active = ?, biller_code = ?, biller_name = ?, account_number = ?, allowed_ips = ?,
                  token_enc = coalesce(token_enc, ?), key_enc = coalesce(key_enc, ?), updated_by_name = ?, updated_at = now() where id = 1""",
                req.active(), blank(req.billerCode()), blank(req.billerName()), blank(req.accountNumber()), ips, cipher.encrypt(secret(24)),
                newKey == null ? null : cipher.encrypt(newKey), CurrentUser.platformName());
        audit.record("MSINGI_CRDB_UPDATED", null, "MsingiCrdbBiller", 1L, Map.of("active", req.active(), "billerCode", String.valueOf(blank(req.billerCode()))));
        return view(newKey);
    }

    @Transactional
    public CrdbService.View newKey() {
        if (row().get("key_enc") == null) throw new BusinessRuleException("CRDB_NOT_SET_UP", "Save CRDB's details first.");
        String key = secret(32);
        jdbc.update("update msingi_crdb_biller set key_enc = ?, updated_at = now() where id = 1", cipher.encrypt(key));
        audit.record("MSINGI_CRDB_KEY_CHANGED", null, "MsingiCrdbBiller", 1L, Map.of());
        return view(key);
    }

    @Transactional
    public CrdbService.View newAddress() {
        if (row().get("token_enc") == null) throw new BusinessRuleException("CRDB_NOT_SET_UP", "Save CRDB's details first.");
        jdbc.update("update msingi_crdb_biller set token_enc = ?, updated_at = now() where id = 1", cipher.encrypt(secret(24)));
        audit.record("MSINGI_CRDB_ADDRESS_CHANGED", null, "MsingiCrdbBiller", 1L, Map.of());
        return view(null);
    }

    @Transactional(readOnly = true)
    public CrdbEndpoint.Settings settings(String token) {
        Map<String, Object> r = row();
        if (r.get("token_enc") == null || token == null || !MessageDigest.isEqual(cipher.decrypt((String) r.get("token_enc")).getBytes(), token.getBytes())) {
            return new CrdbEndpoint.Settings(false, false, null, null);
        }
        return new CrdbEndpoint.Settings(true, Boolean.TRUE.equals(r.get("active")), cipher.decrypt((String) r.get("key_enc")), (String) r.get("allowed_ips"));
    }

    public void touched() {
        tx.executeWithoutResult(x -> jdbc.update("update msingi_crdb_biller set last_call_at = now() where id = 1"));
    }

    // ------------------------------------------------------------------ CRDB's calls

    private String ref(String reference) {
        return MsingiCollectionService.referenceIn(reference, tx.execute(x -> collection.savedBillPayNamba()));
    }

    @Override
    public CrdbProtocol.Bill verify(String reference) {
        String ref = ref(reference);
        if (!MsingiBillingService.validReference(ref)) return CrdbProtocol.Bill.invalid(reference);
        List<Map<String, Object>> l = tx.execute(x -> jdbc.queryForList("""
                select i.status, i.invoice_no, i.kind, i.currency, i.total, i.paid_amount, i.period_from, i.period_to, t.name
                from billing_invoices i join tenants t on t.id = i.tenant_id where i.payment_reference = ?""", ref));
        if (l.isEmpty()) return CrdbProtocol.Bill.invalid(reference);
        Map<String, Object> i = l.get(0);
        String st = (String) i.get("status");
        BigDecimal total = (BigDecimal) i.get("total"), paid = (BigDecimal) i.get("paid_amount");
        String status = "CANCELLED".equals(st) ? "CANCELLED" : "DRAFT".equals(st) ? "INVALID" : "PAID".equals(st) || paid.compareTo(total) >= 0 ? "PAID" : "VALID";
        if ("INVALID".equals(status)) return CrdbProtocol.Bill.invalid(reference);
        String what = switch ((String) i.get("kind")) {
            case "LICENCE" -> "CIMS licence";
            case "USAGE" -> "CIMS usage";
            case "SMS" -> "SMS bundle";
            default -> "Msingi invoice";
        };
        return new CrdbProtocol.Bill(status, ref, (String) i.get("name"), i.get("invoice_no") + " · " + what, "Msingi Technologies Ltd",
                ((String) i.get("currency")).trim(), total, paid, total.subtract(paid).max(BigDecimal.ZERO), true, null);
    }

    @Override
    public CrdbProtocol.Outcome pay(CrdbProtocol.Payment p) {
        CrdbProtocol.Outcome seen = tx.execute(x -> earlier(p.transactionId()));
        if (seen != null) return seen;
        CrdbProtocol.Bill b = verify(p.reference());
        String status, code = null, message, receipt = null;
        if ("INVALID".equals(b.status())) {
            status = "UNKNOWN_REFERENCE";
            code = status;
            message = "No Msingi invoice has this reference";
        } else if ("CANCELLED".equals(b.status())) {
            status = "INVALID_BILL";
            code = status;
            message = "The invoice was cancelled";
        } else {
            BillingModels.PaymentRow row = tx.execute(x -> billing.online(b.reference(), "CRDB", p.transactionId(), p.amount(),
                    p.paidAt() == null ? OffsetDateTime.now() : p.paidAt(), "BANK"));
            status = "RECORDED";
            receipt = row == null ? null : row.receiptNo();
            message = "PAID".equals(b.status()) ? "Recorded; the invoice was already paid, so it is held as the institution's credit" : "Recorded";
        }
        String st = status, rc = receipt, note = message;
        int inserted = tx.execute(x -> jdbc.update("""
                insert into msingi_crdb_transactions (transaction_id, reference, amount, currency, paid_at, channel, payer_name, payer_phone, status, receipt_no, note)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (transaction_id) do nothing""",
                cut(p.transactionId(), 80), cut(b.reference(), 30), p.amount(), p.currency() == null ? "TZS" : p.currency().toUpperCase(), p.paidAt(),
                cut(p.channel(), 40), cut(p.payerName(), 150), cut(p.payerPhone(), 20), st, rc, note));
        if (inserted == 0) return tx.execute(x -> earlier(p.transactionId()));
        return "RECORDED".equals(status)
                ? new CrdbProtocol.Outcome("ACCEPTED", null, message, receipt, b.reference(), p.amount())
                : new CrdbProtocol.Outcome("REJECTED", code, message, null, p.reference(), p.amount());
    }

    @Override
    public CrdbProtocol.Outcome status(String transactionId) {
        CrdbProtocol.Outcome o = tx.execute(x -> earlier(transactionId));
        return o == null ? new CrdbProtocol.Outcome("UNKNOWN", "NOT_RECEIVED", "CIMS has not received this transaction", null, null, null)
                : "DUPLICATE".equals(o.status()) ? new CrdbProtocol.Outcome("ACCEPTED", null, "Recorded", o.receiptNo(), o.reference(), o.amount()) : o;
    }

    private CrdbProtocol.Outcome earlier(String transactionId) {
        List<Map<String, Object>> l = jdbc.queryForList("select status, receipt_no, reference, amount, note from msingi_crdb_transactions where transaction_id = ?",
                cut(transactionId, 80));
        if (l.isEmpty()) return null;
        Map<String, Object> r = l.get(0);
        String st = (String) r.get("status");
        return "RECORDED".equals(st)
                ? new CrdbProtocol.Outcome("DUPLICATE", null, "Recorded earlier", (String) r.get("receipt_no"), (String) r.get("reference"), (BigDecimal) r.get("amount"))
                : new CrdbProtocol.Outcome("REJECTED", "SET_ASIDE".equals(st) ? "UNKNOWN_REFERENCE" : st, (String) r.get("note"), null, (String) r.get("reference"),
                (BigDecimal) r.get("amount"));
    }

    // ------------------------------------------------------------------ the console's list

    @Transactional(readOnly = true)
    public List<CrdbService.Line> lines(String status) {
        boolean all = status == null || status.isBlank();
        return jdbc.query("select id, transaction_id, reference, amount, paid_at, channel, payer_name, payer_phone, status, receipt_no, note, created_at"
                        + " from msingi_crdb_transactions" + (all ? "" : " where status = ?") + " order by created_at desc, id desc limit 500",
                (rs, i) -> new CrdbService.Line(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getObject(5, OffsetDateTime.class),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getObject(12, OffsetDateTime.class)),
                all ? new Object[0] : new Object[]{status});
    }

    @Transactional
    public void setAside(Long id, String reason) {
        if (blank(reason) == null) throw new BusinessRuleException("REASON_REQUIRED", "Give the reason");
        int n = jdbc.update("update msingi_crdb_transactions set status = 'SET_ASIDE', note = ? where id = ? and status in ('UNKNOWN_REFERENCE', 'INVALID_BILL')",
                cut(reason.trim(), 300), id);
        if (n == 0) throw new BusinessRuleException("NOT_WAITING", "That CRDB transaction is not waiting to be looked at");
        audit.record("MSINGI_CRDB_TRANSACTION_SET_ASIDE", null, "MsingiCrdbTransaction", id, Map.of("reason", reason.trim()));
    }

    // ------------------------------------------------------------------ helpers

    private CrdbService.Addresses addresses(Map<String, Object> r) {
        String base = platformBase.replaceAll("/+$", "") + "/api/integrations/msingi-collections/crdb/" + cipher.decrypt((String) r.get("token_enc"));
        return new CrdbService.Addresses(base + "/verify", base + "/payment", base + "/status");
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("select * from msingi_crdb_biller where id = 1");
    }

    private String secret(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static OffsetDateTime time(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime t) return t;
        if (o instanceof java.sql.Timestamp t) return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        return null;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cut(String s, int n) {
        return s == null ? null : s.length() > n ? s.substring(0, n) : s;
    }
}
