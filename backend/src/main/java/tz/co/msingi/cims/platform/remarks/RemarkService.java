package tz.co.msingi.cims.platform.remarks;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.security.TokenService;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * b186: built-in remark suggestions, worked out inside CIMS (no outside AI; nothing leaves the server). For a remark, reason or note
 * field it offers, in order: what follows from the record, the remarks staff of the institution used most in that field, and a few
 * common ones. Remarks staff save are remembered (only text that went out with a saved form).
 */
@Service
@RequiredArgsConstructor
public class RemarkService {

    static final int MAX = 6;
    /** A remark used at least this often is offered to others (a one-off remark may be about one person). */
    static final int MIN_USES = 2;
    private static final Pattern FIELD = Pattern.compile("^[a-z0-9][a-z0-9.-]{0,99}$");
    /** Phone, ID and account numbers are not remembered. */
    private static final Pattern LONG_NUMBER = Pattern.compile("\\d{7,}");

    private final JdbcTemplate jdbc;

    public record Suggestion(String text, String source, int uses) {
    }

    public record Used(String field, String text) {
    }

    @Transactional(readOnly = true)
    public List<Suggestion> suggest(String field, Map<String, String> ctx) {
        requireStaff();
        checkField(field);
        Long tenant = TenantContext.requireTenantId();
        Map<String, Suggestion> out = new LinkedHashMap<>();
        Set<String> hidden = jdbc.queryForList("SELECT lower(text) FROM remark_phrases WHERE tenant_id = ? AND field_key = ? AND hidden",
                String.class, tenant, field).stream().collect(Collectors.toSet());
        RemarkTemplates.fromContext(field, ctx).forEach(t -> out.putIfAbsent(key(t), new Suggestion(t, "RECORD", 0)));
        jdbc.query("SELECT text, uses FROM remark_phrases WHERE tenant_id = ? AND field_key = ? AND NOT hidden AND uses >= ? "
                        + "ORDER BY uses DESC, last_used_at DESC LIMIT 15",
                (rs, i) -> new Suggestion(rs.getString(1), "USED", rs.getInt(2)), tenant, field, MIN_USES)
                .forEach(s -> out.putIfAbsent(key(s.text()), s));
        RemarkTemplates.common(field).stream().filter(t -> !hidden.contains(key(t)))
                .forEach(t -> out.putIfAbsent(key(t), new Suggestion(t, "COMMON", 0)));
        // b370: a text box filters them as one types, so it gets more to choose from
        int max = field.startsWith("auto.") ? 15 : MAX;
        return new ArrayList<>(out.values()).subList(0, Math.min(max, out.size()));
    }

    /** Remarks that went out with a saved form: each use counts. */
    @Transactional
    public int used(List<Used> items) {
        requireStaff();
        Long tenant = TenantContext.requireTenantId();
        int n = 0;
        for (Used u : items == null ? List.<Used>of() : items.stream().limit(10).toList()) {
            if (u == null || u.field() == null || !FIELD.matcher(u.field()).matches() || u.text() == null) continue;
            String t = u.text().trim().replaceAll("\\s+", " ");
            // b370: the text boxes' values (auto.*) may be short (a code, a venue); never an e-mail, a link or a long number
            boolean box = u.field().startsWith("auto.");
            if (t.length() < (box ? 2 : 4) || t.length() > (box ? 300 : 500) || LONG_NUMBER.matcher(t).find()) continue;
            if (box && (t.contains("@") || t.matches("(?i).*(https?://|www\\.).*"))) continue;
            n += jdbc.update("INSERT INTO remark_phrases (tenant_id, field_key, text) VALUES (?, ?, ?) "
                    + "ON CONFLICT (tenant_id, field_key, lower(text)) DO UPDATE SET uses = remark_phrases.uses + 1, hidden = FALSE, last_used_at = now()",
                    tenant, u.field(), t);
        }
        return n;
    }

    /** A user removes a suggestion: it is not offered in that field again until someone uses it again. */
    @Transactional
    public void hide(String field, String text) {
        requireStaff();
        checkField(field);
        if (text == null || text.isBlank() || text.length() > 500) throw new BusinessRuleException("INVALID_TEXT", "Say which suggestion to remove.");
        Long tenant = TenantContext.requireTenantId();
        String t = text.trim();
        if (jdbc.update("UPDATE remark_phrases SET hidden = TRUE WHERE tenant_id = ? AND field_key = ? AND lower(text) = lower(?)", tenant, field, t) == 0) {
            jdbc.update("INSERT INTO remark_phrases (tenant_id, field_key, text, uses, hidden) VALUES (?, ?, ?, 0, TRUE)", tenant, field, t);
        }
    }

    private static String key(String t) {
        return t.trim().toLowerCase(Locale.ROOT);
    }

    private static void checkField(String field) {
        if (field == null || !FIELD.matcher(field).matches()) throw new BusinessRuleException("INVALID_FIELD", "Unknown remark field.");
    }

    private static void requireStaff() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken t)
                || !"STAFF".equals(t.getToken().getClaimAsString(TokenService.CLAIM_USER_TYPE))) {
            throw new BusinessRuleException("NOT_ALLOWED", "Remark suggestions are for staff.");
        }
    }
}
