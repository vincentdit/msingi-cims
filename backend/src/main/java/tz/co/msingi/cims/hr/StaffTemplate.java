package tz.co.msingi.cims.hr;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.TabularFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * The Excel template for Human resources › Import (b293): the Staff sheet with the headings the import reads (required ones marked *
 * and shaded), drop-down lists for gender, category, employment, highest qualification, title and the institution's departments,
 * every cell as text (phone numbers keep their leading zero, dates stay yyyy-mm-dd), a How to fill sheet with each column, what to
 * write and an example, and a Departments sheet.
 */
@Component
@RequiredArgsConstructor
public class StaffTemplate {

    static final int ROWS = 1000;

    /** One column: its heading (read by the import as {@link TabularFile#key}), required, width, help, example, drop-down. */
    record Col(String heading, boolean required, int width, String help, String example, String list) {
    }

    static final List<Col> COLUMNS = List.of(
            new Col("Staff no", true, 16, "The institution's own number for the person; different for every person. If the institution has none, use a series such as INST/STF/001, INST/STF/002 …", "TEAPC/STF/001", null),
            new Col("Title", false, 8, "Mr, Ms, Mrs, Dr, Prof, Eng.", "Mr", "title"),
            new Col("Full name", true, 30, "First, middle and last name.", "Juma Hassan Mwakyusa", null),
            new Col("Gender", true, 10, "Female or Male: choose from the list.", "Male", "gender"),
            new Col("Date of birth", false, 14, "yyyy-mm-dd.", "1985-03-14", null),
            new Col("Nationality", false, 14, "Empty means Tanzanian.", "Tanzanian", null),
            new Col("Phone", false, 15, "0712345678 or +255712345678.", "0712345678", null),
            new Col("Email", false, 28, "", "juma.mwakyusa@example.com", null),
            new Col("Job title", false, 24, "As on the appointment letter.", "Tutor", null),
            new Col("Category", true, 16, "Academic (tutors, lecturers, instructors), Administrative, Technical or Support: choose from the list.", "Academic", "category"),
            new Col("Employment", true, 14, "Permanent, Contract, Part-time or Volunteer: choose from the list. Contract also needs Contract ends.", "Permanent", "employment"),
            new Col("Department", false, 34, "Choose from the list (the institution's departments in CIMS). A name that is not in the list is left empty.", "", "department"),
            new Col("Highest qualification", false, 20, "Choose from the list: the highest award the person holds.", "Bachelor", "qualification"),
            new Col("Specialisation", false, 26, "The subject of that award.", "Community Development", null),
            new Col("Tutor reg no", false, 18, "The tutor's registration number with NACTVET, for academic staff who have one.", "", null),
            new Col("First appointed", false, 15, "yyyy-mm-dd: the date the person first joined the institution.", "2019-07-01", null),
            new Col("Contract ends", false, 14, "yyyy-mm-dd. Required when Employment is Contract.", "", null));

    static final String[] TITLES = {"Mr", "Ms", "Mrs", "Dr", "Prof", "Eng."};
    static final String[] GENDERS = {"Female", "Male"};
    static final String[] CATEGORIES = {"Academic", "Administrative", "Technical", "Support"};
    static final String[] EMPLOYMENT = {"Permanent", "Contract", "Part-time", "Volunteer"};

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public byte[] build() {
        String inst = jdbc.queryForList("select coalesce(nullif(btrim(short_name), ''), code) from tenants where id = cims_current_tenant()", String.class)
                .stream().findFirst().orElse("");
        List<String[]> departments = jdbc.query("select coalesce(code, ''), name from departments order by name",
                (rs, n) -> new String[]{rs.getString(1), rs.getString(2)});
        List<String> qualifications = StaffService.QUALIFICATIONS.reversed().stream().map(StaffService::label).toList();
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet sheet = wb.createSheet("Staff");
            Sheet help = wb.createSheet("How to fill");
            Sheet depts = wb.createSheet("Departments");
            Sheet lists = wb.createSheet("Lists");

            String deptRange = list(lists, 0, "Departments", departments.stream().map(d -> d[1]).toList());
            String qualRange = list(lists, 1, "Qualifications", qualifications);
            wb.setSheetVisibility(wb.getSheetIndex(lists), SheetVisibility.VERY_HIDDEN);

            Row head = sheet.createRow(0);
            head.setHeightInPoints(32);
            for (int i = 0; i < COLUMNS.size(); i++) {
                Col c = COLUMNS.get(i);
                var cell = head.createCell(i);
                cell.setCellValue(c.heading() + (c.required() ? " *" : ""));
                cell.setCellStyle(c.required() ? st.required : st.optional);
                sheet.setColumnWidth(i, c.width() * 256);
                sheet.setDefaultColumnStyle(i, st.text);
            }
            sheet.createFreezePane(1, 1);
            DataValidationHelper dv = sheet.getDataValidationHelper();
            for (int i = 0; i < COLUMNS.size(); i++) {
                Col c = COLUMNS.get(i);
                if (c.list() == null) continue;
                if (c.list().equals("department") && departments.isEmpty()) continue;
                DataValidationConstraint k = switch (c.list()) {
                    case "title" -> dv.createExplicitListConstraint(TITLES);
                    case "gender" -> dv.createExplicitListConstraint(GENDERS);
                    case "category" -> dv.createExplicitListConstraint(CATEGORIES);
                    case "employment" -> dv.createExplicitListConstraint(EMPLOYMENT);
                    case "department" -> dv.createFormulaListConstraint(deptRange);
                    case "qualification" -> dv.createFormulaListConstraint(qualRange);
                    default -> null;
                };
                if (k == null) continue;
                DataValidation v = dv.createValidation(k, new CellRangeAddressList(1, ROWS, i, i));
                v.setShowErrorBox(!c.list().equals("title"));
                v.setEmptyCellAllowed(true);
                v.createPromptBox(c.heading(), c.help().length() > 250 ? c.help().substring(0, 250) : c.help());
                v.setShowPromptBox(true);
                v.createErrorBox(c.heading(), "Choose from the list.");
                sheet.addValidationData(v);
            }

            int r = 0;
            Row t = help.createRow(r++);
            t.createCell(0).setCellValue("Staff records" + (inst.isBlank() ? "" : " - " + inst) + ": how to fill this file");
            t.getCell(0).setCellStyle(st.title);
            for (String line : List.of(
                    "One person per row on the Staff sheet, from row 2. Keep the headings as they are and keep Staff as the first sheet.",
                    "Columns marked * (shaded orange) are required: Staff no, Full name, Gender, Category and Employment. Fill in the others as far as you can.",
                    "Every cell is text: phone numbers keep their leading zero. Write dates as yyyy-mm-dd, for example 2019-07-01.",
                    "Choose Gender, Category, Employment, Department and Highest qualification from the drop-down list in the cell.",
                    "In CIMS: Staff and property › Human resources › Import. Choose this file and click Import. Each row is added or listed with the",
                    "reason it was skipped; correct those rows and import the file again (people already added are refused as a repeated staff number).",
                    "This makes staff records (qualifications, leave, the NACTVET staffing return). Sign-in accounts are made under Administration › Users & roles.")) {
                help.createRow(r++).createCell(0).setCellValue(line);
            }
            r++;
            Row h = help.createRow(r++);
            String[] hh = {"Column", "Required", "What to write", "Example"};
            for (int i = 0; i < hh.length; i++) {
                h.createCell(i).setCellValue(hh[i]);
                h.getCell(i).setCellStyle(st.optional);
            }
            for (Col c : COLUMNS) {
                Row x = help.createRow(r++);
                x.createCell(0).setCellValue(c.heading());
                x.createCell(1).setCellValue(c.required() ? "Yes" : "");
                x.createCell(2).setCellValue(c.help());
                x.createCell(3).setCellValue(c.example().replace("TEAPC", inst.isBlank() ? "INST" : inst));
                x.getCell(2).setCellStyle(st.wrap);
            }
            help.setColumnWidth(0, 24 * 256);
            help.setColumnWidth(1, 10 * 256);
            help.setColumnWidth(2, 90 * 256);
            help.setColumnWidth(3, 28 * 256);

            Row dh = depts.createRow(0);
            String[] dcols = {"Department", "Code"};
            for (int i = 0; i < dcols.length; i++) {
                dh.createCell(i).setCellValue(dcols[i]);
                dh.getCell(i).setCellStyle(st.optional);
            }
            int dr = 1;
            for (String[] d : departments) {
                Row x = depts.createRow(dr++);
                x.createCell(0).setCellValue(d[1]);
                x.createCell(1).setCellValue(d[0]);
            }
            if (departments.isEmpty()) depts.createRow(1).createCell(0).setCellValue("No departments in CIMS yet: add them first, or leave Department empty.");
            depts.setColumnWidth(0, 60 * 256);
            depts.setColumnWidth(1, 14 * 256);

            wb.setActiveSheet(0);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The template could not be made", e);
        }
    }

    private static String list(Sheet lists, int col, String title, List<String> values) {
        Row head = lists.getRow(0) == null ? lists.createRow(0) : lists.getRow(0);
        head.createCell(col).setCellValue(title);
        for (int i = 0; i < values.size(); i++) {
            Row row = lists.getRow(i + 1) == null ? lists.createRow(i + 1) : lists.getRow(i + 1);
            row.createCell(col).setCellValue(values.get(i));
        }
        String letter = CellReference.convertNumToColString(col);
        return "Lists!$" + letter + "$2:$" + letter + "$" + (Math.max(1, values.size()) + 1);
    }

    private static final class Styles {
        final CellStyle required, optional, text, wrap, title;

        Styles(XSSFWorkbook wb) {
            Font bold = wb.createFont();
            bold.setBold(true);
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 13);
            short textFormat = wb.createDataFormat().getFormat("@");
            required = head(wb, bold, IndexedColors.LIGHT_ORANGE.getIndex());
            optional = head(wb, bold, IndexedColors.GREY_25_PERCENT.getIndex());
            text = wb.createCellStyle();
            text.setDataFormat(textFormat);
            wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);
            title = wb.createCellStyle();
            title.setFont(big);
        }

        private static CellStyle head(XSSFWorkbook wb, Font bold, short color) {
            CellStyle s = wb.createCellStyle();
            s.setFont(bold);
            s.setWrapText(true);
            s.setVerticalAlignment(VerticalAlignment.CENTER);
            s.setFillForegroundColor(color);
            s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            s.setBorderBottom(BorderStyle.THIN);
            s.setDataFormat(wb.createDataFormat().getFormat("@"));
            return s;
        }
    }
}
