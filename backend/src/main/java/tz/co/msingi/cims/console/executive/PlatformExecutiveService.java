package tz.co.msingi.cims.console.executive;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * b171, the platform's executive module: Msingi's own page. The business across every college for a calendar year - colleges live,
 * students and applications on CIMS, what Msingi invoiced and collected, SMS sold, support answered on time, integrations working -
 * each against the target Msingi set (green when met, amber within a tenth, red otherwise); every college side by side; and what
 * needs Msingi's attention now. A college's own figures are read in its own tenant; Msingi's from its billing and support.
 */
@Service
public class PlatformExecutiveService {

    static final ZoneId EAT = ZoneId.of("Africa/Dar_es_Salaam");

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final TenantWork work;
    private final PlatformAuditService audit;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    public PlatformExecutiveService(JdbcTemplate jdbc, TenantRepository tenants, TenantWork work, PlatformAuditService audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.tenants = tenants;
        this.work = work;
        this.audit = audit;
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
        this.write = new TransactionTemplate(txm);
    }

    /** A key figure: higher is better unless {@code lowerIsBetter}. Unit: NUMBER, PERCENT or TZS. */
    public record Kpi(String key, String label, String unit, boolean lowerIsBetter, String hint) {
    }

    public static final List<Kpi> KPIS = List.of(
            new Kpi("COLLEGES_LIVE", "Colleges live", "NUMBER", false, "Institutions active on CIMS"),
            new Kpi("STUDENTS", "Students on CIMS", "NUMBER", false, "Admitted and active students in every college"),
            new Kpi("APPLICATIONS", "Applications", "NUMBER", false, "Applications submitted in the year, every college"),
            new Kpi("ACTIVE_USERS", "People using CIMS", "NUMBER", false, "Staff, students and applicants who signed in in the last 30 days"),
            new Kpi("INVOICED", "Invoiced by Msingi", "TZS", false, "Msingi's invoices issued in the year (licences, usage, SMS bundles)"),
            new Kpi("COLLECTED", "Collected by Msingi", "TZS", false, "Payments Msingi received in the year"),
            new Kpi("COLLECTION_RATE", "Msingi's collection rate", "PERCENT", false, "Paid against invoiced, for the invoices issued in the year"),
            new Kpi("OVERDUE", "Overdue to Msingi", "TZS", true, "Unpaid on Msingi's invoices past their due date, now"),
            new Kpi("SMS_SOLD", "SMS sold", "NUMBER", false, "SMS in the bundles colleges bought in the year"),
            new Kpi("SUPPORT_ON_TIME", "Support answered on time", "PERCENT", false, "Support tickets raised in the year first answered within the agreed time"),
            new Kpi("INTEGRATIONS_OK", "National systems answering", "PERCENT", false, "Calls to NACTVET, NECTA, SMS and payments that succeeded, last 30 days"));

    public record KpiView(String key, String label, String unit, boolean lowerIsBetter, String hint, BigDecimal actual, BigDecimal target,
                          String note, String status) {
    }

    public record College(Long tenantId, String code, String name, String status, long students, long applications, long staffActive,
                          OffsetDateTime lastSignIn, long smsWaiting, long atNactvet, BigDecimal outstanding, BigDecimal overdue,
                          String contract, LocalDate contractEnds, long openTickets) {
    }

    public record Attention(String key, String title, long count, String detail, String link, String severity) {
    }

    public record Dashboard(int year, List<Integer> years, List<KpiView> kpis, List<College> colleges, List<Attention> attention, long targetsSet) {
    }

    public Dashboard dashboard(Integer yearIn) {
        int year = year(yearIn);
        LocalDate from = LocalDate.of(year, 1, 1), to = from.plusYears(1);
        OffsetDateTime fromT = from.atStartOfDay(EAT).toOffsetDateTime(), toT = to.atStartOfDay(EAT).toOffsetDateTime();
        OffsetDateTime month = OffsetDateTime.now(EAT).minusDays(30);

        List<Tenant> all = read.execute(x -> tenants.findAll());
        Map<Long, Map<String, Object>> money = new HashMap<>();
        read.executeWithoutResult(x -> jdbc.query("""
                select t.id,
                  (select coalesce(sum(i.total - coalesce(i.paid_amount, 0)), 0) from billing_invoices i
                     where i.tenant_id = t.id and i.status in ('ISSUED', 'PARTLY_PAID')) as outstanding,
                  (select coalesce(sum(i.total - coalesce(i.paid_amount, 0)), 0) from billing_invoices i
                     where i.tenant_id = t.id and i.status in ('ISSUED', 'PARTLY_PAID') and i.due_date < current_date) as overdue,
                  (select c.status from billing_contracts c where c.tenant_id = t.id order by (c.status = 'ACTIVE') desc, c.start_date desc limit 1) as contract,
                  (select c.end_date from billing_contracts c where c.tenant_id = t.id order by (c.status = 'ACTIVE') desc, c.start_date desc limit 1) as ends,
                  (select count(*) from support_tickets s where s.tenant_id = t.id and s.status not in ('RESOLVED', 'CLOSED')) as tickets
                from tenants t""", rs -> {
            Map<String, Object> m = new HashMap<>();
            m.put("outstanding", rs.getBigDecimal("outstanding"));
            m.put("overdue", rs.getBigDecimal("overdue"));
            m.put("contract", rs.getString("contract"));
            m.put("ends", rs.getObject("ends", LocalDate.class));
            m.put("tickets", rs.getLong("tickets"));
            money.put(rs.getLong("id"), m);
        }));

        List<College> colleges = new ArrayList<>();
        long users = 0, smsSold = 0;
        for (Tenant t : all) {
            Map<String, Object> c = work.read(t, () -> jdbc.queryForMap("""
                    select
                      (select count(*) from students where status in ('ADMITTED', 'ACTIVE')) as students,
                      (select count(*) from applications where submitted_at >= ? and submitted_at < ?) as applications,
                      (select count(distinct a.actor_user_id) from audit_logs a join user_accounts u on u.id = a.actor_user_id
                         where a.action = 'LOGIN' and a.occurred_at >= ? and u.user_type = 'STAFF') as staff,
                      (select count(distinct a.actor_user_id) from audit_logs a where a.action = 'LOGIN' and a.occurred_at >= ?) as users,
                      (select max(a.occurred_at) from audit_logs a where a.action = 'LOGIN') as last_login,
                      (select count(*) from messages where status = 'QUEUED' and error like 'Waiting for an SMS bundle%') as sms_waiting,
                      (select count(*) from applications where status = 'PENDING_VERIFICATION') as at_nactvet,
                      (select coalesce(sum(units), 0) from sms_topups where recorded_at >= ? and recorded_at < ?) as sms_sold
                    """, fromT, toT, month, month, fromT, toT));
            Map<String, Object> m = money.getOrDefault(t.getId(), Map.of());
            users += n(c.get("users"));
            smsSold += n(c.get("sms_sold"));
            colleges.add(new College(t.getId(), t.getCode(), t.getName(), t.getStatus(), n(c.get("students")), n(c.get("applications")),
                    n(c.get("staff")), time(c.get("last_login")), n(c.get("sms_waiting")), n(c.get("at_nactvet")),
                    dec(m.get("outstanding")), dec(m.get("overdue")), (String) m.get("contract"), (LocalDate) m.get("ends"), n(m.get("tickets"))));
        }
        colleges.sort(Comparator.comparing(College::code, String.CASE_INSENSITIVE_ORDER));

        Map<String, BigDecimal> actual = new HashMap<>();
        actual.put("COLLEGES_LIVE", BigDecimal.valueOf(colleges.stream().filter(c -> "ACTIVE".equals(c.status())).count()));
        actual.put("STUDENTS", BigDecimal.valueOf(colleges.stream().mapToLong(College::students).sum()));
        actual.put("APPLICATIONS", BigDecimal.valueOf(colleges.stream().mapToLong(College::applications).sum()));
        actual.put("ACTIVE_USERS", BigDecimal.valueOf(users));
        actual.put("SMS_SOLD", BigDecimal.valueOf(smsSold));
        actual.put("OVERDUE", colleges.stream().map(College::overdue).reduce(BigDecimal.ZERO, BigDecimal::add));
        read.executeWithoutResult(x -> {
            Map<String, Object> b = jdbc.queryForMap("""
                    select
                      (select coalesce(sum(total), 0) from billing_invoices where status not in ('DRAFT', 'CANCELLED') and issue_date >= ? and issue_date < ?) as invoiced,
                      (select coalesce(sum(coalesce(paid_amount, 0)), 0) from billing_invoices where status not in ('DRAFT', 'CANCELLED') and issue_date >= ? and issue_date < ?) as paid,
                      (select coalesce(sum(amount), 0) from billing_payments where status = 'RECEIVED' and paid_at >= ? and paid_at < ?) as collected,
                      (select count(*) from support_tickets where created_at >= ? and created_at < ?) as tickets,
                      (select count(*) from support_tickets where created_at >= ? and created_at < ? and first_response_at is not null
                         and first_response_at <= response_due_at) as on_time,
                      (select count(*) from integration_calls where occurred_at >= ? and mode = 'LIVE') as calls,
                      (select count(*) from integration_calls where occurred_at >= ? and mode = 'LIVE' and outcome = 'SUCCESS') as ok
                    """, from, to, from, to, fromT, toT, fromT, toT, fromT, toT, month, month);
            BigDecimal invoiced = dec(b.get("invoiced"));
            actual.put("INVOICED", invoiced);
            actual.put("COLLECTED", dec(b.get("collected")));
            actual.put("COLLECTION_RATE", invoiced.signum() == 0 ? null : pct(dec(b.get("paid")), invoiced));
            long tickets = n(b.get("tickets"));
            actual.put("SUPPORT_ON_TIME", tickets == 0 ? null : pct(BigDecimal.valueOf(n(b.get("on_time"))), BigDecimal.valueOf(tickets)));
            long calls = n(b.get("calls"));
            actual.put("INTEGRATIONS_OK", calls == 0 ? null : pct(BigDecimal.valueOf(n(b.get("ok"))), BigDecimal.valueOf(calls)));
        });

        Map<String, Object[]> targets = new HashMap<>();
        read.executeWithoutResult(x -> jdbc.query("select kpi, target, note from platform_targets where year = ?",
                rs -> { targets.put(rs.getString(1), new Object[]{rs.getBigDecimal(2), rs.getString(3)}); }, year));
        List<KpiView> kpis = KPIS.stream().map(k -> {
            Object[] t = targets.get(k.key());
            BigDecimal target = t == null ? null : (BigDecimal) t[0];
            BigDecimal a = actual.get(k.key());
            return new KpiView(k.key(), k.label(), k.unit(), k.lowerIsBetter(), k.hint(), a, target, t == null ? null : (String) t[1],
                    status(a, target, k.lowerIsBetter()));
        }).toList();
        List<Integer> years = new ArrayList<>();
        for (int y = LocalDate.now(EAT).getYear(); y >= 2025; y--) years.add(y);
        return new Dashboard(year, years, kpis, colleges, attention(colleges), targets.size());
    }

    private List<Attention> attention(List<College> colleges) {
        List<Attention> out = new ArrayList<>();
        List<College> overdue = colleges.stream().filter(c -> c.overdue().signum() > 0).toList();
        if (!overdue.isEmpty()) out.add(new Attention("OVERDUE", "Colleges overdue to Msingi", overdue.size(),
                "TZS " + money(overdue.stream().map(College::overdue).reduce(BigDecimal.ZERO, BigDecimal::add)) + " past due: "
                        + names(overdue), "/platform/billing", "error"));
        List<College> sms = colleges.stream().filter(c -> c.smsWaiting() > 0).toList();
        if (!sms.isEmpty()) out.add(new Attention("SMS", "Colleges with SMS waiting for a bundle", sms.size(),
                sms.stream().mapToLong(College::smsWaiting).sum() + " messages queued: " + names(sms) + ". Offer them a bundle.", "/platform/sms", "warning"));
        long late = n(read.execute(x -> jdbc.queryForObject("""
                select count(*) from support_tickets where status not in ('RESOLVED', 'CLOSED') and first_response_at is null and response_due_at < now()""",
                Long.class)));
        if (late > 0) out.add(new Attention("SUPPORT", "Support tickets past their response time", late,
                "Not yet answered and past the agreed response time", "/platform/support", "error"));
        long open = colleges.stream().mapToLong(College::openTickets).sum();
        if (open > late) out.add(new Attention("TICKETS", "Support tickets open", open - late, "Answered or within time, not yet resolved",
                "/platform/support", "info"));
        long suggestions = n(read.execute(x -> jdbc.queryForObject("select count(*) from suggestions where audience = 'MSINGI' and status in ('NEW', 'IN_REVIEW')", Long.class)));
        if (suggestions > 0) out.add(new Attention("SUGGESTIONS", "Suggestions to Msingi waiting for an answer", suggestions,
                "From the colleges' management", "/platform/suggestions", "info"));
        LocalDate soon = LocalDate.now(EAT).plusDays(60);
        List<College> ending = colleges.stream().filter(c -> c.contractEnds() != null && !c.contractEnds().isAfter(soon)).toList();
        if (!ending.isEmpty()) out.add(new Attention("CONTRACTS", "Contracts ending within 60 days", ending.size(), names(ending) + ": renew them",
                "/platform/billing", "warning"));
        OffsetDateTime quiet = OffsetDateTime.now(EAT).minusDays(14);
        List<College> idle = colleges.stream().filter(c -> "ACTIVE".equals(c.status()) && (c.lastSignIn() == null || c.lastSignIn().isBefore(quiet))).toList();
        if (!idle.isEmpty()) out.add(new Attention("IDLE", "Colleges with no sign-in for 14 days", idle.size(), names(idle) + ": check they are using CIMS",
                "/platform/usage", "warning"));
        List<College> noContract = colleges.stream().filter(c -> "ACTIVE".equals(c.status()) && c.contract() == null).toList();
        if (!noContract.isEmpty()) out.add(new Attention("NO_CONTRACT", "Active colleges without a contract", noContract.size(), names(noContract),
                "/platform/billing", "warning"));
        List<Map<String, Object>> failing = read.execute(x -> jdbc.queryForList("""
                select system, count(*) filter (where outcome <> 'SUCCESS') as failed, count(*) as calls from integration_calls
                where occurred_at >= now() - interval '1 day' and mode = 'LIVE' group by system
                having count(*) >= 10 and count(*) filter (where outcome <> 'SUCCESS') * 10 > count(*)"""));
        if (!failing.isEmpty()) out.add(new Attention("INTEGRATIONS", "National systems failing more than 1 call in 10 today", failing.size(),
                String.join(", ", failing.stream().map(r -> r.get("system") + " (" + r.get("failed") + " of " + r.get("calls") + ")").toList()),
                "/platform/integrations", "error"));
        return out;
    }

    // ------------------------------------------------------------------ targets

    public record TargetInput(String kpi, BigDecimal target, String note) {
    }

    public Dashboard saveTargets(Integer yearIn, List<TargetInput> in) {
        int year = year(yearIn);
        Set<String> known = new HashSet<>();
        KPIS.forEach(k -> known.add(k.key()));
        write.executeWithoutResult(x -> {
            for (TargetInput t : in == null ? List.<TargetInput>of() : in) {
                if (t == null || !known.contains(t.kpi())) throw new BusinessRuleException("INVALID_TARGET", "Unknown figure: " + (t == null ? null : t.kpi()));
                if (t.target() == null) {
                    jdbc.update("delete from platform_targets where year = ? and kpi = ?", year, t.kpi());
                    continue;
                }
                Kpi k = KPIS.stream().filter(z -> z.key().equals(t.kpi())).findFirst().orElseThrow();
                if (t.target().signum() < 0 || ("PERCENT".equals(k.unit()) && t.target().compareTo(BigDecimal.valueOf(100)) > 0)) {
                    throw new BusinessRuleException("INVALID_TARGET", k.label() + ": " + ("PERCENT".equals(k.unit()) ? "0 to 100 %" : "0 or more"));
                }
                String note = t.note() == null || t.note().isBlank() ? null : t.note().trim().length() > 300 ? t.note().trim().substring(0, 300) : t.note().trim();
                jdbc.update("""
                        insert into platform_targets (year, kpi, target, note, set_by_name) values (?, ?, ?, ?, ?)
                        on conflict (year, kpi) do update set target = excluded.target, note = excluded.note, set_by_name = excluded.set_by_name, updated_at = now()""",
                        year, t.kpi(), t.target(), note, CurrentUser.platformName());
            }
            audit.record("PLATFORM_TARGETS_SAVED", null, "PlatformTargets", (long) year, Map.of("figures", in == null ? 0 : in.size()));
        });
        return dashboard(year);
    }

    // ------------------------------------------------------------------ helpers

    static int year(Integer y) {
        int now = LocalDate.now(EAT).getYear();
        if (y == null) return now;
        if (y < 2025 || y > now + 1) throw new BusinessRuleException("INVALID_YEAR", "Choose a year from 2025 to " + (now + 1));
        return y;
    }

    /** GREEN when the target is met, AMBER within a tenth of it, RED otherwise; NONE without a target or a figure. */
    static String status(BigDecimal actual, BigDecimal target, boolean lowerIsBetter) {
        if (actual == null || target == null) return "NONE";
        int cmp = actual.compareTo(target);
        if (lowerIsBetter ? cmp <= 0 : cmp >= 0) return "GREEN";
        BigDecimal margin = target.abs().multiply(new BigDecimal("0.1"));
        boolean near = lowerIsBetter ? actual.compareTo(target.add(margin)) <= 0 : actual.compareTo(target.subtract(margin)) >= 0;
        return near ? "AMBER" : "RED";
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    private static String names(List<College> list) {
        List<String> codes = list.stream().map(College::code).limit(6).toList();
        return String.join(", ", codes) + (list.size() > 6 ? " and " + (list.size() - 6) + " more" : "");
    }

    static String money(BigDecimal a) {
        return a == null ? "0" : java.text.NumberFormat.getIntegerInstance(Locale.ENGLISH).format(a.setScale(0, RoundingMode.HALF_UP));
    }

    private static long n(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(o.toString());
    }

    private static OffsetDateTime time(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime t) return t;
        if (o instanceof java.sql.Timestamp ts) return ts.toInstant().atZone(EAT).toOffsetDateTime();
        return OffsetDateTime.parse(o.toString());
    }
}
