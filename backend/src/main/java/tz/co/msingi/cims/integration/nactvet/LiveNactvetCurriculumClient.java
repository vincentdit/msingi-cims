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
import java.util.TreeSet;

/**
 * NACTVET's curriculum details: a JSON POST to {@code /nacteapi/index.php/api-out-service/curriculum-details} with the authorization
 * token, API code, programme id, academic year, level (NTA5), semester (ONE/TWO) and intake (SEPT/MARCH). The answer carries
 * {@code curriculum_code}, {@code programme_name} and the modules under {@code params}. Uses the NACTE credentials of the awards
 * service and connects to a NACTVET address that answers, like the catalogue.
 *
 * Active when {@code cims.nactvet.curriculum.mode=live}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.curriculum", name = "mode", havingValue = "live")
public class LiveNactvetCurriculumClient implements NactvetCurriculumClient {

    private static final int MAX_ATTEMPTS = 2;

    private final RestClient http;
    private final String path;
    private final String authorization;
    private final String apiCode;

    public LiveNactvetCurriculumClient(@Value("${cims.nactvet.awards.base-url:https://www.nacte.go.tz}") String baseUrl,
                                       @Value("${cims.nactvet.curriculum.path:/nacteapi/index.php/api-out-service/curriculum-details}") String path,
                                       @Value("${cims.nactvet.awards.authorization:}") String authorization,
                                       @Value("${cims.nactvet.awards.api-code:}") String apiCode,
                                       @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp) {
        if (authorization == null || authorization.isBlank() || apiCode == null || apiCode.isBlank()) {
            throw new IllegalStateException("cims.nactvet.curriculum.mode=live needs NACTE_AUTHORIZATION and NACTE_API_CODE");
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
        this.path = path;
        this.authorization = authorization;
        this.apiCode = apiCode;
        log.info("NACTVET curriculum: live at {}{}", baseUrl, path);
    }

    @Override
    public Semester fetch(String programmeId, String academicYear, String level, String semester, String intake) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorization", authorization);
        body.put("api_code", apiCode);
        body.put("programme_id", programmeId);
        body.put("academic_year", academicYear);
        body.put("level", level);
        body.put("semester", semester);
        body.put("intake", intake);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                JsonNode root = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                        .body(body).retrieve().body(JsonNode.class);
                if (root == null) throw new NactvetUnavailableException("NACTVET gave an empty answer", null);
                return parse(root);
            } catch (NactvetUnavailableException e) {
                throw e;
            } catch (org.springframework.web.client.HttpStatusCodeException e) {
                // b191: NACTVET answers 404 {"code":404,"message":"No data found"} when it has no curriculum for the year, level and semester:
                // an answer, not an outage
                String said = said(e.getResponseBodyAsString());
                int status = e.getStatusCode().value();
                if (status == 404) {
                    return new Semester(null, null, List.of(), "NACTVET has no curriculum for " + level + " semester " + semester + " in " + academicYear
                            + " (" + intake + " intake)" + (said == null ? "" : ": " + said));
                }
                if (status == 401 || status == 403) {
                    throw new NactvetUnavailableException("NACTVET refused the curriculum request (" + (said == null ? "HTTP " + status : said)
                            + "). Check NACTE_AUTHORIZATION and NACTE_API_CODE.", e);
                }
                last = e;
                log.warn("NACTVET curriculum {} {} {} attempt {}/{} answered HTTP {}: {}", level, semester, intake, attempt, MAX_ATTEMPTS, status, said);
                if (status < 500) {
                    throw new NactvetUnavailableException("NACTVET answered the curriculum request with HTTP " + status + (said == null ? "" : ": " + said), e);
                }
            } catch (RuntimeException e) {
                last = e;
                log.warn("NACTVET curriculum {} {} {} attempt {}/{} failed: {}", level, semester, intake, attempt, MAX_ATTEMPTS, e.getMessage());
            }
        }
        throw new NactvetUnavailableException("NACTVET did not answer the curriculum request" + (last == null || last.getMessage() == null ? "" : " ("
                + last.getMessage().replaceAll("\\s+", " ").substring(0, Math.min(120, last.getMessage().replaceAll("\\s+", " ").length())) + ")")
                + ". Try again later.", last);
    }

    /** The message in NACTVET's answer, e.g. "No data found" from {"code":404,"message":"No data found"}. */
    static String said(String body) {
        if (body == null || body.isBlank()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"message\"\\s*:\\s*\"([^\"]{1,200})\"").matcher(body);
        if (m.find()) return m.group(1);
        String t = body.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? null : t.substring(0, Math.min(120, t.length()));
    }

    static Semester parse(JsonNode root) {
        int code = root.get("code") == null ? 200 : root.get("code").asInt(200);
        String message = text(root, "message", "msg", "error");
        if (code == 401 || code == 403 || (message != null && message.toLowerCase(Locale.ROOT).contains("forbidden"))) {
            throw new NactvetUnavailableException("NACTVET refused the curriculum request (" + (message == null ? code : message)
                    + "). Check NACTE_AUTHORIZATION and NACTE_API_CODE.", null);
        }
        JsonNode rows = root.get("params");
        if (rows == null || !rows.isArray()) rows = root.get("data");
        if (rows == null || !rows.isArray()) rows = root.get("modules");
        List<ModuleRow> modules = new ArrayList<>();
        if (rows != null && rows.isArray()) {
            for (JsonNode r : rows) {
                String mcode = text(r, "module_code", "modulecode", "code");
                if (mcode == null) continue;
                TreeSet<String> fields = new TreeSet<>();
                r.properties().forEach(e -> fields.add(e.getKey()));
                String type = text(r, "module_type", "type", "category", "module_category", "status", "nature");
                modules.add(new ModuleRow(mcode.trim(), text(r, "module_name", "module_title", "modulename", "title", "name", "module"),
                        number(r, "credits", "credit", "module_credits", "module_credit", "credit_value", "credit_points", "credit_hours"),
                        elective(type), String.join(",", fields), assessment(r),
                        type != null && type.toLowerCase(Locale.ROOT).contains("fundamental")));
            }
        }
        String curriculum = text(root, "curriculum_code", "curriculumcode");
        if (curriculum == null && !modules.isEmpty() && rows.get(0) != null) curriculum = text(rows.get(0), "curriculum_code");
        return new Semester(curriculum, text(root, "programme_name", "programme"), modules, code == 200 ? null : message);
    }

    /**
     * NACTVET gives weight_CA and weight_SE as fractions (0.4, 0.6), min_pass_CA and min_pass_SE as marks out of 100 (20, 30), and WR and
     * PR as fractions of the whole (0.2, 0.4). Kept as marks out of 100; empty when the weights are missing or do not add up to 100.
     */
    static Assessment assessment(JsonNode r) {
        BigDecimal ca = share(number(r, "weight_CA", "weight_ca", "ca_weight")), se = share(number(r, "weight_SE", "weight_se", "se_weight"));
        if (ca == null || se == null || ca.add(se).compareTo(HUNDRED) != 0) return null;
        BigDecimal caPass = number(r, "min_pass_CA", "min_pass_ca"), sePass = number(r, "min_pass_SE", "min_pass_se");
        if (caPass != null && caPass.compareTo(ca) > 0) caPass = null;
        if (sePass != null && sePass.compareTo(se) > 0) sePass = null;
        BigDecimal wr = share(number(r, "WR", "wr")), pr = share(number(r, "PR", "pr"));
        if (wr == null || pr == null || wr.add(pr).compareTo(se) != 0) {
            wr = null;
            pr = null;
        }
        return new Assessment(ca, se, caPass, sePass, wr, pr);
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 0.4 → 40; 40 stays 40. */
    private static BigDecimal share(BigDecimal v) {
        if (v == null || v.signum() < 0) return null;
        BigDecimal pct = v.compareTo(BigDecimal.ONE) <= 0 ? v.multiply(HUNDRED) : v;
        if (pct.compareTo(HUNDRED) > 0) return null;
        return pct.setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private static Boolean elective(String type) {
        if (type == null) return null;
        String t = type.toLowerCase(Locale.ROOT);
        if (t.contains("elect") || t.contains("option")) return true;
        if (t.contains("core") || t.contains("compuls") || t.contains("fundamental") || t.contains("major")) return false;
        return null;
    }

    private static String text(JsonNode node, String... names) {
        for (String n : names) {
            JsonNode v = node.get(n);
            if (v != null && !v.isNull() && !v.isContainer() && !v.asString().isBlank()) return v.asString().trim();
        }
        return null;
    }

    private static BigDecimal number(JsonNode node, String... names) {
        for (String n : names) {
            JsonNode v = node.get(n);
            if (v == null || v.isNull()) continue;
            try {
                if (v.isNumber()) return v.decimalValue();
                String s = v.asString().trim();
                if (s.matches("\\d+(\\.\\d+)?")) return new BigDecimal(s);
            } catch (RuntimeException ignored) {
                // not a number: try the next name
            }
        }
        return null;
    }
}
