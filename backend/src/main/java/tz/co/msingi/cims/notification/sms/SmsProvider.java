package tz.co.msingi.cims.notification.sms;

import java.util.List;

/**
 * The Tanzanian SMS providers CIMS can send through, with the fields each one issues to an account holder and the addresses CIMS
 * uses unless others are entered in the Msingi console.
 * <p>The adapters follow each provider's published API as known when they were written (November 2026); confirm them against the
 * documents the provider gives with the account (NextSMS: nextsms.co.tz/api-docs, API v2; Beem: the developer portal) and correct the
 * addresses on the console page if they differ.
 */
public enum SmsProvider {

    // b223: an API token (API v2, newer accounts) or the account's username and password (API v1, user portal 1.9: DEVELOPER API shows Basic
    // authentication only); one or the other
    NEXTSMS("NextSMS", List.of(new Field("apiToken", "API token (API v2, if your account shows one)", true, "token"),
            new Field("username", "NextSMS username (API v1)", false, "login"), new Field("password", "NextSMS password (API v1)", true, "login")),
            "https://messaging-service.co.tz", null),
    BEEM("Beem Africa", List.of(new Field("apiKey", "API key", false, null), new Field("secretKey", "Secret key", true, null)),
            "https://apisms.beem.africa", "https://dlrapi.beem.africa");

    /**
     * One credential the provider issues; secret ones are stored encrypted and never shown again. b223: fields with a {@code choice} are
     * alternatives: the fields of one choice, all of them, are enough (NextSMS: a token, or a username and password).
     */
    public record Field(String name, String label, boolean secret, String choice) {
    }

    /** b223: what is still missing for the account to be switched on (labels), given the settings and secrets it has. */
    public List<String> missing(java.util.Map<String, String> plain, java.util.Map<String, String> secrets) {
        java.util.function.Predicate<Field> has = f -> f.secret() ? secrets.containsKey(f.name()) : plain.containsKey(f.name());
        List<String> always = fields.stream().filter(f -> f.choice() == null && !has.test(f)).map(Field::label).toList();
        java.util.Map<String, List<Field>> choices = new java.util.LinkedHashMap<>();
        fields.stream().filter(f -> f.choice() != null).forEach(f -> choices.computeIfAbsent(f.choice(), k -> new java.util.ArrayList<>()).add(f));
        if (choices.isEmpty() || choices.values().stream().anyMatch(fs -> fs.stream().allMatch(has))) return always;
        List<String> out = new java.util.ArrayList<>(always);
        out.add(String.join(", or ", choices.values().stream().map(fs -> String.join(" and ", fs.stream().map(Field::label).toList())).toList()));
        return out;
    }

    /** b223: when the fields of one choice are given, the others' are dropped (a new password replaces an old token, and so on). */
    public void keepOnlyChoiceGiven(java.util.Map<String, String> given, java.util.Map<String, String> plain, java.util.Map<String, String> secrets) {
        java.util.Set<String> givenChoices = new java.util.HashSet<>();
        for (Field f : fields) {
            String v = given.get(f.name());
            if (f.choice() != null && v != null && !v.isBlank()) givenChoices.add(f.choice());
        }
        if (givenChoices.size() != 1) return;
        for (Field f : fields) {
            if (f.choice() != null && !givenChoices.contains(f.choice())) {
                plain.remove(f.name());
                secrets.remove(f.name());
            }
        }
    }

    private final String label;
    private final List<Field> fields;
    private final String baseUrl;
    private final String reportUrl;

    SmsProvider(String label, List<Field> fields, String baseUrl, String reportUrl) {
        this.label = label;
        this.fields = fields;
        this.baseUrl = baseUrl;
        this.reportUrl = reportUrl;
    }

    public String label() {
        return label;
    }

    public List<Field> fields() {
        return fields;
    }

    public String defaultBaseUrl() {
        return baseUrl;
    }

    /** Where delivery reports are asked for, when the provider keeps them on a separate address (Beem). */
    public String defaultReportUrl() {
        return reportUrl;
    }
}
