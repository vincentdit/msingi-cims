package tz.co.msingi.cims.finance.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.domain.ControlNumber;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.InvoiceRepository;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.fees.FeeItem;
import tz.co.msingi.cims.finance.fees.FeeRepositories.FeeItemRepository;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One-off charges (b196): the bursary bills a student, or someone who is neither a student nor an applicant (an external customer:
 * a short-course participant, a hall hire, a consultancy client), for items on the fee item list: an ID card or certificate
 * replacement, a transcript, a damaged item, a short course. The charge is an invoice like any other, paid with a control number
 * (or payment reference) sent to the payer by SMS, and it shows on the student's statement.
 */
@Service
@RequiredArgsConstructor
public class ChargeService {

    public static final String PURPOSE = "CHARGE";
    private static final String PHONE = "^(\\+?255|0)[67]\\d{8}$";

    private final InvoiceRepository invoices;
    private final BillingService billing;
    private final FeeItemRepository feeItems;
    private final StudentRepository students;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    // ------------------------------------------------------------------ customers

    public record CustomerRequest(@NotBlank @Size(min = 2, max = 200) String name,
                                  @Pattern(regexp = "^$|" + PHONE, message = "Enter a Tanzanian mobile number, e.g. 0712345678") String phone,
                                  @Email @Size(max = 150) String email,
                                  @Pattern(regexp = "^$|\\d{3}-?\\d{3}-?\\d{3}", message = "A TIN has 9 digits, e.g. 123-456-789") String tin,
                                  @Size(max = 300) String address, boolean active) {
    }

    public record CustomerView(Long id, String name, String phone, String email, String tin, String address, boolean active) {
    }

    @Transactional(readOnly = true)
    public List<CustomerView> customers() {
        return jdbc.query("select id, name, phone, email, tin, address, active from customers order by active desc, lower(name)", (rs, i) ->
                new CustomerView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7)));
    }

    @Transactional
    public CustomerView saveCustomer(Long id, CustomerRequest req) {
        String name = req.name().trim().replaceAll("\\s+", " ");
        if (!name.matches(".*\\p{L}.*")) throw new BusinessRuleException("NAME_INVALID", "Give the customer's name");
        String phone = blank(req.phone()), email = blank(req.email()), tin = blank(req.tin()), address = blank(req.address());
        if (phone == null && email == null) throw new BusinessRuleException("CONTACT_REQUIRED", "Give a phone number or an email: the payment number is sent to it");
        if (tin != null) tin = tin.replace("-", "");
        try {
            if (id == null) {
                id = jdbc.queryForObject("""
                        insert into customers (tenant_id, name, phone, email, tin, address, active)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, ?) returning id""", Long.class, name, phone, email, tin, address, true);
            } else if (jdbc.update("update customers set name = ?, phone = ?, email = ?, tin = ?, address = ?, active = ?, updated_at = now() where id = ?",
                    name, phone, email, tin, address, req.active(), id) == 0) {
                throw new NotFoundException("Customer", id);
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new BusinessRuleException("CUSTOMER_EXISTS", "There is already a customer called " + name);
        }
        audit.record("CUSTOMER_SAVED", "Customer", id, Map.of("name", name));
        return customer(id);
    }

    private CustomerView customer(Long id) {
        return jdbc.query("select id, name, phone, email, tin, address, active from customers where id = ?", (rs, i) ->
                new CustomerView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7)), id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Customer", id));
    }

    // ------------------------------------------------------------------ charges

    public record ChargeLine(@NotNull Long feeItemId, @Min(1) @Max(1000) int quantity,
                             @NotNull @DecimalMin("1") @DecimalMax("100000000") BigDecimal unitAmount, @Size(max = 150) String note) {
    }

    public record ChargeRequest(Long studentId, @Size(max = 40) String registrationNo, Long customerId,
                                @NotBlank @Size(min = 3, max = 200) String description, @NotEmpty @Size(max = 20) List<@Valid ChargeLine> lines) {
    }

    public record ChargeView(Long invoiceId, String invoiceNo, String payerType, String payerName, String registrationNo, String description,
                             BigDecimal total, BigDecimal paid, BigDecimal balance, String status, String controlNo, OffsetDateTime createdAt,
                             List<String> lines) {
    }

    @Transactional
    public ChargeView charge(ChargeRequest req) {
        boolean toStudent = req.studentId() != null || (req.registrationNo() != null && !req.registrationNo().isBlank());
        if (toStudent == (req.customerId() != null)) throw new BusinessRuleException("PAYER_REQUIRED", "Choose either a student or a customer");
        String description = req.description().trim().replaceAll("\\s+", " ");
        if (!description.matches(".*\\p{L}.*")) throw new BusinessRuleException("DESCRIPTION_INVALID", "Say what the charge is for");
        List<BillingService.NewInvoice.Line> lines = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (ChargeLine l : req.lines()) {
            FeeItem item = feeItems.findById(l.feeItemId()).orElseThrow(() -> new NotFoundException("Fee item", l.feeItemId()));
            if (!item.isActive()) throw new BusinessRuleException("ITEM_INACTIVE", item.getName() + " is no longer charged");
            if (!seen.add(item.getId()) && blank(l.note()) == null) {
                throw new BusinessRuleException("ITEM_TWICE", item.getName() + " is listed twice: give one line a note, or raise the quantity");
            }
            if (l.unitAmount().scale() > 2 || l.unitAmount().stripTrailingZeros().scale() > 0) {
                throw new BusinessRuleException("AMOUNT_INVALID", "Give the amount of " + item.getName() + " in whole shillings");
            }
            BigDecimal amount = l.unitAmount().multiply(BigDecimal.valueOf(l.quantity())).setScale(2, RoundingMode.HALF_UP);
            String text = item.getName() + (l.quantity() > 1 ? " × " + l.quantity() + " at TZS " + tzs(l.unitAmount()) : "")
                    + (blank(l.note()) == null ? "" : " — " + l.note().trim());
            lines.add(new BillingService.NewInvoice.Line(item.getCode(), text.length() > 300 ? text.substring(0, 300) : text, amount, item.getId(),
                    item.getAllocationPriority(), (short) 1));
        }
        BigDecimal total = lines.stream().map(BillingService.NewInvoice.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(new BigDecimal("500000000")) > 0) throw new BusinessRuleException("TOO_LARGE", "A charge cannot be more than TZS 500,000,000");
        Invoice inv;
        if (toStudent) {
            Student s = req.studentId() != null ? students.findById(req.studentId()).orElseThrow(() -> new NotFoundException("Student", req.studentId()))
                    : students.findByRegistrationNoIgnoreCase(req.registrationNo().trim())
                    .orElseThrow(() -> new BusinessRuleException("UNKNOWN_STUDENT", "No student " + req.registrationNo().trim()));
            inv = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.STUDENT, s.getId(), s.fullName(), s.getPhone(), s.getEmail(),
                    PURPOSE, null, description, lines));
        } else {
            CustomerView c = customer(req.customerId());
            if (!c.active()) throw new BusinessRuleException("CUSTOMER_INACTIVE", c.name() + " is marked as no longer a customer");
            inv = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, c.id(), c.name(), c.phone(), c.email(),
                    PURPOSE, null, description, lines));
        }
        audit.record("CHARGE_RAISED", "Invoice", inv.getId(), Map.of("invoiceNo", inv.getInvoiceNo(), "payer", inv.getPayerName(), "amount", total));
        ControlNumber cn = billing.ensureControlNumber(inv.getId());
        return view(inv, cn == null ? null : cn.getControlNo());
    }

    @Transactional(readOnly = true)
    public List<ChargeView> recent() {
        return invoices.findTop100ByPurposeOrderByCreatedAtDesc(PURPOSE).stream().map(i -> {
            ControlNumber cn = billing.currentControlNumber(i.getId());
            return view(i, cn == null ? null : cn.getControlNo());
        }).toList();
    }

    @Transactional
    public ChargeView cancel(Long invoiceId, String reason) {
        Invoice inv = invoices.findById(invoiceId).orElseThrow(() -> new NotFoundException("Charge", invoiceId));
        if (!PURPOSE.equals(inv.getPurpose())) throw new BusinessRuleException("NOT_A_CHARGE", inv.getInvoiceNo() + " is not a one-off charge");
        if (reason == null || reason.trim().length() < 5) throw new BusinessRuleException("REASON_REQUIRED", "Say why the charge is cancelled");
        if (!billing.cancelIfUnpaid(invoiceId, reason.trim())) {
            throw new BusinessRuleException("NOT_CANCELLABLE", inv.getInvoiceNo() + " has payments on it (or is already cancelled): refund it instead");
        }
        return view(inv, null);
    }

    private ChargeView view(Invoice i, String controlNo) {
        String regNo = i.getPayerType() == Invoice.PayerType.STUDENT ? students.findById(i.getPayerId()).map(Student::getRegistrationNo).orElse(null) : null;
        return new ChargeView(i.getId(), i.getInvoiceNo(), i.getPayerType().name(), i.getPayerName(), regNo, i.getDescription(), i.getTotalAmount(),
                i.getPaidAmount(), i.balance(), i.getStatus().name(), controlNo, i.getCreatedAt(),
                i.getLines().stream().map(l -> l.getDescription() + ": TZS " + tzs(l.getAmount())).toList());
    }

    static String tzs(BigDecimal v) {
        return String.format(Locale.ENGLISH, "%,d", v.setScale(0, RoundingMode.HALF_UP).longValue());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
