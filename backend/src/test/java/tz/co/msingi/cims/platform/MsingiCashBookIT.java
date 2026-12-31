package tz.co.msingi.cims.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b485: Msingi's cash book: the owner's opening deposit, a business cost, balance rules, reversal, reconciliation, institutions' payments. */
@IntegrationTest
class MsingiCashBookIT {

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

    @BeforeEach
    void setUp() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        account("fin" + s, PlatformRole.FINANCE);
        finance = token("fin" + s);
        jdbc.update("delete from msingi_journal_lines");
        jdbc.update("delete from msingi_reconciliations");
        jdbc.update("update msingi_journal_entries set reversed_by_id = null, reverses_id = null");
        jdbc.update("delete from msingi_journal_entries");
    }

    long acc(String code) {
        return jdbc.queryForObject("select id from msingi_ledger_accounts where code = ?", Long.class, code);
    }

    @Test
    void theOwnersDepositACostAndTheMonthsReconciliation() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));
        long nmb = acc("1000"), charges = acc("5000"), capital = acc("3000"), hosting = acc("5200");
        account("sup" + s, PlatformRole.SUPPORT);
        call(get("/api/platform/books/accounts"), token("sup" + s), null).andExpect(status().isForbidden());

        // the owner's opening deposit by M-Pesa, the fee borne by the business
        JsonNode dep = body(call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"Opening deposit by owner","reference":"DLTFG461XU","kind":"CAPITAL","lines":[
                 {"accountId":%d,"debit":100000},{"accountId":%d,"debit":3500,"memo":"M-Pesa fee"},{"accountId":%d,"credit":103500}]}"""
                .formatted(today, nmb, charges, capital)).andExpect(status().isOk()));
        assertThat(dep.get("entryNo").asString()).isEqualTo("JV-" + today.getYear() + "-0001");
        assertThat(dep.get("amount").decimalValue()).isEqualByComparingTo("103500");
        long depId = dep.get("id").asLong();
        call(multipart("/api/platform/books/entries/" + depId + "/attachment").file(new MockMultipartFile("file", "DLTFG461XU.pdf",
                "application/pdf", "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes())), finance, null).andExpect(status().isOk());
        call(get("/api/platform/books/entries/" + depId + "/attachment"), finance, null).andExpect(status().isOk());

        // not balanced, a line both ways, a day to come
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"x","lines":[{"accountId":%d,"debit":10},{"accountId":%d,"credit":9}]}""".formatted(today, hosting, nmb))
                .andExpect(jsonPath("$.code").value("NOT_BALANCED"));
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"x","lines":[{"accountId":%d,"debit":10,"credit":10},{"accountId":%d,"credit":10}]}""".formatted(today, hosting, nmb))
                .andExpect(jsonPath("$.code").value("DEBIT_OR_CREDIT"));
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"x","lines":[{"accountId":%d,"debit":10},{"accountId":%d,"credit":10}]}""".formatted(today.plusDays(1), hosting, nmb))
                .andExpect(jsonPath("$.code").value("FUTURE_DATE"));

        // hosting paid from NMB, then reversed (wrong amount) and posted again
        long wrong = body(call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"Server for January","reference":"HZ-1","kind":"EXPENSE","lines":[{"accountId":%d,"debit":45000},{"accountId":%d,"credit":45000}]}"""
                .formatted(today, hosting, nmb))).get("id").asLong();
        JsonNode rev = body(call(post("/api/platform/books/entries/" + wrong + "/reverse"), finance, "{\"reason\":\"Wrong amount\"}").andExpect(status().isOk()));
        assertThat(rev.get("reversedBy").asString()).isEqualTo("JV-" + today.getYear() + "-0003");
        call(post("/api/platform/books/entries/" + wrong + "/reverse"), finance, "{\"reason\":\"again\"}").andExpect(jsonPath("$.code").value("ALREADY_REVERSED"));
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"Server for January","reference":"HZ-1","kind":"EXPENSE","lines":[{"accountId":%d,"debit":40000},{"accountId":%d,"credit":40000}]}"""
                .formatted(today, hosting, nmb)).andExpect(status().isOk());

        // the cash book and the trial balance
        JsonNode book = body(call(get("/api/platform/books/cash/" + nmb + "?from=" + today.withDayOfMonth(1)), finance, null).andExpect(status().isOk()));
        assertThat(book.get("rows").size()).isEqualTo(4);
        assertThat(book.get("closing").decimalValue()).isEqualByComparingTo("60000");
        JsonNode tb = body(call(get("/api/platform/books/trial-balance"), finance, null));
        assertThat(tb.get("debit").decimalValue()).isEqualByComparingTo(tb.get("credit").decimalValue());
        assertThat(tb.get("expenses").decimalValue()).isEqualByComparingTo("43500");
        JsonNode accounts = body(call(get("/api/platform/books/accounts"), finance, null));
        for (JsonNode a : accounts) if (a.get("code").asString().equals("3000")) assertThat(a.get("balance").decimalValue()).isEqualByComparingTo("103500");

        // reconciling: only a month that has ended; a difference needs a note; with none the month is closed to entries on the account
        // (next month: on the last day of a month, that month counts as ended)
        call(post("/api/platform/books/reconcile"), finance, "{\"accountId\":%d,\"month\":\"%s\",\"statementBalance\":60000}".formatted(nmb, today.withDayOfMonth(1).plusMonths(1)))
                .andExpect(jsonPath("$.code").value("MONTH_NOT_OVER"));
        LocalDate last = today.withDayOfMonth(1).minusMonths(1);
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"Licence fee paid by the owner","kind":"CAPITAL","lines":[{"accountId":%d,"debit":200000},{"accountId":%d,"credit":200000}]}"""
                .formatted(last, acc("5100"), capital)).andExpect(status().isOk());
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"Interest","lines":[{"accountId":%d,"debit":100},{"accountId":%d,"credit":100}]}"""
                .formatted(last, nmb, acc("4900"))).andExpect(status().isOk());
        call(post("/api/platform/books/reconcile"), finance, "{\"accountId\":%d,\"month\":\"%s\",\"statementBalance\":150}".formatted(nmb, last))
                .andExpect(jsonPath("$.code").value("EXPLAIN_DIFFERENCE"));
        JsonNode rec = body(call(post("/api/platform/books/reconcile"), finance, "{\"accountId\":%d,\"month\":\"%s\",\"statementBalance\":100}".formatted(nmb, last))
                .andExpect(status().isOk()));
        assertThat(rec.at("/reconciliations/0/difference").decimalValue()).isEqualByComparingTo("0");
        call(post("/api/platform/books/entries"), finance, """
                {"date":"%s","description":"Late charge","lines":[{"accountId":%d,"debit":50},{"accountId":%d,"credit":50}]}"""
                .formatted(last, charges, nmb)).andExpect(jsonPath("$.code").value("MONTH_CLOSED"));
    }

    @Test
    void institutionsPaymentsArePostedOnce() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));
        String code = "CB" + s.substring(0, 4).toUpperCase();
        TestData.Institution inst = data.institution(code, BigDecimal.ZERO);
        Long pay = jdbc.queryForObject("""
                insert into billing_payments (tenant_id, receipt_no, amount, paid_at, method, source, reference, recorded_by_name)
                values (?, ?, 250000, now(), 'BANK', 'MANUAL', 'FT26ABC', 'test') returning id""", Long.class, inst.tenant().getId(), "MSG-RCT-T" + s);
        JsonNode list = body(call(get("/api/platform/books/billing-receipts"), finance, null).andExpect(status().isOk()));
        assertThat(list.toString()).contains("MSG-RCT-T" + s);
        long nmb = acc("1000");
        JsonNode posted = body(call(post("/api/platform/books/billing-receipts/post"), finance, "{\"paymentIds\":[%d],\"cashAccountId\":%d}".formatted(pay, nmb))
                .andExpect(status().isOk()));
        assertThat(posted.get("posted").asInt()).isEqualTo(1);
        posted = body(call(post("/api/platform/books/billing-receipts/post"), finance, "{\"paymentIds\":[%d],\"cashAccountId\":%d}".formatted(pay, nmb)));
        assertThat(posted.get("posted").asInt()).isZero();
        assertThat(jdbc.queryForObject("""
                select l.credit from msingi_journal_lines l join msingi_journal_entries e on e.id = l.entry_id join msingi_ledger_accounts a on a.id = l.account_id
                where e.billing_payment_id = ? and a.code = '4000'""", BigDecimal.class, pay)).isEqualByComparingTo("250000");
        assertThat(jdbc.queryForObject("select entry_date from msingi_journal_entries where billing_payment_id = ?", java.sql.Date.class, pay).toLocalDate())
                .isEqualTo(today);
    }

    void account(String username, PlatformRole role) {
        tx.executeWithoutResult(t -> {
            PlatformUser u = new PlatformUser();
            u.setUsername(username);
            u.setFullName("Platform " + username);
            u.setPasswordHash(encoder.encode("Ops@2026x"));
            u.setMustChangePassword(false);
            u.setPlatformRole(role);
            platformUsers.save(u);
            guard.evictPlatform(u.getId());
        });
    }

    String token(String username) throws Exception {
        Thread.sleep(2);
        return body(call(post("/api/platform/auth/login"), null, "{\"username\":\"" + username + "\",\"password\":\"Ops@2026x\"}")
                .andExpect(status().isOk())).get("accessToken").asString();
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
