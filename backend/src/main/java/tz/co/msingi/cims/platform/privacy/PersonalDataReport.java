package tz.co.msingi.cims.platform.privacy;

import tz.co.msingi.cims.common.document.PdfRenderer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b216: "Download my data" as a readable PDF: what CIMS holds about the signed-in person, section by section (account, application,
 * qualifications, student record, invoices, messages, requests), with plain labels and dates instead of raw field names.
 */
final class PersonalDataReport {

    private static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);

    /** Section titles, in the order of the export. */
    private static final Map<String, String> SECTIONS = new LinkedHashMap<>();
    /** Plain labels for the fields. */
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        SECTIONS.put("account", "Your account");
        SECTIONS.put("applicant", "Your application details");
        SECTIONS.put("qualifications", "Your qualifications");
        SECTIONS.put("applications", "Your applications");
        SECTIONS.put("student", "Your student record");
        SECTIONS.put("invoices", "Your invoices");
        SECTIONS.put("textMessages", "Text messages sent to you (latest 200)");
        SECTIONS.put("emails", "Emails sent to you (latest 200)");
        SECTIONS.put("requests", "Your requests about your data");
        String[][] l = {
                {"username", "Username"}, {"full_name", "Full name"}, {"email", "Email"}, {"phone", "Phone"}, {"user_type", "Account type"},
                {"status", "Status"}, {"email_verified_at", "Email verified"}, {"created_at", "Created"}, {"first_name", "First name"},
                {"middle_name", "Middle name"}, {"surname", "Surname"}, {"sex", "Sex"}, {"date_of_birth", "Date of birth"},
                {"nationality", "Nationality"}, {"region", "Region"}, {"district", "District"}, {"postal_address", "Postal address"},
                {"disability", "Disability"}, {"next_of_kin_name", "Next of kin"}, {"next_of_kin_phone", "Next of kin's phone"},
                {"next_of_kin_relation", "Relation of next of kin"}, {"privacy_consent_at", "Privacy notice accepted"},
                {"privacy_notice_version", "Privacy notice version"}, {"type", "Type"}, {"index_number", "Index number"},
                {"exam_year", "Year"}, {"centre_name", "Centre"}, {"division", "Division"}, {"points", "Points"}, {"source", "Source"},
                {"verified", "Verified"}, {"reference_no", "Reference"}, {"window", "Admission window"}, {"submitted_at", "Submitted"},
                {"registration_no", "Registration number"}, {"programme", "Programme"}, {"year_of_study", "Year of study"},
                {"admitted_at", "Admitted"}, {"invoice_no", "Invoice"}, {"purpose", "Purpose"}, {"description", "Description"},
                {"total_amount", "Amount (TZS)"}, {"paid_amount", "Paid (TZS)"}, {"body", "Message"}, {"queued_at", "Sent"},
                {"subject", "Subject"}, {"requestNo", "Request"}, {"kind", "Kind"}, {"details", "Details"}, {"dueOn", "Answer due"},
                {"createdAt", "Made"}, {"response", "Answer"}, {"respondedAt", "Answered"}};
        for (String[] x : l) LABELS.put(x[0], x[1]);
    }

    private PersonalDataReport() {
    }

    static byte[] pdf(Map<String, Object> export, String institution, String person) {
        StringBuilder h = new StringBuilder("""
                <html><head><style>
                @page { size: A4; margin: 16mm 14mm; @bottom-right { content: "Page " counter(page) " of " counter(pages); font: 8pt sans-serif; color: #666; } }
                body { font-family: sans-serif; font-size: 9pt; color: #0F1B2D; }
                h1 { font-size: 14pt; margin: 0; } h2 { font-size: 11pt; margin: 14pt 0 4pt 0; padding-bottom: 2pt; border-bottom: 1.5pt solid #1F4E8C; color: #1F4E8C; }
                .sub { color: #4A5568; margin: 2pt 0 8pt 0; }
                table { width: 100%; border-collapse: collapse; } td, th { padding: 3pt 4pt; vertical-align: top; text-align: left; }
                table.kv td.k { width: 35%; color: #4A5568; } table.kv tr { border-bottom: 0.5pt solid #E2E8F0; }
                table.list th { background: #EEF2F7; font-weight: bold; border-bottom: 1pt solid #CBD5E0; } table.list td { border-bottom: 0.5pt solid #E2E8F0; }
                .none { color: #718096; font-style: italic; } td.d { white-space: nowrap; } td.n { text-align: right; white-space: nowrap; } .note { margin-top: 14pt; color: #4A5568; font-size: 8pt; }
                </style></head><body>""");
        h.append("<h1>").append(x(institution)).append("</h1>")
                .append("<div class=\"sub\">Personal data held about ").append(x(person)).append(" · produced ")
                .append(x(value("generatedAt", export.get("generatedAt")))).append("</div>");
        for (Map.Entry<String, String> s : SECTIONS.entrySet()) {
            if (!export.containsKey(s.getKey())) continue;
            Object v = export.get(s.getKey());
            h.append("<h2>").append(x(s.getValue())).append("</h2>");
            if (v instanceof Map<?, ?> m) keyValues(h, m);
            else if (v instanceof Collection<?> c) list(h, c);
            else h.append("<p class=\"none\">Nothing recorded.</p>");
        }
        h.append("<p class=\"note\">This is everything the college keeps about you in CIMS, as at the time above. To ask for a correction, for your details ")
                .append("to be erased, or to object to how they are used, use Make a request on your profile; the college answers within 30 days.</p>")
                .append("</body></html>");
        return PdfRenderer.render(h.toString(), "Personal data");
    }

    private static void keyValues(StringBuilder h, Map<?, ?> m) {
        h.append("<table class=\"kv\">");
        for (Map.Entry<?, ?> e : m.entrySet()) {
            String k = String.valueOf(e.getKey());
            h.append("<tr><td class=\"k\">").append(x(label(k))).append("</td><td>").append(x(value(k, e.getValue()))).append("</td></tr>");
        }
        h.append("</table>");
    }

    private static void list(StringBuilder h, Collection<?> c) {
        List<Map<?, ?>> rows = new ArrayList<>();
        for (Object o : c) if (o instanceof Map<?, ?> m) rows.add(m);
        if (rows.isEmpty()) {
            h.append("<p class=\"none\">None.</p>");
            return;
        }
        List<String> cols = new ArrayList<>();
        for (Object k : rows.get(0).keySet()) {
            String key = String.valueOf(k);
            if (LABELS.containsKey(key)) cols.add(key);   // the fields people read; internal ids are left out
        }
        h.append("<table class=\"list\"><tr>");
        for (String k : cols) h.append("<th>").append(x(label(k))).append("</th>");
        h.append("</tr>");
        for (Map<?, ?> r : rows) {
            h.append("<tr>");
            for (String k : cols) {
                boolean when = k.endsWith("_at") || k.endsWith("At") || k.endsWith("On");
                boolean money = k.endsWith("amount");
                h.append(when ? "<td class=\"d\">" : money ? "<td class=\"n\">" : "<td>").append(x(value(k, r.get(k)))).append("</td>");
            }
            h.append("</tr>");
        }
        h.append("</table>");
    }

    private static String label(String k) {
        String l = LABELS.get(k);
        if (l != null) return l;
        String s = k.replaceAll("([a-z])([A-Z])", "$1 $2").replace('_', ' ').toLowerCase(Locale.ENGLISH);
        return s.isEmpty() ? k : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String value(String key, Object v) {
        if (v == null || (v instanceof String s && s.isBlank())) return "—";
        if (v instanceof Boolean b) return b ? "Yes" : "No";
        if (v instanceof BigDecimal d) return key.endsWith("amount") ? String.format(Locale.ENGLISH, "%,.2f", d) : d.stripTrailingZeros().toPlainString();
        if (v instanceof Number n && key.endsWith("amount")) return String.format(Locale.ENGLISH, "%,.2f", n.doubleValue());
        if (key.equals("sex") && v instanceof String x) return "M".equals(x) ? "Male" : "F".equals(x) ? "Female" : x;
        if (v instanceof java.sql.Timestamp t) return key.equals("date_of_birth") ? DAY.format(t.toInstant().atZone(TZ)) : WHEN.format(t.toInstant().atZone(TZ));
        if (v instanceof java.sql.Date d) return DAY.format(d.toLocalDate());
        if (v instanceof OffsetDateTime t) return WHEN.format(t.atZoneSameInstant(TZ));
        if (v instanceof LocalDate d) return DAY.format(d);
        if (v instanceof TemporalAccessor t) return v.toString();
        if (v instanceof String s && s.matches("\\d{4}-\\d{2}-\\d{2}T.*")) {
            try {
                var t = OffsetDateTime.parse(s).atZoneSameInstant(TZ);
                return key.equals("date_of_birth") ? DAY.format(t) : WHEN.format(t);
            } catch (RuntimeException e) {
                return s;
            }
        }
        if (v instanceof String s && s.matches("\\d{4}-\\d{2}-\\d{2}")) return DAY.format(LocalDate.parse(s));
        String s = String.valueOf(v);
        return key.equals("status") || key.equals("user_type") || key.equals("kind") || key.equals("purpose")
                ? (s.charAt(0) + s.substring(1).toLowerCase(Locale.ENGLISH)).replace('_', ' ') : s;
    }

    private static String x(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
