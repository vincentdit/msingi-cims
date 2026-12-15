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
 * <li>Sage 300: an Excel workbook with the GL journal entry sheets (Journal_Headers, Journal_Details), a Customers sheet for AR, and
 * (b392) the A/R invoice batch and the A/R receipt batches, so students' accounts in Sage 300 carry each invoice and receipt;</li>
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
            case "ar-invoices" -> new File(base + "-sage300-ar-invoices.xlsx", XLSX, sage300Invoices(x));
            case "ar-receipts" -> new File(base + "-sage300-ar-receipts.xlsx", XLSX, sage300Receipts(x));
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

    /**
     * b392: Sage 300 A/R invoice batch (Invoice_Batches, Invoices, Invoice_Details): invoices, credit notes (an invoice reduced or
     * cancelled, a waiver, discount, scholarship or write-off) and debit notes (one reversed), each line to its account. Sage 300 takes
     * only positive amounts, so the kind of document carries the direction (TEXTTRX 1 invoice, 2 debit note, 3 credit note).
     */
    static byte[] sage300Invoices(Stored x) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            CellStyle date = dateStyle(wb);
            Sheet b = wb.createSheet("Invoice_Batches");
            Sheet h = wb.createSheet("Invoices");
            Sheet d = wb.createSheet("Invoice_Details");
            header(b, "CNTBTCH", "BTCHDESC", "DATEBTCH");
            header(h, "CNTBTCH", "CNTITEM", "IDCUST", "IDINVC", "TEXTTRX", "INVCDESC", "DATEINVC");
            header(d, "CNTBTCH", "CNTITEM", "CNTLINE", "TEXTDESC", "IDACCTREV", "AMTEXTN");
            Row br = b.createRow(1);
            br.createCell(0).setCellValue(1);
            br.createCell(1).setCellValue("CIMS fees " + x.exportNo());
            dateCell(br, 2, x.upTo() == null ? LocalDate.now() : x.upTo(), date);
            int item = 0;
            int dr = 1;
            int n = 0;
            for (Document doc : x.documents()) {
                int textTrx = switch (doc.type()) {
                    case "INVOICE" -> 1;
                    case "CREDIT_NOTE", "ADJUSTMENT" -> 3;
                    case "ADJUSTMENT_REVERSAL" -> 2;
                    default -> 0;   // receipts and refunds: the receipt batch, or by hand
                };
                if (textTrx == 0) continue;
                item++;
                n++;
                Row hr = h.createRow(item);
                hr.createCell(0).setCellValue(1);
                hr.createCell(1).setCellValue(item);
                hr.createCell(2).setCellValue(doc.customerCode());
                hr.createCell(3).setCellValue(documentNo(doc, x, n));
                hr.createCell(4).setCellValue(textTrx);
                hr.createCell(5).setCellValue(SageService.cut(nz(doc.description()), 60));
                dateCell(hr, 6, doc.date(), date);
                int line = 0;
                for (DocLine l : doc.lines()) {
                    line += 20;
                    Row r = d.createRow(dr++);
                    r.createCell(0).setCellValue(1);
                    r.createCell(1).setCellValue(item);
                    r.createCell(2).setCellValue(line);
                    r.createCell(3).setCellValue(SageService.cut(nz(l.item()), 60));
                    r.createCell(4).setCellValue(l.account());
                    r.createCell(5).setCellValue(l.amount().abs().doubleValue());
                }
            }
            return bytes(wb);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The A/R document number: the invoice's own number; a credit or debit note made by CIMS gets the export's number and a count. */
    static String documentNo(Document doc, Stored x, int n) {
        if ("INVOICE".equals(doc.type()) && !doc.description().startsWith("Correction")) return SageService.cut(doc.reference(), 22);
        String tail = x.exportNo().replaceAll("[^0-9]", "");
        String prefix = switch (doc.type()) {
            case "ADJUSTMENT" -> "AD";
            case "ADJUSTMENT_REVERSAL", "INVOICE" -> "DN";
            default -> "CN";
        };
        return SageService.cut(prefix + tail + "-" + n, 22);
    }

    /**
     * b392: Sage 300 A/R receipt batches (Receipt_Batches, Receipts), one batch for each bank the money came into (its Sage 300 bank code);
     * each receipt is left unapplied for the cashier to apply in Sage. Receipts moved or reversed and refunds paid are listed to enter by
     * hand (Sage 300 takes them through its own adjustment and refund entry).
     */
    static byte[] sage300Receipts(Stored x) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            CellStyle date = dateStyle(wb);
            Sheet b = wb.createSheet("Receipt_Batches");
            Sheet h = wb.createSheet("Receipts");
            Sheet m = wb.createSheet("To enter by hand");
            header(b, "CODEPYMTYP", "CNTBTCH", "BATCHDESC", "DATEBTCH", "IDBANK");
            header(h, "CODEPYMTYP", "CNTBTCH", "CNTITEM", "IDCUST", "RMITTYPE", "IDRMIT", "DATERMIT", "AMTRMIT", "TEXTRMIT");
            header(m, "Date", "What", "Reference", "Customer code", "Customer name", "Amount", "Account", "Description");
            java.util.Map<String, Integer> batchOf = new java.util.LinkedHashMap<>();
            java.util.Map<Integer, Integer> items = new java.util.HashMap<>();
            int hr = 1;
            int mr = 1;
            for (Document doc : x.documents()) {
                if ("RECEIPT".equals(doc.type())) {
                    for (DocLine l : doc.lines()) {
                        String bank = x.bankCodes().getOrDefault(l.item(), "");
                        Integer batch = batchOf.get(bank);
                        if (batch == null) {
                            batch = batchOf.size() + 1;
                            batchOf.put(bank, batch);
                            Row br = b.createRow(batch);
                            br.createCell(0).setCellValue("CA");
                            br.createCell(1).setCellValue(batch);
                            br.createCell(2).setCellValue("CIMS receipts " + x.exportNo() + (bank.isEmpty() ? "" : " - " + bank));
                            dateCell(br, 3, x.upTo() == null ? LocalDate.now() : x.upTo(), date);
                            br.createCell(4).setCellValue(bank);
                        }
                        int item = items.merge(batch, 1, Integer::sum);
                        Row r = h.createRow(hr++);
                        r.createCell(0).setCellValue("CA");
                        r.createCell(1).setCellValue(batch);
                        r.createCell(2).setCellValue(item);
                        r.createCell(3).setCellValue(doc.customerCode());
                        r.createCell(4).setCellValue(1);
                        r.createCell(5).setCellValue(SageService.cut(doc.reference(), 24));
                        dateCell(r, 6, doc.date(), date);
                        r.createCell(7).setCellValue(l.amount().doubleValue());
                        r.createCell(8).setCellValue(SageService.cut(nz(doc.description()), 60));
                    }
                } else if (List.of("RECEIPT_REVERSAL", "REFUND", "REFUND_REVERSAL").contains(doc.type())) {
                    for (DocLine l : doc.lines()) {
                        Row r = m.createRow(mr++);
                        dateCell(r, 0, doc.date(), date);
                        r.createCell(1).setCellValue(SageService.label(doc.type()));
                        r.createCell(2).setCellValue(doc.reference());
                        r.createCell(3).setCellValue(doc.customerCode());
                        r.createCell(4).setCellValue(nz(doc.customerName()));
                        r.createCell(5).setCellValue(l.amount().abs().doubleValue());
                        r.createCell(6).setCellValue(l.account());
                        r.createCell(7).setCellValue(nz(doc.description()));
                    }
                }
            }
            for (Sheet sh : List.of(b, h, m)) for (int i = 0; i < 9; i++) sh.setColumnWidth(i, 16 * 256);
            return bytes(wb);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CellStyle dateStyle(XSSFWorkbook wb) {
        CellStyle date = wb.createCellStyle();
        date.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));
        return date;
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
