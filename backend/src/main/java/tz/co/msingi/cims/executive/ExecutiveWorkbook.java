package tz.co.msingi.cims.executive;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import tz.co.msingi.cims.reporting.OverviewService;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;

/** b148: the executive report as Excel - the key figures against targets, what needs attention, and the programmes. */
final class ExecutiveWorkbook {

    private ExecutiveWorkbook() {
    }

    static byte[] xlsx(String institution, ExecutiveService.Dashboard d, OverviewService.Overview o) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);
            String year = d.year() == null ? "" : d.year().code();

            Sheet k = wb.createSheet("Key figures");
            row(k, 0, bold, institution + " - key figures " + year);
            row(k, 2, bold, "Figure", "Unit", "Now", "Target", "Status", "Note", "What it is");
            int r = 3;
            for (var x : d.kpis()) {
                Row row = k.createRow(r++);
                row.createCell(0).setCellValue(x.label());
                row.createCell(1).setCellValue("PERCENT".equals(x.unit()) ? "%" : "TZS".equals(x.unit()) ? "TZS" : "");
                num(row, 2, x.actual());
                num(row, 3, x.target());
                row.createCell(4).setCellValue(word(x.status(), x.lowerIsBetter()));
                row.createCell(5).setCellValue(x.note() == null ? "" : x.note());
                row.createCell(6).setCellValue(x.hint());
            }
            width(k, 7);

            Sheet a = wb.createSheet("Needs attention");
            row(a, 0, bold, "Needs attention", "How many", "Detail");
            r = 1;
            for (var x : d.attention()) {
                Row row = a.createRow(r++);
                row.createCell(0).setCellValue(x.title());
                row.createCell(1).setCellValue(x.count());
                row.createCell(2).setCellValue(x.detail());
            }
            if (d.attention().isEmpty()) a.createRow(1).createCell(0).setCellValue("Nothing needs attention.");
            width(a, 3);

            Sheet p = wb.createSheet("By programme");
            row(p, 0, bold, "Code", "Programme", "Students", "New students", "Places", "Billed (TZS)", "Collected (TZS)", "Outstanding (TZS)",
                    "Assessed", "Passed", "Applicants (first choice)", "Places in the window", "Needs attention");
            r = 1;
            for (OverviewService.ProgrammeRow x : o.programmes()) {
                Row row = p.createRow(r++);
                row.createCell(0).setCellValue(x.code());
                row.createCell(1).setCellValue(x.name());
                row.createCell(2).setCellValue(x.students());
                row.createCell(3).setCellValue(x.newStudents());
                if (x.places() != null) row.createCell(4).setCellValue(x.places());
                num(row, 5, x.billed());
                num(row, 6, x.collected());
                num(row, 7, x.outstanding());
                row.createCell(8).setCellValue(x.assessed());
                row.createCell(9).setCellValue(x.passed());
                row.createCell(10).setCellValue(x.applicants());
                row.createCell(11).setCellValue(x.windowPlaces());
                row.createCell(12).setCellValue(String.join("; ", x.attention()));
            }
            width(p, 13);
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not write the executive report", e);
        }
    }

    static String word(String status, boolean lowerIsBetter) {
        return switch (status) {
            case "GREEN" -> lowerIsBetter ? "Within target" : "On target";
            case "AMBER" -> "Close to target";
            case "RED" -> lowerIsBetter ? "Above target" : "Below target";
            default -> "No target";
        };
    }

    private static void num(Row row, int c, BigDecimal v) {
        if (v != null) row.createCell(c).setCellValue(v.doubleValue());
    }

    private static void row(Sheet s, int r, CellStyle style, String... values) {
        Row row = s.createRow(r);
        for (int i = 0; i < values.length; i++) {
            var cell = row.createCell(i);
            cell.setCellValue(values[i]);
            cell.setCellStyle(style);
        }
    }

    private static void width(Sheet s, int columns) {
        for (int i = 0; i < columns; i++) s.setColumnWidth(i, i == 0 || i == 1 || i == 6 ? 40 * 256 : 16 * 256);
    }
}
