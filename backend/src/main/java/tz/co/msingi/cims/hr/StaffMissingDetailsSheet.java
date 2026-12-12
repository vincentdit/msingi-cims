package tz.co.msingi.cims.hr;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b303: Human resources › Fill missing details. A short, tidy workbook with only the staff whose records lack gender, category or
 * employment: their name, number and job for reference (grey), the cells still to fill shaded red with drop-down lists, and the useful
 * extras (department, qualification, email, phone, a sign-in account). It goes back in through Human resources › Import: the import finds
 * the heading row under the title, matches each person by staff number and fills only the cells given.
 */
@Component
@RequiredArgsConstructor
public class StaffMissingDetailsSheet {

    /** One column: heading (read by the import), width, what to write, the drop-down list, and whether it is for reference only. */
    record Col(String heading, int width, String help, String list, boolean reference) {
    }

    static final List<Col> COLUMNS = List.of(
            new Col("S/N", 5, "", null, true),
            new Col("Staff no", 17, "Do not change: it matches the row to the person in CIMS.", null, true),
            new Col("Full name", 30, "For reference.", null, true),
            new Col("Job title", 26, "For reference.", null, true),
            new Col("Gender", 11, "Female or Male.", "gender", false),
            new Col("Category", 16, "Academic (tutors, lecturers, instructors), Administrative, Technical or Support.", "category", false),
            new Col("Employment", 14, "Permanent, Contract, Part-time or Volunteer. Contract also needs Contract ends.", "employment", false),
            new Col("Contract ends", 14, "yyyy-mm-dd, for a contract only.", null, false),
            new Col("Department", 30, "The person's department in CIMS.", "department", false),
            new Col("Highest qualification", 19, "The highest award the person holds.", "qualification", false),
            new Col("Specialisation", 22, "The subject of that award.", null, false),
            new Col("Email", 28, "The person's own address.", null, false),
            new Col("Phone", 15, "The person's own mobile, e.g. 0712345678.", null, false),
            new Col("Create sign-in account", 13, "Yes for a person who needs a CIMS account and has none: the username and a temporary password go by SMS and email.", "yesno", false),
            new Col("CIMS role", 26, "What the person does in CIMS; empty means Lecturer / Tutor for academic staff.", "role", false));

    /** Rows above the headings: title, explanation, legend, blank. */
    static final int HEADING_ROW = 4;

    private static final String NAVY = "1F3A5F", INK = "1F2937", GREY = "F1F3F6", GREY_TEXT = "4B5563", RED = "FDE2E1", RED_EDGE = "E5A3A0",
            LINE = "D0D5DD", HEAD = "E8EEF6", WHITE = "FFFFFF";

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public byte[] build() {
        Map<String, Object> inst = jdbc.queryForMap("select name, coalesce(nullif(btrim(short_name), ''), code) as short from tenants where id = cims_current_tenant()");
        List<String> departments = jdbc.queryForList("select name from departments where active and not placeholder order by name", String.class);
        List<String> qualifications = StaffService.QUALIFICATIONS.reversed().stream().map(StaffService::label).toList();
        List<String> roles = tz.co.msingi.cims.platform.users.RoleCatalog.assignable().stream()
                .filter(r -> !tz.co.msingi.cims.platform.users.StaffUserService.notSent(r.role())).map(r -> r.label()).toList();
        List<Map<String, Object>> staff = jdbc.queryForList("""
                select m.staff_no, m.full_name, m.job_title, m.gender, m.category, m.employment, m.contract_ends_on, d.name as department,
                       m.highest_qualification, m.specialisation, m.email, m.phone, m.user_id
                from staff_members m left join departments d on d.id = m.department_id
                where m.status = 'ACTIVE' and (m.gender is null or m.category is null or m.employment is null)
                order by m.staff_no nulls last, m.full_name""");

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet sheet = wb.createSheet("Missing details");
            Sheet help = wb.createSheet("How to fill");
            Sheet lists = wb.createSheet("Lists");
            String deptRange = list(lists, 0, departments), qualRange = list(lists, 1, qualifications), roleRange = list(lists, 2, roles);
            wb.setSheetVisibility(wb.getSheetIndex(lists), SheetVisibility.VERY_HIDDEN);

            int last = COLUMNS.size() - 1;
            sheet.setDisplayGridlines(false);
            for (int i = 0; i <= last; i++) sheet.setColumnWidth(i, COLUMNS.get(i).width() * 256);

            // the title band
            Row t = sheet.createRow(0);
            t.setHeightInPoints(30);
            cell(t, 0, inst.get("short") + " · Staff details to complete", st.title);
            for (int i = 1; i <= last; i++) cell(t, i, null, st.title);
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, last));
            Row s = sheet.createRow(1);
            s.setHeightInPoints(34);
            cell(s, 0, staff.size() + " staff record(s) of " + inst.get("name") + " still need these details. Fill the red cells (choose from the "
                    + "list in each cell), add what else you know, save the file and upload it in CIMS: Staff and property › Human resources › Import. "
                    + "Downloaded " + LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) + ".", st.subtitle);
            for (int i = 1; i <= last; i++) cell(s, i, null, st.subtitle);
            sheet.addMergedRegion(new CellRangeAddress(1, 1, 0, last));
            Row l = sheet.createRow(2);
            l.setHeightInPoints(18);
            cell(l, 1, "Red: required", st.legendRed);
            cell(l, 2, "Grey: for reference, do not change", st.legendGrey);
            cell(l, 3, "White: fill if you know it", st.legendWhite);

            Row head = sheet.createRow(HEADING_ROW - 1);
            head.setHeightInPoints(32);
            for (int i = 0; i <= last; i++) {
                Col c = COLUMNS.get(i);
                boolean required = List.of("Gender", "Category", "Employment").contains(c.heading());
                cell(head, i, c.heading() + (required ? " *" : ""), c.reference() ? st.headRef : st.head);
            }

            int r = HEADING_ROW;
            int n = 0;
            for (Map<String, Object> m : staff) {
                Row row = sheet.createRow(r++);
                row.setHeightInPoints(20);
                n++;
                String gender = (String) m.get("gender");
                boolean contract = "CONTRACT".equals(m.get("employment"));
                String[] v = {String.valueOf(n), (String) m.get("staff_no"), (String) m.get("full_name"), (String) m.get("job_title"),
                        gender == null ? null : "F".equals(gender) ? "Female" : "Male", StaffService.label((String) m.get("category")),
                        StaffService.label((String) m.get("employment")), str(m.get("contract_ends_on")), (String) m.get("department"),
                        StaffService.label((String) m.get("highest_qualification")), (String) m.get("specialisation"), (String) m.get("email"),
                        (String) m.get("phone"), null, null};
                boolean hasAccount = m.get("user_id") != null;
                for (int i = 0; i <= last; i++) {
                    Col c = COLUMNS.get(i);
                    boolean missing = v[i] == null && (i == 4 || i == 5 || i == 6 || (i == 7 && contract));
                    XSSFCellStyle style = c.reference() ? (i == 0 ? st.refCentre : st.ref) : missing ? st.missing : st.input;
                    if (i == 13 && hasAccount) {
                        cell(row, i, "Has one", st.ref);
                        continue;
                    }
                    cell(row, i, v[i], style);
                }
            }
            if (staff.isEmpty()) {
                Row row = sheet.createRow(r++);
                cell(row, 2, "Every staff record has its details: nothing to fill.", st.legend);
            }

            // drop-down lists on the rows to fill
            int lastRow = Math.max(HEADING_ROW, r - 1);
            DataValidationHelper dv = sheet.getDataValidationHelper();
            for (int i = 0; i <= last; i++) {
                Col c = COLUMNS.get(i);
                if (c.list() == null || staff.isEmpty()) continue;
                if (c.list().equals("department") && departments.isEmpty()) continue;
                DataValidationConstraint k = switch (c.list()) {
                    case "gender" -> dv.createExplicitListConstraint(StaffTemplate.GENDERS);
                    case "category" -> dv.createExplicitListConstraint(StaffTemplate.CATEGORIES);
                    case "employment" -> dv.createExplicitListConstraint(StaffTemplate.EMPLOYMENT);
                    case "yesno" -> dv.createExplicitListConstraint(new String[]{"Yes", "No"});
                    case "department" -> dv.createFormulaListConstraint(deptRange);
                    case "qualification" -> dv.createFormulaListConstraint(qualRange);
                    case "role" -> dv.createFormulaListConstraint(roleRange);
                    default -> null;
                };
                if (k == null) continue;
                DataValidation val = dv.createValidation(k, new CellRangeAddressList(HEADING_ROW, lastRow, i, i));
                val.setShowErrorBox(true);
                val.setEmptyCellAllowed(true);
                val.createErrorBox(c.heading(), "Choose from the list.");
                val.createPromptBox(c.heading(), c.help());
                val.setShowPromptBox(true);
                sheet.addValidationData(val);
            }
            if (!staff.isEmpty()) sheet.setAutoFilter(new CellRangeAddress(HEADING_ROW - 1, lastRow, 0, last));
            sheet.createFreezePane(3, HEADING_ROW);
            sheet.getPrintSetup().setLandscape(true);
            sheet.setFitToPage(true);
            sheet.getPrintSetup().setFitWidth((short) 1);
            sheet.getPrintSetup().setFitHeight((short) 0);
            wb.setPrintArea(0, 0, last, 0, lastRow);

            // how to fill
            help.setDisplayGridlines(false);
            help.setColumnWidth(0, 24 * 256);
            help.setColumnWidth(1, 96 * 256);
            help.setFitToPage(true);
            help.getPrintSetup().setLandscape(true);
            help.getPrintSetup().setFitWidth((short) 1);
            help.getPrintSetup().setFitHeight((short) 0);
            int h = 0;
            Row ht = help.createRow(h++);
            ht.setHeightInPoints(28);
            cell(ht, 0, "How to fill and upload this file", st.title);
            cell(ht, 1, null, st.title);
            help.addMergedRegion(new CellRangeAddress(0, 0, 0, 1));
            h++;
            String[][] steps = {
                    {"1", "On the Missing details sheet, fill every red cell: click the cell and choose from the list."},
                    {"2", "Add what else you know (department, qualification, email, phone). Empty cells leave CIMS as it is."},
                    {"3", "A contract needs the date it ends (yyyy-mm-dd, e.g. 2027-06-30)."},
                    {"4", "Need a CIMS sign-in? Write Yes under Create sign-in account and choose the CIMS role (Institution Administrator only)."},
                    {"5", "Keep the grey columns and the headings as they are; do not add or remove columns."},
                    {"6", "Save the file, then in CIMS: Staff and property › Human resources › Import (or Upload the filled file), choose it and click Import."},
                    {"7", "CIMS lists any row it could not take, with the reason. Correct it and upload the file again: rows already taken are simply updated."}};
            for (String[] x : steps) {
                Row row = help.createRow(h++);
                row.setHeightInPoints(20);
                cell(row, 0, "Step " + x[0], st.headRef);
                cell(row, 1, x[1], st.input);
            }
            h++;
            Row hh = help.createRow(h++);
            cell(hh, 0, "Column", st.head);
            cell(hh, 1, "What to write", st.head);
            for (Col c : COLUMNS) {
                if (c.help().isEmpty()) continue;
                Row row = help.createRow(h++);
                cell(row, 0, c.heading(), st.ref);
                cell(row, 1, c.help(), st.input);
            }

            wb.setActiveSheet(0);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The file could not be made", e);
        }
    }

    private static void cell(Row row, int col, String value, XSSFCellStyle style) {
        var c = row.createCell(col);
        if (value != null) c.setCellValue(value);
        c.setCellStyle(style);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static String list(Sheet lists, int col, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            Row row = lists.getRow(i) == null ? lists.createRow(i) : lists.getRow(i);
            row.createCell(col).setCellValue(values.get(i));
        }
        String letter = CellReference.convertNumToColString(col);
        return "Lists!$" + letter + "$1:$" + letter + "$" + Math.max(1, values.size());
    }

    private static final class Styles {
        final XSSFCellStyle title, subtitle, legend, legendRed, legendGrey, legendWhite, head, headRef, ref, refCentre, input, missing;

        Styles(XSSFWorkbook wb) {
            short text = wb.createDataFormat().getFormat("@");
            title = style(wb, NAVY, font(wb, WHITE, 14, true), false, text);
            title.setIndention((short) 1);
            subtitle = style(wb, HEAD, font(wb, INK, 10, false), false, text);
            subtitle.setWrapText(true);
            subtitle.setIndention((short) 1);
            legend = style(wb, null, font(wb, GREY_TEXT, 9, false), false, text);
            legendRed = style(wb, RED, font(wb, INK, 9, false), true, text);
            legendGrey = style(wb, GREY, font(wb, INK, 9, false), true, text);
            legendWhite = style(wb, WHITE, font(wb, INK, 9, false), true, text);
            head = style(wb, NAVY, font(wb, WHITE, 10, true), true, text);
            head.setWrapText(true);
            head.setAlignment(HorizontalAlignment.CENTER);
            headRef = style(wb, "3B5578", font(wb, WHITE, 10, true), true, text);
            headRef.setWrapText(true);
            headRef.setAlignment(HorizontalAlignment.CENTER);
            ref = style(wb, GREY, font(wb, GREY_TEXT, 10, false), true, text);
            refCentre = style(wb, GREY, font(wb, GREY_TEXT, 10, false), true, text);
            refCentre.setAlignment(HorizontalAlignment.CENTER);
            input = style(wb, WHITE, font(wb, INK, 10, false), true, text);
            input.setWrapText(true);
            missing = style(wb, RED, font(wb, INK, 10, false), true, text);
            for (XSSFCellStyle x : List.of(missing)) {
                XSSFColor edge = color(RED_EDGE);
                x.setBottomBorderColor(edge);
                x.setTopBorderColor(edge);
                x.setLeftBorderColor(edge);
                x.setRightBorderColor(edge);
            }
        }

        private static XSSFCellStyle style(XSSFWorkbook wb, String fill, XSSFFont font, boolean border, short format) {
            XSSFCellStyle s = wb.createCellStyle();
            s.setFont(font);
            s.setDataFormat(format);
            s.setVerticalAlignment(VerticalAlignment.CENTER);
            if (fill != null) {
                s.setFillForegroundColor(color(fill));
                s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            if (border) {
                s.setBorderBottom(BorderStyle.THIN);
                s.setBorderTop(BorderStyle.THIN);
                s.setBorderLeft(BorderStyle.THIN);
                s.setBorderRight(BorderStyle.THIN);
                XSSFColor line = color(LINE);
                s.setBottomBorderColor(line);
                s.setTopBorderColor(line);
                s.setLeftBorderColor(line);
                s.setRightBorderColor(line);
            }
            return s;
        }

        private static XSSFFont font(XSSFWorkbook wb, String rgb, int size, boolean bold) {
            XSSFFont f = wb.createFont();
            f.setFontName("Calibri");
            f.setFontHeightInPoints((short) size);
            f.setBold(bold);
            f.setColor(color(rgb));
            return f;
        }

        private static XSSFColor color(String hex) {
            return new XSSFColor(new byte[]{(byte) Integer.parseInt(hex.substring(0, 2), 16), (byte) Integer.parseInt(hex.substring(2, 4), 16),
                    (byte) Integer.parseInt(hex.substring(4, 6), 16)}, null);
        }
    }
}
