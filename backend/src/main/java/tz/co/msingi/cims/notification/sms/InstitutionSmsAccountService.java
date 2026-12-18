package tz.co.msingi.cims.notification.sms;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tz.co.msingi.cims.admission.service.PhoneNumbers;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * b174: an institution's own account with an SMS provider (NextSMS or Beem). When its Institution Admin has set one up and switched it
 * on, the institution's messages go through it under the sender name registered on that account, and use no SMS bundle or credit
 * from Msingi. Otherwise (none, or switched off) they go through Msingi's account, the default. Secrets are encrypted and never
 * shown again.
 */
@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class InstitutionSmsAccountService {

    public record FieldView(String name, String label, boolean secret, String value, boolean set) {
    }

    public record View(boolean ownAccount, String provider, String providerLabel, String environment, boolean active, List<FieldView> fields,
                       String baseUrl, String reportUrl, String senderId, String notifyUrl, OffsetDateTime lastTestAt, Boolean lastTestOk,
                       String lastTestNote, String updatedByName, OffsetDateTime updatedAt, List<SmsProviderService.ProviderView> providers,
                       String msingiSender) {
    }

    public record SaveRequest(@NotNull SmsProvider provider, @NotNull String environment, boolean active, Map<String, String> fields,
                              @Size(max = 200) String baseUrl, @Size(max = 200) String reportUrl,
                              @NotNull @Pattern(regexp = SenderNameService.SENDER_PATTERN, message = "3 to 11 letters, digits, - . _ or spaces, e.g. Tbr-Polytec")
                              String senderId) {
    }

    public record TestSms(@NotNull String phone) {
    }

    /** The institution's own account in force, with the sender name registered on it. */
    public record Own(SmsProviderClient.Account account, String senderId) {
    }

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final AuditService audit;
    private final SmsProviderService providers;
    private final SecureRandom random = new SecureRandom();

    @Value("${cims.sms.callback-base-url:https://app.cims.ac.tz}")
    private String callbackBase;

    @Transactional(readOnly = true)
    public View view() {
        List<SmsProviderService.ProviderView> list = new ArrayList<>();
        for (SmsProvider p : SmsProvider.values()) list.add(new SmsProviderService.ProviderView(p.name(), p.label(), p.fields(), p.defaultBaseUrl(), p.defaultReportUrl()));
        String msingi = providers.defaultSender();
        Optional<Map<String, Object>> row = row();
        if (row.isEmpty()) return new View(false, null, null, "LIVE", false, List.of(), null, null, null, null, null, null, null, null, null, list, msingi);
        Map<String, Object> r = row.get();
        SmsProvider p = SmsProvider.valueOf((String) r.get("provider"));
        Map<String, String> plain = json((String) r.get("settings"));
        Map<String, String> secrets = secrets(r);
        List<FieldView> fields = p.fields().stream().map(f -> new FieldView(f.name(), f.label(), f.secret(), f.secret() ? null : plain.get(f.name()),
                f.secret() ? secrets.containsKey(f.name()) : plain.containsKey(f.name()))).toList();
        boolean active = Boolean.TRUE.equals(r.get("active"));
        return new View(active, p.name(), p.label(), (String) r.get("environment"), active, fields, (String) r.get("base_url"), (String) r.get("report_url"),
                (String) r.get("sender_id"), notifyUrl(p, r), time(r.get("last_test_at")), (Boolean) r.get("last_test_ok"), (String) r.get("last_test_note"),
                (String) r.get("updated_by_name"), time(r.get("updated_at")), list, msingi);
    }

    @Transactional
    public View save(SaveRequest req) {
        String environment = "SANDBOX".equalsIgnoreCase(req.environment()) ? "SANDBOX" : "LIVE";
        Optional<Map<String, Object>> old = row();
        boolean sameProvider = old.isPresent() && req.provider().name().equals(old.get().get("provider"));
        Map<String, String> plain = new LinkedHashMap<>();
        Map<String, String> secrets = sameProvider ? new LinkedHashMap<>(secrets(old.get())) : new LinkedHashMap<>();
        Map<String, String> given = req.fields() == null ? Map.of() : req.fields();
        boolean secretsChanged = false;
        for (SmsProvider.Field f : req.provider().fields()) {
            String v = given.get(f.name());
            if (v == null || v.isBlank()) {
                if (!f.secret() && sameProvider) {
                    String kept = json((String) old.get().get("settings")).get(f.name());
                    if (kept != null) plain.put(f.name(), kept);
                }
                continue;
            }
            if (f.secret()) {
                secrets.put(f.name(), v.trim());
                secretsChanged = true;
            } else {
                plain.put(f.name(), v.trim());
            }
        }
        req.provider().keepOnlyChoiceGiven(given, plain, secrets);
        if (req.active()) {
            List<String> missing = req.provider().missing(plain, secrets);   // b223: NextSMS: a token, or a username and password
            if (!missing.isEmpty()) {
                throw new BusinessRuleException("SMS_PROVIDER_INCOMPLETE", "Your " + req.provider().label() + " account cannot be switched on without: "
                        + String.join(", ", missing) + ".");
            }
        }
        String token = newToken();
        String secretsEnc = secrets.isEmpty() ? null : cipher.encrypt(toJson(secrets));
        if (old.isEmpty()) {
            jdbc.update("""
                    insert into institution_sms_accounts (tenant_id, provider, environment, active, settings, secrets_enc, base_url, report_url, sender_id,
                      notify_token_enc, notify_token_hash, updated_by_name, updated_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())""",
                    TenantContext.requireTenantId(), req.provider().name(), environment, req.active(), toJson(plain), secretsEnc, blank(req.baseUrl()),
                    blank(req.reportUrl()), req.senderId().trim(), cipher.encrypt(token), hash(token), CurrentUser.name());
        } else {
            jdbc.update("""
                    update institution_sms_accounts set provider = ?, environment = ?, active = ?, settings = ?, secrets_enc = ?, base_url = ?, report_url = ?,
                      sender_id = ?, updated_by_name = ?, updated_at = now(),
                      last_test_at = case when ? then last_test_at end, last_test_ok = case when ? then last_test_ok end,
                      last_test_note = case when ? then last_test_note end
                    where tenant_id = ?""",
                    req.provider().name(), environment, req.active(), toJson(plain), secretsEnc, blank(req.baseUrl()), blank(req.reportUrl()),
                    req.senderId().trim(), CurrentUser.name(), sameProvider, sameProvider, sameProvider, TenantContext.requireTenantId());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("provider", req.provider().name());
        details.put("environment", environment);
        details.put("active", req.active());
        details.put("senderId", req.senderId().trim());
        details.put("secretsChanged", secretsChanged);
        audit.record("SMS_OWN_ACCOUNT_UPDATED", "InstitutionSmsAccount", null, details);
        return view();
    }

    /** Back to Msingi's account: the institution's own account is switched off (its details are kept). */
    @Transactional
    public View useMsingi() {
        if (row().isPresent()) {
            jdbc.update("update institution_sms_accounts set active = false, updated_by_name = ?, updated_at = now() where tenant_id = ?",
                    CurrentUser.name(), TenantContext.requireTenantId());
            audit.record("SMS_OWN_ACCOUNT_SWITCHED_OFF", "InstitutionSmsAccount", null, Map.of());
        }
        return view();
    }

    /** Proves the credentials by reading the account's balance. */
    @Transactional
    public View test() {
        SmsProviderClient.Account a = account(require()).orElseThrow();
        boolean ok;
        String note;
        try {
            note = a.provider().label() + " accepted your credentials. Balance: " + providers.client(a.provider()).balance(a) + ".";
            ok = true;
        } catch (RuntimeException e) {
            ok = false;
            note = e.getMessage();
        }
        recordTest(ok, note);
        return view();
    }

    /** Sends one message through the institution's own account, under its sender name. */
    @Transactional
    public View sendTest(TestSms req) {
        Map<String, Object> r = require();
        SmsProviderClient.Account a = account(r).orElseThrow();
        String phone = PhoneNumbers.normalise(req.phone());
        String sender = (String) r.get("sender_id");
        boolean ok;
        String note;
        try {
            SmsProviderClient.Sent s = providers.client(a.provider()).send(a, phone, "CIMS test message: SMS through your own " + a.provider().label()
                    + " account works.", sender, "test-" + System.currentTimeMillis(), 0);
            ok = s.accepted();
            note = ok ? a.provider().label() + " accepted the test message to " + PhoneNumbers.mask(phone) + " from " + sender + " (id " + s.providerRef() + ")"
                    + (a.live() ? "." : "; test mode: nothing is actually sent.")
                    : s.error();
        } catch (RuntimeException e) {
            ok = false;
            note = e.getMessage();
        }
        recordTest(ok, note);
        audit.record("SMS_OWN_ACCOUNT_TEST_SENT", "InstitutionSmsAccount", null, Map.of("ok", ok));
        return view();
    }

    /** A new delivery-report address; the old one stops working at once. */
    @Transactional
    public View newNotifyAddress() {
        require();
        String token = newToken();
        jdbc.update("update institution_sms_accounts set notify_token_enc = ?, notify_token_hash = ?, updated_at = now() where tenant_id = ?",
                cipher.encrypt(token), hash(token), TenantContext.requireTenantId());
        audit.record("SMS_OWN_ACCOUNT_NOTIFY_ADDRESS_CHANGED", "InstitutionSmsAccount", null, Map.of());
        return view();
    }

    /** The current institution's own account, when it is set up and switched on. */
    @Transactional(readOnly = true)
    public Optional<Own> active() {
        if (TenantContext.currentTenantIdOrNull() == null) return Optional.empty();
        return row().filter(r -> Boolean.TRUE.equals(r.get("active"))).flatMap(r -> account(r).map(a -> new Own(a, (String) r.get("sender_id"))));
    }

    /** The current institution's own account whether switched on or not (to ask about messages it sent). */
    @Transactional(readOnly = true)
    public Optional<SmsProviderClient.Account> any() {
        if (TenantContext.currentTenantIdOrNull() == null) return Optional.empty();
        return row().flatMap(this::account);
    }

    public record AccountRow(Long tenantId, String institution, String institutionCode, String provider, String senderId, boolean active,
                             Boolean lastTestOk, String updatedByName, OffsetDateTime updatedAt) {
    }

    /** For the Msingi console: which institutions have their own SMS account, and whether it is in use (no secrets). */
    @Transactional(readOnly = true)
    public List<AccountRow> all() {
        return jdbc.query("""
                select a.tenant_id, t.name, t.code, a.provider, a.sender_id, a.active, a.last_test_ok, a.updated_by_name, a.updated_at
                from institution_sms_accounts a join tenants t on t.id = a.tenant_id order by t.name""",
                (rs, i) -> new AccountRow(rs.getLong(1), rs.getString(2), rs.getString(3), SmsProvider.valueOf(rs.getString(4)).label(), rs.getString(5),
                        rs.getBoolean(6), (Boolean) rs.getObject(7), rs.getString(8), rs.getObject(9, OffsetDateTime.class)));
    }

    /** The institution whose delivery-report address this is (asked without an institution, when the provider posts). */
    @Transactional(readOnly = true)
    public Optional<Long> tenantForToken(SmsProvider provider, String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        List<Long> ids = jdbc.queryForList("select tenant_id from institution_sms_accounts where provider = ? and notify_token_hash = ?", Long.class,
                provider.name(), hash(token));
        return ids.isEmpty() ? Optional.empty() : Optional.of(ids.get(0));
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> require() {
        return row().orElseThrow(() -> new BusinessRuleException("SMS_PROVIDER_NOT_SET_UP", "Save your SMS account first."));
    }

    private Optional<Map<String, Object>> row() {
        List<Map<String, Object>> rows = jdbc.queryForList("select * from institution_sms_accounts where tenant_id = ?", TenantContext.requireTenantId());
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private void recordTest(boolean ok, String note) {
        jdbc.update("update institution_sms_accounts set last_test_at = now(), last_test_ok = ?, last_test_note = ? where tenant_id = ?", ok,
                note == null ? null : note.length() > 300 ? note.substring(0, 300) : note, TenantContext.requireTenantId());
    }

    private Optional<SmsProviderClient.Account> account(Map<String, Object> r) {
        SmsProvider p = SmsProvider.valueOf((String) r.get("provider"));
        return Optional.of(new SmsProviderClient.Account(p, "LIVE".equals(r.get("environment")), json((String) r.get("settings")), secrets(r),
                (String) r.get("base_url"), (String) r.get("report_url")));
    }

    private String notifyUrl(SmsProvider p, Map<String, Object> r) {
        if (r.get("notify_token_enc") == null) return null;
        return callbackBase.replaceAll("/+$", "") + "/api/integrations/sms/" + p.name().toLowerCase() + "/" + cipher.decrypt((String) r.get("notify_token_enc"));
    }

    private Map<String, String> secrets(Map<String, Object> r) {
        String enc = (String) r.get("secrets_enc");
        return enc == null ? Map.of() : json(cipher.decrypt(enc));
    }

    private static Map<String, String> json(String s) {
        if (s == null || s.isBlank()) return Map.of();
        try {
            return SmsHttp.JSON.readValue(s, new TypeReference<LinkedHashMap<String, String>>() { });
        } catch (Exception e) {
            log.warn("Saved settings of a college's own SMS account could not be read: {}", e.toString());   // b408 (R-13)
            return Map.of();
        }
    }

    private static String toJson(Map<String, String> m) {
        try {
            return SmsHttp.JSON.writeValueAsString(m);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static OffsetDateTime time(Object o) {
        if (o instanceof java.sql.Timestamp t) return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        return (OffsetDateTime) o;
    }

    private String newToken() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
