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
                "auth-key", "api-code", "", null);
        var p = new NactvetStudentClient.Particulars("SV123", "2005-02-15", "None", "F", "a@b.tz", "0712345678", "Tanzanian",
                "Kin Name", "Tabora", "", "0755000000", "Mother", "Tabora", "P.O. Box 1, Tabora", "Tabora", "Uyui");
        var a = c.updateBiodata(List.of(new NactvetStudentClient.BiodataBatch("PRG1", "2026", "SEPT", List.of(p), " musomautaliitabora@yahoo.com ")));
        assertThat(a.ok()).isTrue();
        assertThat(seen.get(0)).startsWith("/bio ");
        JsonNode body = new ObjectMapper().readTree(seen.get(0).substring(5));
        assertThat(body.isArray()).isTrue();
        JsonNode batch = body.get(0);
        assertThat(batch.get("heading").get("authorization").asString()).isEqualTo("auth-key");
        assertThat(batch.get("heading").get("programme_id").asString()).isEqualTo("PRG1");
        assertThat(batch.get("heading").get("application_year").asString()).isEqualTo("2026");
        assertThat(batch.get("heading").get("intake").asString()).isEqualTo("SEPT");
        assertThat(batch.get("heading").get("upload_user").asString()).isEqualTo("musomautaliitabora");   // b256: without the e-mail domain
        // b255: the particulars as NACTVET's own working request names them, in that order
        JsonNode pt = batch.get("students").get(0).get("particulars");
        List<String> names = new java.util.ArrayList<>();
        pt.propertyNames().forEach(names::add);
        assertThat(names).containsExactly("student_verification_id", "DOB", "gender", "impairement", "email_address", "mobile_number", "address",
                "region", "district", "nationality", "next_kin_name", "next_kin_address", "next_kin_email_address", "next_kin_phone", "next_kin_region",
                "next_kin_relation");
        assertThat(pt.get("district").asString()).isEqualTo("Uyui");
        assertThat(pt.get("next_kin_relation").asString()).isEqualTo("Mother");
        assertThat(batch.has("programme_id")).isFalse();
        // b240: with no college key at hand, the server's key; with one, the college's own key for particulars and registration
        var keys = org.mockito.Mockito.mock(tz.co.msingi.cims.admission.verification.NactvetUploadKeyService.class);
        org.mockito.Mockito.when(keys.current()).thenReturn(" college-key-77 ");
        var provider = org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(keys);
        @SuppressWarnings("unchecked")
        var c2 = new LiveNactvetStudentClient("http://127.0.0.1:" + server.getAddress().getPort(), "/reg", "/bio", "/status", "/next", "/results",
                "auth-key", "api-code", "", provider);
        c2.updateBiodata(List.of(new NactvetStudentClient.BiodataBatch("PRG1", "2026", "SEPTEMBER", List.of(p))));
        c2.register("college.account@yahoo.com", List.of(new NactvetStudentClient.Registration("SV123", "PRG1", "SEPT", "2026")));
        assertThat(seen.get(1)).contains("\"authorization\":\"college-key-77\"").doesNotContain("auth-key");
        assertThat(seen.get(2)).startsWith("/reg ").contains("\"authorization\":\"college-key-77\"", "\"upload_user\":\"college.account\"", "\"year\":\"2026\"");   // b257: the user name and year as updatebiodata takes them
        // b263: status changes and the next level go with the server's key and the user name without the e-mail domain
        c2.changeStatus("NS7170/0008/2024", 1, "college.account@yahoo.com", " 4fb22f8a1e33 ");
        c2.nextLevel("NS7170/0008/2024", "college.account@yahoo.com", "4fb22f8a1e33");
        assertThat(seen.get(3)).startsWith("/status ").contains("\"authorization\":\"auth-key\"", "\"user_account\":\"college.account\"", "\"enrollment_status\":1", "\"institution_id\":\"4fb22f8a1e33\"")
                .doesNotContain("college-key-77", "@yahoo");
        assertThat(seen.get(4)).startsWith("/next ").contains("\"authorization\":\"auth-key\"", "\"user_account\":\"college.account\"", "\"institution_id\":\"4fb22f8a1e33\"").doesNotContain("college-key-77", "@yahoo");
        // b265: with the college's own services key and api_code, as NACTVET's sample: those, and no institution_id
        org.mockito.Mockito.when(keys.current(tz.co.msingi.cims.admission.verification.NactvetUploadKeyService.Purpose.SERVICE)).thenReturn(" svc-key-12345 ");
        org.mockito.Mockito.when(keys.current(tz.co.msingi.cims.admission.verification.NactvetUploadKeyService.Purpose.APICODE)).thenReturn("CODE7931");
        c2.changeStatus("NS4116/0180/2024", 4, "emkenda", "4fb22f8a1e33");
        c2.nextLevel("NS4116/0180/2024", "emkenda", "4fb22f8a1e33");
        assertThat(seen.get(5)).startsWith("/status ").contains("\"authorization\":\"svc-key-12345\"", "\"api_code\":\"CODE7931\"",
                "\"registration_number\":\"NS4116/0180/2024\"", "\"enrollment_status\":4", "\"user_account\":\"emkenda\"").doesNotContain("institution_id", "auth-key", "api-code");
        assertThat(seen.get(6)).startsWith("/next ").contains("\"authorization\":\"svc-key-12345\"", "\"api_code\":\"CODE7931\"").doesNotContain("institution_id");
        assertThat(batch.get("students").get(0).get("particulars").get("student_verification_id").asString()).isEqualTo("SV123");
    }

    @Test
    void anErrorPageFromNactvetIsKeptInTheAnswer() throws Exception {
        // b249: NACTVET answered HTTP 500 with no JSON: what its page says is shown, not just the status
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            byte[] b = "<html><head><style>p{}</style></head><body><h1>A PHP Error was encountered</h1><p>Message: Undefined index: Impairment</p></body></html>"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html");
            ex.sendResponseHeaders(500, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        var c = new LiveNactvetStudentClient("http://127.0.0.1:" + server.getAddress().getPort(), "/reg", "/bio", "/status", "/next", "/results",
                "auth-key", "api-code", "", null);
        var p = new NactvetStudentClient.Particulars("SV123", "2005-02-15", "None", "F", "a@b.tz", "0712345678", "Tanzanian",
                "Kin Name", "Tabora", "", "0755000000", "Mother", "Tabora");
        try {
            c.updateBiodata(List.of(new NactvetStudentClient.BiodataBatch("PRG1", "2026", "September", List.of(p))));
            org.assertj.core.api.Assertions.fail("expected a refusal");
        } catch (NactvetUnavailableException e) {
            assertThat(e.getMessage()).contains("HTTP 500", "A PHP Error was encountered", "Undefined index: Impairment").doesNotContain("<", "p{}");
        }
    }

    @Test
    void theOtherLayoutsSendCleanValues() throws Exception {
        // b250: without the particulars wrapper, or without the outer list; gender F/M, nationality Tanzanian, empty text rather than null
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            seen.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = "{\"code\":200,\"message\":\"Updated\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        var c = new LiveNactvetStudentClient("http://127.0.0.1:" + server.getAddress().getPort(), "/reg", "/bio", "/status", "/next", "/results",
                "auth-key", "api-code", "", null);
        var p = new NactvetStudentClient.Particulars("S0824/0044/2025", "2005-02-20", "None", "Female", "a@b.tz", "0712345678", "TANZANIA",
                "Kin Name", "Tabora", null, "0755000000", "Father", "Tabora");
        var batch = List.of(new NactvetStudentClient.BiodataBatch("PRG1", "2026", "September", List.of(p)));
        assertThat(c.updateBiodata(batch, NactvetStudentClient.BiodataFormat.ARRAY_FLAT).ok()).isTrue();
        assertThat(c.updateBiodata(batch, NactvetStudentClient.BiodataFormat.OBJECT_WRAPPED).ok()).isTrue();
        assertThat(c.updateBiodata(batch, null).ok()).isTrue();
        ObjectMapper m = new ObjectMapper();
        JsonNode flat = m.readTree(seen.get(0));
        assertThat(flat.isArray()).isTrue();
        JsonNode st = flat.get(0).get("students").get(0);
        assertThat(st.has("particulars")).isFalse();
        assertThat(st.get("gender").asString()).isEqualTo("F");
        assertThat(st.get("nationality").asString()).isEqualTo("Tanzanian");
        assertThat(st.get("next_kin_email_address").isString()).isTrue();
        assertThat(st.get("next_kin_email_address").asString()).isEmpty();
        assertThat(st.get("district").asString()).isEmpty();
        JsonNode object = m.readTree(seen.get(1));
        assertThat(object.isObject()).isTrue();
        assertThat(object.get("heading").get("programme_id").asString()).isEqualTo("PRG1");
        assertThat(object.get("students").get(0).get("particulars").get("gender").asString()).isEqualTo("F");
        JsonNode original = m.readTree(seen.get(2));   // b255: the default layout is NACTVET's own, with the values cleaned too
        assertThat(original.get(0).get("students").get(0).get("particulars").get("gender").asString()).isEqualTo("F");
    }
}
