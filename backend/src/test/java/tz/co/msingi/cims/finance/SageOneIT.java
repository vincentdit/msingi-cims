package tz.co.msingi.cims.finance;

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
import tz.co.msingi.cims.finance.sage.one.SageOneGateway;
import tz.co.msingi.cims.finance.sage.one.SimulatedSageOneGateway;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b413: Sage One (South Africa) — connecting, linking accounts, and sending an export document by document, never twice. */
@IntegrationTest
class SageOneIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired BillingService billing;
    @Autowired SageOneGateway gateway;

    TestData.Institution inst;
    AdmissionScenario s;
    String bursar, registrar;
    final LocalDate today = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));
    final LocalDate yesterday = today.minusDays(1);

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "O" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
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

    SimulatedSageOneGateway sim() {
        return (SimulatedSageOneGateway) gateway;
    }

    long saved(String type) {
        return sim().saved.stream().filter(x -> x.type().equals(type)).count();
    }

    @Test
    void anExportGoesToSageOneDocumentByDocumentAndNothingTwice() throws Exception {
        // connecting: a refused sign-in, the companies, then the company and the tax type
        s.call(put("/api/sage/one"), registrar, "{\"username\":\"bursar@college\",\"password\":\"x\"}").andExpect(status().isForbidden());
        s.call(put("/api/sage/one"), bursar, "{\"username\":\"wrong\",\"password\":\"x\"}").andExpect(jsonPath("$.code").value("SAGE_ONE_REFUSED"));
        JsonNode o = s.body(s.call(put("/api/sage/one"), bursar, "{\"username\":\"bursar@college\",\"password\":\"secret\"}").andExpect(status().isOk()));
        assertThat(o.at("/companies/0/id").asLong()).isEqualTo(77001);
        assertThat(o.get("accounts")).isEmpty();
        o = s.body(s.call(put("/api/sage/one"), bursar, "{\"username\":\"bursar@college\",\"companyId\":77001,\"taxTypeId\":11}")
                .andExpect(status().isOk()));   // the password kept from before
        assertThat(o.get("bankAccounts")).hasSize(2);
        String enc = db(() -> jdbc.queryForObject("select password_enc from sage_one_settings", String.class));
        assertThat(enc).doesNotContain("secret");

        s.call(put("/api/sage/setup"), bursar, """
                {"settings":{"product":"SBCA","startDate":"%s","fyStartMonth":7,"debtorsAccount":"1150","revenueAccount":"4000000","codeMode":"GENERATED",
                 "codeDigits":4},
                 "accounts":[{"kind":"FEE","item":"TUITION","account":"4100000"},{"kind":"BANK","item":"BANK","account":"8400000"},
                             {"kind":"ADJUSTMENT","item":"WAIVER","account":"5500000"}]}""".formatted(today.minusDays(30))).andExpect(status().isOk());
        JsonNode c = s.body(s.call(get("/api/sage/one"), bursar, null).andExpect(status().isOk()));
        assertThat(c.get("connected").asBoolean()).isTrue();
        assertThat(c.get("companyName").asString()).isEqualTo("Demo College (Sage One)");
        assertThat(c.get("taxTypeName").asString()).isEqualTo("Exempt");
        assertThat(c.get("links").findValuesAsString("account")).containsExactlyInAnyOrder("4100000", "4000000", "5500000", "8400000");
        assertThat(c.get("missing")).hasSize(4);

        Long[] ids = db(() -> {
            jdbc.update("insert into fee_items (tenant_id, code, name, category) values (cims_current_tenant(), 'TUITION', 'Tuition fee', 'TUITION')");
            Invoice a = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, 901L, "Asha Juma", "255700000001", null, "TEST", null,
                    "Fees", List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("300000")),
                    new BillingService.NewInvoice.Line("OTHER", "Other", new BigDecimal("20000")))));
            Invoice b = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.CUSTOMER, 902L, "Baraka Mushi", "255700000002", null, "TEST",
                    null, "Fees", List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("100000")))));
            jdbc.update("update invoices set created_at = ?", yesterday.atTime(9, 0).atOffset(ZoneOffset.ofHours(3)));
            billing.postDirect(a, new BigDecimal("200000"), Payment.Source.BANK, "Bank", "DEP-1", null, yesterday.atTime(10, 0).atOffset(ZoneOffset.ofHours(3)));
            billing.postDirect(a, new BigDecimal("20000"), Payment.Source.INTERNAL, "WAIVER", "ADJ-1", "CN-0001", yesterday.atTime(11, 0).atOffset(ZoneOffset.ofHours(3)));
            return new Long[]{a.getId(), b.getId()};
        });
        long e1 = s.body(s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(status().isOk())).get("id").asLong();

        // nothing goes before every account the documents use is linked
        s.call(post("/api/sage/exports/" + e1 + "/sage-one"), bursar, null).andExpect(jsonPath("$.code").value("SAGE_ONE_ACCOUNTS_NOT_LINKED"));
        assertThat(saved("INVOICE") + saved("RECEIPT") + saved("CREDIT_NOTE")).isZero();
        s.call(put("/api/sage/one/links"), bursar, """
                [{"kind":"ACCOUNT","account":"4100000","sageId":999},{"kind":"ACCOUNT","account":"4000000","sageId":902}]""")
                .andExpect(jsonPath("$.code").value("INVALID"));
        c = s.body(s.call(put("/api/sage/one/links"), bursar, """
                [{"kind":"ACCOUNT","account":"4100000","sageId":901},{"kind":"ACCOUNT","account":"4000000","sageId":902},
                 {"kind":"ACCOUNT","account":"5500000","sageId":903},{"kind":"BANK","account":"8400000","sageId":801}]""").andExpect(status().isOk()));
        assertThat(c.get("missing")).isEmpty();

        // the first send: Sage One refuses the receipt; the rest goes, each customer created once with CIMS's code in the name
        long customers0 = saved("CUSTOMER"), invoices0 = saved("INVOICE"), notes0 = saved("CREDIT_NOTE"), receipts0 = saved("RECEIPT");
        sim().failNext = "RECEIPT";
        JsonNode r = s.body(s.call(post("/api/sage/exports/" + e1 + "/sage-one"), bursar, null).andExpect(status().isOk()));
        assertThat(r.get("documents").asInt()).isEqualTo(4);
        assertThat(r.get("sent").asInt()).isEqualTo(3);
        assertThat(r.get("failed").asInt()).isEqualTo(1);
        assertThat(saved("CUSTOMER") - customers0).isEqualTo(2);
        assertThat(saved("INVOICE") - invoices0).isEqualTo(2);
        assertThat(saved("CREDIT_NOTE") - notes0).isEqualTo(1);   // the waiver
        var invoice = (SageOneGateway.Document) sim().saved.stream().filter(x -> x.type().equals("INVOICE")).toList()
                .get((int) invoices0).body();
        assertThat(invoice.lines()).extracting(SageOneGateway.Line::accountId).containsExactlyInAnyOrder(901L, 902L);
        assertThat(invoice.lines()).allSatisfy(l -> {
            assertThat(l.amount()).isPositive();
            assertThat(l.taxTypeId()).isEqualTo(11L);
        });
        var waiver = (SageOneGateway.Document) sim().saved.stream().filter(x -> x.type().equals("CREDIT_NOTE")).toList().get((int) notes0).body();
        assertThat(waiver.lines().get(0).accountId()).isEqualTo(903L);
        assertThat(waiver.lines().get(0).amount()).isEqualByComparingTo("20000");
        assertThat(sim().saved.stream().filter(x -> x.type().equals("CUSTOMER")).map(x -> (String) x.body()).toList())
                .contains("Asha Juma (CU0001)", "Baraka Mushi (CU0002)");
        assertThat(r.get("posts").findValuesAsString("status")).containsExactlyInAnyOrder("SENT", "SENT", "SENT", "FAILED");

        // the second send takes only the refused receipt, into the linked bank account, for the customer already in Sage One
        r = s.body(s.call(post("/api/sage/exports/" + e1 + "/sage-one"), bursar, null).andExpect(status().isOk()));
        assertThat(r.get("sent").asInt()).isEqualTo(1);
        assertThat(r.get("alreadySent").asInt()).isEqualTo(3);
        assertThat(saved("CUSTOMER") - customers0).isEqualTo(2);
        assertThat(saved("RECEIPT") - receipts0).isEqualTo(1);
        var receipt = (SageOneGateway.Receipt) sim().saved.stream().filter(x -> x.type().equals("RECEIPT")).toList().get((int) receipts0).body();
        assertThat(receipt.bankAccountId()).isEqualTo(801L);
        assertThat(receipt.total()).isEqualByComparingTo("200000");
        r = s.body(s.call(post("/api/sage/exports/" + e1 + "/sage-one"), bursar, null).andExpect(status().isOk()));
        assertThat(r.get("sent").asInt()).isZero();
        assertThat(r.get("alreadySent").asInt()).isEqualTo(4);

        // no answer from Sage One: the document waits until the bursary has looked in Sage One
        db(() -> billing.cancelIfUnpaid(ids[1], "Left the college"));
        long e2 = s.body(s.call(post("/api/sage/exports?upTo=" + yesterday), bursar, null).andExpect(status().isOk())).get("id").asLong();
        sim().failNext = "UNREACHABLE_CREDIT_NOTE";
        r = s.body(s.call(post("/api/sage/exports/" + e2 + "/sage-one"), bursar, null).andExpect(status().isOk()));
        assertThat(r.get("unsure").asInt()).isEqualTo(1);
        long notes1 = saved("CREDIT_NOTE");
        r = s.body(s.call(post("/api/sage/exports/" + e2 + "/sage-one"), bursar, null).andExpect(status().isOk()));
        assertThat(r.get("unsure").asInt()).isEqualTo(1);
        assertThat(saved("CREDIT_NOTE")).isEqualTo(notes1);   // not sent again by itself
        long post = r.at("/posts/0/id").asLong();
        s.call(post("/api/sage/one/posts/" + post + "?action=FOUND"), registrar, null).andExpect(status().isForbidden());
        s.call(post("/api/sage/one/posts/" + post + "?action=FOUND"), bursar, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"));
        r = s.body(s.call(post("/api/sage/exports/" + e2 + "/sage-one"), bursar, null).andExpect(status().isOk()));
        assertThat(r.get("alreadySent").asInt()).isEqualTo(1);
        assertThat(saved("CREDIT_NOTE")).isEqualTo(notes1);
        assertThat(s.body(s.call(get("/api/sage/exports/" + e1 + "/sage-one"), bursar, null))).hasSize(4);
    }
}
