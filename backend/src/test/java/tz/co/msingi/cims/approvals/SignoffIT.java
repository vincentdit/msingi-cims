package tz.co.msingi.cims.approvals;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.WindowProgrammeRepository;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b160: who is waiting for whom - an applicant's steps to becoming a student, with the people who sign each off. */
@IntegrationTest
class SignoffIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TransactionTemplate tx;
    @Autowired WindowProgrammeRepository windowProgrammes;

    @Test
    void eachStepShowsHowManyWaitAndWhoSignsThemOff() throws Exception {
        String tenant = "W" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "chair", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "principal", Role.PRINCIPAL);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        TenantContext.runAs(inst.info(), () -> tx.executeWithoutResult(t ->
                windowProgrammes.findById(inst.windowProgrammeId()).orElseThrow().setCapacity(5)));
        AdmissionScenario s = new AdmissionScenario(mvc, json, tenant, inst);
        String officer = s.staffToken("officer"), chair = s.staffToken("chair"), registrar = s.staffToken("registrar"),
                principal = s.staffToken("principal");
        AdmissionScenario.Applicant a = s.apply("S0101/0001");
        AdmissionScenario.Applicant b = s.applyEligibleEndingIn(5, 200);
        String path = "/api/signoffs/admissions?windowId=" + inst.windowId();
        s.call(get(path), s.staffToken("lecturer"), null).andExpect(status().isForbidden());
        assertThat(s.body(s.call(get(path), registrar, null)).get("waiting").asLong()).isZero();

        // a selection round proposed: both wait for the Academic Committee, by name
        long round = s.body(s.call(post("/api/admission/windows/" + inst.windowId() + "/selection-rounds"), officer, null)
                .andExpect(status().isOk())).at("/round/id").asLong();
        JsonNode p = s.body(s.call(get(path), registrar, null).andExpect(status().isOk()));
        JsonNode sel = stage(p, "SELECTION");
        assertThat(sel.get("count").asLong()).isEqualTo(2);
        assertThat(sel.get("responsible").asString()).startsWith("Academic Committee");
        // b161: the responsible roles only, never a person's name
        assertThat(sel.get("people").toString()).contains("Deputy Principal (Academic)").doesNotContain("Staff chair");
        assertThat(sel.get("link").asString()).isEqualTo("/staff/windows/" + inst.windowId() + "/selection");
        // the Executive page sees it among the college's sign-offs
        JsonNode college = s.body(s.call(get("/api/executive/signoffs"), principal, null).andExpect(status().isOk()));
        assertThat(college.get("groups").toString()).contains("\"kind\":\"SELECTION\"").contains("Academic Committee");
        assertThat(college.at("/admissions/waiting").asLong()).isEqualTo(2);

        // approved: they wait for the Admissions Office to submit them to NACTVET
        s.call(post("/api/admission/selection-rounds/" + round + "/approve"), chair, "{\"committeeMinuteRef\":\"AC/TEST/1\"}").andExpect(status().isOk());
        p = s.body(s.call(get(path), registrar, null));
        assertThat(stage(p, "SELECTION")).isNull();
        assertThat(stage(p, "SUBMIT").get("count").asLong()).isEqualTo(2);
        // b368: the college's view (no window chosen) links to the window the applicants are in, never /staff/windows/verification
        JsonNode all = s.body(s.call(get("/api/signoffs/admissions"), registrar, null).andExpect(status().isOk()));
        assertThat(stage(all, "SUBMIT").get("link").asString()).isEqualTo("/staff/windows/" + inst.windowId() + "/verification");

        // verified and one accepted: Registry hands it over
        long batch = s.body(s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-submissions"), officer,
                "{\"channel\":\"API\",\"paymentReference\":\"991100223344\"}").andExpect(status().isOk())).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + batch + "/fetch-outcomes"), officer, null).andExpect(status().isOk());
        s.call(post("/api/applicant/applications/" + a.applicationId() + "/offer/accept"), a.token(), "{}").andExpect(status().isOk());
        p = s.body(s.call(get(path), registrar, null));
        JsonNode hand = stage(p, "HANDOVER");
        assertThat(hand.get("count").asLong()).isEqualTo(1);
        assertThat(hand.get("people").toString()).contains("Registrar").doesNotContain("Staff registrar");
        assertThat(hand.get("link").asString()).endsWith("/handover");
        assertThat(stage(s.body(s.call(get("/api/signoffs/admissions"), registrar, null)), "OFFER").get("link").asString())
                .isEqualTo("/staff/windows/" + inst.windowId() + "/verification");
        assertThat(stage(p, "OFFER").get("external").asBoolean()).isTrue();

        // b161: no import file waiting for a second person
        assertThat(s.body(s.call(get("/api/signoffs/imports"), registrar, null).andExpect(status().isOk()))).isEmpty();
        // semester registrations: none waiting
        assertThat(s.body(s.call(get("/api/signoffs/registrations"), registrar, null)).get("count").asLong()).isZero();
    }

    private static JsonNode stage(JsonNode p, String key) {
        for (JsonNode x : p.get("stages")) if (key.equals(x.get("key").asString())) return x;
        return null;
    }
}
