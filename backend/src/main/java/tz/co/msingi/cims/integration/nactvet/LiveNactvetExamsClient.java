package tz.co.msingi.cims.integration.nactvet;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tz.co.msingi.cims.integration.http.ReachableIpRequestFactory;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.*;

/**
 * NACTVET's examinations service for NTA programmes (b129), as the 2022 "API - Examination NTA" document gives it: uploads are POSTs
 * to {@code api/examsnta}, {@code addsupp}, {@code addrepeat}, {@code addincomplete} and {@code addabsent} with the institution's key
 * in the heading (and the Authorization header); the candidates list is a GET with the key in the path. The key is the institution's
 * NACTVET authorization ({@code NACTE_AUTHORIZATION}) unless {@code CIMS_NACTVET_EXAMS_KEY} gives another. Off until
 * {@code CIMS_NACTVET_EXAMS_MODE=live}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.exams", name = "mode", havingValue = "live")
public class LiveNactvetExamsClient implements NactvetExamsClient {

    private final RestClient http;
    private final String base;
    private final String key;

    public LiveNactvetExamsClient(@Value("${cims.nactvet.exams.base-url}") String baseUrl,
                                  @Value("${cims.nactvet.exams.path:/nacteapi/index.php/api}") String path,
                                  @Value("${cims.nactvet.exams.key:}") String key,
                                  @Value("${cims.nactvet.awards.authorization:}") String institutionKey,
                                  @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp) {
        if (key == null || key.isBlank()) key = institutionKey;
        // b177: each institution sends with its own NACTVET upload key; the server's key is only the fallback
        String host;
        try {
            host = new URI(baseUrl).getHost();
        } catch (Exception e) {
            host = "www.nacte.go.tz";
        }
        ReachableIpRequestFactory factory = new ReachableIpRequestFactory(host, preferIp == null || preferIp.isBlank() ? null : preferIp);
        factory.setConnectTimeout(Duration.ofSeconds(8));
        factory.setReadTimeout(Duration.ofSeconds(120));
        this.http = tz.co.msingi.cims.common.web.Json2Http.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.base = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        this.key = key;
        log.info("NACTVET exams (NTA results upload): live at {}{}", baseUrl, base);
    }

    @Override
    public Answer upload(Upload kind, Heading h, List<Student> students) {
        String key = keyFor(h.key());
        Map<String, Object> heading = new LinkedHashMap<>();
        heading.put("authorization", key);
        heading.put("programme_id", h.programmeId());
        heading.put("level", h.level());
        heading.put("semester", h.semester());
        heading.put("academic_year", h.academicYear());
        heading.put("intake", h.intake());
        heading.put("attendance", h.attendance());
        heading.put("upload_user", h.uploadUser());
        List<Map<String, Object>> list = new ArrayList<>();
        for (Student s : students) {
            List<Map<String, Object>> results = new ArrayList<>();
            for (Mark m : s.results()) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("module_code", m.moduleCode());
                if (kind.withCa) r.put("CA", plain(m.ca()));
                r.put("SE", plain(m.se()));
                results.add(r);
            }
            list.add(Map.of("particulars", Map.of("reg_number", s.regNumber()), "results", results));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("heading", heading);
        body.put("students", list);
        JsonNode root;
        try {
            root = http.post().uri(base + "/" + kind.path).header("Authorization", key).contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            JsonNode answer = json(e.getResponseBodyAsString());
            int code = answer != null && answer.has("code") ? answer.get("code").asInt(e.getStatusCode().value()) : e.getStatusCode().value();
            String message = answer == null ? e.getStatusText() : message(answer);
            log.warn("NACTVET {} refused: {} {}", kind.path, code, message);
            if (code == 401 || code == 403 || code >= 500) {
                throw new NactvetUnavailableException("NACTVET did not take the " + kind.label.toLowerCase(Locale.ROOT) + " (" + code + " " + message + ")", e);
            }
            return new Answer(false, code, message);
        } catch (RuntimeException e) {
            throw new NactvetUnavailableException("NACTVET's exams service did not answer (" + e.getMessage() + "). Check that this server can reach "
                    + "www.nacte.go.tz", e);
        }
        if (root == null) throw new NactvetUnavailableException("NACTVET gave an empty answer", null);
        int code = root.has("code") ? root.get("code").asInt(200) : 200;
        return new Answer(code >= 200 && code < 300, code, message(root));
    }

    @Override
    public Optional<Set<String>> candidates(String programmeId, int academicYear, String semester, String level, String intake) {
        return candidates(programmeId, academicYear, semester, level, intake, null);
    }

    /** The institution's own key when it has one, else the server's; neither: NACTVET cannot be asked. */
    private String keyFor(String own) {
        if (own != null && !own.isBlank()) return own.trim();
        if (key != null && !key.isBlank()) return key;
        throw new NactvetUnavailableException("This college has no NACTVET key to send results with: the Institution Admin enters it under "
                + "Admissions › NACTVET verification & offers › Submissions (NACTVET upload key).", null);
    }

    @Override
    public Optional<Set<String>> candidates(String programmeId, int academicYear, String semester, String level, String intake, String own) {
        String key;
        try {
            key = keyFor(own);
        } catch (NactvetUnavailableException e) {
            return Optional.empty();
        }
        String params = programmeId + "-" + academicYear + "-" + semester + "-" + level + "-" + intake;
        try {
            JsonNode root = http.get().uri(base + "/candidates/{key}/{params}", key, params).accept(MediaType.APPLICATION_JSON)
                    .retrieve().body(JsonNode.class);
            if (root == null || !root.path("params").isArray()) return Optional.empty();
            Set<String> out = new HashSet<>();
            for (JsonNode p : root.path("params")) {
                String r = p.path("registration_number").asString("");
                if (!r.isBlank()) out.add(r.trim().toUpperCase(Locale.ROOT));
            }
            return Optional.of(out);
        } catch (RuntimeException e) {
            log.warn("NACTVET candidates {} not read: {}", params, e.getMessage());
            return Optional.empty();
        }
    }

    static String plain(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    private static JsonNode json(String s) {
        try {
            return new tools.jackson.databind.ObjectMapper().readTree(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String message(JsonNode root) {
        for (String f : List.of("message", "msg", "success", "error")) {
            JsonNode n = root.get(f);
            if (n != null && !n.isNull() && !n.asString("").isBlank()) return n.asString();
        }
        return root.has("params") ? root.get("params").toString() : "";
    }
}
