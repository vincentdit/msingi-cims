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

    public record Failing(SystemHealth health, List<String> colleges) {
    }

    public record Report(List<Failing> failing, int sentTo) {
    }

    @Scheduled(cron = "${cims.alerts.integration-cron:0 20 7 * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("integration-alert", Duration.ofMinutes(10), Duration.ofMinutes(1), this::runNow);
    }

    public Report runNow() {
        List<Failing> failing = failing();
        if (failing.isEmpty()) return new Report(failing, 0);
        int sent = 0;
        String subject = "CIMS: " + failing.size() + " outside system" + (failing.size() == 1 ? "" : "s") + " failing - "
                + String.join(", ", failing.stream().map(f -> f.health().label()).toList());
        String body = body(failing);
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
        return new Report(failing, sent);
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

    static String body(List<Failing> failing) {
        StringBuilder b = new StringBuilder("These outside systems failed in the last 24 hours:\n\n");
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
