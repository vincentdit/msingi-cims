package tz.co.msingi.cims.finance.adjustments;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.InvoiceRepository;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.graduation.ClearanceCompletedEvent;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Caution money back at clearance (b196). When a student's clearance is complete, CIMS raises a refund of the caution money paid (fee
 * items of category CAUTION), one per invoice it was paid on. Like other refunds CIMS raises, it waits for the bursary: to keep back
 * damages, the request is rejected with the reason and a refund of the rest is recorded. Raised once per clearance.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CautionRefundOnClearance {

    private final AdjustmentService adjustments;
    private final AdjustmentRepository requests;
    private final InvoiceRepository invoices;
    private final StudentRepository students;
    private final JdbcTemplate jdbc;

    @EventListener
    public void onCleared(ClearanceCompletedEvent e) {
        if (requests.existsByOriginAndOriginId(FinanceAdjustment.Origin.CLEARANCE, e.clearanceId())) return;
        Student s = students.findById(e.studentId()).orElse(null);
        if (s == null) return;
        // caution paid on each of the student's live invoices
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select i.id as invoice_id, coalesce(sum(l.paid_amount), 0) as paid
                from invoices i join invoice_lines l on l.invoice_id = i.id join fee_items f on f.id = l.fee_item_id
                where i.payer_type = 'STUDENT' and i.payer_id = ? and i.status not in ('CANCELLED', 'CREDITED') and f.category = 'CAUTION'
                group by i.id having coalesce(sum(l.paid_amount), 0) > 0 order by i.id""", s.getId());
        for (Map<String, Object> r : rows) {
            Invoice inv = invoices.findById(((Number) r.get("invoice_id")).longValue()).orElse(null);
            if (inv == null) continue;
            BigDecimal amount = ((BigDecimal) r.get("paid")).min(adjustments.refundableFrom(inv));
            if (amount.signum() <= 0) continue;
            adjustments.raise(FinanceAdjustment.Kind.REFUND, s, inv, amount,
                    "Caution money paid on " + inv.getInvoiceNo() + ", to be returned now that the student's clearance is complete. "
                            + "To keep back damages, reject this request with the reason and record a refund of the rest.",
                    "Clearance completed", FinanceAdjustment.Origin.CLEARANCE, e.clearanceId(), 0L, "CIMS (clearance)");
            log.info("Caution refund of TZS {} raised for {} on {}", amount, s.getRegistrationNo(), inv.getInvoiceNo());
        }
    }
}
