package tz.co.msingi.cims.finance.nmb;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * b253: NMB Bank's Open Banking API (the Open Bank Project, OBP): Direct Login with the user, password and consumer key NMB issued,
 * then the account's transactions. Only reading: CIMS never moves money at NMB.
 */
@Component
public class NmbObpClient {

    static final DateTimeFormatter OBP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final RestClient http;

    public NmbObpClient() {
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        f.setReadTimeout(Duration.ofSeconds(45));
        this.http = RestClient.builder().requestFactory(f).build();
    }

    public record Account(String baseUrl, String version, String bankId, String accountId, String viewId, String username, String password,
                          String consumerKey) {
    }

    /** One transaction of the account: credits have a positive amount. */
    public record Txn(String id, OffsetDateTime postedAt, BigDecimal amount, String currency, String description, String counterparty, String type) {
    }

    private static String base(Account a) {
        String b = a.baseUrl().trim();
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    /** A Direct Login token. */
    public String login(Account a) {
        String creds = "username=\"" + a.username() + "\",password=\"" + a.password() + "\",consumer_key=\"" + a.consumerKey() + "\"";
        Answer r = exchange(() -> http.post().uri(base(a) + "/my/logins/direct").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .headers(h -> {
                    h.set("DirectLogin", creds);
                    h.set(HttpHeaders.AUTHORIZATION, "DirectLogin " + creds);
                }).body("{}").exchange((req, res) -> new Answer(res.getStatusCode().value(), read(res.getBody().readAllBytes())), false));
        String token = r.body().hasNonNull("token") ? r.body().get("token").asString() : null;
        if (!r.ok() || token == null || token.isBlank()) {
            throw new BusinessRuleException("NMB_LOGIN_REFUSED", "NMB did not accept the user, password and consumer key (HTTP " + r.status() + message(r.body()) + ")");
        }
        return token;
    }

    /** The account's transactions between two moments, oldest first, a page at a time. */
    public List<Txn> transactions(Account a, String token, OffsetDateTime from, OffsetDateTime to, int limit, int offset) {
        String url = base(a) + "/obp/" + a.version() + "/banks/" + enc(a.bankId()) + "/accounts/" + enc(a.accountId()) + "/" + enc(a.viewId())
                + "/transactions?sort_direction=ASC&limit=" + limit + "&offset=" + offset + "&from_date=" + enc(OBP.format(from)) + "&to_date=" + enc(OBP.format(to));
        Answer r = exchange(() -> http.get().uri(java.net.URI.create(url)).accept(MediaType.APPLICATION_JSON).headers(h -> {
            h.set("DirectLogin", "token=\"" + token + "\"");
            h.set(HttpHeaders.AUTHORIZATION, "DirectLogin token=\"" + token + "\"");
            // older OBP versions read the window from headers
            h.set("obp_sort_direction", "ASC");
            h.set("obp_limit", String.valueOf(limit));
            h.set("obp_offset", String.valueOf(offset));
            h.set("obp_from_date", OBP.format(from));
            h.set("obp_to_date", OBP.format(to));
        }).exchange((req, res) -> new Answer(res.getStatusCode().value(), read(res.getBody().readAllBytes())), false));
        if (!r.ok()) {
            throw new BusinessRuleException("NMB_TRANSACTIONS_REFUSED", "NMB did not give the account's transactions (HTTP " + r.status() + message(r.body()) + ")");
        }
        List<Txn> out = new ArrayList<>();
        JsonNode list = r.body().get("transactions");
        if (list == null || !list.isArray()) return out;
        for (JsonNode t : list) {
            JsonNode d = t.path("details");
            BigDecimal amount = number(d.path("value").path("amount"));
            if (amount == null) continue;
            String when = text(d, "completed");
            if (when == null) when = text(d, "posted");
            out.add(new Txn(text(t, "id"), time(when), amount, text(d.path("value"), "currency"),
                    text(d, "description"), text(t.path("other_account").path("holder"), "name"), text(d, "type")));
        }
        return out;
    }

    private record Answer(int status, JsonNode body) {
        boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private static Answer exchange(java.util.function.Supplier<Answer> s) {
        try {
            return s.get();
        } catch (RestClientException e) {
            throw new BusinessRuleException("NMB_UNREACHABLE", "NMB could not be reached: " + e.getMessage());
        }
    }

    private static JsonNode read(byte[] b) {
        try {
            return b.length == 0 ? JSON.createObjectNode() : JSON.readTree(b);
        } catch (Exception e) {
            return JSON.createObjectNode().put("message", new String(b, StandardCharsets.UTF_8));
        }
    }

    private static String message(JsonNode n) {
        String m = text(n, "message");
        if (m == null) m = text(n, "error");
        return m == null ? "" : ": " + (m.length() > 200 ? m.substring(0, 200) : m);
    }

    private static String text(JsonNode n, String f) {
        JsonNode v = n == null ? null : n.get(f);
        return v == null || v.isNull() ? null : v.asString();
    }

    private static BigDecimal number(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) return null;
        try {
            return new BigDecimal(v.asString().replace(",", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static OffsetDateTime time(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return OffsetDateTime.parse(s);
        } catch (RuntimeException e) {
            try {
                return java.time.LocalDate.parse(s.substring(0, 10)).atStartOfDay().atOffset(ZoneOffset.ofHours(3));
            } catch (RuntimeException e2) {
                return null;
            }
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
