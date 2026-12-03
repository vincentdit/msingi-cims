package tz.co.msingi.cims.suggestions;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.TokenService;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * b155: suggestions for improvement. Staff, students and families send them to the college's management (answered by the
 * Principal or the administrator on the Executive page); the college's executives send them to Msingi Technologies (answered in
 * the platform console). A sender who asks not to be named is shown to management as "Not named"; the sender always sees their
 * own suggestions and the answers.
 */
@Service
@RequiredArgsConstructor
public class SuggestionService {

    public static final Set<String> TO_MANAGEMENT = Set.of("ACADEMIC", "FACILITIES", "SERVICES", "FEES", "WELFARE", "ICT", "GOVERNANCE", "OTHER");
    public static final Set<String> TO_MSINGI = Set.of("SYSTEM", "FEATURE", "TRAINING", "SUPPORT", "OTHER");
    static final Set<String> STATUSES = Set.of("NEW", "IN_REVIEW", "ANSWERED", "CLOSED");
    static final int PER_DAY = 10;
    private static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record Suggestion(Long id, String refNo, String audience, String fromKind, String fromName, boolean anonymous, String category,
                             String subject, String body, String status, String response, String respondedByName, OffsetDateTime respondedAt,
                             OffsetDateTime createdAt, String institutionCode, String institutionName) {
    }

    public record NewSuggestion(String category, String subject, String body, Boolean anonymous) {
    }

    public record Answer(String status, String response) {
    }

    public record Inbox(List<Suggestion> rows, Map<String, Long> counts) {
    }

    // ------------------------------------------------------------------ sending

    /** A staff member or student sends a suggestion to the college's management. */
    @Transactional
    public Suggestion toManagement(NewSuggestion s) {
        String kind = userType();
        if (!"STAFF".equals(kind) && !"STUDENT".equals(kind)) throw new BusinessRuleException("NOT_ALLOWED", "Sign in as staff or a student to send a suggestion.");
        return create("MANAGEMENT", kind, CurrentUser.requireId(), null, CurrentUser.name(), s);
    }

    /** A parent, guardian or sponsor (family portal) sends a suggestion to the college's management. */
    @Transactional
    public Suggestion fromFamily(NewSuggestion s) {
        return create("MANAGEMENT", "FAMILY", null, familyPhone(), CurrentUser.name(), s);
    }

    /** The college's executives send a suggestion to Msingi Technologies. */
    @Transactional
    public Suggestion toMsingi(NewSuggestion s) {
        return create("MSINGI", "STAFF", CurrentUser.requireId(), null, CurrentUser.name(), new NewSuggestion(s.category(), s.subject(), s.body(), false));
    }

    private Suggestion create(String audience, String kind, Long userId, String phone, String name, NewSuggestion s) {
        String category = s.category() == null ? "" : s.category().trim().toUpperCase(java.util.Locale.ROOT);
        if (!("MSINGI".equals(audience) ? TO_MSINGI : TO_MANAGEMENT).contains(category)) {
            throw new BusinessRuleException("INVALID_CATEGORY", "Choose what the suggestion is about.");
        }
        String subject = clean(s.subject());
        String body = s.body() == null ? "" : s.body().trim();
        if (subject.length() < 3 || subject.length() > 200) throw new BusinessRuleException("SUBJECT_REQUIRED", "Write a short subject (3 to 200 characters).");
        if (body.length() < 10 || body.length() > 4000) throw new BusinessRuleException("BODY_REQUIRED", "Write the suggestion (10 to 4,000 characters).");
        Long today = jdbc.queryForObject("""
                select count(*) from suggestions where tenant_id = cims_current_tenant() and created_at > now() - interval '1 day'
                  and (from_user_id = ? or (from_user_id is null and from_phone = ?))""", Long.class, userId, phone);
        if (today != null && today >= PER_DAY) {
            throw new BusinessRuleException("TOO_MANY", "You have sent " + PER_DAY + " suggestions today. Please send more tomorrow.");
        }
        long seq = jdbc.queryForObject("select nextval('suggestion_seq')", Long.class);
        String ref = ("MSINGI".equals(audience) ? "SM-" : "SG-") + Year.now(TZ).getValue() + "-" + String.format("%05d", seq);
        Long id = jdbc.queryForObject("""
                insert into suggestions (tenant_id, ref_no, audience, from_kind, from_user_id, from_phone, from_name, anonymous, category, subject, body)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                ref, audience, kind, userId, phone, name == null || name.isBlank() ? "Family" : name, Boolean.TRUE.equals(s.anonymous()),
                category, subject, body);
        // a sender who asked not to be named is not named in the audit trail either
        if (Boolean.TRUE.equals(s.anonymous())) audit.recordAs(null, "Not named", "SUGGESTION_SENT", "Suggestion", id, Map.of("refNo", ref, "audience", audience, "category", category));
        else audit.record("SUGGESTION_SENT", "Suggestion", id, Map.of("refNo", ref, "audience", audience, "category", category));
        return one(id, true);
    }

    /** The signed-in person's own suggestions (to management, and for executives also to Msingi), newest first. */
    @Transactional(readOnly = true)
    public List<Suggestion> mine() {
        return jdbc.query(SELECT + " where s.tenant_id = cims_current_tenant() and s.from_user_id = ? order by s.created_at desc", mapper(true),
                CurrentUser.requireId());
    }

    /** The college's suggestions to Msingi, from all its executives, newest first. */
    @Transactional(readOnly = true)
    public List<Suggestion> sentToMsingi() {
        return jdbc.query(SELECT + " where s.tenant_id = cims_current_tenant() and s.audience = 'MSINGI' order by s.created_at desc limit 200", mapper(true));
    }

    @Transactional(readOnly = true)
    public List<Suggestion> familyMine() {
        return jdbc.query(SELECT + " where s.tenant_id = cims_current_tenant() and s.from_kind = 'FAMILY' and s.from_phone = ? order by s.created_at desc",
                mapper(true), familyPhone());
    }

    // ------------------------------------------------------------------ management

    @Transactional(readOnly = true)
    public Inbox inbox(String status) {
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        List<Suggestion> rows = jdbc.query(SELECT + " where s.tenant_id = cims_current_tenant() and s.audience = 'MANAGEMENT'"
                + (st == null ? "" : " and s.status = ?") + " order by case s.status when 'NEW' then 0 when 'IN_REVIEW' then 1 else 2 end, s.created_at desc limit 500",
                mapper(false), st == null ? new Object[0] : new Object[]{st});
        return new Inbox(rows, counts("s.tenant_id = cims_current_tenant() and s.audience = 'MANAGEMENT'"));
    }

    /** How many suggestions to management wait for an answer (new or being reviewed): the executive's Needs attention. */
    @Transactional(readOnly = true)
    public long waiting() {
        Long n = jdbc.queryForObject("select count(*) from suggestions where tenant_id = cims_current_tenant() and audience = 'MANAGEMENT' "
                + "and status in ('NEW', 'IN_REVIEW')", Long.class);
        return n == null ? 0 : n;
    }

    @Transactional
    public Suggestion answer(Long id, Answer a) {
        Suggestion s = one(id, false);
        if (!"MANAGEMENT".equals(s.audience())) throw new NotFoundException("Suggestion", id);
        update(id, a, "SUGGESTION_ANSWERED");
        return one(id, false);
    }

    // ------------------------------------------------------------------ Msingi (platform console, no institution)

    @Transactional(readOnly = true)
    public Inbox msingiInbox(String status) {
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        List<Suggestion> rows = jdbc.query(SELECT + " where s.audience = 'MSINGI'" + (st == null ? "" : " and s.status = ?")
                        + " order by case s.status when 'NEW' then 0 when 'IN_REVIEW' then 1 else 2 end, s.created_at desc limit 500",
                mapper(true), st == null ? new Object[0] : new Object[]{st});
        return new Inbox(rows, counts("s.audience = 'MSINGI'"));
    }

    @Transactional
    public Suggestion msingiAnswer(Long id, Answer a) {
        List<Suggestion> found = jdbc.query(SELECT + " where s.id = ? and s.audience = 'MSINGI'", mapper(true), id);
        if (found.isEmpty()) throw new NotFoundException("Suggestion", id);
        String status = status(a);
        String response = response(a);
        jdbc.update("""
                update suggestions set status = ?, response = coalesce(?, response), responded_by_name = case when ? is null then responded_by_name else ? end,
                  responded_at = case when ? is null then responded_at else now() end, updated_at = now() where id = ?""",
                status, response, response, "Msingi Technologies (" + CurrentUser.platformName() + ")", response, id);
        return jdbc.query(SELECT + " where s.id = ?", mapper(true), id).get(0);
    }

    // ------------------------------------------------------------------ helpers

    private void update(Long id, Answer a, String action) {
        String status = status(a);
        String response = response(a);
        jdbc.update("""
                update suggestions set status = ?, response = coalesce(?, response), responded_by_name = case when ? is null then responded_by_name else ? end,
                  responded_at = case when ? is null then responded_at else now() end, updated_at = now() where id = ?""",
                status, response, response, CurrentUser.name(), response, id);
        audit.record(action, "Suggestion", id, Map.of("status", status));
    }

    private static String status(Answer a) {
        String st = a.status() == null ? "" : a.status().trim().toUpperCase(java.util.Locale.ROOT);
        if (!STATUSES.contains(st)) throw new BusinessRuleException("INVALID_STATUS", "Choose the status.");
        if ("ANSWERED".equals(st) && (a.response() == null || a.response().isBlank())) {
            throw new BusinessRuleException("ANSWER_REQUIRED", "Write the answer the sender will read.");
        }
        return st;
    }

    private static String response(Answer a) {
        if (a.response() == null || a.response().isBlank()) return null;
        String r = a.response().trim();
        if (r.length() > 4000) throw new BusinessRuleException("ANSWER_TOO_LONG", "The answer is at most 4,000 characters.");
        return r;
    }

    private Map<String, Long> counts(String where) {
        Map<String, Long> c = new LinkedHashMap<>();
        for (String s : List.of("NEW", "IN_REVIEW", "ANSWERED", "CLOSED")) c.put(s, 0L);
        jdbc.query("select s.status, count(*) from suggestions s where " + where + " group by s.status",
                rs -> { c.put(rs.getString(1), rs.getLong(2)); });
        return c;
    }

    private Suggestion one(Long id, boolean showName) {
        return jdbc.query(SELECT + " where s.id = ? and s.tenant_id = cims_current_tenant()", mapper(showName), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Suggestion", id));
    }

    private static final String SELECT = """
            select s.id, s.ref_no, s.audience, s.from_kind, s.from_name, s.anonymous, s.category, s.subject, s.body, s.status, s.response,
              s.responded_by_name, s.responded_at, s.created_at, t.code, t.name
            from suggestions s join tenants t on t.id = s.tenant_id""";

    /** Management sees "Not named" for a sender who asked; the sender and Msingi (executives only) see the name. */
    private static RowMapper<Suggestion> mapper(boolean showName) {
        return (rs, i) -> {
            boolean anonymous = rs.getBoolean(6);
            return new Suggestion(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    anonymous && !showName ? "Not named" : rs.getString(5), anonymous, rs.getString(7), rs.getString(8), rs.getString(9),
                    rs.getString(10), rs.getString(11), rs.getString(12), rs.getObject(13, OffsetDateTime.class), rs.getObject(14, OffsetDateTime.class),
                    rs.getString(15), rs.getString(16));
        };
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }

    private static String userType() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken t) {
            return t.getToken().getClaimAsString(TokenService.CLAIM_USER_TYPE);
        }
        return null;
    }

    private static String familyPhone() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken t
                && TokenService.TYPE_FAMILY.equals(t.getToken().getClaimAsString(TokenService.CLAIM_USER_TYPE))) {
            return t.getToken().getClaimAsString(TokenService.CLAIM_PHONE);
        }
        throw new BusinessRuleException("NOT_FAMILY", "Sign in to the family portal first.");
    }
}
