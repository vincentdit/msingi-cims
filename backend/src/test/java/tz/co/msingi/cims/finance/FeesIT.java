package tz.co.msingi.cims.finance;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BP-06: fee structures approved by the Bursar, annual billing, allocation, clearance for registration, reports. */
@IntegrationTest
class FeesIT {

    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingVenue":"Main Hall","documentsToBring":["Original CSEE certificate"],
             "signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TransactionTemplate tx;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    <T> T db(java.util.function.Supplier<T> work) {
        return tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> work.get()));
    }
    @Autowired ApplicationRepository applications;

    AdmissionScenario s;
    String officer, chair, registrar, bursar, accountant, viewer;
    long yearId;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "F" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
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
    void feeStructuresAreApprovedByTheBursarAndVersioned() throws Exception {
        long reg = item("REG", "Registration fee", "REGISTRATION", 10);
        long tuition = item("TUITION", "Tuition fee", "TUITION", 50);
        s.call(post("/api/finance/fee-items"), accountant, itemJson("REG", "Again", "OTHER", 5)).andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));

        JsonNode v1 = s.body(s.call(post("/api/finance/fee-structures"), accountant, structureJson(reg, tuition, 1)).andExpect(status().isOk()));
        assertThat(v1.get("status").asString()).isEqualTo("DRAFT");
        assertThat(v1.get("total").decimalValue()).isEqualByComparingTo("620000");
        assertThat(v1.get("foreignTotal").decimalValue()).isEqualByComparingTo("920000");
        assertThat(v1.get("firstInstalment").decimalValue()).isEqualByComparingTo("320000");
        s.call(post("/api/finance/fee-structures"), accountant, structureJson(reg, tuition, 2)).andExpect(jsonPath("$.code").value("INVALID_YEAR_OF_STUDY"));

        // b180: a draft is saved again with the same items (one amount changed): the window closes, no "conflicts with existing data"
        s.call(put("/api/finance/fee-structures/" + v1.get("id").asLong()), accountant, "{\"notes\":\"For demo only\",\"lines\":[{\"feeItemId\":" + reg
                + ",\"amount\":30000,\"instalment\":1},{\"feeItemId\":" + tuition + ",\"amount\":300000,\"instalment\":1},{\"feeItemId\":" + tuition
                + ",\"amount\":300000,\"instalment\":2}]}").andExpect(status().isOk()).andExpect(jsonPath("$.total").value(630000));
        s.call(put("/api/finance/fee-structures/" + v1.get("id").asLong()), accountant, "{\"lines\":["
                        + "{\"feeItemId\":" + reg + ",\"amount\":20000,\"instalment\":1},"
                        + "{\"feeItemId\":" + tuition + ",\"amount\":300000,\"foreignAmount\":450000,\"instalment\":1},"
                        + "{\"feeItemId\":" + tuition + ",\"amount\":300000,\"foreignAmount\":450000,\"instalment\":2}]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(620000));

        // only the Bursar approves
        s.call(post("/api/finance/fee-structures/" + v1.get("id").asLong() + "/approve"), accountant, null).andExpect(status().isForbidden());
        s.call(post("/api/finance/fee-structures/" + v1.get("id").asLong() + "/approve"), bursar, null)
                .andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.approvedByName").value("Staff bursar"));
        s.call(put("/api/finance/fee-structures/" + v1.get("id").asLong()), accountant, "{\"lines\":[{\"feeItemId\":" + reg + ",\"amount\":1,\"instalment\":1}]}")
                .andExpect(jsonPath("$.code").value("NOT_A_DRAFT"));

        // a new version while the approved one stays in use; one draft at a time
        JsonNode v2 = s.body(s.call(post("/api/finance/fee-structures/" + v1.get("id").asLong() + "/revise"), accountant, null));
        assertThat(v2.get("structureVersion").asInt()).isEqualTo(2);
        s.call(post("/api/finance/fee-structures"), accountant, structureJson(reg, tuition, 1)).andExpect(jsonPath("$.code").value("DRAFT_EXISTS"));
        s.call(post("/api/finance/fee-structures/" + v2.get("id").asLong() + "/approve"), bursar, null).andExpect(status().isOk());
        JsonNode list = s.body(s.call(get("/api/finance/fee-structures?academicYearId=" + yearId), viewer, null).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("status")).containsExactly("APPROVED", "SUPERSEDED");

        // the person who prepared a version cannot approve it
        JsonNode v3 = s.body(s.call(post("/api/finance/fee-structures/" + v2.get("id").asLong() + "/revise"), bursar, null));
        assertThat(v3.get("canApprove").asBoolean()).isFalse();
        s.call(post("/api/finance/fee-structures/" + v3.get("id").asLong() + "/approve"), bursar, null)
                .andExpect(jsonPath("$.code").value("SEGREGATION_OF_DUTIES"));
        s.call(post("/api/finance/fee-structures"), viewer, structureJson(reg, tuition, 1)).andExpect(status().isForbidden());
    }

    @Test
    void acceptanceBillsAllocatesAndClearanceGatesRegistration() throws Exception {
        approvedStructure();
        s.call(put("/api/finance/clearance-gates/REGISTRATION"), bursar,
                "{\"enabled\":true,\"minPercentPaid\":0,\"firstInstalmentRequired\":true}").andExpect(status().isOk());
        s.call(put("/api/finance/clearance-gates/REGISTRATION"), accountant, "{\"enabled\":false,\"minPercentPaid\":0}").andExpect(status().isForbidden());

        Applicant a = s.apply("S0101/0001");
        s.admit(officer, chair, a);

        // the annual invoice was raised on acceptance, with a control number and the reporting date as due date
        JsonNode account = account(a);
        JsonNode annual = annualInvoice(account);
        long invoiceId = annual.get("id").asLong();
        assertThat(annual.get("total").decimalValue()).isEqualByComparingTo("620000");
        assertThat(annual.get("controlNo").asString()).startsWith("99");
        assertThat(annual.get("dueDate").asString()).isEqualTo("2027-09-27");
        assertThat(annual.get("payerType").asString()).isEqualTo("APPLICANT");

        // a part payment goes to the registration fee first, then tuition (first instalment)
        pay(a, invoiceId, "100000");
        annual = annualInvoice(account(a));
        assertThat(annual.get("status").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(lineByCode(annual, "REG", 1).get("paid").decimalValue()).isEqualByComparingTo("20000");
        assertThat(lineByCode(annual, "TUITION", 1).get("paid").decimalValue()).isEqualByComparingTo("80000");
        assertThat(lineByCode(annual, "TUITION", 2).get("paid").decimalValue()).isZero();

        // hand-over: the invoice and its payments move to the student
        long studentId = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}"))
                .at("/students/0/studentId").asLong();
        JsonNode statement = s.body(s.call(get("/api/finance/students/" + studentId + "/statement"), registrar, null).andExpect(status().isOk()));
        assertThat(annualInvoice(statement).get("payerType").asString()).isEqualTo("STUDENT");
        assertThat(statement.get("paid").decimalValue()).isEqualByComparingTo("100000");
        assertThat(statement.get("registrationNo").asString()).startsWith(s.tenant + "/");

        // registration is blocked until the first instalment is paid
        s.call(put("/api/registry/students/" + studentId + "/first-registration"), registrar,
                "{\"documents\":[{\"item\":\"Original CSEE certificate\",\"verified\":true}]}").andExpect(status().isOk());
        s.call(post("/api/registry/students/" + studentId + "/first-registration/approve"), registrar, null)
                .andExpect(jsonPath("$.code").value("FINANCIAL_CLEARANCE_REQUIRED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("TZS 220,000 still to pay")));
        JsonNode clearance = s.body(s.call(get("/api/finance/students/" + studentId + "/clearance"), registrar, null));
        assertThat(clearance.get("cleared").asBoolean()).isFalse();
        assertThat(clearance.get("amountNeeded").decimalValue()).isEqualByComparingTo("220000");
        // b242: what a rule would clear before it is saved: here one student, 100,000 of 620,000 paid, 320,000 in the first instalment
        JsonNode impact = s.body(s.call(get("/api/finance/clearance-gates/impact?minPercent=0&firstInstalment=true&academicYearId=" + yearId), accountant, null)
                .andExpect(status().isOk()));
        assertThat(impact.get("students").asInt()).isEqualTo(1);
        assertThat(impact.at("/rule/cleared").asInt()).isZero();
        assertThat(impact.at("/rule/notCleared").asInt()).isEqualTo(1);
        assertThat(impact.at("/programmes/0/firstInstalmentPercent").asInt()).isEqualTo(52);
        assertThat(impact.at("/programmes/0/typicalFees").decimalValue()).isEqualByComparingTo("620000");
        assertThat(s.body(s.call(get("/api/finance/clearance-gates/impact?minPercent=10&academicYearId=" + yearId), accountant, null))
                .at("/rule/cleared").asInt()).isEqualTo(1);
        s.call(get("/api/finance/clearance-gates/impact?minPercent=120"), accountant, null).andExpect(jsonPath("$.code").value("INVALID_PERCENT"));

        pay(a, invoiceId, "220000");
        assertThat(s.body(s.call(get("/api/finance/clearance-gates/impact?minPercent=0&firstInstalment=true&academicYearId=" + yearId), accountant, null))
                .at("/rule/cleared").asInt()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/finance/students/" + studentId + "/clearance"), registrar, null)).get("cleared").asBoolean()).isTrue();
        s.call(post("/api/registry/students/" + studentId + "/first-registration/approve"), registrar, null)
                .andExpect(jsonPath("$.summary.status").value("ACTIVE"));

        // an overpayment is kept as credit
        pay(a, invoiceId, "400000");
        account = account(a);
        assertThat(annualInvoice(account).get("status").asString()).isEqualTo("PAID");
        assertThat(account.get("credit").decimalValue()).isEqualByComparingTo("100000");

        // billing runs never bill twice
        s.call(post("/api/finance/billing-runs"), accountant, "{\"academicYearId\":" + yearId + "}")
                .andExpect(jsonPath("$.billed").value(0)).andExpect(jsonPath("$.alreadyBilled").value(1));

        // collections by fee item, including the credit; nothing owed
        String today = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam")).toString();
        JsonNode c = s.body(s.call(get("/api/finance/reports/collections?from=" + today + "&to=" + today), bursar, null).andExpect(status().isOk()));
        assertThat(c.get("total").decimalValue()).isEqualByComparingTo("720000");
        assertThat(c.get("credit").decimalValue()).isEqualByComparingTo("100000");
        assertThat(amountFor(c.get("byFeeItem"), "REG")).isEqualByComparingTo("20000");
        assertThat(amountFor(c.get("byFeeItem"), "TUITION")).isEqualByComparingTo("600000");
        assertThat(amountFor(c.get("byFeeItem"), "CREDIT")).isEqualByComparingTo("100000");
        assertThat(s.body(s.call(get("/api/finance/reports/debtors?academicYearId=" + yearId), bursar, null)).get("count").asInt()).isZero();
        String csv = s.text(s.call(get("/api/finance/reports/collections.csv?from=" + today + "&to=" + today), accountant, null).andExpect(status().isOk()));
        assertThat(csv.lines().count()).isEqualTo(4); // header + three payments
    }

    /** b220: a fee structure entered wrongly is deleted: a draft directly, an approved one through the Bursar's approval. */
    @Test
    void feeStructuresEnteredWronglyAreDeletedThroughTheirApproval() throws Exception {
        long reg = item("REG", "Registration fee", "REGISTRATION", 10);
        long tuition = item("TUITION", "Tuition fee", "TUITION", 50);
        String base = "/api/finance/fee-structures/";
        // a draft: deleted directly by the Bursar's office
        long draft = s.body(s.call(post("/api/finance/fee-structures"), accountant, structureJson(reg, tuition, 1))).get("id").asLong();
        assertThat(s.body(s.call(get(base + draft), accountant, null)).get("canDelete").asBoolean()).isTrue();
        s.call(delete(base + draft), viewer, null).andExpect(status().isForbidden());
        s.call(delete(base + draft), accountant, null).andExpect(status().isNoContent());
        s.call(get(base + draft), accountant, null).andExpect(status().isNotFound());

        // version 1 approved, then version 2 approved (version 1 superseded)
        long v1 = s.body(s.call(post("/api/finance/fee-structures"), accountant, structureJson(reg, tuition, 1))).get("id").asLong();
        s.call(post(base + v1 + "/approve"), bursar, null).andExpect(status().isOk());
        long v2 = s.body(s.call(post(base + v1 + "/revise"), accountant, null)).get("id").asLong();
        s.call(post(base + v2 + "/approve"), bursar, null).andExpect(status().isOk());

        // an approved structure is not deleted directly: the deletion is requested with a reason
        s.call(delete(base + v2), accountant, null).andExpect(jsonPath("$.code").value("APPROVAL_NEEDED"));
        s.call(post(base + v2 + "/deletion"), accountant, "{\"reason\":\" \"}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        JsonNode asked = s.body(s.call(post(base + v2 + "/deletion"), accountant, "{\"reason\":\"Tuition entered for the wrong programme\"}")
                .andExpect(status().isOk()));
        assertThat(asked.get("deletionRequestedByName").asString()).isEqualTo("Staff accountant");
        assertThat(asked.get("status").asString()).isEqualTo("APPROVED");   // still in use until the Bursar decides
        s.call(post(base + v2 + "/deletion"), accountant, "{\"reason\":\"Again\"}").andExpect(jsonPath("$.code").value("ALREADY_REQUESTED"));
        assertThat(s.body(s.call(get(base + v2), bursar, null)).get("canDecideDeletion").asBoolean()).isTrue();
        s.call(post(base + v2 + "/deletion/approve"), accountant, null).andExpect(status().isForbidden());
        s.call(post(base + v2 + "/deletion/approve"), bursar, null).andExpect(status().isNoContent());
        s.call(get(base + v2), bursar, null).andExpect(status().isNotFound());
        // the version it had replaced is in use again
        s.call(get(base + v1), bursar, null).andExpect(jsonPath("$.status").value("APPROVED"));

        // the one who asked cannot approve; a Bursar can return the request
        s.call(post(base + v1 + "/deletion"), bursar, "{\"reason\":\"Checking\"}").andExpect(status().isOk());
        s.call(post(base + v1 + "/deletion/approve"), bursar, null).andExpect(jsonPath("$.code").value("SEGREGATION_OF_DUTIES"));
        s.call(post(base + v1 + "/deletion/reject"), bursar, "{\"reason\":\"Amounts are right\"}")
                .andExpect(jsonPath("$.deletionRequestedByName").doesNotExist()).andExpect(jsonPath("$.status").value("APPROVED"));

        // once invoices were raised from it, it stays (revise it instead)
        Applicant a = s.apply("S0101/0001");
        s.admit(officer, chair, a);
        s.call(post(base + v1 + "/deletion"), accountant, "{\"reason\":\"Wrong\"}").andExpect(jsonPath("$.code").value("HAS_INVOICES"));
        assertThat(s.body(s.call(get(base + v1), accountant, null)).get("canRequestDeletion").asBoolean()).isFalse();
    }

    /** b219: payment history by student and the programme / level report, with exports under the college letterhead. */
    @Test
    void paymentHistoryAndProgrammeReports() throws Exception {
        approvedStructure();
        Applicant a = s.apply("S0101/0001");
        s.admit(officer, chair, a);
        long invoiceId = annualInvoice(account(a)).get("id").asLong();
        pay(a, invoiceId, "100000");
        pay(a, invoiceId, "50000");
        long studentId = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}"))
                .at("/students/0/studentId").asLong();
        String regNo = s.body(s.call(get("/api/finance/students/" + studentId + "/statement"), registrar, null)).get("registrationNo").asString();

        // search by registration number (or part of the name); the list carries billed, paid, balance and the payments
        JsonNode list = s.body(s.call(get("/api/finance/student-accounts?q=" + regNo), accountant, null).andExpect(status().isOk()));
        assertThat(list.at("/totals/students").asInt()).isEqualTo(1);
        JsonNode row = list.at("/rows/0");
        assertThat(row.get("studentId").asLong()).isEqualTo(studentId);
        assertThat(row.get("billed").decimalValue()).isEqualByComparingTo("620000");
        assertThat(row.get("paid").decimalValue()).isEqualByComparingTo("150000");
        assertThat(row.get("balance").decimalValue()).isEqualByComparingTo("470000");
        assertThat(row.get("payments").asInt()).isEqualTo(2);
        assertThat(s.body(s.call(get("/api/finance/student-accounts?q=nobody-like-this"), accountant, null)).at("/totals/students").asInt()).isZero();

        // b221: narrowed to dates: nothing billed or paid next year; everything today; the period is in the scope
        String tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).plusDays(1).toString();
        String today = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).toString();
        JsonNode later = s.body(s.call(get("/api/finance/student-accounts?q=" + regNo + "&from=" + tomorrow), accountant, null).andExpect(status().isOk()));
        assertThat(later.at("/rows/0/billed").decimalValue()).isEqualByComparingTo("0");
        assertThat(later.at("/rows/0/payments").asInt()).isZero();
        assertThat(later.get("scope").asString()).contains("from ");
        JsonNode now = s.body(s.call(get("/api/finance/student-accounts?q=" + regNo + "&from=" + today + "&to=" + today), accountant, null));
        assertThat(now.at("/rows/0/billed").decimalValue()).isEqualByComparingTo("620000");
        assertThat(now.at("/rows/0/payments").asInt()).isEqualTo(2);
        assertThat(s.body(s.call(get("/api/finance/student-accounts/" + studentId + "?from=" + tomorrow), accountant, null)).get("payments")).isEmpty();
        s.call(get("/api/finance/student-accounts?from=" + tomorrow + "&to=" + today), accountant, null).andExpect(status().is4xxClientError());
        s.call(get("/api/finance/student-accounts/report.pdf?from=" + today), bursar, null).andExpect(status().isOk());

        // by programme and level
        int level = row.get("ntaLevel").isNull() ? 0 : row.get("ntaLevel").asInt();
        JsonNode byProgramme = s.body(s.call(get("/api/finance/student-accounts?programmeId=" + s.inst.programmeId()
                + (level > 0 ? "&ntaLevel=" + level : "") + "&yearOfStudy=1&academicYearId=" + yearId), bursar, null));
        assertThat(byProgramme.at("/totals/students").asInt()).isEqualTo(1);
        assertThat(byProgramme.at("/totals/owing").asInt()).isEqualTo(1);
        assertThat(byProgramme.get("scope").asString()).contains("Year 1");
        if (level > 0) {
            assertThat(s.body(s.call(get("/api/finance/student-accounts?ntaLevel=" + (level + 1)), bursar, null)).at("/totals/students").asInt()).isZero();
        }

        // the student's details: each payment with receipt, method and reference, and the fees billed
        JsonNode one = s.body(s.call(get("/api/finance/student-accounts/" + studentId), viewer, null).andExpect(status().isOk()));
        assertThat(one.get("payments")).hasSize(2);
        assertThat(one.at("/payments/0/amount").decimalValue()).isEqualByComparingTo("100000");
        assertThat(one.at("/payments/0/receiptNo").asString()).isNotBlank();
        assertThat(one.at("/payments/0/method").asString()).isNotBlank();
        assertThat(one.get("invoices").findValuesAsString("invoiceNo")).isNotEmpty();

        // exports: PDF and Excel, for one student, the list, and every student's own statement
        byte[] pdf = s.call(get("/api/finance/student-accounts/" + studentId + "/statement.pdf"), accountant, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
        byte[] xlsx = s.call(get("/api/finance/student-accounts/" + studentId + "/statement.xlsx"), accountant, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()).isNotBlank();
        }
        byte[] report = s.call(get("/api/finance/student-accounts/report.pdf?programmeId=" + s.inst.programmeId()), bursar, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(report, 0, 5)).isEqualTo("%PDF-");
        byte[] all = s.call(get("/api/finance/student-accounts/statements.xlsx?programmeId=" + s.inst.programmeId()), bursar, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(all))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(2);   // the summary, then the student's own sheet
            assertThat(wb.getSheetName(1)).isEqualTo(regNo.replace('/', '-'));
        }
        byte[] allPdf = s.call(get("/api/finance/student-accounts/statements.pdf?programmeId=" + s.inst.programmeId()), bursar, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(allPdf, 0, 5)).isEqualTo("%PDF-");
        s.call(get("/api/finance/student-accounts/report.doc"), bursar, null).andExpect(jsonPath("$.code").value("FORMAT"));
        // the Registrar sees one student's statement elsewhere, not the finance reports
        s.call(get("/api/finance/student-accounts"), registrar, null).andExpect(status().isForbidden());
    }

    @Test
    void billingRunCatchesUpAndForeignRatesApply() throws Exception {
        Applicant a = s.apply("S0101/0001");
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(t ->
                applications.findById(a.applicationId()).orElseThrow().getApplicant().setNationality("Kenyan")));
        s.admit(officer, chair, a);
        assertThat(account(a).get("invoices").findValuesAsString("purpose")).doesNotContain("ANNUAL_FEES"); // no structure yet

        approvedStructure();
        s.call(post("/api/finance/billing-runs"), accountant, "{\"academicYearId\":" + yearId + "}")
                .andExpect(jsonPath("$.billed").value(1));
        assertThat(annualInvoice(account(a)).get("total").decimalValue()).isEqualByComparingTo("920000"); // foreign rates
        s.call(post("/api/finance/billing-runs"), accountant, "{\"academicYearId\":" + yearId + "}")
                .andExpect(jsonPath("$.billed").value(0)).andExpect(jsonPath("$.alreadyBilled").value(1));

        JsonNode debtors = s.body(s.call(get("/api/finance/reports/debtors?academicYearId=" + yearId), bursar, null));
        assertThat(debtors.get("count").asInt()).isEqualTo(1);
        assertThat(debtors.at("/rows/0/bucket").asString()).isEqualTo("NOT_DUE");
        assertThat(debtors.get("totalBalance").decimalValue()).isEqualByComparingTo("920000");
    }

    @Test
    void accountsArePrivate() throws Exception {
        approvedStructure();
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 400);
        s.admit(officer, chair, a, b);
        long aInvoice = annualInvoice(account(a)).get("id").asLong();
        s.call(post("/api/applicant/invoices/" + aInvoice + "/simulate-payment"), b.token(), "{}").andExpect(status().isNotFound());
        s.call(post("/api/applicant/invoices/" + aInvoice + "/control-number"), b.token(), null).andExpect(status().isNotFound());
        s.call(get("/api/finance/reports/debtors"), registrar, null).andExpect(status().isForbidden());
        s.call(get("/api/finance/fee-structures?academicYearId=" + yearId), a.token(), null).andExpect(status().isForbidden());

        String other = "G" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution o = data.institution(other, BigDecimal.ZERO);
        data.staff(o.tenant(), "bursar", Role.BURSAR);
        AdmissionScenario os = new AdmissionScenario(mvc, json, other, o);
        assertThat(os.body(os.call(get("/api/finance/fee-structures?academicYearId=" + yearId), os.staffToken("bursar"), null))).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private long item(String code, String name, String category, int priority) throws Exception {
        return s.body(s.call(post("/api/finance/fee-items"), accountant, itemJson(code, name, category, priority)).andExpect(status().isOk()))
                .get("id").asLong();
    }

    private static String itemJson(String code, String name, String category, int priority) {
        return "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"category\":\"" + category + "\",\"allocationPriority\":" + priority + ",\"active\":true}";
    }

    @Test
    void aStructuresInstalmentsCanBeAppliedToInvoicesAlreadyIssued() throws Exception {
        // b243: billed with everything in the first instalment, then split: the invoices follow without billing anyone again
        long reg = item("REG", "Registration fee", "REGISTRATION", 10);
        long tuition = item("TUITION", "Tuition fee", "TUITION", 50);
        String allFirst = "{\"academicYearId\":" + yearId + ",\"programmeId\":" + s.inst.programmeId() + ",\"yearOfStudy\":1,\"lines\":["
                + "{\"feeItemId\":" + reg + ",\"amount\":20000,\"instalment\":1},{\"feeItemId\":" + tuition + ",\"amount\":600000,\"instalment\":1}]}";
        long v1 = s.body(s.call(post("/api/finance/fee-structures"), accountant, allFirst)).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + v1 + "/approve"), bursar, null).andExpect(jsonPath("$.status").value("APPROVED"));
        Applicant a = s.apply("S0101/0001");
        s.admit(officer, chair, a);
        long invoiceId = annualInvoice(account(a)).get("id").asLong();
        pay(a, invoiceId, "400000");
        assertThat(lineByCode(annualInvoice(account(a)), "TUITION", 1).get("amount").decimalValue()).isEqualByComparingTo("600000");

        long v2 = s.body(s.call(post("/api/finance/fee-structures/" + v1 + "/revise"), accountant, null)).get("id").asLong();
        s.call(put("/api/finance/fee-structures/" + v2), accountant, structureJson(reg, tuition, 1).replace(",\"foreignAmount\":450000", ""))
                .andExpect(status().isOk());
        s.call(post("/api/finance/fee-structures/" + v2 + "/apply-instalments"), bursar, null).andExpect(jsonPath("$.code").value("STRUCTURE_NOT_APPROVED"));
        s.call(post("/api/finance/fee-structures/" + v2 + "/approve"), bursar, null).andExpect(jsonPath("$.status").value("APPROVED"));
        s.call(post("/api/finance/fee-structures/" + v2 + "/apply-instalments"), accountant, null).andExpect(status().isForbidden());

        JsonNode preview = s.body(s.call(post("/api/finance/fee-structures/" + v2 + "/apply-instalments"), bursar, null).andExpect(status().isOk()));
        assertThat(preview.get("applied").asBoolean()).isFalse();
        assertThat(preview.get("changed").asInt()).isEqualTo(1);
        assertThat(lineByCode(annualInvoice(account(a)), "TUITION", 1).get("amount").decimalValue()).isEqualByComparingTo("600000");   // nothing yet

        JsonNode done = s.body(s.call(post("/api/finance/fee-structures/" + v2 + "/apply-instalments?apply=true"), bursar, null).andExpect(status().isOk()));
        assertThat(done.get("changed").asInt()).isEqualTo(1);
        JsonNode inv = annualInvoice(account(a));
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("620000");
        assertThat(inv.get("paid").decimalValue()).isEqualByComparingTo("400000");
        assertThat(lineByCode(inv, "REG", 1).get("paid").decimalValue()).isEqualByComparingTo("20000");
        assertThat(lineByCode(inv, "TUITION", 1).get("amount").decimalValue()).isEqualByComparingTo("300000");
        assertThat(lineByCode(inv, "TUITION", 1).get("paid").decimalValue()).isEqualByComparingTo("300000");
        assertThat(lineByCode(inv, "TUITION", 2).get("amount").decimalValue()).isEqualByComparingTo("300000");
        assertThat(lineByCode(inv, "TUITION", 2).get("paid").decimalValue()).isEqualByComparingTo("80000");
        assertThat(db(() -> jdbc.queryForObject("select sum(pa.amount) from payment_allocations pa join invoice_lines l on l.id = pa.invoice_line_id where l.invoice_id = ?",
                java.math.BigDecimal.class, invoiceId))).isEqualByComparingTo("400000");
        // a second run finds nothing more to change
        assertThat(s.body(s.call(post("/api/finance/fee-structures/" + v2 + "/apply-instalments?apply=true"), bursar, null)).get("alreadySo").asInt()).isEqualTo(1);
        // and later payments go on as usual: the rest clears it
        pay(a, invoiceId, "220000");
        assertThat(annualInvoice(account(a)).get("status").asString()).isEqualTo("PAID");
    }

    @Test
    void structuresWithEverythingInTheFirstInstalmentAreSplitApprovedAndAppliedTogether() throws Exception {
        // b244: the year's structures that put everything in the first instalment: drafts with tuition split, all approved, all applied
        long reg = item("REG", "Registration fee", "REGISTRATION", 10);
        long tuition = item("TUITION", "Tuition fee", "TUITION", 50);
        String allFirst = "{\"academicYearId\":" + yearId + ",\"programmeId\":" + s.inst.programmeId() + ",\"yearOfStudy\":1,\"lines\":["
                + "{\"feeItemId\":" + reg + ",\"amount\":20000,\"instalment\":1},{\"feeItemId\":" + tuition + ",\"amount\":600001,\"foreignAmount\":900000,\"instalment\":1}]}";
        long v1 = s.body(s.call(post("/api/finance/fee-structures"), accountant, allFirst)).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + v1 + "/approve"), bursar, null).andExpect(status().isOk());
        Applicant a = s.apply("S0101/0001");
        s.admit(officer, chair, a);
        long invoiceId = annualInvoice(account(a)).get("id").asLong();
        pay(a, invoiceId, "400000");

        JsonNode plan = s.body(s.call(get("/api/finance/fee-structures/all-in-first?academicYearId=" + yearId), bursar, null).andExpect(status().isOk()));
        assertThat(plan.get("allInFirst").asInt()).isEqualTo(1);
        assertThat(plan.get("items").get(0).get("category").asString()).isEqualTo("TUITION");
        s.call(post("/api/finance/fee-structures/split"), accountant, "{\"academicYearId\":" + yearId + ",\"feeItemIds\":[" + tuition + "],\"shares\":[50,50]}")
                .andExpect(status().isForbidden());
        s.call(post("/api/finance/fee-structures/split"), bursar, "{\"academicYearId\":" + yearId + ",\"feeItemIds\":[" + tuition + "],\"shares\":[50,40]}")
                .andExpect(jsonPath("$.code").value("SHARES_INVALID"));
        JsonNode split = s.body(s.call(post("/api/finance/fee-structures/split"), bursar,
                "{\"academicYearId\":" + yearId + ",\"feeItemIds\":[" + tuition + "],\"shares\":[50,50]}").andExpect(status().isOk()));
        assertThat(split.get("done").asInt()).isEqualTo(1);
        // a second split finds the draft waiting and leaves it
        JsonNode again = s.body(s.call(post("/api/finance/fee-structures/split"), bursar,
                "{\"academicYearId\":" + yearId + ",\"feeItemIds\":[" + tuition + "],\"shares\":[50,50]}"));
        assertThat(again.get("done").asInt()).isZero();
        assertThat(again.get("skipped").size()).isEqualTo(1);

        // the bursar prepared the draft, so the bursar cannot approve it; a second bursar can
        JsonNode mine = s.body(s.call(post("/api/finance/fee-structures/approve-drafts?academicYearId=" + yearId), bursar, null).andExpect(status().isOk()));
        assertThat(mine.get("done").asInt()).isZero();
        assertThat(mine.get("skipped").get(0).get("note").asString()).contains("you prepared it");
        data.staff(s.inst.tenant(), "bursar2", Role.BURSAR);
        String bursar2 = s.staffToken("bursar2");
        assertThat(s.body(s.call(post("/api/finance/fee-structures/approve-drafts?academicYearId=" + yearId), bursar2, null)).get("done").asInt()).isEqualTo(1);
        JsonNode v2 = null;
        for (JsonNode f : s.body(s.call(get("/api/finance/fee-structures?academicYearId=" + yearId), bursar, null))) if (f.get("status").asString().equals("APPROVED")) v2 = f;
        assertThat(v2.get("structureVersion").asInt()).isEqualTo(2);
        BigDecimal first = BigDecimal.ZERO, second = BigDecimal.ZERO;
        for (JsonNode l : v2.get("lines")) {
            if (l.get("feeItemCode").asString().equals("TUITION") && l.get("instalment").asInt() == 1) first = l.get("amount").decimalValue();
            if (l.get("feeItemCode").asString().equals("TUITION") && l.get("instalment").asInt() == 2) second = l.get("amount").decimalValue();
        }
        assertThat(first).isEqualByComparingTo("300001");   // what rounding leaves goes to the first instalment
        assertThat(second).isEqualByComparingTo("300000");

        JsonNode preview = s.body(s.call(post("/api/finance/fee-structures/apply-instalments?academicYearId=" + yearId), bursar, null).andExpect(status().isOk()));
        assertThat(preview.get("invoicesChanged").asInt()).isEqualTo(1);
        assertThat(lineByCode(annualInvoice(account(a)), "TUITION", 1).get("amount").decimalValue()).isEqualByComparingTo("600001");
        s.call(post("/api/finance/fee-structures/apply-instalments?academicYearId=" + yearId + "&apply=true"), bursar, null)
                .andExpect(jsonPath("$.invoicesChanged").value(1));
        JsonNode inv = annualInvoice(account(a));
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("620001");
        assertThat(lineByCode(inv, "TUITION", 2).get("amount").decimalValue()).isEqualByComparingTo("300000");
        assertThat(s.body(s.call(get("/api/finance/fee-structures/all-in-first?academicYearId=" + yearId), bursar, null)).get("allInFirst").asInt()).isZero();
    }

    @Test
    void aBankStatementIsMatchedToStudentsAndSentToDataImport() throws Exception {
        // b248: payments made to the bank (e.g. the college's old account) come in from the bank's statement, matched by what the narration carries
        approvedStructure();
        Applicant a = s.apply("S0101/0001");
        s.admit(officer, chair, a);
        long sid = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}")).at("/students/0/studentId").asLong();
        JsonNode st = s.body(s.call(get("/api/registry/students/" + sid), registrar, null));
        String reg = st.at("/summary/registrationNo").asString();
        String name = st.at("/summary/fullName").isMissingNode() ? st.at("/summary/name").asString() : st.at("/summary/fullName").asString();
        String[] parts = name.split(" ");
        String csv = "NMB BANK PLC,,,,,\nAccount statement: TEAPCT collection,,,,,\n,,,,,\n"
                + "Tran Date,Value Date,Narration,Reference,Debit,Credit\n"
                + "10/01/2026,10/01/2026,CASH DEP " + reg.replace("/", " ") + " FEES,GWX1001,,\"200,000.00\"\n"
                + "11/01/2026,11/01/2026,DEPOSIT BY " + parts[0] + " " + parts[parts.length - 1] + ",GWX1002,,150000\n"
                + "12/01/2026,12/01/2026,BANK CHARGES,CHG01,5000,\n"
                + "13/01/2026,13/01/2026,UNKNOWN DEPOSITOR,GWX1003,,90000\n";
        var file = new org.springframework.mock.web.MockMultipartFile("file", "nmb-jan.csv", "text/csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/finance/statement-match").file(file)
                .header("Authorization", "Bearer " + registrar).header("X-Tenant", s.inst.tenant().getCode())).andExpect(status().isForbidden());
        JsonNode m = s.body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/finance/statement-match").file(file)
                .header("Authorization", "Bearer " + accountant).header("X-Tenant", s.inst.tenant().getCode())).andExpect(status().isOk()));
        assertThat(m.get("credits").asInt()).isEqualTo(3);   // the bank charge is a debit
        assertThat(m.get("total").decimalValue()).isEqualByComparingTo("440000");
        JsonNode lines = m.get("lines");
        assertThat(lines.get(0).at("/match/registrationNo").asString()).isEqualTo(reg);
        assertThat(lines.get(0).at("/match/how").asString()).isEqualTo("registration number");
        assertThat(lines.get(0).get("date").asString()).isEqualTo("2026-01-10");
        assertThat(lines.get(1).at("/match/registrationNo").asString()).isEqualTo(reg);
        assertThat(lines.get(1).at("/match/how").asString()).contains("names");
        assertThat(lines.get(2).hasNonNull("match")).isFalse();
        assertThat(s.body(s.call(get("/api/finance/statement-match/students?q=" + parts[parts.length - 1]), accountant, null)).get(0).get("registrationNo").asString()).isEqualTo(reg);

        JsonNode batch = s.body(s.call(post("/api/finance/statement-match/send"), accountant, "{\"fileName\":\"nmb-jan.csv\",\"bank\":\"NMB\",\"lines\":["
                + "{\"registrationNo\":\"" + reg + "\",\"amount\":200000,\"paidDate\":\"2026-01-10\",\"reference\":\"GWX1001\",\"narration\":\"CASH DEP\"},"
                + "{\"registrationNo\":\"" + reg + "\",\"amount\":150000,\"paidDate\":\"2026-01-11\",\"reference\":\"GWX1002\",\"narration\":\"DEPOSIT, by parent\"}]}")
                .andExpect(status().isOk()));
        assertThat(batch.get("kind").asString()).isEqualTo("PAYMENTS");
        assertThat(batch.get("totalRows").asInt()).isEqualTo(2);
        assertThat(batch.get("errorRows").asInt()).isZero();
    }

    private String structureJson(long reg, long tuition, int yearOfStudy) {
        return "{\"academicYearId\":" + yearId + ",\"programmeId\":" + s.inst.programmeId() + ",\"yearOfStudy\":" + yearOfStudy + ",\"lines\":["
                + "{\"feeItemId\":" + reg + ",\"amount\":20000,\"instalment\":1},"
                + "{\"feeItemId\":" + tuition + ",\"amount\":300000,\"foreignAmount\":450000,\"instalment\":1},"
                + "{\"feeItemId\":" + tuition + ",\"amount\":300000,\"foreignAmount\":450000,\"instalment\":2}]}";
    }

    private void approvedStructure() throws Exception {
        long reg = item("REG", "Registration fee", "REGISTRATION", 10);
        long tuition = item("TUITION", "Tuition fee", "TUITION", 50);
        long id = s.body(s.call(post("/api/finance/fee-structures"), accountant, structureJson(reg, tuition, 1))).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + id + "/approve"), bursar, null).andExpect(jsonPath("$.status").value("APPROVED"));
    }

    private JsonNode account(Applicant a) throws Exception {
        return s.body(s.call(get("/api/applicant/account"), a.token(), null).andExpect(status().isOk()));
    }

    private void pay(Applicant a, long invoiceId, String amount) throws Exception {
        s.call(post("/api/applicant/invoices/" + invoiceId + "/simulate-payment"), a.token(), "{\"amount\":" + amount + "}")
                .andExpect(status().isOk());
    }

    private static JsonNode annualInvoice(JsonNode account) {
        for (JsonNode i : account.get("invoices")) if (i.get("purpose").asString().equals("ANNUAL_FEES")) return i;
        throw new AssertionError("no annual invoice in " + account);
    }

    private static JsonNode lineByCode(JsonNode invoice, String code, int instalment) {
        for (JsonNode l : invoice.get("lines")) if (l.get("feeItemCode").asString().equals(code) && l.get("instalment").asInt() == instalment) return l;
        throw new AssertionError("no line " + code + "/" + instalment);
    }

    private static BigDecimal amountFor(JsonNode amounts, String key) {
        for (JsonNode a : amounts) if (a.get("key").asString().equals(key)) return a.get("amount").decimalValue();
        throw new AssertionError("no " + key + " in " + amounts);
    }
}
