package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.notification.email.EmailMessage;
import tz.co.msingi.cims.notification.email.EmailService;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.Duration;
import java.time.LocalDate;
import java.util.*;

/**
 * Reminders before what NACTVET's standards require runs out (b133): trainer licences (to HR and the QA office, and an SMS to the
 * trainer), MoUs with placement organisations (to the IPT coordinator and the QA office) and external examiners' terms (to the QA
 * and examinations offices); since b134 also governance documents due for review, Board members' terms, asset insurance and
 * maintenance (to the stores office) and overdue internal-audit actions. Each expiry is reminded once when it comes within its warning period, and once more when it has passed;
 * the offices get one email a day listing everything new.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StandardsReminders {

    static final int MOU_DAYS = 90, EXAMINER_DAYS = 90, DOCUMENT_DAYS = 60, BOARD_DAYS = 90, INSURANCE_DAYS = 30, MAINTENANCE_DAYS = 7;

    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final JdbcTemplate jdbc;
    private final StandardsService standards;
    private final EmailService email;
    private final Messaging messaging;

    @Scheduled(cron = "${cims.standards.reminder-cron:0 20 8 * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("standards-reminders", Duration.ofHours(1), Duration.ofMinutes(5), this::runNow);
    }

    public void runNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                TenantContext.runAs(t.toInfo(), this::daily);
            } catch (RuntimeException e) {
                log.error("Standards reminders failed for institution {}", t.getCode(), e);
            }
        }
    }

    /** What is due, by office: role → lines. */
    public record Due(String subject, LocalDate on, String line, Set<String> roles, String phone, Map<String, Object> sms) {
    }

    @Transactional
    public int daily() {
        LocalDate today = LocalDate.now();
        var st = standards.settings();
        List<Due> due = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, trim(coalesce(title || ' ', '') || full_name) as name, nactvet_licence_no as licence, licence_expires_on as due, phone
                from staff_members where status = 'ACTIVE' and category = 'ACADEMIC' and licence_expires_on is not null and licence_expires_on <= ?""",
                today.plusDays(st.licenceAlertDays()))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            boolean past = on.isBefore(today);
            due.add(new Due((past ? "LICENCE-PAST:" : "LICENCE:") + r.get("id"), on,
                    r.get("name") + ": NACTVET trainer licence " + r.get("licence") + (past ? " expired on " : " expires on ") + on,
                    Set.of("HR_OFFICER", "QUALITY_ASSURANCE_OFFICER"), (String) r.get("phone"),
                    Map.of("name", r.get("name"), "licence", String.valueOf(r.get("licence")), "date", on.toString())));
        }
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, name, mou_expires_on as due from placement_organisations where active and mou_expires_on is not null and mou_expires_on <= ?""",
                today.plusDays(MOU_DAYS))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            boolean past = on.isBefore(today);
            due.add(new Due((past ? "MOU-PAST:" : "MOU:") + r.get("id"), on, r.get("name") + ": MoU" + (past ? " expired on " : " expires on ") + on,
                    Set.of("IPT_COORDINATOR", "QUALITY_ASSURANCE_OFFICER"), null, null));
        }
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, full_name, institution, term_no, term_ends_on as due from external_examiners where active and term_ends_on <= ?""",
                today.plusDays(EXAMINER_DAYS))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            boolean past = on.isBefore(today);
            int term = ((Number) r.get("term_no")).intValue();
            due.add(new Due((past ? "EXAMINER-PAST:" : "EXAMINER:") + r.get("id"), on, r.get("full_name") + " (" + r.get("institution") + "): external examiner's term "
                    + term + (past ? " ended on " : " ends on ") + on + (term >= st.examinerMaxTerms() ? "; a new examiner is needed" : "; renew or appoint"),
                    Set.of("QUALITY_ASSURANCE_OFFICER", "EXAMINATIONS_OFFICER"), null, null));
        }
        // b134: approved documents due for review, Board terms, asset insurance and maintenance, overdue audit actions
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, title, kind, review_due_on as due from governance_documents d where review_due_on is not null and review_due_on <= ?
                  and not exists (select 1 from governance_documents n where n.kind = d.kind and n.kind <> 'OTHER' and n.approved_on > d.approved_on)""",
                today.plusDays(DOCUMENT_DAYS))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            boolean past = on.isBefore(today);
            due.add(new Due((past ? "DOC-PAST:" : "DOC:") + r.get("id"), on, r.get("title") + (past ? ": review was due on " : ": review due on ") + on,
                    Set.of("QUALITY_ASSURANCE_OFFICER", "INSTITUTION_ADMIN"), null, null));
        }
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, full_name, term_no, term_ends_on as due from board_members where active and term_ends_on <= ?""", today.plusDays(BOARD_DAYS))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            boolean past = on.isBefore(today);
            int term = ((Number) r.get("term_no")).intValue();
            due.add(new Due((past ? "BOARD-PAST:" : "BOARD:") + r.get("id"), on, r.get("full_name") + ": Board term " + term + (past ? " ended on " : " ends on ") + on
                    + (term >= standards.thresholds().boardMaxTerms() ? "; a new member is needed" : "; renew or appoint"), Set.of("INSTITUTION_ADMIN"), null, null));
        }
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, tag_no, name, insurance_expires_on as due from assets where status <> 'DISPOSED' and insured and insurance_expires_on <= ?""",
                today.plusDays(INSURANCE_DAYS))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            boolean past = on.isBefore(today);
            due.add(new Due((past ? "INSURE-PAST:" : "INSURE:") + r.get("id"), on, r.get("tag_no") + " " + r.get("name") + (past ? ": insurance expired on " : ": insurance expires on ") + on,
                    Set.of("STORES_OFFICER"), null, null));
        }
        for (Map<String, Object> r : jdbc.queryForList("""
                select id, tag_no, name, next_maintenance_on as due from assets where status <> 'DISPOSED' and next_maintenance_on <= ?""",
                today.plusDays(MAINTENANCE_DAYS))) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            due.add(new Due("MAINT:" + r.get("id"), on, r.get("tag_no") + " " + r.get("name") + ": maintenance due on " + on, Set.of("STORES_OFFICER"), null, null));
        }
        for (Map<String, Object> r : jdbc.queryForList("""
                select a.id, a.action, a.responsible, a.due_on as due from qa_audit_actions a where a.status = 'OPEN' and a.due_on < ?""", today)) {
            LocalDate on = ((java.sql.Date) r.get("due")).toLocalDate();
            due.add(new Due("QA-ACTION:" + r.get("id"), on, "Audit action overdue since " + on + ": " + r.get("action")
                    + (r.get("responsible") == null ? "" : " (" + r.get("responsible") + ")"), Set.of("QUALITY_ASSURANCE_OFFICER"), null, null));
        }
        // only what has not been reminded for that date yet
        List<Due> fresh = due.stream().filter(d -> jdbc.update("""
                insert into standards_reminders (tenant_id, subject, due_on) values (?, ?, ?) on conflict do nothing""",
                TenantContext.require().id(), d.subject(), d.on()) == 1).toList();
        if (fresh.isEmpty()) return 0;
        Map<String, List<String>> byRole = new TreeMap<>();
        for (Due d : fresh) d.roles().forEach(r -> byRole.computeIfAbsent(r, k -> new ArrayList<>()).add(d.line()));
        Map<String, String> names = new HashMap<>();
        Map<String, List<String>> byEmail = new LinkedHashMap<>();
        byRole.forEach((role, lines) -> recipients(role).forEach(p -> {
            names.put(p[0], p[1]);
            List<String> l = byEmail.computeIfAbsent(p[0], k -> new ArrayList<>());
            lines.forEach(x -> { if (!l.contains(x)) l.add(x); });
        }));
        byEmail.forEach((to, lines) -> email.queue(to, names.get(to), EmailMessage.Kind.EVENT, "STANDARDS_REMINDER",
                "NACTVET standards: " + lines.size() + " to see to", "These need seeing to, to stay within NACTVET's standards:\n\n- "
                        + String.join("\n- ", lines) + "\n\nSee Teaching › NACTVET standards in CIMS.\n\n— CIMS (please do not reply to this email)", null));
        for (Due d : fresh) {
            if (d.phone() != null && d.subject().startsWith("LICENCE:")) messaging.event("TRAINER_LICENCE_EXPIRING", d.phone(), d.sms());
        }
        log.info("Standards reminders: {} new, {} email(s)", fresh.size(), byEmail.size());
        return fresh.size();
    }

    /** Active staff with the role, or the administrators when nobody holds it: email, name. */
    private List<String[]> recipients(String role) {
        List<String[]> r = byRole(role);
        return r.isEmpty() ? byRole("INSTITUTION_ADMIN") : r;
    }

    private List<String[]> byRole(String role) {
        return jdbc.query("""
                select distinct u.email, u.full_name from user_accounts u join user_roles r on r.user_id = u.id
                where r.role = ? and u.user_type = 'STAFF' and u.status = 'ACTIVE' and u.email is not null""",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, role);
    }
}
