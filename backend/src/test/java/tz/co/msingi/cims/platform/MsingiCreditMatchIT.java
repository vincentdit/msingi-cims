package tz.co.msingi.cims.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.console.auth.PlatformRole;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b487: an M-Pesa Pay Bill credit with no invoice reference, and a statement line with none, matched by hand to the invoice it paid. */
@IntegrationTest
class MsingiCreditMatchIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestData data;
    @Autowired tz.co.msingi.cims.platform.security.SessionGuard guard;

    String s;
    String finance;
    long tenantId;

    @BeforeEach
    void setUp() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        tx.executeWithoutResult(t -> {
            PlatformUser u = new PlatformUser();
            u.setUsername("fin" + s);
            u.setFullName("Finance " + s);
            u.setPasswordHash(encoder.encode("Ops@2026x"));
            u.setMustChangePassword(false);
            u.setPlatformRole(PlatformRole.FINANCE);
            platformUsers.save(u);
            guard.evictPlatform(u.getId());
        });
        Thread.sleep(2);
        finance = body(call(post("/api/platform/auth/login"), null, "{\"username\":\"fin" + s + "\",\"password\":\"Ops@2026x\"}")).get("accessToken").asString();
        TestData.Institution inst = data.institution("CM" + s.substring(0, 4).toUpperCase(), BigDecimal.ZERO);
        tenantId = inst.tenant().getId();
        jdbc.update("update tenants set contact_phone = '0754 123 456' where id = ?", tenantId);
    }

    long invoice(String amount) {
        return jdbc.queryForObject("""
                insert into billing_invoices (tenant_id, kind, status, subtotal, total, invoice_no, payment_reference, due_date)
                values (?, 'OTHER', 'ISSUED', ?, ?, ?, ?, current_date + 30) returning id""", Long.class, tenantId, new BigDecimal(amount), new BigDecimal(amount),
                "MSG-INV-T" + s + amount.length(), "7" + String.format("%011d", Math.abs((s + amount).hashCode()) % 100_000_000_000L));
    }

    @Test
    void anNmbCreditWithNoReferenceIsMatchedOnce() throws Exception {
        long inv = invoice("250123");
        long credit = jdbc.queryForObject("""
                insert into msingi_nmb_transactions (transaction_id, posted_at, amount, currency, description, counterparty, status)
                values (?, now(), 250123, 'TZS', 'M-PESA PAYBILL 922748 TIPS-NMB FROM 255754123456', 'JOHN', 'NO_REFERENCE') returning id""",
                Long.class, "DLT" + s);
        JsonNode sug = body(call(get("/api/platform/billing/nmb/credits/" + credit + "/suggestions"), finance, null).andExpect(status().isOk()));
        assertThat(sug.get(0).get("invoiceId").asLong()).isEqualTo(inv);
        assertThat(sug.get(0).get("reasons").toString()).contains("same amount", "phone 075*****56");

        JsonNode done = body(call(post("/api/platform/billing/nmb/credits/" + credit + "/match"), finance, "{\"invoiceId\":" + inv + "}").andExpect(status().isOk()));
        assertThat(done.get("status").asString()).isEqualTo("RECORDED");
        assertThat(done.get("receiptNo").asString()).startsWith("MSG-RCT-");
        assertThat(jdbc.queryForObject("select status from billing_invoices where id = ?", String.class, inv)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("select method from billing_payments where transaction_key = ?", String.class, "NMB:DLT" + s)).isEqualTo("MOBILE_MONEY");
        call(post("/api/platform/billing/nmb/credits/" + credit + "/match"), finance, "{\"invoiceId\":" + inv + "}").andExpect(jsonPath("$.code").value("NOT_WAITING"));
    }

    @Test
    void aStatementLineWithNoReferenceIsMatchedOnce() throws Exception {
        long inv = invoice("98765");
        long imp = jdbc.queryForObject("""
                insert into billing_statement_imports (file_name, provider, total_lines, recorded, already, unmatched, result, imported_by_name)
                values ('nmb-dec.csv', 'NMB', 1, 0, 0, 1, ?, 'test') returning id""", Long.class,
                "[{\"row\":2,\"date\":\"2026-12-20\",\"amount\":98765,\"text\":\"CASH DEPOSIT " + "CM" + s.substring(0, 4).toUpperCase()
                        + "\",\"transactionId\":\"FT" + s + "\",\"outcome\":\"UNMATCHED\",\"reference\":null,\"receiptNo\":null,\"invoices\":null}]");
        JsonNode sug = body(call(get("/api/platform/billing/statements/" + imp + "/lines/2/suggestions"), finance, null).andExpect(status().isOk()));
        assertThat(sug.get(0).get("invoiceId").asLong()).isEqualTo(inv);
        assertThat(sug.get(0).get("reasons").toString()).contains("its code");
        JsonNode done = body(call(post("/api/platform/billing/statements/" + imp + "/lines/2/match"), finance, "{\"invoiceId\":" + inv + ",\"note\":\"cash at branch\"}")
                .andExpect(status().isOk()));
        assertThat(done.get("outcome").asString()).isEqualTo("MATCHED");
        assertThat(jdbc.queryForObject("select unmatched from billing_statement_imports where id = ?", Integer.class, imp)).isZero();
        assertThat(jdbc.queryForObject("select note from billing_payments where transaction_key = ?", String.class, "NMB:FT" + s)).startsWith("cash at branch");
        call(post("/api/platform/billing/statements/" + imp + "/lines/2/match"), finance, "{\"invoiceId\":" + inv + "}").andExpect(jsonPath("$.code").value("NOT_WAITING"));
        assertThat(body(call(get("/api/platform/billing/open-invoices"), finance, null)).toString()).doesNotContain("\"invoiceId\":" + inv + ",");
    }

    ResultActions call(AbstractMockHttpServletRequestBuilder<?> req, String token, String body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
