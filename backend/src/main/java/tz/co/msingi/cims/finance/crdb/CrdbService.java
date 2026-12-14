package tz.co.msingi.cims.finance.crdb;

import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.collection.PaymentReference;
import tz.co.msingi.cims.finance.domain.ControlNumber;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.ControlNumberRepository;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.PaymentRepository;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.links.PortalLinks;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * b348: the college as a CRDB Bank biller. Payers pay at a CRDB branch, a CRDB Wakala, on SimBanking or internet banking, choosing the
 * college and typing the CIMS payment reference of their invoice; CRDB asks CIMS to confirm it (the payer's name and the amount due),
 * takes the money into the college's CRDB account and tells CIMS, which records the payment at once (receipt, allocation, SMS). A
 * CRDB transaction is taken once. For private and faith-based colleges (payment references); a GePG college's control numbers are paid
 * through GePG.
 */
@Slf4j
@Service
public class CrdbService implements CrdbProtocol.Biller {

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final PortalLinks links;
    private final BillingService billing;
    private final ControlNumberRepository controlNumbers;
    private final PaymentRepository payments;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final SecureRandom random = new SecureRandom();

    public CrdbService(JdbcTemplate jdbc, SecretCipher cipher, PortalLinks links, BillingService billing, ControlNumberRepository controlNumbers,
                       PaymentRepository payments, TenantRepository tenants, AuditService audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.links = links;
        this.billing = billing;
        this.controlNumbers = controlNumbers;
        this.payments = payments;
        this.tenants = tenants;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    // ------------------------------------------------------------------ settings

    public record Addresses(String verify, String payment, String status) {
    }

    public record View(boolean set, boolean active, String billerCode, String billerName, String accountNumber, String allowedIps, Addresses addresses,
                       String keyEnding, OffsetDateTime lastCallAt, Map<String, Integer> counts, boolean gepg, String newKey) {
    }

    public record SaveRequest(boolean active, @Size(max = 40) String billerCode, @Size(max = 120) String billerName,
                              @Size(max = 30) String accountNumber, @Size(max = 500) String allowedIps) {
    }

    @Transactional(readOnly = true)
    public View view() {
        return view(null);
    }

    private View view(String newKey) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbc.query("select status, count(*) from crdb_transactions group by status", rs -> {
            counts.put(rs.getString(1), rs.getInt(2));
        });
        boolean gepg = tenant().usesGepg();
        Map<String, Object> r = row();
        if (r == null) return new View(false, false, null, null, null, null, null, null, null, counts, gepg, null);
        String key = cipher.decrypt((String) r.get("key_enc"));
        return new View(true, Boolean.TRUE.equals(r.get("active")), (String) r.get("biller_code"), (String) r.get("biller_name"),
                (String) r.get("account_number"), (String) r.get("allowed_ips"), addresses(r), "…" + key.substring(key.length() - 4),
                time(r.get("last_call_at")), counts, gepg, newKey);
    }

    @Transactional
    public View save(SaveRequest req) {
        if (req.active() && tenant().usesGepg()) {
            throw new BusinessRuleException("CRDB_GEPG", "This college is paid through GePG control numbers: CRDB collects them as a GePG bank, not as a biller.");
        }
        if (req.active() && (blank(req.billerCode()) == null || blank(req.accountNumber()) == null)) {
            throw new BusinessRuleException("CRDB_INCOMPLETE", "Give the biller code CRDB assigned and the college's CRDB collection account before switching it on.");
        }
        String ips = normaliseIps(req.allowedIps());
        String newKey = null;
        if (row() == null) {
            newKey = newSecret(32);
            jdbc.update("""
                    insert into crdb_billers (tenant_id, active, biller_code, biller_name, account_number, token_enc, key_enc, allowed_ips, updated_by_name)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)""",
                    req.active(), blank(req.billerCode()), blank(req.billerName()), blank(req.accountNumber()), cipher.encrypt(newSecret(24)),
                    cipher.encrypt(newKey), ips, CurrentUser.name());
        } else {
            jdbc.update("""
                    update crdb_billers set active = ?, biller_code = ?, biller_name = ?, account_number = ?, allowed_ips = ?, updated_by_name = ?, updated_at = now()""",
                    req.active(), blank(req.billerCode()), blank(req.billerName()), blank(req.accountNumber()), ips, CurrentUser.name());
        }
        audit.record("CRDB_BILLER_UPDATED", "CrdbBiller", null, Map.of("active", req.active(), "billerCode", String.valueOf(blank(req.billerCode())),
                "allowedIps", String.valueOf(ips)));
        return view(newKey);
    }

    /** A new key: shown once, to give CRDB; the old one stops working at once. */
    @Transactional
    public View newKey() {
        if (row() == null) throw new BusinessRuleException("CRDB_NOT_SET_UP", "Save CRDB's details first.");
        String key = newSecret(32);
        jdbc.update("update crdb_billers set key_enc = ?, updated_at = now()", cipher.encrypt(key));
        audit.record("CRDB_KEY_CHANGED", "CrdbBiller", null, Map.of());
        return view(key);
    }

    /** New addresses for CRDB to call: CRDB must be given them; the old ones stop working at once. */
    @Transactional
    public View newAddress() {
        if (row() == null) throw new BusinessRuleException("CRDB_NOT_SET_UP", "Save CRDB's details first.");
        jdbc.update("update crdb_billers set token_enc = ?, updated_at = now()", cipher.encrypt(newSecret(24)));
        audit.record("CRDB_ADDRESS_CHANGED", "CrdbBiller", null, Map.of());
        return view(null);
    }

    /** The settings CRDB's call is checked against, when the address's secret part is the college's. */
    @Transactional(readOnly = true)
    public CrdbEndpoint.Settings settings(String token) {
        Map<String, Object> r = row();
        if (r == null || token == null || !MessageDigest.isEqual(cipher.decrypt((String) r.get("token_enc")).getBytes(), token.getBytes())) {
            return new CrdbEndpoint.Settings(false, false, null, null);
        }
        return new CrdbEndpoint.Settings(true, Boolean.TRUE.equals(r.get("active")), cipher.decrypt((String) r.get("key_enc")), (String) r.get("allowed_ips"));
    }

    public void touched() {
        tx.executeWithoutResult(x -> jdbc.update("update crdb_billers set last_call_at = now()"));
    }

    // ------------------------------------------------------------------ CRDB's calls

    @Override
    public CrdbProtocol.Bill verify(String reference) {
        return tx.execute(x -> bill(reference));
    }

    private CrdbProtocol.Bill bill(String reference) {
        Long tenantId = TenantContext.require().id();
        if (!PaymentReference.isValid(reference) || !tenantId.equals(PaymentReference.tenantOf(reference))) return CrdbProtocol.Bill.invalid(reference);
        Optional<ControlNumber> cn = controlNumbers.findByControlNo(reference).filter(c -> c.getIssuer() == ControlNumber.Issuer.COLLECTION);
        if (cn.isEmpty()) return CrdbProtocol.Bill.invalid(reference);
        Invoice inv = cn.get().getInvoice();
        String status = inv.getStatus() == Invoice.Status.CANCELLED || inv.getStatus() == Invoice.Status.CREDITED ? "CANCELLED"
                : inv.isPaid() ? "PAID"
                : cn.get().getStatus() == ControlNumber.Status.EXPIRED || (cn.get().getExpiresAt() != null && cn.get().getExpiresAt().isBefore(OffsetDateTime.now())) ? "EXPIRED"
                : "VALID";
        Tenant t = tenant();
        return new CrdbProtocol.Bill(status, reference, inv.getPayerName(), inv.getDescription() == null ? inv.getInvoiceNo() : inv.getInvoiceNo() + " · " + inv.getDescription(),
                t.getName(), inv.getCurrency(), inv.getTotalAmount(), inv.getPaidAmount(), inv.balance().max(BigDecimal.ZERO), true, cn.get().getExpiresAt());
    }

    @Override
    public CrdbProtocol.Outcome pay(CrdbProtocol.Payment p) {
        CrdbProtocol.Outcome seen = tx.execute(x -> earlier(p.transactionId()));
        if (seen != null) return seen;
        CrdbProtocol.Bill b = verify(p.reference());
        String status, code = null, message, receipt = null;
        Long paymentId = null;
        if ("INVALID".equals(b.status())) {
            status = "UNKNOWN_REFERENCE";
            code = "UNKNOWN_REFERENCE";
            message = "No open bill has this reference";
        } else if ("CANCELLED".equals(b.status())) {
            status = "INVALID_BILL";
            code = "INVALID_BILL";
            message = "The bill was cancelled";
        } else {
            String rc = CrdbProtocol.cut("CRDB-" + p.transactionId(), 40);
            Payment pay = tx.execute(x -> billing.recordPayment(new BillingService.PaymentNotification(null, p.reference(), rc,
                    CrdbProtocol.cut(p.transactionId(), 60), "CRDB Bank", "BANK", p.amount(), p.payerPhone(), p.paidAt())));
            if (pay == null) pay = tx.execute(x -> payments.findByGepgReceiptNo(rc).orElse(null));
            status = "RECORDED";
            paymentId = pay == null ? null : pay.getId();
            receipt = pay == null ? null : pay.getReceiptNo();
            message = "PAID".equals(b.status()) ? "Recorded; the bill was already paid, so it is held as the payer's credit" : "Recorded";
        }
        String st = status, rc2 = receipt, note = message;
        Long pid = paymentId;
        int inserted = tx.execute(x -> jdbc.update("""
                insert into crdb_transactions (tenant_id, transaction_id, reference, amount, currency, paid_at, channel, payer_name, payer_phone, status, payment_id,
                  receipt_no, note) values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (tenant_id, transaction_id) do nothing""",
                CrdbProtocol.cut(p.transactionId(), 80), CrdbProtocol.cut(p.reference(), 30), p.amount(), p.currency() == null ? "TZS" : p.currency().toUpperCase(),
                p.paidAt(), CrdbProtocol.cut(p.channel(), 40), CrdbProtocol.cut(p.payerName(), 150), CrdbProtocol.cut(p.payerPhone(), 20), st, pid, rc2, note));
        if (inserted == 0) return tx.execute(x -> earlier(p.transactionId()));
        return "RECORDED".equals(status)
                ? new CrdbProtocol.Outcome("ACCEPTED", null, message, receipt, p.reference(), p.amount())
                : new CrdbProtocol.Outcome("REJECTED", code, message, null, p.reference(), p.amount());
    }

    @Override
    public CrdbProtocol.Outcome status(String transactionId) {
        CrdbProtocol.Outcome o = tx.execute(x -> earlier(transactionId));
        return o == null ? new CrdbProtocol.Outcome("UNKNOWN", "NOT_RECEIVED", "CIMS has not received this transaction", null, null, null)
                : "DUPLICATE".equals(o.status()) ? new CrdbProtocol.Outcome("ACCEPTED", null, "Recorded", o.receiptNo(), o.reference(), o.amount()) : o;
    }

    /** A transaction CRDB told CIMS of before: DUPLICATE with its receipt when recorded, otherwise the same refusal. */
    private CrdbProtocol.Outcome earlier(String transactionId) {
        List<Map<String, Object>> l = jdbc.queryForList("select status, receipt_no, reference, amount, note from crdb_transactions where transaction_id = ?",
                CrdbProtocol.cut(transactionId, 80));
        if (l.isEmpty()) return null;
        Map<String, Object> r = l.get(0);
        String st = (String) r.get("status");
        return "RECORDED".equals(st)
                ? new CrdbProtocol.Outcome("DUPLICATE", null, "Recorded earlier", (String) r.get("receipt_no"), (String) r.get("reference"), (BigDecimal) r.get("amount"))
                : new CrdbProtocol.Outcome("REJECTED", "SET_ASIDE".equals(st) ? "UNKNOWN_REFERENCE" : st, (String) r.get("note"), null, (String) r.get("reference"),
                (BigDecimal) r.get("amount"));
    }

    // ------------------------------------------------------------------ the bursary's list

    public record Line(Long id, String transactionId, String reference, BigDecimal amount, OffsetDateTime paidAt, String channel, String payerName,
                       String payerPhone, String status, String receiptNo, String note, OffsetDateTime receivedAt) {
    }

    @Transactional(readOnly = true)
    public List<Line> lines(String status) {
        boolean all = status == null || status.isBlank();
        return jdbc.query("select id, transaction_id, reference, amount, paid_at, channel, payer_name, payer_phone, status, receipt_no, note, created_at from crdb_transactions"
                        + (all ? "" : " where status = ?") + " order by created_at desc, id desc limit 500",
                (rs, i) -> new Line(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getObject(5, OffsetDateTime.class), rs.getString(6),
                        rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getObject(12, OffsetDateTime.class)),
                all ? new Object[0] : new Object[]{status});
    }

    /** A refused transaction looked into (e.g. CRDB reversed it) is set aside with a reason. */
    @Transactional
    public void setAside(Long id, String reason) {
        if (blank(reason) == null) throw new BusinessRuleException("REASON_REQUIRED", "Give the reason");
        int n = jdbc.update("update crdb_transactions set status = 'SET_ASIDE', note = ? where id = ? and status in ('UNKNOWN_REFERENCE', 'INVALID_BILL')",
                CrdbProtocol.cut(reason.trim(), 300), id);
        if (n == 0) throw new BusinessRuleException("NOT_WAITING", "That CRDB transaction is not waiting to be looked at");
        audit.record("CRDB_TRANSACTION_SET_ASIDE", "CrdbTransaction", id, Map.of("reason", reason.trim()));
    }

    // ------------------------------------------------------------------ helpers

    private Addresses addresses(Map<String, Object> r) {
        String base = links.url("/api/integrations/crdb/" + cipher.decrypt((String) r.get("token_enc")));
        return new Addresses(base + "/verify", base + "/payment", base + "/status");
    }

    private Map<String, Object> row() {
        List<Map<String, Object>> l = jdbc.queryForList("select * from crdb_billers");
        return l.isEmpty() ? null : l.get(0);
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.require().id()).orElseThrow();
    }

    public static String normaliseIps(String s) {
        if (s == null || s.isBlank()) return null;
        String out = String.join(", ", java.util.Arrays.stream(s.split("[,;\\s]+")).map(String::trim).filter(x -> !x.isEmpty()).distinct().toList());
        if (!out.matches("[0-9A-Fa-f:.*, ]+")) throw new BusinessRuleException("CRDB_IPS", "List CRDB's addresses as numbers, e.g. 196.41.60.10, 196.41.61.*");
        return out;
    }

    String newSecret(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static OffsetDateTime time(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime t) return t;
        if (o instanceof java.sql.Timestamp t) return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        return null;
    }

    static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
