package tz.co.msingi.cims.finance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.domain.FinanceRepositories.InvoiceRepository;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.graduation.ClearanceCompletedEvent;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantWork;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * b196: credit used on the next invoice; a payment moved to the invoice it was meant for, with approval; one-off charges for students
 * and external customers; debts of students who left written off; caution money offered back at clearance; signed-off months closed.
 */
@IntegrationTest
class FinanceHygieneIT {

    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingVenue":"Main Hall","documentsToBring":["Original CSEE certificate"],
             "signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TenantWork tenantWork;
    @Autowired BillingService billing;
    @Autowired InvoiceRepository invoices;
    @Autowired StudentRepository students;
    @Autowired ApplicationEventPublisher events;
    @Autowired JdbcTemplate jdbc;
    @Autowired tz.co.msingi.cims.finance.billing.CreditService credit;

    AdmissionScenario s;
    TestData.Institution inst;
    String officer, chair, registrar, bursar, accountant, viewer;
    long yearId;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "H" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "chair", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "accountant", Role.ACCOUNTANT);
        data.staff(inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        officer = s.staffToken("officer");
        chair = s.staffToken("chair");
        registrar = s.staffToken("registrar");
        bursar = s.staffToken("bursar");
        accountant = s.staffToken("accountant");
        viewer = s.staffToken("viewer");
        s.call(put("/api/admission/windows/" + inst.windowId() + "/joining-instructions"), officer, INSTRUCTIONS).andExpect(status().isOk());
        yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), officer, null)).get("academicYearId").asLong();
    }

    @Test
    void transfersCreditChargesWriteOffsCautionAndClosedMonths() throws Exception {
        long reg = item("REG", "Registration fee", "REGISTRATION", 10), tuition = item("TUITION", "Tuition fee", "TUITION", 50);
        long caution = item("CAUTION", "Caution money", "CAUTION", 90), idCard = item("IDCARD", "ID card replacement", "OTHER", 100);
        long fs = s.body(s.call(post("/api/finance/fee-structures"), accountant, "{\"academicYearId\":" + yearId + ",\"programmeId\":" + inst.programmeId()
                + ",\"yearOfStudy\":1,\"lines\":[{\"feeItemId\":" + reg + ",\"amount\":20000,\"instalment\":1},{\"feeItemId\":" + tuition
                + ",\"amount\":300000,\"instalment\":1},{\"feeItemId\":" + caution + ",\"amount\":50000,\"instalment\":1}]}")).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + fs + "/approve"), bursar, null).andExpect(status().isOk());
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 400);
        s.admit(officer, chair, a, b);
        JsonNode handover = s.body(s.call(post("/api/registry/windows/" + inst.windowId() + "/handover"), registrar, "{}"));
        Map<String, Long> studentByPhone = new HashMap<>();
        for (JsonNode st : handover.get("students")) {
            long id = st.get("studentId").asLong();
            studentByPhone.put(s.body(s.call(get("/api/registry/students/" + id), registrar, null)).at("/summary/phone").asString(), id);
        }
        long sa = studentByPhone.get(s.body(s.call(get("/api/applicant/profile"), a.token(), null)).get("phone").asString());
        long sb = studentByPhone.get(s.body(s.call(get("/api/applicant/profile"), b.token(), null)).get("phone").asString());
        long invA = annual(sa), invB = annual(sb);
        String invBNo = s.body(s.call(get("/api/finance/students/" + sb + "/statement"), registrar, null)).at("/invoices/0/invoiceNo").asString();

        // a's parent pays 100,000 on a's invoice, meaning it for b (a sibling): the payment is moved with approval
        pay(a, invA, "100000");
        JsonNode opts = s.body(s.call(get("/api/finance/adjustments/options?studentId=" + sa), accountant, null));
        JsonNode p1 = opts.at("/payments/0");
        assertThat(p1.get("movable").asBoolean()).isTrue();
        JsonNode target = s.body(s.call(get("/api/finance/adjustments/invoice?ref=" + invBNo), accountant, null).andExpect(status().isOk()));
        assertThat(target.get("id").asLong()).isEqualTo(invB);
        s.call(get("/api/finance/adjustments/invoice?ref=NOPE-1"), accountant, null).andExpect(jsonPath("$.code").value("UNKNOWN_INVOICE"));
        s.call(post("/api/finance/adjustments"), accountant, transfer(sa, p1.get("id").asLong(), invA)).andExpect(jsonPath("$.code").value("SAME_INVOICE"));
        JsonNode t = s.body(s.call(post("/api/finance/adjustments"), accountant, transfer(sa, p1.get("id").asLong(), invB)).andExpect(status().isOk()));
        assertThat(t.get("kind").asString()).isEqualTo("TRANSFER");
        assertThat(t.get("amount").decimalValue()).isEqualByComparingTo("100000");
        assertThat(t.get("targetInvoiceNo").asString()).isEqualTo(invBNo);
        s.call(post("/api/finance/adjustments"), accountant, transfer(sa, p1.get("id").asLong(), invB)).andExpect(jsonPath("$.code").value("NOT_MOVABLE"));
        s.call(post("/api/finance/adjustments/" + t.get("id").asLong() + "/approve"), accountant, "{}").andExpect(status().isForbidden());
        JsonNode tDone = s.body(s.call(post("/api/finance/adjustments/" + t.get("id").asLong() + "/approve"), bursar, "{}").andExpect(status().isOk()));
        assertThat(tDone.get("documentNo").asString()).contains("/PTR/");
        assertThat(s.body(s.call(get("/api/finance/students/" + sa + "/statement"), registrar, null)).get("paid").decimalValue()).isZero();
        JsonNode stB = s.body(s.call(get("/api/finance/students/" + sb + "/statement"), registrar, null));
        assertThat(stB.get("paid").decimalValue()).isEqualByComparingTo("100000");
        assertThat(stB.get("payments").findValuesAsString("receiptNo")).contains(p1.get("receiptNo").asString());

        // a overpays by 30,000: the credit pays the next invoice of a's (a one-off charge) by itself
        pay(a, invA, "400000");
        s.call(post("/api/finance/charges"), accountant, "{\"studentId\":" + sa + ",\"customerId\":1,\"description\":\"ID card\",\"lines\":[{\"feeItemId\":" + idCard
                + ",\"quantity\":1,\"unitAmount\":10000}]}").andExpect(jsonPath("$.code").value("PAYER_REQUIRED"));
        s.call(post("/api/finance/charges"), accountant, "{\"studentId\":" + sa + ",\"description\":\"ID card\",\"lines\":[{\"feeItemId\":" + idCard
                + ",\"quantity\":1,\"unitAmount\":10000.5}]}").andExpect(jsonPath("$.code").value("AMOUNT_INVALID"));
        s.call(post("/api/finance/charges"), viewer, "{\"studentId\":" + sa + ",\"description\":\"ID card\",\"lines\":[{\"feeItemId\":" + idCard
                + ",\"quantity\":1,\"unitAmount\":10000}]}").andExpect(status().isForbidden());
        JsonNode ch = s.body(s.call(post("/api/finance/charges"), accountant, "{\"studentId\":" + sa + ",\"description\":\"Replacement of a lost ID card\",\"lines\":[{\"feeItemId\":"
                + idCard + ",\"quantity\":1,\"unitAmount\":10000}]}").andExpect(status().isOk()));
        assertThat(ch.get("total").decimalValue()).isEqualByComparingTo("10000");
        JsonNode charges = s.body(s.call(get("/api/finance/charges"), viewer, null).andExpect(status().isOk()));
        assertThat(charges.at("/0/status").asString()).isEqualTo("PAID");
        JsonNode stA = s.body(s.call(get("/api/finance/students/" + sa + "/statement"), registrar, null));
        assertThat(stA.get("credit").decimalValue()).isEqualByComparingTo("20000");
        assertThat(stA.get("balance").decimalValue()).isZero();
        assertThat(stA.get("payments").findValuesAsString("channel")).contains("CREDIT");
        // the overpayment was partly used as credit: it can no longer be moved
        JsonNode opts2 = s.body(s.call(get("/api/finance/adjustments/options?studentId=" + sa), accountant, null));
        assertThat(opts2.get("payments").findValuesAsString("why")).anyMatch(w -> w != null && w.contains("credit"));

        // an external customer: a contact is needed; the charge gets a payment number; an unpaid charge can be cancelled
        s.call(post("/api/finance/customers"), accountant, "{\"name\":\"Kilimo Bora Ltd\",\"active\":true}").andExpect(jsonPath("$.code").value("CONTACT_REQUIRED"));
        s.call(post("/api/finance/customers"), accountant, "{\"name\":\"Kilimo Bora Ltd\",\"phone\":\"12345\",\"active\":true}").andExpect(status().isBadRequest());
        long cust = s.body(s.call(post("/api/finance/customers"), accountant, "{\"name\":\"Kilimo Bora Ltd\",\"phone\":\"0754111222\",\"tin\":\"123-456-789\",\"active\":true}")
                .andExpect(status().isOk())).get("id").asLong();
        s.call(post("/api/finance/customers"), accountant, "{\"name\":\"kilimo bora ltd\",\"phone\":\"0754111222\",\"active\":true}").andExpect(jsonPath("$.code").value("CUSTOMER_EXISTS"));
        JsonNode cc = s.body(s.call(post("/api/finance/charges"), accountant, "{\"customerId\":" + cust + ",\"description\":\"Hall hire, 2 days\",\"lines\":[{\"feeItemId\":"
                + idCard + ",\"quantity\":2,\"unitAmount\":150000,\"note\":\"Main Hall\"}]}").andExpect(status().isOk()));
        assertThat(cc.get("payerType").asString()).isEqualTo("CUSTOMER");
        assertThat(cc.get("total").decimalValue()).isEqualByComparingTo("300000");
        assertThat(cc.get("controlNo").asString()).isNotBlank();
        s.call(post("/api/finance/charges/" + cc.get("invoiceId").asLong() + "/cancel"), accountant, "{\"reason\":\"no\"}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/finance/charges/" + cc.get("invoiceId").asLong() + "/cancel"), accountant, "{\"reason\":\"Booking withdrawn by the customer\"}")
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // a debt is written off only for a student who has left
        s.call(post("/api/finance/adjustments"), accountant, writeOff(sb, invB, "270000")).andExpect(jsonPath("$.code").value("STILL_STUDYING"));
        tenantWork.run(inst.tenant(), () -> {
            Student st = students.findById(sb).orElseThrow();
            st.setStatus(Student.Status.DISCONTINUED);
            students.save(st);
        });
        assertThat(s.body(s.call(get("/api/finance/adjustments/options?studentId=" + sb), accountant, null)).get("canWriteOff").asBoolean()).isTrue();
        s.call(post("/api/finance/adjustments"), accountant, writeOff(sb, invB, "999999")).andExpect(jsonPath("$.code").value("WAIVER_TOO_LARGE"));
        long wo = s.body(s.call(post("/api/finance/adjustments"), accountant, writeOff(sb, invB, "270000")).andExpect(status().isOk())).get("id").asLong();
        assertThat(s.body(s.call(post("/api/finance/adjustments/" + wo + "/approve"), bursar, "{}")).get("documentNo").asString()).contains("/WO/");
        assertThat(s.body(s.call(get("/api/finance/students/" + sb + "/statement"), registrar, null)).get("balance").decimalValue()).isZero();
        JsonNode dash = s.body(s.call(get("/api/finance/dashboard?academicYearId=" + yearId), bursar, null));
        assertThat(dash.get("writtenOff").decimalValue()).isEqualByComparingTo("270000");
        assertThat(dash.get("waived").decimalValue()).isZero();

        // clearance complete: the caution money a paid is offered back as a refund, once
        tenantWork.run(inst.tenant(), () -> events.publishEvent(new ClearanceCompletedEvent(990001L, sa)));
        tenantWork.run(inst.tenant(), () -> events.publishEvent(new ClearanceCompletedEvent(990001L, sa)));
        JsonNode open = s.body(s.call(get("/api/finance/adjustments?open=true"), bursar, null));
        JsonNode cautionRefund = null;
        for (JsonNode x : open) if ("CLEARANCE".equals(x.path("origin").asString())) {
            assertThat(cautionRefund).isNull();
            cautionRefund = x;
        }
        assertThat(cautionRefund).isNotNull();
        assertThat(cautionRefund.get("kind").asString()).isEqualTo("REFUND");
        assertThat(cautionRefund.get("amount").decimalValue()).isEqualByComparingTo("50000");
        assertThat(cautionRefund.get("invoiceId").asLong()).isEqualTo(invA);

        // a signed-off month is closed to back-dated postings by people; money from GePG still lands
        LocalDate lastMonth = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam")).minusMonths(1).withDayOfMonth(1);
        tenantWork.run(inst.tenant(), () -> jdbc.update("""
                insert into reconciliation_signoffs (tenant_id, month, days_reconciled, total_collected, signed_at, signed_by, signed_by_name)
                values (cims_current_tenant(), ?, 30, 0, now(), 1, 'Bursar')""", lastMonth));
        assertThatThrownBy(() -> tenantWork.run(inst.tenant(), () -> billing.postDirect(invoices.findById(invA).orElseThrow(), new BigDecimal("1000"),
                Payment.Source.BANK, "BANK", "SLIP-1", null, lastMonth.plusDays(3).atStartOfDay(ZoneId.of("Africa/Dar_es_Salaam")).toOffsetDateTime())))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("signed off");
        tenantWork.run(inst.tenant(), () -> billing.postDirect(invoices.findById(invA).orElseThrow(), new BigDecimal("1000"),
                Payment.Source.BANK, "BANK", "SLIP-2", null, OffsetDateTime.now()));

        // the morning sweep uses credit that was there before an invoice (credit from before b196): an open charge is paid from it
        long open2 = s.body(s.call(post("/api/finance/charges"), accountant, "{\"studentId\":" + sa + ",\"description\":\"Transcript\",\"lines\":[{\"feeItemId\":"
                + idCard + ",\"quantity\":1,\"unitAmount\":50000}]}")).get("invoiceId").asLong();
        BigDecimal owed = s.body(s.call(get("/api/finance/students/" + sa + "/statement"), registrar, null)).get("balance").decimalValue();
        assertThat(owed).isEqualByComparingTo("29000");      // 21,000 of credit (20,000 + the 1,000 bank slip) used at once
        tenantWork.run(inst.tenant(), () -> jdbc.update("update payments set unallocated_amount = 4000 where receipt_no = (select min(receipt_no) from payments p join invoices i on i.id = p.invoice_id where i.id = ? and p.source <> 'INTERNAL')", invA));
        TenantContext.runAs(inst.tenant().toInfo(), () -> credit.payersToSweep().forEach(r ->
                credit.applyInNewTransaction(tz.co.msingi.cims.finance.domain.Invoice.PayerType.valueOf((String) r.get("payer_type")), ((Number) r.get("payer_id")).longValue())));
        assertThat(s.body(s.call(get("/api/finance/students/" + sa + "/statement"), registrar, null)).get("balance").decimalValue()).isEqualByComparingTo("25000");
        assertThat(open2).isPositive();
    }

    private long item(String code, String name, String category, int priority) throws Exception {
        return s.body(s.call(post("/api/finance/fee-items"), accountant, "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"category\":\"" + category + "\","
                + "\"allocationPriority\":" + priority + ",\"active\":true}")).get("id").asLong();
    }

    private long annual(long studentId) throws Exception {
        for (JsonNode i : s.body(s.call(get("/api/finance/students/" + studentId + "/statement"), registrar, null)).get("invoices")) {
            if (i.get("purpose").asString().equals("ANNUAL_FEES")) return i.get("id").asLong();
        }
        throw new AssertionError("no annual invoice");
    }

    private void pay(Applicant a, long invoiceId, String amount) throws Exception {
        s.call(post("/api/applicant/invoices/" + invoiceId + "/simulate-payment"), a.token(), "{\"amount\":" + amount + "}").andExpect(status().isOk());
    }

    private static String transfer(long studentId, long paymentId, long targetInvoiceId) {
        return "{\"kind\":\"TRANSFER\",\"studentId\":" + studentId + ",\"paymentId\":" + paymentId + ",\"targetInvoiceId\":" + targetInvoiceId
                + ",\"reason\":\"The parent paid the sibling's fees with the wrong control number\",\"evidenceRef\":\"Parent's letter and bank slip\"}";
    }

    private static String writeOff(long studentId, long invoiceId, String amount) {
        return "{\"kind\":\"WRITE_OFF\",\"studentId\":" + studentId + ",\"invoiceId\":" + invoiceId + ",\"amount\":" + amount
                + ",\"reason\":\"Discontinued; the debt cannot be recovered\",\"evidenceRef\":\"Board minute 22/2027\"}";
    }
}
