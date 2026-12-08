package tz.co.msingi.cims.finance.adjustments;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public final class AdjustmentDtos {

    private AdjustmentDtos() {
    }

    /** amount may be left out for a discount or scholarship with a scheme: it is worked out from the scheme. */
    public record AdjustmentRequest(@NotNull FinanceAdjustment.Kind kind, Long studentId, @Size(max = 40) String registrationNo, Long invoiceId,
                                    @DecimalMin("1") BigDecimal amount, @NotBlank @Size(min = 10, max = 1000) String reason,
                                    @NotBlank @Size(max = 300) String evidenceRef, Long schemeId, Long paymentId, Long targetInvoiceId,
                                    @jakarta.validation.constraints.Pattern(regexp = "STUDENT|SPONSOR|CUSTOMER") String feePayerType, Long feePayerId) {
        public AdjustmentRequest(FinanceAdjustment.Kind kind, Long studentId, String registrationNo, Long invoiceId, BigDecimal amount,
                                 String reason, String evidenceRef) {
            this(kind, studentId, registrationNo, invoiceId, amount, reason, evidenceRef, null, null, null, null, null);
        }

        public AdjustmentRequest(FinanceAdjustment.Kind kind, Long studentId, String registrationNo, Long invoiceId, BigDecimal amount,
                                 String reason, String evidenceRef, Long schemeId) {
            this(kind, studentId, registrationNo, invoiceId, amount, reason, evidenceRef, schemeId, null, null, null, null);
        }
    }

    /** b196: a payment of the student's that can be moved to another invoice (movable false with the reason when it cannot). */
    public record PaymentOption(Long id, String receiptNo, OffsetDateTime paidAt, BigDecimal amount, String invoiceNo, String channel,
                                boolean movable, String why) {
    }

    /** b196: the invoice a payment is to be moved to, found by its invoice number or control number. */
    public record InvoiceLookup(Long id, String invoiceNo, String payerType, String payerName, String description, BigDecimal total,
                                BigDecimal balance, String status) {
    }

    public record SchemeRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "[A-Z0-9_\\-]{2,20}") String code,
                                @NotBlank @Size(max = 150) String name, @NotNull FinanceAdjustment.Kind kind,
                                @NotBlank @jakarta.validation.constraints.Pattern(regexp = "PERCENT|FIXED") String basis,
                                @NotNull @DecimalMin("0.01") BigDecimal value, @Size(max = 20) String feeCategory,
                                @Size(max = 500) String description, boolean active) {
    }

    public record SchemeView(Long id, String code, String name, String kind, String basis, BigDecimal value, String feeCategory,
                             String description, boolean active) {
    }

    public record DecisionRequest(@Size(max = 1000) String note) {
    }

    public record PaidRequest(@NotBlank @Size(max = 100) String reference) {
    }

    /** requestFees (b245): the fee per kind (WAIVER, DISCOUNT, SCHOLARSHIP, REFUND, WRITE_OFF, TRANSFER), 0 for none. */
    public record SettingsView(BigDecimal approvalThreshold, java.util.Map<String, BigDecimal> requestFees, boolean payerInvoiceRequired) {
    }

    public record AdjustmentView(Long id, String adjustmentNo, String kind, Long studentId, String registrationNo, String studentName,
                                 Long invoiceId, String invoiceNo, BigDecimal amount, String reason, String evidenceRef, String status,
                                 boolean needsSecondLevel, String requestedByName, OffsetDateTime requestedAt, String firstByName,
                                 OffsetDateTime firstAt, String secondByName, OffsetDateTime secondAt, String decisionNote, String documentNo,
                                 String paidReference, OffsetDateTime paidAt, String waitingFor, boolean canApprove, boolean canReject,
                                 boolean canMarkPaid, Long schemeId, String schemeName, String origin, String receiptNo,
                                 String targetInvoiceNo, String targetPayerName, BigDecimal fee, String feeInvoiceNo, String feeControlNo,
                                 boolean feePaid, String applyError, boolean canApplyNow, String feePayerType, String feePayerName) {
    }

    /** What can be waived or refunded for a student: open invoices and credit. */
    public record StudentOptions(Long studentId, String registrationNo, String name, BigDecimal credit, BigDecimal refundable,
                                 List<InvoiceOption> invoices, String status, boolean canWriteOff, List<PaymentOption> payments) {
    }

    /** An invoice of the student: what can be waived on it, and what paid on it can be refunded. */
    public record InvoiceOption(Long id, String invoiceNo, String description, BigDecimal balance, BigDecimal waivable, BigDecimal paid,
                                BigDecimal refundable) {
    }
}
