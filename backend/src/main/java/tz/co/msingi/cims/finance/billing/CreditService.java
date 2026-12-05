package tz.co.msingi.cims.finance.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.InvoiceRepository;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.PaymentRepository;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.platform.audit.AuditService;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Credit used on the next invoice (b196). Money paid beyond an invoice's balance is held as credit on the payment. When the same payer
 * has an invoice with something still to pay, the credit pays it: oldest due first, never what a sponsor is to pay or what a waiver
 * waiting for approval would take, and never credit kept for a refund request that is waiting. Each use is an internal posting
 * (channel CREDIT) on the invoice, naming the receipts the credit came from; the cash itself was counted when it was received.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CreditService {

    static final String CHANNEL = "CREDIT";
    private static final Set<Invoice.Status> OPEN = EnumSet.of(Invoice.Status.ISSUED, Invoice.Status.PARTIALLY_PAID);

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final BillingService billing;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /**
     * Every morning, before the fee reminders: credit held by payers who also have an invoice to pay (credit from before b196, or
     * credit that could not be used when it arose). Each payer in its own transaction.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> payersToSweep() {
        return jdbc.queryForList("""
                select distinct i.payer_type, i.payer_id from payments p join invoices i on i.id = p.invoice_id
                where p.unallocated_amount > 0 and i.payer_type in ('STUDENT', 'APPLICANT', 'CUSTOMER')
                  and exists (select 1 from invoices o where o.payer_type = i.payer_type and o.payer_id = i.payer_id
                              and o.status in ('ISSUED', 'PARTIALLY_PAID') and o.total_amount > o.paid_amount)""");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BigDecimal applyInNewTransaction(Invoice.PayerType type, Long payerId) {
        return apply(type, payerId);
    }

    /** Uses the payer's credit on their open invoices; returns how much was used. */
    @Transactional
    public BigDecimal apply(Invoice.PayerType type, Long payerId) {
        if (type == null || payerId == null || type == Invoice.PayerType.SPONSOR) return BigDecimal.ZERO;
        List<Invoice> all = invoices.findByPayerTypeAndPayerIdOrderByCreatedAtDesc(type, payerId);
        if (all.size() < 1) return BigDecimal.ZERO;
        List<Payment> withCredit = payments.findByInvoiceIdInOrderByPaidAtAsc(all.stream().map(Invoice::getId).toList()).stream()
                .filter(p -> p.getUnallocatedAmount().signum() > 0).sorted(Comparator.comparing(Payment::getPaidAt)).toList();
        BigDecimal credit = withCredit.stream().map(Payment::getUnallocatedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal available = credit.subtract(keptForRefunds(type, payerId));
        if (available.signum() <= 0) return BigDecimal.ZERO;
        List<Invoice> open = new ArrayList<>(all.stream().filter(i -> OPEN.contains(i.getStatus()) && i.balance().signum() > 0).toList());
        open.sort(Comparator.comparing(Invoice::getDueDate, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(Invoice::getId));
        BigDecimal used = BigDecimal.ZERO;
        for (Invoice inv : open) {
            if (available.signum() <= 0) break;
            BigDecimal room = inv.balance().subtract(invoices.sponsorPending(inv.getId())).subtract(waitingWaivers(inv.getId()));
            BigDecimal take = room.min(available);
            if (take.signum() <= 0) continue;
            List<String> from = new ArrayList<>();
            BigDecimal left = take;
            for (Payment p : withCredit) {
                if (left.signum() == 0) break;
                BigDecimal t = p.getUnallocatedAmount().min(left);
                if (t.signum() <= 0) continue;
                p.setUnallocatedAmount(p.getUnallocatedAmount().subtract(t));
                left = left.subtract(t);
                if (p.getReceiptNo() != null) from.add(p.getReceiptNo());
            }
            payments.saveAll(withCredit);
            payments.flush();
            String ref = "Credit from " + String.join(", ", from);
            billing.postDirect(inv, take, Payment.Source.INTERNAL, CHANNEL, ref, null, OffsetDateTime.now());
            audit.record("CREDIT_APPLIED", "Invoice", inv.getId(), Map.of("invoiceNo", inv.getInvoiceNo(), "amount", take, "from", String.join(", ", from)));
            log.info("Credit of TZS {} used on invoice {}", take, inv.getInvoiceNo());
            available = available.subtract(take);
            used = used.add(take);
        }
        return used;
    }

    /** Credit a refund request waiting for approval will pay out (a refund of credit, not of an invoice's payment). */
    private BigDecimal keptForRefunds(Invoice.PayerType type, Long payerId) {
        if (type != Invoice.PayerType.STUDENT) return BigDecimal.ZERO;
        BigDecimal v = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from finance_adjustments
                where student_id = ? and kind = 'REFUND' and invoice_id is null and status in ('PENDING', 'ENDORSED')""", BigDecimal.class, payerId);
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Waivers, discounts, scholarships and write-offs of the invoice waiting for approval. */
    private BigDecimal waitingWaivers(Long invoiceId) {
        BigDecimal v = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from finance_adjustments
                where invoice_id = ? and kind in ('WAIVER', 'DISCOUNT', 'SCHOLARSHIP', 'WRITE_OFF') and status in ('PENDING', 'ENDORSED')""",
                BigDecimal.class, invoiceId);
        return v == null ? BigDecimal.ZERO : v;
    }
}
