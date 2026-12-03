package tz.co.msingi.cims.executive;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.notification.email.EmailMessage;
import tz.co.msingi.cims.notification.email.EmailService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.RunAsStaff;
import tz.co.msingi.cims.platform.security.UserAccount;
import tz.co.msingi.cims.platform.security.UserAccountRepository;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.reporting.OverviewService;
import tz.co.msingi.cims.reporting.ReportService;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * b148: the weekly briefing to the institution's Principal(s), and the executive report. Once a week, on the day and hour the
 * institution chose (Monday 07:00 unless changed), each Principal with a verified email gets the key figures against targets and
 * what needs attention, with the board report attached; with SMS on, a short SMS too (from the institution's SMS bundle). Each
 * briefing is worked out as that Principal sees the institution (their own approvals).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExecutiveBriefingService {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TenantRepository tenants;
    private final UserAccountRepository users;
    private final ExecutiveService executive;
    private final OverviewService overview;
    private final ReportService reports;
    private final EmailService email;
    private final Messaging messaging;
    private final AuditService audit;
    private final JobLock jobLock;

    public record Settings(boolean enabled, int dayOfWeek, int sendHour, boolean sms, boolean includeManagement, OffsetDateTime lastSentAt,
                           String lastStatus, String updatedByName, List<String> recipients) {
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        List<String> names = recipients(null).stream().map(u -> u.getFullName() + (u.getEmail() == null ? " (no email)" : "")).toList();
        return jdbc.query("""
                        select enabled, day_of_week, send_hour, sms, include_management, last_sent_at, last_status, updated_by_name
                        from executive_briefing_settings""",
                (rs, i) -> new Settings(rs.getBoolean(1), rs.getInt(2), rs.getInt(3), rs.getBoolean(4), rs.getBoolean(5),
                        rs.getObject(6, OffsetDateTime.class), rs.getString(7), rs.getString(8), names)).stream().findFirst()
                .orElse(new Settings(true, 1, 7, true, false, null, null, null, names));
    }

    @Transactional
    public Settings save(Settings s) {
        if (s.dayOfWeek() < 1 || s.dayOfWeek() > 7) throw new BusinessRuleException("INVALID_DAY", "Choose the day of the week");
        if (s.sendHour() < 5 || s.sendHour() > 20) throw new BusinessRuleException("INVALID_HOUR", "The hour is between 05:00 and 20:00");
        jdbc.update("""
                insert into executive_briefing_settings (tenant_id, enabled, day_of_week, send_hour, sms, include_management, updated_by_name)
                values (?, ?, ?, ?, ?, ?, ?) on conflict (tenant_id) do update set enabled = excluded.enabled, day_of_week = excluded.day_of_week,
                  send_hour = excluded.send_hour, sms = excluded.sms, include_management = excluded.include_management,
                  updated_by_name = excluded.updated_by_name, updated_at = now()""",
                TenantContext.require().id(), s.enabled(), s.dayOfWeek(), s.sendHour(), s.sms(), s.includeManagement(), CurrentUser.name());
        audit.record("EXECUTIVE_BRIEFING_SETTINGS_SAVED", "ExecutiveBriefing", TenantContext.require().id(),
                Map.of("enabled", s.enabled(), "day", s.dayOfWeek(), "hour", s.sendHour(), "sms", s.sms()));
        return settings();
    }

    /** Sends the briefing now (the Principal's "send me the briefing now"), whatever the day. */
    @Transactional
    public Settings sendNow() {
        String status = send(settings());
        audit.record("EXECUTIVE_BRIEFING_SENT", "ExecutiveBriefing", TenantContext.require().id(), Map.of("status", status));
        return settings();
    }

    /** The executive report as a PDF: the board report with the year's targets and what needs attention. */
    @Transactional
    public ReportService.Export pdf(Long yearId) {
        ExecutiveService.Dashboard d = executive.dashboard(yearId);
        return reports.boardReport(overview.overview(d.year() == null ? yearId : d.year().id()), d);
    }

    /** The same as Excel: key figures, needs attention, and by programme. */
    @Transactional
    public ReportService.Export xlsx(Long yearId) {
        ExecutiveService.Dashboard d = executive.dashboard(yearId);
        OverviewService.Overview o = overview.overview(d.year() == null ? yearId : d.year().id());
        String institution = tenants.findById(TenantContext.requireTenantId()).map(Tenant::getName).orElse("CIMS");
        String year = d.year() == null ? "" : "-" + d.year().code().replace('/', '-');
        return new ReportService.Export(ExecutiveWorkbook.xlsx(institution, d, o), "executive-report" + year + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    // ------------------------------------------------------------------ the weekly run

    @Scheduled(cron = "${cims.executive.briefing-cron:0 5,35 * * * *}", zone = "Africa/Dar_es_Salaam")
    public void runDue() {
        jobLock.runOnce("executive-briefing", Duration.ofMinutes(25), Duration.ofSeconds(30), this::runDueNow);
    }

    public void runDueNow() {
        ZonedDateTime now = ZonedDateTime.now(ExecutiveService.ZONE);
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                TenantContext.runAs(t.toInfo(), () -> tx.executeWithoutResult(x -> {
                    Settings s = settings();
                    if (due(s, now)) send(s);
                }));
            } catch (RuntimeException e) {
                log.error("Executive briefing failed for institution {}", t.getCode(), e);
            }
        }
    }

    /** Due on the chosen day from the chosen hour, once that week. */
    static boolean due(Settings s, ZonedDateTime now) {
        if (!s.enabled() || now.getDayOfWeek().getValue() != s.dayOfWeek() || now.getHour() < s.sendHour()) return false;
        ZonedDateTime slot = now.toLocalDate().atTime(s.sendHour(), 0).atZone(now.getZone());
        return s.lastSentAt() == null || s.lastSentAt().toInstant().isBefore(slot.toInstant());
    }

    private String send(Settings s) {
        List<UserAccount> to = recipients(s);
        String status;
        if (to.isEmpty()) {
            status = "Not sent " + WHEN.format(ZonedDateTime.now(ExecutiveService.ZONE)) + ": no Principal" + (s.includeManagement() ? " or Management" : "")
                    + " with an active account";
        } else {
            String institution = tenants.findById(TenantContext.requireTenantId()).map(Tenant::getName).orElse("CIMS");
            int mails = 0, sms = 0;
            for (UserAccount u : to) {
                ExecutiveService.Dashboard d = RunAsStaff.call(u, () -> executive.dashboard(null));
                if (u.getEmail() != null && u.getEmailVerifiedAt() != null) {
                    ReportService.Export pdf = RunAsStaff.call(u, () -> reports.boardReport(overview.overview(null), d));
                    email.queue(u.getEmail(), u.getFullName(), EmailMessage.Kind.REPORT, "EXECUTIVE_BRIEFING",
                            "Weekly briefing " + (d.year() == null ? "" : d.year().code() + " ") + "— " + institution, body(u, d, institution),
                            new EmailService.Attachment(pdf.fileName(), pdf.contentType(), pdf.content()));
                    mails++;
                }
                if (s.sms() && u.getPhone() != null && !u.getPhone().isBlank()) {
                    messaging.smsOnly("EXECUTIVE_BRIEFING", u.getPhone(), Map.of("summary", smsSummary(d), "attention", d.attention().size()));
                    sms++;
                }
            }
            status = "Sent " + WHEN.format(ZonedDateTime.now(ExecutiveService.ZONE)) + ": " + mails + " email(s), " + sms + " SMS to " + to.size() + " person(s)";
        }
        jdbc.update("""
                insert into executive_briefing_settings (tenant_id, last_sent_at, last_status) values (?, now(), ?)
                on conflict (tenant_id) do update set last_sent_at = now(), last_status = excluded.last_status""",
                TenantContext.require().id(), status.length() > 300 ? status.substring(0, 300) : status);
        return status;
    }

    private List<UserAccount> recipients(Settings s) {
        boolean management = s != null && s.includeManagement();
        List<Long> ids = jdbc.queryForList("""
                select distinct u.id from user_accounts u join user_roles r on r.user_id = u.id
                where u.user_type = 'STAFF' and u.status = 'ACTIVE' and (r.role = 'PRINCIPAL' or (? and r.role = 'MANAGEMENT_VIEWER'))
                order by u.id""", Long.class, management);
        return users.findAllById(ids);
    }

    /** The briefing in words: each figure with its target, then what needs attention. */
    static String body(UserAccount u, ExecutiveService.Dashboard d, String institution) {
        StringBuilder b = new StringBuilder("Dear ").append(u.getFullName()).append(",\n\nThe week's briefing for ").append(institution)
                .append(d.year() == null ? "" : ", academic year " + d.year().code()).append(".\n\nKey figures\n");
        for (var k : d.kpis()) {
            b.append("- ").append(k.label()).append(": ").append(fig(k.actual(), k.unit()));
            if (k.target() != null) b.append(" (target ").append(fig(k.target(), k.unit())).append(", ").append(ExecutiveWorkbook.word(k.status(), k.lowerIsBetter()).toLowerCase(Locale.ROOT)).append(")");
            b.append("\n");
        }
        b.append("\nNeeds attention\n");
        if (d.attention().isEmpty()) b.append("- Nothing needs your attention.\n");
        for (var a : d.attention()) b.append("- ").append(a.title()).append(": ").append(a.count()).append(". ").append(a.detail()).append("\n");
        b.append("\nThe board report is attached. Open Executive in CIMS for the detail; the Principal can change or stop this briefing there.\n\n")
                .append(institution).append("\n(Sent by CIMS; please do not reply.)");
        return b.toString();
    }

    /** A short summary for the SMS: how many targets are met, and the main figures. */
    static String smsSummary(ExecutiveService.Dashboard d) {
        long withTarget = d.kpis().stream().filter(k -> !"NONE".equals(k.status())).count();
        long met = d.kpis().stream().filter(k -> "GREEN".equals(k.status())).count();
        List<String> parts = new ArrayList<>();
        if (withTarget > 0) parts.add(met + " of " + withTarget + " targets met");
        for (String key : List.of("APPLICANTS", "STUDENTS", "COLLECTION_RATE")) {
            d.kpis().stream().filter(k -> k.key().equals(key) && k.actual() != null).findFirst()
                    .ifPresent(k -> parts.add(k.label().toLowerCase(Locale.ROOT) + " " + fig(k.actual(), k.unit())));
        }
        return String.join(", ", parts);
    }

    static String fig(java.math.BigDecimal v, String unit) {
        if (v == null) return "-";
        if ("PERCENT".equals(unit)) return v.setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
        String n = String.format(Locale.ENGLISH, "%,.0f", v);
        return "TZS".equals(unit) ? "TZS " + n : n;
    }
}
