package tz.co.msingi.cims.integration.nactvet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Background;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Candidate;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Heading;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Outcome;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Result;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Sitting;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The live adapter against a stand-in HTTP server: what it sends (as NOAS sends it), how it reads NACTVET's answers, and how it fails. */
class LiveNactvetGatewayTest {

    static final String UPLOAD = "/nacteapi/index.php/api-out-service/upload";
    static final String FEEDBACK = "/nacteapi/index.php/api-out-service/verifiedresultsall";
    static final String CONFIRM = "/nacteapi/index.php/api-out-service/admissionconfirmation";
    static final Heading HEADING = new Heading("SEPTEMBER", "4501", "2026", "6", "991100223344", "INST-77");

    final ObjectMapper json = new ObjectMapper();
    final Map<String, String> answers = new ConcurrentHashMap<>();   // path (#page for feedback) -> answer
    final Map<String, JsonNode> received = new ConcurrentHashMap<>(); // path (#page for feedback) -> request body
    volatile int httpStatus = 200;
    HttpServer server;
    LiveNactvetGateway gateway;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String key = ex.getRequestURI().getPath();
            byte[] in = ex.getRequestBody().readAllBytes();
            if (in.length > 0) {
                JsonNode body = json.readTree(in);
                if (body.has("page_number")) key += "#" + body.get("page_number").asInt();
                received.put(key, body);
            }
            // b384: an answer for one institution id only ("...#1@INST-1") wins over the page's answer
            String inst = in.length > 0 && json.readTree(in).hasNonNull("institution_id") ? json.readTree(in).get("institution_id").asString() : null;
            String answer = inst != null && answers.containsKey(key + "@" + inst) ? answers.get(key + "@" + inst) : answers.get(key);
            byte[] out = (answer == null ? "{\"code\":404,\"message\":\"no stub\"}" : answer).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(httpStatus, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        gateway = gateway(true);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    LiveNactvetGateway gateway(boolean mockCodes) {
        return new LiveNactvetGateway("http://127.0.0.1:" + server.getAddress().getPort(), UPLOAD, FEEDBACK, CONFIRM,
                "token", "API-1", 3, 10, mockCodes, 2, 5, "", "/api/payment");
    }

    static Candidate candidate(String ref, String index, String firstName, LocalDate dob) {
        return new Candidate(ref, index, 2024, firstName, "Juma", "Mussa", "F", dob, "Tanzanian", "0754000111",
                "4501", "Ordinary Diploma in IT", 6, null,
                new Background(null, "S0101/0501", 2026, "NS0001/0002/2023", 2023, null, null, "asha@example.com", "P.O. Box 1",
                        "Dodoma", "Dodoma CBD", "Juma Mussa", "P.O. Box 1", null, "0754000222", "Dodoma", "Father",
                        List.of(new Sitting("S0101/0450", 2022)), List.of(), Map.of("DSEE", new Sitting("E1235-1234", 2023))));
    }

    static Candidate candidate(String ref, String index) {
        return candidate(ref, index, "Asha", LocalDate.of(2006, 3, 4));
    }

    @Test
    void anUploadUsesTheInstitutionsOwnKeyWhenItHasOne() {
        answers.put(UPLOAD, "{\"code\":200,\"message\":\"Uploaded successfully\"}");
        Heading own = new Heading("SEPTEMBER", "4501", "2026", "6", "991100223344", "INST-77", "  college-key-1234 ");
        gateway.upload(own, List.of(candidate("APP-1", "S0101/0001")));
        assertThat(received.get(UPLOAD).get(0).path("heading").path("authorization").asString()).isEqualTo("college-key-1234");
        assertThat(own.toString()).doesNotContain("college-key").contains("institution's key");
    }

    @Test
    void aCorrectionGoesToNactvetsErrorCorrectionInTheUploadsForm() {
        String correction = "/nacteapi/index.php/api-out-service/error-correction";
        answers.put(correction, "{\"code\":200,\"message\":\"S0101/0001 Successfully received\"}");
        Heading own = new Heading("SEPTEMBER", "4501", "2026", "5", "926306503150382", "INST-77", "college-key-1234");
        assertThat(gateway.correct(own, List.of(candidate("APP-1", "S0101/0001")))).contains("Successfully received");
        JsonNode sent = received.get(correction);
        assertThat(sent.isArray()).isTrue();
        assertThat(sent.get(0).path("heading").path("authorization").asString()).isEqualTo("college-key-1234");
        assertThat(sent.get(0).path("heading").path("payment_reference_number").asString()).isEqualTo("926306503150382");
        assertThat(sent.get(0).path("heading").path("intake").asString()).isEqualTo("SEPT");   // b395: as NACTVET's Postman request for it
        assertThat(sent.get(0).path("students").get(0).path("particulars").path("firstname").asString()).isEqualTo("Asha");
        assertThat(received).doesNotContainKey(UPLOAD);
    }

    @Test
    void uploadsOneProgrammeAsAnArrayWrappingTheHeadingAndParticulars() {
        answers.put(UPLOAD, "{\"code\":200,\"message\":\"Uploaded successfully\"}");
        assertThat(gateway.upload(HEADING, List.of(candidate("APP-1", "S0101/0001")))).contains("Uploaded successfully");

        JsonNode sent = received.get(UPLOAD);
        assertThat(sent.isArray()).isTrue();
        assertThat(sent).hasSize(1);
        JsonNode h = sent.get(0).path("heading");
        // b145: the heading NACTVET accepts - no api_code or institution_id; without the institution's own key, the shared one
        assertThat(h.path("authorization").asString()).isEqualTo("token");
        assertThat(h.path("intake").asString()).isEqualTo("SEPTEMBER");
        assertThat(h.propertyNames()).containsExactly("authorization", "intake", "programme_id", "application_year", "level", "payment_reference_number");
        assertThat(h.path("programme_id").asString()).isEqualTo("4501");
        assertThat(h.path("application_year").asString()).isEqualTo("2026");
        assertThat(h.path("level").asString()).isEqualTo("6");
        assertThat(h.path("payment_reference_number").asString()).isEqualTo("991100223344");
        JsonNode p = sent.get(0).path("students").get(0).path("particulars");
        assertThat(p.path("firstname").asString()).isEqualTo("Asha");
        assertThat(p.path("secondname").asString()).isEqualTo("Juma");
        assertThat(p.path("DOB").asString()).isEqualTo("4-03-2006");
        assertThat(p.path("gender").asString()).isEqualTo("Female");
        assertThat(p.path("impairement").asString()).isEqualTo("None");
        // b149, as NACTVET's sample: the index number as it is, its year in its own field
        assertThat(p.path("form_four_indexnumber").asString()).isEqualTo("S0101/0001");
        assertThat(p.path("form_four_year").asString()).isEqualTo("2024");
        assertThat(p.path("other_form_four_indexnumber").isArray()).isTrue();
        assertThat(p.path("other_form_four_indexnumber").get(0).asString()).isEqualTo("S0101/0450/2022");
        assertThat(p.path("form_six_indexnumber").asString()).isEqualTo("S0101/0501");
        assertThat(p.path("form_six_year").asString()).isEqualTo("2026");
        assertThat(p.path("other_form_six_indexnumber").isArray()).isTrue();
        assertThat(p.path("other_form_six_indexnumber")).isEmpty();
        JsonNode t = p.path("teaching_qualification_necta");
        assertThat(t.propertyNames()).containsExactly("DSEE", "GATCE", "DPPEE", "SDPEESM", "GATSCCE");
        assertThat(t.path("DSEE").path("index_number").asString()).isEqualTo("E1235-1234");
        assertThat(t.path("DSEE").path("year").asString()).isEqualTo("2023");
        assertThat(t.path("GATCE").path("index_number").asString()).isEmpty();
        assertThat(p.propertyNames()).containsExactlyElementsOf(NactvetTemplate.PARTICULARS);
        assertThat(p.path("NTA4_reg").asString()).isEqualTo("NS0001/0002/2023");
        assertThat(p.path("NTA5_reg").asString()).isEmpty();
        assertThat(p.path("mobile_number").asString()).isEqualTo("0754000111");
        assertThat(p.path("next_kin_relation").asString()).isEqualTo("Father");
        assertThat(p.has("next_kin_email_address")).isTrue();   // every field is sent, empty when unknown
        assertThat(NactvetTemplate.withYear("S0101/0045/2020", 2020)).isEqualTo("S0101/0045/2020");   // already with its year
        assertThat(NactvetTemplate.withYear("S0101/0045", null)).isEqualTo("S0101/0045");
        assertThat(NactvetTemplate.bare("S0101/0045/2020")).isEqualTo("S0101/0045");
        assertThat(NactvetTemplate.bare("EQ2024000227")).isEqualTo("EQ2024000227");
        // b151: phones and nationality as NACTVET's sample writes them
        assertThat(NactvetTemplate.phone("255764864712")).isEqualTo("0764864712");
        assertThat(NactvetTemplate.phone("0764864712")).isEqualTo("0764864712");
        assertThat(NactvetTemplate.phone("+255 764 864 712")).isEqualTo("0764864712");
        assertThat(NactvetTemplate.nationality("TANZANIA")).isEqualTo("Tanzanian");
        assertThat(NactvetTemplate.nationality("Kenyan")).isEqualTo("Kenyan");
        // b159: NACTVET's feedback takes SEPT and MAR (MARCH is refused with 400 Bad request)
        assertThat(LiveNactvetGateway.feedbackIntake("MARCH")).isEqualTo("MAR");
        assertThat(LiveNactvetGateway.feedbackIntake("March")).isEqualTo("MAR");
        assertThat(LiveNactvetGateway.feedbackIntake("SEPTEMBER")).isEqualTo("SEPT");
        assertThat(LiveNactvetGateway.feedbackIntake("SEPT")).isEqualTo("SEPT");
        assertThat(NactvetTemplate.row(candidate("APP-1", "S0101/0001"))).hasSize(NactvetTemplate.FIELDS.size());

        answers.put(UPLOAD, "Success");   // not JSON: accepted as it is, as NOAS does
        assertThat(gateway.upload(HEADING, List.of(candidate("APP-1", "S0101/0001")))).isEqualTo("Success");
    }

    @Test
    void uploadRefusalsAreExplainedWithNactvetsCodes() {
        answers.put(UPLOAD, "{\"code\":463,\"message\":\"Expired token\"}");
        assertThatThrownBy(() -> gateway.upload(HEADING, List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("credentials").hasMessageContaining("Token expired");

        answers.put(UPLOAD, "{\"code\":409,\"message\":\"Applicants already uploaded\"}");
        assertThatThrownBy(() -> gateway.upload(HEADING, List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("code 409: Conflict. Applicants already uploaded");

        httpStatus = 401;
        answers.put(UPLOAD, "{\"code\":401,\"message\":\"Invalid authorization\"}");
        assertThatThrownBy(() -> gateway.upload(HEADING, List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("credentials");

        httpStatus = 503;
        answers.put(UPLOAD, "Service Unavailable");
        assertThatThrownBy(() -> gateway.upload(HEADING, List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("could not be reached");
    }

    @Test
    void pullsFeedbackPageByPageAndMatchesItToTheBatch() {
        answers.put(FEEDBACK + "#1", """
                {"code":200,"page_number":1,"page_size":3,"total_records":7,"total_pages":3,"params":[
                  {"user_id":"S1/0001","student_verification_id":"NV-0001","programme_id":"4501","verification_status":"Verified and Approved",
                   "eligibility":"Eligible","multiple_selection":"No multiple selection","academic_year":"2026","intake":"SEPTEMBER"},
                  {"user_id":"S1-0003-2024","student_verification_id":"NV-0003","programme_id":"4501","verification_status":"Approved",
                   "eligibility":"Eligible","multiple_selection":"Multiple Selection"},
                  {"user_id":"S1/0007","programme_id":"4501","verification_status":"Returned for correction","remarks":"Name does not match NECTA"}]}""");
        answers.put(FEEDBACK + "#2", """
                {"code":200,"page_number":2,"page_size":3,"total_records":7,"total_pages":3,"params":[
                  {"user_id":"NACTVET-77","first_name":"Neema","last_name":"MUSSA","date_of_birth":"2005-11-20","programme_id":"4501",
                   "verification_status":"Not Approved","remarks":"Does not meet the minimum entry requirements"},
                  {"user_id":"S1/0005","programme_id":"4501","verification_status":"Pending"},
                  {"user_id":"S1/0006","student_verification_id":"NV-0006","programme_id":"4501","verification_status":"Verified and Approved",
                   "eligibility":"Not Eligible","remarks":"Not eligible for the programme"}]}""");
        answers.put(FEEDBACK + "#3", """
                {"code":200,"page_number":3,"page_size":3,"total_records":7,"total_pages":3,"params":[
                  {"user_id":"S1/0008","programme_id":"9999","verification_status":"Verified and Approved","eligibility":"Eligible"},
                  {"user_id":"S1/0007","student_verification_id":"NV-0007","programme_id":"4501","verification_status":"Verified and Approved",
                   "eligibility":"Eligible"},
                  {"user_id":"S9/9999","programme_id":"4501","verification_status":"Verified and Approved","eligibility":"Eligible"}]}""");

        List<Outcome> out = gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("APP-1", "S1/0001"), candidate("APP-3", "S1/0003"),
                candidate("APP-7", "S1/0007"), candidate("APP-9", "S1/0009", "Neema", LocalDate.of(2005, 11, 20)),
                candidate("APP-5", "S1/0005"), candidate("APP-6", "S1/0006"), candidate("APP-8", "S1/0008")));

        Map<String, Outcome> by = new java.util.HashMap<>();
        out.forEach(o -> by.put(o.applicationRef(), o));
        assertThat(by).containsOnlyKeys("APP-1", "APP-3", "APP-7", "APP-9", "APP-6");   // APP-5 pending, APP-8 is another programme
        assertThat(by.get("APP-1").result()).isEqualTo(Result.VERIFIED);
        assertThat(by.get("APP-1").verificationNo()).isEqualTo("NV-0001");
        assertThat(by.get("APP-1").multipleAdmission()).isFalse();
        assertThat(by.get("APP-3").multipleAdmission()).isTrue();          // index number written with the exam year, other separators
        assertThat(by.get("APP-7").result()).isEqualTo(Result.VERIFIED);   // queried, then approved later in the feedback
        assertThat(by.get("APP-9").result()).isEqualTo(Result.REJECTED);   // matched by name and date of birth
        assertThat(by.get("APP-9").reason()).contains("minimum entry requirements");
        assertThat(by.get("APP-6").result()).isEqualTo(Result.REJECTED);   // approved but not eligible
        assertThat(by.get("APP-6").verificationNo()).isNull();

        JsonNode asked = received.get(FEEDBACK + "#1");
        assertThat(asked.path("authorization").asString()).isEqualTo("token");
        assertThat(asked.path("api_code").asString()).isEqualTo("API-1");
        assertThat(asked.path("year").asString()).isEqualTo("2026");
        assertThat(asked.path("intake").asString()).isEqualTo("SEPT");   // b159: as verifiedresultsall takes it (SEPT, MAR)
        assertThat(asked.path("page_size").asInt()).isEqualTo(3);
        assertThat(received).containsKeys(FEEDBACK + "#2", FEEDBACK + "#3");
    }

    @Test
    void aPageAskedForOneInstitutionSendsItsId() {
        // b137: institution_id in the request, between year and intake; without it, the country's pages as before
        answers.put(FEEDBACK + "#1", """
                {"code":200,"page_number":1,"total_records":1,"total_pages":1,"params":[
                  {"user_id":"S1/0001","student_verification_id":"NV-1","institution_id":"INST-1","verification_status":"Verified and Approved"}]}""");
        var page = gateway.feedbackPage("2026", "SEPTEMBER", 1, 500, "INST-1");
        assertThat(page.rows()).hasSize(1);
        JsonNode asked = received.get(FEEDBACK + "#1");
        assertThat(asked.path("institution_id").asString()).isEqualTo("INST-1");
        assertThat(asked.path("page_size").asInt()).isEqualTo(500);
        java.util.List<String> keys = new java.util.ArrayList<>();
        asked.propertyNames().forEach(keys::add);
        assertThat(keys).containsExactly("authorization", "api_code", "page_number", "page_size", "year", "institution_id", "intake");
        gateway.feedbackPage("2026", "SEPTEMBER", 1, 500);
        assertThat(received.get(FEEDBACK + "#1").has("institution_id")).isFalse();
    }

    @Test
    void feedbackOfOtherInstitutionsIsLeftOutAsNoasDoes() {
        // NACTVET's feedback covers every institution; the same applicant can be verified for the same programme id elsewhere
        answers.put(FEEDBACK + "#1", """
                {"code":200,"page_number":1,"page_size":3,"total_records":2,"total_pages":1,"params":[
                  {"user_id":"S1/0001","student_verification_id":"NV-ELSE","programme_id":"4501","institution_id":"OTHER-INST",
                   "verification_status":"Verified and Approved","eligibility":"Eligible"},
                  {"user_id":"S1/0001","student_verification_id":"NV-OURS","programme_id":"4501","institution_id":"our-inst",
                   "verification_status":"Not Approved","remarks":"Not eligible here"}]}""");
        List<Outcome> out = gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("APP-1", "S1/0001")), java.util.Set.of("OUR-INST", "REG/OURS/001"));
        assertThat(out).hasSize(1);
        assertThat(out.get(0).result()).isEqualTo(Result.REJECTED);       // only our row counts
        assertThat(out.get(0).reason()).contains("Not eligible here");
        // without the college's ids every row is read (the better outcome wins)
        assertThat(gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("APP-1", "S1/0001"))).get(0).verificationNo()).isEqualTo("NV-ELSE");
    }

    @Test
    void aBatchsOutcomesAreAskedUnderTheCollegesOwnInstitutionId() {
        // b384 (15 December 2026): NACTVET answered 400 "Bad request" to the country-wide request; under the college's id it answers
        answers.put(FEEDBACK + "#1", "{\"code\":400,\"message\":\"Bad request\"}");
        answers.put(FEEDBACK + "#1@OUR-INST", """
                {"code":200,"page_number":1,"page_size":3,"total_records":1,"total_pages":1,"params":[
                  {"user_id":"S1/0001","student_verification_id":"NV-OURS","programme_id":"4501","institution_id":"OUR-INST",
                   "verification_status":"Verified and Approved","eligibility":"Eligible"}]}""");
        List<Outcome> out = gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("APP-1", "S1/0001")), java.util.Set.of("OUR-INST"));
        assertThat(out).hasSize(1);
        assertThat(out.get(0).result()).isEqualTo(Result.VERIFIED);
        assertThat(out.get(0).verificationNo()).isEqualTo("NV-OURS");
        assertThat(received.get(FEEDBACK + "#1").path("institution_id").asString()).isEqualTo("OUR-INST");

        // nothing verified yet for the year and intake (404 "No verified results found"): no outcome, not a failure
        answers.put(FEEDBACK + "#1@OUR-INST", "{\"code\":404,\"message\":\"No verified results found\"}");
        assertThat(gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("APP-1", "S1/0001")), java.util.Set.of("OUR-INST"))).isEmpty();
    }

    @Test
    void feedbackRefusalsAndOutagesBecomeNactvetUnavailable() {
        answers.put(FEEDBACK + "#1", "{\"code\":401,\"message\":\"Invalid authorization\",\"params\":[]}");
        assertThatThrownBy(() -> gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("credentials");

        httpStatus = 503;
        answers.put(FEEDBACK + "#1", "{\"code\":503}");
        assertThatThrownBy(() -> gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("could not be reached");

        server.stop(0);
        assertThatThrownBy(() -> gateway.fetchOutcomes("2026", "SEPTEMBER", List.of(candidate("A", "S1/0001"))))
                .isInstanceOf(NactvetUnavailableException.class);
    }

    @Test
    void readsNactvetsStatusesAsNoasDoes() {
        assertThat(LiveNactvetGateway.classify("Verified and Approved", "Eligible")).isEqualTo(Result.VERIFIED);
        assertThat(LiveNactvetGateway.classify("APPROVED", null)).isEqualTo(Result.VERIFIED);
        assertThat(LiveNactvetGateway.classify("Approved", "Not Eligible")).isEqualTo(Result.REJECTED);
        assertThat(LiveNactvetGateway.classify("Not Approved", "Eligible")).isEqualTo(Result.REJECTED);
        assertThat(LiveNactvetGateway.classify("Rejected", null)).isEqualTo(Result.REJECTED);
        assertThat(LiveNactvetGateway.classify("Queried", null)).isEqualTo(Result.QUERIED);
        assertThat(LiveNactvetGateway.classify("Pending", null)).isNull();
        assertThat(LiveNactvetGateway.classify(null, null)).isNull();
    }

    @Test
    void confirmsAdmissionAndExplainsAConfirmationElsewhere() {
        answers.put(CONFIRM, "{\"code\":200,\"params\":{\"confirmed\":1}}");
        assertThat(gateway.confirmAdmission("REG/DEMO/001", "S0101/0003", " 123456 ")).isTrue();
        assertThat(received.get(CONFIRM).path("confirmation_code").asString()).isEqualTo("123456");

        answers.put(CONFIRM, "{\"code\":200,\"params\":{\"confirmed\":0,\"reason\":\"WRONG_CODE\"}}");
        assertThat(gateway.confirmAdmission("REG/DEMO/001", "S0101/0003", "000000")).isFalse();

        answers.put(CONFIRM, "{\"code\":404,\"message\":\"No multiple admission\"}");
        assertThat(gateway.confirmAdmission("REG/DEMO/001", "S0101/0003", "000000")).isFalse();

        answers.put(CONFIRM, "{\"code\":200,\"params\":{\"confirmed\":0,\"reason\":\"ALREADY_CONFIRMED_ELSEWHERE\"}}");
        assertThatThrownBy(() -> gateway.confirmAdmission("REG/DEMO/001", "S0101/0003", "123456"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("another institution");
    }

    @Test
    void showsTheMockConfirmationCodeOnlyWhenAsked() {
        answers.put("/mock/confirmation-codes/S0101-0003", "{\"index_number\":\"S0101-0003\",\"confirmation_code\":\"654321\"}");
        assertThat(gateway.developmentConfirmationCode("S0101/0003")).contains("654321");
        assertThat(gateway(false).developmentConfirmationCode("S0101/0003")).isEmpty();
    }

    @Test
    void refusesToStartWithoutCredentials() {
        assertThatThrownBy(() -> new LiveNactvetGateway("http://localhost:1", "/u", "/f", "/c", "", "API", 500, 10, false, 1, 1, "", "/p"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theVerificationFeesBalanceIsReadFromNactvetsAnswer() {
        // b163: GET api/payment/{reference}/{key}; the amounts by the names of NACTVET's fields; the key never shown
        answers.put("/api/payment/926306503150382/K-1766", "{\"code\":200,\"message\":\"Success\",\"data\":{\"payment_reference\":\"926306503150382\","
                + "\"amount\":\"500,000\",\"used_amount\":\"420000\",\"balance\":\"80000\",\"key\":\"K-1766\"}}");
        var b = gateway.paymentBalance("926306503150382", "K-1766");
        assertThat(b.found()).isTrue();
        assertThat(b.paid()).isEqualByComparingTo("500000");
        assertThat(b.used()).isEqualByComparingTo("420000");
        assertThat(b.balance()).isEqualByComparingTo("80000");
        assertThat(b.details()).containsEntry("data.payment_reference", "926306503150382").doesNotContainKey("data.key");
        // the balance worked out when NACTVET gives only what was paid and used
        answers.put("/api/payment/111122223333/K-1766", "[{\"paid\":1000,\"used\":250}]");
        assertThat(gateway.paymentBalance("111122223333", "K-1766").balance()).isEqualByComparingTo("750");
        // a reference NACTVET does not know
        answers.put("/api/payment/999988887777/K-1766", "{\"code\":303,\"message\":\"Payment reference not found\"}");
        var none = gateway.paymentBalance("999988887777", "K-1766");
        assertThat(none.found()).isFalse();
        assertThat(none.message()).isEqualTo("Payment reference not found (NACTVET code 303)");
        assertThat(gateway.paymentBalance("12 ab", "K-1766").found()).isFalse();
        // b164: NACTVET's real answer
        answers.put("/api/payment/926306503150383/K-1766", "{\"params\":[{\"balance\":0}],\"code\":200,\"message\":\"OK\"}");
        var real = gateway.paymentBalance("926306503150383", "K-1766");
        assertThat(real.found()).isTrue();
        assertThat(real.balance()).isEqualByComparingTo("0");
        assertThat(real.paid()).isNull();
    }
}
