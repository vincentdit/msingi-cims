package tz.co.msingi.cims.finance;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.finance.crdb.CrdbProtocol;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b348: CRDB Bank as a biller: CRDB verifies a CIMS payment reference, reports the payment (taken once) and asks its status. */
@IntegrationTest
class CrdbIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TransactionTemplate tx;
    @Autowired BillingService billing;
    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;

    /** CRDB's call: the body signed with the key (or the key itself when sign is false). */
    private MvcResult crdb(String tenant, String url, String body, String key, boolean sign) throws Exception {
        var req = post(url.replaceFirst("^https?://[^/]+", "")).contentType("application/json").content(body);
        if (tenant != null) req.header("X-Tenant", tenant);
        if (key != null) req.header(sign ? "X-Signature" : "X-Api-Key", sign ? CrdbProtocol.sign(body, key) : key);
        return mvc.perform(req).andReturn();
    }

    private JsonNode read(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    @Test
    void collegeBillerVerifiesTakesPaymentsOnceAndAnswersStatus() throws Exception {
        TestData.Institution inst = data.institution("C" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), BigDecimal.TEN);
        tx.executeWithoutResult(x -> tenants.findById(inst.tenant().getId()).ifPresent(t -> t.setOwnership(Ownership.PRIVATE)));
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "accountant", Role.ACCOUNTANT);
        AdmissionScenario s = new AdmissionScenario(mvc, json, inst.tenant().getCode(), inst);
        String bursar = s.staffToken("bursar"), accountant = s.staffToken("accountant");
        String ref = TenantContext.callAs(inst.info(), () -> tx.execute(x -> {
            Invoice inv = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.APPLICANT, 1L, "Asha Juma", "255700000002", null, "TEST", null,
                    "Tuition 2026/2027", List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("300000")))));
            ControlNumber cn = billing.ensureControlNumber(inv.getId());
            return cn.getControlNo();
        }));

        // the Bursar sets it up; switching on needs the biller code and account; the key is shown once
        String settings = "{\"active\":true,\"billerCode\":\"\",\"billerName\":\"Test College Fees\",\"accountNumber\":\"0150123456700\",\"allowedIps\":\"127.0.0.1\"}";
        s.call(put("/api/finance/crdb"), accountant, settings).andExpect(status().isForbidden());
        s.call(put("/api/finance/crdb"), bursar, settings).andExpect(jsonPath("$.code").value("CRDB_INCOMPLETE"));
        s.call(put("/api/finance/crdb"), bursar, settings.replace("\"127.0.0.1\"", "\"crdb.co.tz\"").replace("\"\"", "\"BL0042\""))
                .andExpect(jsonPath("$.code").value("CRDB_IPS"));
        JsonNode v = s.body(s.call(put("/api/finance/crdb"), bursar, settings.replace("\"billerCode\":\"\"", "\"billerCode\":\"BL0042\"")).andExpect(status().isOk()));
        String key = v.get("newKey").asString();
        assertThat(key).hasSizeGreaterThan(30);
        assertThat(v.get("keyEnding").asString()).isEqualTo("…" + key.substring(key.length() - 4));
        String verify = v.at("/addresses/verify").asString(), payment = v.at("/addresses/payment").asString(), statusUrl = v.at("/addresses/status").asString();
        assertThat(verify).contains("/api/integrations/crdb/").endsWith("/verify");
        JsonNode again = s.body(s.call(get("/api/finance/crdb"), accountant, null).andExpect(status().isOk()));
        assertThat(again.has("newKey")).isFalse();
        assertThat(again.toString()).doesNotContain(key);

        String tenant = inst.tenant().getCode();
        String ask = "{\"billReference\":\"" + ref.substring(0, 6) + " " + ref.substring(6) + "\"}";
        // not proved: refused; a wrong address: not found
        assertThat(crdb(tenant, verify, ask, null, false).getResponse().getStatus()).isEqualTo(401);
        assertThat(crdb(tenant, verify, ask, "wrong-key", true).getResponse().getStatus()).isEqualTo(401);
        assertThat(crdb(tenant, verify.replace("/crdb/", "/crdb/x"), ask, key, true).getResponse().getStatus()).isEqualTo(404);

        // verify: the payer and the amount due, the answer signed
        MvcResult r = crdb(tenant, verify, ask, key, true);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getHeader("X-Signature")).isEqualTo(CrdbProtocol.sign(r.getResponse().getContentAsString(), key));
        JsonNode bill = read(r);
        assertThat(bill.get("status").asString()).isEqualTo("VALID");
        assertThat(bill.get("payerName").asString()).isEqualTo("Asha Juma");
        assertThat(bill.get("amountDue").decimalValue()).isEqualByComparingTo("300000");
        assertThat(bill.get("partialPaymentAllowed").asBoolean()).isTrue();
        // the key itself in X-Api-Key is taken too; another college's reference is not a bill here
        assertThat(read(crdb(tenant, verify, "{\"reference\":\"800011234567\"}", key, false)).get("status").asString()).isEqualTo("INVALID");

        // payment: recorded once (a repeat is DUPLICATE with the same receipt); CRDB's own field names and a time without offset are read
        String pay = "{\"controlNumber\":\"" + ref + "\",\"bankReference\":\"CRDB-TX-1\",\"amount\":\"120,000.00\",\"currency\":\"TZS\","
                + "\"transactionDate\":\"2026-12-14 10:15:00\",\"channel\":\"SIMBANKING\",\"customerName\":\"ASHA JUMA\",\"msisdn\":\"255700000002\"}";
        JsonNode p1 = read(crdb(tenant, payment, pay, key, true));
        assertThat(p1.get("status").asString()).isEqualTo("ACCEPTED");
        String receipt = p1.get("receiptNo").asString();
        assertThat(receipt).contains("/RCT/");
        JsonNode p2 = read(crdb(tenant, payment, pay, key, true));
        assertThat(p2.get("status").asString()).isEqualTo("DUPLICATE");
        assertThat(p2.get("receiptNo").asString()).isEqualTo(receipt);
        BigDecimal paid = TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select paid_amount from invoices where id = (select invoice_id from control_numbers where control_no = ?)", BigDecimal.class, ref)));
        assertThat(paid).isEqualByComparingTo("120000");
        assertThat(read(crdb(tenant, verify, ask, key, true)).get("amountDue").decimalValue()).isEqualByComparingTo("180000");

        // an unknown reference is refused and listed for the bursary; status answers both
        JsonNode bad = read(crdb(tenant, payment, "{\"reference\":\"812345678901\",\"transactionId\":\"CRDB-TX-2\",\"amount\":5000}", key, true));
        assertThat(bad.get("status").asString()).isEqualTo("REJECTED");
        assertThat(bad.get("code").asString()).isEqualTo("UNKNOWN_REFERENCE");
        assertThat(read(crdb(tenant, statusUrl, "{\"transactionId\":\"CRDB-TX-1\"}", key, true)).get("receiptNo").asString()).isEqualTo(receipt);
        assertThat(read(crdb(tenant, statusUrl, "{\"transactionId\":\"CRDB-TX-2\"}", key, true)).get("code").asString()).isEqualTo("UNKNOWN_REFERENCE");
        assertThat(read(crdb(tenant, statusUrl, "{\"transactionId\":\"NEVER\"}", key, true)).get("status").asString()).isEqualTo("UNKNOWN");
        // a bad message
        assertThat(crdb(tenant, payment, "{\"reference\":\"" + ref + "\",\"transactionId\":\"T3\",\"amount\":0}", key, true).getResponse().getStatus()).isEqualTo(400);

        JsonNode lines = s.body(s.call(get("/api/finance/crdb/transactions"), accountant, null).andExpect(status().isOk()));
        assertThat(lines.findValuesAsString("status")).containsExactlyInAnyOrder("RECORDED", "UNKNOWN_REFERENCE");
        long refused = 0;
        for (JsonNode l : lines) if (l.get("status").asString().equals("UNKNOWN_REFERENCE")) refused = l.get("id").asLong();
        s.call(post("/api/finance/crdb/transactions/" + refused + "/aside"), accountant, "{\"reason\":\"CRDB reversed it\"}").andExpect(status().isOk());
        JsonNode tried = s.body(s.call(post("/api/finance/crdb/try"), accountant, "{\"reference\":\"" + ref + "\"}").andExpect(status().isOk()));
        assertThat(tried.get("amountDue").decimalValue()).isEqualByComparingTo("180000");

        // a new key: the old one stops working; switched off: refused
        String key2 = s.body(s.call(post("/api/finance/crdb/key"), bursar, null).andExpect(status().isOk())).get("newKey").asString();
        assertThat(crdb(tenant, verify, ask, key, true).getResponse().getStatus()).isEqualTo(401);
        assertThat(crdb(tenant, verify, ask, key2, true).getResponse().getStatus()).isEqualTo(200);
        s.call(put("/api/finance/crdb"), bursar, settings.replace("\"active\":true", "\"active\":false")).andExpect(status().isOk());
        assertThat(crdb(tenant, verify, ask, key2, true).getResponse().getStatus()).isEqualTo(503);
        // calls from an address not listed are refused
        s.call(put("/api/finance/crdb"), bursar, settings.replace("\"billerCode\":\"\"", "\"billerCode\":\"BL0042\"").replace("127.0.0.1", "196.41.60.10"))
                .andExpect(status().isOk());
        assertThat(crdb(tenant, verify, ask, key2, true).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void msingiBillerTakesInvoicePayments() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        TestData.Institution inst = data.institution("M" + suffix.toUpperCase(), BigDecimal.ZERO);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        AdmissionScenario s = new AdmissionScenario(mvc, json, inst.tenant().getCode(), inst);
        String bursar = s.staffToken("bursar");
        tx.executeWithoutResult(x -> {
            PlatformUser u = new PlatformUser();
            u.setUsername("crdb" + suffix);
            u.setFullName("Finance " + suffix);
            u.setEmail("crdb" + suffix + "@msingi.co.tz");
            u.setPasswordHash(encoder.encode("Fin@2026x"));
            u.setMustChangePassword(false);
            platformUsers.save(u);
        });
        String platform = s.body(mvc.perform(post("/api/platform/auth/login").contentType("application/json")
                .content("{\"username\":\"crdb" + suffix + "\",\"password\":\"Fin@2026x\"}"))).get("accessToken").asString();
        mvc.perform(put("/api/platform/billing/sms-pricing").header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"pricePerSms\":20,\"minUnits\":500,\"vatPercent\":18}")).andExpect(status().isOk());
        String ref = s.body(s.call(post("/api/msingi-billing/sms-bundles"), bursar, "{\"units\":1000}").andExpect(status().isOk())).at("/invoice/paymentReference").asString();

        JsonNode v = s.body(mvc.perform(put("/api/platform/billing/crdb").header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"active\":true,\"billerCode\":\"BL0001\",\"billerName\":\"Msingi Technologies\",\"accountNumber\":\"0150999888700\"}"))
                .andExpect(status().isOk()));
        String key = v.get("newKey").asString();
        String verify = v.at("/addresses/verify").asString(), payment = v.at("/addresses/payment").asString();
        assertThat(verify).contains("/api/integrations/msingi-collections/crdb/");

        JsonNode bill = read(crdb(null, verify, "{\"reference\":\"" + ref + "\"}", key, true));
        assertThat(bill.get("status").asString()).isEqualTo("VALID");
        assertThat(bill.get("amountDue").decimalValue()).isEqualByComparingTo("23600");
        assertThat(bill.get("description").asString()).contains("SMS bundle");
        String pay = "{\"reference\":\"" + ref + "\",\"transactionId\":\"MS-" + suffix + "\",\"amount\":23600,\"channel\":\"BRANCH\"}";
        JsonNode p1 = read(crdb(null, payment, pay, key, true));
        assertThat(p1.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(read(crdb(null, payment, pay, key, true)).get("status").asString()).isEqualTo("DUPLICATE");
        assertThat(read(crdb(null, verify, "{\"reference\":\"" + ref + "\"}", key, true)).get("status").asString()).isEqualTo("PAID");
    }
}
