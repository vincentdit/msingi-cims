package tz.co.msingi.cims.finance.adjustments;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tz.co.msingi.cims.finance.service.InvoicePaidEvent;

/**
 * b245: when the fee of an approved waiver, discount, scholarship, refund, write-off or payment transfer is paid, the request is applied.
 * It runs once the payment has committed, in its own transaction: if the request no longer fits (e.g. the invoice was paid meanwhile),
 * the payment stands and the bursary sees why on the request.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RequestFeeOnPaid {

    private final AdjustmentService adjustments;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPaid(InvoicePaidEvent e) {
        if (!AdjustmentService.FEE_PURPOSE.equals(e.purpose()) || e.referenceId() == null) return;
        try {
            adjustments.feePaid(e.referenceId());
        } catch (RuntimeException ex) {
            log.warn("Request {} not applied after its fee was paid: {}", e.referenceId(), ex.getMessage());
        }
    }
}
