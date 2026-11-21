package tz.co.msingi.cims.platform.imports;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.ProgrammeCodes;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.function.Predicate;

/**
 * What to fix, for the person who uploaded a selections file (b129): the rows of the file as they were read, each with where its
 * applicant stands after the eligibility check and, in words, what to correct; the cells to look at are coloured. A second sheet
 * says, for each kind of problem, how many rows have it and how to fix it.
 */
@Service
@RequiredArgsConstructor
public class ToFixWorkbook {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    /** A kind of problem: how the reason reads, how to fix it and which columns of the file it is about. */
    record Group(String name, Predicate<String> matches, String fix, List<String> columns) {
    }

    static final String CORRECTED = "Corrected by CIMS";

    /** In the order they are tried; the last catches the rest. The same groups as Selected by other bodies shows. */
    static final List<Group> GROUPS = List.of(
            new Group(CORRECTED, t -> t.matches(".*found at NECTA as .*: corrected$"),
                    "CIMS found the results under another number, year or examination and corrected the applicant. Nothing to do in CIMS;"
                            + " correct your own records and tell the selecting body.", List.of("indexnumber", "examyear", "teacherexam", "teacherindexnumber", "teacherexamyear")),
            new Group("Form Four not at NECTA", t -> t.startsWith("NECTA has no Form Four"),
                    "Check the Form Four index number (S0101/0023 or P0101/0023) and the year against the certificate. Correct them on the"
                            + " applicant (Admissions, Selected by other bodies) and check again.", List.of("indexnumber", "examyear")),
            new Group("Teacher certificate not at NECTA", t -> t.startsWith("NECTA has no teacher results") || t.matches("^NECTA has no .*(GATCE|GATSCEE|DSEE|DTE).*"),
                    "Check the teacher certificate (GATCE, GATSCEE, DSEE or DTE), its index number and its year against the certificate,"
                            + " then correct the qualification and check again.", List.of("teacherexam", "teacherindexnumber", "teacherexamyear")),
            new Group("Names differ from NECTA or NACTVET", t -> t.matches(".*not the applicant$"),
                    "The names in the file are not the names NECTA or NACTVET has for that number: confirm it is the same person. Usually the"
                            + " number belongs to someone else; correct the number, or the names when they were misspelt.",
                    List.of("firstname", "middlename", "surname", "indexnumber")),
            new Group("NECTA or NACTVET not reachable", t -> t.contains("could not be reached"),
                    "Nothing to correct: NECTA or NACTVET did not answer. Check again later.", List.of()),
            new Group("NTA award not at NACTVET", t -> t.startsWith("NACTVET has no NTA award"),
                    "Check the NTA registration number and the award year against the transcript or certificate, then correct the earlier"
                            + " award and check again.", List.of("ntaregistrationno", "ntaawardyear", "ntaawardlevel")),
            new Group("Wrong level for the programme", t -> t.startsWith("Not at your entry level"),
                    "The qualification is for another level than the programme's entry: check the programme the applicant was selected for"
                            + " with the selecting body.", List.of("programme", "ntaawardlevel")),
            new Group("Year missing", t -> t.contains("no year"),
                    "Add the year of the examination.", List.of("examyear", "acseeexamyear", "teacherexamyear", "ntaawardyear")),
            new Group("Form Four number missing", t -> t.startsWith("No Form Four index number"),
                    "Add the Form Four index number.", List.of("indexnumber")),
            new Group("Entry requirements not met", t -> true,
                    "The results do not meet the programme's entry requirements. Check the results were read from the right examination;"
                            + " otherwise tell the selecting body, who may place the applicant in another programme.", List.of("programme")));

    static Group group(String reason) {
        String t = reason.trim();
        return GROUPS.stream().filter(g -> g.matches().test(t)).findFirst().orElseThrow();
    }

    /** One application as it stands. */
    record App(String ref, String name, String index, String state, String reasons, String status, String file) {
    }

    /** A row of the file with its application, when one was made from it. */
    record Line(Map<String, String> row, App app) {
    }

    /** The file of an applied selections batch, every row, with what to fix. */
    @Transactional(readOnly = true)
    public byte[] forBatch(Long batchId) {
        List<Map<String, Object>> b = jdbc.queryForList("""
                select kind, status, batch_no, rows::text as rows, summary::text as summary from import_batches where id = ?""", batchId);
        if (b.isEmpty()) throw new NotFoundException("Import", batchId);
        if (!"SELECTIONS".equals(b.get(0).get("kind")) || !"APPLIED".equals(b.get(0).get("status"))) {
            throw new BusinessRuleException("NOT_APPLIED_SELECTIONS", "What to fix is made for a selections file once it is signed off.");
        }
        List<Line> lines = lines(batchId, (String) b.get(0).get("rows"), (String) b.get(0).get("batch_no"));
        return build(lines, false);
    }

    /** Every applicant of the window still to fix (not eligible, or not checked), from all its selections files. */
    @Transactional(readOnly = true)
    public byte[] forWindow(Long windowId) {
        List<Line> all = new ArrayList<>();
        for (Map<String, Object> b : jdbc.queryForList("""
                select id, batch_no, rows::text as rows from import_batches where kind = 'SELECTIONS' and status = 'APPLIED' and window_id = ?
                order by uploaded_at""", windowId)) {
            lines(((Number) b.get("id")).longValue(), (String) b.get("rows"), (String) b.get("batch_no")).stream()
                    .filter(l -> l.app() != null && !"ELIGIBLE".equals(l.app().state()) && !"WITHDRAWN".equals(l.app().status())).forEach(all::add);
        }
        return build(all, true);
    }

    // ----------------------------------------------------------------

    private List<Line> lines(Long batchId, String rowsJson, String batchNo) {
        List<Map<String, String>> rows = mapper.readValue(rowsJson, new TypeReference<List<Map<String, String>>>() {});
        List<App> apps = jdbc.query("""
                select ap.reference_no, concat_ws(' ', a.first_name, a.middle_name, a.surname) as name,
                       a.necta_index_number || coalesce('/' || a.necta_exam_year, '') as idx, ap.eligibility_check, ap.eligibility_reasons, ap.status
                from applications ap join applicants a on a.id = ap.applicant_id where ap.import_batch_id = ? order by ap.id""",
                (rs, i) -> new App(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), batchNo), batchId);
        List<Line> out = new ArrayList<>();
        if (apps.size() == rows.size()) {
            // the file is applied whole and in its order: row n made application n
            for (int i = 0; i < rows.size(); i++) out.add(new Line(rows.get(i), apps.get(i)));
            return out;
        }
        // otherwise by the Form Four number
        Map<String, App> byIndex = new HashMap<>();
        apps.forEach(a -> { if (a.index() != null) byIndex.putIfAbsent(a.index().replaceFirst("/\\d{4}$", "").toUpperCase(Locale.ROOT), a); });
        for (Map<String, String> r : rows) {
            String idx = Objects.toString(r.getOrDefault("indexnumber", r.get("formfourindexnumber")), "").toUpperCase(Locale.ROOT)
                    .replaceFirst("/\\d{4}$", "").trim();
            out.add(new Line(r, byIndex.get(idx)));
        }
        return out;
    }

    /** What the row's state means, in a few words. */
    static String status(App a) {
        if (a == null) return "Not found in CIMS";
        if ("WITHDRAWN".equals(a.status())) return "Withdrawn";
        if (a.state() == null) return "Not checked";
        return switch (a.state()) {
            case "ELIGIBLE" -> a.reasons() != null && !a.reasons().isBlank() ? "Eligible (corrected)" : "Eligible";
            case "NOT_ELIGIBLE" -> "Not eligible";
            case "PENDING" -> "Being checked";
            default -> a.state();
        };
    }

    /** What to fix, in words: each reason, then how to fix it. */
    static String toFix(App a) {
        if (a == null) return "No application was made from this row.";
        if (a.reasons() == null || a.reasons().isBlank()) {
            return a.state() == null ? "Check eligibility (Admissions, Selected by other bodies)." : "";
        }
        StringBuilder sb = new StringBuilder();
        Set<String> said = new LinkedHashSet<>();
        for (String r : a.reasons().split(" · ")) {
            if (r.isBlank()) continue;
            Group g = group(r);
            if (sb.length() > 0) sb.append("\n");
            sb.append("• ").append(r.trim());
            if (said.add(g.name())) sb.append(" → ").append(g.fix());
        }
        return sb.toString();
    }

    private byte[] build(List<Line> lines, boolean withFile) {
        // the file's columns, in the template's order, then any other column it had
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        Map<String, String> headings = new HashMap<>();
        SelectionTemplate.COLUMNS.forEach(c -> headings.put(c.key(), c.heading()));
        Set<String> present = new HashSet<>();
        lines.forEach(l -> l.row().forEach((k, v) -> { if (v != null && !k.startsWith("_")) present.add(k); }));
        SelectionTemplate.COLUMNS.forEach(c -> { if (present.contains(c.key())) keys.add(c.key()); });
        lines.forEach(l -> l.row().keySet().forEach(k -> { if (!k.startsWith("_") && present.contains(k)) keys.add(k); }));
        List<String> cols = new ArrayList<>(keys);

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = style(wb, IndexedColors.GREY_25_PERCENT, true, false);
            CellStyle wrap = style(wb, null, false, true);
            CellStyle red = style(wb, IndexedColors.ROSE, false, false);
            CellStyle amber = style(wb, IndexedColors.LIGHT_YELLOW, false, false);
            CellStyle green = style(wb, IndexedColors.LIGHT_GREEN, false, false);
            CellStyle grey = style(wb, IndexedColors.GREY_25_PERCENT, false, false);
            CellStyle redWrap = style(wb, IndexedColors.ROSE, false, true);
            CellStyle amberWrap = style(wb, IndexedColors.LIGHT_YELLOW, false, true);

            Sheet s = wb.createSheet("What to fix");
            List<String> header = new ArrayList<>(List.of("Row", "Status", "What to fix", "CIMS reference"));
            if (withFile) header.add(1, "File");
            int fixed = header.size();
            cols.forEach(k -> header.add(headings.getOrDefault(k, k)));
            Row h = s.createRow(0);
            for (int c = 0; c < header.size(); c++) {
                h.createCell(c).setCellValue(header.get(c));
                h.getCell(c).setCellStyle(head);
            }
            s.createFreezePane(fixed, 1);
            Map<String, Integer> counts = new LinkedHashMap<>();
            GROUPS.forEach(g -> counts.put(g.name(), 0));
            int stillToFix = 0, eligible = 0;
            int r = 1;
            for (Line l : lines) {
                Row x = s.createRow(r++);
                int c = 0;
                x.createCell(c++).setCellValue(Objects.toString(l.row().get("_row"), ""));
                if (withFile) x.createCell(c++).setCellValue(l.app() == null ? "" : l.app().file());
                String st = status(l.app());
                Cell sc = x.createCell(c++);
                sc.setCellValue(st);
                boolean bad = st.equals("Not eligible") || st.equals("Not found in CIMS");
                boolean corrected = st.equals("Eligible (corrected)");
                sc.setCellStyle(bad ? red : corrected ? amber : st.startsWith("Eligible") ? green : grey);
                if (st.startsWith("Eligible")) eligible++;
                else if (!st.equals("Withdrawn")) stillToFix++;
                Cell fc = x.createCell(c++);
                fc.setCellValue(toFix(l.app()));
                fc.setCellStyle(bad ? redWrap : corrected ? amberWrap : wrap);
                x.createCell(c++).setCellValue(l.app() == null ? "" : l.app().ref());
                // which columns the reasons are about
                Set<String> mark = new HashSet<>();
                boolean onlyCorrected = true;
                if (l.app() != null && l.app().reasons() != null) {
                    Set<String> seen = new HashSet<>();
                    for (String reason : l.app().reasons().split(" · ")) {
                        if (reason.isBlank()) continue;
                        Group g = group(reason);
                        if (seen.add(g.name())) counts.merge(g.name(), 1, Integer::sum);
                        if (!g.name().equals(CORRECTED)) onlyCorrected = false;
                        mark.addAll(g.columns());
                    }
                }
                for (String k : cols) {
                    Cell v = x.createCell(c++);
                    String val = l.row().get(k);
                    if (val != null) v.setCellValue(ProgrammeCodes.scrub(val));
                    if (mark.contains(k)) v.setCellStyle(onlyCorrected ? amber : red);
                }
            }
            s.setColumnWidth(0, 6 * 256);
            int c0 = 1;
            if (withFile) s.setColumnWidth(c0++, 15 * 256);
            s.setColumnWidth(c0++, 18 * 256);
            s.setColumnWidth(c0++, 70 * 256);
            s.setColumnWidth(c0, 22 * 256);
            Map<String, Integer> widths = new HashMap<>();
            SelectionTemplate.COLUMNS.forEach(col -> widths.put(col.key(), col.width()));
            for (int i = 0; i < cols.size(); i++) s.setColumnWidth(fixed + i, widths.getOrDefault(cols.get(i), 18) * 256);
            s.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(0, r - 1), 0, header.size() - 1));

            Sheet g = wb.createSheet("How to fix");
            Row gh = g.createRow(0);
            String[] gHead = {"Problem", "Rows", "How to fix it"};
            for (int i = 0; i < gHead.length; i++) {
                gh.createCell(i).setCellValue(gHead[i]);
                gh.getCell(i).setCellStyle(head);
            }
            int gr = 1;
            Row tot = g.createRow(gr++);
            tot.createCell(0).setCellValue("Rows in this file");
            tot.createCell(1).setCellValue(lines.size());
            Row el = g.createRow(gr++);
            el.createCell(0).setCellValue("Eligible");
            el.createCell(1).setCellValue(eligible);
            Row tf = g.createRow(gr++);
            tf.createCell(0).setCellValue("Still to fix or check");
            tf.createCell(1).setCellValue(stillToFix);
            gr++;
            for (Group grp : GROUPS) {
                int n = counts.get(grp.name());
                if (n == 0) continue;
                Row x = g.createRow(gr++);
                x.createCell(0).setCellValue(grp.name());
                x.createCell(1).setCellValue(n);
                Cell f = x.createCell(2);
                f.setCellValue(grp.fix());
                f.setCellStyle(wrap);
            }
            gr++;
            Row note = g.createRow(gr);
            Cell nc = note.createCell(0);
            nc.setCellValue("Correct applicants in CIMS (Admissions, Selected by other bodies) and check them again; uploading this file again"
                    + " would not replace them. Coloured cells are the ones the problem is about: red to correct, yellow corrected by CIMS.");
            nc.setCellStyle(wrap);
            g.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(gr, gr, 0, 2));
            note.setHeightInPoints(48);
            g.setColumnWidth(0, 36 * 256);
            g.setColumnWidth(1, 8 * 256);
            g.setColumnWidth(2, 90 * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static CellStyle style(Workbook wb, IndexedColors fill, boolean bold, boolean wrap) {
        CellStyle st = wb.createCellStyle();
        if (fill != null) {
            st.setFillForegroundColor(fill.getIndex());
            st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        if (bold) {
            Font f = wb.createFont();
            f.setBold(true);
            st.setFont(f);
        }
        if (wrap) {
            st.setWrapText(true);
            st.setVerticalAlignment(VerticalAlignment.TOP);
        }
        return st;
    }
}
