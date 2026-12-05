package tz.co.msingi.cims.academic.curriculum;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.integration.nactvet.NactvetCurriculumClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b190: the curriculum workbook, for when NACTVET cannot be reached: one row per module of each programme (year of study, semester, NTA
 * level, module code and title, credits, core or elective, and the CA/SE weights and pass marks), filled from the NACTVET-approved
 * curriculum document and loaded back into CIMS. A hidden column keeps each programme's CIMS reference; rows added under a programme
 * belong to it, and a blank year, semester or level takes the one above.
 */
final class CurriculumWorkbook {

    static final String SHEET = "Curriculum";
    static final String[] HEADERS = {"CIMS ref", "Programme", "Year of study", "Semester", "NTA level", "Module code", "Module title", "Credits",
            "Core or elective", "CA weight %", "SE weight %", "CA pass mark %", "SE pass mark %"};
    private static final int REF = 0, PROG = 1, YEAR = 2, SEM = 3, LEVEL = 4, CODE = 5, TITLE = 6, CREDITS = 7, KIND = 8, CA = 9, SE = 10, CAP = 11, SEP = 12;
    static final int MAX_ROWS = 5000;

    private CurriculumWorkbook() {
    }

    record Line(int row, int year, int semester, String level, String code, String title, BigDecimal credits, Boolean elective,
                NactvetCurriculumClient.Assessment assessment) {
    }

    record Block(Long programmeId, String programme, int years, List<String> levels, List<Line> lines) {
    }

    record Parsed(Map<Long, List<Line>> programmes, List<String> problems, Map<Long, List<String>> problemsByProgramme) {
        List<String> problemsFor(Long id) {
            return problemsByProgramme.getOrDefault(id, List.of());
        }
    }

    // ------------------------------------------------------------------ writing

    static byte[] write(List<Block> blocks) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            bold.setColor(IndexedColors.WHITE.getIndex());
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setWrapText(true);
            CellStyle band = wb.createCellStyle();
            Font b2 = wb.createFont();
            b2.setBold(true);
            band.setFont(b2);
            band.setFillForegroundColor(IndexedColors.LIGHT_TURQUOISE.getIndex());
            band.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle fill = wb.createCellStyle();
            fill.setFillForegroundColor(IndexedColors.LIGHT_YELLOW.getIndex());
            fill.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            fill.setBorderBottom(BorderStyle.HAIR);

            Sheet s = wb.createSheet(SHEET);
            Row h = s.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                Cell c = h.createCell(i);
                c.setCellValue(HEADERS[i]);
                c.setCellStyle(head);
            }
            int r = 1;
            for (Block b : blocks) {
                List<Line> lines = new ArrayList<>(b.lines());
                if (lines.isEmpty()) {
                    // an empty row per year and semester, to fill (add more rows under each)
                    for (int y = 1; y <= b.years(); y++) {
                        for (int sem = 1; sem <= 2; sem++) {
                            lines.add(new Line(0, y, sem, b.levels().isEmpty() ? null : b.levels().get(Math.min(y, b.levels().size()) - 1), null, null, null, null, null));
                        }
                    }
                }
                for (Line l : lines) {
                    Row row = s.createRow(r++);
                    row.createCell(REF).setCellValue(b.programmeId());
                    Cell pc = row.createCell(PROG);
                    pc.setCellValue(b.programme());
                    pc.setCellStyle(band);
                    row.createCell(YEAR).setCellValue(l.year());
                    row.createCell(SEM).setCellValue(l.semester());
                    if (l.level() != null) row.createCell(LEVEL).setCellValue(l.level());
                    for (int c = CODE; c <= SEP; c++) row.createCell(c).setCellStyle(fill);
                    if (l.code() != null) row.getCell(CODE).setCellValue(l.code());
                    if (l.title() != null) row.getCell(TITLE).setCellValue(l.title());
                    if (l.credits() != null) row.getCell(CREDITS).setCellValue(l.credits().doubleValue());
                    if (l.elective() != null) row.getCell(KIND).setCellValue(l.elective() ? "Elective" : "Core");
                    NactvetCurriculumClient.Assessment a = l.assessment();
                    if (a != null) {
                        if (a.caWeight() != null) row.getCell(CA).setCellValue(a.caWeight().doubleValue());
                        if (a.seWeight() != null) row.getCell(SE).setCellValue(a.seWeight().doubleValue());
                        if (a.caPassMark() != null) row.getCell(CAP).setCellValue(a.caPassMark().doubleValue());
                        if (a.sePassMark() != null) row.getCell(SEP).setCellValue(a.sePassMark().doubleValue());
                    }
                }
            }
            int[] widths = {8, 46, 8, 9, 9, 14, 46, 8, 12, 9, 9, 10, 10};
            for (int i = 0; i < widths.length; i++) s.setColumnWidth(i, widths[i] * 256);
            s.setColumnHidden(REF, true);
            s.createFreezePane(2, 1);
            s.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(1, r - 1), PROG, SEP));
            DataValidationHelper dv = s.getDataValidationHelper();
            DataValidation kind = dv.createValidation(dv.createExplicitListConstraint(new String[]{"Core", "Elective"}), new CellRangeAddressList(1, MAX_ROWS, KIND, KIND));
            kind.setShowErrorBox(true);
            s.addValidationData(kind);
            DataValidation sem = dv.createValidation(dv.createExplicitListConstraint(new String[]{"1", "2"}), new CellRangeAddressList(1, MAX_ROWS, SEM, SEM));
            sem.setShowErrorBox(true);
            s.addValidationData(sem);

            Sheet help = wb.createSheet("How to fill");
            String[] text = {
                    "Curriculum workbook (CIMS)",
                    "",
                    "Use it when NACTVET cannot be reached: fill in each programme's modules from its NACTVET-approved curriculum document.",
                    "1. One row per module. To add modules, insert rows under the programme's rows (copy a row and change it).",
                    "2. Year of study and Semester (1 or 2) say when the module is taught; NTA level is filled for NTA programmes.",
                    "3. Module code and title as in the curriculum document; Credits as given there.",
                    "4. Core or elective: Core unless the document says the module is an elective.",
                    "5. CA and SE weights (they add up to 100) and pass marks, when the document gives them; leave them empty to keep CIMS's.",
                    "6. Do not change the Programme column or the hidden CIMS ref column. A blank year, semester or level takes the row above.",
                    "7. Load the workbook in CIMS (Teaching › Curricula › Get from NACTVET › Load the filled workbook). Each programme gets a",
                    "   draft curriculum, which the Deputy Principal (Academic) checks and approves as usual.",
            };
            for (int i = 0; i < text.length; i++) help.createRow(i).createCell(0).setCellValue(text[i]);
            help.getRow(0).getCell(0).setCellStyle(band);
            help.setColumnWidth(0, 130 * 256);
            wb.setActiveSheet(0);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not write the curriculum workbook", e);
        }
    }

    // ------------------------------------------------------------------ reading

    static Parsed read(byte[] xlsx) {
        if (xlsx == null || xlsx.length == 0) throw new BusinessRuleException("WORKBOOK_EMPTY", "Choose the filled curriculum workbook.");
        Map<Long, List<Line>> out = new LinkedHashMap<>();
        Map<Long, List<String>> byProg = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            Sheet s = wb.getSheet(SHEET);
            if (s == null) throw new BusinessRuleException("WORKBOOK_FORMAT", "This is not CIMS's curriculum workbook (no Curriculum sheet). Download it from CIMS and fill that one.");
            Row h = s.getRow(0);
            DataFormatter f = new DataFormatter(Locale.ROOT);
            if (h == null || !"CIMS ref".equalsIgnoreCase(text(f, h.getCell(REF))) || !"Module code".equalsIgnoreCase(text(f, h.getCell(CODE)))) {
                throw new BusinessRuleException("WORKBOOK_FORMAT", "The Curriculum sheet's columns were changed. Download the workbook from CIMS again.");
            }
            Long ref = null;
            Integer year = null, sem = null;
            String level = null;
            for (int i = 1; i <= Math.min(s.getLastRowNum(), MAX_ROWS); i++) {
                Row row = s.getRow(i);
                if (row == null) continue;
                String refText = text(f, row.getCell(REF));
                if (!refText.isEmpty()) {
                    try {
                        Long next = Long.valueOf(refText.replaceAll("\\.0+$", ""));
                        if (!next.equals(ref)) {
                            year = null;
                            sem = null;
                            level = null;
                        }
                        ref = next;
                    } catch (NumberFormatException e) {
                        problems.add("Row " + (i + 1) + ": the CIMS ref was changed");
                        continue;
                    }
                }
                Integer y = number(f, row.getCell(YEAR));
                Integer se = number(f, row.getCell(SEM));
                String lv = text(f, row.getCell(LEVEL));
                if (y != null) year = y;
                if (se != null) sem = se;
                if (!lv.isEmpty()) level = lv.toUpperCase(Locale.ROOT).replace(" ", "");
                String code = text(f, row.getCell(CODE));
                if (code.isEmpty()) continue;                          // an empty slot left as it was
                if (ref == null) {
                    problems.add("Row " + (i + 1) + " (" + code + "): no programme above it");
                    continue;
                }
                List<String> mine = byProg.computeIfAbsent(ref, k -> new ArrayList<>());
                if (year == null || sem == null) {
                    mine.add("Row " + (i + 1) + " (" + code + "): give the year of study and semester");
                    continue;
                }
                BigDecimal credits = decimal(f, row.getCell(CREDITS));
                String kind = text(f, row.getCell(KIND)).toLowerCase(Locale.ROOT);
                BigDecimal ca = decimal(f, row.getCell(CA)), seW = decimal(f, row.getCell(SE)), caP = decimal(f, row.getCell(CAP)), seP = decimal(f, row.getCell(SEP));
                NactvetCurriculumClient.Assessment a = null;
                if (ca != null && seW != null) {
                    if (ca.add(seW).compareTo(BigDecimal.valueOf(100)) != 0) {
                        mine.add("Row " + (i + 1) + " (" + code + "): CA and SE weights add up to " + ca.add(seW).stripTrailingZeros().toPlainString()
                                + ", not 100; CIMS kept the module's weights");
                    } else if (caP == null || seP == null) {
                        mine.add("Row " + (i + 1) + " (" + code + "): give both pass marks with the weights; CIMS kept the module's weights");
                    } else {
                        a = new NactvetCurriculumClient.Assessment(ca, seW, caP, seP, null, null);
                    }
                }
                out.computeIfAbsent(ref, k -> new ArrayList<>()).add(new Line(i + 1, year, sem, level, code, text(f, row.getCell(TITLE)), credits,
                        kind.startsWith("e"), a));
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessRuleException b) throw b;
            throw new BusinessRuleException("WORKBOOK_UNREADABLE", "The file could not be read as an Excel workbook (.xlsx). Save it as .xlsx and load it again.");
        }
        return new Parsed(out, problems, byProg);
    }

    private static String text(DataFormatter f, Cell c) {
        if (c == null) return "";
        if (c.getCellType() == CellType.FORMULA) {
            try {
                return c.getCachedFormulaResultType() == CellType.NUMERIC ? plain(c.getNumericCellValue()) : c.getStringCellValue().trim();
            } catch (RuntimeException e) {
                return "";
            }
        }
        return c.getCellType() == CellType.NUMERIC ? plain(c.getNumericCellValue()) : f.formatCellValue(c).trim();
    }

    private static String plain(double d) {
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    private static Integer number(DataFormatter f, Cell c) {
        String t = text(f, c).replaceAll("\\D", "");
        return t.isEmpty() || t.length() > 2 ? null : Integer.valueOf(t);
    }

    private static BigDecimal decimal(DataFormatter f, Cell c) {
        String t = text(f, c).replace(",", ".").replace("%", "").trim();
        if (t.isEmpty()) return null;
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
