package tz.co.msingi.cims.finance.fees;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.billing.AnnualBillingService;
import tz.co.msingi.cims.finance.fees.FeeRepositories.FeeStructureRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * b243: a fee structure's instalments applied to the annual invoices already issued from it or an earlier version of it. Fees
 * billed with everything in the first instalment can then be split (e.g. tuition half and half) without billing anyone again: each
 * invoice keeps its total, each fee item's lines are re-cut to the structure's instalments, and what was paid towards an item fills
 * its earliest instalment first (the payments' allocations follow). An invoice whose items or amounts differ from the structure
 * (a discount, a waiver, another category) is left as it is and listed.
 */
@Service
@RequiredArgsConstructor
public class InstalmentReplan {

    private final JdbcTemplate jdbc;
    private final FeeStructureRepository structures;
    private final AuditService audit;

    public record Skipped(String invoiceNo, String payer, String reason) {
    }

    public record Result(Long structureId, String structure, boolean applied, int invoices, int changed, int alreadySo, List<Skipped> skipped) {
    }

    private record Line(long id, long itemId, String code, String description, BigDecimal amount, BigDecimal paid, short priority, short instalment) {
    }

    private record Alloc(long id, long paymentId, long lineId, BigDecimal amount) {
    }

    @Transactional
    public Result apply(Long structureId, boolean apply) {
        FeeStructure f = structures.findById(structureId).orElseThrow(() -> new NotFoundException("Fee structure", structureId));
        if (f.getStatus() != FeeStructure.Status.APPROVED) {
            throw new BusinessRuleException("STRUCTURE_NOT_APPROVED", "Only an approved fee structure's instalments can be applied to invoices");
        }
        // the structure's plan per fee item: instalment -> amount, local and foreign
        Map<Long, TreeMap<Short, BigDecimal>> local = new LinkedHashMap<>(), foreign = new LinkedHashMap<>();
        for (FeeStructureLine l : f.getLines()) {
            if (l.amountFor(false).signum() > 0) local.computeIfAbsent(l.getFeeItem().getId(), k -> new TreeMap<>()).merge(l.getInstalment(), l.amountFor(false), BigDecimal::add);
            if (l.amountFor(true).signum() > 0) foreign.computeIfAbsent(l.getFeeItem().getId(), k -> new TreeMap<>()).merge(l.getInstalment(), l.amountFor(true), BigDecimal::add);
        }
        List<Map<String, Object>> invs = jdbc.queryForList("""
                select i.id, i.invoice_no, i.payer_name from invoices i join fee_structures s on s.id = i.fee_structure_id
                where i.purpose = ? and i.status not in ('CANCELLED', 'CREDITED')
                  and s.academic_year_id = ? and s.programme_id = ? and s.year_of_study = ?
                  and coalesce(s.intake_id, 0) = ? and coalesce(s.student_category_id, 0) = ?
                order by i.invoice_no""", AnnualBillingService.PURPOSE, f.getAcademicYear().getId(), f.getProgramme().getId(), f.getYearOfStudy(),
                f.getIntakeId() == null ? 0L : f.getIntakeId(), f.getStudentCategoryId() == null ? 0L : f.getStudentCategoryId());
        int changed = 0, same = 0;
        List<Skipped> skipped = new ArrayList<>();
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        var progressItems = invs;
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (Map<String, Object> inv : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            long id = ((Number) inv.get("id")).longValue();
            String no = (String) inv.get("invoice_no"), payer = (String) inv.get("payer_name");
            List<Line> lines = jdbc.query("""
                    select id, fee_item_id, fee_item_code, description, amount, paid_amount, priority, instalment from invoice_lines
                    where invoice_id = ? and fee_item_id is not null order by fee_item_id, instalment, id""",
                    (rs, n) -> new Line(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                            rs.getShort(7), rs.getShort(8)), id);
            Map<Long, List<Line>> byItem = new LinkedHashMap<>();
            lines.forEach(l -> byItem.computeIfAbsent(l.itemId(), k -> new ArrayList<>()).add(l));
            Map<Long, TreeMap<Short, BigDecimal>> plan = matches(byItem, local) ? local : matches(byItem, foreign) ? foreign : null;
            if (plan == null) {
                skipped.add(new Skipped(no, payer, "its fee items or amounts differ from this structure (a discount, waiver or another version)"));
                continue;
            }
            boolean differs = false;
            for (Map.Entry<Long, List<Line>> e : byItem.entrySet()) {
                TreeMap<Short, BigDecimal> want = plan.get(e.getKey());
                TreeMap<Short, BigDecimal> have = new TreeMap<>();
                e.getValue().forEach(l -> have.merge(l.instalment(), l.amount(), BigDecimal::add));
                if (!same(have, want)) differs = true;
            }
            if (!differs) {
                same++;
                continue;
            }
            changed++;
            if (!apply) continue;
            for (Map.Entry<Long, List<Line>> e : byItem.entrySet()) recut(id, e.getValue(), plan.get(e.getKey()));
            jdbc.update("update invoices set fee_structure_id = ? where id = ?", f.getId(), id);
        }
        if (apply && changed > 0) {
            audit.record("INSTALMENTS_APPLIED_TO_INVOICES", "FeeStructure", f.getId(), Map.of("structure", label(f), "invoices", changed,
                    "skipped", skipped.size(), "by", CurrentUser.name()));
        }
        return new Result(f.getId(), label(f), apply, invs.size(), changed, same, skipped.size() > 500 ? skipped.subList(0, 500) : skipped);
    }

    private static String label(FeeStructure f) {
        return f.getProgramme().getCode() + " year " + f.getYearOfStudy() + " " + f.getAcademicYear().getCode() + " v" + f.getStructureVersion();
    }

    private static boolean matches(Map<Long, List<Line>> byItem, Map<Long, TreeMap<Short, BigDecimal>> plan) {
        if (!byItem.keySet().equals(plan.keySet())) return false;
        for (Map.Entry<Long, List<Line>> e : byItem.entrySet()) {
            BigDecimal have = e.getValue().stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal want = plan.get(e.getKey()).values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (have.compareTo(want) != 0) return false;
        }
        return true;
    }

    private static boolean same(TreeMap<Short, BigDecimal> a, TreeMap<Short, BigDecimal> b) {
        if (!a.keySet().equals(b.keySet())) return false;
        for (Short k : a.keySet()) if (a.get(k).compareTo(b.get(k)) != 0) return false;
        return true;
    }

    /** One fee item's lines re-cut to the plan; what was paid fills the earliest instalment first, and the allocations follow. */
    private void recut(long invoiceId, List<Line> old, TreeMap<Short, BigDecimal> want) {
        Line first = old.get(0);
        List<Alloc> allocs = new ArrayList<>();
        for (Line l : old) {
            allocs.addAll(jdbc.query("select id, payment_id, invoice_line_id, amount from payment_allocations where invoice_line_id = ? order by id",
                    (rs, n) -> new Alloc(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4)), l.id()));
        }
        BigDecimal paid = old.stream().map(Line::paid).reduce(BigDecimal.ZERO, BigDecimal::add);
        // the new lines: reuse the old ones in instalment order, add or remove the rest
        List<Long> ids = new ArrayList<>();
        int k = 0;
        for (Map.Entry<Short, BigDecimal> w : want.entrySet()) {
            long lineId;
            if (k < old.size()) {
                lineId = old.get(k).id();
                jdbc.update("update invoice_lines set amount = ?, instalment = ?, paid_amount = 0 where id = ?", w.getValue(), w.getKey(), lineId);
            } else {
                lineId = jdbc.queryForObject("""
                        insert into invoice_lines (tenant_id, invoice_id, fee_item_code, description, amount, fee_item_id, paid_amount, priority, instalment)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, 0, ?, ?) returning id""", Long.class,
                        invoiceId, first.code(), first.description(), w.getValue(), first.itemId(), first.priority(), w.getKey());
            }
            ids.add(lineId);
            k++;
        }
        // allocations: cleared, then laid again over the new lines in instalment order
        for (Alloc a : allocs) jdbc.update("delete from payment_allocations where id = ?", a.id());
        List<BigDecimal> room = new ArrayList<>(want.values());
        int at = 0;
        BigDecimal[] filled = new BigDecimal[ids.size()];
        java.util.Arrays.fill(filled, BigDecimal.ZERO);
        for (Alloc a : allocs) {
            BigDecimal left = a.amount();
            while (left.signum() > 0 && at < ids.size()) {
                BigDecimal free = room.get(at).subtract(filled[at]);
                if (free.signum() <= 0) {
                    at++;
                    continue;
                }
                BigDecimal put = left.min(free);
                jdbc.update("insert into payment_allocations (tenant_id, payment_id, invoice_line_id, amount) values (cims_current_tenant(), ?, ?, ?)",
                        a.paymentId(), ids.get(at), put);
                filled[at] = filled[at].add(put);
                left = left.subtract(put);
            }
            if (left.signum() > 0) {   // cannot happen when the totals match; kept on the last line rather than lost
                jdbc.update("insert into payment_allocations (tenant_id, payment_id, invoice_line_id, amount) values (cims_current_tenant(), ?, ?, ?)",
                        a.paymentId(), ids.get(ids.size() - 1), left);
                filled[ids.size() - 1] = filled[ids.size() - 1].add(left);
            }
        }
        BigDecimal byAllocs = java.util.Arrays.stream(filled).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (byAllocs.compareTo(paid) != 0) {
            // paid recorded without allocations (older data): fill by amount, earliest instalment first
            java.util.Arrays.fill(filled, BigDecimal.ZERO);
            BigDecimal left = paid;
            for (int i = 0; i < ids.size() && left.signum() > 0; i++) {
                filled[i] = left.min(room.get(i));
                left = left.subtract(filled[i]);
            }
        }
        for (int i = 0; i < ids.size(); i++) jdbc.update("update invoice_lines set paid_amount = ? where id = ?", filled[i], ids.get(i));
        for (int i = want.size(); i < old.size(); i++) jdbc.update("delete from invoice_lines where id = ?", old.get(i).id());
    }
}
