package tz.co.msingi.cims.integration.necta;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The live NECTA client against a local stand-in for {@code /api/results/individual}, using the request/response contract NOAS uses. */
class LiveNectaClientTest {

    static final String FOUND = """
            {"status":{"code":1,"message":"Success"},
             "particulars":{"first_name":"NEEMA","middle_name":"JOHN","last_name":"MWAKYUSA","sex":"F","center_name":"Azania Secondary School","prem_number":"20150123456","center_number":"S0101","exam_id":1},
             "results":{"division":"I","points":9},
             "subjects":[{"subject_code":"041","subject_name":"Basic Mathematics","grade":"B"},
                         {"subject_code":"022","subject_name":"English Language","grade":"a"},
                         {"subject_code":"011","subject_name":"Civics","grade":""}]}""";

    final ObjectMapper json = new ObjectMapper();
    final AtomicReference<String> response = new AtomicReference<>(FOUND);
    final AtomicReference<JsonNode> request = new AtomicReference<>();
    /** Answers "not found" this many times before the real answer, as NECTA's API sometimes does. */
    final java.util.concurrent.atomic.AtomicInteger notFoundFirst = new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    HttpServer server;
    String baseUrl;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/results/individual", ex -> {
            request.set(json.readTree(ex.getRequestBody()));
            calls.incrementAndGet();
            String answer = notFoundFirst.getAndDecrement() > 0 ? "{\"status\":{\"code\":0,\"message\":\"Not found\"}}" : response.get();
            byte[] out = answer.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    LiveNectaClient client() {
        return new LiveNectaClient(baseUrl, "/api/results/individual", "test-key", 2, 5);
    }

    @Test
    void sendsTheIndexInDashFormAndMapsTheCandidate() {
        NectaClient.NectaResult r = client().fetchResults(NectaClient.ExamType.CSEE, "s0101/0001", 2023).orElseThrow();
        assertThat(request.get().get("index_number").asString()).isEqualTo("S0101-0001");
        assertThat(request.get().get("exam_year").asInt()).isEqualTo(2023);
        assertThat(request.get().get("exam_id").asString()).isEqualTo("1");
        assertThat(request.get().get("api_key").asString()).isEqualTo("test-key");

        assertThat(r.indexNumber()).isEqualTo("S0101/0001");
        assertThat(r.firstName()).isEqualTo("Neema");
        assertThat(r.middleName()).isEqualTo("John");
        assertThat(r.surname()).isEqualTo("Mwakyusa");
        assertThat(r.candidateName()).isEqualTo("Neema John Mwakyusa");
        assertThat(r.sex()).isEqualTo("F");
        assertThat(r.centreName()).isEqualTo("AZANIA SECONDARY SCHOOL");
        assertThat(r.division()).isEqualTo("I");
        assertThat(r.points()).isEqualTo(9);
        assertThat(r.subjects()).extracting(NectaClient.SubjectGrade::name, NectaClient.SubjectGrade::grade)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("BASIC MATHEMATICS", "B"), org.assertj.core.groups.Tuple.tuple("ENGLISH LANGUAGE", "A"));
    }

    @Test
    void thePremNumberIsTakenWhereverNectaPutsIt() {
        assertThat(client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023).orElseThrow().premNumber()).isEqualTo("20150123456");
        response.set(FOUND.replace("\"prem_number\":\"20150123456\"", "\"x\":1").replace("{\"status\"", "{\"premNumber\":\"20190312\",\"status\""));
        assertThat(client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023).orElseThrow().premNumber()).isEqualTo("20190312");
        response.set(FOUND.replace("\"prem_number\":\"20150123456\"", "\"x\":1"));
        assertThat(client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023).orElseThrow().premNumber()).isNull();
    }

    @Test
    void acseeUsesExamIdTwo() {
        client().fetchResults(NectaClient.ExamType.ACSEE, "S0101/0001", 2025);
        assertThat(request.get().get("exam_id").asString()).isEqualTo("2");
    }

    @Test
    void anUnknownCandidateIsEmpty() {
        response.set("{\"status\":{\"code\":0,\"message\":\"Candidate not found\"}}");
        assertThat(client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0000", 2023)).isEmpty();
    }

    @Test
    void anUnreachableServiceIsReportedAsUnavailable() {
        server.stop(0);
        assertThatThrownBy(() -> client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023))
                .isInstanceOf(NectaUnavailableException.class);
    }

    @Test
    void theApiKeyMustBeConfigured() {
        assertThatThrownBy(() -> new LiveNectaClient(baseUrl, "/api/results/individual", " ", 2, 5))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("NECTA_API_KEY");
    }

    @Test
    void aMomentaryNotFoundIsAskedAgainAndTheCandidateIsFound() {
        notFoundFirst.set(2);
        NectaClient.NectaResult r = client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023).orElseThrow();
        assertThat(r.firstName()).isEqualTo("Neema");
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void aCandidateFoundOnceIsNotAskedForAgain() {
        LiveNectaClient c = client();
        c.fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023).orElseThrow();
        notFoundFirst.set(5); // NECTA would now say "not found": the account step still gets the candidate the lookup found
        assertThat(c.fetchResults(NectaClient.ExamType.CSEE, "s0101/0001", 2023)).isPresent();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void aCandidateNectaNeverFindsIsNotFoundAfterThreeAttempts() {
        response.set("{\"status\":{\"code\":0,\"message\":\"Candidate not found\"}}");
        assertThat(client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0000", 2023)).isEmpty();
        assertThat(calls.get()).isEqualTo(LiveNectaClient.ATTEMPTS);
    }

    /** NECTA's answer for a Grade IIIA candidate (b120), as it came in Postman: division a word, points a decimal, the college the centre. */
    static final String GATCE = """
            {"particulars":{"index_number":"E0545-0045","first_name":"MARIA","middle_name":"F","last_name":"MZELELA","sex":"F","prem_number":null,
             "center_number":"E0545","center_name":"MTWARA TECHNICAL TEACHERS' COLLEGE","exam_id":10},
             "results":{"division":"Credit","points":3.8},
             "subjects":[{"subject_code":"610","subject_name":"UALIMU","grade":"C"},{"subject_code":"612","subject_name":"URAIA","grade":"A"}],
             "status":{"code":1,"message":"Ok"}}""";

    @Test
    void aTeacherCertificateIsAskedWithItsExamIdAndKeepsItsDivisionAndDecimalPoints() {
        response.set(GATCE);
        NectaClient.NectaResult r = client().fetchResults(NectaClient.ExamType.GATCE, "E0545/0045", 2020).orElseThrow();
        assertThat(request.get().get("exam_id").asString()).isEqualTo("10");
        assertThat(request.get().get("index_number").asString()).isEqualTo("E0545-0045");
        assertThat(r.division()).isEqualTo("Credit");
        assertThat(r.exactPoints()).isEqualByComparingTo("3.8");
        assertThat(r.points()).isEqualTo(4);
        assertThat(r.centreName()).isEqualTo("MTWARA TECHNICAL TEACHERS' COLLEGE");
        assertThat(r.candidateName()).isEqualTo("Maria F Mzelela");
        assertThat(r.premNumber()).isNull();
        assertThat(r.subjects()).hasSize(2);
        // the other teacher examinations, by NECTA's ids
        java.util.Map<NectaClient.ExamType, String> ids = java.util.Map.of(NectaClient.ExamType.GATSCEE, "12", NectaClient.ExamType.DSEE, "14", NectaClient.ExamType.DTE, "17");
        ids.forEach((exam, id) -> {
            client().fetchResults(exam, "E0545/0045", 2020);
            assertThat(request.get().get("exam_id").asString()).as(exam.name()).isEqualTo(id);
        });
    }

    @Test
    void theDocumentedNestedDivisionIsReadToo() {
        response.set(FOUND.replaceFirst("\"results\":\\{[^}]*\\}", "\"results\":{\"division\":{\"division\":\"II\",\"point\":\"18\"}}"));
        NectaClient.NectaResult r = client().fetchResults(NectaClient.ExamType.CSEE, "S0101/0001", 2023).orElseThrow();
        assertThat(r.division()).isEqualTo("II");
        assertThat(r.points()).isEqualTo(18);
    }

    @Test
    void manyCandidatesAreAskedSeveralAtATimeAndTheAnswersAreReady() {
        LiveNectaClient c = client();
        java.util.List<NectaClient.Ask> asks = new java.util.ArrayList<>();
        for (int i = 1; i <= 12; i++) asks.add(new NectaClient.Ask(NectaClient.ExamType.CSEE, String.format("S0101/%04d", i), 2023));
        c.prefetch(asks);
        assertThat(calls.get()).isEqualTo(12);
        for (NectaClient.Ask a : asks) assertThat(c.fetchResults(a.exam(), a.indexNumber(), a.year())).isPresent();
        assertThat(calls.get()).isEqualTo(12);    // nothing asked again
    }

    @Test
    void aCandidateNectaDoesNotHaveIsNotAskedForAgainStraightAway() {
        response.set("{\"status\":{\"code\":0,\"message\":\"Candidate not found\"}}");
        LiveNectaClient c = client();
        assertThat(c.fetchResults(NectaClient.ExamType.GATCE, "E0545/0000", 2020)).isEmpty();
        int asked = calls.get();
        assertThat(c.fetchResults(NectaClient.ExamType.GATCE, "E0545/0000", 2020)).isEmpty();
        assertThat(calls.get()).isEqualTo(asked);
    }
}
