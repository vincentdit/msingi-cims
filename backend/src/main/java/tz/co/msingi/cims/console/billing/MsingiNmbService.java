package tz.co.msingi.cims.console.billing;

import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.finance.nmb.NmbObpClient;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * b254: Msingi's own account at NMB Bank, read through NMB's Open Banking API every few minutes and whenever NMB calls Msingi's address.
 * A credit quoting a Msingi invoice's payment reference (or its BillPay control number) is recorded against the invoice, once, and
 * delivers what was paid for, as a bank statement import does; the others are listed in the console. Msingi's account is only read.
 */
@Slf4j
@Service
public class MsingiNmbService {

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final NmbObpClient client;
    private final MsingiBillingService billing;
    private final MsingiCollectionService collection;
    private final PlatformAuditService audit;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper();
    private final SecureRandom random = new SecureRandom();

    @Value("${cims.sms.callback-base-url:https://app.cims.ac.tz}")
    private String platformBase;

    public MsingiNmbService(JdbcTemplate jdbc, SecretCipher cipher, NmbObpClient client, MsingiBillingService billing, MsingiCollectionService collection,
                            PlatformAuditService audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.client = client;
        this.billing = billing;
        this.collection = collection;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    public record View(boolean active, String baseUrl, String apiVersion, String bankId, String accountId, String viewId, String username,
                       boolean passwordSet, boolean consumerKeySet, String notifyUrl, OffsetDateTime readFrom, OffsetDateTime lastFetchAt, Boolean lastFetchOk,
                       String lastFetchNote, OffsetDateTime lastTestAt, Boolean lastTestOk, String lastTestNote, Map<String, Integer> counts) {
    }

    public record SaveRequest(boolean active, @Size(max = 200) String baseUrl, @Size(max = 20) String apiVersion, @Size(max = 80) String bankId,
                              @Size(max = 80) String accountId, @Size(max = 40) String viewId, @Size(max = 120) String username,
                              @Size(max = 200) String password, @Size(max = 200) String consumerKey, OffsetDateTime readFrom) {
    }

    @Transactional(readOnly = true)
    public View view() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbc.query("select status, count(*) from msingi_nmb_transactions group by status", rs -> {
            counts.put(rs.getString(1), rs.getInt(2));
        });
        Map<String, Object> r = row();
        Map<String, String> s = secrets(r);
        return new View(Boolean.TRUE.equals(r.get("active")), (String) r.get("base_url"), (String) r.get("api_version"), (String) r.get("bank_id"),
                (String) r.get("account_id"), (String) r.get("view_id"), (String) r.get("username"), s.containsKey("password"), s.containsKey("consumerKey"),
                notifyUrl(r), time(r.get("read_from")), time(r.get("last_fetch_at")), (Boolean) r.get("last_fetch_ok"), (String) r.get("last_fetch_note"),
                time(r.get("last_test_at")), (Boolean) r.get("last_test_ok"), (String) r.get("last_test_note"), counts);
    }

    @Transactional
    public View save(SaveRequest req) {
        Map<String, Object> r = row();
        Map<String, String> secrets = new LinkedHashMap<>(secrets(r));
        if (req.password() != null && !req.password().isBlank()) secrets.put("password", req.password().trim());
        if (req.consumerKey() != null && !req.consumerKey().isBlank()) secrets.put("consumerKey", req.consumerKey().trim());
        String base = blank(req.baseUrl()) == null ? "https://obp-api-sandbox.nmbbank.co.tz" : req.baseUrl().trim();
        if (!base.startsWith("https://") && !base.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?(/.*)?")) {
            throw new BusinessRuleException("NMB_URL", "NMB's address must start with https://");
        }
        if (req.active() && (blank(req.bankId()) == null || blank(req.accountId()) == null || blank(req.username()) == null
                || !secrets.containsKey("password") || !secrets.containsKey("consumerKey"))) {
            throw new BusinessRuleException("NMB_INCOMPLETE", "NMB cannot be switched on without the bank id, account id, user, password and consumer key NMB issued.");
        }
        jdbc.update("""
                update msingi_nmb_account set active = ?, base_url = ?, api_version = ?, bank_id = ?, account_id = ?, view_id = ?, username = ?, secrets_enc = ?,
                  notify_token_enc = coalesce(notify_token_enc, ?), read_from = coalesce(?, read_from), updated_by_name = ?, updated_at = now() where id = 1""",
                req.active(), base, blank(req.apiVersion()) == null ? "v4.0.0" : req.apiVersion().trim(), blank(req.bankId()), blank(req.accountId()),
                blank(req.viewId()) == null ? "owner" : req.viewId().trim(), blank(req.username()), secrets.isEmpty() ? null : cipher.encrypt(json.writeValueAsString(new HashMap<>(secrets))),
                cipher.encrypt(newToken()), req.readFrom(), CurrentUser.platformName());
        audit.record("MSINGI_NMB_UPDATED", null, "MsingiNmbAccount", 1L, Map.of("active", req.active(),
                "secretsChanged", blank(req.password()) != null || blank(req.consumerKey()) != null));
        return view();
    }

    public View test() {
        NmbObpClient.Account a = tx.execute(x -> account(row()));
        if (a.bankId() == null || a.password() == null) throw new BusinessRuleException("NMB_NOT_SET_UP", "Save NMB's details first.");
        boolean ok;
        String note;
        try {
            String token = client.login(a);
            int n = client.transactions(a, token, OffsetDateTime.now().minusDays(7), OffsetDateTime.now(), 5, 0).size();
            ok = true;
            note = "NMB accepted the details and gave the account's transactions (" + n + " in the last 7 days, first page).";
        } catch (RuntimeException e) {
            ok = false;
            note = e.getMessage();
        }
        boolean fok = ok;
        String fn = cut(note, 300);
        tx.executeWithoutResult(x -> jdbc.update("update msingi_nmb_account set last_test_at = now(), last_test_ok = ?, last_test_note = ? where id = 1", fok, fn));
        return tx.execute(x -> view());
    }

    @Transactional
    public View newNotifyAddress() {
        jdbc.update("update msingi_nmb_account set notify_token_enc = ?, updated_at = now() where id = 1", cipher.encrypt(newToken()));
        audit.record("MSINGI_NMB_NOTIFY_ADDRESS_CHANGED", null, "MsingiNmbAccount", 1L, Map.of());
        return view();
    }

    @Transactional(readOnly = true)
    public boolean tokenMatches(String token) {
        Map<String, Object> r = row();
        return token != null && r.get("notify_token_enc") != null && MessageDigest.isEqual(cipher.decrypt((String) r.get("notify_token_enc")).getBytes(), token.getBytes());
    }

    @Transactional(readOnly = true)
    public boolean active() {
        return Boolean.TRUE.equals(row().get("active"));
    }

    public record Fetched(int read, int credits, int recorded, int waiting, int already) {
    }

    public Fetched fetch() {
        Map<String, Object> r = tx.execute(x -> row());
        NmbObpClient.Account a = account(r);
        if (a.bankId() == null || a.password() == null) throw new BusinessRuleException("NMB_NOT_SET_UP", "Save NMB's details first.");
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime last = time(r.get("last_fetch_at")), setFrom = time(r.get("read_from"));
        OffsetDateTime from = last != null ? last.minusDays(1) : setFrom != null ? setFrom : now.minusDays(30);
        if (setFrom != null && from.isBefore(setFrom)) from = setFrom;
        String namba = tx.execute(x -> collection.savedBillPayNamba());
        int read = 0, credits = 0, recorded = 0, waiting = 0, already = 0;
        try {
            String token = client.login(a);
            for (int offset = 0; offset < 20_000; offset += 200) {
                List<NmbObpClient.Txn> page = client.transactions(a, token, from, now, 200, offset);
                read += page.size();
                for (NmbObpClient.Txn t : page) {
                    if (t.id() == null || t.amount().signum() <= 0) continue;
                    credits++;
                    switch (take(t, namba)) {
                        case "RECORDED" -> recorded++;
                        case "ALREADY" -> already++;
                        default -> waiting++;
                    }
                }
                if (page.size() < 200) break;
            }
            String note = read + " transaction(s) read: " + recorded + " Msingi payment(s) recorded, " + waiting + " to look at, " + already + " already taken.";
            tx.executeWithoutResult(x -> jdbc.update("update msingi_nmb_account set last_fetch_at = ?, last_fetch_ok = true, last_fetch_note = ? where id = 1", now, cut(note, 300)));
        } catch (RuntimeException e) {
            String note = cut(e.getMessage(), 300);
            tx.executeWithoutResult(x -> jdbc.update("update msingi_nmb_account set last_fetch_ok = false, last_fetch_note = ? where id = 1", note));
            throw e;
        }
        return new Fetched(read, credits, recorded, waiting, already);
    }

    String take(NmbObpClient.Txn t, String namba) {
        Boolean seen = tx.execute(x -> jdbc.queryForObject("select count(*) from msingi_nmb_transactions where transaction_id = ?", Integer.class, t.id()) > 0);
        if (Boolean.TRUE.equals(seen)) return "ALREADY";
        String text = (t.description() == null ? "" : t.description()) + " " + (t.counterparty() == null ? "" : t.counterparty());
        String ref = MsingiStatementService.reference(text, namba);
        String status, receipt = null, note = null;
        if (ref == null) {
            status = "NO_REFERENCE";
        } else {
            try {
                BillingModels.PaymentRow p = tx.execute(x -> billing.online(ref, "NMB", t.id(), t.amount(), t.postedAt() == null ? OffsetDateTime.now() : t.postedAt(), "BANK"));
                if (p == null) {
                    status = "UNKNOWN_REFERENCE";
                    note = "No Msingi invoice has reference " + ref;
                } else {
                    status = "RECORDED";
                    receipt = p.receiptNo();
                    note = p.institutionName() + (p.invoices() == null ? "" : " · " + p.invoices());
                }
            } catch (RuntimeException e) {
                status = "UNKNOWN_REFERENCE";
                note = cut(e.getMessage(), 250);
            }
        }
        String st = status, rc = receipt, nt = cut(note, 300);
        tx.executeWithoutResult(x -> jdbc.update("""
                insert into msingi_nmb_transactions (transaction_id, posted_at, amount, currency, description, counterparty, reference, status, receipt_no, note)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (transaction_id) do nothing""",
                cut(t.id(), 120), t.postedAt(), t.amount(), cut(t.currency(), 5), cut(t.description(), 500), cut(t.counterparty(), 200), ref, st, rc, nt));
        return st;
    }

    public record Line(Long id, String transactionId, OffsetDateTime postedAt, BigDecimal amount, String description, String counterparty, String reference,
                       String status, String receiptNo, String note) {
    }

    @Transactional(readOnly = true)
    public List<Line> lines() {
        return jdbc.query("select id, transaction_id, posted_at, amount, description, counterparty, reference, status, receipt_no, note from msingi_nmb_transactions"
                + " order by posted_at desc nulls last, id desc limit 300", (rs, i) -> new Line(rs.getLong(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class),
                rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10)));
    }

    @Transactional
    public void setAside(Long id, String reason) {
        if (blank(reason) == null) throw new BusinessRuleException("REASON_REQUIRED", "Give the reason");
        int n = jdbc.update("update msingi_nmb_transactions set status = 'SET_ASIDE', note = ? where id = ? and status in ('NO_REFERENCE', 'UNKNOWN_REFERENCE')", cut(reason.trim(), 300), id);
        if (n == 0) throw new BusinessRuleException("NOT_WAITING", "That credit is not waiting");
        audit.record("MSINGI_NMB_CREDIT_SET_ASIDE", null, "MsingiNmbTransaction", id, Map.of("reason", reason.trim()));
    }

    // ------------------------------------------------------------------ helpers

    private NmbObpClient.Account account(Map<String, Object> r) {
        Map<String, String> s = secrets(r);
        return new NmbObpClient.Account((String) r.get("base_url"), (String) r.get("api_version"), (String) r.get("bank_id"), (String) r.get("account_id"),
                (String) r.get("view_id"), (String) r.get("username"), s.get("password"), s.get("consumerKey"));
    }

    private String notifyUrl(Map<String, Object> r) {
        return r.get("notify_token_enc") == null ? null
                : platformBase.replaceAll("/+$", "") + "/api/integrations/msingi-collections/nmb/" + cipher.decrypt((String) r.get("notify_token_enc"));
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("select * from msingi_nmb_account where id = 1");
    }

    private Map<String, String> secrets(Map<String, Object> r) {
        String enc = (String) r.get("secrets_enc");
        if (enc == null) return Map.of();
        try {
            return json.readValue(cipher.decrypt(enc), new tools.jackson.core.type.TypeReference<Map<String, String>>() {});
        } catch (RuntimeException e) {
            log.warn("Msingi's NMB keys could not be decrypted or read: {}", e.toString());   // b408 (R-13)
            return Map.of();
        }
    }

    private String newToken() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static OffsetDateTime time(Object o) {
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
