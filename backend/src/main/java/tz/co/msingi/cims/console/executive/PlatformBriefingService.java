package tz.co.msingi.cims.console.executive;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.notification.SmsGateway;
import tz.co.msingi.cims.notification.email.EmailGateway;
import tz.co.msingi.cims.notification.email.EmailProperties;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/**
 * b172: the weekly briefing to Msingi's management. Once a week, on the day and hour chosen (Monday 07:00 unless changed), every
 * active platform user with an email - and the extra addresses given - gets the platform executive page's key figures against
 * targets and what needs attention, with the executive report attached as a PDF; with SMS on, platform users with a phone get a short
 * SMS. Sent straight through Msingi's own mail server and SMS provider, not from any college's outbox or bundle.
 */
@Slf4j
@Service
public class PlatformBriefingService {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final JdbcTemplate jdbc;
    private final PlatformExecutiveService executive;
    private final EmailGateway email;
    private final EmailProperties emailProps;
    private final SmsGateway sms;
    private final PlatformAuditService audit;
    private final JobLock jobLock;

    public PlatformBriefingService(JdbcTemplate jdbc, PlatformExecutiveService executive, EmailGateway email, EmailProperties emailProps, SmsGateway sms,
                                   PlatformAuditService audit, JobLock jobLock) {
        this.jdbc = jdbc;
        this.executive = executive;
        this.email = email;
        this.emailProps = emailProps;
        this.sms = sms;
        this.audit = audit;
        this.jobLock = jobLock;
    }

    public record Recipient(String name, String email, String phone) {
    }

    public record Settings(boolean enabled, int dayOfWeek, int sendHour, boolean sms, String extraEmails, OffsetDateTime lastSentAt,
                           String lastStatus, String updatedByName, List<Recipient> recipients) {
    }

    public Settings settings() {
        List<Recipient> who = recipients(null);
        return jdbc.query("""
                        select enabled, day_of_week, send_hour, sms, extra_emails, last_sent_at, last_status, updated_by_name
                        from platform_briefing_settings where id = 1""",
                (rs, i) -> new Settings(rs.getBoolean(1), rs.getInt(2), rs.getInt(3), rs.getBoolean(4), rs.getString(5),
                        rs.getObject(6, OffsetDateTime.class), rs.getString(7), rs.getString(8), recipients(rs.getString(5)))).stream().findFirst()
                .orElse(new Settings(true, 1, 7, true, null, null, null, null, who));
    }

    public Settings save(Settings s) {
        if (s.dayOfWeek() < 1 || s.dayOfWeek() > 7) throw new BusinessRuleException("INVALID_DAY", "Choose the day of the week");
        if (s.sendHour() < 5 || s.sendHour() > 20) throw new BusinessRuleException("INVALID_HOUR", "The hour is between 05:00 and 20:00");
        String extra = extra(s.extraEmails());
        jdbc.update("""
                insert into platform_briefing_settings (id, enabled, day_of_week, send_hour, sms, extra_emails, updated_by_name)
                values (1, ?, ?, ?, ?, ?, ?) on conflict (id) do update set enabled = excluded.enabled, day_of_week = excluded.day_of_week,
                  send_hour = excluded.send_hour, sms = excluded.sms, extra_emails = excluded.extra_emails,
                  updated_by_name = excluded.updated_by_name, updated_at = now()""",
                s.enabled(), s.dayOfWeek(), s.sendHour(), s.sms(), extra, CurrentUser.platformName());
        audit.record("PLATFORM_BRIEFING_SETTINGS_SAVED", null, "PlatformBriefing", 1L,
                Map.of("enabled", s.enabled(), "day", s.dayOfWeek(), "hour", s.sendHour(), "sms", s.sms()));
        return settings();
    }

    /** Sends the briefing now, whatever the day. */
    public Settings sendNow() {
        String status = send(settings());
        audit.record("PLATFORM_BRIEFING_SENT", null, "PlatformBriefing", 1L, Map.of("status", status));
        return settings();
    }

    public byte[] pdf(Integer year) {
        return PlatformExecutiveReport.pdf(executive.dashboard(year), CurrentUser.platformName());
    }

    // ------------------------------------------------------------------ the weekly run

    @Scheduled(cron = "${cims.platform.briefing-cron:0 10,40 * * * *}", zone = "Africa/Dar_es_Salaam")
    public void runDue() {
        jobLock.runOnce("platform-briefing", Duration.ofMinutes(25), Duration.ofSeconds(30), this::runDueNow);
    }

    public void runDueNow() {
        try {
            Settings s = settings();
            if (due(s, ZonedDateTime.now(PlatformExecutiveService.EAT))) send(s);
        } catch (RuntimeException e) {
            log.error("Platform briefing failed", e);
        }
    }

    /** Due on the chosen day from the chosen hour, once that week. */
    static boolean due(Settings s, ZonedDateTime now) {
        if (!s.enabled() || now.getDayOfWeek().getValue() != s.dayOfWeek() || now.getHour() < s.sendHour()) return false;
        ZonedDateTime slot = now.toLocalDate().atTime(s.sendHour(), 0).atZone(now.getZone());
        return s.lastSentAt() == null || s.lastSentAt().toInstant().isBefore(slot.toInstant());
    }

    private String send(Settings s) {
        List<Recipient> to = s.recipients();
        String status;
        if (to.isEmpty()) {
            status = "Not sent " + WHEN.format(ZonedDateTime.now(PlatformExecutiveService.EAT)) + ": no platform user with an email, and no other address";
        } else {
            PlatformExecutiveService.Dashboard d = executive.dashboard(null);
            byte[] pdf = PlatformExecutiveReport.pdf(d, "CIMS weekly briefing");
            String subject = "CIMS weekly briefing " + d.year() + " - Msingi Technologies";
            int mails = 0, texts = 0, failed = 0;
            for (Recipient r : to) {
                if (r.email() != null) {
                    try {
                        EmailGateway.Result res = email.send(new EmailGateway.Outgoing(emailProps.from(), "Msingi Technologies", r.email(), r.name(), subject,
                                body(r.name(), d), "cims-executive-" + d.year() + ".pdf", "application/pdf", pdf,
                                "platform-briefing-" + System.currentTimeMillis(), null));
                        if (res.accepted()) mails++;
                        else failed++;
                    } catch (RuntimeException e) {
                        failed++;
                        log.warn("Platform briefing email to {} failed: {}", r.email(), e.getMessage());
                    }
                }
                if (s.sms() && r.phone() != null && !r.phone().isBlank()) {
                    try {
                        if (sms.send(r.phone(), smsText(d), null, "platform-briefing").accepted()) texts++;
                        else failed++;
                    } catch (RuntimeException e) {
                        failed++;
                        log.warn("Platform briefing SMS failed: {}", e.getMessage());
                    }
                }
            }
            status = "Sent " + WHEN.format(ZonedDateTime.now(PlatformExecutiveService.EAT)) + ": " + mails + " email(s), " + texts + " SMS"
                    + (failed > 0 ? ", " + failed + " refused" : "") + " to " + to.size() + " recipient(s)";
        }
        jdbc.update("""
                insert into platform_briefing_settings (id, last_sent_at, last_status) values (1, now(), ?)
                on conflict (id) do update set last_sent_at = now(), last_status = excluded.last_status""",
                status.length() > 300 ? status.substring(0, 300) : status);
        return status;
    }

    /** Active platform users with an email or a phone, then the extra addresses. */
    private List<Recipient> recipients(String extraEmails) {
        List<Recipient> out = new ArrayList<>(jdbc.query("""
                select full_name, nullif(btrim(email), ''), nullif(btrim(phone), '') from platform_users
                where status = 'ACTIVE' and receives_briefing and (nullif(btrim(email), '') is not null or nullif(btrim(phone), '') is not null) order by full_name""",
                (rs, i) -> new Recipient(rs.getString(1), rs.getString(2), rs.getString(3))));
        Set<String> seen = new HashSet<>();
        out.forEach(r -> { if (r.email() != null) seen.add(r.email().toLowerCase(Locale.ROOT)); });
        if (extraEmails != null) {
            for (String e : extraEmails.split("[,;\\s]+")) {
                if (!e.isBlank() && seen.add(e.toLowerCase(Locale.ROOT))) out.add(new Recipient(e, e, null));
            }
        }
        return out;
    }

    static String extra(String in) {
        if (in == null || in.isBlank()) return null;
        List<String> list = new ArrayList<>();
        for (String e : in.split("[,;\\s]+")) {
            if (e.isBlank()) continue;
            if (!EMAIL.matcher(e).matches()) throw new BusinessRuleException("INVALID_EMAIL", "\"" + e + "\" is not an email address (like name@example.com)");
            list.add(e.trim());
        }
        String out = String.join(", ", list);
        if (out.length() > 500) throw new BusinessRuleException("INVALID_EMAIL", "At most 500 characters of addresses");
        return out.isEmpty() ? null : out;
    }

    static String body(String name, PlatformExecutiveService.Dashboard d) {
        StringBuilder b = new StringBuilder("Dear ").append(name).append(",\n\nThis week's CIMS briefing for Msingi Technologies, ").append(d.year())
                .append(": ").append(d.colleges().size()).append(" colleges.\n\nKey figures\n");
        for (var k : d.kpis()) {
            b.append("- ").append(k.label()).append(": ").append(PlatformExecutiveReport.fig(k.actual(), k.unit()));
            if (k.target() != null) b.append(" (target ").append(PlatformExecutiveReport.fig(k.target(), k.unit())).append(", ")
                    .append(PlatformExecutiveWorkbook.word(k.status(), k.lowerIsBetter()).toLowerCase(Locale.ROOT)).append(")");
            b.append("\n");
        }
        b.append("\nNeeds attention\n");
        if (d.attention().isEmpty()) b.append("- Nothing needs attention.\n");
        for (var a : d.attention()) b.append("- ").append(a.title()).append(": ").append(a.count()).append(". ").append(a.detail()).append("\n");
        b.append("\nThe executive report is attached. Open Executive in the Msingi console for the detail; the briefing is changed or stopped there.\n\n")
                .append("CIMS - Msingi Technologies Ltd\n(Sent by CIMS; please do not reply.)");
        return b.toString();
    }

    static String smsText(PlatformExecutiveService.Dashboard d) {
        long withTarget = d.kpis().stream().filter(k -> !"NONE".equals(k.status())).count();
        long met = d.kpis().stream().filter(k -> "GREEN".equals(k.status())).count();
        List<String> parts = new ArrayList<>();
        if (withTarget > 0) parts.add(met + "/" + withTarget + " targets met");
        for (String key : List.of("COLLEGES_LIVE", "STUDENTS", "COLLECTED", "OVERDUE")) {
            d.kpis().stream().filter(k -> k.key().equals(key) && k.actual() != null).findFirst()
                    .ifPresent(k -> parts.add(k.label().toLowerCase(Locale.ROOT) + " " + PlatformExecutiveReport.fig(k.actual(), k.unit())));
        }
        String s = "CIMS weekly: " + String.join(", ", parts) + ". " + d.attention().size() + " to attend to. Report in your email.";
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
