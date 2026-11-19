package tz.co.msingi.cims.platform.imports;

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
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.reference.GeographyService;
import tz.co.msingi.cims.reference.ProfileOptions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Excel sheet for applicants selected by another body (TAMISEMI, the Ministry of Health, a sponsor…), with every column an
 * applicant fills in when applying online (b106): personal details, residence, next of kin, schools, Form Four and Form Six index
 * numbers (their results come from NECTA), and an earlier NTA award. Made for an admission window, and for one of its programmes when
 * the selection came by programme: the Programme column then fills itself on every row that has an index number.
 * <ul>
 *   <li>Sheet 1, Applicants: the headings (required ones marked * and shaded), lists to choose from (programme, sex, disability,
 *       region, relationship, NTA level), every cell as text so phone numbers and index numbers keep their leading zeros.</li>
 *   <li>How to fill: each column, whether it is required, what to write and an example.</li>
 *   <li>Programmes: the window's programmes with NACTVET's code, level and places.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class SelectionTemplate {

    static final int ROWS = 2000;

    /** One column: its heading (which the import reads as {@code key}), whether it must be filled, what to write, an example. */
    record Col(String heading, String key, boolean required, int width, String help, String example, String list) {
    }

    /** The columns, in the order the online application asks for them. The CSV template uses {@link #csvName}. */
    static final List<Col> COLUMNS = List.of(
            new Col("Programme", "programme", true, 42, "The programme the applicant was selected for: choose from the list (its name, or NACTVET's code when only one programme has it).", "Ordinary Diploma in Clinical Medicine", "programme"),
            new Col("Form Four index number", "indexnumber", true, 20, "As NECTA writes it, without the year. The Form Four results are read from NECTA.", "S0101/0023", null),
            new Col("Form Four year", "examyear", true, 12, "The year of the Form Four examination.", "2023", "year"),
            new Col("First name", "firstname", true, 18, "As on the Form Four certificate.", "Asha", null),
            new Col("Middle name", "middlename", false, 18, "", "Juma", null),
            new Col("Surname", "surname", true, 18, "", "Mwinyi", null),
            new Col("Sex", "sex", true, 8, "F or M.", "F", "sex"),
            new Col("Date of birth", "dateofbirth", true, 14, "YYYY-MM-DD (or DD/MM/YYYY).", "2007-05-20", null),
            new Col("Nationality", "nationality", false, 14, "Empty means Tanzanian.", "Tanzanian", null),
            new Col("Mobile phone", "phone", true, 15, "The applicant's own number: the SMS telling them to sign in goes there. 0712345678 or +255712345678.", "0712345678", null),
            new Col("Email", "email", false, 26, "", "asha.mwinyi@example.com", null),
            new Col("Disability", "disability", false, 24, "Empty when none; otherwise choose from the list.", "", "disability"),
            new Col("PREM number", "premnumber", false, 16, "From the primary school leaving examination, when known.", "", null),
            new Col("Region", "region", false, 16, "Where the applicant lives: choose from the list.", "Pwani", "region"),
            new Col("District", "district", false, 16, "A district of the region.", "Kibaha", null),
            new Col("Ward", "ward", false, 16, "", "Tumbi", null),
            new Col("Street or village", "street", false, 18, "", "Mwendapole", null),
            new Col("Postal address", "postaladdress", false, 18, "", "P.O. Box 30112, Kibaha", null),
            new Col("Next of kin name", "nextofkinname", false, 22, "", "Juma Mwinyi", null),
            new Col("Next of kin relationship", "nextofkinrelation", false, 16, "Choose from the list.", "Father", "relationship"),
            new Col("Next of kin phone", "nextofkinphone", false, 15, "", "0754321098", null),
            new Col("Next of kin email", "nextofkinemail", false, 24, "", "", null),
            new Col("Next of kin address", "nextofkinaddress", false, 20, "", "P.O. Box 30112, Kibaha", null),
            new Col("Next of kin region", "nextofkinregion", false, 16, "Choose from the list.", "Pwani", "region"),
            new Col("Next of kin district", "nextofkindistrict", false, 16, "", "Kibaha", null),
            new Col("Primary school", "primaryschool", false, 24, "", "Tumbi Primary School", null),
            new Col("O-level school", "olevelschool", false, 24, "", "Kibaha Secondary School", null),
            new Col("A-level school", "alevelschool", false, 24, "Only for those who did Form Six.", "", null),
            new Col("Form Six index number", "acseeindexnumber", false, 20, "Only for those who did Form Six; the results are read from NECTA.", "", null),
            new Col("Form Six year", "acseeexamyear", false, 12, "With the Form Six index number.", "", "year"),
            new Col("Teacher qualification", "teacherexam", false, 14, "Only for teachers: GATCE (Grade IIIA), GATSCEE (Grade A special course), DSEE or DTE (diplomas). The results are read from NECTA.", "", "teacher"),
            new Col("Teacher index number", "teacherindexnumber", false, 18, "As on the teacher certificate, e.g. E0545/0045 (the college's centre number first).", "", null),
            new Col("Teacher exam year", "teacherexamyear", false, 12, "The year of that examination.", "", "year"),
            new Col("NTA award level", "ntaawardlevel", false, 12, "Only for those entering with an earlier NACTVET award: 4, 5 or 6.", "", "nta"),
            new Col("NTA registration number", "ntaregistrationno", false, 20, "NACTVET's registration number (or AVN) of that award.", "", null),
            new Col("NTA award name", "ntaawardname", false, 30, "e.g. Basic Technician Certificate in Nursing.", "", null),
            new Col("NTA college", "ntainstitution", false, 26, "The college that gave the award.", "", null),
            new Col("NTA GPA", "ntagpa", false, 9, "0 to 5.", "", "gpa"),
            new Col("NTA award year", "ntaawardyear", false, 12, "", "", "year"),
            new Col("NTA class", "ntaclass", false, 14, "e.g. First Class, Second Class, Pass.", "", null),
            new Col("Selection reference", "reference", false, 22, "The selecting body's own number for the selection, when it gives one.", "TAMISEMI/2026/00123", null));

    /** The CSV template's heading of a column: its key in snake case (index_number, next_of_kin_name…). */
    static String csvName(Col c) {
        return switch (c.key()) {
            case "indexnumber" -> "index_number";
            case "examyear" -> "exam_year";
            case "firstname" -> "first_name";
            case "middlename" -> "middle_name";
            case "dateofbirth" -> "date_of_birth";
            case "premnumber" -> "prem_number";
            case "postaladdress" -> "postal_address";
            case "nextofkinname" -> "next_of_kin_name";
            case "nextofkinrelation" -> "next_of_kin_relation";
            case "nextofkinphone" -> "next_of_kin_phone";
            case "nextofkinemail" -> "next_of_kin_email";
            case "nextofkinaddress" -> "next_of_kin_address";
            case "nextofkinregion" -> "next_of_kin_region";
            case "nextofkindistrict" -> "next_of_kin_district";
            case "primaryschool" -> "primary_school";
            case "olevelschool" -> "olevel_school";
            case "alevelschool" -> "alevel_school";
            case "acseeindexnumber" -> "form_six_index_number";
            case "acseeexamyear" -> "form_six_year";
            case "teacherexam" -> "teacher_exam";
            case "teacherindexnumber" -> "teacher_index_number";
            case "teacherexamyear" -> "teacher_exam_year";
            case "ntaawardlevel" -> "nta_award_level";
            case "ntaregistrationno" -> "nta_registration_no";
            case "ntaawardname" -> "nta_award_name";
            case "ntainstitution" -> "nta_college";
            case "ntagpa" -> "nta_gpa";
            case "ntaawardyear" -> "nta_award_year";
            case "ntaclass" -> "nta_class";
            default -> c.key();
        };
    }

    /** Other headings the import understands for the same columns (older templates, the Excel headings). */
    static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("programmecode", "programme"), Map.entry("programmename", "programme"),
            Map.entry("formfourindexnumber", "indexnumber"), Map.entry("csseindexnumber", "indexnumber"), Map.entry("formfouryear", "examyear"),
            Map.entry("mobilephone", "phone"), Map.entry("phonenumber", "phone"), Map.entry("streetorvillage", "street"), Map.entry("village", "street"),
            Map.entry("nextofkinrelationship", "nextofkinrelation"), Map.entry("relationship", "nextofkinrelation"),
            Map.entry("formsixindexnumber", "acseeindexnumber"), Map.entry("formsixyear", "acseeexamyear"),
            Map.entry("teacherqualification", "teacherexam"), Map.entry("teacherexamination", "teacherexam"), Map.entry("teacherindex", "teacherindexnumber"),
            Map.entry("gatceindexnumber", "teacherindexnumber"), Map.entry("teacheryear", "teacherexamyear"),
            Map.entry("ntaregistrationnumber", "ntaregistrationno"), Map.entry("ntacollege", "ntainstitution"), Map.entry("selectionreference", "reference"));

    private final JdbcTemplate jdbc;
    private final GeographyService geo;

    /** The template for an admission window, and for one of its programmes when {@code programmeId} is given. */
    public byte[] build(Long windowId, Long programmeId) {
        if (windowId == null) throw new BusinessRuleException("WINDOW_REQUIRED", "Choose the admission window the selected students join.");
        List<Map<String, Object>> window = jdbc.queryForList("select w.name, ay.code as year from admission_windows w join academic_years ay on ay.id = w.academic_year_id where w.id = ?", windowId);
        if (window.isEmpty()) throw new NotFoundException("Admission window", windowId);
        List<Map<String, Object>> programmes = jdbc.queryForList("""
                select p.id, p.name, coalesce(nullif(btrim(p.nactvet_category_code), ''), '') as category, wp.capacity,
                       coalesce(p.award_family, '') || ' ' || coalesce(p.award_level::text, '') as level
                from window_programmes wp join programmes p on p.id = wp.programme_id where wp.window_id = ? order by p.name""", windowId);
        if (programmes.isEmpty()) throw new BusinessRuleException("WINDOW_HAS_NO_PROGRAMMES", "The window offers no programmes yet.");
        String only = null;
        if (programmeId != null) {
            only = programmes.stream().filter(p -> ((Number) p.get("id")).longValue() == programmeId).map(p -> (String) p.get("name")).findFirst()
                    .orElseThrow(() -> new BusinessRuleException("PROGRAMME_NOT_IN_WINDOW", "This programme is not offered in the window."));
        }
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet sheet = wb.createSheet("Applicants");
            Sheet help = wb.createSheet("How to fill");
            Sheet progs = wb.createSheet("Programmes");
            Sheet lists = wb.createSheet("Lists");

            // the lists the drop-downs read
            List<String> regions = geo.regions();
            String progRange = list(lists, 0, "Programmes", programmes.stream().map(p -> (String) p.get("name")).toList());
            String disRange = list(lists, 1, "Disability", ProfileOptions.DISABILITIES);
            String regRange = list(lists, 2, "Regions", regions);
            String relRange = list(lists, 3, "Relationships", ProfileOptions.RELATIONSHIPS);
            wb.setSheetVisibility(wb.getSheetIndex(lists), SheetVisibility.VERY_HIDDEN);

            // the applicants' sheet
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
            int year = Year.now().getValue();
            for (int i = 0; i < COLUMNS.size(); i++) {
                Col c = COLUMNS.get(i);
                if (c.list() == null || (c.key().equals("programme") && only != null)) continue;
                DataValidationConstraint k = switch (c.list()) {
                    case "programme" -> dv.createFormulaListConstraint(progRange);
                    case "disability" -> dv.createFormulaListConstraint(disRange);
                    case "region" -> dv.createFormulaListConstraint(regRange);
                    case "relationship" -> dv.createFormulaListConstraint(relRange);
                    case "sex" -> dv.createExplicitListConstraint(new String[]{"F", "M"});
                    case "nta" -> dv.createExplicitListConstraint(new String[]{"4", "5", "6"});
                    case "teacher" -> dv.createExplicitListConstraint(new String[]{"GATCE", "GATSCEE", "DSEE", "DTE"});
                    case "year" -> dv.createTextLengthConstraint(DataValidationConstraint.OperatorType.EQUAL, "4", null);
                    default -> null;
                };
                if (k == null) continue;
                DataValidation v = dv.createValidation(k, new CellRangeAddressList(1, ROWS, i, i));
                v.setShowErrorBox(!c.list().equals("year"));
                v.setEmptyCellAllowed(true);
                v.createPromptBox(c.heading(), c.help().length() > 250 ? c.help().substring(0, 250) : c.help());
                v.setShowPromptBox(true);
                if (c.list().equals("year")) v.createErrorBox(c.heading(), "A year such as " + (year - 2) + ".");
                sheet.addValidationData(v);
            }
            if (only != null) {
                // the file is for one programme: the Programme cell fills itself on every row with an index number
                String name = only.replace("\"", "\"\"");
                for (int r = 1; r <= ROWS; r++) {
                    var cell = sheet.createRow(r).createCell(0);
                    cell.setCellFormula("IF(B" + (r + 1) + "=\"\",\"\",\"" + name + "\")");
                    cell.setCellStyle(st.filled);
                }
            }

            // how to fill it
            int r = 0;
            Row t = help.createRow(r++);
            t.createCell(0).setCellValue("Applicants selected by another body: " + window.get(0).get("name"));
            t.getCell(0).setCellStyle(st.title);
            help.createRow(r++).createCell(0).setCellValue(only != null
                    ? "This file is for " + only + ": the Programme column fills itself on every row with a Form Four index number."
                    : "Choose each applicant's programme from the list in the Programme column (the window's programmes are on the Programmes sheet).");
            for (String line : List.of(
                    "One applicant per row on the Applicants sheet, from row 2. Keep the headings as they are and keep Applicants as the first sheet.",
                    "Columns marked * are required; the others are what an applicant fills in when applying online, so fill in what you have.",
                    "Every cell is text: phone numbers and index numbers keep their leading zeros. Write dates as YYYY-MM-DD.",
                    "In CIMS: Data import › External selections. Choose the window and who selected them, then upload. Every row is checked; nothing",
                    "changes until another person signs the file off. Each applicant gets a selected application, their Form Four (and Form Six) results",
                    "from NECTA, and an SMS to sign in with their index number; they then go to NACTVET verification like any other applicant.")) {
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
                x.createCell(3).setCellValue(c.example());
                x.getCell(2).setCellStyle(st.wrap);
            }
            help.setColumnWidth(0, 26 * 256);
            help.setColumnWidth(1, 10 * 256);
            help.setColumnWidth(2, 90 * 256);
            help.setColumnWidth(3, 30 * 256);

            // the window's programmes
            Row ph = progs.createRow(0);
            String[] pcols = {"Programme", "NACTVET code", "Award", "Places"};
            for (int i = 0; i < pcols.length; i++) {
                ph.createCell(i).setCellValue(pcols[i]);
                ph.getCell(i).setCellStyle(st.optional);
            }
            int pr = 1;
            for (Map<String, Object> p : programmes) {
                if (only != null && !only.equals(p.get("name"))) continue;
                Row x = progs.createRow(pr++);
                x.createCell(0).setCellValue((String) p.get("name"));
                x.createCell(1).setCellValue((String) p.get("category"));
                x.createCell(2).setCellValue(((String) p.get("level")).trim());
                if (p.get("capacity") != null) x.createCell(3).setCellValue(((Number) p.get("capacity")).doubleValue());
            }
            progs.setColumnWidth(0, 60 * 256);
            progs.setColumnWidth(1, 16 * 256);
            progs.setColumnWidth(2, 12 * 256);
            progs.setColumnWidth(3, 10 * 256);

            wb.setActiveSheet(0);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The template could not be made", e);
        }
    }

    /** Writes a list in a column of the hidden Lists sheet; returns its range for a drop-down. */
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
        final CellStyle required, optional, text, filled, wrap, title;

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
            filled = wb.createCellStyle();
            filled.setDataFormat(textFormat);
            filled.setFillForegroundColor(IndexedColors.LEMON_CHIFFON.getIndex());
            filled.setFillPattern(FillPatternType.SOLID_FOREGROUND);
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

    /** The headings of the columns, for checks. */
    static List<String> keys() {
        List<String> k = new ArrayList<>();
        COLUMNS.forEach(c -> k.add(c.key()));
        return k;
    }
}
