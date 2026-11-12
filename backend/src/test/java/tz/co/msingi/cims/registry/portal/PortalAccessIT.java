package tz.co.msingi.cims.registry.portal;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import java.util.List;
import tz.co.msingi.cims.platform.links.PortalLinks;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Students brought into CIMS get a personal link by SMS to set their portal password (b83): only those who never signed in, in the
 * background, those without a phone listed; the link is used once; a student's own password is never touched.
 */
@IntegrationTest
class PortalAccessIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    String tenant, registrar, admin, lecturer;
    TestData.Institution inst;
    AdmissionScenario s;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "W" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        registrar = s.staffToken("registrar");
        admin = s.staffToken("admin");
        lecturer = s.staffToken("lecturer");
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private ResultActions upload(String kind, String file) throws Exception {
        var req = multipart("/api/imports/" + kind).file(new MockMultipartFile("file", kind.toLowerCase() + ".csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        return mvc.perform(req);
    }

    private void importAndApply(String kind, String file) throws Exception {
        JsonNode batch = s.body(upload(kind, file).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
    }

    private long studentId(String reg) {
        return db(() -> jdbc.queryForObject("select id from students where registration_no = ?", Long.class, reg));
    }

    /** The student's latest link, given a token the test knows (the real one only goes out by SMS). */
    private String knownLink(String reg) {
        String token = "test-" + UUID.randomUUID().toString().replace("-", "");
        db(() -> jdbc.update("update portal_access_links set token_hash = ? where id = (select max(id) from portal_access_links where student_id = ?)",
                PortalLinks.hash(token), studentId(reg)));
        return token;
    }

    private JsonNode waitForSending(JsonNode sending) throws Exception {
        JsonNode x = sending;
        for (int i = 0; i < 100 && "RUNNING".equals(x.get("status").asString()); i++) {
            Thread.sleep(100);
            x = s.body(s.call(get("/api/registry/portal-access/sends/" + sending.get("id").asLong()), registrar, null));
        }
        return x;
    }

    @Test
    void studentsWhoNeverSignedInGetALinkToSetTheirPassword() throws Exception {
        importAndApply("STUDENTS", """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,nationality,programme_code,entry_year,intake_code,year_of_study,status
                PA/25/0001,Asha,,Mwinyi,F,2004-03-14,0712100011,Tanzanian,BTCIT,2025,SEPTEMBER,1,ACTIVE
                PA/25/0002,Baraka,,Said,M,2004-07-01,0712100012,Tanzanian,BTCIT,2025,SEPTEMBER,1,ACTIVE
                PA/25/0003,Neema,,Kweka,F,2004-01-09,,Tanzanian,BTCIT,2025,SEPTEMBER,1,ACTIVE
                """);
        JsonNode o = s.body(s.call(get("/api/registry/portal-access"), registrar, null).andExpect(status().isOk()));
        assertThat(o.get("active").asInt()).isEqualTo(3);
        assertThat(o.get("notSignedIn").asInt()).isEqualTo(3);
        assertThat(o.get("withoutPhone").asInt()).isEqualTo(1);
        assertThat(o.get("toSend").asInt()).isEqualTo(2);
        String csv = s.call(get("/api/registry/portal-access/without-phone.csv"), registrar, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("registration_no,first_name,surname,programme,year_of_study,phone", "PA/25/0003,Neema,Kweka,BTCIT,1,").doesNotContain("PA/25/0001");
        s.call(get("/api/registry/portal-access"), lecturer, null).andExpect(status().isForbidden());

        // sent in the background to those with a phone; the message log never shows the link
        JsonNode sent = waitForSending(s.body(s.call(post("/api/registry/portal-access/sends"), registrar, "{}").andExpect(status().isOk())));
        assertThat(sent.get("status").asString()).isEqualTo("DONE");
        assertThat(sent.get("students").asInt()).isEqualTo(2);
        assertThat(sent.get("sent").asInt()).isEqualTo(2);
        assertThat(sent.get("notSent").asInt()).isZero();
        assertThat(s.body(s.call(get("/api/registry/portal-access/sends/" + sent.get("id").asLong() + "/lines"), registrar, null))).isEmpty();
        s.call(post("/api/registry/students/" + studentId("PA/25/0003") + "/portal-link"), registrar, null).andExpect(jsonPath("$.detail").value("No phone number"));
        List<String> bodies = db(() -> jdbc.queryForList("select body from messages where template_code = 'STUDENT_PORTAL_LINK'", String.class));
        assertThat(bodies).hasSize(2).allMatch(b -> b.contains("[personal link]") && b.contains("PA/25/000"));

        // not sent twice unless asked
        o = s.body(s.call(get("/api/registry/portal-access"), registrar, null));
        assertThat(o.get("linkSent").asInt()).isEqualTo(2);
        assertThat(o.get("toSend").asInt()).isZero();
        assertThat(o.at("/latest/id").asLong()).isEqualTo(sent.get("id").asLong());
        s.call(post("/api/registry/portal-access/sends"), registrar, "{}").andExpect(jsonPath("$.code").value("NOBODY_TO_SEND"));

        // the student opens the link and sets a password, once
        String token = knownLink("PA/25/0001");
        s.call(get("/api/public/portal-link/" + token), null, null).andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.firstName").value("Asha")).andExpect(jsonPath("$.registrationNo").value("PA/25/0001"));
        s.call(post("/api/public/portal-link/" + token), null, "{\"password\":\"weak\"}").andExpect(status().isBadRequest());
        s.call(post("/api/public/portal-link/" + token), null, "{\"password\":\"Kibaha#Mwinyi2025\"}").andExpect(status().isOk());
        s.call(get("/api/public/portal-link/" + token), null, null).andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.problem").value(org.hamcrest.Matchers.containsString("has been used")));
        s.call(post("/api/public/portal-link/" + token), null, "{\"password\":\"Kibaha#Mwinyi2026\"}").andExpect(jsonPath("$.code").value("LINK_NOT_VALID"));
        s.call(get("/api/public/portal-link/not-a-real-token-at-all-xyz"), null, null).andExpect(status().isNotFound());

        // and signs in with the registration number; from then on CIMS never sends them a link
        s.call(post("/api/student-auth/login"), null, "{\"login\":\"PA/25/0001\",\"password\":\"Kibaha#Mwinyi2025\"}").andExpect(status().isOk());
        long asha = studentId("PA/25/0001");
        s.call(post("/api/registry/students/" + asha + "/portal-link"), registrar, null).andExpect(jsonPath("$.code").value("LINK_NOT_SENT"))
                .andExpect(jsonPath("$.detail").value("Has signed in to the portal already"));
        s.call(get("/api/registry/students/" + asha + "/portal-link"), registrar, null).andExpect(jsonPath("$.lastSignIn").isNotEmpty());
        assertThat(s.body(s.call(get("/api/registry/portal-access?again=true"), registrar, null)).get("toSend").asInt()).isEqualTo(1);

        // a new link replaces the one sent before
        long baraka = studentId("PA/25/0002");
        String old = knownLink("PA/25/0002");
        s.call(post("/api/registry/students/" + baraka + "/portal-link"), registrar, null).andExpect(jsonPath("$.maskedPhone").value("2557•••012"));
        s.call(get("/api/public/portal-link/" + old), null, null).andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.problem").value(org.hamcrest.Matchers.containsString("newer link")));

        // the phone comes in through Student details, for the student and the portal account
        importAndApply("DETAILS", "registration_no,phone\nPA/25/0003,0712100013\n");
        assertThat(db(() -> jdbc.queryForObject("select u.phone from students s join user_accounts u on u.id = s.user_id where s.registration_no = 'PA/25/0003'",
                String.class))).isEqualTo("255712100013");
        s.call(post("/api/registry/students/" + studentId("PA/25/0003") + "/portal-link"), registrar, null).andExpect(status().isOk());
    }
}
