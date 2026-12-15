package tz.co.msingi.cims.finance.sage;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.sage.SageService.Customer;
import tz.co.msingi.cims.finance.sage.SageService.DocLine;
import tz.co.msingi.cims.finance.sage.SageService.Document;
import tz.co.msingi.cims.finance.sage.SageService.JournalDay;
import tz.co.msingi.cims.finance.sage.SageService.JournalLine;
import tz.co.msingi.cims.finance.sage.SageService.Stored;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * The files of a Sage export, in each product's import layout:
 * <ul>
 * <li>Sage Pastel (Partner, Xpress, Evolution): the 18-column journal batch layout without a header row — a general-ledger journal
 * (G lines) and a customer batch (D lines, each with its contra account), so students' accounts in Pastel carry each invoice and
 * receipt;</li>
 * <li>Sage 300: an Excel workbook with the GL journal entry sheets (Journal_Headers, Journal_Details), and a Customers sheet for AR;</li>
 * <li>Sage Business Cloud Accounting: the journal import CSV (Reference, Date, Description, Nominal Code, Details, VAT, Debit, Credit).</li>
 * </ul>
 * The register (Excel) lists every document per customer, for any product.
 */
final class SageFiles {

    static final String CSV = "text/csv";
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    record File(String name, String contentType, byte[] body) {
    }

    private SageFiles() {
    }

    static File file(Stored x, String what, String product, List<Customer> all) {
        String p = product == null ? x.product() : product;
        String base = x.exportNo().toLowerCase();
        return switch (what) {
            case "journal" -> switch (p) {
                case "PASTEL" -> new File(base + "-pastel-journal.csv", CSV, csv(pastelJournal(x)));
                case "SAGE300" -> new File(base + "-sage300-gl-journal.xlsx", XLSX, sage300Journal(x));
                default -> new File(base + "-sage-accounting-journal.csv", CSV, csv(sbcaJournal(x)));
            };
            case "customer-batch" -> new File(base + "-pastel-customer-batch.csv", CSV, csv(pastelCustomerBatch(x)));
            case "customers" -> customers(base, p, x.customers(), x.settings().customerGroup());
            case "all-customers" -> customers("sage-all-customers", p, all, x.settings().customerGroup());
            case "register" -> new File(base + "-register.xlsx", XLSX, register(x));
            default -> throw new BusinessRuleException("NOT_FOUND", "No such file");
        };
    }

    // ------------------------------------------------------------------ Pastel

    static int period(LocalDate d, int fyStartMonth) {
        return (d.getMonthValue() - fyStartMonth + 12) % 12 + 1;
    }

    /** One Pastel batch line: Period, Date, GDC, Account, Reference, Description, Amount (+DR/−CR), Tax type, Tax amount, Open item,
     * Project, Contra account, Exchange rate, Bank exchange rate, Batch ID, Discount tax type, Discount amount, Home amount. */
    private static String pastelLine(LocalDate d, int fy, String gdc, String account, String ref, String desc, BigDecimal amount, String openItem,
                                     String contra) {
        String a = money(amount);
        return String.join(",", String.valueOf(period(d, fy)), DMY.format(d), gdc, account, plain(ref, 8), plain(desc, 36), a, "0", "0.00",
                openItem, "", contra, "1", "1", "", "0", "0.00", a);
    }

    static String pastelJournal(Stored x) {
        StringBuilder b = new StringBuilder();
        int fy = x.settings().fyStartMonth();
        for (JournalDay day : x.days()) {
            for (JournalLine l : day.lines()) {
                b.append(pastelLine(day.date(), fy, "G", SageService.pastelAccount(l.account()), day.reference(), l.label(),
                        l.debit().subtract(l.credit()), "", "")).append("\r\n");
            }
        }
        return b.toString();
    }

    static String pastelCustomerBatch(Stored x) {
        StringBuilder b = new StringBuilder();
        int fy = x.settings().fyStartMonth();
        for (Document d : x.documents()) {
            for (DocLine l : d.lines()) {
                BigDecimal onCustomer = l.amount().negate();
                b.append(pastelLine(d.date(), fy, "D", d.customerCode(), pastelRef(d), d.description(), onCustomer,
                        onCustomer.signum() > 0 ? "O" : "A", SageService.pastelAccount(l.account()))).append("\r\n");
            }
        }
        return b.toString();
    }

    /** Pastel's reference has 8 characters: a letter for the kind of document and the last 7 digits of its number. */
    static String pastelRef(Document d) {
        String letter = switch (d.type()) {
            case "INVOICE" -> "I";
            case "CREDIT_NOTE" -> "C";
            case "RECEIPT", "RECEIPT_REVERSAL" -> "R";
            case "ADJUSTMENT", "ADJUSTMENT_REVERSAL" -> "A";
            default -> "F";
        };
        String digits = d.reference().replaceAll("[^0-9]", "");
        if (digits.isEmpty()) digits = String.valueOf(d.sourceId());
        return letter + (digits.length() > 7 ? digits.substring(digits.length() - 7) : digits);
    }

    // ------------------------------------------------------------------ Sage 300

    static byte[] sage300Journal(Stored x) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            CellStyle date = wb.createCellStyle();
            date.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));
            Sheet h = wb.createSheet("Journal_Headers");
            Sheet dsh = wb.createSheet("Journal_Details");
            header(h, "BATCHID", "BTCHENTRY", "SRCELEDGER", "SRCETYPE", "DATEENTRY", "JRNLDESC");
            header(dsh, "BATCHNBR", "JOURNALID", "TRANSNBR", "ACCTID", "TRANSAMT", "TRANSDESC", "TRANSREF", "TRANSDATE", "SRCELDGR", "SRCETYPE");
            int entry = 0;
            int r = 1;
            for (JournalDay day : x.days()) {
                entry++;
                String e = String.format("%05d", entry);
                Row hr = h.createRow(entry);
                hr.createCell(0).setCellValue("000001");
                hr.createCell(1).setCellValue(e);
                hr.createCell(2).setCellValue("GL");
                hr.createCell(3).setCellValue("JE");
                dateCell(hr, 4, day.date(), date);
                hr.createCell(5).setCellValue("CIMS fees " + DMY.format(day.date()) + " (" + x.exportNo() + ")");
                int t = 0;
                for (JournalLine l : day.lines()) {
                    t += 20;
                    Row dr = dsh.createRow(r++);
                    dr.createCell(0).setCellValue("000001");
                    dr.createCell(1).setCellValue(e);
                    dr.createCell(2).setCellValue(t);
                    dr.createCell(3).setCellValue(l.account());
                    dr.createCell(4).setCellValue(l.debit().subtract(l.credit()).doubleValue());
                    dr.createCell(5).setCellValue(SageService.cut(l.label(), 60));
                    dr.createCell(6).setCellValue(day.reference());
                    dateCell(dr, 7, day.date(), date);
                    dr.createCell(8).setCellValue("GL");
                    dr.createCell(9).setCellValue("JE");
                }
            }
            return bytes(wb);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static File customers(String base, String product, List<Customer> list, String group) {
        if ("SAGE300".equals(product)) {
            try (XSSFWorkbook wb = new XSSFWorkbook()) {
                Sheet s = wb.createSheet("Customers");
                header(s, "IDCUST", "NAMECUST", "IDGRP", "TEXTPHON1", "EMAIL1");
                int r = 1;
                for (Customer c : list) {
                    Row row = s.createRow(r++);
                    row.createCell(0).setCellValue(c.code());
                    row.createCell(1).setCellValue(SageService.cut(c.name(), 60));
                    row.createCell(2).setCellValue(nz(group));
                    row.createCell(3).setCellValue(nz(c.phone()));
                    row.createCell(4).setCellValue(nz(c.email()));
                }
                return new File(base + "-sage300-customers.xlsx", XLSX, bytes(wb));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        StringBuilder b = new StringBuilder("Customer code,Name,Registration number,Phone,Email,Kind\r\n");
        for (Customer c : list) {
            b.append(String.join(",", q(c.code()), q(c.name()), q(c.registrationNo()), q(c.phone()), q(c.email()), q(kind(c.payerType())))).append("\r\n");
        }
        return new File(base + ("PASTEL".equals(product) ? "-pastel" : "-sage-accounting") + "-customers.csv", CSV, csv(b.toString()));
    }

    // ------------------------------------------------------------------ Sage Business Cloud Accounting

    static String sbcaJournal(Stored x) {
        StringBuilder b = new StringBuilder("Reference,Date,Description,Nominal Code,Details,Include on VAT/Tax Return?,Debit,Credit\r\n");
        for (JournalDay day : x.days()) {
            String desc = "CIMS fees " + DMY.format(day.date());
            for (JournalLine l : day.lines()) {
                b.append(String.join(",", day.reference(), DMY.format(day.date()), q(desc), q(l.account()), q(l.label()), "N",
                        l.debit().signum() > 0 ? money(l.debit()) : "0.00", l.credit().signum() > 0 ? money(l.credit()) : "0.00")).append("\r\n");
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ register (any product)

    static byte[] register(Stored x) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            CellStyle date = wb.createCellStyle();
            date.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd/mm/yyyy"));
            CellStyle num = wb.createCellStyle();
            num.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("#,##0.00"));
            Sheet s = wb.createSheet("Documents");
            header(s, "Date", "Type", "Reference", "Customer code", "Customer name", "Account", "Item", "Debit customer", "Credit customer", "Description",
                    "Original date");
            int r = 1;
            for (Document d : x.documents()) {
                for (DocLine l : d.lines()) {
                    Row row = s.createRow(r++);
                    dateCell(row, 0, d.date(), date);
                    row.createCell(1).setCellValue(SageService.label(d.type()));
                    row.createCell(2).setCellValue(d.reference());
                    row.createCell(3).setCellValue(d.customerCode());
                    row.createCell(4).setCellValue(nz(d.customerName()));
                    row.createCell(5).setCellValue(l.account());
                    row.createCell(6).setCellValue(nz(l.item()));
                    BigDecimal c = l.amount().negate();
                    if (c.signum() > 0) money(row, 7, c, num);
                    else money(row, 8, c.negate(), num);
                    row.createCell(9).setCellValue(nz(d.description()));
                    dateCell(row, 10, d.originalDate(), date);
                }
            }
            Sheet j = wb.createSheet("Journal");
            header(j, "Date", "Reference", "Account", "Description", "Debit", "Credit");
            r = 1;
            for (JournalDay day : x.days()) {
                for (JournalLine l : day.lines()) {
                    Row row = j.createRow(r++);
                    dateCell(row, 0, day.date(), date);
                    row.createCell(1).setCellValue(day.reference());
                    row.createCell(2).setCellValue(l.account());
                    row.createCell(3).setCellValue(l.label());
                    if (l.debit().signum() > 0) money(row, 4, l.debit(), num);
                    if (l.credit().signum() > 0) money(row, 5, l.credit(), num);
                }
            }
            Sheet c = wb.createSheet("New customers");
            header(c, "Customer code", "Name", "Registration number", "Phone", "Email", "Kind");
            r = 1;
            for (Customer k : x.customers()) {
                Row row = c.createRow(r++);
                row.createCell(0).setCellValue(k.code());
                row.createCell(1).setCellValue(nz(k.name()));
                row.createCell(2).setCellValue(nz(k.registrationNo()));
                row.createCell(3).setCellValue(nz(k.phone()));
                row.createCell(4).setCellValue(nz(k.email()));
                row.createCell(5).setCellValue(kind(k.payerType()));
            }
            for (Sheet sh : List.of(s, j, c)) for (int i = 0; i < 11; i++) sh.setColumnWidth(i, 16 * 256);
            return bytes(wb);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String kind(String payerType) {
        return switch (payerType) {
            case "STUDENT" -> "Student";
            case "APPLICANT" -> "Applicant";
            case "SPONSOR" -> "Sponsor";
            default -> "Customer";
        };
    }

    private static void header(Sheet s, String... names) {
        Row r = s.createRow(0);
        for (int i = 0; i < names.length; i++) r.createCell(i).setCellValue(names[i]);
    }

    private static void dateCell(Row r, int i, LocalDate d, CellStyle style) {
        if (d == null) return;
        var c = r.createCell(i);
        c.setCellValue(d);
        c.setCellStyle(style);
    }

    private static void money(Row r, int i, BigDecimal v, CellStyle style) {
        var c = r.createCell(i);
        c.setCellValue(v.doubleValue());
        c.setCellStyle(style);
    }

    static String money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** Pastel text: no commas or quotes, cut to the field's length */
    private static String plain(String s, int max) {
        return SageService.cut(nz(s).replace(',', ' ').replace('"', '\'').replace('\r', ' ').replace('\n', ' ').trim(), max);
    }

    private static String q(String s) {
        if (s == null) return "";
        String v = s.replace('\r', ' ').replace('\n', ' ');
        if (v.matches("^[=+\\-@].*")) v = "'" + v;   // never a formula when opened in Excel
        return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static byte[] csv(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] bytes(XSSFWorkbook wb) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        return out.toByteArray();
    }
}
