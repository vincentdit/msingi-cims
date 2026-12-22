package tz.co.msingi.cims.finance;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b386: Sage exports — balanced daily journals, customers, each document once, and later changes as corrections. */
@IntegrationTest
class SageIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired BillingService billing;

    TestData.Institution inst;
    AdmissionScenario s;
    String bursar, registrar;
    final LocalDate today = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));
    final LocalDate yesterday = today.minusDays(1);
    final LocalDate twoDaysAgo = today.minusDays(2);

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "S" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        bursar = s.staffToken("bursar");
        registrar = s.staffToken("registrar");
    }

    <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    String settings(String product) {
        return """
                {"settings":{"product":"%s","startDate":"%s","fyStartMonth":7,"debtorsAccount":"1100/000","revenueAccount":"4000000","codeMode":"GENERATED",
                 "codeDigits":4,"customerGroup":"STUD"},
                 "accounts":[{"kind":"FEE","item":"tuition","account":"4100000"},{"kind":"BANK","item":"BANK","account":"8400000"},
                             {"kind":"ADJUSTMENT","item":"WAIVER","account":"5500000"},
                             {"kind":"BANKCODE","item":"BANK","account":"CRDB1"}]}""".formatted(product, today.minusDays(30));
    }

    @Test
    void anExportSendsEachDocumentOnceInBalancedDailyJournalsAndLaterChangesAsCorrections() throws Exception {
        s.call(get("/api/sage/preview?upTo=" + yesterday), bursar, null).andExpect(jsonPath("$.code").value("SAGE_NOT_SET_UP"));
        s.call(put("/api/sage/setup"), registrar, settings("PASTEL")).andExpect(status().isForbidden());
        JsonNode setup = s.body(s.call(put("/api/sage/setup"), bursar, settings("PASTEL")).andExpect(status().isOk()));
        assertThat(setup.at("/settings/debtorsAccount").asString()).isEqualTo("1100/000");
        // b448: a public institution maps its GePG collections; a private one collects none and is not asked for an account
        assertThat(setup.get("banks").toString()).contains("\"GEPG\"");
        jdbc.update("update tenants set ownership = 'PRIVATE' where id = ?", inst.tenant().getId());
        JsonNode privateSetup = s.body(s.call(get("/api/sage/setup"), bursar, null));
        assertThat(privateSetup.get("banks").toString()).doesNotContain("\"GEPG\"").contains("\"COLLECTION\"");
        assertThat(privateSetup.get("bankCodes").toString()).doesNotContain("\"GEPG\"");
        jdbc.update("update tenants set ownership = 'PUBLIC' where id = ?", inst.tenant().getId());

        Long[] ids = db(() -> {
            jdbc.update("insert into fee_items (tenant_id, code, name, category) values (cims_current_tenant(), 'TUITION', 'Tuition fee', 'TUITION')");
            Invoice a = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, 901L, "Asha Juma", "255700000001", null, "TEST", null,
                    "Fees", List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("300000")),
                    new BillingService.NewInvoice.Line("OTHER", "Other", new BigDecimal("20000")))));
            Invoice b = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, 902L, "Baraka Mushi", "255700000002", null, "TEST",
                    null, "Fees", List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("100000")))));
            billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, 903L, "Old Balance", null, null, "OPENING_BALANCE", null,
                    "Brought forward", List.of(new BillingService.NewInvoice.Line("OPENING_BALANCE", "Brought forward", new BigDecimal("50000")))));
            jdbc.update("update invoices set created_at = ?", twoDaysAgo.atTime(9, 0).atOffset(java.time.ZoneOffset.ofHours(3)));
            billing.postDirect(a, new BigDecimal("200000"), Payment.Source.BANK, "Bank", "DEP-1", null, yesterday.atTime(10, 0).atOffset(java.time.ZoneOffset.ofHours(3)));
            billing.postDirect(a, new BigDecimal("20000"), Payment.Source.INTERNAL, "WAIVER", "ADJ-1", "CN-0001", yesterday.atTime(11, 0).atOffset(java.time.ZoneOffset.ofHours(3)));
            return new Long[]{a.getId(), b.getId()};
        });

        s.call(get("/api/sage/preview?upTo=" + today), bursar, null).andExpect(jsonPath("$.code").value("PERIOD_OPEN"));
        JsonNode p = s.body(s.call(get("/api/sage/preview?upTo=" + yesterday), bursar, null).andExpect(status().isOk()));
        assertThat(p.get("problems")).isEmpty();
        assertThat(p.get("billed").decimalValue()).isEqualByComparingTo("420000");
        assertThat(p.get("received").decimalValue()).isEqualByComparingTo("200000");
        assertThat(p.at("/counts/INVOICE").asInt()).isEqualTo(2);
        assertThat(p.at("/counts/RECEIPT").asInt()).isEqualTo(1);
        assertThat(p.at("/counts/ADJUSTMENT").asInt()).isEqualTo(1);
        assertThat(p.get("newCustomers").asInt()).isEqualTo(2);   // the opening balance's payer is left out
        assertThat(p.get("notes").toString()).contains("opening balance");
        assertThat(p.get("days")).hasSize(2);
        for (JsonNode day : p.get("days")) {
            BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
            for (JsonNode l : day.get("lines")) {
                dr = dr.add(l.get("debit").decimalValue());
                cr = cr.add(l.get("credit").decimalValue());
            }
            assertThat(dr).isEqualByComparingTo(cr);
        }
        assertThat(p.at("/days/0/lines").findValuesAsString("account")).contains("1100/000", "4100000", "4000000");   // OTHER takes the default
        assertThat(p.at("/days/1/lines").findValuesAsString("account")).contains("8400000", "5500000", "1100/000");

        JsonNode e1 = s.body(s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(status().isOk()));
        assertThat(e1.get("documents").asInt()).isEqualTo(4);
        s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(jsonPath("$.code").value("CANNOT_EXPORT"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Nothing new")));
        s.call(get("/api/sage/preview?upTo=" + twoDaysAgo), bursar, null).andExpect(jsonPath("$.code").value("BEFORE_LAST"));

        // Pastel: G lines summing to nothing each day, D lines per customer with their contra account
        long id1 = e1.get("id").asLong();
        String gl = s.text(s.call(get("/api/sage/exports/" + id1 + "/files/journal"), bursar, null).andExpect(status().isOk()));
        String[] glLines = gl.split("\r\n");
        assertThat(glLines[0]).startsWith((twoDaysAgo.getMonthValue() - 7 + 12) % 12 + 1 + "," + String.format("%02d/%02d/%d", twoDaysAgo.getDayOfMonth(),
                twoDaysAgo.getMonthValue(), twoDaysAgo.getYear()) + ",G,1100000,CS");
        assertThat(glLines[0].split(",", -1)).hasSize(18);
        BigDecimal sum = BigDecimal.ZERO;
        for (String l : glLines) sum = sum.add(new BigDecimal(l.split(",")[6]));
        assertThat(sum).isEqualByComparingTo("0");
        String batch = s.text(s.call(get("/api/sage/exports/" + id1 + "/files/customer-batch"), bursar, null).andExpect(status().isOk()));
        assertThat(batch).contains(",D,CU0001,").contains(",D,CU0002,").contains("4100000").contains(",-200000.00,");
        String cust = s.text(s.call(get("/api/sage/exports/" + id1 + "/files/customers"), bursar, null).andExpect(status().isOk()));
        assertThat(cust).startsWith("Customer code,Name").contains("CU0001,Asha Juma").contains("CU0002,Baraka Mushi");

        // the same export for Sage Business Cloud Accounting and Sage 300
        String sbca = s.text(s.call(get("/api/sage/exports/" + id1 + "/files/journal?product=SBCA"), bursar, null).andExpect(status().isOk()));
        assertThat(sbca).startsWith("Reference,Date,Description,Nominal Code,Details,Include on VAT/Tax Return?,Debit,Credit\r\n");
        byte[] x300 = s.call(get("/api/sage/exports/" + id1 + "/files/journal?product=SAGE300"), bursar, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(x300))) {
            assertThat(wb.getSheet("Journal_Headers").getLastRowNum()).isEqualTo(2);
            assertThat(wb.getSheet("Journal_Details").getRow(0).getCell(3).getStringCellValue()).isEqualTo("ACCTID");
        }
        // b392: Sage 300's A/R invoice batch (invoices, and the waiver as a credit note) and receipt batch (into the bank by its code)
        byte[] ar = s.call(get("/api/sage/exports/" + id1 + "/files/ar-invoices?product=SAGE300"), bursar, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(ar))) {
            var inv = wb.getSheet("Invoices");
            assertThat(inv.getLastRowNum()).isEqualTo(3);
            assertThat(inv.getRow(1).getCell(2).getStringCellValue()).isEqualTo("CU0001");
            assertThat(inv.getRow(1).getCell(4).getNumericCellValue()).isEqualTo(1);
            assertThat(inv.getRow(3).getCell(4).getNumericCellValue()).isEqualTo(3);   // the waiver: a credit note
            var det = wb.getSheet("Invoice_Details");
            assertThat(det.getLastRowNum()).isEqualTo(4);
            for (int r = 1; r <= 4; r++) assertThat(det.getRow(r).getCell(5).getNumericCellValue()).isPositive();
            assertThat(det.getRow(4).getCell(4).getStringCellValue()).isEqualTo("5500000");
        }
        byte[] rc = s.call(get("/api/sage/exports/" + id1 + "/files/ar-receipts?product=SAGE300"), bursar, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(rc))) {
            assertThat(wb.getSheet("Receipt_Batches").getRow(1).getCell(4).getStringCellValue()).isEqualTo("CRDB1");
            assertThat(wb.getSheet("Receipts").getLastRowNum()).isEqualTo(1);
            assertThat(wb.getSheet("Receipts").getRow(1).getCell(7).getNumericCellValue()).isEqualTo(200000);
        }
        byte[] reg = s.call(get("/api/sage/exports/" + id1 + "/files/register"), registrar, null).andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsByteArray();
        reg = s.call(get("/api/sage/exports/" + id1 + "/files/register"), bursar, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(reg))) {
            assertThat(wb.getSheet("Documents").getLastRowNum()).isEqualTo(5);   // two lines, one, a receipt and a waiver
        }

        // a later cancellation goes once, as a credit note dated on the export's last day
        db(() -> billing.cancelIfUnpaid(ids[1], "Left the college"));
        JsonNode p2 = s.body(s.call(get("/api/sage/preview?upTo=" + yesterday), bursar, null).andExpect(status().isOk()));
        assertThat(p2.get("problems")).isEmpty();
        assertThat(p2.get("documents")).hasSize(1);
        assertThat(p2.at("/documents/0/type").asString()).isEqualTo("CREDIT_NOTE");
        assertThat(p2.at("/documents/0/customerCode").asString()).isEqualTo("CU0002");
        assertThat(p2.at("/documents/0/date").asString()).isEqualTo(yesterday.toString());
        assertThat(p2.at("/documents/0/description").asString()).startsWith("Correction");
        assertThat(p2.get("newCustomers").asInt()).isZero();
        s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(status().isOk());
        s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(jsonPath("$.code").value("CANNOT_EXPORT"));
        assertThat(s.body(s.call(get("/api/sage/exports"), bursar, null))).hasSize(2);
        String all = s.text(s.call(get("/api/sage/customers/file"), bursar, null).andExpect(status().isOk()));
        assertThat(all.split("\r\n")).hasSize(3);

        // the start day is fixed once exports are made
        s.call(put("/api/sage/setup"), bursar, settings("PASTEL").replace(today.minusDays(30).toString(), today.minusDays(40).toString()))
                .andExpect(jsonPath("$.code").value("STARTED"));
    }

    @Test
    void unmappedAccountsStopTheExport() throws Exception {
        s.call(put("/api/sage/setup"), bursar, """
                {"settings":{"product":"SBCA","startDate":"%s","fyStartMonth":1,"debtorsAccount":"1105","codeMode":"GENERATED","codeDigits":5},"accounts":[]}"""
                .formatted(today.minusDays(5))).andExpect(status().isOk());
        db(() -> {
            Invoice a = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, 905L, "Neema", null, null, "TEST", null, "Fees",
                    List.of(new BillingService.NewInvoice.Line("HOSTEL", "Hostel", new BigDecimal("80000")))));
            jdbc.update("update invoices set created_at = ?", yesterday.atTime(9, 0).atOffset(java.time.ZoneOffset.ofHours(3)));
            billing.postDirect(a, new BigDecimal("80000"), Payment.Source.BANK, "Bank", "DEP-2", null, yesterday.atTime(10, 0).atOffset(java.time.ZoneOffset.ofHours(3)));
            return null;
        });
        JsonNode p = s.body(s.call(get("/api/sage/preview?upTo=" + yesterday), bursar, null).andExpect(status().isOk()));
        assertThat(p.get("problems").toString()).contains("No revenue account for: Hostel (HOSTEL)").contains("No account for: Payments recorded from bank statements");
        assertThat(p.get("notes").toString()).contains("Debtors Control");
        s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(jsonPath("$.code").value("CANNOT_EXPORT"));
        s.call(put("/api/sage/setup"), bursar, """
                {"settings":{"product":"SBCA","startDate":"%s","fyStartMonth":1,"debtorsAccount":"1105","codeMode":"GENERATED","codeDigits":5},
                 "accounts":[{"kind":"FEE","item":"HOSTEL","account":"4020"},{"kind":"BANK","item":"BANK","account":"1200"}]}"""
                .formatted(today.minusDays(5))).andExpect(status().isOk());
        JsonNode e = s.body(s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(status().isOk()));
        String sbca = s.text(s.call(get("/api/sage/exports/" + e.get("id").asLong() + "/files/journal"), bursar, null));
        assertThat(sbca).contains("1105,Fees billed,N,80000.00,0.00").contains("4020,Fees billed: Hostel,N,0.00,80000.00")
                .contains("1200,Fees received,N,80000.00,0.00");
    }
}
