package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * b145: the institution's own NACTVET upload key. NACTVET's api/upload takes the institution's key in the heading's
 * {@code authorization}; the shared key CIMS reads verification results with is refused there (401 "Not authorized or Invalid
 * key"). The institution enters its key once; it is kept encrypted and never shown again, only its last four characters.
 */
@Service
@RequiredArgsConstructor
public class NactvetUploadKeyService {

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final AuditService audit;

    public record KeyStatus(boolean set, String last4, String setByName, OffsetDateTime setAt) {
    }

    @Transactional(readOnly = true)
    public KeyStatus status() {
        return jdbc.query("select last4, set_by_name, set_at from nactvet_upload_keys",
                        (rs, i) -> new KeyStatus(true, rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class)))
                .stream().findFirst().orElse(new KeyStatus(false, null, null, null));
    }

    @Transactional
    public KeyStatus save(String key) {
        String k = key == null ? "" : key.trim();
        if (k.length() < 8 || k.length() > 200 || !k.matches("[\\x21-\\x7E]+")) {
            throw new BusinessRuleException("INVALID_KEY", "Paste the key exactly as NACTVET gave it: 8 to 200 characters, no spaces");
        }
        jdbc.update("""
                insert into nactvet_upload_keys (tenant_id, key_encrypted, last4, set_by_name) values (?, ?, ?, ?)
                on conflict (tenant_id) do update set key_encrypted = excluded.key_encrypted, last4 = excluded.last4,
                  set_by_name = excluded.set_by_name, set_at = now()""",
                TenantContext.require().id(), cipher.encrypt(k), k.substring(k.length() - 4), CurrentUser.name());
        audit.record("NACTVET_UPLOAD_KEY_SET", "NactvetUploadKey", TenantContext.require().id(), Map.of("last4", k.substring(k.length() - 4)));
        return status();
    }

    @Transactional
    public KeyStatus clear() {
        int n = jdbc.update("delete from nactvet_upload_keys");
        if (n > 0) audit.record("NACTVET_UPLOAD_KEY_REMOVED", "NactvetUploadKey", TenantContext.require().id(), Map.of());
        return status();
    }

    /** The key itself, for the upload (current tenant), or null when the institution has none. */
    @Transactional(readOnly = true)
    public String current() {
        return jdbc.queryForList("select key_encrypted from nactvet_upload_keys", String.class).stream().findFirst().map(cipher::decrypt).orElse(null);
    }
}
