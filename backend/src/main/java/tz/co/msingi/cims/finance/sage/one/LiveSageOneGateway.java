package tz.co.msingi.cims.finance.sage.one;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sage One's API 2.0.0 (b413): {@code [url]/[Service]/[Method]?apikey=…&companyid=…}, signed in with the Sage One user by basic
 * authentication, JSON both ways. Lists come in pages of 100 ({@code $top}, {@code $skip}). Invoice and credit-note lines post to
 * general-ledger accounts (line type 1, the account as the selection); Sage One numbers each document itself, and CIMS's reference goes
 * in its Reference field.
 */
@Component
@ConditionalOnProperty(prefix = "cims.sage-one", name = "mode", havingValue = "live")
public class LiveSageOneGateway implements SageOneGateway {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int LINE_TYPE_ACCOUNT = 1;
    private final RestClient http;
    private final String url;
    private final String apiKey;

    public LiveSageOneGateway(@Value("${cims.sage-one.url:https://accounting.sageone.co.za/api/2.0.0}") String url,
                              @Value("${cims.sage-one.api-key:}") String apiKey) {
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        f.setReadTimeout(Duration.ofSeconds(60));
        this.http = tz.co.msingi.cims.common.web.Json2Http.builder().requestFactory(f).build();
        this.url = url.replaceAll("/+$", "");
        this.apiKey = apiKey;
    }

    @Override
    public boolean isSimulated() {
        return false;
    }

    @Override
    public List<Named> companies(Login login) {
        return list(login, "Company/Get", false, "Name");
    }

    @Override
    public List<Named> accounts(Login login) {
        return list(login, "Account/Get", true, "Name");
    }

    @Override
    public List<Named> bankAccounts(Login login) {
        return list(login, "BankAccount/Get", true, "Name");
    }

    @Override
    public List<Named> taxTypes(Login login) {
        return list(login, "TaxType/Get", true, "Name");
    }

    @Override
    public List<Named> customers(Login login) {
        return list(login, "Customer/Get", true, "Name");
    }

    @Override
    public long saveCustomer(Login login, String name, String mobile, String email) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("Name", name);
        b.put("Active", true);
        if (mobile != null) b.put("Mobile", mobile);
        if (email != null) b.put("Email", email);
        return id(post(login, "Customer/Save", Map.of(), b));
    }

    @Override
    public long saveInvoice(Login login, Document d) {
        return id(post(login, "TaxInvoice/Save", Map.of("useSystemDocumentNumber", "true"), document(d)));
    }

    @Override
    public long saveCreditNote(Login login, Document d) {
        return id(post(login, "CustomerReturn/Save", Map.of("useSystemDocumentNumber", "true"), document(d)));
    }

    @Override
    public long saveReceipt(Login login, Receipt r) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("CustomerId", r.customerId());
        b.put("BankAccountId", r.bankAccountId());
        b.put("Date", r.date().toString());
        b.put("Reference", cut(r.reference(), 100));
        b.put("Description", cut(r.description(), 100));
        b.put("Total", money(r.total()));
        return id(post(login, "CustomerReceipt/Save", Map.of("useSystemDocumentNumber", "true"), b));
    }

    private static Map<String, Object> document(Document d) {
        List<Map<String, Object>> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Line l : d.lines()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("LineType", LINE_TYPE_ACCOUNT);
            m.put("SelectionId", l.accountId());
            m.put("Description", cut(l.description(), 100));
            m.put("Quantity", 1);
            m.put("UnitPriceExclusive", money(l.amount()));
            m.put("UnitPriceInclusive", money(l.amount()));
            if (l.taxTypeId() != null) m.put("TaxTypeId", l.taxTypeId());
            lines.add(m);
            total = total.add(l.amount());
        }
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("CustomerId", d.customerId());
        b.put("Date", d.date().toString());
        b.put("DueDate", d.date().toString());
        b.put("Reference", cut(d.reference(), 100));
        b.put("Message", cut(d.description(), 8000));
        b.put("Inclusive", false);
        b.put("Total", money(total));
        b.put("Lines", lines);
        return b;
    }

    // ------------------------------------------------------------------ HTTP

    private List<Named> list(Login login, String path, boolean company, String nameField) {
        List<Named> out = new ArrayList<>();
        for (int skip = 0; skip < 20_000; skip += 100) {
            JsonNode n = get(login, path, company, Map.of("$top", "100", "$skip", String.valueOf(skip)));
            JsonNode results = n.has("Results") ? n.get("Results") : n;
            if (results == null || !results.isArray() || results.isEmpty()) break;
            for (JsonNode r : results) {
                if (r.has("Active") && !r.get("Active").asBoolean(true)) continue;
                out.add(new Named(r.get("ID").asLong(), r.path(nameField).asString("")));
            }
            if (results.size() < 100) break;
        }
        return out;
    }

    private JsonNode get(Login login, String path, boolean company, Map<String, String> params) {
        String uri = uri(path, company ? login.companyId() : null, params);
        return call(() -> http.get().uri(java.net.URI.create(uri)).headers(h -> auth(h, login)).accept(MediaType.APPLICATION_JSON)
                .exchange((req, res) -> answer(res.getStatusCode().value(), res.getBody().readAllBytes()), false));
    }

    private JsonNode post(Login login, String path, Map<String, String> params, Object body) {
        String uri = uri(path, login.companyId(), params);
        return call(() -> http.post().uri(java.net.URI.create(uri)).headers(h -> auth(h, login)).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON).body(body)
                .exchange((req, res) -> answer(res.getStatusCode().value(), res.getBody().readAllBytes()), false));
    }

    private String uri(String path, Long companyId, Map<String, String> params) {
        if (apiKey == null || apiKey.isBlank()) throw new Refused("Msingi's Sage One API key is not set on the server (CIMS_SAGE_ONE_API_KEY)");
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(url + "/" + path).queryParam("apikey", apiKey);
        if (companyId != null) b.queryParam("companyid", companyId);
        params.forEach(b::queryParam);
        return b.encode().build().toUriString();
    }

    private static void auth(HttpHeaders h, Login login) {
        h.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder().encodeToString((login.username() + ":" + login.password())
                .getBytes(StandardCharsets.UTF_8)));
    }

    private static JsonNode answer(int status, byte[] body) {
        JsonNode n;
        try {
            n = body.length == 0 ? JSON.nullNode() : JSON.readTree(body);
        } catch (Exception e) {
            n = JSON.getNodeFactory().stringNode(new String(body, StandardCharsets.UTF_8));
        }
        if (status == 401) throw new Refused("Sage One did not accept the user name and password (or the API key)");
        if (status >= 500) throw new Unreachable("Sage One answered " + status, null);
        if (status >= 400) throw new Refused("Sage One refused it (" + status + "): " + message(n));
        return n;
    }

    private static String message(JsonNode n) {
        String s = n.isString() ? n.asString() : n.has("Message") ? n.get("Message").asString() : n.toString();
        return cut(s.replaceAll("\\s+", " "), 300);
    }

    private static JsonNode call(java.util.function.Supplier<JsonNode> s) {
        try {
            return s.get();
        } catch (RestClientException e) {
            throw new Unreachable("Sage One could not be reached: " + e.getMessage(), e);
        }
    }

    private static long id(JsonNode n) {
        if (n == null || !n.has("ID")) throw new Unreachable("Sage One answered without the saved document's id", null);
        return n.get("ID").asLong();
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String cut(String s, int n) {
        return s == null ? null : s.length() <= n ? s : s.substring(0, n);
    }
}
