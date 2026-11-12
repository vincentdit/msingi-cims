package tz.co.msingi.cims.registry.portal;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.links.PortalLinks;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Students brought into CIMS (from a file or from NACTVET) have a portal account but no password they know. Registry sends each a
 * personal link by SMS: it opens a page where the student sets their own password, once, within 30 days. No password ever travels by
 * SMS, and a student who has already signed in is never sent one (their password stays theirs). Sending to many students runs in the
 * background; those without a phone, or whose SMS could not go, are listed with the reason.
 */
@Slf4j
@Service
public class PortalAccessService {

    static final int LINK_DAYS = 30;

    private final JdbcTemplate jdbc;
    private final Messaging messaging;
    private final PortalLinks links;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final tz.co.msingi.cims.platform.tenancy.TenantRepository tenants;
    private final TransactionTemplate write, read;
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "portal-links");
        t.setDaemon(true);
        return t;
    });

    public PortalAccessService(JdbcTemplate jdbc, Messaging messaging, PortalLinks links, PasswordEncoder encoder, AuditService audit,
                               tz.co.msingi.cims.platform.tenancy.TenantRepository tenants, PlatformTransactionManager txm) {
        this.tenants = tenants;
        this.jdbc = jdbc;
        this.messaging = messaging;
        this.links = links;
        this.encoder = encoder;
        this.audit = audit;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** Which active students to send to: a programme and year of study (both optional); again = also those sent a link before. */
    public record Scope(Long programmeId, Integer yearOfStudy, boolean again) {
    }

    public record Overview(long active, long signedIn, long notSignedIn, long withoutPhone, long linkSent, long toSend, Send latest) {
    }

    public record Send(Long id, String scope, String status, int students, int done, int sent, int notSent, String message, String startedByName,
                       OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record Line(Long studentId, String registrationNo, String name, String programme, Integer yearOfStudy, String phone, String reason) {
    }

    public record OneSent(String maskedPhone, OffsetDateTime expiresAt) {
    }

    private static final String SCOPE = """
            from students s left join user_accounts u on u.id = s.user_id
            where s.status = 'ACTIVE' and (cast(? as bigint) is null or s.programme_id = cast(? as bigint))
              and (cast(? as int) is null or s.year_of_study = cast(? as int))""";

    private static Object[] scopeArgs(Scope sc) {
        return new Object[]{sc.programmeId(), sc.programmeId(), sc.yearOfStudy(), sc.yearOfStudy()};
    }

    public Overview overview(Scope sc) {
        return read.execute(x -> jdbc.queryForObject("""
                select count(*),
                       count(*) filter (where u.last_login_at is not null),
                       count(*) filter (where u.last_login_at is null),
                       count(*) filter (where u.last_login_at is null and (s.phone is null or s.phone = '')),
                       count(*) filter (where u.last_login_at is null and s.portal_link_sent_at is not null),
                       count(*) filter (where u.last_login_at is null and s.phone is not null and s.phone <> ''
                                          and (cast(? as boolean) or s.portal_link_sent_at is null))
                """ + SCOPE, (rs, i) -> new Overview(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), null),
                prepend(sc.again(), scopeArgs(sc))));
    }

    /** Starts sending links to the students in scope who have never signed in. */
    public Send start(Scope sc) {
        TenantContext.TenantInfo tenant = TenantContext.current().orElseThrow();
        Long userId = CurrentUser.id().orElse(null);
        String by = CurrentUser.name();
        Object[] made = write.execute(x -> {
            jdbc.update("update portal_access_sends set status = 'FAILED', message = 'Stopped when the server restarted', finished_at = now()"
                    + " where status = 'RUNNING' and started_at < now() - interval '3 hours'");
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from portal_access_sends where status = 'RUNNING')", Boolean.class))) {
                throw new BusinessRuleException("SENDING", "Links are already being sent: wait for that to finish or stop it");
            }
            List<Long> ids = jdbc.queryForList("select s.id " + SCOPE + " and u.last_login_at is null and s.phone is not null and s.phone <> '' and (cast(? as boolean) or s.portal_link_sent_at is null)"
                    + " order by s.registration_no", Long.class, append(scopeArgs(sc), sc.again()));
            if (ids.isEmpty()) {
                throw new BusinessRuleException("NOBODY_TO_SEND", sc.again() ? "Every student here with a phone has signed in to the portal already"
                        : "Every student here with a phone has signed in or has been sent a link already: tick Send again to those not signed in yet");
            }
            String scope = describe(sc);
            Long id = jdbc.queryForObject("""
                    insert into portal_access_sends (tenant_id, scope, status, students, started_by_name) values (cims_current_tenant(), ?, 'RUNNING', ?, ?)
                    returning id""", Long.class, scope, ids.size(), by);
            return new Object[]{id, ids};
        });
        Long id = (Long) made[0];
        @SuppressWarnings("unchecked") List<Long> ids = (List<Long>) made[1];
        executor.submit(() -> TenantContext.runAs(tenant, () -> run(id, ids, userId, by)));
        return send(id);
    }

    private void run(Long id, List<Long> ids, Long userId, String by) {
        try {
            for (Long studentId : ids) {
                if (!"RUNNING".equals(read.execute(x -> jdbc.queryForObject("select status from portal_access_sends where id = ?", String.class, id)))) return;
                String why;
                try {
                    why = write.execute(x -> {
                        String w = sendLink(studentId, by);
                        if (w != null) {
                            jdbc.update("insert into portal_access_lines (tenant_id, send_id, student_id, reason) values (cims_current_tenant(), ?, ?, ?)",
                                    id, studentId, w);
                        }
                        jdbc.update("update portal_access_sends set done = done + 1, sent = sent + ?, not_sent = not_sent + ? where id = ?",
                                w == null ? 1 : 0, w == null ? 0 : 1, id);
                        return w;
                    });
                } catch (RuntimeException e) {
                    String m = cut("The SMS could not be sent: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), 300);
                    write.executeWithoutResult(x -> {
                        jdbc.update("insert into portal_access_lines (tenant_id, send_id, student_id, reason) values (cims_current_tenant(), ?, ?, ?)", id, studentId, m);
                        jdbc.update("update portal_access_sends set done = done + 1, not_sent = not_sent + 1 where id = ?", id);
                    });
                    why = m;
                }
                if (why != null) log.debug("portal link not sent to student {}: {}", studentId, why);
            }
            write.executeWithoutResult(x -> {
                jdbc.update("update portal_access_sends set status = 'DONE', finished_at = now() where id = ? and status = 'RUNNING'", id);
                Map<String, Object> c = jdbc.queryForMap("select scope, sent, not_sent from portal_access_sends where id = ?", id);
                audit.recordAs(userId, by, "PORTAL_LINKS_SENT", "PortalAccessSend", id, Map.of("scope", c.get("scope"), "sent", c.get("sent"),
                        "notSent", c.get("not_sent")));
            });
        } catch (RuntimeException e) {
            log.warn("Portal links {} failed: {}", id, e.getMessage());
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            write.executeWithoutResult(x -> jdbc.update("update portal_access_sends set status = 'FAILED', message = ?, finished_at = now() where id = ? and status = 'RUNNING'",
                    cut(m, 1000), id));
        }
    }

    /**
     * Sends one student their link (in the caller's transaction, tenant set); null when sent, or why not. Gives the student a portal account
     * if they have none, and their phone to the account when no other account has it (so they can reset a forgotten password).
     */
    String sendLink(Long studentId, String by) {
        Map<String, Object> s = jdbc.queryForList("""
                select s.id, s.user_id, s.registration_no, s.phone, s.email, s.status, trim(concat_ws(' ', s.first_name, s.middle_name, s.surname)) as name,
                       u.last_login_at, u.phone as account_phone
                from students s left join user_accounts u on u.id = s.user_id where s.id = ?""", studentId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Student", studentId));
        if (!"ACTIVE".equals(s.get("status"))) return "Not an active student";
        if (s.get("last_login_at") != null) return "Has signed in to the portal already";
        String phone = (String) s.get("phone");
        if (phone == null || phone.isBlank()) return "No phone number";
        Long user = s.get("user_id") == null ? null : ((Number) s.get("user_id")).longValue();
        String regNo = (String) s.get("registration_no");
        boolean phoneFree = count("select count(*) from user_accounts where phone = ?", phone) == 0;
        if (user == null) {
            if (count("select count(*) from user_accounts where lower(username) = lower(?)", regNo) > 0) {
                return "Another account uses the registration number " + regNo + " as its username";
            }
            user = jdbc.queryForObject("""
                    insert into user_accounts (tenant_id, username, phone, full_name, password_hash, user_type, status)
                    values (cims_current_tenant(), ?, ?, ?, ?, 'APPLICANT', 'ACTIVE') returning id""", Long.class,
                    regNo, phoneFree ? phone : null, s.get("name"), encoder.encode(secret()));
            jdbc.update("insert into user_roles (user_id, role) values (?, 'STUDENT')", user);
            jdbc.update("update students set user_id = ? where id = ?", user, studentId);
        } else if (s.get("account_phone") == null && phoneFree) {
            jdbc.update("update user_accounts set phone = ? where id = ?", phone, user);
        }
        jdbc.update("update portal_access_links set revoked_at = now() where student_id = ? and used_at is null and revoked_at is null", studentId);
        PortalLinks.Token t = links.newToken();
        OffsetDateTime expires = OffsetDateTime.now().plusDays(LINK_DAYS);
        jdbc.update("""
                insert into portal_access_links (tenant_id, student_id, user_id, token_hash, sent_to_phone, expires_at, created_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?)""", studentId, user, t.hash(), phone, expires, by);
        jdbc.update("update students set portal_link_sent_at = now() where id = ?", studentId);
        messaging.eventWithLink("STUDENT_PORTAL_LINK", phone, Map.of("registrationNo", regNo, "link", links.url("/student/welcome/" + t.token())), "link");
        return null;
    }

    public record StudentAccess(boolean hasAccount, OffsetDateTime lastSignIn, OffsetDateTime linkSentAt, OffsetDateTime linkUsedAt,
                                OffsetDateTime linkExpiresAt, String phone) {
    }

    /** One student's sign-in to the portal, for the student's page. */
    public StudentAccess access(Long studentId) {
        return read.execute(x -> jdbc.query("""
                select s.user_id, u.last_login_at, s.portal_link_sent_at, l.used_at, l.expires_at, s.phone
                from students s left join user_accounts u on u.id = s.user_id
                left join lateral (select used_at, expires_at from portal_access_links where student_id = s.id order by id desc limit 1) l on true
                where s.id = ?""", rs -> {
            if (!rs.next()) throw new NotFoundException("Student", studentId);
            return new StudentAccess(rs.getObject(1) != null, rs.getObject(2, OffsetDateTime.class), rs.getObject(3, OffsetDateTime.class),
                    rs.getObject(4, OffsetDateTime.class), rs.getObject(5, OffsetDateTime.class), mask(rs.getString(6)));
        }, studentId));
    }

    /** Sends one student their link now (from the student's page). */
    public OneSent sendOne(Long studentId) {
        String by = CurrentUser.name();
        return write.execute(x -> {
            String why = sendLink(studentId, by);
            if (why != null) throw new BusinessRuleException("LINK_NOT_SENT", why);
            audit.record("PORTAL_LINK_SENT", "Student", studentId, Map.of());
            Map<String, Object> l = jdbc.queryForMap("select sent_to_phone, expires_at from portal_access_links where student_id = ? order by id desc limit 1", studentId);
            return new OneSent(mask((String) l.get("sent_to_phone")), ((java.sql.Timestamp) l.get("expires_at")).toInstant().atOffset(java.time.ZoneOffset.UTC));
        });
    }

    public Send stop(Long id) {
        write.executeWithoutResult(x -> jdbc.update("update portal_access_sends set status = 'STOPPED', message = ?, finished_at = now() where id = ? and status = 'RUNNING'",
                "Stopped by " + CurrentUser.name(), id));
        return send(id);
    }

    public Send latest() {
        Long id = read.execute(x -> jdbc.queryForList("select id from portal_access_sends order by started_at desc, id desc limit 1", Long.class)
                .stream().findFirst().orElse(null));
        return id == null ? null : send(id);
    }

    public Send send(Long id) {
        return read.execute(x -> jdbc.query("select * from portal_access_sends where id = ?", rs -> {
            if (!rs.next()) throw new NotFoundException("Sending of portal links", id);
            return new Send(rs.getLong("id"), rs.getString("scope"), rs.getString("status"), rs.getInt("students"), rs.getInt("done"), rs.getInt("sent"),
                    rs.getInt("not_sent"), rs.getString("message"), rs.getString("started_by_name"), rs.getObject("started_at", OffsetDateTime.class),
                    rs.getObject("finished_at", OffsetDateTime.class));
        }, id));
    }

    public List<Line> lines(Long sendId) {
        return read.execute(x -> jdbc.query("""
                select s.id, s.registration_no, trim(concat_ws(' ', s.first_name, s.middle_name, s.surname)), p.code, s.year_of_study, s.phone, l.reason
                from portal_access_lines l join students s on s.id = l.student_id left join programmes p on p.id = s.programme_id
                where l.send_id = ? order by s.registration_no""", (rs, i) -> new Line(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, Integer.class), rs.getString(6), rs.getString(7)), sendId));
    }

    /**
     * Active students in scope without a phone, as a CSV the Registrar fills in and brings back through Data import, kind Student details
     * (registration_no and phone are the columns it reads; the others help find the student).
     */
    public byte[] withoutPhoneCsv(Scope sc) {
        StringBuilder b = new StringBuilder("﻿registration_no,first_name,surname,programme,year_of_study,phone\r\n");
        read.executeWithoutResult(x -> jdbc.query("""
                select s.registration_no, s.first_name, s.surname, p.code, s.year_of_study
                from students s left join user_accounts u on u.id = s.user_id left join programmes p on p.id = s.programme_id
                where s.status = 'ACTIVE' and (s.phone is null or s.phone = '')
                  and (cast(? as bigint) is null or s.programme_id = cast(? as bigint)) and (cast(? as int) is null or s.year_of_study = cast(? as int))
                order by p.code, s.year_of_study, s.registration_no""", rs -> {
            b.append(csv(rs.getString(1))).append(',').append(csv(rs.getString(2))).append(',').append(csv(rs.getString(3))).append(',')
                    .append(csv(rs.getString(4))).append(',').append(rs.getInt(5)).append(",\r\n");
        }, scopeArgs(sc)));
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------------------------------------ the student's side (public link)

    public record LinkView(String institution, String firstName, String registrationNo, boolean valid, String problem) {
    }

    public LinkView open(String token) {
        Map<String, Object> l = link(token);
        String problem = problem(l);
        return new LinkView(institution(), (String) l.get("first_name"),
                (String) l.get("registration_no"), problem == null, problem);
    }

    /** Sets the student's password from the link: once, before it expires. */
    public LinkView setPassword(String token, String password) {
        return write.execute(x -> {
            Map<String, Object> l = link(token);
            String problem = problem(l);
            if (problem != null) throw new BusinessRuleException("LINK_NOT_VALID", problem);
            long user = ((Number) l.get("user_id")).longValue();
            jdbc.update("""
                    update user_accounts set password_hash = ?, must_change_password = false, failed_logins = 0, locked_until = null,
                      status = case when status in ('LOCKED', 'PENDING_VERIFICATION') then 'ACTIVE' else status end where id = ?""",
                    encoder.encode(password), user);
            jdbc.update("update portal_access_links set used_at = now() where id = ?", l.get("id"));
            audit.recordAs(user, (String) l.get("name"), "PORTAL_PASSWORD_SET", "Student", ((Number) l.get("student_id")).longValue(), Map.of());
            return new LinkView(institution(), (String) l.get("first_name"),
                    (String) l.get("registration_no"), false, "Your password is set. Sign in with your registration number and your new password.");
        });
    }

    private Map<String, Object> link(String token) {
        if (token == null || token.length() < 20 || token.length() > 64) throw new NotFoundException("This link is not valid");
        List<Map<String, Object>> r = read.execute(x -> jdbc.queryForList("""
                select l.id, l.student_id, l.user_id, l.expires_at, l.used_at, l.revoked_at, s.first_name, s.registration_no, s.status,
                       trim(concat_ws(' ', s.first_name, s.middle_name, s.surname)) as name
                from portal_access_links l join students s on s.id = l.student_id where l.token_hash = ?""", PortalLinks.hash(token)));
        if (r.isEmpty()) throw new NotFoundException("This link is not valid");
        return r.get(0);
    }

    private static String problem(Map<String, Object> l) {
        if (l.get("used_at") != null) return "This link has been used. Sign in with your registration number and your password, or ask Registry for a new link.";
        if (l.get("revoked_at") != null) return "A newer link has been sent to you. Use the latest SMS.";
        if (((java.sql.Timestamp) l.get("expires_at")).toInstant().isBefore(java.time.Instant.now())) return "This link has expired. Ask Registry for a new one.";
        if (!"ACTIVE".equals(l.get("status"))) return "Your studies are not active. Contact Registry.";
        return null;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private String describe(Scope sc) {
        List<String> parts = new ArrayList<>();
        if (sc.programmeId() != null) {
            parts.add(read.execute(x -> jdbc.queryForList("select code from programmes where id = ?", String.class, sc.programmeId())).stream().findFirst().orElse("Programme"));
        } else parts.add("All programmes");
        if (sc.yearOfStudy() != null) parts.add("year " + sc.yearOfStudy());
        parts.add(sc.again() ? "not signed in yet" : "not sent before");
        return String.join(", ", parts);
    }

    private String institution() {
        return TenantContext.current().flatMap(t -> tenants.findById(t.id())).map(t -> t.getName()).orElse("");
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private String secret() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return Base64.getUrlEncoder().encodeToString(b);
    }

    static String mask(String phone) {
        return phone == null || phone.length() < 6 ? phone : phone.substring(0, 4) + "•••" + phone.substring(phone.length() - 3);
    }

    private static String csv(String v) {
        if (v == null) return "";
        return v.matches(".*[\",\\r\\n].*") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    private static String cut(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n);
    }

    private static Object[] prepend(Object first, Object[] rest) {
        Object[] o = new Object[rest.length + 1];
        o[0] = first;
        System.arraycopy(rest, 0, o, 1, rest.length);
        return o;
    }

    private static Object[] append(Object[] rest, Object last) {
        Object[] o = java.util.Arrays.copyOf(rest, rest.length + 1);
        o[rest.length] = last;
        return o;
    }
}
