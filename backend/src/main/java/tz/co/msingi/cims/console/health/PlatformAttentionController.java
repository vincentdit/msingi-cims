package tz.co.msingi.cims.console.health;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.helpdesk.support.SupportService;
import tz.co.msingi.cims.integration.log.IntegrationLogQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * b374: the platform console's bell: what waits for the Msingi team across all institutions (support tickets, suggestions, SMS sender
 * names, paid services, overdue invoices, failing integrations, the server's disk), each opening the page where it is dealt with.
 */
@RestController
@RequiredArgsConstructor
@PreAuthorize(PlatformAccess.ANY)
public class PlatformAttentionController {

    private final JdbcTemplate jdbc;
    private final SupportService support;
    private final IntegrationLogQuery integrations;
    private final PlatformHealthController health;

    /** One line of the bell: how many, what, and the page where it is done; severity "error" for what is broken. */
    public record Item(String key, long count, String text, String to, String severity) {
    }

    @Operation(summary = "What waits for the Msingi team, for the console's bell")
    @GetMapping("/api/platform/attention")
    @Transactional(readOnly = true)
    public List<Item> attention() {
        List<Item> out = new ArrayList<>();
        // what is broken first
        for (IntegrationLogQuery.SystemHealth h : integrations.health(null, 24)) {
            if ("DOWN".equals(h.status())) out.add(new Item("integration-" + h.system(), h.failures(), h.label() + " is failing: " + h.failures()
                    + " failed call" + (h.failures() == 1 ? "" : "s") + " in the last 24 hours", "/platform/integrations", "error"));
            else if ("DEGRADED".equals(h.status())) out.add(new Item("integration-" + h.system(), h.failures(), h.label() + ": " + h.failures() + " of "
                    + h.calls() + " calls failed in the last 24 hours", "/platform/integrations", "warning"));
        }
        PlatformHealthController.Disk disk = health.disk();
        if (disk.warning()) out.add(new Item("disk", disk.usedPercent(), "The server's disk is " + disk.usedPercent() + "% full (" + disk.freeGb()
                + " GB free): run free-space.sh on the server", "/platform/integrations", disk.usedPercent() >= 90 ? "error" : "warning"));
        Map<String, Long> t = support.platformCounts();
        add(out, "support-mine", t.get("mine"), "support ticket(s) assigned to you", "/platform/support", "warning");
        add(out, "support-unassigned", t.get("unassigned"), "support ticket(s) nobody has taken yet", "/platform/support", "warning");
        add(out, "support-overdue", t.get("overdue"), "support ticket(s) past their answer time", "/platform/support", "error");
        add(out, "suggestions", count("select count(*) from suggestions where audience = 'MSINGI' and status = 'NEW'"),
                "new suggestion(s) to Msingi from colleges", "/platform/suggestions", "info");
        add(out, "sender-names", count("select count(*) from sms_sender_names where status = 'REQUESTED'"),
                "SMS sender name request(s) to submit to the SMS provider", "/platform/sms", "warning");
        add(out, "service-orders", count("select count(*) from billing_service_orders where status = 'PAID'"),
                "paid service(s) to deliver (training, data migration ...)", "/platform/billing", "warning");
        add(out, "invoices-overdue", count("select count(*) from billing_invoices where status in ('ISSUED', 'PARTLY_PAID') and due_date < current_date"),
                "Msingi invoice(s) past their due date", "/platform/billing", "warning");
        return out;
    }

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    private static void add(List<Item> out, String key, Long n, String text, String to, String severity) {
        if (n != null && n > 0) out.add(new Item(key, n, n + " " + text, to, severity));
    }
}
