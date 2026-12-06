package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.exams.ExamDtos.ComponentDto;
import tz.co.msingi.cims.exams.ExamDtos.OfferingView;
import tz.co.msingi.cims.exams.ExamDtos.ScoreCell;
import tz.co.msingi.cims.exams.ExamDtos.StudentRow;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * b214: a module's coursework the way NACTVET takes it.
 * <ul>
 *   <li>The CA upload workbook (.xls), laid out as NACTVET's "Insert Students Results to Excel" template: No., RegNum, ExamNum, Full Name,
 *       one column group per type with its weight in the module (Written (10.0%), Assignment (5.0%), Clinical (25.0%)), its items by
 *       NACTVET code (WR I, WR II ...; a group without numbered items is one column), and CWA(%). Each item holds its contribution:
 *       the mark out of 100 times the item's share of the module (75 on WR I worth 5% gives 3.75).</li>
 *   <li>Form 2, "Summary of Results for the Module" (PDF): the same columns with the CA total, coursework attendance and whether the
 *       student is cleared for the semester examination, and the examiner's signature lines.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class CaReportService {

    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    private static final String[] TYPE_HEADER = {"Written", "Oral", "Practical", "Clinical", "Assignment", "Project", "Field Work", "Logbook"};

    private final OfferingService offerings;
    private final JdbcTemplate jdbc;

    /** A column group: the CA components of one type, with their weight in the module. */
    record Group(String title, BigDecimal weight, List<ComponentDto> items, boolean numbered) {
    }

    /** What NACTVET needs about each student besides the marks. */
    record Extra(String regNum, String examNum, BigDecimal attendance, String programme) {
    }

    static List<Group> groups(OfferingView o) {
        Map<AssessmentComponent.Kind, List<ComponentDto>> byKind = new LinkedHashMap<>();
        for (AssessmentComponent.Kind k : List.of(AssessmentComponent.Kind.THEORY, AssessmentComponent.Kind.ASSIGNMENT, AssessmentComponent.Kind.PRACTICAL,
                AssessmentComponent.Kind.CLINICAL, AssessmentComponent.Kind.ORAL, AssessmentComponent.Kind.PROJECT, AssessmentComponent.Kind.FIELD_WORK,
                AssessmentComponent.Kind.LOGBOOK)) byKind.put(k, new ArrayList<>());
        List<ComponentDto> untyped = new ArrayList<>();
        for (ComponentDto c : o.components()) {
            if (c.category() != AssessmentComponent.Category.CA) continue;
            if (c.kind() == null) untyped.add(c);
            else byKind.get(c.kind()).add(c);
        }
        List<Group> out = new ArrayList<>();
        byKind.forEach((k, items) -> {
            if (items.isEmpty()) return;
            BigDecimal w = items.stream().map(ComponentDto::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean numbered = items.size() > 1 || items.stream().anyMatch(c -> c.code() != null && c.code().matches(".*\\s?[IVX]+$"));
            out.add(new Group(TYPE_HEADER[k.ordinal()], w, items, numbered));
        });
        if (!untyped.isEmpty()) {
            out.add(new Group("Coursework", untyped.stream().map(ComponentDto::weight).reduce(BigDecimal.ZERO, BigDecimal::add), untyped, true));
        }
        return out;
    }

    /** An item's contribution to the module total: mark / out-of x share of the module; 0 when absent, null when not marked. */
    static BigDecimal contribution(StudentRow r, ComponentDto c) {
        ScoreCell s = r.scores().get(c.id());
        if (s == null) return null;
        if (s.absent()) return BigDecimal.ZERO.setScale(2);
        if (s.score() == null) return null;
        return s.score().multiply(c.weight()).divide(c.maxScore(), 2, RoundingMode.HALF_UP);
    }

    /** b215: "Cleared for SE" when the coursework clears the student and the eligibility list (if any) does not bar them. */
    static String remark(StudentRow s) {
        if (Boolean.FALSE.equals(s.caCleared())) return "Not cleared for SE";
        if (Boolean.FALSE.equals(s.examEligible())) return "Not cleared for SE";
        if (Boolean.TRUE.equals(s.caCleared()) || Boolean.TRUE.equals(s.examEligible())) return "Cleared for SE";
        return "";
    }

    static String pct(BigDecimal w) {
        return w.setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private Map<Long, Extra> extras(OfferingView o) {
        Map<Long, Extra> out = new HashMap<>();
        if (o.rows().isEmpty()) return out;
        String ids = o.rows().stream().map(r -> String.valueOf(r.studentId())).distinct().collect(Collectors.joining(","));
        Map<Long, String> exam = new HashMap<>();
        jdbc.query("select student_id, max(exam_number) from nactvet_student_marks where semester_id = ? and student_id in (" + ids + ") group by student_id",
                rs -> { exam.put(rs.getLong(1), rs.getString(2)); }, o.semesterId());
        // b232: the college's own examination number where NACTVET has given none
        jdbc.query("select student_id, exam_no from exam_numbers where semester_id = ? and student_id in (" + ids + ")",
                rs -> { exam.putIfAbsent(rs.getLong(1), rs.getString(2)); }, o.semesterId());
        Map<Long, BigDecimal> cwa = new HashMap<>();
        String regs = o.rows().stream().map(r -> String.valueOf(r.moduleRegistrationId())).collect(Collectors.joining(","));
        jdbc.query("select module_registration_id, attendance_percent from exam_eligibility where offering_id = ? and module_registration_id in (" + regs + ")",
                rs -> { cwa.put(rs.getLong(1), rs.getBigDecimal(2)); }, o.id());
        Map<Long, String[]> st = new HashMap<>();
        jdbc.query("select s.id, coalesce(nullif(s.nactvet_reg_no, ''), s.registration_no), p.name from students s left join programmes p on p.id = s.programme_id where s.id in (" + ids + ")",
                rs -> { st.put(rs.getLong(1), new String[]{rs.getString(2), rs.getString(3)}); });
        for (StudentRow r : o.rows()) {
            String[] s = st.getOrDefault(r.studentId(), new String[]{r.registrationNo(), null});
            out.put(r.moduleRegistrationId(), new Extra(s[0], exam.get(r.studentId()), cwa.get(r.moduleRegistrationId()), s[1]));
        }
        return out;
    }

    private String institution() {
        return jdbc.queryForList("select name from tenants where id = ?", String.class, TenantContext.requireTenantId()).stream().findFirst().orElse("");
    }

    // ------------------------------------------------------------------ NACTVET's CA upload workbook

    @Transactional(readOnly = true)
    public byte[] caUpload(Long offeringId) {
        OfferingView o = offerings.get(offeringId);
        List<Group> groups = groups(o);
        Map<Long, Extra> extra = extras(o);
        try (Workbook wb = new HSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("CA");
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setAlignment(HorizontalAlignment.CENTER);
            Row title = sh.createRow(0);
            title.createCell(0).setCellValue("UPLOAD CONTINUOUS ASSESSMENT RESULTS TEMPLATE - NTA" + level(o) + "-" + o.academicYear() + "-"
                    + o.semesterName().toUpperCase(java.util.Locale.ROOT) + "-" + o.code().replace(" ", ""));
            title.getCell(0).setCellStyle(head);
            Row h1 = sh.createRow(1), h2 = sh.createRow(2);
            String[] fixed = {"No.", "RegNum", "ExamNum", "Full Name"};
            for (int i = 0; i < fixed.length; i++) {
                cell(h1, i, fixed[i], head);
                cell(h2, i, "", head);
            }
            int col = fixed.length;
            for (Group g : groups) {
                int first = col;
                cell(h1, col, g.title() + " (" + pct(g.weight()) + ")", head);
                for (ComponentDto c : g.items()) {
                    if (col > first) cell(h1, col, "", head);
                    cell(h2, col, g.numbered() ? nz(c.code()) : "", head);
                    col++;
                }
                if (col - first > 1) sh.addMergedRegion(new CellRangeAddress(1, 1, first, col - 1));
            }
            cell(h1, col, "CWA(%)", head);
            cell(h2, col, "", head);
            int r = 3, n = 1;
            for (StudentRow s : o.rows()) {
                Extra e = extra.get(s.moduleRegistrationId());
                Row row = sh.createRow(r++);
                row.createCell(0).setCellValue(n++);
                row.createCell(1).setCellValue(nz(e == null ? s.registrationNo() : e.regNum()));
                row.createCell(2).setCellValue(nz(e == null ? null : e.examNum()));
                row.createCell(3).setCellValue(s.name());
                int c = fixed.length;
                for (Group g : groups) {
                    for (ComponentDto item : g.items()) {
                        BigDecimal v = contribution(s, item);
                        Cell cl = row.createCell(c++);
                        if (v != null) cl.setCellValue(v.doubleValue());
                    }
                }
                if (e != null && e.attendance() != null) row.createCell(c).setCellValue(e.attendance().setScale(1, RoundingMode.HALF_UP).doubleValue());
            }
            for (int i = 0; i <= col; i++) sh.autoSizeColumn(i);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Could not write the CA workbook", ex);
        }
    }

    private static void cell(Row row, int col, String text, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(text);
        c.setCellStyle(style);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private String level(OfferingView o) {
        return jdbc.queryForList("select nta_level from modules where id = ?", Short.class, o.moduleId()).stream().findFirst().map(String::valueOf).orElse("");
    }

    // ------------------------------------------------------------------ Form 2: Summary of Results for the Module

    @Transactional(readOnly = true)
    public byte[] form2(Long offeringId) {
        OfferingView o = offerings.get(offeringId);
        List<Group> groups = groups(o);
        Map<Long, Extra> extra = extras(o);
        String fields = o.rows().stream().map(r -> extra.get(r.moduleRegistrationId())).filter(e -> e != null && e.programme() != null)
                .map(Extra::programme).distinct().collect(Collectors.joining("; "));
        String now = ZonedDateTime.now(ZONE).format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm"));
        int items = groups.stream().mapToInt(g -> g.items().size()).sum();
        StringBuilder h = new StringBuilder();
        h.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><style>")
                .append("@page{size:A4 landscape;margin:12mm}body{font-family:sans-serif;font-size:9pt}h1{font-size:12pt;text-align:center;margin:0}")
                .append("h2{font-size:10.5pt;text-align:center;margin:2pt 0 6pt}.m{text-align:center;margin:1pt 0}")
                .append("table{border-collapse:collapse;width:100%;margin-top:8pt}th,td{border:0.6pt solid #444;padding:2pt 3pt}th{background:#eee;font-size:8pt}")
                .append("td.n{text-align:right}.sig{margin-top:18pt;line-height:2}</style></head><body>")
                .append("<h1>").append(x(institution())).append("</h1><h2>Summary of Results for the Module</h2>")
                .append("<p class=\"m\">NTA Level: ").append(x(level(o))).append(" &#160; Field of Study: ").append(x(fields)).append("</p>")
                .append("<p class=\"m\">Year of Study: ").append(x(o.academicYear())).append(" &#160; ").append(x(o.semesterName()))
                .append(" &#160; Printed on: ").append(x(now)).append("</p>")
                .append("<p class=\"m\">Module Title: ").append(x(o.title())).append(" &#160; Module Code: ").append(x(o.code())).append("</p>")
                .append("<table><thead><tr><th rowspan=\"2\">S/N</th><th rowspan=\"2\">Name of Candidate</th><th rowspan=\"2\">Reg. No.</th>");
        for (Group g : groups) {
            h.append("<th colspan=\"").append(g.items().size()).append("\">").append(x(g.title())).append(" (").append(pct(g.weight())).append(")</th>");
        }
        h.append("<th rowspan=\"2\">Total Marks (").append(pct(o.caWeight())).append(")</th><th rowspan=\"2\">Course Work Attendance (%)</th><th rowspan=\"2\">Remarks</th></tr><tr>");
        for (Group g : groups) for (ComponentDto c : g.items()) h.append("<th>").append(x(g.numbered() ? nz(c.code()) : "")).append("</th>");
        h.append("</tr></thead><tbody>");
        int n = 1;
        for (StudentRow s : o.rows()) {
            Extra e = extra.get(s.moduleRegistrationId());
            h.append("<tr><td class=\"n\">").append(n++).append(".</td><td>").append(x(s.name())).append("</td><td>")
                    .append(x(e == null ? s.registrationNo() : e.regNum())).append("</td>");
            for (Group g : groups) for (ComponentDto c : g.items()) {
                BigDecimal v = contribution(s, c);
                h.append("<td class=\"n\">").append(v == null ? "" : v.stripTrailingZeros().toPlainString()).append("</td>");
            }
            h.append("<td class=\"n\">").append(s.caTotal() == null ? "" : s.caTotal().stripTrailingZeros().toPlainString()).append("</td>")
                    .append("<td class=\"n\">").append(e == null || e.attendance() == null ? "" : e.attendance().setScale(1, RoundingMode.HALF_UP).toPlainString()).append("</td>")
                    .append("<td>").append(x(remark(s))).append("</td></tr>");
        }
        if (o.rows().isEmpty()) h.append("<tr><td colspan=\"").append(items + 6).append("\">No students registered.</td></tr>");
        h.append("</tbody></table><div class=\"sig\">Signature of Examiner: ..............................<br/>Name of Examiner: ..............................<br/>")
                .append("Date: ..............................</div></body></html>");
        return PdfRenderer.render(h.toString(), "Form 2 " + o.code());
    }

    private static String x(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
