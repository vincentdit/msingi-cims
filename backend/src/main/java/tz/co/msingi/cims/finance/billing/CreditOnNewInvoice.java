package tz.co.msingi.cims.finance.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.PaymentRepository;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.service.InvoiceCreatedEvent;
import tz.co.msingi.cims.finance.service.PaymentPostedEvent;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

/**
 * b196: after an invoice is raised, or a payment leaves credit, the payer's credit is used on their open invoices. It runs once the
 * raising or the payment has committed, in its own transaction: if it fails, the invoice and the payment stand and the credit waits for
 * the next invoice or payment.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CreditOnNewInvoice {

    private final CreditService credit;
    private final TenantRepository tenants;
    private final PaymentRepository payments;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onInvoice(InvoiceCreatedEvent e) {
        run(e.tenantId(), e.payerType(), e.payerId(), null);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPayment(PaymentPostedEvent e) {
        Long tenantId = TenantContext.currentTenantIdOrNull();
        if (tenantId == null || e.payerType() == null) return;
        Invoice.PayerType type;
        try {
            type = Invoice.PayerType.valueOf(e.payerType());
        } catch (IllegalArgumentException x) {
            return;
        }
        run(tenantId, type, e.payerId(), e.paymentId());
    }

    private void run(Long tenantId, Invoice.PayerType type, Long payerId, Long paymentId) {
        if (tenantId == null || type == Invoice.PayerType.SPONSOR) return;
        try {
            var tenant = tenants.findById(tenantId).orElse(null);
            if (tenant == null) return;
            TenantContext.callAs(new TenantContext.TenantInfo(tenant.getId(), tenant.getCode()), () -> {
                // a payment that left nothing over changes nothing
                if (paymentId != null && payments.findById(paymentId).map(p -> p.getUnallocatedAmount().signum() <= 0).orElse(true)) return null;
                return credit.applyInNewTransaction(type, payerId);
            });
        } catch (RuntimeException ex) {
            log.warn("Credit of {} {} not used now: {}", type, payerId, ex.getMessage());
        }
    }
}
