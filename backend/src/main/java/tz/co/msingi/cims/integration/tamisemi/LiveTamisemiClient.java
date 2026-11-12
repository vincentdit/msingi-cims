package tz.co.msingi.cims.integration.tamisemi;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tz.co.msingi.cims.integration.http.ReachableIpRequestFactory;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * TAMISEMI's selected students through NACTVET, as NOAS reads them: a JSON POST to {@code /nacteapi/index.php/api-tamisemi-service/received}
 * with authorization, api_code, page_number, page_size and year, answered with {code, page_number, page_size, total_records, total_pages,
 * params[]}; each student has username (the index number), fullname, application_year, programme_name, programme_id, institution_name,
 * institution_id, sex, date_of_birth, phone_number, email, address, district, region and next of kin. The NACTE credentials come from the
 * server's settings, never from CIMS.
 *
 * Active when {@code cims.nactvet.tamisemi.mode=live} (live with the awards service unless CIMS_NACTVET_TAMISEMI_MODE says otherwise).
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.tamisemi", name = "mode", havingValue = "live")
public class LiveTamisemiClient implements TamisemiClient {

    private static final int MAX_ATTEMPTS = 3;

    private final RestClient http;
    private final String path;
    private final String authorization;
    private final String apiCode;

    public LiveTamisemiClient(@Value("${cims.nactvet.awards.base-url:https://www.nacte.go.tz}") String baseUrl,
                              @Value("${cims.nactvet.tamisemi.path:/nacteapi/index.php/api-tamisemi-service/received}") String path,
                              @Value("${cims.nactvet.awards.authorization:}") String authorization,
                              @Value("${cims.nactvet.awards.api-code:}") String apiCode,
                              @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp) {
        if (authorization == null || authorization.isBlank() || apiCode == null || apiCode.isBlank()) {
            throw new IllegalStateException("cims.nactvet.tamisemi.mode=live needs NACTE_AUTHORIZATION and NACTE_API_CODE");
        }
        String host;
        try {
            host = new URI(baseUrl).getHost();
        } catch (Exception e) {
            host = "www.nacte.go.tz";
        }
        ReachableIpRequestFactory factory = new ReachableIpRequestFactory(host, preferIp == null || preferIp.isBlank() ? null : preferIp);
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(90));
        this.http = tz.co.msingi.cims.common.web.Json2Http.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.path = path;
        this.authorization = authorization;
        this.apiCode = apiCode;
        log.info("TAMISEMI selections: live through NACTVET at {}{}", baseUrl, path);
    }

    @Override
    public Page received(int year, int pageNumber, int pageSize) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorization", authorization);
        body.put("api_code", apiCode);
        body.put("page_number", pageNumber);
        body.put("page_size", pageSize);
        body.put("year", year);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                JsonNode root = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                        .body(body).retrieve().body(JsonNode.class);
                if (root == null) throw new NactvetUnavailableException("NACTVET gave an empty answer", null);
                return parse(root, pageNumber);
            } catch (NactvetUnavailableException e) {
                throw e;
            } catch (RuntimeException e) {
                last = e;
                log.warn("TAMISEMI selections page {} attempt {}/{} failed: {}", pageNumber, attempt, MAX_ATTEMPTS, e.getMessage());
            }
        }
        throw new NactvetUnavailableException("NACTVET did not answer page " + pageNumber + " of the TAMISEMI selections after " + MAX_ATTEMPTS + " tries ("
                + (last == null ? "no answer" : last.getMessage()) + "). Try again later; if it keeps failing, check that this server can reach www.nacte.go.tz.", last);
    }

    static Page parse(JsonNode root, int asked) {
        int code = root.get("code") == null ? 200 : root.get("code").asInt(200);
        String message = text(root, "message", "msg", "error");
        if (code == 401 || code == 403 || (message != null && message.toLowerCase(Locale.ROOT).contains("forbidden"))) {
            throw new NactvetUnavailableException("NACTVET refused the TAMISEMI selections request (" + (message == null ? code : message)
                    + "). Check NACTE_AUTHORIZATION and NACTE_API_CODE.", null);
        }
        List<Selected> students = new ArrayList<>();
        JsonNode rows = root.get("params");
        if (rows == null || !rows.isArray()) rows = root.get("data");
        if (rows != null && rows.isArray()) {
            for (JsonNode r : rows) {
                String user = text(r, "username", "index_number", "index_no", "f4indexno");
                if (user == null) continue;
                Integer y = r.get("application_year") != null && r.get("application_year").canConvertToInt() ? r.get("application_year").asInt() : null;
                if (y == null && text(r, "application_year") != null) {
                    try {
                        y = Integer.valueOf(text(r, "application_year"));
                    } catch (NumberFormatException ignored) {
                        // left out
                    }
                }
                students.add(new Selected(user, text(r, "fullname", "full_name", "name"), y, text(r, "programme_name", "program_name"),
                        text(r, "programme_id", "program_id", "programmeId"), text(r, "institution_name"), text(r, "institution_id", "institutionId"),
                        text(r, "sex", "gender"), text(r, "date_of_birth", "dob"), text(r, "phone_number", "phone", "mobile_number"), text(r, "email"),
                        text(r, "address"), text(r, "district"), text(r, "region"), text(r, "next_of_kin_fullname", "next_of_kin_name"),
                        text(r, "next_of_kin_phone_number", "next_of_kin_phone"), text(r, "relationship")));
            }
        }
        int page = root.get("page_number") == null ? asked : root.get("page_number").asInt(asked);
        int pages = root.get("total_pages") == null ? 1 : Math.max(1, root.get("total_pages").asInt(1));
        long total = students.size();
        JsonNode t = root.get("total_records");
        if (t != null && !t.isNull()) {
            try {
                total = Long.parseLong(t.asString().trim());
            } catch (NumberFormatException ignored) {
                // keep the page's count
            }
        }
        return new Page(page, pages, total, students, code >= 200 && code <= 202 ? null : message);
    }

    private static String text(JsonNode node, String... names) {
        for (String n : names) {
            JsonNode v = node.get(n);
            if (v != null && !v.isNull() && !v.isContainer() && !v.asString().isBlank()) return v.asString().trim();
        }
        return null;
    }
}
