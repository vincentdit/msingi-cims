package tz.co.msingi.cims.admission;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tz.co.msingi.cims.platform.security.Role;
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

/** The Admissions Office checks declared qualifications against the certificates. */
@IntegrationTest
class QualificationChecksIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;

    AdmissionScenario s;
    String officer, registrar, viewer;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "K" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        s = new AdmissionScenario(mvc, json, tenant, data.institution(tenant, BigDecimal.ZERO));
        data.staff(s.inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(s.inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        officer = s.staffToken("officer");
        registrar = s.staffToken("registrar");
        viewer = s.staffToken("viewer");
    }

    @Test
    void declaredQualificationsAreVerifiedOrNotAccepted() throws Exception {
        String token = s.applicantToken();
        long appId = s.body(s.call(post("/api/applicant/applications"), token, "{\"windowId\":" + s.inst.windowId() + "}")).get("id").asLong();
        long nva = s.body(s.call(post("/api/applicant/qualifications/prior-award"), token,
                "{\"type\":\"NVA\",\"number\":\"VETA/2021/123\",\"level\":3,\"year\":2021}").andExpect(status().isCreated())).get("id").asLong();
        long other = s.body(s.call(post("/api/applicant/qualifications/other"), token, """
                {"country":"Tanzania","awardName":"Certificate in Computer Applications","institution":"VETA Dodoma","year":2021,"reference":"CCA/2021/9","level":"CERTIFICATE"}""")
                .andExpect(status().isCreated())).get("id").asLong();
        long csee = s.body(s.call(get("/api/applicant/qualifications"), token, null)).get(0).get("id").asLong();

        // the office's queue: declared qualifications of the window's applicants, with whose application they are on
        String url = "/api/admission/windows/" + s.inst.windowId() + "/qualification-checks";
        JsonNode pending = s.body(s.call(get(url), registrar, null).andExpect(status().isOk()));
        assertThat(pending.size()).isEqualTo(2);
        assertThat(pending.findValuesAsString("applicationStatus")).containsOnly("DRAFT");
        assertThat(pending.get(0).get("applicationId").asLong()).isEqualTo(appId);
        assertThat(pending.get(0).at("/qualification/checkStatus").asString()).isEqualTo("PENDING");

        // only the Admissions Office decides; a reason is needed to turn one down; NECTA results are not checked here
        s.call(post("/api/admission/qualifications/" + nva + "/check"), registrar, "{\"verified\":true}").andExpect(status().isForbidden());
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer, "{\"verified\":false}")
                .andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/admission/qualifications/" + csee + "/check"), officer, "{\"verified\":false,\"note\":\"x\"}")
                .andExpect(jsonPath("$.code").value("VERIFIED_AT_SOURCE"));

        s.call(post("/api/admission/qualifications/" + nva + "/check"), officer, "{\"verified\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.qualification.checkStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.qualification.verified").value(true))
                .andExpect(jsonPath("$.qualification.checkedByName").value("Officer " + s.tenant));
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer,
                "{\"verified\":false,\"note\":\"The certificate number does not match VETA's records\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.qualification.checkStatus").value("REJECTED"))
                .andExpect(jsonPath("$.qualification.verified").value(false));

        assertThat(s.body(s.call(get(url), viewer, null)).size()).isZero();
        assertThat(s.body(s.call(get(url + "?status=VERIFIED"), viewer, null)).size()).isEqualTo(1);
        assertThat(s.body(s.call(get(url + "?status=REJECTED"), viewer, null)).at("/0/qualification/checkNote").asString())
                .isEqualTo("The certificate number does not match VETA's records");

        // the applicant sees the outcome and is told by SMS
        JsonNode mine = s.body(s.call(get("/api/applicant/qualifications"), token, null));
        assertThat(mine.findValuesAsString("checkStatus")).containsExactly("VERIFIED", "VERIFIED", "REJECTED");
        List<String> sms = s.body(s.call(get("/api/messaging/messages?size=50"), viewer, null)).get("content").findValuesAsString("templateCode");
        assertThat(sms).contains("QUALIFICATION_NOT_ACCEPTED");

        // the application detail carries the same states for the office
        JsonNode detail = s.body(s.call(get("/api/admission/applications/" + appId), officer, null));
        assertThat(detail.get("qualifications").findValuesAsString("checkStatus")).containsExactly("VERIFIED", "VERIFIED", "REJECTED");
    }

    static final byte[] PDF = "%PDF-1.4\n% scan\n%%EOF".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    org.springframework.test.web.servlet.ResultActions scan(String token, long qualification, String kind) throws Exception {
        var req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(org.springframework.http.HttpMethod.PUT,
                "/api/applicant/qualifications/" + qualification + "/files/" + kind)
                .file(new org.springframework.mock.web.MockMultipartFile("file", kind + ".pdf", "application/pdf", PDF));
        return s.call(req, token, null);
    }

    /**
     * b335: another award comes with scans of its certificate and transcript; until the office checks it the applicant chooses any
     * programme provisionally; the office records the level it stands for, the award code and the modules (the GPA worked out), and the
     * choices are checked against it.
     */
    @Test
    void anotherAwardIsChosenWithProvisionallyThenRecordedFromItsTranscript() throws Exception {
        // a weak Form Four: not eligible for the window's programme on their own
        String token = s.applicantToken("S0101/0002");
        long appId = s.body(s.call(post("/api/applicant/applications"), token, "{\"windowId\":" + s.inst.windowId() + "}")).get("id").asLong();
        String choose = "{\"windowProgrammeIds\":[" + s.inst.windowProgrammeId() + "]}";
        s.call(put("/api/applicant/applications/" + appId + "/choices"), token, choose).andExpect(jsonPath("$.code").value("NOT_ELIGIBLE"));

        long other = s.body(s.call(post("/api/applicant/qualifications/other"), token, """
                {"country":"Tanzania","awardName":"Certificate in Accounting","institution":"Kenya College","year":2022,"reference":"KC/22/118","level":"CERTIFICATE"}""")
                .andExpect(status().isCreated())).get("id").asLong();
        // without both scans nothing changes, and the application asks for them
        scan(token, other, "certificate").andExpect(status().isOk()).andExpect(jsonPath("$.hasCertificate").value(true))
                .andExpect(jsonPath("$.provisional").value(false));
        assertThat(s.body(s.call(get("/api/applicant/applications/" + appId), token, null)).findValuesAsString("code")).contains("AWARD_FILES");
        s.call(put("/api/applicant/applications/" + appId + "/choices"), token, choose).andExpect(jsonPath("$.code").value("NOT_ELIGIBLE"));
        scan(token, other, "paper").andExpect(jsonPath("$.code").value("FILE_KIND"));
        scan(token, other, "transcript").andExpect(status().isOk()).andExpect(jsonPath("$.provisional").value(true));

        // provisionally: any programme can be chosen
        s.call(put("/api/applicant/applications/" + appId + "/choices"), token, choose).andExpect(status().isOk())
                .andExpect(jsonPath("$.choices[0].eligibility.matchedPathway").value("Provisional"));
        assertThat(s.body(s.call(get("/api/applicant/applications/" + appId), token, null)).findValuesAsString("code")).doesNotContain("AWARD_FILES");

        // the office opens the scans and records the award: a level, modules, grades; the GPA is worked out (credits weigh)
        mvc.perform(get("/api/admission/qualifications/" + other + "/files/transcript").header("X-Tenant", s.tenant)
                .header("Authorization", "Bearer " + officer)).andExpect(status().isOk());
        // b342: NACTVET's award codes for the office (from its catalogue; none in this test database)
        s.call(get("/api/admission/nactvet-award-codes?q=tc&level=5"), officer, null).andExpect(status().isOk());
        // b345: the name on the certificate first, then the award and the country
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer, "{\"verified\":true}")
                .andExpect(jsonPath("$.code").value("NAME_NOT_CONFIRMED"));
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer, "{\"verified\":true,\"nameConfirmed\":true}")
                .andExpect(jsonPath("$.code").value("DETAILS_NOT_CONFIRMED"));
        String ticks = "\"nameConfirmed\":true,\"awardConfirmed\":true,\"countryConfirmed\":true";
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer, "{\"verified\":true," + ticks + "}")
                .andExpect(jsonPath("$.code").value("EQUIVALENCE_REQUIRED"));
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer, "{\"verified\":true," + ticks + ",\"equivalentFamily\":\"NTA\",\"equivalentLevel\":5}")
                .andExpect(jsonPath("$.code").value("MODULES_REQUIRED"));
        // what CIMS reads in the scans (these test scans have no text)
        s.call(get("/api/admission/qualifications/" + other + "/reading"), officer, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));
        JsonNode checked = s.body(s.call(post("/api/admission/qualifications/" + other + "/check"), officer, """
                {"verified":true,"nameConfirmed":true,"awardConfirmed":true,"countryConfirmed":true,"country":"Kenya","institution":"  Kenya   Institute of Management ",
                 "equivalentFamily":"NTA","equivalentLevel":5,"awardCode":"tc0012","gradingScale":4,"modules":[
                  {"code":"ACC101","name":"Financial Accounting","credits":10,"grade":"A"},
                  {"code":"ACC102","name":"Business Mathematics","credits":10,"grade":"B"},
                  {"name":"Communication Skills","credits":5,"grade":"C"},
                  {"name":"Entrepreneurship","grade":"F"}]}""").andExpect(status().isOk()));
        // b343: recorded, it waits for another officer's sign-off; the one who recorded it cannot sign it off
        assertThat(checked.at("/qualification/checkStatus").asString()).isEqualTo("RECORDED");
        assertThat(checked.get("recordedByMe").asBoolean()).isTrue();
        // b346: the institution as the office corrected it from the certificate
        assertThat(checked.at("/qualification/institution").asString()).isEqualTo("Kenya Institute of Management");
        assertThat(checked.get("gradingScale").asInt()).isEqualTo(4);
        s.call(post("/api/admission/qualifications/" + other + "/sign-off"), officer, "{\"approve\":true,\"nameConfirmed\":true,\"detailsConfirmed\":true}")
                .andExpect(jsonPath("$.code").value("SAME_PERSON"));
        assertThat(s.body(s.call(get("/api/applicant/applications/" + appId), token, null)).at("/choices/0/eligible").asBoolean()).isTrue();
        data.staff(s.inst.tenant(), "officer2", Role.ADMISSIONS_OFFICER);
        String second = s.staffToken("officer2");
        s.call(post("/api/admission/qualifications/" + other + "/sign-off"), second, "{\"approve\":false}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/admission/qualifications/" + other + "/sign-off"), second, "{\"approve\":true,\"nameConfirmed\":true}")
                .andExpect(jsonPath("$.code").value("DETAILS_NOT_CONFIRMED"));
        checked = s.body(s.call(post("/api/admission/qualifications/" + other + "/sign-off"), second, "{\"approve\":true,\"nameConfirmed\":true,\"detailsConfirmed\":true}")
                .andExpect(status().isOk()));
        assertThat(checked.at("/qualification/country").asString()).isEqualTo("Kenya");
        assertThat(checked.get("recordedByMe").asBoolean()).isFalse();
        assertThat(checked.get("signedOffByName").asString()).isNotBlank();
        assertThat(checked.at("/qualification/checkStatus").asString()).isEqualTo("VERIFIED");
        // b343: on the 4-point scale A 4, B 3, C 2, F 0; a module without credits counts as 1: (40 + 30 + 10 + 0) / 26
        assertThat(checked.at("/qualification/gpa").decimalValue()).isEqualByComparingTo("3.1");
        assertThat(checked.at("/qualification/awardCode").asString()).isEqualTo("TC0012");
        assertThat(checked.at("/qualification/subjects").size()).isEqualTo(4);
        assertThat(checked.at("/qualification/subjects/3/credits").asInt()).isEqualTo(1);
        assertThat(checked.at("/qualification/subjects/0/points").decimalValue()).isEqualByComparingTo("4");

        // as an NTA Level 5 award the applicant now applies at NTA Level 6: the NTA 4 choice no longer fits, and they are told
        JsonNode app = s.body(s.call(get("/api/applicant/applications/" + appId), token, null));
        assertThat(app.at("/choices/0/eligible").asBoolean()).isFalse();
        assertThat(app.findValuesAsString("code")).contains("CHANGE_CHOICE");
        assertThat(s.body(s.call(get("/api/applicant/entry-level"), token, null)).get("label").asString()).isEqualTo("NTA Level 6");
        List<String> sms = s.body(s.call(get("/api/messaging/messages?size=50"), viewer, null)).get("content").findValuesAsString("templateCode");
        assertThat(sms).contains("OTHER_AWARD_VERIFIED");
        // a verified award's scans no longer change
        scan(token, other, "certificate").andExpect(jsonPath("$.code").value("AWARD_CHECKED"));
    }

    /** b341: another award can be corrected until the office starts checking it (after submission); not accepted, it can be corrected again. */
    @Test
    void anotherAwardIsLockedOnceTheOfficeStartsCheckingIt() throws Exception {
        var a = s.apply("S0101/0001"); // submitted
        String token = a.token();
        String award = """
                {"country":"Kenya","awardName":"%s","institution":"Kenya College","year":2022,"reference":"KC/22/118","level":"CERTIFICATE"}""";
        long other = s.body(s.call(post("/api/applicant/qualifications/other"), token, award.formatted("Certificate in Acounting"))
                .andExpect(status().isCreated())).get("id").asLong();
        scan(token, other, "certificate").andExpect(status().isOk());
        scan(token, other, "transcript").andExpect(status().isOk());
        // corrected while not yet checked
        s.call(put("/api/applicant/qualifications/other/" + other), token, award.formatted("Certificate in Accounting")).andExpect(status().isOk())
                .andExpect(jsonPath("$.awardName").value("Certificate in Accounting")).andExpect(jsonPath("$.country").value("Kenya"))
                .andExpect(jsonPath("$.locked").value(false));
        // b349: the office's bell names it and opens the window's checks
        JsonNode pending = s.body(s.call(get("/api/staff/pending"), officer, null).andExpect(status().isOk()));
        JsonNode toCheck = pending.get("qualificationChecks:" + s.inst.windowId());
        assertThat(toCheck.get("count").asInt()).isEqualTo(1);
        assertThat(toCheck.get("link").asString()).isEqualTo("/staff/windows/" + s.inst.windowId() + "/qualification-checks");
        // the office opens the certificate: checking has started, the applicant's changes stop
        mvc.perform(get("/api/admission/qualifications/" + other + "/files/certificate").header("X-Tenant", s.tenant)
                .header("Authorization", "Bearer " + officer)).andExpect(status().isOk());
        s.call(put("/api/applicant/qualifications/other/" + other), token, award.formatted("Changed")).andExpect(jsonPath("$.code").value("AWARD_LOCKED"));
        s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/applicant/qualifications/" + other), token, null)
                .andExpect(jsonPath("$.code").value("AWARD_LOCKED"));
        scan(token, other, "transcript").andExpect(jsonPath("$.code").value("AWARD_LOCKED"));
        assertThat(s.body(s.call(get("/api/applicant/qualifications"), token, null)).findValues("locked").stream().anyMatch(JsonNode::asBoolean)).isTrue();
        // not accepted: it can be corrected, and goes back to be checked
        s.call(post("/api/admission/qualifications/" + other + "/check"), officer, "{\"verified\":false,\"note\":\"The transcript is not readable\"}")
                .andExpect(status().isOk());
        // b349: the applicant is told what was not accepted and why (not a step blocking anything), and the bell counts the message
        JsonNode app = s.body(s.call(get("/api/applicant/applications"), token, null)).get(0);
        JsonNode todo = null;
        for (JsonNode t : app.get("todo")) if (t.get("code").asString().equals("AWARD_NOT_ACCEPTED")) todo = t;
        assertThat(todo.get("items").get(1).asString()).isEqualTo("Certificate in Accounting (KC/22/118)");
        assertThat(todo.get("items").get(2).asString()).isEqualTo("The transcript is not readable");
        assertThat(app.get("blockers").toString()).doesNotContain("did not accept");
        JsonNode inbox = s.body(s.call(get("/api/applicant/notices"), token, null).andExpect(status().isOk()));
        assertThat(inbox.get("unread").asLong()).isPositive();
        assertThat(inbox.get("notices").findValuesAsString("code")).contains("QUALIFICATION_NOT_ACCEPTED");
        JsonNode notice = null;
        for (JsonNode n : inbox.get("notices")) if (n.get("code").asString().equals("QUALIFICATION_NOT_ACCEPTED")) notice = n;
        assertThat(notice.get("bodyEn").asString()).contains("was not accepted", "The transcript is not readable");
        assertThat(notice.get("bodySw").asString()).contains("haikukubaliwa");
        s.call(post("/api/applicant/notices/read"), token, null).andExpect(status().isOk());
        assertThat(s.body(s.call(get("/api/applicant/notices"), token, null)).get("unread").asLong()).isZero();
        s.call(put("/api/applicant/qualifications/other/" + other), token, award.formatted("Certificate in Accounting")).andExpect(status().isOk())
                .andExpect(jsonPath("$.checkStatus").value("PENDING")).andExpect(jsonPath("$.locked").value(false));
    }
}
