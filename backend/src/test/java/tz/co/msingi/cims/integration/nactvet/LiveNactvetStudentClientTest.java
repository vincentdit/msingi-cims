package tz.co.msingi.cims.integration.nactvet;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** b239: NACTVET's updatebiodata takes the programme, year and intake in a heading, as its upload and exams services do. */
class LiveNactvetStudentClientTest {

    HttpServer server;
    final List<String> seen = new ArrayList<>();

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void particularsGoWithAHeading() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            seen.add(ex.getRequestURI().getPath() + " " + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = "{\"code\":200,\"message\":\"Updated\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        var c = new LiveNactvetStudentClient("http://127.0.0.1:" + server.getAddress().getPort(), "/reg", "/bio", "/status", "/next", "/results",
                "auth-key", "api-code", "");
        var p = new NactvetStudentClient.Particulars("SV123", "2005-02-15", "None", "F", "a@b.tz", "0712345678", "Tanzanian",
                "Kin Name", "Tabora", "", "0755000000", "Mother", "Tabora");
        var a = c.updateBiodata(List.of(new NactvetStudentClient.BiodataBatch("PRG1", "2026", "SEPTEMBER", List.of(p))));
        assertThat(a.ok()).isTrue();
        assertThat(seen.get(0)).startsWith("/bio ");
        JsonNode body = new ObjectMapper().readTree(seen.get(0).substring(5));
        assertThat(body.isArray()).isTrue();
        JsonNode batch = body.get(0);
        assertThat(batch.get("heading").get("authorization").asString()).isEqualTo("auth-key");
        assertThat(batch.get("heading").get("programme_id").asString()).isEqualTo("PRG1");
        assertThat(batch.get("heading").get("application_year").asString()).isEqualTo("2026");
        assertThat(batch.get("heading").get("intake").asString()).isEqualTo("SEPTEMBER");
        assertThat(batch.has("programme_id")).isFalse();
        assertThat(batch.get("students").get(0).get("particulars").get("student_verification_id").asString()).isEqualTo("SV123");
    }
}
