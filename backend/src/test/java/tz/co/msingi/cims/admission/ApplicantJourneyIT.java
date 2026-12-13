package tz.co.msingi.cims.admission;

import tz.co.msingi.cims.support.TestProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BP-02 end to end: NECTA look-up → register with the index number → verify → profile → fee via GePG → choices → submit. */
@IntegrationTest
class ApplicantJourneyIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    TestData.Institution inst;
    String tenant;

    @BeforeEach
    void setUp() {
        tenant = "J" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, new BigDecimal("10000"));
    }

    @Test
    void applicantCompletesAndSubmitsApplication() throws Exception {
        // the applicant types the Form Four index number and year; NECTA supplies the names to confirm
        JsonNode candidate = body(call(post("/api/applicant-auth/necta-lookup"), null, """
                {"indexNumber":"s0101-0002","examYear":2025}""").andExpect(status().isOk()));
        assertThat(candidate.get("indexNumber").asString()).isEqualTo("S0101/0002");
        assertThat(candidate.get("firstName").asString()).isNotBlank();
        assertThat(candidate.get("surname").asString()).isNotBlank();
        assertThat(candidate.get("sex").asString()).isIn("M", "F");
        assertThat(candidate.get("subjects").size()).isEqualTo(9);
        assertThat(candidate.get("alreadyRegistered").asBoolean()).isFalse();
        String fullName = candidate.get("fullName").asString();

        // names typed by the browser are not accepted: they come from NECTA again on registration
        JsonNode reg = body(call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0002/2025","firstName":"Someone","surname":"Else","phone":"0755 123 456","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(status().isCreated()));
        assertThat(reg.get("fullName").asString()).isEqualTo(fullName);
        String otp = reg.get("devOtp").asString();

        call(post("/api/applicant-auth/login"), null, """
                {"login":"0755123456","password":"Kifaru#Mto47"}""")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_VERIFIED"));

        String token = body(call(post("/api/applicant-auth/verify"), null,
                "{\"phone\":\"+255755123456\",\"code\":\"" + otp + "\"}").andExpect(status().isOk()))
                .get("accessToken").asString();

        // the profile carries NECTA's names and sex, and the CSEE results are already there
        JsonNode profile = body(call(get("/api/applicant/profile"), token, null));
        assertThat(profile.get("fullName").asString()).isEqualTo(fullName);
        assertThat(profile.get("sex").asString()).isEqualTo(candidate.get("sex").asString());
        assertThat(profile.get("nectaIndexNumber").asString()).isEqualTo("S0101/0002");
        assertThat(profile.get("namesFromNecta").asBoolean()).isTrue();
        assertThat(profile.get("premNumber").asString()).matches("\\d{11}").isEqualTo(candidate.get("premNumber").asString());   // from NECTA
        JsonNode quals = body(call(get("/api/applicant/qualifications"), token, null));
        assertThat(quals.size()).isEqualTo(1);
        assertThat(quals.get(0).get("registration").asBoolean()).isTrue();
        assertThat(quals.get(0).get("verified").asBoolean()).isTrue();
        assertThat(quals.get(0).get("candidateName").asString()).isEqualTo(fullName);
        call(delete("/api/applicant/qualifications/" + quals.get(0).get("id").asLong()), token, null)
                .andExpect(jsonPath("$.code").value("QUALIFICATION_LOCKED"));

        // the applicant can also sign in with the index number
        call(post("/api/applicant-auth/login"), null, """
                {"login":"S0101/0002/2025","password":"Kifaru#Mto47"}""").andExpect(status().isOk());
        call(post("/api/applicant-auth/login"), null, """
                {"login":"s0101/0002","password":"Kifaru#Mto47"}""").andExpect(status().isOk());

        // weak results → not eligible
        JsonNode elig = body(call(get("/api/applicant/eligibility?windowId=" + inst.windowId()), token, null));
        assertThat(elig.get(0).get("eligible").asBoolean()).isFalse();

        // another sitting with strong results → eligible
        call(post("/api/applicant/qualifications/necta"), token, """
                {"type":"CSEE","indexNumber":"S0101/0001","year":2025}""").andExpect(status().isCreated());
        elig = body(call(get("/api/applicant/eligibility?windowId=" + inst.windowId()), token, null));
        assertThat(elig.get(0).get("eligible").asBoolean()).isTrue();

        // names stay as NECTA has them; the rest of the profile is the applicant's
        call(put("/api/applicant/profile"), token, """
                {"firstName":"Neema","surname":"Kweka","sex":"F","dateOfBirth":"2006-05-01","nationality":"Tanzanian",
                 "region":"Arusha","nextOfKinName":"Mama Kweka","nextOfKinPhone":"0713000111\"""" + TestProfiles.rest("Arusha") + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value(fullName))
                .andExpect(jsonPath("$.region").value("Arusha"));

        // start application; choices are blocked until the fee is paid (BRU-01)
        Long appId = body(call(post("/api/applicant/applications"), token, "{\"windowId\":" + inst.windowId() + "}"))
                .get("id").asLong();
        call(put("/api/applicant/applications/" + appId + "/choices"), token,
                "{\"windowProgrammeIds\":[" + inst.windowProgrammeId() + "]}")
                .andExpect(jsonPath("$.code").value("FEE_NOT_PAID"));
        // what is still to do comes as codes the portal words in the applicant's language, and as plain English
        JsonNode started = body(call(get("/api/applicant/applications"), token, null)).get(0);
        assertThat(started.get("todo").findValuesAsString("code")).containsExactly("FEE", "CHOICE");
        assertThat(started.get("blockers").get(0).asString()).isEqualTo("Pay the application fee");

        JsonNode fee = body(call(post("/api/applicant/applications/" + appId + "/fee"), token, null));
        assertThat(fee.get("controlNo").asString()).startsWith("99").hasSize(12);
        assertThat(fee.get("feePaid").asBoolean()).isFalse();

        fee = body(call(post("/api/applicant/applications/" + appId + "/fee/simulate-payment"), token, null));
        assertThat(fee.get("feePaid").asBoolean()).isTrue();
        assertThat(fee.get("invoiceStatus").asString()).isEqualTo("PAID");

        // b313/b316: NTA 4 and NTA 5 of a field offered together are one Technician Certificate; a Form Four leaver joins at NTA 4 (2 years),
        // whichever level was picked
        Long nta5 = data.offerNta5(inst, new tz.co.msingi.cims.admission.eligibility.EntryRules("Four CSEE passes", java.util.List.of(
                new tz.co.msingi.cims.admission.eligibility.EntryRules.Pathway("CSEE", java.util.List.of(
                        new tz.co.msingi.cims.admission.eligibility.EntryRules.Condition(
                                tz.co.msingi.cims.admission.eligibility.EntryRules.ConditionType.CSEE_MIN_PASSES, 4, "D", null, null, null))))));
        JsonNode paths = body(call(get("/api/applicant/eligibility?windowId=" + inst.windowId()), token, null));
        assertThat(paths.size()).isEqualTo(1);
        assertThat(paths.get(0).get("programmeName").asString()).isEqualTo("Technician Certificate in IT (" + tenant + ")");
        assertThat(paths.get(0).get("windowProgrammeId").asLong()).isEqualTo(inst.windowProgrammeId());
        assertThat(paths.get(0).get("years").asInt()).isEqualTo(2);
        assertThat(paths.get(0).get("pathIds").size()).isEqualTo(2);
        call(put("/api/applicant/applications/" + appId + "/choices"), token, "{\"windowProgrammeIds\":[" + nta5 + "]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.choices[0].windowProgrammeId").value(inst.windowProgrammeId()))
                .andExpect(jsonPath("$.choices[0].displayName").value("Technician Certificate in IT (" + tenant + ")"))
                .andExpect(jsonPath("$.choices[0].years").value(2));
        // the public page: one Technician Certificate, 2 years from NTA 4, with both ways in
        JsonNode advert = body(call(get("/api/public/programmes"), null, null)).get(0);
        assertThat(advert.get("name").asString()).isEqualTo("Technician Certificate in IT (" + tenant + ")");
        assertThat(advert.get("durationSemesters").asInt()).isEqualTo(4);
        assertThat(advert.get("entries").size()).isEqualTo(2);
        assertThat(advert.get("entries").get(1).get("years").asInt()).isEqualTo(1);
        call(put("/api/applicant/applications/" + appId + "/choices"), token, "{\"windowProgrammeIds\":[" + nta5 + "," + inst.windowProgrammeId() + "]}")
                .andExpect(jsonPath("$.code").value("DUPLICATE_CHOICE"));
        call(put("/api/applicant/applications/" + appId + "/choices"), token,
                "{\"windowProgrammeIds\":[" + inst.windowProgrammeId() + "]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.choices[0].eligible").value(true));

        JsonNode submitted = body(call(post("/api/applicant/applications/" + appId + "/submit"), token, null)
                .andExpect(status().isOk()));
        assertThat(submitted.get("status").asString()).isEqualTo("SUBMITTED");
        assertThat(submitted.get("referenceNo").asString()).isEqualTo(tenant + "/APP/2027/000001");

        // still open to changes while the window is open (see AmendAfterSubmissionIT)
        assertThat(submitted.get("amendable").asBoolean()).isTrue();

        // the Admissions Office sees it under NECTA's names
        String staff = body(call(post("/api/auth/login"), null,
                "{\"username\":\"officer\",\"password\":\"" + TestData.STAFF_PASSWORD + "\"}")).get("accessToken").asString();
        call(get("/api/admission/applications?status=SUBMITTED"), staff, null)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].applicantName").value(fullName));

        // the index number now has an account
        call(post("/api/applicant-auth/necta-lookup"), null, """
                {"indexNumber":"S0101/0002","examYear":2025}""").andExpect(jsonPath("$.alreadyRegistered").value(true));
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0002","examYear":2025,"phone":"0755 999 888","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(jsonPath("$.code").value("INDEX_REGISTERED"));
    }

    @Test
    void indexNumbersAreCheckedAtNecta() throws Exception {
        call(post("/api/applicant-auth/necta-lookup"), null, """
                {"indexNumber":"12345","examYear":2025}""").andExpect(jsonPath("$.code").value("INVALID_INDEX_NUMBER"));
        call(post("/api/applicant-auth/necta-lookup"), null, """
                {"indexNumber":"S0101/0001"}""").andExpect(jsonPath("$.code").value("EXAM_YEAR_REQUIRED"));
        call(post("/api/applicant-auth/necta-lookup"), null, """
                {"indexNumber":"S0101/0001","examYear":1980}""").andExpect(jsonPath("$.code").value("INVALID_EXAM_YEAR"));
        call(post("/api/applicant-auth/necta-lookup"), null, """
                {"indexNumber":"S0101/0000","examYear":2025}""").andExpect(jsonPath("$.code").value("NECTA_NOT_FOUND"));
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0000","examYear":2025,"phone":"0688 444 555","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(jsonPath("$.code").value("NECTA_NOT_FOUND"));
    }

    @Test
    void anUnconfirmedRegistrationCanBeStartedAgain() throws Exception {
        // registered with a phone the candidate never confirmed (e.g. a typing mistake)
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0007","examYear":2025,"phone":"0688 000 999","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(status().isCreated());
        JsonNode again = body(call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0007","examYear":2025,"phone":"0688 000 998","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(status().isCreated()));
        String token = body(call(post("/api/applicant-auth/verify"), null,
                "{\"phone\":\"0688000998\",\"code\":\"" + again.get("devOtp").asString() + "\"}").andExpect(status().isOk())).get("accessToken").asString();
        assertThat(body(call(get("/api/applicant/qualifications"), token, null)).size()).isEqualTo(1);
        // the first number is free again
        call(post("/api/applicant-auth/login"), null, """
                {"login":"0688000999","password":"Kifaru#Mto47"}""").andExpect(status().isUnauthorized());
    }

    @Test
    void thePortalIsToldWhetherTestPaymentsAreAllowed() throws Exception {
        assertThat(body(call(get("/api/public/institution"), null, null).andExpect(status().isOk())).has("paymentSimulation")).isTrue();
    }

    @Test
    void theCodeAlsoGoesByEmailAndAMistypedPhoneOrEmailCanBeCorrected() throws Exception {
        JsonNode reg = body(call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0008","examYear":2025,"phone":"0688 000 701","email":"neema.typo@example.com","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(status().isCreated()));
        assertThat(reg.get("maskedEmail").asString()).isEqualTo("n***o@example.com");
        assertThat(reg.get("message").asString()).contains("by email to n***o@example.com");
        // the email outbox keeps the code masked
        java.util.List<String> bodies = tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> tx.execute(x ->
                jdbc.queryForList("select body from email_messages where to_address = 'neema.typo@example.com'", String.class)));
        assertThat(bodies)
                .singleElement().asString().contains("******").doesNotContain(reg.get("devOtp").asString());

        // the wrong password cannot move the registration
        call(post("/api/applicant-auth/change-contact"), null, """
                {"phone":"0688000701","password":"Wrong#Pass99","newPhone":"0688 000 702","newEmail":"neema@example.com"}""")
                .andExpect(jsonPath("$.code").value("WRONG_PASSWORD"));
        JsonNode moved = body(call(post("/api/applicant-auth/change-contact"), null, """
                {"phone":"0688000701","password":"Kifaru#Mto47","newPhone":"0688 000 702","newEmail":"neema@example.com"}""")
                .andExpect(status().isOk()));
        assertThat(moved.get("maskedEmail").asString()).isEqualTo("n***a@example.com");
        // the first code no longer works; the new one confirms the corrected number
        call(post("/api/applicant-auth/verify"), null, "{\"phone\":\"0688000702\",\"code\":\"" + reg.get("devOtp").asString() + "\"}")
                .andExpect(status().isUnprocessableEntity());
        call(post("/api/applicant-auth/verify"), null, "{\"phone\":\"0688000702\",\"code\":\"" + moved.get("devOtp").asString() + "\"}")
                .andExpect(status().isOk());
        call(post("/api/applicant-auth/change-contact"), null, """
                {"phone":"0688000702","password":"Kifaru#Mto47","newPhone":"0688 000 703"}""")
                .andExpect(jsonPath("$.code").value("ALREADY_VERIFIED"));
    }

    @Test
    void duplicatePhoneIsRejectedAndWrongOtpCounts() throws Exception {
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0003","examYear":2025,"phone":"0688 000 111","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(status().isCreated());
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0004","examYear":2025,"phone":"0688 000 111","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(jsonPath("$.code").value("PHONE_REGISTERED"));
        call(post("/api/applicant-auth/verify"), null, "{\"phone\":\"0688000111\",\"code\":\"000000\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("OTP_INVALID"));
    }

    @Test
    void passwordsNeedUpperLowerDigitAndSpecialCharacter() throws Exception {
        for (String weak : new String[]{"Secret123", "Kifaru#7a", "kifaru#mto47", "KIFARU#MTO47", "Secret@abc", "Se@1"}) {
            call(post("/api/applicant-auth/register"), null, """
                    {"indexNumber":"S0101/0006","examYear":2025,"phone":"0688 222 444","password":"%s","acceptPrivacyNotice":true}""".formatted(weak))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.password").exists());
        }
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0006","examYear":2025,"phone":"0688 222 444","password":"Kifaru#Mto47","acceptPrivacyNotice":true}""")
                .andExpect(status().isCreated());
    }

    @Test
    void privacyConsentIsRequired() throws Exception {
        call(post("/api/applicant-auth/register"), null, """
                {"indexNumber":"S0101/0005","examYear":2025,"phone":"0688 222 333","password":"Kifaru#Mto47","acceptPrivacyNotice":false}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.acceptPrivacyNotice").exists());
    }

    private ResultActions call(org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> req, String token, String body) throws Exception {
        req.header("X-Tenant", tenant);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }
}
