package tz.co.msingi.cims.support;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Drives the admission API for one test institution: applicants, applications, selection. */
public class AdmissionScenario {

    private final MockMvc mvc;
    private final ObjectMapper json;
    public final String tenant;
    public final TestData.Institution inst;
    private int phoneSeq;

    public AdmissionScenario(MockMvc mvc, ObjectMapper json, String tenant, TestData.Institution inst) {
        this.mvc = mvc;
        this.json = json;
        this.tenant = tenant;
        this.inst = inst;
    }

    /** A submitted application by an applicant registered with the given CSEE index number (2025). */
    public Applicant apply(String index) throws Exception {
        String token = applicantToken(index);
        return new Applicant(finish(token), token, index);
    }

    /**
     * A submitted, eligible application whose simulated index number ends in {@code lastDigit}
     * (the simulated NACTVET decides its outcome by that digit). Candidates are looked up at (simulated)
     * NECTA first, and the first one meeting the test window's rules (four passes including Basic Mathematics) registers.
     */
    public Applicant applyEligibleEndingIn(int lastDigit, int start) throws Exception {
        for (int i = start - start % 10 + lastDigit; i < start + 3000; i += 10) {
            String index = String.format("S0404/%04d", i);
            if (meetsTestRules(index)) {
                Applicant a = apply(index);
                return a;
            }
        }
        throw new AssertionError("no eligible simulated index ending in " + lastDigit);
    }

    /** What (simulated) NECTA holds for a 2025 CSEE index number. */
    public JsonNode lookup(String index) throws Exception {
        return body(call(post("/api/applicant-auth/necta-lookup"), null, "{\"indexNumber\":\"" + index + "\",\"examYear\":2025}")
                .andExpect(status().isOk()));
    }

    private boolean meetsTestRules(String index) throws Exception {
        int passes = 0;
        boolean maths = false;
        for (JsonNode sub : lookup(index).get("subjects")) {
            boolean pass = "ABCD".contains(sub.get("grade").asString());
            if (pass) passes++;
            if (pass && sub.get("name").asString().equals("BASIC MATHEMATICS")) maths = true;
        }
        return passes >= 4 && maths;
    }

    private Long finish(String token) throws Exception {
        // b151: with the contacts and next of kin NACTVET's upload needs
        String mail = java.util.UUID.randomUUID().toString().substring(0, 8);
        call(put("/api/applicant/profile"), token, """
                {"firstName":"Test","surname":"Applicant","sex":"F","dateOfBirth":"2006-01-01","nationality":"Tanzanian",
                 "email":"a%s@example.tz","region":"Dodoma","district":"Dodoma CBD","postalAddress":"P.O. Box 1",
                 "nextOfKinName":"Parent","nextOfKinPhone":"0713000111","nextOfKinRelation":"Father","nextOfKinEmail":"k%s@example.tz",
                 "nextOfKinAddress":"P.O. Box 1","nextOfKinRegion":"Dodoma\"""".formatted(mail, mail) + TestProfiles.rest("Dodoma") + "}").andExpect(status().isOk());
        long appId = body(call(post("/api/applicant/applications"), token, "{\"windowId\":" + inst.windowId() + "}")).get("id").asLong();
        call(put("/api/applicant/applications/" + appId + "/choices"), token, "{\"windowProgrammeIds\":[" + inst.windowProgrammeId() + "]}")
                .andExpect(status().isOk());
        call(post("/api/applicant/applications/" + appId + "/submit"), token, null).andExpect(jsonPath("$.status").value("SUBMITTED"));
        return appId;
    }

    /** Runs a selection round as {@code proposer} and has {@code approver} approve it; returns the round detail. */
    public JsonNode selectAndApprove(String proposerToken, String approverToken) throws Exception {
        JsonNode round = body(call(post("/api/admission/windows/" + inst.windowId() + "/selection-rounds"), proposerToken, null)
                .andExpect(status().isOk()));
        long roundId = round.at("/round/id").asLong();
        return body(call(post("/api/admission/selection-rounds/" + roundId + "/approve"), approverToken,
                "{\"committeeMinuteRef\":\"AC/TEST/1\"}").andExpect(status().isOk()));
    }

    /** Selection approved, verified by (simulated) NACTVET and offer accepted, for the given applicants. */
    public void admit(String officerToken, String chairToken, Applicant... applicants) throws Exception {
        selectAndApprove(officerToken, chairToken);
        long batch = body(call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-submissions"), officerToken,
                "{\"channel\":\"API\",\"paymentReference\":\"991100223344\"}").andExpect(status().isOk())).get("id").asLong();
        call(post("/api/admission/nactvet-submissions/" + batch + "/fetch-outcomes"), officerToken, null).andExpect(status().isOk());
        for (Applicant a : applicants) {
            call(post("/api/applicant/applications/" + a.applicationId() + "/offer/accept"), a.token(), "{}")
                    .andExpect(jsonPath("$.status").value("ACCEPTED"));
        }
    }

    /** A verified applicant registered with a made-up index number (any results). */
    public String applicantToken() throws Exception {
        return applicantToken(String.format("S0909/%04d", phoneSeq + 1));
    }

    /** A verified applicant registered with the given CSEE index number (2025); names come from (simulated) NECTA. */
    public String applicantToken(String index) throws Exception {
        String phone = String.format("0755%06d", ++phoneSeq + (Math.abs(tenant.hashCode()) % 9000) * 100);
        JsonNode reg = body(call(post("/api/applicant-auth/register"), null,
                "{\"indexNumber\":\"" + index + "\",\"examYear\":2025,\"phone\":\"" + phone + "\",\"password\":\"Kifaru#Mto47\",\"acceptPrivacyNotice\":true}")
                .andExpect(status().isCreated()));
        return body(call(post("/api/applicant-auth/verify"), null,
                "{\"phone\":\"" + phone + "\",\"code\":\"" + reg.get("devOtp").asString() + "\"}")).get("accessToken").asString();
    }

    public String staffToken(String username) throws Exception {
        return body(call(post("/api/auth/login"), null,
                "{\"username\":\"" + username + "\",\"password\":\"" + TestData.STAFF_PASSWORD + "\"}").andExpect(status().isOk()))
                .get("accessToken").asString();
    }

    public ResultActions call(org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> req, String token, String body) throws Exception {
        req.header("X-Tenant", tenant);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    /** b213: the Head of Department's (or the DPA's) approval of every module's assessment plan in the semester, before marks go in. */
    public void approvePlans(String token, long semesterId) throws Exception {
        for (JsonNode o : body(call(get("/api/exams/offerings?semesterId=" + semesterId), token, null))) {
            if ("APPROVED".equals(o.path("planStatus").asString())) continue;
            call(post("/api/exams/offerings/" + o.get("id").asLong() + "/plan/approve"), token, "{}").andExpect(status().isOk());
        }
    }

    /**
     * b215: a module's marks in two stages: the coursework marks, the coursework closed, then the semester examination marks.
     * entries is the "entries" array of a scores request; returns the last response.
     */
    public ResultActions enterMarks(String lecturer, long offeringId, String entriesJson) throws Exception {
        JsonNode o = body(call(get("/api/exams/offerings/" + offeringId), lecturer, null));
        java.util.Set<Long> se = new java.util.HashSet<>();
        o.get("components").forEach(c -> { if ("SE".equals(c.get("category").asString())) se.add(c.get("id").asLong()); });
        java.util.List<String> caE = new java.util.ArrayList<>(), seE = new java.util.ArrayList<>();
        for (JsonNode e : json.readTree("[" + entriesJson + "]")) (se.contains(e.get("componentId").asLong()) ? seE : caE).add(e.toString());
        if (!caE.isEmpty()) call(put("/api/exams/offerings/" + offeringId + "/scores"), lecturer, "{\"entries\":[" + String.join(",", caE) + "]}").andExpect(status().isOk());
        if (o.get("components").size() > se.size() && o.path("coursework").path("closed").asBoolean(false) == false) {
            call(post("/api/exams/offerings/" + offeringId + "/coursework/close"), lecturer, null).andExpect(status().isOk());
        }
        // b232: a student who has not passed all coursework sits no semester examination: their examination marks are left out
        java.util.Set<Long> notCleared = new java.util.HashSet<>();
        body(call(get("/api/exams/offerings/" + offeringId), lecturer, null)).path("rows").forEach(r -> {
            if (r.path("caReasons").isArray() && !r.path("caReasons").isEmpty()) notCleared.add(r.get("moduleRegistrationId").asLong());
        });
        seE.removeIf(x -> notCleared.contains(json.readTree(x).get("moduleRegistrationId").asLong()));
        return call(put("/api/exams/offerings/" + offeringId + "/scores"), lecturer, "{\"entries\":[" + String.join(",", seE) + "]}");
    }

    public JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    public String text(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    public record Applicant(Long applicationId, String token, String index) {
    }
}
