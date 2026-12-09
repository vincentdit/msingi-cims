package tz.co.msingi.cims.notification.email;

import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * b272: the institution's own mail server (SMTP). Switched on, its e-mails go out through it, from its own address (its staff and
 * students see mail from the college, and its replies stay with it); otherwise through Msingi's server, the default. The password is
 * encrypted and never shown again; a test e-mail proves the settings before they are switched on. The certificate of the mail server
 * is checked: a server whose certificate does not match its name is refused, not trusted blindly.
 */
@Service
public class InstitutionMailAccountService {

    public record View(boolean set, boolean active, String host, Integer port, String security, String username, boolean passwordSet,
                       String fromAddress, String fromName, OffsetDateTime lastTestAt, Boolean lastTestOk, String lastTestError,
                       String updatedByName, OffsetDateTime updatedAt, String platformFrom) {
    }

    public record SaveRequest(@NotBlank @Size(max = 200) String host, @NotNull @Min(1) @Max(65535) Integer port,
                              @NotBlank @Pattern(regexp = "STARTTLS|SSL|NONE") String security, @Size(max = 200) String username,
                              @Size(max = 300) String password, @NotBlank @Size(max = 200) String fromAddress, @Size(max = 150) String fromName) {
    }

    public record TestRequest(@NotBlank @Size(max = 200) String to) {
    }

    /** The settings delivery uses, the password in the clear (only in memory). */
    public record Account(String host, int port, String security, String username, String password, String fromAddress, String fromName,
                          OffsetDateTime version) {
    }

    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final AuditService audit;
    private final EmailProperties props;
    private final Map<String, JavaMailSenderImpl> senders = new ConcurrentHashMap<>();

    public InstitutionMailAccountService(JdbcTemplate jdbc, SecretCipher cipher, AuditService audit, EmailProperties props) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.audit = audit;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public View view() {
        List<View> v = jdbc.query("""
                select active, host, port, security, username, password_enc is not null, from_address, from_name, last_test_at, last_test_ok,
                       last_test_error, updated_by_name, updated_at from institution_mail_accounts""", (rs, i) -> new View(true, rs.getBoolean(1),
                rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getBoolean(6), rs.getString(7), rs.getString(8),
                rs.getObject(9, OffsetDateTime.class), (Boolean) rs.getObject(10), rs.getString(11), rs.getString(12),
                rs.getObject(13, OffsetDateTime.class), props.from()));
        return v.isEmpty() ? new View(false, false, null, null, null, null, false, null, null, null, null, null, null, null, props.from()) : v.get(0);
    }

    /** Saves the settings; they stay off until a test e-mail goes through. An empty password keeps the one stored. */
    @Transactional
    public View save(SaveRequest r) {
        if (!EMAIL.matcher(r.fromAddress().trim()).matches()) throw new BusinessRuleException("NOT_AN_EMAIL", "The sender address is not an e-mail address");
        String host = r.host().trim().toLowerCase(java.util.Locale.ROOT);
        if (!host.matches("[a-z0-9.-]+")) throw new BusinessRuleException("NOT_A_HOST", "Give the mail server's name, like mail.college.ac.tz");
        String user = r.username() == null || r.username().isBlank() ? null : r.username().trim();
        String pass = r.password() == null || r.password().isEmpty() ? null : cipher.encrypt(r.password());
        String name = r.fromName() == null || r.fromName().isBlank() ? null : r.fromName().trim();
        int n = jdbc.update("""
                update institution_mail_accounts set host = ?, port = ?, security = ?, username = ?, password_enc = coalesce(?, password_enc),
                  from_address = ?, from_name = ?, active = false, last_test_at = null, last_test_ok = null, last_test_error = null,
                  updated_by_name = ?, updated_at = now()""", host, r.port(), r.security(), user, pass, r.fromAddress().trim(), name, CurrentUser.name());
        if (n == 0) {
            jdbc.update("""
                    insert into institution_mail_accounts (tenant_id, host, port, security, username, password_enc, from_address, from_name, updated_by_name)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)""", host, r.port(), r.security(), user, pass, r.fromAddress().trim(), name,
                    CurrentUser.name());
        }
        audit.record("MAIL_ACCOUNT_SAVED", "Institution", TenantContext.requireTenantId(), Map.of("host", host, "port", r.port(), "security", r.security()));
        return view();
    }

    /** Sends a test e-mail through the institution's server; once one goes through, its e-mails use it. */
    @Transactional
    public View test(TestRequest r) {
        if (!EMAIL.matcher(r.to().trim()).matches()) throw new BusinessRuleException("NOT_AN_EMAIL", "Send the test to an e-mail address");
        Account a = stored().orElseThrow(() -> new BusinessRuleException("NO_MAIL_ACCOUNT", "Save the mail server's settings first"));
        EmailGateway.Result res = send(a, new EmailGateway.Outgoing(a.fromAddress(), a.fromName(), r.to().trim(), null,
                "CIMS test e-mail", "This test e-mail was sent by CIMS through your institution's own mail server (" + a.host() + ").\n\n"
                + "Once it arrives, CIMS sends the institution's e-mails this way.", null, null, null, "test-" + System.currentTimeMillis(), null));
        jdbc.update("update institution_mail_accounts set last_test_at = now(), last_test_ok = ?, last_test_error = ?, active = ?",
                res.accepted(), res.accepted() ? null : res.error(), res.accepted());
        audit.record(res.accepted() ? "MAIL_ACCOUNT_TEST_OK" : "MAIL_ACCOUNT_TEST_FAILED", "Institution", TenantContext.requireTenantId(),
                Map.of("host", a.host(), "error", String.valueOf(res.error())));
        return view();
    }

    /** Back to Msingi's mail server; the institution's settings are kept, switched off. */
    @Transactional
    public View useMsingi() {
        jdbc.update("update institution_mail_accounts set active = false, updated_by_name = ?, updated_at = now()", CurrentUser.name());
        audit.record("MAIL_ACCOUNT_OFF", "Institution", TenantContext.requireTenantId(), Map.of());
        return view();
    }

    /** The settings, if switched on. */
    public Optional<Account> active() {
        return stored(true);
    }

    private Optional<Account> stored() {
        return stored(false);
    }

    private Optional<Account> stored(boolean onlyActive) {
        List<Account> v = jdbc.query("select host, port, security, username, password_enc, from_address, from_name, updated_at from institution_mail_accounts"
                + (onlyActive ? " where active" : ""), (rs, i) -> new Account(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                rs.getString(5) == null ? null : cipher.decrypt(rs.getString(5)), rs.getString(6), rs.getString(7), rs.getObject(8, OffsetDateTime.class)));
        return v.stream().findFirst();
    }

    /** Sends one e-mail through the institution's server. */
    public EmailGateway.Result send(Account a, EmailGateway.Outgoing m) {
        try {
            JavaMailSenderImpl sender = senders.computeIfAbsent(a.host() + "|" + a.port() + "|" + a.security() + "|" + a.username() + "|" + a.version(),
                    k -> sender(a));
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper h = new MimeMessageHelper(msg, m.attachment() != null, StandardCharsets.UTF_8.name());
            h.setFrom(new InternetAddress(a.fromAddress(), a.fromName() != null ? a.fromName() : m.fromName(), StandardCharsets.UTF_8.name()));
            h.setTo(m.toName() == null ? new InternetAddress(m.to()) : new InternetAddress(m.to(), m.toName(), StandardCharsets.UTF_8.name()));
            if (m.replyTo() != null) h.setReplyTo(m.replyTo());
            h.setSubject(m.subject());
            h.setText(m.text(), false);
            if (m.attachment() != null) h.addAttachment(m.attachmentName(), new ByteArrayResource(m.attachment()), m.attachmentType());
            msg.setHeader("X-CIMS-Reference", m.reference());
            sender.send(msg);
            return new EmailGateway.Result(true, msg.getMessageID(), null);
        } catch (Exception e) {
            Throwable t = e;
            while (t.getCause() != null && t.getCause() != t) t = t.getCause();
            String err = "Institution mail server " + a.host() + ":" + a.port() + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                    + (t != e && t.getMessage() != null ? " (" + t.getMessage() + ")" : "");
            return new EmailGateway.Result(false, null, err.length() > 380 ? err.substring(0, 380) : err);
        }
    }

    private static JavaMailSenderImpl sender(Account a) {
        JavaMailSenderImpl s = new JavaMailSenderImpl();
        s.setHost(a.host());
        s.setPort(a.port());
        s.setDefaultEncoding(StandardCharsets.UTF_8.name());
        Properties p = s.getJavaMailProperties();
        boolean auth = a.username() != null && !a.username().isBlank();
        if (auth) {
            s.setUsername(a.username());
            s.setPassword(a.password());
        }
        p.put("mail.smtp.auth", String.valueOf(auth));
        switch (a.security()) {
            case "SSL" -> {
                s.setProtocol("smtps");
                p.put("mail.smtps.auth", String.valueOf(auth));
                p.put("mail.smtps.ssl.checkserveridentity", "true");
                p.put("mail.smtps.connectiontimeout", "15000");
                p.put("mail.smtps.timeout", "20000");
                p.put("mail.smtps.writetimeout", "20000");
            }
            case "STARTTLS" -> {
                p.put("mail.smtp.starttls.enable", "true");
                p.put("mail.smtp.starttls.required", "true");
                p.put("mail.smtp.ssl.checkserveridentity", "true");
            }
            default -> { }
        }
        p.put("mail.smtp.connectiontimeout", "15000");
        p.put("mail.smtp.timeout", "20000");
        p.put("mail.smtp.writetimeout", "20000");
        return s;
    }
}
