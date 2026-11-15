package tz.co.msingi.cims.integration.nactvet;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** b113: NACTVET's "no records" (HTTP 404 with a JSON body) is an answer with no modules, not NACTVET being out of reach. */
class LiveNactvetMarksClientTest {

    HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private LiveNactvetMarksClient client(int status, String body) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
            if (b.length > 0) ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        return new LiveNactvetMarksClient("http://127.0.0.1:" + server.getAddress().getPort(), "/ca", "/se", "token", "code", "");
    }

    @Test
    void noRecordsIsAnEmptyAnswer() throws Exception {
        NactvetMarksClient.Answer a = client(404, "{\"code\":404,\"message\":\"No records found\"}").caComponents("p", "2024/2025", "NS1", "NTA4", "ONE", "SEPT");
        assertThat(a.rows()).isEmpty();
        assertThat(a.message()).contains("No records");
        stop();
        assertThat(client(404, "").seResults("p", "2024/2025", "NS1", "NTA4", "ONE", "SEPT").rows()).isEmpty();
    }

    @Test
    void aRefusalStillSaysSo() throws Exception {
        assertThatThrownBy(() -> client(403, "{\"code\":403,\"message\":\"Forbidden\"}").caComponents("p", "2024/2025", "NS1", "NTA4", "ONE", "SEPT"))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("NACTE_AUTHORIZATION");
        stop();
        assertThatThrownBy(() -> client(500, "<html>error</html>").caComponents("p", "2024/2025", "NS1", "NTA4", "ONE", "SEPT"))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("500");
    }
}
