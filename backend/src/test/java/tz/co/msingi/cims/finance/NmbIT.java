package tz.co.msingi.cims.finance;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.finance.domain.ControlNumber;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.Ownership;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b253: payments into the college's NMB account read from NMB's Open Banking API (OBP), recorded or matched to students. */
@IntegrationTest
class NmbIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TransactionTemplate tx;
    @Autowired BillingService billing;
    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;

    HttpServer server;
    final List<String> seen = new CopyOnWriteArrayList<>();
    volatile String transactions = "{\"transactions\":[]}";

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void nmb() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            seen.add(ex.getRequestMethod() + " " + ex.getRequestURI() + " " + ex.getRequestHeaders().getFirst("DirectLogin"));
            String body;
            int code = 200;
            if (path.equals("/my/logins/direct")) {
                String h = ex.getRequestHeaders().getFirst("DirectLogin");
                if (h != null && h.contains("password=\"right\"")) body = "{\"token\":\"tok-1\"}";
                else { code = 401; body = "{\"code\":401,\"message\":\"OBP-20004: Invalid login credentials.\"}"; }
            } else if (path.equals("/obp/v4.0.0/banks/nmb.01.tz/accounts/ACC1/owner/transactions")) {
                body = transactions;
            } else {
                code = 404;
                body = "{\"message\":\"not found\"}";
            }
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(code, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
    }

    private static String txn(String id, String amount, String description, String holder) {
        return """
                {"id":"%s","this_account":{"id":"ACC1"},"other_account":{"holder":{"name":"%s"}},
                 "details":{"type":"SANDBOX_TAN","description":"%s","posted":"2026-12-08T09:00:00Z","completed":"2026-12-08T09:00:00Z",
                            "new_balance":{"currency":"TZS","amount":"0"},"value":{"currency":"TZS","amount":"%s"}}}""".formatted(id, holder, description, amount);
    }

    @Test
    void creditsWithAReferenceAreRecordedAndTheRestWaitForAStudent() throws Exception {
        nmb();
        TestData.Institution inst = data.institution("N" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), BigDecimal.TEN);
        tx.executeWithoutResult(x -> tenants.findById(inst.tenant().getId()).ifPresent(t -> t.setOwnership(Ownership.PRIVATE)));
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "accountant", Role.ACCOUNTANT);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        AdmissionScenario s = new AdmissionScenario(mvc, json, inst.tenant().getCode(), inst);
        String bursar = s.staffToken("bursar"), accountant = s.staffToken("accountant"), registrar = s.staffToken("registrar");
        ControlNumber cn = TenantContext.callAs(inst.info(), () -> tx.execute(x -> {
            Invoice inv = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.APPLICANT, 1L, "Asha Juma", "255700000002", null, "TEST", null,
                    "Tuition 2026/2027", List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("300000")))));
            return billing.ensureControlNumber(inv.getId());
        }));
        String ref = cn.getControlNo();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        // the Bursar enters what NMB issued; the Accountant may look but not change it; secrets are never shown back
        String settings = "{\"active\":true,\"baseUrl\":\"" + base + "\",\"bankId\":\"nmb.01.tz\",\"accountId\":\"ACC1\",\"username\":\"teapct.api\","
                + "\"password\":\"wrong\",\"consumerKey\":\"ck-123\"}";
        s.call(put("/api/finance/nmb"), accountant, settings).andExpect(status().isForbidden());
        s.call(put("/api/finance/nmb"), bursar, settings.replace(base, "http://example.com")).andExpect(jsonPath("$.code").value("NMB_URL"));
        JsonNode v = s.body(s.call(put("/api/finance/nmb"), bursar, settings).andExpect(status().isOk()));
        assertThat(v.get("passwordSet").asBoolean()).isTrue();
        assertThat(v.toString()).doesNotContain("wrong", "ck-123");
        assertThat(v.get("notifyUrl").asString()).contains("/api/integrations/nmb/");
        JsonNode t = s.body(s.call(post("/api/finance/nmb/test"), bursar, null).andExpect(status().isOk()));
        assertThat(t.get("lastTestOk").asBoolean()).isFalse();
        assertThat(t.get("lastTestNote").asString()).contains("Invalid login credentials");
        s.call(put("/api/finance/nmb"), bursar, settings.replace("\"wrong\"", "\"right\"")).andExpect(status().isOk());
        assertThat(s.body(s.call(post("/api/finance/nmb/test"), bursar, null)).get("lastTestOk").asBoolean()).isTrue();

        // three credits and a debit: one quotes the CIMS reference, one only a name, one the reference of another college
        transactions = "{\"transactions\":[" + txn("T1", "120000.00", "FEES REF " + ref.substring(0, 6) + " " + ref.substring(6) + " ASHA", "ASHA JUMA") + ","
                + txn("T2", "50000.00", "SCHOOL FEES JUMA HAMISI", "JUMA HAMISI") + ","
                + txn("T3", "70000.00", "FEES 800011234567", "SOMEONE") + ","
                + txn("T4", "-5000.00", "BANK CHARGES", "NMB") + "]}";
        JsonNode f = s.body(s.call(post("/api/finance/nmb/fetch"), accountant, null).andExpect(status().isOk()));
        assertThat(f.get("credits").asInt()).isEqualTo(3);
        assertThat(f.get("recorded").asInt()).isEqualTo(1);
        assertThat(f.get("waiting").asInt()).isEqualTo(2);
        assertThat(seen.toString()).contains("token=\"tok-1\"", "from_date=");
        BigDecimal paid = TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select paid_amount from invoices where id = (select invoice_id from control_numbers where control_no = ?)", BigDecimal.class, ref)));
        assertThat(paid).isEqualByComparingTo("120000");

        // read again: nothing is taken twice
        JsonNode again = s.body(s.call(post("/api/finance/nmb/fetch"), accountant, null));
        assertThat(again.get("recorded").asInt()).isZero();
        assertThat(again.get("already").asInt()).isEqualTo(3);

        JsonNode all = s.body(s.call(get("/api/finance/nmb/credits"), accountant, null).andExpect(status().isOk()));
        List<JsonNode> waiting = new java.util.ArrayList<>();
        for (JsonNode w : all) if (!w.get("status").asString().equals("RECORDED")) waiting.add(w);
        assertThat(waiting).hasSize(2);
        JsonNode recorded = s.body(s.call(get("/api/finance/nmb/credits?status=RECORDED"), accountant, null));
        assertThat(recorded.get(0).get("note").asString()).startsWith("Receipt ");
        long t2 = 0, t3 = 0;
        for (JsonNode w : waiting) if (w.get("transactionId").asString().equals("T2")) t2 = w.get("id").asLong(); else t3 = w.get("id").asLong();

        // one is set aside with a reason; the other cannot be sent for a student who does not exist (Data import checks it)
        s.call(post("/api/finance/nmb/credits/" + t3 + "/aside"), accountant, "{\"reason\":\"\"}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/finance/nmb/credits/" + t3 + "/aside"), accountant, "{\"reason\":\"Paid to another college by mistake\"}").andExpect(status().isOk());
        JsonNode batch = s.body(s.call(post("/api/finance/nmb/credits/send"), accountant, "{\"lines\":[{\"id\":" + t2 + ",\"registrationNo\":\"NOBODY/1\"}]}")
                .andExpect(status().isOk()));
        assertThat(batch.get("kind").asString()).isEqualTo("PAYMENTS");
        assertThat(batch.get("errorRows").asInt()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/finance/nmb/credits?status=SENT"), accountant, null))).hasSize(1);
        s.call(post("/api/finance/nmb/credits/send"), accountant, "{\"lines\":[{\"id\":" + t2 + ",\"registrationNo\":\"X\"}]}").andExpect(jsonPath("$.code").value("NOT_WAITING"));

        // NMB's call: only at the college's own address; it starts a read, and its contents are not believed
        s.call(post("/api/integrations/nmb/not-the-token"), null, "{\"amount\":999999}").andExpect(status().isForbidden());
        String token = v.get("notifyUrl").asString().replaceAll(".*/api/integrations/nmb/", "");
        s.call(post("/api/integrations/nmb/" + token), null, "{\"amount\":999999}").andExpect(status().isOk());
        JsonNode view = s.body(s.call(get("/api/finance/nmb"), accountant, null));
        assertThat(view.at("/counts/RECORDED").asInt()).isEqualTo(1);
        s.call(get("/api/finance/nmb"), registrar, null).andExpect(status().isForbidden());
    }
}
