package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.document.HtmlTemplate;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.quality.standards.StandardsAssessmentService.Assessment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * What a college hands NACTVET's auditors (b135): the self-assessment report as a PDF (scores per criterion, the action plan,
 * governance and quality assurance, every checklist item with its evidence) and an evidence pack: a ZIP with the report, the
 * annual returns workbook and every file CIMS holds as evidence (checklist items, approved documents, minutes, terms of reference,
 * internal audit reports, external examiners' reports, employers' feedback; b139: research, links, facility checks, documents for
 * trainees, other income and QA fee receipts), with an index.
 */
@Service
@RequiredArgsConstructor
public class StandardsEvidencePack {

    private static final HtmlTemplate TEMPLATE = HtmlTemplate.classpath("templates/standards-report.html");
    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);
    private static final Pattern HEX = Pattern.compile("#[0-9A-Fa-f]{6}");
    static final Map<String, String> STATE = Map.of("MET", "Met", "PARTLY", "Partly met", "NOT_MET", "Not met", "NA", "Not applicable", "OPEN", "Not assessed");

    private final StandardsAssessmentService assessments;
    private final StandardsEvidenceService evidence;
    private final AnnualReturnsService returns;
    private final TenantRepository tenants;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record PackFile(String fileName, String contentType, byte[] data) {
    }

    @Transactional
    public PackFile report(Long id) {
        Assessment a = assessments.get(id);
        byte[] pdf = pdf(a);
        audit.record("STANDARDS_REPORT_EXPORTED", "StandardsAssessment", id, Map.of("title", a.title()));
        return new PackFile(slug(a.title()) + ".pdf", "application/pdf", pdf);
    }

    /** The report, the annual returns workbook and every evidence file, with an index of what each file evidences. */
    @Transactional
    public PackFile zip(Long id) {
        Assessment a = assessments.get(id);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        List<String[]> index = new ArrayList<>();
        Set<String> used = new HashSet<>();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            put(z, used, index, "00 Self-assessment report.pdf", pdf(a), "Self-assessment report", a.title());
            try {
                var years = returns.years();
                if (!years.isEmpty()) {
                    Object current = years.stream().filter(y -> Boolean.TRUE.equals(y.get("current"))).map(y -> y.get("id")).findFirst()
                            .orElse(years.get(0).get("id"));
                    var w = returns.workbook(((Number) current).longValue());
                    put(z, used, index, "01 " + w.fileName(), w.data(), "Annual returns", "Section 1.2.7");
                }
            } catch (RuntimeException e) {
                index.add(new String[]{"(annual returns)", "Annual returns", "Not included: " + e.getMessage()});
            }
            for (Map<String, Object> r : jdbc.queryForList("""
                    select code, statement, file_name, data from standards_assessment_items where assessment_id = ? and data is not null order by criterion, code""", id)) {
                put(z, used, index, "evidence/" + r.get("code") + " " + r.get("file_name"), (byte[]) r.get("data"), "Checklist item " + r.get("code"),
                        (String) r.get("statement"));
            }
            files(z, used, index, """
                    select kind as a, title as b, approved_on as c, file_name, data from governance_documents where data is not null order by kind, approved_on desc""",
                    "governance/documents/", "Approved document");
            files(z, used, index, """
                    select coalesce(c.name, 'Governing Board') as a, coalesce(m.minute_ref, '') as b, m.held_on as c, m.file_name, m.data
                    from governance_meetings m left join governance_committees c on c.id = m.committee_id where m.data is not null order by 1, m.held_on""",
                    "governance/minutes/", "Minutes");
            files(z, used, index, """
                    select name as a, 'terms of reference' as b, established_on as c, file_name, data from governance_committees where data is not null order by name""",
                    "governance/committees/", "Terms of reference");
            files(z, used, index, """
                    select scope as a, coalesce(lead_auditor, '') as b, audited_on as c, file_name, data from qa_audits where data is not null order by audited_on""",
                    "quality-assurance/internal-audits/", "Internal audit report");
            files(z, used, index, """
                    select x.full_name as a, r.academic_year as b, r.received_on as c, r.file_name, r.data from external_examiner_reports r
                    join external_examiners x on x.id = r.examiner_id where r.data is not null order by r.received_on""",
                    "examinations/external-examiners/", "External examiner's report");
            files(z, used, index, """
                    select employer_name as a, channel as b, received_on as c, file_name, data from employer_feedback where data is not null order by received_on""",
                    "employers/", "Employer feedback");
            // b139 (staff appraisals stay out: they are personal)
            files(z, used, index, """
                    select title as a, kind as b, started_on as c, file_name, data from research_projects where data is not null order by started_on""",
                    "research/projects/", "Research or innovation project");
            files(z, used, index, """
                    select partner as a, kind as b, signed_on as c, file_name, data from industry_links where data is not null order by signed_on""",
                    "research/links/", "Link with industry or the community");
            files(z, used, index, """
                    select kind as a, outcome as b, checked_on as c, file_name, data from facility_checks where data is not null order by checked_on""",
                    "facilities/checks/", "Facility check");
            files(z, used, index, """
                    select kind as a, title as b, issued_on as c, file_name, data from trainee_documents where data is not null order by kind""",
                    "trainees/documents/", "Document for trainees");
            files(z, used, index, """
                    select source as a, description as b, received_on as c, file_name, data from other_income where data is not null order by received_on""",
                    "finance/other-income/", "Income beyond fees");
            files(z, used, index, """
                    select coalesce(reference, 'QA fee') as a, (select y.code from academic_years y where y.id = q.academic_year_id) as b, paid_on as c,
                           file_name, data from qa_fee_payments q where data is not null order by paid_on""",
                    "finance/qa-fee/", "NACTVET QA fee receipt");
            StringBuilder csv = new StringBuilder("File,What it is,Detail\r\n");
            for (String[] row : index) csv.append(csv(row[0])).append(',').append(csv(row[1])).append(',').append(csv(row[2])).append("\r\n");
            put(z, used, null, "index.csv", csv.toString().getBytes(StandardCharsets.UTF_8), null, null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        audit.record("STANDARDS_EVIDENCE_EXPORTED", "StandardsAssessment", id, Map.of("title", a.title(), "files", index.size()));
        return new PackFile(slug(a.title()) + " evidence.zip", "application/zip", bytes.toByteArray());
    }

    private void files(ZipOutputStream z, Set<String> used, List<String[]> index, String sql, String folder, String what) throws IOException {
        for (Map<String, Object> r : jdbc.queryForList(sql)) {
            String date = r.get("c") == null ? "" : r.get("c").toString().substring(0, Math.min(10, r.get("c").toString().length())) + " ";
            String detail = (r.get("a") + (r.get("b") == null || r.get("b").toString().isBlank() ? "" : ", " + r.get("b"))).trim();
            put(z, used, index, folder + date + clean(String.valueOf(r.get("a")), 60) + " - " + r.get("file_name"), (byte[]) r.get("data"), what, detail);
        }
    }

    private static void put(ZipOutputStream z, Set<String> used, List<String[]> index, String name, byte[] data, String what, String detail) throws IOException {
        String path = unique(used, safePath(name));
        z.putNextEntry(new ZipEntry(path));
        z.write(data);
        z.closeEntry();
        if (index != null) index.add(new String[]{path, what, detail == null ? "" : detail});
    }

    /** Folders kept; each part cleaned of characters Windows refuses. */
    static String safePath(String name) {
        String[] parts = name.split("/");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) b.append('/');
            b.append(clean(parts[i], 120));
        }
        return b.toString();
    }

    static String clean(String s, int max) {
        String c = (s == null ? "file" : s).replaceAll("[\\\\:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").trim();
        if (c.isEmpty() || c.equals(".") || c.equals("..")) c = "file";
        return c.length() > max ? c.substring(0, max) : c;
    }

    static String unique(Set<String> used, String path) {
        String p = path;
        int n = 2;
        while (!used.add(p.toLowerCase(Locale.ROOT))) {
            int dot = path.lastIndexOf('.');
            p = dot > path.lastIndexOf('/') ? path.substring(0, dot) + " (" + n + ")" + path.substring(dot) : path + " (" + n + ")";
            n++;
        }
        return p;
    }

    private static String csv(String s) {
        String v = s == null ? "" : s;
        if (v.matches("^[=+\\-@].*")) v = "'" + v;   // no formulas when opened in a spreadsheet
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static String slug(String title) {
        return clean(title, 80);
    }

    // ------------------------------------------------------------------ the report

    byte[] pdf(Assessment a) {
        var tenant = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Object c = tenant.getBranding() == null ? null : tenant.getBranding().get("primaryColor");
        Map<String, String> v = new HashMap<>();
        v.put("title", a.title());
        v.put("institution", tenant.getName());
        v.put("primaryColor", c instanceof String s && HEX.matcher(s).matches() ? s : "#1F4E8C");
        v.put("status", "CLOSED".equals(a.status()) ? "Closed " + day(a.closedAt()) + (a.closedByName() == null ? "" : " by " + a.closedByName())
                : "Open since " + day(a.createdAt()) + (a.refreshedAt() == null ? "" : "; measured " + day(a.refreshedAt())));
        v.put("generated", "Generated " + WHEN.format(OffsetDateTime.now().atZoneSameInstant(ZONE)) + " by " + CurrentUser.name());
        v.put("threshold", String.valueOf(StandardsAssessmentService.THRESHOLD));
        Map<String, String> m = new HashMap<>();

        long below = a.criteria().stream().filter(StandardsAssessmentService.CriterionScore::below).count();
        long open = a.items().stream().filter(i -> i.state() == null).count();
        long overdue = a.actions().stream().filter(StandardsAssessmentService.Action::overdue).count();
        m.put("tiles", "<table class=\"tiles\"><tr>"
                + tile("Overall", a.overall() == null ? "—" : a.overall() + "%", a.overall() != null && a.overall() < StandardsAssessmentService.THRESHOLD)
                + tile("Criteria below " + StandardsAssessmentService.THRESHOLD + "%", String.valueOf(below), below > 0)
                + tile("Items not assessed", String.valueOf(open), open > 0)
                + tile("Actions overdue", String.valueOf(overdue), overdue > 0) + "</tr></table>");

        StringBuilder cr = new StringBuilder("<table><thead><tr><th>Criterion</th><th class=\"r\">Score</th><th class=\"r\">Met</th><th class=\"r\">Partly</th>"
                + "<th class=\"r\">Not met</th><th class=\"r\">Not assessed</th><th class=\"r\">Actions</th></tr></thead><tbody>");
        for (var s : a.criteria()) {
            cr.append("<tr><td>").append(s.no()).append(". ").append(e(s.name())).append("</td><td class=\"r").append(s.below() ? " low" : "").append("\">")
                    .append(s.percent() == null ? "—" : s.percent() + "%").append("</td>").append(td(s.met())).append(td(s.partly())).append(td(s.notMet()))
                    .append(td(s.open())).append(td(s.actions())).append("</tr>");
        }
        m.put("criteria", cr.append("</tbody></table>").toString());

        if (a.actions().isEmpty()) m.put("actions", "<p>No actions recorded.</p>");
        else {
            StringBuilder ac = new StringBuilder("<table><thead><tr><th>Item</th><th>Action</th><th>Owner</th><th>Due</th><th>Status</th></tr></thead><tbody>");
            for (var x : a.actions()) {
                ac.append("<tr><td>").append(e(x.itemCode() == null ? "Criterion " + x.criterion() : x.itemCode())).append("</td><td>").append(e(x.action()))
                        .append(x.note() == null || x.note().isBlank() ? "" : "<br /><span class=\"muted\">" + e(x.note()) + "</span>").append("</td><td>")
                        .append(e(x.owner())).append("</td><td").append(x.overdue() ? " class=\"low\"" : "").append(">").append(x.dueOn() == null ? "" : e(DAY.format(x.dueOn())))
                        .append("</td><td>").append("DONE".equals(x.status()) ? "Done" + (x.doneOn() == null ? "" : " " + e(DAY.format(x.doneOn()))) : "Not done yet")
                        .append("</td></tr>");
            }
            m.put("actions", ac.append("</tbody></table>").toString());
        }

        var g = evidence.governance();
        var qa = evidence.qa();
        StringBuilder gv = new StringBuilder("<p>").append(g.boardMembers()).append(" Board member(s) serving; ").append(g.boardMeetings())
                .append(" Board meeting(s) in the last 12 months (at least ").append(g.minMeetings()).append(").");
        gv.append(qa.committeeId() == null ? " No quality assurance committee recorded." : " Quality assurance committee of " + qa.members() + " member(s)"
                + (qa.chairIsPrincipal() ? ", chaired by the Principal" : "") + "; " + qa.planDone() + " of " + qa.planItems() + " work plan activities done in "
                + qa.planYear() + "; " + qa.auditsThisYear() + " internal audit(s) this year, " + qa.openActions() + " action(s) not done yet.");
        gv.append("</p><table><thead><tr><th>Required committee</th><th>State</th><th class=\"r\">Members</th><th>Last meeting</th></tr></thead><tbody>");
        for (var x : g.committees()) {
            gv.append("<tr><td>").append(e(x.name())).append("</td><td>").append(e(state(x.state()))).append("</td>").append(td(x.members())).append("<td>")
                    .append(x.lastMeeting() == null ? "" : e(DAY.format(x.lastMeeting()))).append("</td></tr>");
        }
        gv.append("</tbody></table><h3>Approved documents</h3><table><thead><tr><th>Document</th><th>State</th><th>Detail</th></tr></thead><tbody>");
        for (var x : g.documents()) {
            gv.append("<tr><td>").append(e(x.name())).append(x.title() == null ? "" : "<br /><span class=\"muted\">" + e(x.title()) + "</span>").append("</td><td>")
                    .append(e(state(x.state()))).append("</td><td>").append(e(x.detail())).append("</td></tr>");
        }
        m.put("governance", gv.append("</tbody></table>").toString());

        StringBuilder it = new StringBuilder();
        for (var crit : StandardsChecklist.CRITERIA) {
            it.append("<h3>").append(crit.no()).append(". ").append(e(crit.name())).append("</h3><table><thead><tr><th style=\"width: 7%;\">Item</th>")
                    .append("<th style=\"width: 43%;\">Requirement</th><th style=\"width: 12%;\">Assessment</th><th>Evidence</th></tr></thead><tbody>");
            for (var x : a.items()) {
                if (x.criterion() != crit.no()) continue;
                it.append("<tr><td>").append(e(x.code())).append("</td><td>").append(e(x.statement())).append("<br /><span class=\"muted\">")
                        .append(e(x.reference())).append(x.auto() ? " · CIMS" : "").append("</span></td><td class=\"").append(x.state() == null ? "OPEN" : e(x.state()))
                        .append("\">").append(e(x.state() == null ? STATE.get("OPEN") : STATE.getOrDefault(x.state(), x.state()))).append("</td><td>").append(e(x.detail()))
                        .append(x.responsible() == null ? "" : "<br /><span class=\"muted\">Person responsible: " + e(x.responsible()) + "</span>")
                        .append(x.fileName() == null ? "" : "<br /><span class=\"muted\">File: evidence/" + e(x.code()) + " " + e(x.fileName()) + "</span>")
                        .append("</td></tr>");
            }
            it.append("</tbody></table>");
        }
        m.put("items", it.toString());
        return PdfRenderer.render(TEMPLATE.render(v, m), "standards self-assessment");
    }

    private static String state(String s) {
        return switch (s) {
            case "OK" -> "In place";
            case "WARNING" -> "To see to";
            default -> "Missing";
        };
    }

    private static String tile(String label, String value, boolean low) {
        return "<td><div class=\"label\">" + e(label) + "</div><div class=\"big" + (low ? " low" : "") + "\">" + e(value) + "</div></td>";
    }

    private static String td(int n) {
        return "<td class=\"r\">" + n + "</td>";
    }

    private static String day(OffsetDateTime t) {
        return t == null ? "" : DAY.format(t.atZoneSameInstant(ZONE));
    }

    private static String e(String s) {
        return HtmlTemplate.escape(s == null ? "" : s);
    }
}
