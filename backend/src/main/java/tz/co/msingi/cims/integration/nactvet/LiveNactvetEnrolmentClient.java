package tz.co.msingi.cims.integration.nactvet;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tz.co.msingi.cims.integration.http.ReachableIpRequestFactory;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * An institution's students enrolled at NACTVET: a JSON POST to {@code /nacteapi/index.php/api-out-service/enrollement-by-institution}
 * with authorization, api_code, institution_id, academic_year, intake, page_number and page_size, answered with {code, page_number,
 * page_size, total_records, total_pages, params[]}; each student has registration_number, first_name, second_name, last_name, gender,
 * date_of_birth (written several ways), programme_name, programme_id, institution_id, institution_name, level, academic_year and intake.
 *
 * Active when {@code cims.nactvet.enrolment.mode=live}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.enrolment", name = "mode", havingValue = "live")
public class LiveNactvetEnrolmentClient implements NactvetEnrolmentClient {

    private static final int MAX_ATTEMPTS = 3;

    private final RestClient http;
    private final String path;
    private final String authorization;
    private final String apiCode;

    public LiveNactvetEnrolmentClient(@Value("${cims.nactvet.awards.base-url:https://www.nacte.go.tz}") String baseUrl,
                                      @Value("${cims.nactvet.enrolment.path:/nacteapi/index.php/api-out-service/enrolledall}") String path,
                                      @Value("${cims.nactvet.awards.authorization:}") String authorization,
                                      @Value("${cims.nactvet.awards.api-code:}") String apiCode,
                                      @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp) {
        if (authorization == null || authorization.isBlank() || apiCode == null || apiCode.isBlank()) {
            throw new IllegalStateException("cims.nactvet.enrolment.mode=live needs NACTE_AUTHORIZATION and NACTE_API_CODE");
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
        log.info("NACTVET enrolment: live at {}{}", baseUrl, path);
    }

    @Override
    public Page enrolled(String institutionId, String academicYear, String intake, int pageNumber, int pageSize) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorization", authorization);
        body.put("api_code", apiCode);
        body.put("institution_id", institutionId);
        body.put("page_number", pageNumber);
        body.put("page_size", pageSize);
        body.put("academic_year", academicYear);
        body.put("intake", intake);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                JsonNode root = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                        .body(body).retrieve().body(JsonNode.class);
                if (root == null) throw new NactvetUnavailableException("NACTVET gave an empty answer", null);
                return parse(root, pageNumber);
            } catch (NactvetUnavailableException e) {
                throw e;
            } catch (org.springframework.web.client.HttpStatusCodeException e) {
                // b463: NACTVET answers 404 {"code":404,"message":"No data found"} when it has no students for the year and intake:
                // an answer (an empty list), not an outage, so it is not asked again
                int status = e.getStatusCode().value();
                if (status == 404) return none(pageNumber);
                if (status == 401 || status == 403) {
                    throw new NactvetUnavailableException("NACTVET refused the enrolment request (HTTP " + status + "). Check NACTE_AUTHORIZATION and NACTE_API_CODE.", e);
                }
                last = e;
                log.warn("NACTVET enrolment page {} attempt {}/{} answered HTTP {}", pageNumber, attempt, MAX_ATTEMPTS, status);
            } catch (RuntimeException e) {
                last = e;
                log.warn("NACTVET enrolment page {} attempt {}/{} failed: {}", pageNumber, attempt, MAX_ATTEMPTS, e.getMessage());
            }
        }
        throw new NactvetUnavailableException("NACTVET did not answer page " + pageNumber + " of the enrolment list after " + MAX_ATTEMPTS + " tries ("
                + (last == null ? "no answer" : last.getMessage()) + "). Try again later; if it keeps failing, check that this server can reach www.nacte.go.tz.", last);
    }

    /** b463: NACTVET has no students for the year and intake. */
    static Page none(int asked) {
        return new Page(asked, 1, 0, List.of(), NO_STUDENTS);
    }

    /** b463: shown as it is; the screen words it for the year and intake chosen. */
    public static final String NO_STUDENTS = "NACTVET has no students enrolled for this academic year and intake";

    static Page parse(JsonNode root, int asked) {
        int code = root.get("code") == null ? 200 : root.get("code").asInt(200);
        String message = text(root, "message", "msg", "error");
        if (code == 401 || code == 403 || (message != null && message.toLowerCase(Locale.ROOT).contains("forbidden"))) {
            throw new NactvetUnavailableException("NACTVET refused the enrolment request (" + (message == null ? code : message)
                    + "). Check NACTE_AUTHORIZATION and NACTE_API_CODE.", null);
        }
        List<Enrolled> students = new ArrayList<>();
        JsonNode rows = root.get("params");
        if (rows == null || !rows.isArray()) rows = root.get("data");
        if (rows != null && rows.isArray()) {
            for (JsonNode r : rows) {
                String reg = text(r, "registration_number", "registration_no", "reg_no", "regno", "registrationNumber", "reg_number");
                if (reg == null) continue;
                students.add(new Enrolled(reg.toUpperCase(Locale.ROOT),
                        text(r, "index_number", "index_no", "indexno", "f4indexno", "form_four_index", "username", "user_id"),
                        text(r, "first_name", "firstname"), text(r, "second_name", "middle_name", "middlename"),
                        text(r, "last_name", "surname", "lastname"), text(r, "gender", "sex"), date(text(r, "date_of_birth", "dob", "birth_date")),
                        text(r, "programme_id", "programmeid", "programmeId", "program_id"), text(r, "programme_name", "program_name"),
                        text(r, "level", "programme_level", "nta_level"), text(r, "institution_id", "institutionid", "institution_code"),
                        text(r, "enrollment_status", "student_status", "status"), year(text(r, "academic_year", "academicYear", "year"))));
            }
        }
        int page = root.get("page_number") == null ? asked : root.get("page_number").asInt(asked);
        int pages = root.get("total_pages") == null ? 1 : Math.max(1, root.get("total_pages").asInt(1));
        long total = root.get("total_records") == null ? students.size() : root.get("total_records").asLong(students.size());
        return new Page(page, pages, total, students, code >= 200 && code <= 202 ? null : message);
    }

    /** b286: "2026/2027", "2026-2027" or "2026" as 2026/2027; anything else is kept out. */
    public static String year(String v) {
        if (v == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(\\d{4})\\s*(?:[/-]\\s*(\\d{2,4}))?\\s*$").matcher(v);
        if (!m.matches()) return null;
        int y = Integer.parseInt(m.group(1));
        return y + "/" + (y + 1);
    }

    private static String text(JsonNode node, String... names) {
        for (String n : names) {
            JsonNode v = node.get(n);
            if (v != null && !v.isNull() && !v.isContainer() && !v.asString().isBlank()) return v.asString().trim();
        }
        return null;
    }

    /** As NACTVET writes dates of birth: 2003-03-01, 11-05-1997, 28-February-1996, 28-Feb-1996, 11/05/1997. */
    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu"),
            DateTimeFormatter.ofPattern("d-M-uuuu"), new java.time.format.DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMMM-uuuu")
                    .toFormatter(Locale.ENGLISH), new java.time.format.DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-uuuu")
                    .toFormatter(Locale.ENGLISH));

    static LocalDate date(String s) {
        if (s == null) return null;
        String d = s.trim();
        if (d.matches("\\d{4}-\\d{2}-\\d{2}[T ].*")) d = d.substring(0, 10);
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(d, f);
            } catch (RuntimeException ignored) {
                // next format
            }
        }
        return null;
    }
}
