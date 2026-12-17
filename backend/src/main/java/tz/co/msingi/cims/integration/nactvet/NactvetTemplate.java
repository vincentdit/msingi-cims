package tz.co.msingi.cims.integration.nactvet;

import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Background;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Candidate;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Sitting;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * NACTVET's applicant upload template (the {@code particulars} of NACTVET's upload API, as NOAS sends them): the same fields
 * go to NACTVET by API and into the file the admissions office uploads on the NACTVET portal. Field names are exactly as
 * NACTVET spells them, including {@code impairement}; other sittings go in lists and the teaching qualifications in
 * {@code teaching_qualification_necta}; gender is Male or Female. b149, as NACTVET's own sample (admission.php): the date of birth
 * is day-month-year ({@code 7-09-2005}); the form four and form six index numbers go as they are, with their year in
 * {@code form_four_year} and {@code form_six_year}; the other sittings, which have no year field, carry it ({@code S9999/0045/2020}).
 */
public final class NactvetTemplate {

    public static final DateTimeFormatter DOB = DateTimeFormatter.ofPattern("d-MM-yyyy", Locale.ROOT);

    /** The teaching qualifications NACTVET asks for, in its order and spelling. */
    public static final List<String> TEACHING = List.of("DSEE", "GATCE", "DPPEE", "SDPEESM", "GATSCCE");

    /** The particulars fields of the API, in NACTVET's order. */
    public static final List<String> PARTICULARS = List.of("firstname", "secondname", "surname", "DOB", "gender", "impairement",
            "form_four_indexnumber", "form_four_year", "other_form_four_indexnumber", "form_six_indexnumber", "form_six_year",
            "other_form_six_indexnumber",
            "NTA4_reg", "NTA4_grad_year", "NTA5_reg", "NTA5_grad_year", "teaching_qualification_necta",
            "email_address", "mobile_number", "address", "region", "district", "nationality",
            "next_kin_name", "next_kin_address", "next_kin_email_address", "next_kin_phone", "next_kin_region", "next_kin_relation");

    /** The columns of the file for the NACTVET portal: the particulars, lists joined with "; " and each teaching qualification in two columns. */
    public static final List<String> FIELDS;

    static {
        List<String> f = new ArrayList<>();
        for (String k : PARTICULARS) {
            if (k.equals("teaching_qualification_necta")) TEACHING.forEach(t -> { f.add(t + "_index_number"); f.add(t + "_year"); });
            else f.add(k);
        }
        FIELDS = List.copyOf(f);
    }

    private NactvetTemplate() {
    }

    /** b146: one programme's upload as api/upload takes it (the list sent wraps it): the heading, then each applicant's particulars. */
    public static Map<String, Object> batch(NactvetGateway.Heading heading, List<Candidate> candidates, String authorization) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("authorization", authorization);
        h.put("intake", heading.intake());
        h.put("programme_id", heading.programmeId());
        h.put("application_year", heading.applicationYear());
        h.put("level", heading.level());
        h.put("payment_reference_number", heading.paymentReference());
        Map<String, Object> batch = new LinkedHashMap<>();
        batch.put("heading", h);
        batch.put("students", candidates.stream().map(c -> Map.of("particulars", particulars(c))).toList());
        return batch;
    }

    /**
     * b395: the error correction's batch: as the upload, with the intake as NACTVET's own Postman request for it writes it (SEPT, and
     * MAR for March), not as the upload takes it (SEPTEMBER).
     */
    public static Map<String, Object> correctionBatch(NactvetGateway.Heading heading, List<Candidate> candidates, String authorization) {
        Map<String, Object> batch = batch(heading, candidates, authorization);
        @SuppressWarnings("unchecked")
        Map<String, Object> h = (Map<String, Object>) batch.get("heading");
        h.put("intake", LiveNactvetGateway.feedbackIntake(heading.intake()));
        return batch;
    }

    /** One applicant's particulars as the upload API takes them, every field present (empty when unknown), in {@link #PARTICULARS} order. */
    public static Map<String, Object> particulars(Candidate c) {
        Background b = c.background() == null ? Background.NONE : c.background();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("firstname", nz(c.firstName()));
        m.put("secondname", nz(c.middleName()));
        m.put("surname", nz(c.surname()));
        m.put("DOB", c.dateOfBirth() == null ? "" : c.dateOfBirth().format(DOB));
        m.put("gender", gender(c.sex()));
        m.put("impairement", b.disability() == null || b.disability().isBlank() ? "None" : b.disability().trim());
        m.put("form_four_indexnumber", bare(c.indexNumber()));
        m.put("form_four_year", year(c.examYear() != null ? c.examYear() : yearIn(c.indexNumber())));
        m.put("other_form_four_indexnumber", b.otherFormFour().stream().map(x -> withYear(x.indexNumber(), x.year())).filter(x -> !x.isEmpty()).toList());
        m.put("form_six_indexnumber", bare(b.formSixIndex()));
        m.put("form_six_year", year(b.formSixYear() != null ? b.formSixYear() : yearIn(b.formSixIndex())));
        m.put("other_form_six_indexnumber", b.otherFormSix().stream().map(x -> withYear(x.indexNumber(), x.year())).filter(x -> !x.isEmpty()).toList());
        m.put("NTA4_reg", nz(b.nta4Reg()));
        m.put("NTA4_grad_year", year(b.nta4Year()));
        m.put("NTA5_reg", nz(b.nta5Reg()));
        m.put("NTA5_grad_year", year(b.nta5Year()));
        Map<String, Object> teaching = new LinkedHashMap<>();
        for (String t : TEACHING) {
            Sitting x = b.teaching().get(t);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("index_number", x == null ? "" : nz(x.indexNumber()));
            one.put("year", x == null ? "" : year(x.year()));
            teaching.put(t, one);
        }
        m.put("teaching_qualification_necta", teaching);
        m.put("email_address", nz(b.email()));
        m.put("mobile_number", phone(c.phone()));
        m.put("address", nz(b.address()));
        m.put("region", nz(b.region()));
        m.put("district", nz(b.district()));
        m.put("nationality", nationality(c.nationality()));
        m.put("next_kin_name", nz(b.nextOfKinName()));
        m.put("next_kin_address", nz(b.nextOfKinAddress()));
        m.put("next_kin_email_address", nz(b.nextOfKinEmail()));
        m.put("next_kin_phone", phone(b.nextOfKinPhone()));
        m.put("next_kin_region", nz(b.nextOfKinRegion()));
        m.put("next_kin_relation", nz(b.nextOfKinRelation()));
        return m;
    }

    /** The same particulars as one row of the portal file, in {@link #FIELDS} order. */
    @SuppressWarnings("unchecked")
    public static List<Object> row(Candidate c) {
        List<Object> row = new ArrayList<>();
        particulars(c).forEach((k, v) -> {
            if (v instanceof List<?> l) row.add(String.join("; ", (List<String>) l));
            else if (v instanceof Map<?, ?> t) t.values().forEach(one -> row.addAll(((Map<String, Object>) one).values()));
            else row.add(v);
        });
        return row;
    }

    /**
     * An index number as NACTVET writes it, with its year: {@code S9999/0045} sat in 2020 is {@code S9999/0045/2020}. A number
     * that already ends in a year, or with no year known, is sent as it is.
     */
    public static String withYear(String index, Integer year) {
        String i = nz(index);
        if (i.isEmpty() || year == null) return i;
        String[] parts = i.split("/");
        if (parts.length >= 3 && parts[parts.length - 1].trim().matches("\\d{4}")) return i;
        return i + "/" + year;
    }

    /** b149: an index number without a year at its end ({@code S9999/0045/2020} is {@code S9999/0045}); the year goes in its own field. */
    public static String bare(String index) {
        String i = nz(index);
        String[] parts = i.split("/");
        if (parts.length >= 3 && parts[parts.length - 1].trim().matches("\\d{4}")) return i.substring(0, i.lastIndexOf('/')).trim();
        return i;
    }

    /** The year at the end of an index number ({@code S9999/0045/2020}), or null. */
    static Integer yearIn(String index) {
        String i = nz(index);
        String[] parts = i.split("/");
        return parts.length >= 3 && parts[parts.length - 1].trim().matches("\\d{4}") ? Integer.valueOf(parts[parts.length - 1].trim()) : null;
    }

    /** b151: a phone as NACTVET's sample writes it, 0 and nine digits ({@code 255700864712} is {@code 0700864712}). */
    public static String phone(String p) {
        String d = nz(p).replaceAll("[^0-9]", "");
        if (d.length() == 12 && d.startsWith("255")) return "0" + d.substring(3);
        if (d.length() == 9) return "0" + d;
        return d.isEmpty() ? "" : d;
    }

    /** b151: Tanzania as NACTVET's sample writes it ("Tanzanian"); any other nationality as it is. */
    public static String nationality(String n) {
        String x = nz(n);
        return switch (x.toUpperCase(Locale.ROOT)) {
            case "TANZANIA", "TANZANIAN", "TZ", "TZA", "MTANZANIA" -> "Tanzanian";
            default -> x;
        };
    }

    /** M or F as NACTVET writes it: Male or Female. */
    public static String gender(String sex) {
        if (sex == null) return "";
        return switch (sex.trim().toUpperCase(Locale.ROOT)) {
            case "M", "MALE" -> "Male";
            case "F", "FEMALE" -> "Female";
            default -> sex.trim();
        };
    }

    private static String year(Integer y) {
        return y == null ? "" : String.valueOf(y);
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }
}
