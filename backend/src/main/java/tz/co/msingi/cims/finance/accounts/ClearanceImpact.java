package tz.co.msingi.cims.finance.accounts;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.billing.AnnualBillingService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * b242: what a clearance rule would mean before the Bursar saves it: how many current students (admitted or studying) would be cleared
 * under it now, against plain alternatives, and per programme how much of the year's fees sits in the first instalment. One reading
 * of the year's invoices; the rule is worked out as {@link AccountService} does for one student (sponsors' unpaid invoices count as paid).
 */
@Service
@RequiredArgsConstructor
public class ClearanceImpact {

    private final JdbcTemplate jdbc;

    public record Scenario(String label, BigDecimal minPercent, boolean firstInstalment, int cleared, int notCleared) {
    }

    public record ProgrammeLine(String code, String name, int students, int noInvoice, BigDecimal typicalFees, BigDecimal firstInstalmentPercent,
                                int clearedByRule, int clearedByHalf, int paidInFull) {
    }

    public record Impact(Long academicYearId, String academicYear, int students, int noInvoice, Scenario rule, List<Scenario> others,
                         List<ProgrammeLine> programmes) {
    }

    private record Account(String code, String name, BigDecimal total, BigDecimal paid, BigDecimal first, BigDecimal firstBalance, BigDecimal sponsor) {
        boolean billed() {
            return total != null;
        }

        boolean cleared(BigDecimal minPercent, boolean firstInstalment) {
            if (minPercent.signum() == 0 && !firstInstalment) return true;
            if (!billed()) return false;
            BigDecimal required = total.multiply(minPercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            BigDecimal needed = required.subtract(paid).subtract(sponsor).max(BigDecimal.ZERO);
            if (firstInstalment) needed = needed.max(firstBalance.subtract(sponsor).max(BigDecimal.ZERO));
            return needed.signum() == 0;
        }
    }

    @Transactional(readOnly = true)
    public Impact preview(Long academicYearIdIn, BigDecimal minPercentIn, boolean firstInstalment) {
        BigDecimal minPercent = minPercentIn == null ? BigDecimal.ZERO : minPercentIn;
        if (minPercent.signum() < 0 || minPercent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new BusinessRuleException("INVALID_PERCENT", "The minimum paid is between 0 and 100%");
        }
        Map<String, Object> y = academicYearIdIn == null
                ? jdbc.queryForList("select id, code from academic_years order by is_current desc, start_date desc limit 1").stream().findFirst().orElse(null)
                : jdbc.queryForList("select id, code from academic_years where id = ?", academicYearIdIn).stream().findFirst().orElse(null);
        if (y == null) throw new BusinessRuleException("NO_ACADEMIC_YEAR", "Set up the academic year first");
        Long yearId = ((Number) y.get("id")).longValue();
        List<Account> accounts = jdbc.query("""
                select p.code, p.name, i.total_amount, i.paid_amount,
                       (select coalesce(sum(l.amount), 0) from invoice_lines l where l.invoice_id = i.id and l.instalment = 1) as first,
                       (select coalesce(sum(l.amount - l.paid_amount), 0) from invoice_lines l where l.invoice_id = i.id and l.instalment = 1) as first_balance,
                       (select coalesce(sum(l.amount - l.paid_amount), 0) from invoice_lines l join invoices si on si.id = l.invoice_id
                         where l.beneficiary_invoice_id = i.id and si.status not in ('CANCELLED', 'CREDITED')) as sponsor
                from students s
                join programmes p on p.id = s.programme_id
                left join invoices i on i.payer_type = 'STUDENT' and i.payer_id = s.id and i.purpose = ? and i.academic_year_id = ?
                     and i.status not in ('CANCELLED', 'CREDITED')
                where s.status in ('ADMITTED', 'ACTIVE')
                order by p.code""", (rs, n) -> new Account(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7)), AnnualBillingService.PURPOSE, yearId);

        BigDecimal half = BigDecimal.valueOf(50), full = BigDecimal.valueOf(100);
        Scenario rule = scenario("This rule", accounts, minPercent, firstInstalment);
        List<Scenario> others = List.of(
                scenario("50% of annual fees only", accounts, half, false),
                scenario("The first instalment only", accounts, BigDecimal.ZERO, true),
                scenario("50% and the first instalment", accounts, half, true),
                scenario("The year's fees in full", accounts, full, false));

        Map<String, List<Account>> byProgramme = new LinkedHashMap<>();
        accounts.forEach(a -> byProgramme.computeIfAbsent(a.code(), k -> new ArrayList<>()).add(a));
        List<ProgrammeLine> lines = new ArrayList<>();
        byProgramme.forEach((code, list) -> {
            List<Account> billed = list.stream().filter(Account::billed).toList();
            BigDecimal typical = billed.stream().map(Account::total).sorted().skip(billed.size() / 2).findFirst().orElse(null);
            BigDecimal totals = billed.stream().map(Account::total).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal firsts = billed.stream().map(Account::first).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal share = totals.signum() == 0 ? null : firsts.multiply(full).divide(totals, 0, RoundingMode.HALF_UP);
            lines.add(new ProgrammeLine(code, list.get(0).name(), list.size(), list.size() - billed.size(), typical, share,
                    (int) list.stream().filter(a -> a.cleared(minPercent, firstInstalment)).count(),
                    (int) list.stream().filter(a -> a.cleared(half, false)).count(),
                    (int) list.stream().filter(a -> a.cleared(full, false)).count()));
        });
        return new Impact(yearId, (String) y.get("code"), accounts.size(), (int) accounts.stream().filter(a -> !a.billed()).count(), rule, others, lines);
    }

    private static Scenario scenario(String label, List<Account> accounts, BigDecimal min, boolean first) {
        int ok = (int) accounts.stream().filter(a -> a.cleared(min, first)).count();
        return new Scenario(label, min, first, ok, accounts.size() - ok);
    }
}
