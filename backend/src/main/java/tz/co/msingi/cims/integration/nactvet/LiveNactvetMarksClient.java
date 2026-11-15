package tz.co.msingi.cims.integration.nactvet;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tz.co.msingi.cims.integration.http.ReachableIpRequestFactory;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * NACTVET's CA components and SE results: JSON POSTs to {@code /nacteapi/index.php/api-out-service/ca-components} and
 * {@code …/se-results} with the authorization token, API code, programme id, academic year, registration number, level, semester and
 * intake. Uses the NACTE credentials of the awards service and connects to a NACTVET address that answers.
 *
 * Active when {@code cims.nactvet.marks.mode=live}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.marks", name = "mode", havingValue = "live")
public class LiveNactvetMarksClient implements NactvetMarksClient {

    private static final int MAX_ATTEMPTS = 2;
    /** Fields of a ca-components row that are not coursework items. */
    private static final Set<String> NOT_ITEMS = Set.of("module_code", "module_name", "ca", "cwa", "see", "status", "se", "module_credit", "credits");

    private final RestClient http;
    private final String caPath;
    private final String sePath;
    private final String authorization;
    private final String apiCode;

    public LiveNactvetMarksClient(@Value("${cims.nactvet.awards.base-url:https://www.nacte.go.tz}") String baseUrl,
                                  @Value("${cims.nactvet.marks.ca-path:/nacteapi/index.php/api-out-service/ca-components}") String caPath,
                                  @Value("${cims.nactvet.marks.se-path:/nacteapi/index.php/api-out-service/se-results}") String sePath,
                                  @Value("${cims.nactvet.awards.authorization:}") String authorization,
                                  @Value("${cims.nactvet.awards.api-code:}") String apiCode,
                                  @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp) {
        if (authorization == null || authorization.isBlank() || apiCode == null || apiCode.isBlank()) {
            throw new IllegalStateException("cims.nactvet.marks.mode=live needs NACTE_AUTHORIZATION and NACTE_API_CODE");
        }
        String host;
        try {
            host = new URI(baseUrl).getHost();
        } catch (Exception e) {
            host = "www.nacte.go.tz";
        }
        ReachableIpRequestFactory factory = new ReachableIpRequestFactory(host, preferIp == null || preferIp.isBlank() ? null : preferIp);
        factory.setConnectTimeout(Duration.ofSeconds(8));
        factory.setReadTimeout(Duration.ofSeconds(40));
        this.http = tz.co.msingi.cims.common.web.Json2Http.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.caPath = caPath;
        this.sePath = sePath;
        this.authorization = authorization;
        this.apiCode = apiCode;
        log.info("NACTVET marks: live at {}{} and {}", baseUrl, caPath, sePath);
    }

    @Override
    public Answer caComponents(String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake) {
        return parseCa(post(caPath, programmeId, academicYear, registrationNumber, level, semester, intake));
    }

    @Override
    public Answer seResults(String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake) {
        return parseSe(post(sePath, programmeId, academicYear, registrationNumber, level, semester, intake));
    }

    private JsonNode post(String path, String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorization", authorization);
        body.put("api_code", apiCode);
        body.put("programme_id", programmeId);
        body.put("academic_year", academicYear);
        body.put("registration_number", registrationNumber);
        body.put("level", level);
        body.put("semester", semester);
        body.put("intake", intake);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                JsonNode root = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                        .body(body).retrieve().body(JsonNode.class);
                if (root == null) throw new NactvetUnavailableException("NACTVET gave an empty answer", null);
                refused(root);
                return root;
            } catch (NactvetUnavailableException e) {
                throw e;
            } catch (org.springframework.web.client.RestClientResponseException e) {
                // NACTVET answers "no records" with HTTP 404 (and other refusals) and a JSON body: read it as an answer (b113)
                JsonNode answer = null;
                try {
                    answer = new tools.jackson.databind.ObjectMapper().readTree(e.getResponseBodyAsString());
                } catch (RuntimeException ignored) {
                    // not JSON
                }
                if (answer != null && answer.isObject()) {
                    refused(answer);
                    return answer;
                }
                if (e.getStatusCode().value() == 404) return tools.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("code", 404)
                        .put("message", "No records found");
                last = e;
                log.warn("NACTVET marks {} {} attempt {}/{} failed: HTTP {}", path.substring(path.lastIndexOf('/') + 1), level, attempt, MAX_ATTEMPTS,
                        e.getStatusCode().value());
            } catch (RuntimeException e) {
                last = e;
                log.warn("NACTVET marks {} {} attempt {}/{} failed: {}", path.substring(path.lastIndexOf('/') + 1), level, attempt, MAX_ATTEMPTS, e.getMessage());
            }
        }
        throw new NactvetUnavailableException("NACTVET did not answer the marks request (" + (last == null ? "no answer" : last.getMessage())
                + "). Check that this server can reach www.nacte.go.tz", last);
    }

    private static void refused(JsonNode root) {
        int code = root.get("code") == null ? 200 : root.get("code").asInt(200);
        String message = text(root, "message", "msg", "error");
        if (code == 401 || code == 403 || (message != null && message.toLowerCase(Locale.ROOT).contains("forbidden"))) {
            throw new NactvetUnavailableException("NACTVET refused the marks request (" + (message == null ? code : message)
                    + "). Check NACTE_AUTHORIZATION and NACTE_API_CODE.", null);
        }
    }

    static Answer parseCa(JsonNode root) {
        refused(root);
        List<Row> rows = new ArrayList<>();
        for (JsonNode r : rows(root)) {
            String code = text(r, "module_code", "modulecode", "code");
            if (code == null) continue;
            Map<String, BigDecimal> items = new LinkedHashMap<>();
            r.properties().forEach(e -> {
                if (NOT_ITEMS.contains(e.getKey().toLowerCase(Locale.ROOT))) return;
                BigDecimal v = number(e.getValue());
                if (v != null && v.signum() != 0) items.put(e.getKey(), v);
            });
            rows.add(new Row(code.trim().toUpperCase(Locale.ROOT), text(r, "module_name", "module_title"), number(r.get("CA")), items,
                    number(r.get("CWA")), null, null, null, text(r, "status")));
        }
        return answer(root, rows);
    }

    static Answer parseSe(JsonNode root) {
        refused(root);
        List<Row> rows = new ArrayList<>();
        for (JsonNode r : rows(root)) {
            String code = text(r, "module_code", "modulecode", "code");
            if (code == null) continue;
            rows.add(new Row(code.trim().toUpperCase(Locale.ROOT), text(r, "module_name", "module_title"), number(r.get("CA")), Map.of(), null,
                    number(r.get("WR")), number(r.get("PR")), number(r.get("SE")), text(r, "status")));
        }
        return answer(root, rows);
    }

    private static Iterable<JsonNode> rows(JsonNode root) {
        JsonNode rows = root.get("params");
        if (rows == null || !rows.isArray()) rows = root.get("data");
        if (rows == null || !rows.isArray()) return List.of();
        List<JsonNode> list = new ArrayList<>();
        rows.forEach(list::add);
        return list;
    }

    private static Answer answer(JsonNode root, List<Row> rows) {
        int code = root.get("code") == null ? 200 : root.get("code").asInt(200);
        return new Answer(text(root, "reg_number", "registration_number"), text(root, "exam_number"), rows,
                code == 200 ? null : text(root, "message", "msg", "error"));
    }

    private static String text(JsonNode node, String... names) {
        for (String n : names) {
            JsonNode v = node.get(n);
            if (v != null && !v.isNull() && !v.isContainer() && !v.asString().isBlank()) return v.asString().trim();
        }
        return null;
    }

    /** A number, or empty for "", null or text. */
    private static BigDecimal number(JsonNode v) {
        if (v == null || v.isNull()) return null;
        try {
            if (v.isNumber()) return v.decimalValue();
            String s = v.asString().trim();
            if (s.matches("-?\\d+(\\.\\d+)?")) return new BigDecimal(s);
        } catch (RuntimeException ignored) {
            // not a number
        }
        return null;
    }
}
