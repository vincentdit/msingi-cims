package tz.co.msingi.cims.console.executive;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;

/** b171: Msingi's executive report as Excel - the key figures against targets, every college, and what needs attention. */
final class PlatformExecutiveWorkbook {

    private PlatformExecutiveWorkbook() {
    }

    static byte[] xlsx(PlatformExecutiveService.Dashboard d) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);

            Sheet k = wb.createSheet("Key figures");
            row(k, 0, bold, "Msingi Technologies Ltd - CIMS key figures " + d.year());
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
            width(k, 7, 0, 6);

            Sheet c = wb.createSheet("Colleges");
            row(c, 0, bold, "Code", "Institution", "Status", "Students", "Applications " + d.year(), "Staff signed in (30 days)", "Last sign-in",
                    "SMS waiting for a bundle", "At NACTVET", "Owed to Msingi (TZS)", "Overdue (TZS)", "Contract", "Contract ends", "Support tickets open");
            r = 1;
            for (var x : d.colleges()) {
                Row row = c.createRow(r++);
                row.createCell(0).setCellValue(x.code());
                row.createCell(1).setCellValue(x.name());
                row.createCell(2).setCellValue(x.status());
                row.createCell(3).setCellValue(x.students());
                row.createCell(4).setCellValue(x.applications());
                row.createCell(5).setCellValue(x.staffActive());
                row.createCell(6).setCellValue(x.lastSignIn() == null ? "never" : x.lastSignIn().atZoneSameInstant(PlatformExecutiveService.EAT).toLocalDate().toString());
                row.createCell(7).setCellValue(x.smsWaiting());
                row.createCell(8).setCellValue(x.atNactvet());
                num(row, 9, x.outstanding());
                num(row, 10, x.overdue());
                row.createCell(11).setCellValue(x.contract() == null ? "none" : x.contract());
                row.createCell(12).setCellValue(x.contractEnds() == null ? "" : x.contractEnds().toString());
                row.createCell(13).setCellValue(x.openTickets());
            }
            width(c, 14, 1, -1);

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
            width(a, 3, 0, 2);
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not write the report", e);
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

    private static void width(Sheet s, int columns, int wide1, int wide2) {
        for (int i = 0; i < columns; i++) s.setColumnWidth(i, i == wide1 || i == wide2 ? 42 * 256 : 18 * 256);
    }
}
