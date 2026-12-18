package tz.co.msingi.cims.integration.nactvet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * NACTVET admission verification over HTTP (BP-04, FR-ADM-12, FR-INT-02), following NOAS's integration with NACTVET:
 * <ul>
 *   <li><b>Upload</b> ({@code POST /nacteapi/index.php/api-out-service/upload}, b266; api/upload before): the body is a JSON array wrapping one
 *       {@code {heading, students}} object. The heading carries {@code authorization} (b145: the institution's own upload key
 *       when it has one), {@code intake}, {@code programme_id}, {@code application_year}, {@code level} and
 *       {@code payment_reference_number}; each student is {@code {particulars}} in NACTVET's field names (including its spelling {@code impairement}, dates of
 *       birth as {@code yyyy-MM-dd}, index numbers with their year and {@code teaching_qualification_necta}).</li>
 *   <li><b>Feedback</b> ({@code POST /nacteapi/index.php/api-out-service/verifiedresultsall}): {@code authorization},
 *       {@code api_code}, {@code page_number}, {@code page_size}, {@code year}, {@code intake} and (b137) the college's
 *       {@code institution_id} when the pull asks for its applicants only; answered page by page with
 *       {@code code}, {@code total_pages} and {@code params}, one row per applicant with {@code verification_status},
 *       {@code eligibility}, {@code multiple_selection}, {@code student_verification_id} and {@code remarks}.</li>
 * </ul>
 * NACTVET's codes are read as NOAS reads them ({@link NactvetCodes}): 200–202 are success, anything else is a refusal.
 * The multiple-admission confirmation is not part of NOAS; its path stays a placeholder until NACTVET publishes it.
 * Select with {@code CIMS_NACTVET_MODE=live}; the {@code nactvet-mock} project answers the same paths for development.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet", name = "mode", havingValue = "live")
public class LiveNactvetGateway implements NactvetGateway {

    private static final List<DateTimeFormatter> FEEDBACK_DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d-M-yyyy"), DateTimeFormatter.ofPattern("d/M/yyyy"));
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient http;
    private final String uploadPath;
    private final String feedbackPath;
    private final String confirmPath;
    private final String authorization;
    private final String apiCode;
    private final int pageSize;
    private final int maxPages;
    private final boolean mockCodes;
    private final String paymentPath;

    public LiveNactvetGateway(@Value("${cims.nactvet.verification.base-url}") String baseUrl,
                              @Value("${cims.nactvet.verification.upload-path}") String uploadPath,
                              @Value("${cims.nactvet.verification.feedback-path}") String feedbackPath,
                              @Value("${cims.nactvet.verification.confirm-path}") String confirmPath,
                              @Value("${cims.nactvet.verification.authorization:}") String authorization,
                              @Value("${cims.nactvet.verification.api-code:}") String apiCode,
                              @Value("${cims.nactvet.verification.feedback-page-size:500}") int pageSize,
                              @Value("${cims.nactvet.verification.feedback-max-pages:200}") int maxPages,
                              @Value("${cims.nactvet.verification.mock-codes:false}") boolean mockCodes,
                              @Value("${cims.nactvet.verification.connect-timeout-seconds:10}") int connectTimeout,
                              @Value("${cims.nactvet.verification.read-timeout-seconds:60}") int readTimeout,
                              @Value("${cims.nactvet.awards.prefer-ip:}") String preferIp,
                              @Value("${cims.nactvet.verification.payment-path:/nacteapi/index.php/api/payment}") String paymentPath) {
        if (authorization == null || authorization.isBlank() || apiCode == null || apiCode.isBlank()) {
            throw new IllegalStateException("cims.nactvet.mode=live needs the NACTVET authorization and API code "
                    + "(CIMS_NACTVET_VERIFICATION_AUTHORIZATION and CIMS_NACTVET_VERIFICATION_API_CODE, or NACTE_AUTHORIZATION and NACTE_API_CODE)");
        }
        // through the address that answers, like the other NACTVET services (the pilot server's DNS answer for www.nacte.go.tz
        // was unreachable); the host name and its certificate are still checked
        String host;
        try {
            host = java.net.URI.create(baseUrl).getHost();
        } catch (Exception e) {
            host = "www.nacte.go.tz";
        }
        tz.co.msingi.cims.integration.http.ReachableIpRequestFactory factory = new tz.co.msingi.cims.integration.http.ReachableIpRequestFactory(
                host, preferIp == null || preferIp.isBlank() ? null : preferIp.trim());
        factory.setConnectTimeout(Duration.ofSeconds(connectTimeout));
        factory.setReadTimeout(Duration.ofSeconds(readTimeout));
        this.http = tz.co.msingi.cims.common.web.Json2Http.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.uploadPath = uploadPath;
        this.paymentPath = paymentPath;
        this.feedbackPath = feedbackPath;
        this.confirmPath = confirmPath;
        this.authorization = authorization;
        this.apiCode = apiCode;
        this.pageSize = Math.max(1, Math.min(pageSize, 1000));
        this.maxPages = Math.max(1, maxPages);
        this.mockCodes = mockCodes;
        log.info("NACTVET admission verification: live at {}{}", baseUrl, mockCodes ? " (mock confirmation codes shown in development)" : "");
    }

    // ------------------------------------------------------------------ upload

    @Override
    public String upload(Heading heading, List<Candidate> candidates) {
        return send(uploadPath, "upload", heading, candidates);
    }

    /** b267: NACTVET's error correction, in the upload's form (as NACTVET's own working request). */
    @org.springframework.beans.factory.annotation.Value("${cims.nactvet.verification.correction-path:/nacteapi/index.php/api-out-service/error-correction}")
    private String correctionPath = "/nacteapi/index.php/api-out-service/error-correction";

    @Override
    public String correct(Heading heading, List<Candidate> candidates) {
        return send(correctionPath, "correction", heading, candidates);
    }

    private String send(String path, String kind, Heading heading, List<Candidate> candidates) {
        // b145: the heading NACTVET accepts - the institution's own upload key as "authorization", without api_code or institution_id
        String key = heading.uploadKey() != null && !heading.uploadKey().isBlank() ? heading.uploadKey().trim() : authorization;
        // b395: the error correction writes the intake as SEPT / MAR (NACTVET's Postman request for it); the upload keeps SEPTEMBER
        Map<String, Object> batch = "correction".equals(kind) ? NactvetTemplate.correctionBatch(heading, candidates, key)
                : NactvetTemplate.batch(heading, candidates, key);
        String what = kind + " of " + candidates.size() + " applicant(s) for programme " + heading.programmeId();

        String raw;
        try {
            raw = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(List.of(batch)).retrieve().body(String.class);
        } catch (RestClientResponseException e) {
            throw refused(what, e.getStatusCode().value(), e.getResponseBodyAsString(), e);
        } catch (Exception e) {
            log.warn("NACTVET verification {} failed: {}", what, e.getMessage());
            throw new NactvetUnavailableException("NACTVET could not be reached. Please try again in a few minutes.", e);
        }
        JsonNode body = parse(raw);
        Integer code = body == null ? null : code(body);
        if (code != null && !NactvetCodes.isSuccess(code)) throw refusal(what, code, text(body, "message", "error", "description"));
        log.info("NACTVET verification: {} accepted", what);
        return raw == null || raw.isBlank() ? "Accepted" : raw.trim();
    }

    // ------------------------------------------------------------------ b163: the verification fee's balance

    @Override
    public PaymentBalance paymentBalance(String reference, String uploadKey) {
        String ref = reference == null ? "" : reference.trim();
        if (!ref.matches("[A-Za-z0-9-]{4,40}")) return new PaymentBalance(ref, false, "Not a payment reference", null, null, null, null, Map.of());
        String key = uploadKey != null && !uploadKey.isBlank() ? uploadKey.trim() : authorization;
        String raw;
        try {
            // the key is part of NACTVET's path: it is never logged
            raw = http.get().uri(paymentPath + "/{reference}/{key}", ref, key).accept(MediaType.APPLICATION_JSON).retrieve().body(String.class);
        } catch (RestClientResponseException e) {
            JsonNode n = parse(e.getResponseBodyAsString());
            if (e.getStatusCode().value() >= 500 && (n == null || code(n) == null)) {
                throw new NactvetUnavailableException("NACTVET could not be reached. Please try again in a few minutes.", e);
            }
            String m = n == null ? null : text(n, "message", "error", "description");
            log.warn("NACTVET payment balance for {} refused: HTTP {} {}", ref, e.getStatusCode().value(), m);
            return new PaymentBalance(ref, false, m != null ? m : "NACTVET answered HTTP " + e.getStatusCode().value(), null, null, null, null, Map.of());
        } catch (Exception e) {
            log.warn("NACTVET payment balance for {} failed: {}", ref, e.getMessage());
            throw new NactvetUnavailableException("NACTVET could not be reached. Please try again in a few minutes.", e);
        }
        JsonNode body = parse(raw);
        PaymentBalance b = readBalance(ref, body);
        if (b.found()) {
            log.info("NACTVET payment balance for {}: found {}, balance {}", ref, b.found(), b.balance());
        } else {
            // b333: what NACTVET answered when it does not know the reference: its code, message and the names of its fields (not the
            // values: none carries the key, which flatten leaves out anyway)
            JsonNode n = body == null ? null : body.isArray() ? (body.isEmpty() ? body : body.get(0)) : body;
            log.warn("NACTVET payment balance for {}: not found; NACTVET code {}, message '{}', fields {}, {} characters", ref,
                    n == null ? null : code(n), b.message(), b.details().keySet(), raw == null ? 0 : raw.length());
        }
        return b;
    }

    /** NACTVET's answer read by the names of its fields; any field with a key or authorization in its name is left out. */
    static PaymentBalance readBalance(String ref, JsonNode root) {
        if (root == null) return new PaymentBalance(ref, false, "NACTVET returned an empty or unreadable answer", null, null, null, null, Map.of());
        JsonNode n = root.isArray() ? (root.isEmpty() ? root : root.get(0)) : root;
        Integer code = code(n);
        String message = text(n, "message", "error", "description", "status");
        java.util.Map<String, String> details = new java.util.LinkedHashMap<>();
        flatten(n, "", details);
        if (code != null && !NactvetCodes.isSuccess(code)) {
            String said = message != null ? message : NactvetCodes.describe(code);
            return new PaymentBalance(ref, false, said + " (NACTVET code " + code + ")", null, null, null, null, details);
        }
        java.math.BigDecimal paid = amount(details, "paid_amount", "amount_paid", "paid", "amount", "total_amount", "total");
        java.math.BigDecimal used = amount(details, "used_amount", "amount_used", "used", "utilized", "utilised", "spent", "consumed");
        java.math.BigDecimal balance = amount(details, "balance", "remaining_balance", "remaining_amount", "remaining", "available");
        if (balance == null && paid != null && used != null) balance = paid.subtract(used);
        java.math.BigDecimal applicantsLeft = amount(details, "remaining_applicants", "applicants_remaining", "remaining_students", "students_remaining");
        boolean found = paid != null || used != null || balance != null || !details.isEmpty() && code != null;
        return new PaymentBalance(ref, found, message, paid, used, balance, applicantsLeft == null ? null : applicantsLeft.intValue(), details);
    }

    private static void flatten(JsonNode n, String prefix, java.util.Map<String, String> out) {
        if (n == null || out.size() > 40) return;
        if (n.isObject()) {
            for (var e : n.properties()) {
                String k = (prefix.isEmpty() ? "" : prefix + ".") + e.getKey();
                String lower = e.getKey().toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("key") || lower.contains("authori") || lower.contains("token") || lower.contains("password")) continue;
                if (e.getValue().isValueNode()) out.put(k, e.getValue().asString());
                else flatten(e.getValue().isArray() && !e.getValue().isEmpty() ? e.getValue().get(0) : e.getValue(), k, out);
            }
        }
    }

    /** The first of the named fields (at any depth, by the last part of its name) that holds a number. */
    private static java.math.BigDecimal amount(java.util.Map<String, String> details, String... names) {
        for (String name : names) {
            for (var e : details.entrySet()) {
                String k = e.getKey().toLowerCase(java.util.Locale.ROOT);
                String last = k.contains(".") ? k.substring(k.lastIndexOf('.') + 1) : k;
                if (!last.equals(name)) continue;
                String v = e.getValue() == null ? "" : e.getValue().replace(",", "").replaceAll("(?i)tzs|tsh", "").trim();
                if (v.matches("-?\\d+(\\.\\d+)?")) return new java.math.BigDecimal(v);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ feedback

    /**
     * The outcomes of one batch: NACTVET's verified results for its year and intake, matched to the batch's applicants. b384: read
     * the same way as "Check at NACTVET" (feedbackPage), which works: under the college's own NACTVET institution id(s) first (NACTVET
     * answered 400 "Bad request" to the country-wide request on 15 December 2026), with "nothing found" (404) taken as no outcome yet,
     * and a broken or unreachable answer tried again; when nothing is filed under the college's id(s), the country's pages, as NOAS.
     */
    @Override
    public List<Outcome> fetchOutcomes(String applicationYear, String intake, Collection<Candidate> submitted, java.util.Set<String> institutionIds) {
        Matcher matcher = new Matcher(submitted);
        java.util.Set<String> ours = new java.util.LinkedHashSet<>();
        if (institutionIds != null) institutionIds.forEach(x -> { if (!blank(x)) ours.add(x.trim().toUpperCase(Locale.ROOT)); });
        Map<String, Outcome> best = new LinkedHashMap<>();
        int[] count = new int[4];   // rows, of other institutions, not decided yet, pages
        boolean any = false;
        for (String inst : ours) any |= readOutcomes(applicationYear, intake, inst, ours, matcher, best, count);
        if (!any && ours.isEmpty()) {
            readOutcomes(applicationYear, intake, null, ours, matcher, best, count);
        } else if (!any) {
            // nothing filed under the college's id(s) yet: the country's pages, as NOAS; NACTVET refusing those (400 on 15 December
            // 2026) leaves the answer "nothing decided yet", since it already answered for the college
            try {
                readOutcomes(applicationYear, intake, null, ours, matcher, best, count);
            } catch (NactvetUnavailableException e) {
                log.info("NACTVET verification {} {}: nothing under institution(s) {}, and the country's pages were refused ({})", applicationYear, intake, ours, e.getMessage());
            }
        }
        log.info("NACTVET verification: {} feedback row(s) in {} page(s) for {} {} ({} of other institutions); {} outcome(s) for this batch, {} not decided yet",
                count[0], count[3], applicationYear, intake, count[1], best.size(), count[2]);
        return new ArrayList<>(best.values());
    }

    /** One institution id's pages (or, with null, the country's); true when NACTVET had any row there. */
    private boolean readOutcomes(String year, String intake, String inst, java.util.Set<String> ours, Matcher matcher, Map<String, Outcome> best, int[] count) {
        boolean seen = false;
        for (int page = 1, pulled = 0; pulled < maxPages; page++, pulled++) {
            FeedbackPage fp = feedbackPage(year, intake, page, pageSize, inst);
            count[3]++;
            for (FeedbackRow row : fp.rows()) {
                seen = true;
                count[0]++;
                if (!ours.isEmpty() && row.institutionId() != null && !ours.contains(row.institutionId().trim().toUpperCase(Locale.ROOT))) {
                    count[1]++;   // another institution's applicant (the country's pages cover all), as NOAS filters it; kept out under our id too
                    continue;
                }
                JsonNode r = node(row);
                Candidate c = matcher.match(r);
                if (c == null) continue;
                Result result = classify(row.status(), row.eligibility());
                if (result == null) {
                    count[2]++;
                    continue;
                }
                Outcome o = new Outcome(c.applicationRef(), result, reason(r, result),
                        result == Result.VERIFIED ? Optional.ofNullable(row.verificationId()).orElse(row.userId()) : null,
                        result == Result.VERIFIED && multiple(row.multipleSelection()));
                best.merge(c.applicationRef(), o, (a, n) -> rank(n.result()) > rank(a.result()) ? n : a);
            }
            if (fp.rows().isEmpty() || page >= Math.max(1, fp.totalPages())) break;
        }
        return seen;
    }

    /** A feedback row as the fields the matcher and the reasons read. */
    private JsonNode node(FeedbackRow row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id", row.userId());
        m.put("student_verification_id", row.verificationId());
        m.put("first_name", row.firstName());
        m.put("last_name", row.surname());
        m.put("date_of_birth", row.dateOfBirth() == null ? null : row.dateOfBirth().toString());
        m.put("programme_id", row.programmeId());
        m.put("verification_status", row.status());
        m.put("eligibility", row.eligibility());
        m.put("remarks", row.remarks());
        return JSON.valueToTree(m);
    }

    @Override
    public FeedbackPage feedbackPage(String year, String intake, int pageNumber, int size) {
        return feedbackPage(year, intake, pageNumber, size, null);
    }

    @Override
    public FeedbackPage feedbackPage(String year, String intake, int pageNumber, int size, String institutionId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorization", authorization);
        body.put("api_code", apiCode);
        body.put("page_number", pageNumber);
        body.put("page_size", Math.max(1, Math.min(size, 1000)));
        body.put("year", year);
        if (!blank(institutionId)) body.put("institution_id", institutionId.trim());   // b137: this college's applicants only
        body.put("intake", feedbackIntake(intake));
        String what = "feedback for " + year + " " + intake + (blank(institutionId) ? "" : " (" + institutionId.trim() + ")") + " page " + pageNumber;
        NactvetUnavailableException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                JsonNode root = post(feedbackPath, body, what);
                Integer answered = code(root);
                if (answered != null && answered == 404) {
                    // NACTVET answers 404 "No verified results found" for a year and intake it has nothing for: an empty list, not a refusal
                    return new FeedbackPage(pageNumber, 1, 0, List.of());
                }
                check(root, what);
                List<FeedbackRow> rows = new ArrayList<>();
                JsonNode params = root.path("params");
                if (!params.isArray()) params = root.path("data");
                for (JsonNode r : params) {
                    rows.add(new FeedbackRow(text(r, "user_id", "index_number", "form_four_indexnumber"),
                            text(r, "student_verification_id", "student_verification_code", "verification_id", "verification_code"),
                            text(r, "first_name", "firstname"), text(r, "second_name", "middle_name", "secondname"), text(r, "last_name", "surname"),
                            text(r, "gender", "sex"), date(text(r, "date_of_birth", "DOB", "dob")), text(r, "disability", "impairement"),
                            text(r, "programme_id"), text(r, "institution_id"), text(r, "verification_status"), text(r, "eligibility"),
                            text(r, "multiple_selection"), text(r, "academic_year", "year"), text(r, "intake"), text(r, "remarks")));
                }
                int page = root.path("page_number").asInt(pageNumber);
                int pages = Math.max(1, root.path("total_pages").asInt(1));
                long total = root.path("total_records").asLong(rows.size());
                return new FeedbackPage(page <= 0 ? pageNumber : page, pages, total, rows);
            } catch (NactvetUnavailableException e) {
                // NACTVET refusing the request (wrong key, bad year) is not retried; an unreachable or broken answer is, after a pause
                if (e.getMessage() != null && e.getMessage().contains("(code 404")) return new FeedbackPage(pageNumber, 1, 0, List.of());
                if (e.getCause() == null && e.getMessage() != null && e.getMessage().startsWith("NACTVET refused")) throw e;
                last = e;
                log.warn("NACTVET verification {} attempt {}/3 failed: {}", what, attempt, e.getMessage());
                if (attempt < 3) {
                    try {
                        Thread.sleep(attempt * 3000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw last;
    }

    /**
     * NACTVET's verification status and eligibility, as NOAS reads them: an "approved" status with eligibility "Eligible" is
     * verified; "not approved", "rejected" or "Not Eligible" is not verified; "queried", "returned" or "incomplete" goes back
     * to the institution; anything else (pending, processing, blank) is not decided yet.
     */
    static Result classify(String status, String eligibility) {
        return NactvetGateway.classify(status, eligibility);
    }

    private static String reason(JsonNode r, Result result) {
        if (result == Result.VERIFIED) return null;
        String remarks = text(r, "remarks");
        if (remarks != null) return remarks.length() > 300 ? remarks.substring(0, 300) : remarks;
        String eligibility = text(r, "eligibility");
        String status = text(r, "verification_status");
        return eligibility != null && eligibility.toLowerCase(Locale.ROOT).startsWith("not") ? eligibility : status;
    }

    private static boolean multiple(String selection) {
        if (blank(selection)) return false;
        String s = selection.trim().toLowerCase(Locale.ROOT);
        return !(s.startsWith("no") || s.equals("0") || s.equals("false") || s.startsWith("single"));
    }

    private static int rank(Result r) {
        return switch (r) {
            case VERIFIED -> 3;
            case REJECTED -> 2;
            case QUERIED -> 1;
        };
    }

    /**
     * Finds the CIMS applicant a feedback row is about: by the CSEE index number in {@code user_id} or
     * {@code student_verification_id} (with or without the exam year), otherwise by first name, surname and date of birth;
     * and only when the row's {@code programme_id} is the programme the applicant was submitted for.
     */
    static final class Matcher {
        private final Map<String, Candidate> byIndex = new HashMap<>();
        private final Map<String, Candidate> byName = new HashMap<>();

        Matcher(Collection<Candidate> candidates) {
            for (Candidate c : candidates) {
                String idx = norm(c.indexNumber());
                if (!idx.isEmpty()) {
                    byIndex.put(idx, c);
                    if (c.examYear() != null) byIndex.put(idx + c.examYear(), c);
                }
                if (c.dateOfBirth() != null && !blank(c.firstName()) && !blank(c.surname())) {
                    byName.put(norm(c.firstName()) + "|" + norm(c.surname()) + "|" + c.dateOfBirth(), c);
                }
            }
        }

        Candidate match(JsonNode r) {
            Candidate c = null;
            for (String k : new String[]{"user_id", "student_verification_id", "form_four_indexnumber", "index_number"}) {
                String v = norm(text(r, k));
                if (!v.isEmpty() && byIndex.containsKey(v)) {
                    c = byIndex.get(v);
                    break;
                }
            }
            if (c == null) {
                LocalDate dob = date(text(r, "date_of_birth", "DOB"));
                if (dob != null) c = byName.get(norm(text(r, "first_name", "firstname")) + "|" + norm(text(r, "last_name", "surname")) + "|" + dob);
            }
            String programme = text(r, "programme_id");
            if (c != null && programme != null && !blank(c.programmeCode()) && !programme.equalsIgnoreCase(c.programmeCode().trim())) {
                return null;   // the same person in another programme
            }
            return c;
        }
    }

    // ------------------------------------------------------------------ confirmation (placeholder path)

    @Override
    public boolean confirmAdmission(String institutionCode, String indexNumber, String confirmationCode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorization", authorization);
        body.put("api_code", apiCode);
        body.put("institution_code", institutionCode);
        body.put("index_number", indexNumber);
        body.put("confirmation_code", confirmationCode == null ? null : confirmationCode.trim());
        String what = "confirmation for " + indexNumber;
        JsonNode root = post(confirmPath, body, what);
        Integer code = code(root);
        if (code != null && code == 404) {
            log.warn("NACTVET has no multiple admission for {} at {}", indexNumber, institutionCode);
            return false;
        }
        check(root, what);
        JsonNode p = root.path("params");
        if (flag(p.get("confirmed"))) return true;
        if ("ALREADY_CONFIRMED_ELSEWHERE".equalsIgnoreCase(text(p, "reason"))) {
            throw new BusinessRuleException("CONFIRMED_ELSEWHERE",
                    "NACTVET records that you have already confirmed admission at another institution. Contact NACTVET or the admissions office.");
        }
        return false;
    }

    /** Development only, and only against nactvet-mock: the code it would have sent by SMS, so it can be shown on screen. */
    @Override
    public Optional<String> developmentConfirmationCode(String indexNumber) {
        if (!mockCodes || indexNumber == null) return Optional.empty();
        try {
            JsonNode n = http.get().uri("/mock/confirmation-codes/{index}", indexNumber.replace('/', '-')).retrieve().body(JsonNode.class);
            return Optional.ofNullable(n == null ? null : text(n, "confirmation_code"));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode post(String path, Map<String, Object> body, String what) {
        try {
            String raw = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(String.class);
            JsonNode root = parse(raw);
            if (root == null) throw new NactvetUnavailableException("NACTVET returned an empty or unreadable answer. Please try again.", null);
            return root;
        } catch (NactvetUnavailableException e) {
            throw e;
        } catch (RestClientResponseException e) {
            throw refused(what, e.getStatusCode().value(), e.getResponseBodyAsString(), e);
        } catch (Exception e) {
            log.warn("NACTVET verification {} failed: {}", what, e.getMessage());
            throw new NactvetUnavailableException("NACTVET could not be reached. Please try again in a few minutes.", e);
        }
    }

    private static void check(JsonNode root, String what) {
        Integer code = code(root);
        if (code == null || NactvetCodes.isSuccess(code)) return;
        throw refusal(what, code, text(root, "message", "error", "description"));
    }

    /** An HTTP error answer: a credential problem or a refusal when NACTVET says why, otherwise NACTVET is unavailable. */
    private static NactvetUnavailableException refused(String what, int httpStatus, String body, Exception cause) {
        JsonNode n = parse(body);
        Integer code = n == null ? null : code(n);
        int effective = code != null && !NactvetCodes.isSuccess(code) ? code : httpStatus;
        log.warn("NACTVET verification {} failed: HTTP {} {}", what, httpStatus, body == null ? "" : body.length() > 300 ? body.substring(0, 300) : body);
        if (httpStatus >= 500 && (code == null || code >= 500)) {
            return new NactvetUnavailableException("NACTVET could not be reached. Please try again in a few minutes.", cause);
        }
        return refusal(what, effective, n == null ? null : text(n, "message", "error", "description"));
    }

    private static NactvetUnavailableException refusal(String what, int code, String message) {
        log.warn("NACTVET verification {} refused: code {} {}", what, code, message);
        if (message != null && message.toUpperCase(java.util.Locale.ROOT).contains("INSUFFICIENT PAYMENT")) {
            // b163: the fee paid under the payment reference does not cover the applicants sent
            return new NactvetUnavailableException("NACTVET says the verification fee paid under this payment reference does not cover the applicants "
                    + "sent (" + message.trim() + "). Check the balance, pay the rest to NACTVET, or submit fewer applicants.", null);
        }
        if (NactvetCodes.isCredentialProblem(code)) {
            return new NactvetUnavailableException("NACTVET refused the institution's credentials (code " + code + ": "
                    + NactvetCodes.describe(code) + "). Ask the administrator to check the NACTVET settings.", null);
        }
        return new NactvetUnavailableException("NACTVET refused the request (code " + code + ": " + NactvetCodes.describe(code)
                + (message == null ? "" : ". " + message) + ").", null);
    }

    private static JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            JsonNode n = JSON.readTree(raw);
            if (n != null && n.isArray() && n.size() == 1 && n.get(0).isObject()) n = n.get(0);   // some answers come wrapped in an array
            return n;
        } catch (Exception e) {
            log.debug("An answer from NACTVET is not JSON: {}", e.toString());   // b408 (R-13)
            return null;
        }
    }

    private static Integer code(JsonNode root) {
        for (String k : new String[]{"code", "status_code", "statusCode"}) {
            JsonNode v = root.get(k);
            if (v != null && !v.isNull() && v.asString().trim().matches("\\d+")) return Integer.parseInt(v.asString().trim());
        }
        return null;
    }

    static String norm(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static LocalDate date(String s) {
        if (blank(s)) return null;
        String v = s.trim().length() > 10 && s.trim().charAt(4) == '-' ? s.trim().substring(0, 10) : s.trim();
        for (DateTimeFormatter f : FEEDBACK_DATES) {
            try {
                return LocalDate.parse(v, f);
            } catch (Exception ignored) {
                // next format
            }
        }
        return null;
    }

    private static boolean flag(JsonNode v) {
        if (v == null || v.isNull()) return false;
        String s = v.asString().trim();
        return s.equals("1") || s.equalsIgnoreCase("true") || s.equalsIgnoreCase("yes");
    }

    private static String text(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.get(k);
            if (v != null && !v.isNull() && !v.asString().isBlank()) return v.asString().trim();
        }
        return null;
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * b159: the intake as NACTVET's verifiedresultsall takes it: SEPT, and MAR for March (NACTVET answers 400 "Bad request" to
     * MARCH). Whatever CIMS calls it (SEPTEMBER, SEPT, MARCH, March) goes as one of those two.
     */
    static String feedbackIntake(String intake) {
        String t = intake == null ? "" : intake.trim().toUpperCase(Locale.ROOT);
        if (t.startsWith("MAR")) return "MAR";
        if (t.startsWith("SEP")) return "SEPT";
        return t;
    }
}
