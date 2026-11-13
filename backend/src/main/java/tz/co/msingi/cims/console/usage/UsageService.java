package tz.co.msingi.cims.console.usage;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * How each college uses CIMS, month by month, for Msingi (b87): who signed in (staff, students, applicants), applications submitted,
 * SMS sent, fees the college collected through CIMS, and what Msingi invoiced and received from it. The college's figures are read in
 * its own tenant; Msingi's from its billing. Months run on Tanzanian time.
 */
@Service
public class UsageService {

    static final ZoneId EAT = ZoneId.of("Africa/Dar_es_Salaam");

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final TenantWork work;
    private final TransactionTemplate tx;

    public UsageService(JdbcTemplate jdbc, TenantRepository tenants, TenantWork work, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.tenants = tenants;
        this.work = work;
        this.tx = new TransactionTemplate(txm);
        this.tx.setReadOnly(true);
    }

    /** One college's use of CIMS in one month. */
    public record Usage(String month, long staffSignedIn, long studentsSignedIn, long applicantsSignedIn, long signIns, long applications,
                        long smsSent, long feePayments, BigDecimal feesCollected, BigDecimal msingiInvoiced, BigDecimal msingiReceived) {
    }

    public record Row(Long tenantId, String code, String name, String status, Usage usage, Usage previous) {
    }

    public record Month(String month, List<Row> rows, Usage total) {
    }

    public record Trend(Long tenantId, String code, String name, List<Usage> months) {
    }

    /** Every college in the month (with the month before, to compare). */
    public Month month(String monthIn) {
        YearMonth m = parse(monthIn);
        List<Tenant> all = tx.execute(x -> tenants.findAll());
        List<Row> rows = new ArrayList<>();
        for (Tenant t : all) {
            rows.add(new Row(t.getId(), t.getCode(), t.getName(), t.getStatus(), usage(t, m), usage(t, m.minusMonths(1))));
        }
        rows.sort(Comparator.comparing(Row::code, String.CASE_INSENSITIVE_ORDER));
        return new Month(m.toString(), rows, total(m.toString(), rows.stream().map(Row::usage).toList()));
    }

    /** One college over the last months (oldest first), ending with the given month. */
    public Trend trend(Long tenantId, String endIn, int months) {
        if (months < 1 || months > 36) throw new BusinessRuleException("INVALID_RANGE", "Choose 1 to 36 months");
        YearMonth end = parse(endIn);
        Tenant t = tx.execute(x -> tenants.findById(tenantId).orElseThrow(() -> new NotFoundException("Institution", tenantId)));
        List<Usage> out = new ArrayList<>();
        for (int i = months - 1; i >= 0; i--) out.add(usage(t, end.minusMonths(i)));
        return new Trend(t.getId(), t.getCode(), t.getName(), out);
    }

    private Usage usage(Tenant t, YearMonth m) {
        OffsetDateTime from = m.atDay(1).atStartOfDay(EAT).toOffsetDateTime();
        OffsetDateTime to = m.plusMonths(1).atDay(1).atStartOfDay(EAT).toOffsetDateTime();
        Map<String, Object> c = work.read(t, () -> jdbc.queryForMap("""
                with signins as (
                  select a.actor_user_id as uid, u.user_type,
                         exists (select 1 from user_roles r where r.user_id = u.id and r.role = 'STUDENT') as student
                  from audit_logs a join user_accounts u on u.id = a.actor_user_id
                  where a.action = 'LOGIN' and a.occurred_at >= ? and a.occurred_at < ?)
                select
                  (select count(distinct uid) from signins where user_type = 'STAFF') as staff,
                  (select count(distinct uid) from signins where user_type <> 'STAFF' and student) as students,
                  (select count(distinct uid) from signins where user_type <> 'STAFF' and not student) as applicants,
                  (select count(*) from signins) as signins,
                  (select count(*) from applications where submitted_at >= ? and submitted_at < ?) as applications,
                  (select coalesce(sum(greatest(charged_parts, parts)), 0) from messages
                     where status in ('SENT', 'DELIVERED') and queued_at >= ? and queued_at < ?) as sms,
                  (select count(*) from payments where status in ('RECEIVED', 'ALLOCATED') and paid_at >= ? and paid_at < ?) as fee_payments,
                  (select coalesce(sum(amount), 0) from payments where status in ('RECEIVED', 'ALLOCATED') and paid_at >= ? and paid_at < ?) as fees
                """, from, to, from, to, from, to, from, to, from, to));
        Map<String, Object> b = tx.execute(x -> jdbc.queryForMap("""
                select
                  (select coalesce(sum(total), 0) from billing_invoices where tenant_id = ? and status not in ('DRAFT', 'CANCELLED')
                     and issue_date >= ? and issue_date < ?) as invoiced,
                  (select coalesce(sum(amount), 0) from billing_payments where tenant_id = ? and status = 'RECEIVED' and paid_at >= ? and paid_at < ?) as received
                """, t.getId(), m.atDay(1), m.plusMonths(1).atDay(1), t.getId(), from, to));
        return new Usage(m.toString(), n(c.get("staff")), n(c.get("students")), n(c.get("applicants")), n(c.get("signins")), n(c.get("applications")),
                n(c.get("sms")), n(c.get("fee_payments")), money(c.get("fees")), money(b.get("invoiced")), money(b.get("received")));
    }

    private static Usage total(String month, List<Usage> list) {
        return new Usage(month, list.stream().mapToLong(Usage::staffSignedIn).sum(), list.stream().mapToLong(Usage::studentsSignedIn).sum(),
                list.stream().mapToLong(Usage::applicantsSignedIn).sum(), list.stream().mapToLong(Usage::signIns).sum(),
                list.stream().mapToLong(Usage::applications).sum(), list.stream().mapToLong(Usage::smsSent).sum(), list.stream().mapToLong(Usage::feePayments).sum(),
                list.stream().map(Usage::feesCollected).reduce(BigDecimal.ZERO, BigDecimal::add),
                list.stream().map(Usage::msingiInvoiced).reduce(BigDecimal.ZERO, BigDecimal::add),
                list.stream().map(Usage::msingiReceived).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    static YearMonth parse(String m) {
        if (m == null || m.isBlank()) return YearMonth.now(EAT);
        try {
            YearMonth y = YearMonth.parse(m.trim());
            if (y.isAfter(YearMonth.now(EAT)) || y.isBefore(YearMonth.of(2024, 1))) throw new BusinessRuleException("INVALID_MONTH", "Choose a month from January 2024 to this month");
            return y;
        } catch (java.time.format.DateTimeParseException e) {
            throw new BusinessRuleException("INVALID_MONTH", "Give the month as 2026-11");
        }
    }

    private static long n(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static BigDecimal money(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(o.toString());
    }
}
