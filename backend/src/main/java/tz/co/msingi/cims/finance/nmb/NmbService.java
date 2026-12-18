package tz.co.msingi.cims.finance.nmb;

import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.collection.PaymentReference;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.finance.statements.StatementMatchService;
import tz.co.msingi.cims.integration.log.IntegrationCallRecorder;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.imports.ImportService;
import tz.co.msingi.cims.platform.links.PortalLinks;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b253: the college's account at NMB Bank. Payers pay into it (branch, NMB Wakala, NMB Mkononi, any bank or mobile money through TIPS)
 * quoting the CIMS payment reference; CIMS reads the account's credits from NMB's Open Banking API every few minutes, and whenever
 * NMB calls the college's NMB address. A credit carrying a CIMS payment reference is recorded at once (receipt, allocation, SMS) as a
 * collector's notification is; one without is listed for the bursary to match to a student and send for approval (Data import:
 * Bursar, then Internal Auditor). A transaction is taken once only. CIMS only reads: it never moves money at NMB.
 */
@Slf4j
@Service
public class NmbService {

    public static final String SANDBOX_URL = "https://obp-api-sandbox.nmbbank.co.tz";
    private static final Pattern REFERENCE = Pattern.compile("(?<!\\d)(8\\d{11})(?!\\d)");

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final PortalLinks links;
    private final NmbObpClient client;
    private final BillingService billing;
    private final StatementMatchService statements;
    private final AuditService audit;
    private final IntegrationCallRecorder calls;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper();
    private final SecureRandom random = new SecureRandom();

    public NmbService(JdbcTemplate jdbc, SecretCipher cipher, PortalLinks links, NmbObpClient client, BillingService billing,
                      StatementMatchService statements, AuditService audit, IntegrationCallRecorder calls, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.links = links;
        this.client = client;
        this.billing = billing;
        this.statements = statements;
        this.audit = audit;
        this.calls = calls;
        this.tx = new TransactionTemplate(txm);
    }

    // ------------------------------------------------------------------ settings

    public record View(boolean set, boolean active, String baseUrl, String apiVersion, String bankId, String accountId, String viewId, String username,
                       boolean passwordSet, boolean consumerKeySet, String notifyUrl, OffsetDateTime readFrom, OffsetDateTime lastFetchAt,
                       Boolean lastFetchOk, String lastFetchNote, OffsetDateTime lastTestAt, Boolean lastTestOk, String lastTestNote,
                       Map<String, Integer> counts, String sandboxUrl) {
    }

    public record SaveRequest(boolean active, @Size(max = 200) String baseUrl, @Size(max = 20) String apiVersion, @Size(max = 80) String bankId,
                              @Size(max = 80) String accountId, @Size(max = 40) String viewId, @Size(max = 120) String username,
                              @Size(max = 200) String password, @Size(max = 200) String consumerKey, OffsetDateTime readFrom) {
    }

    @Transactional(readOnly = true)
    public View view() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbc.query("select status, count(*) from nmb_transactions group by status", rs -> {
            counts.put(rs.getString(1), rs.getInt(2));
        });
        Map<String, Object> r = row();
        if (r == null) {
            return new View(false, false, SANDBOX_URL, "v4.0.0", null, null, "owner", null, false, false, null, null, null, null, null, null, null, null,
                    counts, SANDBOX_URL);
        }
        Map<String, String> secrets = secrets(r);
        return new View(true, Boolean.TRUE.equals(r.get("active")), (String) r.get("base_url"), (String) r.get("api_version"), (String) r.get("bank_id"),
                (String) r.get("account_id"), (String) r.get("view_id"), (String) r.get("username"), secrets.containsKey("password"),
                secrets.containsKey("consumerKey"), notifyUrl(r), time(r.get("read_from")), time(r.get("last_fetch_at")), (Boolean) r.get("last_fetch_ok"),
                (String) r.get("last_fetch_note"), time(r.get("last_test_at")), (Boolean) r.get("last_test_ok"), (String) r.get("last_test_note"), counts,
                SANDBOX_URL);
    }

    @Transactional
    public View save(SaveRequest req) {
        Map<String, Object> r = row();
        Map<String, String> secrets = r == null ? new LinkedHashMap<>() : new LinkedHashMap<>(secrets(r));
        if (req.password() != null && !req.password().isBlank()) secrets.put("password", req.password().trim());
        if (req.consumerKey() != null && !req.consumerKey().isBlank()) secrets.put("consumerKey", req.consumerKey().trim());
        String base = blank(req.baseUrl()) == null ? SANDBOX_URL : req.baseUrl().trim();
        if (!base.startsWith("https://") && !base.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?(/.*)?")) {
            throw new BusinessRuleException("NMB_URL", "NMB's address must start with https://");
        }
        if (req.active() && (blank(req.bankId()) == null || blank(req.accountId()) == null || blank(req.username()) == null
                || !secrets.containsKey("password") || !secrets.containsKey("consumerKey"))) {
            throw new BusinessRuleException("NMB_INCOMPLETE", "NMB cannot be switched on without the bank id, account id, user, password and consumer key NMB issued.");
        }
        String enc = secrets.isEmpty() ? null : cipher.encrypt(toJson(secrets));
        String version = blank(req.apiVersion()) == null ? "v4.0.0" : req.apiVersion().trim();
        String viewId = blank(req.viewId()) == null ? "owner" : req.viewId().trim();
        if (r == null) {
            jdbc.update("""
                    insert into nmb_accounts (tenant_id, active, base_url, api_version, bank_id, account_id, view_id, username, secrets_enc, notify_token_enc,
                      read_from, updated_by_name) values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    req.active(), base, version, blank(req.bankId()), blank(req.accountId()), viewId, blank(req.username()), enc, cipher.encrypt(newToken()),
                    req.readFrom(), CurrentUser.name());
        } else {
            jdbc.update("""
                    update nmb_accounts set active = ?, base_url = ?, api_version = ?, bank_id = ?, account_id = ?, view_id = ?, username = ?, secrets_enc = ?,
                      read_from = coalesce(?, read_from), updated_by_name = ?, updated_at = now()""",
                    req.active(), base, version, blank(req.bankId()), blank(req.accountId()), viewId, blank(req.username()), enc, req.readFrom(), CurrentUser.name());
        }
        audit.record("NMB_ACCOUNT_UPDATED", "NmbAccount", null, Map.of("active", req.active(), "accountId", String.valueOf(blank(req.accountId())),
                "secretsChanged", blank(req.password()) != null || blank(req.consumerKey()) != null));
        return view();
    }

    /** Proves the user, password and consumer key with NMB and that the account's transactions can be read. */
    public View test() {
        NmbObpClient.Account a = tx.execute(x -> account(row())).orElseThrow(() -> new BusinessRuleException("NMB_NOT_SET_UP", "Save NMB's details first."));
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
        String fnote = cut(note, 300);
        tx.executeWithoutResult(x -> jdbc.update("update nmb_accounts set last_test_at = now(), last_test_ok = ?, last_test_note = ?", fok, fnote));
        return tx.execute(x -> view());
    }

    /** A new address for NMB to call: NMB must be given it, and the old one stops working at once. */
    @Transactional
    public View newNotifyAddress() {
        if (row() == null) throw new BusinessRuleException("NMB_NOT_SET_UP", "Save NMB's details first.");
        jdbc.update("update nmb_accounts set notify_token_enc = ?, updated_at = now()", cipher.encrypt(newToken()));
        audit.record("NMB_NOTIFY_ADDRESS_CHANGED", "NmbAccount", null, Map.of());
        return view();
    }

    @Transactional(readOnly = true)
    public boolean tokenMatches(String token) {
        Map<String, Object> r = row();
        if (r == null || token == null || r.get("notify_token_enc") == null) return false;
        return MessageDigest.isEqual(cipher.decrypt((String) r.get("notify_token_enc")).getBytes(), token.getBytes());
    }

    @Transactional(readOnly = true)
    public boolean active() {
        Map<String, Object> r = row();
        return r != null && Boolean.TRUE.equals(r.get("active"));
    }

    // ------------------------------------------------------------------ reading the account

    public record Fetched(int read, int credits, int recorded, int waiting, int already) {
    }

    /**
     * Reads the account's credits since the last time (a day of overlap, as NMB may post late; the first time from the date set, or 30
     * days back), records those with a CIMS payment reference and keeps the rest for the bursary. Each NMB transaction is taken once.
     */
    public Fetched fetch() {
        Map<String, Object> r = tx.execute(x -> row());
        NmbObpClient.Account a = account(r).orElseThrow(() -> new BusinessRuleException("NMB_NOT_SET_UP", "Save NMB's details first."));
        long start = System.nanoTime();
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime last = time(r.get("last_fetch_at"));
        OffsetDateTime setFrom = time(r.get("read_from"));
        OffsetDateTime from = last != null ? last.minusDays(1) : setFrom != null ? setFrom : now.minusDays(30);
        if (setFrom != null && from.isBefore(setFrom)) from = setFrom;
        int read = 0, credits = 0, recorded = 0, waiting = 0, already = 0;
        try {
            String token = client.login(a);
            for (int offset = 0; offset < 20_000; offset += 200) {
                List<NmbObpClient.Txn> page = client.transactions(a, token, from, now, 200, offset);
                read += page.size();
                for (NmbObpClient.Txn t : page) {
                    if (t.id() == null || t.amount().signum() <= 0) continue;
                    credits++;
                    switch (take(t)) {
                        case "RECORDED" -> recorded++;
                        case "ALREADY" -> already++;
                        default -> waiting++;
                    }
                }
                if (page.size() < 200) break;
            }
            String note = read + " transaction(s) read: " + recorded + " payment(s) recorded, " + waiting + " waiting for a student, " + already + " already taken.";
            tx.executeWithoutResult(x -> jdbc.update("update nmb_accounts set last_fetch_at = ?, last_fetch_ok = true, last_fetch_note = ?", now, cut(note, 300)));
            record(true, start, note);
        } catch (RuntimeException e) {
            String note = e.getMessage();
            tx.executeWithoutResult(x -> jdbc.update("update nmb_accounts set last_fetch_ok = false, last_fetch_note = ?", cut(note, 300)));
            record(false, start, note);
            throw e;
        }
        return new Fetched(read, credits, recorded, waiting, already);
    }

    /** One credit: RECORDED when it carried a CIMS reference and was recorded, ALREADY when taken before, otherwise kept for the bursary. */
    String take(NmbObpClient.Txn t) {
        Boolean seen = tx.execute(x -> jdbc.queryForObject("select count(*) from nmb_transactions where transaction_id = ?", Integer.class, t.id()) > 0);
        if (Boolean.TRUE.equals(seen)) return "ALREADY";
        String text = (t.description() == null ? "" : t.description()) + " " + (t.counterparty() == null ? "" : t.counterparty());
        String reference = null;
        // a reference written in groups (812345 678901, 8123-4567-8901) is read as one
        Matcher m = REFERENCE.matcher(text.replaceAll("(?<=\\d)[\\s-]+(?=\\d)", ""));
        Long tenantId = TenantContext.require().id();
        while (m.find()) {
            if (PaymentReference.isValid(m.group(1)) && tenantId.equals(PaymentReference.tenantOf(m.group(1)))) {
                reference = m.group(1);
                break;
            }
        }
        String status;
        Long paymentId = null;
        String note = null;
        if (reference == null) {
            status = "NO_REFERENCE";
        } else {
            String ref = reference;
            String receipt = cut("NMB-" + t.id(), 40);
            try {
                Payment p = tx.execute(x -> billing.recordPayment(new BillingService.PaymentNotification(null, ref, receipt, cut(t.id(), 60), "NMB Bank",
                        "BANK", t.amount(), null, t.postedAt())));
                status = "RECORDED";
                paymentId = p == null ? null : p.getId();
                note = p == null ? "Recorded earlier under receipt " + receipt : "Receipt " + p.getReceiptNo();
            } catch (RuntimeException e) {
                status = "NOT_FOUND";
                note = "Reference " + ref + " is not an open CIMS bill: " + cut(e.getMessage(), 200);
            }
        }
        String st = status, nt = note, rf = reference;
        Long pid = paymentId;
        tx.executeWithoutResult(x -> jdbc.update("""
                insert into nmb_transactions (tenant_id, transaction_id, posted_at, amount, currency, description, counterparty, reference, status, payment_id, note)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (tenant_id, transaction_id) do nothing""",
                cut(t.id(), 120), t.postedAt(), t.amount(), cut(t.currency(), 5), cut(t.description(), 500), cut(t.counterparty(), 200), rf, st, pid, nt));
        return st;
    }

    // ------------------------------------------------------------------ the bursary's list

    public record Line(Long id, String transactionId, OffsetDateTime postedAt, BigDecimal amount, String description, String counterparty, String reference,
                       String status, String note, Long paymentId, Long importBatchId) {
    }

    @Transactional(readOnly = true)
    public List<Line> lines(String status) {
        String where = status == null || status.isBlank() ? "" : " where status = ?";
        Object[] args = status == null || status.isBlank() ? new Object[0] : new Object[]{status};
        return jdbc.query("select id, transaction_id, posted_at, amount, description, counterparty, reference, status, note, payment_id, import_batch_id"
                + " from nmb_transactions" + where + " order by posted_at desc nulls last, id desc limit 500", (rs, i) -> new Line(rs.getLong(1), rs.getString(2),
                rs.getObject(3, OffsetDateTime.class), rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                (Long) rs.getObject(10), (Long) rs.getObject(11)), args);
    }

    public record SendLine(Long id, String registrationNo) {
    }

    /** Credits without a reference matched to students by the bursary: sent to Data import as payments (Bursar, then Internal Auditor). */
    @Transactional
    public ImportService.BatchView send(List<SendLine> picked) {
        if (picked == null || picked.isEmpty()) throw new BusinessRuleException("NOTHING_TO_SEND", "Choose the students for the credits to send");
        List<StatementMatchService.SendLine> lines = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (SendLine s : picked) {
            Map<String, Object> l = jdbc.queryForList("select * from nmb_transactions where id = ? and status in ('NO_REFERENCE', 'NOT_FOUND')", s.id())
                    .stream().findFirst().orElseThrow(() -> new BusinessRuleException("NOT_WAITING", "That NMB credit is no longer waiting for a student"));
            OffsetDateTime at = time(l.get("posted_at"));
            lines.add(new StatementMatchService.SendLine(s.registrationNo(), (BigDecimal) l.get("amount"),
                    at == null ? java.time.LocalDate.now().toString() : at.atZoneSameInstant(java.time.ZoneId.of("Africa/Dar_es_Salaam")).toLocalDate().toString(),
                    "NMB-" + l.get("transaction_id"), (String) l.get("description")));
            ids.add(s.id());
        }
        ImportService.BatchView b = statements.send("NMB Bank account", "NMB", lines);
        for (Long id : ids) jdbc.update("update nmb_transactions set status = 'SENT', import_batch_id = ? where id = ?", b.id(), id);
        return b;
    }

    /** A credit that is not a student's payment (e.g. a transfer between the college's own accounts) is set aside with a reason. */
    @Transactional
    public void setAside(Long id, String reason) {
        if (blank(reason) == null) throw new BusinessRuleException("REASON_REQUIRED", "Give the reason");
        int n = jdbc.update("update nmb_transactions set status = 'SET_ASIDE', note = ? where id = ? and status in ('NO_REFERENCE', 'NOT_FOUND')", cut(reason.trim(), 300), id);
        if (n == 0) throw new BusinessRuleException("NOT_WAITING", "That NMB credit is no longer waiting for a student");
        audit.record("NMB_CREDIT_SET_ASIDE", "NmbTransaction", id, Map.of("reason", reason.trim()));
    }

    // ------------------------------------------------------------------ helpers

    private java.util.Optional<NmbObpClient.Account> account(Map<String, Object> r) {
        if (r == null) return java.util.Optional.empty();
        Map<String, String> s = secrets(r);
        return java.util.Optional.of(new NmbObpClient.Account((String) r.get("base_url"), (String) r.get("api_version"), (String) r.get("bank_id"),
                (String) r.get("account_id"), (String) r.get("view_id"), (String) r.get("username"), s.get("password"), s.get("consumerKey")));
    }

    private String notifyUrl(Map<String, Object> r) {
        return r.get("notify_token_enc") == null ? null : links.url("/api/integrations/nmb/" + cipher.decrypt((String) r.get("notify_token_enc")));
    }

    private Map<String, Object> row() {
        List<Map<String, Object>> l = jdbc.queryForList("select * from nmb_accounts");
        return l.isEmpty() ? null : l.get(0);
    }

    private Map<String, String> secrets(Map<String, Object> r) {
        String enc = (String) r.get("secrets_enc");
        if (enc == null) return Map.of();
        try {
            return json.readValue(cipher.decrypt(enc), new tools.jackson.core.type.TypeReference<Map<String, String>>() {});
        } catch (RuntimeException e) {
            log.warn("A college's NMB keys could not be decrypted or read: {}", e.toString());   // b408 (R-13)
            return Map.of();
        }
    }

    private String toJson(Map<String, String> m) {
        return json.writeValueAsString(new HashMap<>(m));
    }

    private String newToken() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private void record(boolean ok, long start, String detail) {
        try {
            calls.record(TenantContext.require().id(), IntegrationCallRecorder.ExternalSystem.NMB, "transactions", false, true,
                    ok ? IntegrationCallRecorder.Outcome.SUCCESS : IntegrationCallRecorder.Outcome.FAILURE, (System.nanoTime() - start) / 1_000_000, null, cut(detail, 300));
        } catch (RuntimeException e) {
            log.debug("NMB call not logged: {}", e.getMessage());
        }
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

    static String cut(String s, int n) {
        return s == null ? null : s.length() > n ? s.substring(0, n) : s;
    }
}
