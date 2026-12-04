package tz.co.msingi.cims.integration.nactvet;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** b177: results go to NACTVET's exams service with the college's own NACTVET key; the server's key is only the fallback. */
class LiveNactvetExamsClientTest {

    HttpServer server;
    final List<String> seen = new ArrayList<>();

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private LiveNactvetExamsClient client(String serverKey, String answer) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(ex.getRequestMethod() + " " + ex.getRequestURI() + " auth=" + ex.getRequestHeaders().getFirst("Authorization") + " " + body);
            byte[] b = (ex.getRequestURI().getPath().contains("/candidates/")
                    ? "{\"code\":200,\"params\":[{\"registration_number\":\"ns0001/0001/2025\"}]}" : answer).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        return new LiveNactvetExamsClient("http://127.0.0.1:" + server.getAddress().getPort(), "/nacteapi/index.php/api", "", serverKey, "");
    }

    static final List<NactvetExamsClient.Student> ONE = List.of(new NactvetExamsClient.Student("NS0001/0001/2025",
            List.of(new NactvetExamsClient.Mark("ICT 04101", new BigDecimal("32.50"), new BigDecimal("41")))));

    @Test
    void theCollegesOwnKeyIsUsedForTheUploadAndTheCandidates() throws Exception {
        var c = client("server-shared-key", "{\"code\":200,\"message\":\"Results uploaded successfully\"}");
        var h = new NactvetExamsClient.Heading("4501", "4", "ONE", 2026, "SEPT", "0.75", "Examinations Officer", " college-key-9876 ");
        var a = c.upload(NactvetExamsClient.Upload.SEMESTER, h, ONE);
        assertThat(a.accepted()).isTrue();
        assertThat(a.message()).isEqualTo("Results uploaded successfully");
        assertThat(seen.get(0)).startsWith("POST /nacteapi/index.php/api/examsnta auth=college-key-9876 ")
                .contains("\"authorization\":\"college-key-9876\"", "\"programme_id\":\"4501\"", "\"reg_number\":\"NS0001/0001/2025\"",
                        "\"CA\":\"32.5\"", "\"SE\":\"41\"")
                .doesNotContain("server-shared-key");
        assertThat(c.candidates("4501", 2026, "ONE", "4", "SEPT", "college-key-9876")).hasValueSatisfying(s -> assertThat(s).containsExactly("NS0001/0001/2025"));
        assertThat(seen.get(1)).startsWith("GET /nacteapi/index.php/api/candidates/college-key-9876/4501-2026-ONE-4-SEPT");
        assertThat(h.toString()).doesNotContain("college-key");
    }

    @Test
    void withoutTheCollegesKeyTheServersIsUsedAndWithNeitherNactvetIsNotAsked() throws Exception {
        var c = client("server-shared-key", "{\"code\":200,\"message\":\"ok\"}");
        c.upload(NactvetExamsClient.Upload.SUPPLEMENTARY, new NactvetExamsClient.Heading("4501", "4", "ONE", 2026, "SEPT", "0.75", "x"), ONE);
        assertThat(seen.get(0)).startsWith("POST /nacteapi/index.php/api/addsupp auth=server-shared-key").doesNotContain("\"CA\"");
        stop();
        seen.clear();
        var none = client("", "{}");
        assertThatThrownBy(() -> none.upload(NactvetExamsClient.Upload.SEMESTER, new NactvetExamsClient.Heading("4501", "4", "ONE", 2026, "SEPT", "0.75", "x"), ONE))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("NACTVET upload key");
        assertThat(none.candidates("4501", 2026, "ONE", "4", "SEPT", null)).isEmpty();
        assertThat(seen).isEmpty();
    }

    @Test
    void aRefusalIsNactvetsAnswer() throws Exception {
        var c = client("k", "{\"code\":422,\"message\":\"Student NS0001/0001/2025 is not a candidate\"}");
        var a = c.upload(NactvetExamsClient.Upload.SEMESTER, new NactvetExamsClient.Heading("4501", "4", "ONE", 2026, "SEPT", "0.75", "x", "own-key-1"), ONE);
        assertThat(a.accepted()).isFalse();
        assertThat(a.code()).isEqualTo(422);
        assertThat(a.message()).contains("not a candidate");
    }
}
