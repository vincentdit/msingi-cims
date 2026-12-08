package tz.co.msingi.cims.integration.nactvet;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.integration.http.ReachableIpRequestFactory;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NACTVET's student services in the requests NOAS sends: registerstudent and updatebiodata take arrays (each element carries the
 * authorization), changestatus, nextlevel and resultdetails take one JSON object with authorization and api_code. Uses the NACTE
 * credentials of the awards service. Active when {@code cims.nactvet.students.mode=live}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.students", name = "mode", havingValue = "live")
public class LiveNactvetStudentClient implements NactvetStudentClient {

    private final RestClient http;
    private final ObjectMapper json = new ObjectMapper();
    private final String registerPath, biodataPath, statusPath, nextLevelPath, resultsPath, authorization, apiCode;
    private final org.springframework.beans.factory.ObjectProvider<tz.co.msingi.cims.admission.verification.NactvetUploadKeyService> collegeKeys;

    public LiveNactvetStudentClient(@Value("${cims.nactvet.awards.base-url:https://www.nacte.go.tz}") String baseUrl,
                                    @Value("${cims.nactvet.students.register-path}") String registerPath,
                                    @Value("${cims.nactvet.students.biodata-path}") String biodataPath,
                                    @Value("${cims.nactvet.students.status-path}") String statusPath,
                                    @Value("${cims.nactvet.students.next-level-path}") String nextLevelPath,
                                    @Value("${cims.nactvet.students.results-path}") String resultsPath,
                                    @Value("${cims.nactvet.awards.authorization:}") String authorization,
                                    @Value("${cims.nactvet.awards.api-code:}") String apiCode,
                                    @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp,
                                    org.springframework.beans.factory.ObjectProvider<tz.co.msingi.cims.admission.verification.NactvetUploadKeyService> collegeKeys) {
        this.collegeKeys = collegeKeys;
        if (authorization == null || authorization.isBlank() || apiCode == null || apiCode.isBlank()) {
            throw new IllegalStateException("cims.nactvet.students.mode=live needs NACTE_AUTHORIZATION and NACTE_API_CODE");
        }
        String host;
        try {
            host = new URI(baseUrl).getHost();
        } catch (Exception e) {
            host = "www.nacte.go.tz";
        }
        ReachableIpRequestFactory factory = new ReachableIpRequestFactory(host, preferIp == null || preferIp.isBlank() ? null : preferIp);
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.http = tz.co.msingi.cims.common.web.Json2Http.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.registerPath = registerPath;
        this.biodataPath = biodataPath;
        this.statusPath = statusPath;
        this.nextLevelPath = nextLevelPath;
        this.resultsPath = resultsPath;
        this.authorization = authorization;
        this.apiCode = apiCode;
        log.info("NACTVET student services: live at {}", baseUrl);
    }

    @Override
    public Answer register(String userAccount, List<Registration> students) {
        String key = collegeKey();
        List<Map<String, Object>> body = new ArrayList<>();
        for (Registration r : students) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("authorization", key);
            m.put("student_verification_id", r.verificationId());
            m.put("upload_user", uploadUser(userAccount));   // b257: the user name, as updatebiodata takes it
            m.put("programme_id", r.programmeId());
            m.put("intake", r.intake());
            m.put("year", r.year());
            body.add(m);
        }
        return answer(post(registerPath, body, "registration"));
    }

    @Override
    public Answer updateBiodata(List<BiodataBatch> batches) {
        return updateBiodata(batches, null);
    }

    /** b250: F or M; NACTVET's lists write sex that way. */
    /** b256: updatebiodata takes the NACTVET user name without the e-mail domain (musomautaliitabora@yahoo.com goes as musomautaliitabora). */
    static String uploadUser(String account) {
        if (account == null) return "";
        String t = account.trim();
        int at = t.indexOf('@');
        return at > 0 ? t.substring(0, at) : t;
    }

    static String sex(String g) {
        if (g == null) return "";
        String t = g.trim().toUpperCase(java.util.Locale.ROOT);
        return t.startsWith("F") ? "F" : t.startsWith("M") ? "M" : g.trim();
    }

    /** b250: "Tanzanian" for Tanzania, as a nationality; other countries as recorded. */
    static String nationality(String n) {
        if (n == null) return "";
        String t = n.trim().toUpperCase(java.util.Locale.ROOT);
        return t.startsWith("TANZANIA") || t.equals("TZ") || t.equals("TZA") ? "Tanzanian" : n.trim();
    }

    private static Object text(String v, boolean clean) {
        return clean ? (v == null ? "" : v.trim()) : v;
    }

    /**
     * b255: as NACTVET's own working request writes it (confirmed against www.nacte.go.tz): a list of { heading (authorization,
     * programme_id, application_year, intake as SEPT/MARCH, upload_user), students: [ { particulars: { student_verification_id, DOB,
     * gender, impairement, email_address, mobile_number, address, region, district, nationality, next_kin_name, next_kin_address,
     * next_kin_email_address, next_kin_phone, next_kin_region, next_kin_relation } } ] }. Gender F/M, nationality Tanzanian, empty text
     * rather than nothing. The other layouts (b250) differ only in the list and the "particulars" wrapper.
     */
    @Override
    public Answer updateBiodata(List<BiodataBatch> batches, BiodataFormat format) {
        boolean wrapped = format == null || format == BiodataFormat.ARRAY_WRAPPED || format == BiodataFormat.OBJECT_WRAPPED;
        boolean array = format == null || format == BiodataFormat.ARRAY_WRAPPED || format == BiodataFormat.ARRAY_FLAT;
        String key = collegeKey();
        List<Map<String, Object>> body = new ArrayList<>();
        for (BiodataBatch b : batches) {
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("authorization", key);
            h.put("programme_id", b.programmeId());
            h.put("application_year", b.applicationYear());
            h.put("intake", b.intake());
            h.put("upload_user", uploadUser(b.uploadUser()));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("heading", h);
            List<Object> students = new ArrayList<>();
            for (Particulars p : b.students()) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("student_verification_id", text(p.verificationId(), true));
                s.put("DOB", text(p.dateOfBirth(), true));
                s.put("gender", sex(p.gender()));
                s.put("impairement", p.impairment() == null || p.impairment().isBlank() ? "None" : p.impairment().trim());
                s.put("email_address", text(p.email(), true));
                s.put("mobile_number", text(p.mobile(), true));
                s.put("address", text(p.address(), true));
                s.put("region", text(p.region(), true));
                s.put("district", text(p.district(), true));
                s.put("nationality", nationality(p.nationality()));
                s.put("next_kin_name", text(p.nextOfKinName(), true));
                s.put("next_kin_address", text(p.nextOfKinAddress(), true));
                s.put("next_kin_email_address", text(p.nextOfKinEmail(), true));
                s.put("next_kin_phone", text(p.nextOfKinPhone(), true));
                s.put("next_kin_region", text(p.nextOfKinRegion(), true));
                s.put("next_kin_relation", text(p.nextOfKinRelationship(), true));
                students.add(wrapped ? Map.of("particulars", s) : s);
            }
            m.put("students", students);
            body.add(m);
        }
        Object payload = array ? body : body.size() == 1 ? body.get(0) : body;
        return answer(post(biodataPath, payload, "biodata update"));
    }

    @Override
    public Answer changeStatus(String registrationNumber, int status, String userAccount) {
        return changeStatus(registrationNumber, status, userAccount, null);
    }

    @Override
    public Answer changeStatus(String registrationNumber, int status, String userAccount, String institutionId) {
        // b265: as NACTVET's own sample: the institution's own authorization and api_code (Integrations › NACTVET registration), the
        // user name without the e-mail domain. Without the college's pair, the server's shared pair with the institution_id (b263-b264).
        String[] pair = servicePair();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("authorization", pair == null ? authorization : pair[0]);
        m.put("api_code", pair == null ? apiCode : pair[1]);
        m.put("registration_number", registrationNumber);
        m.put("enrollment_status", status);
        m.put("user_account", uploadUser(userAccount));
        if (pair == null && institutionId != null && !institutionId.isBlank()) m.put("institution_id", institutionId.trim());   // b264
        return answer(post(statusPath, m, "status change"));
    }

    @Override
    public Answer nextLevel(String registrationNumber, String userAccount) {
        return nextLevel(registrationNumber, userAccount, null);
    }

    @Override
    public Answer nextLevel(String registrationNumber, String userAccount, String institutionId) {
        String[] pair = servicePair();   // b265: as changestatus
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("authorization", pair == null ? authorization : pair[0]);
        m.put("registration_number", registrationNumber);
        m.put("api_code", pair == null ? apiCode : pair[1]);
        m.put("user_account", uploadUser(userAccount));
        if (pair == null && institutionId != null && !institutionId.isBlank()) m.put("institution_id", institutionId.trim());   // b264
        return answer(post(nextLevelPath, m, "next level"));
    }

    @Override
    public Gpa resultDetails(String registrationNumber, String academicYear) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("authorization", authorization);
        m.put("api_code", apiCode);
        m.put("registration_number", registrationNumber);
        m.put("academic_year", academicYear);
        return gpa(post(resultsPath, m, "result details"), registrationNumber);
    }

    /**
     * b240: registering and particulars are the college's own business at NACTVET, which refuses the shared key there ("Not authorized
     * or Invalid key"), as it does for applicant and results uploads (b145, b177): they go with the college's NACTVET upload key
     * (Admissions › Admission windows › a window › NACTVET verification & offers › Submissions › NACTVET upload key); the server's key only when the college has none.
     */
    /** b265: the college's own authorization and api_code for NACTVET's student services, or null unless both are set. */
    private String[] servicePair() {
        try {
            var keys = collegeKeys == null ? null : collegeKeys.getIfAvailable();
            if (keys == null) return null;
            String k = keys.current(tz.co.msingi.cims.admission.verification.NactvetUploadKeyService.Purpose.SERVICE);
            String c = keys.current(tz.co.msingi.cims.admission.verification.NactvetUploadKeyService.Purpose.APICODE);
            if (k == null || k.isBlank() || c == null || c.isBlank()) return null;
            return new String[] {k.trim(), c.trim()};
        } catch (RuntimeException e) {
            log.warn("NACTVET: the college's services key could not be read ({}); using the server's", e.getMessage());
            return null;
        }
    }

    private String collegeKey() {
        try {
            var keys = collegeKeys == null ? null : collegeKeys.getIfAvailable();
            String k = keys == null ? null : keys.current();
            if (k != null && !k.isBlank()) return k.trim();
        } catch (RuntimeException e) {
            log.warn("NACTVET: the college's upload key could not be read ({}); using the server's key", e.getMessage());
        }
        return authorization;
    }

    private JsonNode post(String path, Object body, String what) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                String raw = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).body(body)
                        .retrieve().body(String.class);
                if (raw == null || raw.isBlank()) throw new NactvetUnavailableException("NACTVET gave an empty answer to the " + what, null);
                return json.readTree(raw);
            } catch (RestClientResponseException e) {
                // NACTVET answers refusals with a JSON body too: read its code and message
                try {
                    JsonNode n = json.readTree(e.getResponseBodyAsString());
                    if (n != null && n.isObject()) return n;
                } catch (RuntimeException ignored) {
                    // not JSON
                }
                // b249: what NACTVET said with it (an error page or plain text) is kept, so the bursary and Msingi can see why
                String said = said(e.getResponseBodyAsString());
                log.warn("NACTVET refused the {} (HTTP {}): {}", what, e.getStatusCode().value(), cut(e.getResponseBodyAsString(), 2000));
                throw new NactvetUnavailableException("NACTVET refused the " + what + " (HTTP " + e.getStatusCode().value()
                        + (said.isEmpty() ? ", no explanation given" : ": " + said) + ")", e);
            } catch (NactvetUnavailableException e) {
                throw e;
            } catch (RuntimeException e) {
                last = e;
                log.warn("NACTVET {} attempt {}/2 failed: {}", what, attempt, e.getMessage());
            }
        }
        throw new NactvetUnavailableException("NACTVET did not answer the " + what + " (" + (last == null ? "no answer" : last.getMessage()) + ")", last);
    }

    /** The words of an answer that is not JSON (an HTML error page or plain text), shortened. */
    static String said(String body) {
        if (body == null) return "";
        String t = body.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("(?s)<[^>]+>", " ").replace("&nbsp;", " ")
                .replace("&quot;", "\"").replace("&amp;", "&").replaceAll("\\s+", " ").trim();
        return cut(t, 300);
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) + "…" : s;
    }

    static Answer answer(JsonNode n) {
        int code = n.get("code") == null ? (n.get("status") == null ? 200 : n.get("status").asInt(200)) : n.get("code").asInt(200);
        String message = text(n, "message", "description", "remarks", "msg");
        if (code == 401 || code == 403) {
            throw new NactvetUnavailableException("NACTVET refused the key (" + (message == null ? code : message)
                    + "). Registrations and particulars go with the college's NACTVET upload key (Admissions › Admission windows › a window ›"
                    + " NACTVET verification & offers › Submissions › NACTVET upload key): check it there; other services use the server's"
                    + " NACTE_AUTHORIZATION and NACTE_API_CODE.", null);
        }
        return new Answer(code, message == null ? (code == 200 ? "Accepted" : "Code " + code) : message);
    }

    static Gpa gpa(JsonNode n, String regNo) {
        Answer a = answer(n);
        JsonNode p = n.get("params");
        if (p != null && p.isArray()) p = p.isEmpty() ? null : p.get(0);
        if (!a.ok() || p == null || !p.isObject()) {
            return new Gpa(regNo, null, null, null, null, null, null, null, null, false, a.message());
        }
        return new Gpa(orElse(text(p, "registration_number"), regNo), text(p, "level"), text(p, "semester_one_gpa"), text(p, "semester_one_class"),
                text(p, "semester_two_gpa"), text(p, "semester_two_class"), text(p, "overall_gpa"), text(p, "overall_class"),
                text(p, "student_status"), true, a.message());
    }

    private static String orElse(String a, String b) {
        return a == null ? b : a;
    }

    private static String text(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode v = node.get(name);
            if (v != null && !v.isNull() && !v.isContainer() && !v.asString().isBlank()) return v.asString().trim();
        }
        return null;
    }
}
