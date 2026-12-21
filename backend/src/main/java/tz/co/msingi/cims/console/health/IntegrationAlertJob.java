package tz.co.msingi.cims.console.health;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.integration.log.IntegrationLogQuery;
import tz.co.msingi.cims.integration.log.IntegrationLogQuery.SystemHealth;
import tz.co.msingi.cims.notification.email.EmailGateway;
import tz.co.msingi.cims.notification.email.EmailProperties;
import tz.co.msingi.cims.platform.jobs.JobLock;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Review R-9 (b407): every morning, the outside systems (NACTVET, NECTA, the banks, SMS, ...) that failed more than a tenth of their
 * calls in the last 24 hours, or whose latest calls all failed, are emailed to Msingi's operations address with the colleges
 * affected and the last error. In December NACTVET verification failed 26 of 54 calls and the catalogue went unread for a week
 * before anyone noticed; the console's bell showed it, but only to someone who looked. Nothing is sent on a day without failures.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IntegrationAlertJob {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH).withZone(ZoneId.of("Africa/Dar_es_Salaam"));

    private final JobLock jobLock;
    private final JdbcTemplate jdbc;
    private final IntegrationLogQuery integrations;
    private final OpsAlertRecipients recipients;
    private final EmailGateway gateway;
    private final EmailProperties emailProps;
    private final org.springframework.transaction.PlatformTransactionManager txm;

    public record Failing(SystemHealth health, List<String> colleges) {
    }

    /** b437 (review N-14): the colleges' e-mail of the last 24 hours, reported when over a tenth failed. */
    public record Email(long sent, long failed, List<String> colleges, String lastError) {
        boolean failing() {
            return failed > 0 && failed * 10 > sent + failed;
        }
    }

    public record Report(List<Failing> failing, int sentTo, Email email) {
    }

    @Scheduled(cron = "${cims.alerts.integration-cron:0 20 7 * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("integration-alert", Duration.ofMinutes(10), Duration.ofMinutes(1), this::runNow);
    }

    public Report runNow() {
        List<Failing> failing = failing();
        Email email = email();
        boolean mail = email.failing();
        if (failing.isEmpty() && !mail) return new Report(failing, 0, email);
        int sent = 0;
        List<String> names = new ArrayList<>(failing.stream().map(f -> f.health().label()).toList());
        if (mail) names.add("e-mail");
        int n = names.size();
        String subject = "CIMS: " + n + " outside system" + (n == 1 ? "" : "s") + " failing - " + String.join(", ", names);
        String body = body(failing, mail ? email : null);
        for (OpsAlertRecipients.Recipient r : recipients.all()) {
            try {
                gateway.send(new EmailGateway.Outgoing(emailProps.from(), "CIMS", r.email(), r.name(), cut(subject, 180), body,
                        null, null, null, "integration-alert-" + System.currentTimeMillis(), null));
                sent++;
            } catch (RuntimeException e) {
                log.warn("Integration alert to {} not sent: {}", r.email(), e.getMessage());
            }
        }
        log.warn("Outside systems failing in the last 24 hours: {} (alert sent to {})", failing.stream().map(f -> f.health().system()).toList(), sent);
        return new Report(failing, sent, email);
    }

    List<Failing> failing() {
        List<Failing> out = new ArrayList<>();
        for (SystemHealth h : integrations.health(null, 24)) {
            if (!"DOWN".equals(h.status()) && !"DEGRADED".equals(h.status())) continue;
            List<String> colleges = new ArrayList<>();
            jdbc.query("""
                    select coalesce(t.code, 'Msingi') as who, count(*) as calls, count(*) filter (where c.outcome = 'FAILURE') as failures
                    from integration_calls c left join tenants t on t.id = c.tenant_id
                    where c.system = ? and c.occurred_at >= now() - interval '24 hours'
                    group by 1 having count(*) filter (where c.outcome = 'FAILURE') > 0 order by 3 desc, 1""",
                    rs -> { colleges.add(rs.getString("who") + " " + rs.getLong("failures") + " of " + rs.getLong("calls")); }, h.system());
            out.add(new Failing(h, colleges));
        }
        return out;
    }

    /**
     * b437 (review N-14): the colleges' e-mail, read college by college (e-mail is row-level secured): sent and failed in the last
     * 24 hours, the colleges with failures and the latest error.
     */
    Email email() {
        List<Map<String, Object>> tenants = jdbc.queryForList("select id, code from tenants where status = 'ACTIVE' order by code");
        long sent = 0, failed = 0;
        List<String> colleges = new ArrayList<>();
        String lastError = null;
        java.time.OffsetDateTime lastAt = null;
        var read = new org.springframework.transaction.support.DefaultTransactionDefinition();
        read.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.setReadOnly(true);
        for (Map<String, Object> t : tenants) {
            Long id = ((Number) t.get("id")).longValue();
            try {
                Map<String, Object> r = tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(
                        new tz.co.msingi.cims.platform.tenancy.TenantContext.TenantInfo(id, (String) t.get("code")),
                        () -> new org.springframework.transaction.support.TransactionTemplate(txm, read).execute(x -> jdbc.queryForMap("""
                                select count(*) filter (where status = 'SENT' and sent_at >= now() - interval '24 hours') as sent,
                                       count(*) filter (where status = 'FAILED' and updated_at >= now() - interval '24 hours') as failed,
                                       (select error from email_messages where status = 'FAILED' and updated_at >= now() - interval '24 hours'
                                        order by updated_at desc limit 1) as error,
                                       (select max(updated_at) from email_messages where status = 'FAILED' and updated_at >= now() - interval '24 hours') as at
                                from email_messages where queued_at >= now() - interval '48 hours'""")));
                if (r == null) continue;
                long s = ((Number) r.get("sent")).longValue(), f = ((Number) r.get("failed")).longValue();
                sent += s;
                failed += f;
                if (f > 0) {
                    colleges.add(t.get("code") + " " + f + " of " + (s + f));
                    Object v = r.get("at");
                    java.time.OffsetDateTime at = v instanceof java.time.OffsetDateTime o ? o
                            : v instanceof java.sql.Timestamp ts ? ts.toInstant().atOffset(java.time.ZoneOffset.UTC) : null;
                    if (at != null && (lastAt == null || at.isAfter(lastAt))) {
                        lastAt = at;
                        lastError = (String) r.get("error");
                    }
                }
            } catch (RuntimeException e) {
                log.warn("E-mail of institution {} not read for the morning alert: {}", t.get("code"), e.getMessage());
            }
        }
        return new Email(sent, failed, colleges, lastError);
    }

    static String body(List<Failing> failing) {
        return body(failing, null);
    }

    static String body(List<Failing> failing, Email email) {
        StringBuilder b = new StringBuilder("These outside systems failed in the last 24 hours:\n\n");
        if (email != null) {
            long all = email.sent() + email.failed();
            b.append("- E-mail from the colleges: ").append(email.failed()).append(" of ").append(all).append(" failed (")
                    .append(Math.round(email.failed() * 100.0 / all)).append("%).\n");
            if (!email.colleges().isEmpty()) b.append("  By college: ").append(String.join("; ", email.colleges())).append(".\n");
            if (email.lastError() != null && !email.lastError().isBlank()) {
                b.append("  Last error: ").append(cut(email.lastError().replaceAll("\\s+", " "), 300)).append("\n");
            }
            b.append("  Each college's failed e-mails are under Messages > Email; check the sending mailbox and its domain's SPF and DKIM.\n\n");
        }
        for (Failing f : failing) {
            SystemHealth h = f.health();
            b.append("- ").append(h.label()).append(": ").append(h.failures()).append(" of ").append(h.calls()).append(" calls failed")
                    .append(h.failureRate() == null ? "" : " (" + h.failureRate() + "%)")
                    .append("DOWN".equals(h.status()) ? ", and the latest calls all failed" : "").append(".\n");
            if (!f.colleges().isEmpty()) b.append("  By college: ").append(String.join("; ", f.colleges())).append(".\n");
            b.append("  Last success: ").append(h.lastSuccessAt() == null ? "none in 24 hours" : WHEN.format(h.lastSuccessAt()))
                    .append("; last failure: ").append(h.lastFailureAt() == null ? "-" : WHEN.format(h.lastFailureAt())).append(".\n");
            if (h.lastError() != null && !h.lastError().isBlank()) b.append("  Last error: ").append(cut(h.lastError().replaceAll("\\s+", " "), 300)).append("\n");
            b.append("\n");
        }
        b.append("The calls are in the Msingi console under Integrations. This check runs every morning and writes only when something failed.\n\n— CIMS");
        return b.toString();
    }

    private static String cut(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }
}
