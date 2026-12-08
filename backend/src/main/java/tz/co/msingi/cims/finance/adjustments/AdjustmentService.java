package tz.co.msingi.cims.finance.adjustments;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.AdjustmentRequest;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.AdjustmentView;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.InvoiceOption;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.SchemeRequest;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.SchemeView;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.SettingsView;
import tz.co.msingi.cims.finance.adjustments.AdjustmentDtos.StudentOptions;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.InvoiceRepository;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.PaymentRepository;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.Year;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Waivers and refunds (BP-17 steps 3-4, FR-FIN-08/10). The Accountant records the request with its evidence; policy checks keep a
 * waiver within what the student still owes on the invoice and a refund within the student's credit. The Bursar approves; above the
 * institution's threshold the Principal approves as well (two levels), and nobody approves their own request or both levels. An
 * approved waiver becomes a credit note posted to the invoice; an approved refund becomes a refund voucher that uses up the credit, and
 * the Accountant records when it is paid out. The student is told by SMS; everything is in the audit trail.
 */
@Service
@RequiredArgsConstructor
public class AdjustmentService {

    static final BigDecimal DEFAULT_THRESHOLD = new BigDecimal("500000");
    private static final Set<Invoice.Status> VOID = EnumSet.of(Invoice.Status.CANCELLED, Invoice.Status.CREDITED);
    private static final Set<FinanceAdjustment.Status> OPEN = EnumSet.of(FinanceAdjustment.Status.PENDING, FinanceAdjustment.Status.ENDORSED,
            FinanceAdjustment.Status.FEE_DUE);
    /** b245: the invoice purpose of a request fee. */
    public static final String FEE_PURPOSE = "REQUEST_FEES";
    private static final Map<FinanceAdjustment.Kind, String> FEE_COLUMN = Map.of(FinanceAdjustment.Kind.WAIVER, "fee_waiver",
            FinanceAdjustment.Kind.DISCOUNT, "fee_discount", FinanceAdjustment.Kind.SCHOLARSHIP, "fee_scholarship", FinanceAdjustment.Kind.REFUND, "fee_refund",
            FinanceAdjustment.Kind.WRITE_OFF, "fee_write_off", FinanceAdjustment.Kind.TRANSFER, "fee_transfer");

    private final AdjustmentRepository adjustments;
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final StudentRepository students;
    private final BillingService billing;
    private final NumberSequenceService sequences;
    private final Messaging messaging;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final tz.co.msingi.cims.finance.domain.FinanceRepositories.PaymentAllocationRepository allocations;
    private final tz.co.msingi.cims.finance.domain.FinanceRepositories.ControlNumberRepository controlNumbers;

    /** b196: a debt is written off only for a student who has left: never for one still studying, admitted, postponed or suspended. */
    static final Set<Student.Status> LEFT = EnumSet.of(Student.Status.DISCONTINUED, Student.Status.WITHDRAWN, Student.Status.DECEASED,
            Student.Status.COMPLETED, Student.Status.GRADUATED);

    // ------------------------------------------------------------------ settings

    @Transactional(readOnly = true)
    public SettingsView settings() {
        Map<String, BigDecimal> fees = new java.util.LinkedHashMap<>();
        for (FinanceAdjustment.Kind k : FinanceAdjustment.Kind.values()) fees.put(k.name(), fee(k));
        return new SettingsView(threshold(), fees, payerRequired());
    }

    /** b247: whether every request recorded by the bursary is first invoiced, for its whole amount, to a payer other than the student. */
    boolean payerRequired() {
        return jdbc.queryForList("select payer_invoice_required from finance_settings", Boolean.class).stream().findFirst().orElse(false);
    }

    public SettingsView updateSettings(BigDecimal threshold) {
        return updateSettings(threshold, null, null);
    }

    /** The approval threshold and (b245) the request fee per kind; a kind left out keeps its fee. */
    @Transactional
    public SettingsView updateSettings(BigDecimal threshold, Map<String, BigDecimal> requestFees, Boolean payerInvoiceRequired) {
        if (!has(Role.INSTITUTION_ADMIN, Role.BURSAR)) throw new AccessDeniedException("Only the Bursar sets the approval threshold");
        if (threshold == null || threshold.signum() < 0) throw new BusinessRuleException("INVALID_SETTING", "The threshold cannot be negative");
        int n = jdbc.update("update finance_settings set approval_threshold = ?, updated_at = now()", threshold);
        if (n == 0) jdbc.update("insert into finance_settings (tenant_id, approval_threshold) values (cims_current_tenant(), ?)", threshold);
        Map<String, Object> changed = new java.util.LinkedHashMap<>(Map.of("approvalThreshold", threshold));
        if (requestFees != null) {
            for (Map.Entry<String, BigDecimal> e : requestFees.entrySet()) {
                FinanceAdjustment.Kind k;
                try {
                    k = FinanceAdjustment.Kind.valueOf(e.getKey());
                } catch (IllegalArgumentException x) {
                    throw new BusinessRuleException("INVALID_SETTING", "Unknown kind of request: " + e.getKey());
                }
                BigDecimal v = e.getValue() == null ? BigDecimal.ZERO : e.getValue().setScale(0, RoundingMode.HALF_UP);
                if (v.signum() < 0) throw new BusinessRuleException("INVALID_SETTING", "A request fee cannot be negative");
                jdbc.update("update finance_settings set " + FEE_COLUMN.get(k) + " = ?, updated_at = now()", v);
                changed.put("fee" + k.name(), v);
            }
        }
        if (payerInvoiceRequired != null) {
            jdbc.update("update finance_settings set payer_invoice_required = ?, updated_at = now()", payerInvoiceRequired);
            changed.put("payerInvoiceRequired", payerInvoiceRequired);
        }
        audit.record("FINANCE_SETTINGS_UPDATED", "FinanceSettings", null, changed);
        return settings();
    }

    /** b246: who is invoiced the request fee, if not the student: an active sponsor or customer (e.g. a parent). */
    private void feePayer(FinanceAdjustment a, AdjustmentRequest req) {
        String type = req.feePayerType();
        if (type == null || type.equals("STUDENT")) {
            // b247: the request is paid for by someone other than the student before it is applied
            if (payerRequired()) throw new BusinessRuleException("PAYER_REQUIRED", "Choose who pays for this request: a sponsor or another payer such as a parent (not the student)");
            return;
        }
        if (req.feePayerId() == null) throw new BusinessRuleException("PAYER_REQUIRED", "Choose who pays");
        if (payer(type, req.feePayerId()) == null) throw new BusinessRuleException("PAYER_UNKNOWN", "That " + type.toLowerCase() + " is not active");
        a.setFeePayerType(type);
        a.setFeePayerId(req.feePayerId());
    }

    /** b246: an active sponsor's or customer's name, phone and email (null when there is none). */
    private String[] payer(String type, Long id) {
        String sql = "SPONSOR".equals(type) ? "select name, contact_phone, contact_email from sponsors where id = ? and active"
                : "select name, phone, email from customers where id = ? and active";
        return jdbc.query(sql, (rs, i) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3)}, id).stream().findFirst().orElse(null);
    }

    /** b245: the fee for a kind of request (0 when there is none). */
    BigDecimal fee(FinanceAdjustment.Kind k) {
        return jdbc.queryForList("select " + FEE_COLUMN.get(k) + " from finance_settings", BigDecimal.class).stream().findFirst().orElse(BigDecimal.ZERO);
    }

    BigDecimal threshold() {
        return jdbc.queryForList("select approval_threshold from finance_settings", BigDecimal.class).stream().findFirst().orElse(DEFAULT_THRESHOLD);
    }

    // ------------------------------------------------------------------ requests (BP-17 step 3)

    /** The student's open invoices with what can still be waived, and the credit that can be refunded. */
    @Transactional(readOnly = true)
    public StudentOptions options(Long studentId, String registrationNo) {
        Student s = student(studentId, registrationNo);
        List<InvoiceOption> open = invoices.findByPayerTypeAndPayerIdOrderByCreatedAtDesc(Invoice.PayerType.STUDENT, s.getId()).stream()
                .filter(i -> !VOID.contains(i.getStatus()) && (i.balance().signum() > 0 || i.getPaidAmount().signum() > 0))
                .map(i -> new InvoiceOption(i.getId(), i.getInvoiceNo(), i.getDescription(), i.balance(), waivable(i), i.getPaidAmount(),
                        refundableFrom(i))).toList();
        BigDecimal credit = credit(s.getId());
        List<AdjustmentDtos.PaymentOption> pays = studentPayments(s.getId()).stream().filter(p -> p.getSource() != Payment.Source.INTERNAL)
                .sorted(Comparator.comparing(Payment::getPaidAt).reversed())
                .map(p -> {
                    String why = whyNotMovable(p);
                    return new AdjustmentDtos.PaymentOption(p.getId(), p.getReceiptNo(), p.getPaidAt(), p.getAmount(), p.getInvoice().getInvoiceNo(),
                            p.getChannel(), why == null, why);
                }).toList();
        return new StudentOptions(s.getId(), s.getRegistrationNo(), s.fullName(), credit, refundable(s.getId(), credit), open,
                s.getStatus().name(), LEFT.contains(s.getStatus()), pays);
    }

    /** Why a payment cannot be moved, or null when it can. */
    private String whyNotMovable(Payment p) {
        if (p.getSource() == Payment.Source.INTERNAL) return "Not money received";
        if (adjustments.existsByPaymentIdAndStatusIn(p.getId(), OPEN)) return "A transfer of it is waiting for approval";
        BigDecimal allocated = allocations.findByPaymentIdIn(List.of(p.getId())).stream().map(x -> x.getAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (allocated.add(p.getUnallocatedAmount()).compareTo(p.getAmount()) != 0) return "Part of it was refunded or used as credit";
        return null;
    }

    /** b196: the invoice a payment is meant for, by its invoice number or the control number (or payment reference) it was given. */
    @Transactional(readOnly = true)
    public AdjustmentDtos.InvoiceLookup findInvoice(String ref) {
        String r = ref == null ? "" : ref.trim();
        if (r.isEmpty()) throw new BusinessRuleException("REF_REQUIRED", "Give the invoice number or control number");
        Invoice inv = invoices.findByInvoiceNoIgnoreCase(r)
                .or(() -> controlNumbers.findByControlNo(r).map(cn -> cn.getInvoice()))
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_INVOICE", "No invoice or control number " + r));
        return new AdjustmentDtos.InvoiceLookup(inv.getId(), inv.getInvoiceNo(), inv.getPayerType().name(), inv.getPayerName(), inv.getDescription(),
                inv.getTotalAmount(), inv.balance(), inv.getStatus().name());
    }

    /** b196: moving a payment paid to the wrong invoice; the whole payment moves once approved. */
    private AdjustmentView requestTransfer(AdjustmentRequest req, Student s) {
        if (req.paymentId() == null) throw new BusinessRuleException("PAYMENT_REQUIRED", "Choose the payment to move");
        if (req.targetInvoiceId() == null) throw new BusinessRuleException("INVOICE_REQUIRED", "Give the invoice the payment was meant for");
        Payment p = payments.findById(req.paymentId()).orElseThrow(() -> new NotFoundException("Payment", req.paymentId()));
        Invoice from = p.getInvoice();
        if (from.getPayerType() != Invoice.PayerType.STUDENT || !from.getPayerId().equals(s.getId())) {
            throw new BusinessRuleException("NOT_STUDENTS_PAYMENT", "That payment is not on " + s.getRegistrationNo() + "'s invoices");
        }
        String why = whyNotMovable(p);
        if (why != null) throw new BusinessRuleException("NOT_MOVABLE", "Receipt " + p.getReceiptNo() + " cannot be moved: " + why.toLowerCase());
        Invoice to = invoices.findById(req.targetInvoiceId()).orElseThrow(() -> new NotFoundException("Invoice", req.targetInvoiceId()));
        if (to.getId().equals(from.getId())) throw new BusinessRuleException("SAME_INVOICE", "The payment is already on " + to.getInvoiceNo());
        if (VOID.contains(to.getStatus())) throw new BusinessRuleException("INVOICE_VOID", to.getInvoiceNo() + " is cancelled");
        FinanceAdjustment a = new FinanceAdjustment();
        a.setAdjustmentNo(number("ADJ"));
        a.setKind(FinanceAdjustment.Kind.TRANSFER);
        a.setStudentId(s.getId());
        a.setInvoiceId(from.getId());
        a.setPaymentId(p.getId());
        feePayer(a, req);
        a.setTargetInvoiceId(to.getId());
        a.setAmount(p.getAmount());
        a.setReason(req.reason().trim());
        a.setEvidenceRef(req.evidenceRef().trim());
        a.setRequestedById(CurrentUser.requireId());
        a.setRequestedByName(CurrentUser.name());
        a.setRequestedAt(OffsetDateTime.now());
        adjustments.saveAndFlush(a);
        audit.record("TRANSFER_REQUESTED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "receiptNo", String.valueOf(p.getReceiptNo()),
                "from", from.getInvoiceNo(), "to", to.getInvoiceNo(), "amount", p.getAmount()));
        return view(a);
    }

    @Transactional
    public AdjustmentView request(AdjustmentRequest req) {
        if (!has(Role.INSTITUTION_ADMIN, Role.BURSAR, Role.ACCOUNTANT)) throw new AccessDeniedException("Only the bursary records waivers and refunds");
        Student s = student(req.studentId(), req.registrationNo());
        if (req.kind() == FinanceAdjustment.Kind.TRANSFER) return requestTransfer(req, s);
        if (req.kind() == FinanceAdjustment.Kind.WRITE_OFF && !LEFT.contains(s.getStatus())) {
            throw new BusinessRuleException("STILL_STUDYING", s.getRegistrationNo() + " is " + s.getStatus().name().toLowerCase()
                    + ": a debt is written off only for a student who has left (discontinued, withdrawn, deceased, completed or graduated)");
        }
        SchemeView scheme = null;
        if (req.schemeId() != null) {
            scheme = scheme(req.schemeId());
            if (!scheme.active()) throw new BusinessRuleException("SCHEME_INACTIVE", scheme.name() + " is no longer offered");
            if (!scheme.kind().equals(req.kind().name())) throw new BusinessRuleException("SCHEME_KIND", scheme.name() + " is a " + scheme.kind().toLowerCase());
        } else if (req.kind() == FinanceAdjustment.Kind.SCHOLARSHIP) {
            throw new BusinessRuleException("SCHEME_REQUIRED", "Choose the scholarship scheme");
        }
        if (req.amount() == null && scheme == null) throw new BusinessRuleException("AMOUNT_REQUIRED", "Give the amount");
        BigDecimal amount = req.amount() == null ? null : req.amount().setScale(2, RoundingMode.HALF_UP);
        Invoice inv = null;
        if (req.kind() == FinanceAdjustment.Kind.REFUND && req.invoiceId() != null) {
            inv = invoices.findById(req.invoiceId()).orElseThrow(() -> new NotFoundException("Invoice", req.invoiceId()));
            if (inv.getPayerType() != Invoice.PayerType.STUDENT || !inv.getPayerId().equals(s.getId())) {
                throw new BusinessRuleException("NOT_STUDENTS_INVOICE", "That invoice is not " + s.getRegistrationNo() + "'s");
            }
            BigDecimal room = refundableFrom(inv);
            if (amount.compareTo(room) > 0) {
                throw new BusinessRuleException("REFUND_TOO_LARGE", room.signum() == 0 ? "Nothing paid on " + inv.getInvoiceNo() + " is left to refund"
                        : "At most TZS " + tzs(room) + " paid on " + inv.getInvoiceNo() + " can be refunded");
            }
        } else if (req.kind() != FinanceAdjustment.Kind.REFUND) {
            if (req.invoiceId() == null) throw new BusinessRuleException("INVOICE_REQUIRED", "Choose the invoice");
            inv = invoices.findById(req.invoiceId()).orElseThrow(() -> new NotFoundException("Invoice", req.invoiceId()));
            if (inv.getPayerType() != Invoice.PayerType.STUDENT || !inv.getPayerId().equals(s.getId())) {
                throw new BusinessRuleException("NOT_STUDENTS_INVOICE", "That invoice is not " + s.getRegistrationNo() + "'s");
            }
            if (VOID.contains(inv.getStatus())) throw new BusinessRuleException("INVOICE_VOID", "That invoice is cancelled");
            BigDecimal room = waivable(inv);
            if (scheme != null) {
                BigDecimal computed = schemeAmount(scheme, inv).min(room);
                if (computed.signum() <= 0) {
                    throw new BusinessRuleException("NOTHING_TO_DISCOUNT", scheme.name() + " gives nothing on " + inv.getInvoiceNo()
                            + (scheme.feeCategory() == null ? "" : " (it covers only " + scheme.feeCategory().toLowerCase() + " fees)"));
                }
                amount = computed;
            }
            if (amount.compareTo(room) > 0) {
                throw new BusinessRuleException("WAIVER_TOO_LARGE", "At most TZS " + tzs(room) + " of " + inv.getInvoiceNo()
                        + " can be credited (what the student still owes, less sponsor shares and other requests waiting)");
            }
        } else {
            BigDecimal room = refundable(s.getId(), credit(s.getId()));
            if (amount.compareTo(room) > 0) {
                throw new BusinessRuleException("REFUND_TOO_LARGE", room.signum() == 0 ? s.getRegistrationNo() + " has no credit to refund"
                        : "At most TZS " + tzs(room) + " of " + s.getRegistrationNo() + "'s credit can be refunded");
            }
        }
        FinanceAdjustment a = new FinanceAdjustment();
        a.setAdjustmentNo(number("ADJ"));
        a.setKind(req.kind());
        a.setStudentId(s.getId());
        a.setInvoiceId(inv == null ? null : inv.getId());
        a.setSchemeId(scheme == null ? null : scheme.id());
        feePayer(a, req);
        a.setAmount(amount);
        a.setReason(req.reason().trim());
        a.setEvidenceRef(req.evidenceRef().trim());
        a.setRequestedById(CurrentUser.requireId());
        a.setRequestedByName(CurrentUser.name());
        a.setRequestedAt(OffsetDateTime.now());
        adjustments.saveAndFlush(a);
        audit.record(req.kind() + "_REQUESTED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "student", s.getRegistrationNo(),
                "amount", amount));
        return view(a);
    }

    // ------------------------------------------------------------------ approval (BP-17 step 4)

    @Transactional
    public AdjustmentView approve(Long id, String note) {
        FinanceAdjustment a = require(id);
        Long me = CurrentUser.requireId();
        if (!canApprove(a, me)) throw new AccessDeniedException(waitingFor(a) == null ? "This request is already decided" : "Waiting for " + waitingFor(a));
        boolean twoLevels = a.getAmount().compareTo(threshold()) > 0;
        if (a.getStatus() == FinanceAdjustment.Status.PENDING) {
            a.setFirstById(me);
            a.setFirstByName(CurrentUser.name());
            a.setFirstAt(OffsetDateTime.now());
            if (twoLevels) {
                a.setStatus(FinanceAdjustment.Status.ENDORSED);
                a.setDecisionNote(blank(note));
                adjustments.saveAndFlush(a);
                audit.record(a.getKind() + "_ENDORSED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "amount", a.getAmount()));
                return view(a);
            }
        } else {
            a.setSecondById(me);
            a.setSecondByName(CurrentUser.name());
            a.setSecondAt(OffsetDateTime.now());
        }
        a.setDecisionNote(blank(note) == null ? a.getDecisionNote() : blank(note));
        finish(a);
        return view(a);
    }

    /**
     * b245: with a fee for this kind of request, the approved request waits for it: the student is invoiced the fee with a payment
     * number, and the request is applied once the fee is paid. Without a fee (or for a request CIMS raised itself) it is applied now.
     */
    private void finish(FinanceAdjustment a) {
        // b247: with a payer chosen and payer invoices switched on, the payer is invoiced the request's whole amount (no separate fee)
        boolean whole = a.getOrigin() == null && a.getFeePayerType() != null && payerRequired();
        BigDecimal fee = whole ? a.getAmount() : a.getOrigin() == null ? fee(a.getKind()) : BigDecimal.ZERO;
        if (fee.signum() <= 0) {
            apply(a);
            return;
        }
        check(a, false);
        Student s = students.findById(a.getStudentId()).orElseThrow();
        // b246: the fee may be invoiced to a sponsor or a customer (e.g. a parent); the request stays the student's
        String label = (whole ? capital(label(a.getKind())) + " " : "Fee for " + label(a.getKind()) + " request ") + a.getAdjustmentNo() + " for "
                + s.fullName() + " (" + s.getRegistrationNo() + ")";
        Invoice.PayerType payerType = a.getFeePayerType() == null ? Invoice.PayerType.STUDENT : Invoice.PayerType.valueOf(a.getFeePayerType());
        String[] other = payerType == Invoice.PayerType.STUDENT ? null : payer(a.getFeePayerType(), a.getFeePayerId());
        if (payerType != Invoice.PayerType.STUDENT && other == null) {
            throw new BusinessRuleException("PAYER_UNKNOWN", "The " + a.getFeePayerType().toLowerCase() + " chosen to pay the request fee is no longer active");
        }
        String payerPhone = other == null ? s.getPhone() : other[1];
        Invoice inv = billing.createInvoice(new BillingService.NewInvoice(payerType, other == null ? s.getId() : a.getFeePayerId(),
                other == null ? s.fullName() : other[0], payerPhone, other == null ? s.getEmail() : other[2],
                FEE_PURPOSE, a.getId(), label, List.of(new BillingService.NewInvoice.Line("REQUEST_FEE", label, fee))));
        a.setFee(fee);
        a.setFeeInvoiceId(inv.getId());
        a.setStatus(FinanceAdjustment.Status.FEE_DUE);
        adjustments.saveAndFlush(a);
        String controlNo = billing.ensureControlNumber(inv.getId()).getControlNo();
        if (payerPhone != null) messaging.event("FIN_REQUEST_FEE", payerPhone, Map.of("kind", label(a.getKind()), "reqNo", a.getAdjustmentNo(), "amount", "TZS " + tzs(fee),
                "controlNo", controlNo == null ? inv.getInvoiceNo() : controlNo));
        audit.record(a.getKind() + "_FEE_INVOICED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "fee", fee,
                "invoice", inv.getInvoiceNo(), "student", s.getRegistrationNo()));
    }

    /** b245: once its fee is paid, the request is applied in its own transaction; if it no longer fits, why is kept for the bursary. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void feePaid(Long adjustmentId) {
        FinanceAdjustment a = adjustments.findById(adjustmentId).orElse(null);
        if (a == null || a.getStatus() != FinanceAdjustment.Status.FEE_DUE || !feeIsPaid(a)) return;
        try {
            apply(a);
            a.setApplyError(null);
            adjustments.saveAndFlush(a);
        } catch (RuntimeException e) {
            a.setApplyError(cut(e.getMessage()));
            adjustments.saveAndFlush(a);
            audit.record(a.getKind() + "_NOT_APPLIED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "reason", String.valueOf(e.getMessage())));
        }
    }

    /** b245: the bursary applies a request whose fee is paid but which could not be applied then. */
    @Transactional
    public AdjustmentView applyNow(Long id) {
        if (!has(Role.INSTITUTION_ADMIN, Role.BURSAR)) throw new AccessDeniedException("Only the Bursar applies a request");
        FinanceAdjustment a = require(id);
        if (a.getStatus() != FinanceAdjustment.Status.FEE_DUE) throw new BusinessRuleException("NOT_WAITING", "This request is not waiting for its fee");
        if (!feeIsPaid(a)) throw new BusinessRuleException("FEE_NOT_PAID", "The request fee is not paid yet");
        apply(a);
        a.setApplyError(null);
        adjustments.saveAndFlush(a);
        return view(a);
    }

    private boolean feeIsPaid(FinanceAdjustment a) {
        return a.getFeeInvoiceId() != null && invoices.findById(a.getFeeInvoiceId()).map(Invoice::isPaid).orElse(false);
    }

    private static String capital(String x) {
        return x.isEmpty() ? x : Character.toUpperCase(x.charAt(0)) + x.substring(1);
    }

    private static String cut(String m) {
        return m == null ? "Could not be applied" : m.length() > 500 ? m.substring(0, 500) : m;
    }

    @Transactional
    public AdjustmentView reject(Long id, String note) {
        FinanceAdjustment a = require(id);
        if (a.getStatus() == FinanceAdjustment.Status.FEE_DUE) return withdrawFeeDue(a, note);
        if (!canApprove(a, CurrentUser.requireId())) throw new AccessDeniedException("Not allowed to decide this request");
        if (blank(note) == null) throw new BusinessRuleException("NOTE_REQUIRED", "Give the reason for rejecting");
        a.setStatus(FinanceAdjustment.Status.REJECTED);
        a.setDecisionNote(note.trim());
        if (a.getFirstById() == null) {
            a.setFirstById(CurrentUser.requireId());
            a.setFirstByName(CurrentUser.name());
            a.setFirstAt(OffsetDateTime.now());
        } else {
            a.setSecondById(CurrentUser.requireId());
            a.setSecondByName(CurrentUser.name());
            a.setSecondAt(OffsetDateTime.now());
        }
        adjustments.saveAndFlush(a);
        Student s = students.findById(a.getStudentId()).orElseThrow();
        messaging.event("FIN_ADJUSTMENT_DECIDED", s.getPhone(), Map.of("kind", label(a.getKind()), "amount", "TZS " + tzs(a.getAmount()), "decision", "not approved"));
        audit.record(a.getKind() + "_REJECTED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "note", note.trim()));
        return view(a);
    }

    /** b245: an approved request whose fee is not paid yet is withdrawn by the Bursar; the fee invoice is cancelled. */
    private AdjustmentView withdrawFeeDue(FinanceAdjustment a, String note) {
        if (!has(Role.INSTITUTION_ADMIN, Role.BURSAR)) throw new AccessDeniedException("Only the Bursar withdraws an approved request");
        if (blank(note) == null) throw new BusinessRuleException("NOTE_REQUIRED", "Give the reason for withdrawing");
        // a request that could not be applied after its fee was paid can be closed too: the fee stays paid (refund it by a refund request if due)
        boolean stuck = a.getApplyError() != null && feeIsPaid(a);
        if (!stuck && (feeIsPaid(a) || !billing.cancelIfUnpaid(a.getFeeInvoiceId(), "Request " + a.getAdjustmentNo() + " withdrawn"))) {
            throw new BusinessRuleException("FEE_PAID", "The request fee is paid (or partly paid): apply the request instead");
        }
        a.setStatus(FinanceAdjustment.Status.REJECTED);
        a.setDecisionNote(note.trim());
        adjustments.saveAndFlush(a);
        audit.record(a.getKind() + "_WITHDRAWN", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "note", note.trim()));
        return view(a);
    }

    /** The approved waiver is posted to the invoice as a credit note; the approved refund becomes a voucher and uses up the credit. */
    /** What must still hold for the request to be applied (b245: checked at approval as well, before a fee is invoiced). */
    private void check(FinanceAdjustment a, boolean feePaid) {
        if (a.isCredit()) {
            Invoice inv = invoices.findById(a.getInvoiceId()).orElseThrow();
            BigDecimal room = inv.balance().subtract(invoices.sponsorPending(inv.getId()));
            if (a.getAmount().compareTo(room) > 0) {
                throw new BusinessRuleException("WAIVER_TOO_LARGE", "The invoice now has only TZS " + tzs(room.max(BigDecimal.ZERO)) + " to waive; reject this request and record a new one");
            }
        } else if (a.getKind() == FinanceAdjustment.Kind.REFUND && a.getInvoiceId() != null) {
            Invoice inv = invoices.findById(a.getInvoiceId()).orElseThrow();
            if (a.getAmount().compareTo(inv.getPaidAmount()) > 0) {
                throw new BusinessRuleException("REFUND_TOO_LARGE", "Only TZS " + tzs(inv.getPaidAmount()) + " is now paid on " + inv.getInvoiceNo()
                        + "; reject this request and record a new one");
            }
        } else if (a.getKind() == FinanceAdjustment.Kind.REFUND && !feePaid) {
            BigDecimal credit = credit(a.getStudentId());
            if (credit.compareTo(a.getAmount()) < 0) {
                throw new BusinessRuleException("REFUND_TOO_LARGE", "The student now has only TZS " + tzs(credit) + " of credit; reject this request and record a new one");
            }
        }
    }

    private void apply(FinanceAdjustment a) {
        Student s = students.findById(a.getStudentId()).orElseThrow();
        check(a, a.getFeeInvoiceId() != null);
        if (a.isCredit()) {
            Invoice inv = invoices.findById(a.getInvoiceId()).orElseThrow();
            a.setDocumentNo(number(a.getKind() == FinanceAdjustment.Kind.WRITE_OFF ? "WO" : "CN"));
            billing.postDirect(inv, a.getAmount(), Payment.Source.INTERNAL, a.getKind().name(), a.getAdjustmentNo(), a.getDocumentNo(), OffsetDateTime.now());
        } else if (a.getKind() == FinanceAdjustment.Kind.TRANSFER) {
            Payment p = payments.findById(a.getPaymentId()).orElseThrow();
            Invoice to = invoices.findById(a.getTargetInvoiceId()).orElseThrow();
            a.setDocumentNo(number("PTR"));
            billing.movePayment(p, to, a.getDocumentNo());
        } else {
            if (a.getInvoiceId() != null) {
                // a refund of fees paid on an invoice: the invoice is reduced by a credit note and that part of the payment becomes credit
                Invoice inv = invoices.findById(a.getInvoiceId()).orElseThrow();
                if (a.getAmount().compareTo(inv.getPaidAmount()) > 0) {
                    throw new BusinessRuleException("REFUND_TOO_LARGE", "Only TZS " + tzs(inv.getPaidAmount()) + " is now paid on " + inv.getInvoiceNo()
                            + "; reject this request and record a new one");
                }
                billing.releasePaidAsCredit(inv, a.getAmount(), a.getAdjustmentNo());
                payments.flush();
            }
            BigDecimal left = a.getAmount();
            List<Payment> withCredit = studentPayments(s.getId()).stream().filter(p -> p.getUnallocatedAmount().signum() > 0)
                    .sorted(Comparator.comparing(Payment::getPaidAt)).toList();
            BigDecimal credit = withCredit.stream().map(Payment::getUnallocatedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (credit.compareTo(left) < 0) {
                // b245: the request fee was paid from the very credit being refunded: the refund is that much less
                if (a.getFee() != null && a.getFeeInvoiceId() != null && a.getFeePayerType() == null && credit.signum() > 0 && left.subtract(credit).compareTo(a.getFee()) <= 0) {
                    a.setDecisionNote((a.getDecisionNote() == null ? "" : a.getDecisionNote() + " ") + "Refund of TZS " + tzs(a.getAmount())
                            + " less the request fee paid from the credit: TZS " + tzs(credit) + ".");
                    a.setAmount(credit);
                    left = credit;
                } else {
                    throw new BusinessRuleException("REFUND_TOO_LARGE", "The student now has only TZS " + tzs(credit) + " of credit; reject this request and record a new one");
                }
            }
            for (Payment p : withCredit) {
                if (left.signum() == 0) break;
                BigDecimal take = p.getUnallocatedAmount().min(left);
                p.setUnallocatedAmount(p.getUnallocatedAmount().subtract(take));
                left = left.subtract(take);
            }
            payments.saveAll(withCredit);
            a.setDocumentNo(number("RFV"));
        }
        a.setStatus(FinanceAdjustment.Status.APPROVED);
        adjustments.saveAndFlush(a);
        messaging.event("FIN_ADJUSTMENT_DECIDED", s.getPhone(), Map.of("kind", label(a.getKind()), "amount", "TZS " + tzs(a.getAmount()), "decision", "approved"));
        audit.record(a.getKind() + "_APPROVED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "document", a.getDocumentNo(),
                "amount", a.getAmount(), "student", s.getRegistrationNo()));
    }

    @Transactional
    public AdjustmentView markPaid(Long id, String reference) {
        if (!has(Role.INSTITUTION_ADMIN, Role.BURSAR, Role.ACCOUNTANT)) throw new AccessDeniedException("Only the bursary records refund payments");
        FinanceAdjustment a = require(id);
        if (a.getKind() != FinanceAdjustment.Kind.REFUND || a.getStatus() != FinanceAdjustment.Status.APPROVED) {
            throw new BusinessRuleException("NOT_PAYABLE", "Only an approved refund is paid out");
        }
        a.setStatus(FinanceAdjustment.Status.PAID);
        a.setPaidReference(reference.trim());
        a.setPaidAt(OffsetDateTime.now());
        adjustments.saveAndFlush(a);
        audit.record("REFUND_PAID", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "reference", reference.trim()));
        return view(a);
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public List<AdjustmentView> list(boolean openOnly) {
        List<FinanceAdjustment> list = openOnly ? adjustments.findByStatusInOrderByRequestedAtAsc(OPEN) : adjustments.findTop300ByOrderByRequestedAtDesc();
        return list.stream().map(this::view).toList();
    }

    private AdjustmentView view(FinanceAdjustment a) {
        Student s = students.findById(a.getStudentId()).orElseThrow();
        String invoiceNo = a.getInvoiceId() == null ? null : invoices.findById(a.getInvoiceId()).map(Invoice::getInvoiceNo).orElse(null);
        Long me = CurrentUser.id().orElse(-1L);
        boolean can = canApprove(a, me);
        Invoice feeInv = a.getFeeInvoiceId() == null ? null : invoices.findById(a.getFeeInvoiceId()).orElse(null);
        return new AdjustmentView(a.getId(), a.getAdjustmentNo(), a.getKind().name(), s.getId(), s.getRegistrationNo(), s.fullName(), a.getInvoiceId(),
                invoiceNo, a.getAmount(), a.getReason(), a.getEvidenceRef(), a.getStatus().name(), a.getAmount().compareTo(threshold()) > 0,
                a.getRequestedByName(), a.getRequestedAt(), a.getFirstByName(), a.getFirstAt(), a.getSecondByName(), a.getSecondAt(), a.getDecisionNote(),
                a.getDocumentNo(), a.getPaidReference(), a.getPaidAt(), waitingFor(a), can, can || (a.getStatus() == FinanceAdjustment.Status.FEE_DUE && feeInv != null
                        && (feeInv.getPaidAmount().signum() == 0 || a.getApplyError() != null) && has(Role.INSTITUTION_ADMIN, Role.BURSAR)),
                a.getKind() == FinanceAdjustment.Kind.REFUND && a.getStatus() == FinanceAdjustment.Status.APPROVED
                        && has(Role.INSTITUTION_ADMIN, Role.BURSAR, Role.ACCOUNTANT),
                a.getSchemeId(), a.getSchemeId() == null ? null : schemeName(a.getSchemeId()), a.getOrigin() == null ? null : a.getOrigin().name(),
                a.getPaymentId() == null ? null : payments.findById(a.getPaymentId()).map(Payment::getReceiptNo).orElse(null),
                a.getTargetInvoiceId() == null ? null : invoices.findById(a.getTargetInvoiceId()).map(Invoice::getInvoiceNo).orElse(null),
                a.getTargetInvoiceId() == null ? null : invoices.findById(a.getTargetInvoiceId()).map(Invoice::getPayerName).orElse(null),
                a.getFee(), feeInv == null ? null : feeInv.getInvoiceNo(),
                feeInv == null || feeInv.isPaid() ? null : java.util.Optional.ofNullable(billing.currentControlNumber(feeInv.getId())).map(c -> c.getControlNo()).orElse(null),
                feeInv != null && feeInv.isPaid(), a.getApplyError(),
                a.getStatus() == FinanceAdjustment.Status.FEE_DUE && feeInv != null && feeInv.isPaid() && has(Role.INSTITUTION_ADMIN, Role.BURSAR),
                a.getFeePayerType() == null ? "STUDENT" : a.getFeePayerType(),
                a.getFeePayerType() == null ? s.fullName() : java.util.Optional.ofNullable(payer(a.getFeePayerType(), a.getFeePayerId())).map(x -> x[0])
                        .orElseGet(() -> feeInv == null ? null : feeInv.getPayerName()));
    }

    static String waitingFor(FinanceAdjustment a) {
        return switch (a.getStatus()) {
            case PENDING -> "the Bursar";
            case ENDORSED -> "the Principal (above the threshold)";
            case FEE_DUE -> "the student to pay the request fee";
            default -> null;
        };
    }

    /** Level 1: the Bursar (or administrator); level 2: the Principal (or administrator). Never one's own request, never both levels. */
    boolean canApprove(FinanceAdjustment a, Long me) {
        if (Objects.equals(a.getRequestedById(), me)) return false;
        if (a.getStatus() == FinanceAdjustment.Status.PENDING) return has(Role.INSTITUTION_ADMIN, Role.BURSAR);
        if (a.getStatus() == FinanceAdjustment.Status.ENDORSED) return !Objects.equals(a.getFirstById(), me) && has(Role.INSTITUTION_ADMIN, Role.MANAGEMENT_VIEWER);
        return false;
    }

    private BigDecimal waivable(Invoice inv) {
        BigDecimal pending = adjustments.findByInvoiceIdAndStatusIn(inv.getId(), OPEN).stream().filter(FinanceAdjustment::isCredit)
                .map(FinanceAdjustment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return inv.balance().subtract(invoices.sponsorPending(inv.getId())).subtract(pending).max(BigDecimal.ZERO);
    }

    /** What paid on the invoice can still be refunded: the paid amount less refunds from it waiting for a decision. */
    public BigDecimal refundableFrom(Invoice inv) {
        BigDecimal pending = adjustments.findByInvoiceIdAndStatusIn(inv.getId(), OPEN).stream().filter(x -> x.getKind() == FinanceAdjustment.Kind.REFUND)
                .map(FinanceAdjustment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return inv.getPaidAmount().subtract(pending).max(BigDecimal.ZERO);
    }

    /** What can still be waived on the invoice (balance less sponsor shares and credit requests waiting). */
    public BigDecimal waivableOn(Invoice inv) {
        return waivable(inv);
    }

    /**
     * A waiver or a refund raised by CIMS itself after an event elsewhere (a status change, a hostel bed change or check-out). It waits
     * for the bursary like any other request: approving posts it, rejecting (with a note) leaves the invoice as it is.
     */
    @Transactional
    public FinanceAdjustment raise(FinanceAdjustment.Kind kind, Student s, Invoice inv, BigDecimal amount, String reason, String evidenceRef,
                                   FinanceAdjustment.Origin origin, Long originId, Long requestedById, String requestedByName) {
        FinanceAdjustment a = new FinanceAdjustment();
        a.setAdjustmentNo(number("ADJ"));
        a.setKind(kind);
        a.setStudentId(s.getId());
        a.setInvoiceId(inv == null ? null : inv.getId());
        a.setAmount(amount.setScale(2, RoundingMode.HALF_UP));
        a.setReason(reason.length() > 1000 ? reason.substring(0, 1000) : reason);
        a.setEvidenceRef(evidenceRef.length() > 300 ? evidenceRef.substring(0, 300) : evidenceRef);
        a.setOrigin(origin);
        a.setOriginId(originId);
        a.setRequestedById(requestedById);
        a.setRequestedByName(requestedByName);
        a.setRequestedAt(OffsetDateTime.now());
        adjustments.saveAndFlush(a);
        audit.record(kind + "_RAISED", "FinanceAdjustment", a.getId(), Map.of("no", a.getAdjustmentNo(), "student", s.getRegistrationNo(),
                "amount", a.getAmount(), "origin", origin.name()));
        return a;
    }

    private BigDecimal credit(Long studentId) {
        return studentPayments(studentId).stream().map(Payment::getUnallocatedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal refundable(Long studentId, BigDecimal credit) {
        BigDecimal pending = adjustments.findByStudentIdAndStatusIn(studentId, OPEN).stream().filter(x -> x.getKind() == FinanceAdjustment.Kind.REFUND)
                .map(FinanceAdjustment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return credit.subtract(pending).max(BigDecimal.ZERO);
    }

    private List<Payment> studentPayments(Long studentId) {
        List<Long> ids = invoices.findByPayerTypeAndPayerIdOrderByCreatedAtDesc(Invoice.PayerType.STUDENT, studentId).stream().map(Invoice::getId).toList();
        return ids.isEmpty() ? List.of() : payments.findByInvoiceIdInOrderByPaidAtAsc(ids);
    }

    private Student student(Long id, String regNo) {
        if (id != null) return students.findById(id).orElseThrow(() -> new NotFoundException("Student", id));
        if (regNo == null || regNo.isBlank()) throw new BusinessRuleException("STUDENT_REQUIRED", "Choose the student");
        return students.findByRegistrationNoIgnoreCase(regNo.trim()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_STUDENT", "No student " + regNo.trim()));
    }

    private FinanceAdjustment require(Long id) {
        return adjustments.findById(id).orElseThrow(() -> new NotFoundException("Waiver or refund", id));
    }

    private String number(String kind) {
        int y = Year.now().getValue();
        return NumberSequenceService.format(TenantContext.require().code() + "/" + kind + "/" + y + "/", sequences.next(kind + "-" + y), 6);
    }

    private static boolean has(Role... roles) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return false;
        Set<String> mine = auth.getAuthorities().stream().map(Object::toString).collect(Collectors.toSet());
        for (Role r : roles) if (mine.contains(r.authority())) return true;
        return false;
    }

    private static String label(FinanceAdjustment.Kind k) {
        return k == FinanceAdjustment.Kind.TRANSFER ? "payment transfer" : k.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    // ------------------------------------------------------------------ discount and scholarship schemes (FR-FIN-08)

    @Transactional(readOnly = true)
    public List<SchemeView> schemes() {
        return jdbc.query("select id, code, name, kind, basis, value, fee_category, description, active from fee_schemes order by kind, name", (rs, i) -> schemeRow(rs));
    }

    @Transactional
    public SchemeView saveScheme(Long id, SchemeRequest req) {
        if (!has(Role.INSTITUTION_ADMIN, Role.BURSAR)) throw new AccessDeniedException("Only the Bursar sets discount and scholarship schemes");
        if (req.kind() != FinanceAdjustment.Kind.DISCOUNT && req.kind() != FinanceAdjustment.Kind.SCHOLARSHIP) {
            throw new BusinessRuleException("SCHEME_KIND", "A scheme is a discount or a scholarship");
        }
        if ("PERCENT".equals(req.basis()) && req.value().compareTo(new BigDecimal("100")) > 0) {
            throw new BusinessRuleException("PERCENT_TOO_HIGH", "A percentage cannot be more than 100");
        }
        String category = req.feeCategory() == null || req.feeCategory().isBlank() ? null : req.feeCategory().trim().toUpperCase(java.util.Locale.ROOT);
        try {
            if (id == null) {
                id = jdbc.queryForObject("""
                        insert into fee_schemes (tenant_id, code, name, kind, basis, value, fee_category, description, active)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                        req.code(), req.name().trim(), req.kind().name(), req.basis(), req.value(), category, blank(req.description()), req.active());
            } else if (jdbc.update("""
                    update fee_schemes set code = ?, name = ?, kind = ?, basis = ?, value = ?, fee_category = ?, description = ?, active = ?,
                    updated_at = now(), version = version + 1 where id = ?""", req.code(), req.name().trim(), req.kind().name(), req.basis(), req.value(),
                    category, blank(req.description()), req.active(), id) == 0) {
                throw new NotFoundException("Scheme", id);
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessRuleException("CODE_EXISTS", "Scheme code " + req.code() + " is already used");
        }
        audit.record(id == null ? "CREATE" : "UPDATE", "FeeScheme", id, Map.of("code", req.code(), "kind", req.kind().name(), "basis", req.basis(), "value", req.value()));
        return scheme(id);
    }

    private SchemeView scheme(Long id) {
        return jdbc.query("select id, code, name, kind, basis, value, fee_category, description, active from fee_schemes where id = ?", (rs, i) -> schemeRow(rs), id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Scheme", id));
    }

    private String schemeName(Long id) {
        return jdbc.queryForList("select name from fee_schemes where id = ?", String.class, id).stream().findFirst().orElse(null);
    }

    /** What a scheme gives on an invoice: a percentage of the lines it covers (by fee category) or a fixed amount, never more than they cost. */
    private BigDecimal schemeAmount(SchemeView sc, Invoice inv) {
        Map<Long, String> categories = new java.util.HashMap<>();
        jdbc.query("select id, category from fee_items", rs -> { categories.put(rs.getLong(1), rs.getString(2)); });
        BigDecimal base = inv.getLines().stream()
                .filter(l -> !"PENALTY".equals(l.getFeeItemCode()))
                .filter(l -> sc.feeCategory() == null || (l.getFeeItemId() != null && sc.feeCategory().equals(categories.get(l.getFeeItemId()))))
                .map(l -> l.getAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal v = "PERCENT".equals(sc.basis()) ? base.multiply(sc.value()).divide(new BigDecimal("100"), 0, RoundingMode.HALF_UP) : sc.value();
        return v.min(base).setScale(2, RoundingMode.HALF_UP);
    }

    private static SchemeView schemeRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new SchemeView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6),
                rs.getString(7), rs.getString(8), rs.getBoolean(9));
    }

    static String tzs(BigDecimal v) {
        BigDecimal a = v.setScale(2, RoundingMode.HALF_UP);
        return a.stripTrailingZeros().scale() <= 0 ? String.format(java.util.Locale.ENGLISH, "%,d", a.longValue()) : String.format(java.util.Locale.ENGLISH, "%,.2f", a);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
