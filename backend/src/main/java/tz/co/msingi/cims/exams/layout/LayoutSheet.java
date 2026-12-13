package tz.co.msingi.cims.exams.layout;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * b321: writes a file's sheet in the layout in force: the heading block (when the layout keeps it), the heading row, then one row per
 * person. A repeating column (each module's grade, say) becomes one column per module, its heading the pattern with {code} filled in.
 */
public final class LayoutSheet {

    private LayoutSheet() {
    }

    /** A module of the file, for the repeating columns. */
    public record Module(String code) {
    }

    /**
     * @param value a row's value for a column: (field code, module or null) → a String, a Number or null
     */
    public static <T> void write(XSSFWorkbook wb, String defaultSheet, ExportLayoutService.Layout layout, ExportLayoutService.Kind kind,
                                 List<String[]> heading, List<Module> modules, List<T> rows, java.util.function.Function<T, BiFunction<String, Module, Object>> value) {
        String name = layout.sheetName() == null || layout.sheetName().isBlank() ? defaultSheet : layout.sheetName();
        Sheet sh = wb.createSheet(name);
        CellStyle head = wb.createCellStyle();
        Font bold = wb.createFont();
        bold.setBold(true);
        head.setFont(bold);
        head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        CellStyle decimal = wb.createCellStyle();
        decimal.setDataFormat(wb.createDataFormat().getFormat("0.0"));
        int r = 0;
        if (layout.headingBlock() && heading != null && !heading.isEmpty()) {
            for (String[] m : heading) {
                Row row = sh.createRow(r++);
                Cell c = row.createCell(0);
                c.setCellValue(m[0]);
                c.setCellStyle(head);
                if (m.length > 1) row.createCell(1).setCellValue(m[1] == null ? "" : m[1]);
            }
            r++;
        }
        // the columns, the repeating ones spread over the modules
        record Col(String field, String heading, Module module) {
        }
        List<Col> cols = new ArrayList<>();
        for (ExportLayoutService.Column c : layout.columns()) {
            ExportLayoutService.Field f = kind.field(c.field());
            if (f == null) continue;
            if (f.repeats()) for (Module m : modules) cols.add(new Col(f.code(), c.heading().replace("{code}", m.code()), m));
            else cols.add(new Col(f.code(), c.heading(), null));
        }
        Row h = sh.createRow(r++);
        for (int i = 0; i < cols.size(); i++) {
            Cell c = h.createCell(i);
            c.setCellValue(cols.get(i).heading());
            c.setCellStyle(head);
        }
        for (T item : rows) {
            BiFunction<String, Module, Object> v = value.apply(item);
            Row row = sh.createRow(r++);
            for (int i = 0; i < cols.size(); i++) {
                Col col = cols.get(i);
                Object x = col.field().equals("BLANK") ? null : v.apply(col.field(), col.module());
                if (x == null) continue;
                Cell c = row.createCell(i);
                if (x instanceof BigDecimal b) {
                    c.setCellValue(b.doubleValue());
                    if (b.scale() > 0) c.setCellStyle(decimal);
                } else if (x instanceof Number n) c.setCellValue(n.doubleValue());
                else c.setCellValue(x.toString());
            }
        }
        for (int i = 0; i < cols.size(); i++) {
            int w = Math.max(6, Math.min(40, cols.get(i).heading().length() + 2));
            if (cols.get(i).field().equals("FULL_NAME") || cols.get(i).field().equals("OUTSTANDING") || cols.get(i).field().equals("PROGRAMME_NAME")) w = 36;
            sh.setColumnWidth(i, w * 256);
        }
        if (layout.headingBlock() && heading != null && !heading.isEmpty()) sh.setColumnWidth(0, Math.max(30, sh.getColumnWidth(0) / 256) * 256);
    }

    /** "M" → "Male", "F" → "Female". */
    public static String sexWord(String sex) {
        if (sex == null || sex.isBlank()) return null;
        return sex.trim().toUpperCase(java.util.Locale.ROOT).startsWith("F") ? "Female" : "Male";
    }
}
