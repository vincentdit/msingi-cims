package tz.co.msingi.cims.academic.curriculum;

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
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b297: the Excel template for Academic calendar › Import key dates: one key date per row (start, end, what, kind, who, for whom,
 * semester, venue, notes), with drop-down lists for the kind, the audience and the year's semesters, every cell as text so dates stay
 * yyyy-mm-dd, and a How to fill sheet. The import reads the same headings.
 */
final class CalendarTemplate {

    private CalendarTemplate() {
    }

    static final int ROWS = 1000;

    record Col(String heading, boolean required, int width, String help, String example) {
    }

    static final List<Col> COLUMNS = List.of(
            new Col("Start date", true, 13, "yyyy-mm-dd (or dd/mm/yyyy). Within the academic year.", "2026-10-19"),
            new Col("End date", false, 13, "yyyy-mm-dd. Empty for a single day.", "2026-10-31"),
            new Col("What", true, 50, "What happens, as it should appear in the almanac (at most 150 characters).", "Registration of reported students"),
            new Col("Kind", true, 16, "Choose from the list: Registration, Teaching, Marks entry, Examinations, Results, Holiday, Graduation, Meeting, Activity, Deadline or Other.", "Registration"),
            new Col("Who", false, 26, "The office or person responsible.", "Registrar"),
            new Col("For", false, 12, "Everyone, Staff or Students: who sees it in the almanac. Empty means Everyone.", "Everyone"),
            new Col("Semester", false, 18, "Optional: one of the year's semesters, from the list.", ""),
            new Col("Venue", false, 18, "Optional.", ""),
            new Col("Notes", false, 40, "Optional (at most 500 characters), e.g. 'date to be confirmed'.", ""));

    /** Kind as written in the file (label or code) to the kind. */
    static final Map<String, CalendarEvent.Kind> KINDS = new LinkedHashMap<>();

    static {
        KINDS.put("registration", CalendarEvent.Kind.REGISTRATION);
        KINDS.put("teaching", CalendarEvent.Kind.TEACHING);
        KINDS.put("marks entry", CalendarEvent.Kind.MARKS_ENTRY);
        KINDS.put("examinations", CalendarEvent.Kind.EXAMINATIONS);
        KINDS.put("results", CalendarEvent.Kind.RESULTS);
        KINDS.put("holiday", CalendarEvent.Kind.HOLIDAY);
        KINDS.put("graduation", CalendarEvent.Kind.GRADUATION);
        KINDS.put("meeting", CalendarEvent.Kind.MEETING);
        KINDS.put("activity", CalendarEvent.Kind.ACTIVITY);
        KINDS.put("deadline", CalendarEvent.Kind.DEADLINE);
        KINDS.put("other", CalendarEvent.Kind.OTHER);
    }

    static CalendarEvent.Kind kind(String text) {
        if (text == null) return null;
        String t = text.trim().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (t.equals("examination") || t.equals("exams")) t = "examinations";
        if (t.equals("holidays") || t.equals("public holiday")) t = "holiday";
        return KINDS.get(t);
    }

    static CalendarEvent.Audience audience(String text) {
        if (text == null || text.isBlank()) return CalendarEvent.Audience.ALL;
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.startsWith("every") || t.equals("all")) return CalendarEvent.Audience.ALL;
        if (t.startsWith("staff")) return CalendarEvent.Audience.STAFF;
        if (t.startsWith("student")) return CalendarEvent.Audience.STUDENTS;
        return null;
    }

    static byte[] build(String year, List<String> semesterNames) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 13);
            short textFormat = wb.createDataFormat().getFormat("@");
            CellStyle required = head(wb, bold, IndexedColors.LIGHT_ORANGE.getIndex(), textFormat);
            CellStyle optional = head(wb, bold, IndexedColors.GREY_25_PERCENT.getIndex(), textFormat);
            CellStyle text = wb.createCellStyle();
            text.setDataFormat(textFormat);
            CellStyle wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);
            CellStyle title = wb.createCellStyle();
            title.setFont(big);

            Sheet sheet = wb.createSheet("Key dates");
            Sheet help = wb.createSheet("How to fill");
            Row head = sheet.createRow(0);
            head.setHeightInPoints(30);
            for (int i = 0; i < COLUMNS.size(); i++) {
                Col c = COLUMNS.get(i);
                var cell = head.createCell(i);
                cell.setCellValue(c.heading() + (c.required() ? " *" : ""));
                cell.setCellStyle(c.required() ? required : optional);
                sheet.setColumnWidth(i, c.width() * 256);
                sheet.setDefaultColumnStyle(i, text);
            }
            sheet.createFreezePane(0, 1);
            DataValidationHelper dv = sheet.getDataValidationHelper();
            String[] kinds = {"Registration", "Teaching", "Marks entry", "Examinations", "Results", "Holiday", "Graduation", "Meeting", "Activity", "Deadline", "Other"};
            add(sheet, dv, dv.createExplicitListConstraint(kinds), 3, "Kind", "Choose the kind of date.");
            add(sheet, dv, dv.createExplicitListConstraint(new String[]{"Everyone", "Staff", "Students"}), 5, "For", "Who sees it in the almanac.");
            if (!semesterNames.isEmpty()) {
                String[] sems = semesterNames.stream().map(s -> s.replace(",", " ")).toArray(String[]::new);
                if (String.join(",", sems).length() < 250) add(sheet, dv, dv.createExplicitListConstraint(sems), 6, "Semester", "Optional.");
            }

            int r = 0;
            Row t = help.createRow(r++);
            t.createCell(0).setCellValue("Key dates for " + year + ": how to fill this file");
            t.getCell(0).setCellStyle(title);
            for (String line : List.of(
                    "One key date per row on the Key dates sheet, from row 2. Keep the headings as they are and keep Key dates as the first sheet.",
                    "Required: Start date, What and Kind. Write dates as yyyy-mm-dd; every date must fall within the academic year " + year + ".",
                    "A date that is not yet confirmed (a religious holiday, a meeting) can be written with its expected date and 'to be confirmed' in Notes.",
                    "In CIMS: Teaching › Academic calendar, choose " + year + ", Import key dates. Every row is checked; rows with a problem are listed and",
                    "left out, the others are added. A row already in the calendar (same What, start and end) is not added twice.")) {
                help.createRow(r++).createCell(0).setCellValue(line);
            }
            r++;
            Row h = help.createRow(r++);
            String[] hh = {"Column", "Required", "What to write", "Example"};
            for (int i = 0; i < hh.length; i++) {
                h.createCell(i).setCellValue(hh[i]);
                h.getCell(i).setCellStyle(optional);
            }
            for (Col c : COLUMNS) {
                Row x = help.createRow(r++);
                x.createCell(0).setCellValue(c.heading());
                x.createCell(1).setCellValue(c.required() ? "Yes" : "");
                x.createCell(2).setCellValue(c.help());
                x.createCell(3).setCellValue(c.example());
                x.getCell(2).setCellStyle(wrap);
            }
            help.setColumnWidth(0, 14 * 256);
            help.setColumnWidth(1, 10 * 256);
            help.setColumnWidth(2, 90 * 256);
            help.setColumnWidth(3, 34 * 256);
            wb.setActiveSheet(0);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The template could not be made", e);
        }
    }

    private static void add(Sheet sheet, DataValidationHelper dv, DataValidationConstraint k, int col, String title, String prompt) {
        DataValidation v = dv.createValidation(k, new CellRangeAddressList(1, ROWS, col, col));
        v.setShowErrorBox(true);
        v.setEmptyCellAllowed(true);
        v.createPromptBox(title, prompt);
        v.setShowPromptBox(true);
        v.createErrorBox(title, "Choose from the list.");
        sheet.addValidationData(v);
    }

    private static CellStyle head(XSSFWorkbook wb, Font bold, short color, short textFormat) {
        CellStyle s = wb.createCellStyle();
        s.setFont(bold);
        s.setWrapText(true);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        s.setFillForegroundColor(color);
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        s.setBorderBottom(BorderStyle.THIN);
        s.setDataFormat(textFormat);
        return s;
    }
}
