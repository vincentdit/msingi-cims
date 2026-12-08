package tz.co.msingi.cims.finance.reports;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.common.document.HtmlTemplate;
import tz.co.msingi.cims.common.document.OfficialMarks;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.finance.reports.StudentFinanceService.InvoiceLine;
import tz.co.msingi.cims.finance.reports.StudentFinanceService.PaymentLine;
import tz.co.msingi.cims.finance.reports.StudentFinanceService.Report;
import tz.co.msingi.cims.finance.reports.StudentFinanceService.StudentRow;
import tz.co.msingi.cims.finance.reports.StudentFinanceService.StudentStatement;
import tz.co.msingi.cims.platform.branding.PrincipalService;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * b219: the Bursar's office documents on students' fees, under the college's letterhead (logo, name, NACTVET registration and
 * contacts): the payment history / programme report (all the students of the choice, with totals) and each student's statement
 * (fees billed, payments with receipt, method and reference, balance), as a PDF to print or an Excel workbook.
 */
@Component
@RequiredArgsConstructor
public class FinanceDocuments {

    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final Pattern HEX = Pattern.compile("#[0-9A-Fa-f]{6}");

    private final TenantRepository tenants;
    private final PrincipalService principal;

    /** Who is printing: the college's name, short name, NACTVET number, contacts, colour and logo. */
    record Head(String name, String shortName, String nactvetNo, String contacts, String colour, OfficialMarks.Image logo) {
    }

    Head head() {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        String shortName = t.getShortName() == null || t.getShortName().isBlank()
                ? Stream.of(t.getName().split("\\s+")).filter(w -> !w.isEmpty()).limit(3).map(w -> w.substring(0, 1)).collect(Collectors.joining()).toUpperCase(Locale.ROOT)
                : t.getShortName().length() > 6 ? t.getShortName().substring(0, 6) : t.getShortName();
        Object c = t.getBranding() == null ? null : t.getBranding().get("primaryColor");
        String colour = c instanceof String s && HEX.matcher(s).matches() ? s : "#1F4E8C";
        String contacts = Stream.of(t.getContactPhone(), t.getContactEmail()).filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" · "));
        return new Head(t.getName(), shortName, t.getNactvetRegNo(), contacts, colour, principal.logo());
    }

    // ================================================================== PDF

    byte[] reportPdf(Report r, String title) {
        Head h = head();
        StringBuilder b = new StringBuilder(start(h, title, true));
        b.append(letterhead(h, title, r.scope()));
        b.append(tiles(r.totals()));
        b.append("<table class=\"grid\"><thead><tr><th>S/N</th><th>Reg. no.</th><th>Name</th><th>Programme</th><th>Level</th>")
                .append("<th class=\"r\">Billed</th><th class=\"r\">Paid</th><th class=\"r\">Balance</th><th class=\"r\">Payments</th><th>Last payment</th></tr></thead><tbody>");
        int n = 0;
        for (StudentRow s : r.rows()) {
            b.append("<tr><td>").append(++n).append("</td><td class=\"nw\">").append(x(s.registrationNo())).append("</td><td>").append(x(s.name()))
                    .append("</td><td>").append(x(s.programmeCode())).append("</td><td class=\"nw\">").append(x(s.levelLabel()))
                    .append("</td><td class=\"r\">").append(tzs(s.billed())).append("</td><td class=\"r\">").append(tzs(s.paid()))
                    .append("</td><td class=\"r").append(s.balance().signum() > 0 ? " owe" : "").append("\">").append(tzs(s.balance()))
                    .append("</td><td class=\"r\">").append(s.payments()).append("</td><td class=\"nw\">").append(s.lastPaidAt() == null ? "—" : DAY.format(s.lastPaidAt().atZoneSameInstant(ZONE)))
                    .append("</td></tr>");
        }
        if (r.rows().isEmpty()) b.append("<tr><td colspan=\"10\" class=\"none\">No students match.</td></tr>");
        b.append("<tr class=\"total\"><td colspan=\"5\">Total (").append(r.totals().students()).append(" students)</td><td class=\"r\">")
                .append(tzs(r.totals().billed())).append("</td><td class=\"r\">").append(tzs(r.totals().paid())).append("</td><td class=\"r\">")
                .append(tzs(r.totals().balance())).append("</td><td class=\"r\">").append(r.totals().payments()).append("</td><td></td></tr>");
        b.append("</tbody></table>").append(footnote()).append("</body></html>");
        return PdfRenderer.render(b.toString(), title);
    }

    byte[] statementsPdf(List<StudentStatement> list, String title) {
        Head h = head();
        StringBuilder b = new StringBuilder(start(h, title, false));
        boolean first = true;
        for (StudentStatement s : list) {
            b.append("<div").append(first ? "" : " class=\"page\"").append(">");
            first = false;
            statementBody(b, h, s);
            b.append("</div>");
        }
        if (list.isEmpty()) b.append(letterhead(h, title, "")).append("<p class=\"none\">No students match.</p>");
        b.append("</body></html>");
        return PdfRenderer.render(b.toString(), title);
    }

    private void statementBody(StringBuilder b, Head h, StudentStatement s) {
        StudentRow st = s.student();
        b.append(letterhead(h, "Student fees statement", (s.academicYear() == null ? "All academic years" : "Academic year " + s.academicYear()) + (s.period() == null ? "" : " · " + s.period())));
        b.append("<table class=\"who\"><tr><th>Student</th><td><b>").append(x(st.name())).append("</b></td><th>Registration no.</th><td>")
                .append(x(st.registrationNo())).append("</td></tr><tr><th>Programme</th><td>").append(x(st.programmeCode() + " " + st.programmeName()))
                .append("</td><th>Level</th><td>").append(x(st.levelLabel())).append("</td></tr><tr><th>Phone</th><td>").append(x(st.phone()))
                .append("</td><th>Status</th><td>").append(x(cap(st.status()))).append("</td></tr></table>");
        BigDecimal billed = s.invoices().stream().filter(i -> live(i.status())).map(InvoiceLine::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid = s.invoices().stream().filter(i -> live(i.status())).map(InvoiceLine::paid).reduce(BigDecimal.ZERO, BigDecimal::add);
        b.append("<table class=\"tiles\"><tr>").append(tile("Billed", "TZS " + tzs(billed), null)).append(tile("Paid", "TZS " + tzs(paid), "ok"))
                .append(tile("Balance", "TZS " + tzs(billed.subtract(paid)), billed.subtract(paid).signum() > 0 ? "owe" : "ok"))
                .append(tile("Payments", String.valueOf(s.payments().stream().filter(p -> !"REVERSED".equals(p.status())).count()), null)).append("</tr></table>");
        b.append("<h3>Payments</h3><table class=\"grid\"><thead><tr><th>Date</th><th>Receipt</th><th>Method</th><th>Reference</th><th>For</th>")
                .append("<th class=\"r\">Amount (TZS)</th></tr></thead><tbody>");
        BigDecimal sum = BigDecimal.ZERO;
        for (PaymentLine p : s.payments()) {
            boolean rev = "REVERSED".equals(p.status());
            if (!rev) sum = sum.add(p.amount());
            b.append("<tr").append(rev ? " class=\"rev\"" : "").append("><td class=\"nw\">").append(when(p.paidAt())).append("</td><td class=\"nw\">")
                    .append(x(p.receiptNo())).append("</td><td>").append(x(p.method())).append("</td><td>").append(x(p.reference()))
                    .append("</td><td>").append(x(p.invoiceNo())).append(rev ? " (reversed)" : "").append("<div class=\"sub\">").append(x(p.invoiceDescription()))
                    .append("</div></td><td class=\"r\">").append(tzs(p.amount())).append("</td></tr>");
        }
        if (s.payments().isEmpty()) b.append("<tr><td colspan=\"6\" class=\"none\">No payments recorded.</td></tr>");
        b.append("<tr class=\"total\"><td colspan=\"5\">Total paid</td><td class=\"r\">").append(tzs(sum)).append("</td></tr></tbody></table>");
        b.append("<h3>Fees billed</h3><table class=\"grid\"><thead><tr><th>Invoice</th><th>Description</th><th>Year</th><th>Issued</th>")
                .append("<th class=\"r\">Amount</th><th class=\"r\">Paid</th><th class=\"r\">Balance</th><th>Status</th></tr></thead><tbody>");
        for (InvoiceLine i : s.invoices()) {
            b.append("<tr").append(live(i.status()) ? "" : " class=\"rev\"").append("><td class=\"nw\">").append(x(i.invoiceNo())).append("</td><td>")
                    .append(x(i.description())).append("</td><td class=\"nw\">").append(x(i.academicYear() == null ? "—" : i.academicYear()))
                    .append("</td><td class=\"nw\">").append(i.issuedAt() == null ? "—" : DAY.format(i.issuedAt().atZoneSameInstant(ZONE)))
                    .append("</td><td class=\"r\">").append(tzs(i.total())).append("</td><td class=\"r\">").append(tzs(i.paid()))
                    .append("</td><td class=\"r").append(i.balance().signum() > 0 ? " owe" : "").append("\">").append(tzs(i.balance()))
                    .append("</td><td>").append(x(cap(i.status()))).append("</td></tr>");
        }
        if (s.invoices().isEmpty()) b.append("<tr><td colspan=\"8\" class=\"none\">No fees billed.</td></tr>");
        b.append("<tr class=\"total\"><td colspan=\"4\">Total</td><td class=\"r\">").append(tzs(billed)).append("</td><td class=\"r\">").append(tzs(paid))
                .append("</td><td class=\"r\">").append(tzs(billed.subtract(paid))).append("</td><td></td></tr></tbody></table>");
        b.append(footnote());
    }

    byte[] statementPdf(StudentStatement s) {
        return statementsPdf(List.of(s), "Fees statement " + s.student().registrationNo());
    }

    private String start(Head h, String title, boolean landscape) {
        return """
                <!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" lang="en"><head><meta charset="UTF-8" /><title>%s</title><style>
                @page { size: A4 %s; margin: 12mm 11mm 14mm 11mm;
                  @bottom-left { content: "%s · %s"; font-family: Helvetica, Arial, sans-serif; font-size: 7pt; color: #6b7280; }
                  @bottom-right { content: "Page " counter(page) " of " counter(pages); font-family: Helvetica, Arial, sans-serif; font-size: 7pt; color: #6b7280; } }
                body { font-family: Helvetica, Arial, sans-serif; font-size: 8.5pt; color: #1f2937; }
                .head { width: 100%%; border-collapse: collapse; border-bottom: 2.5pt solid %s; margin-bottom: 8pt; }
                .head td { vertical-align: middle; padding: 0 0 6pt 0; }
                .badge { width: 46pt; height: 46pt; background: %s; color: #ffffff; font-weight: bold; font-size: 13pt; text-align: center; line-height: 46pt; border-radius: 23pt; }
                .inst { font-size: 13pt; font-weight: bold; color: #111827; }
                .muted { color: #6b7280; font-size: 7.5pt; }
                .title { text-align: right; } .title h1 { font-size: 12pt; margin: 0; color: %s; } .title .scope { font-size: 8pt; color: #374151; }
                h3 { font-size: 9.5pt; margin: 10pt 0 3pt 0; color: %s; }
                table.grid { width: 100%%; border-collapse: collapse; -fs-table-paginate: paginate; }
                thead { display: table-header-group; }
                table.grid th { background: #f3f4f6; color: #374151; font-weight: bold; padding: 3pt 4pt; border-bottom: 0.8pt solid #9ca3af; text-align: left; }
                table.grid td { padding: 2.5pt 4pt; border-bottom: 0.4pt solid #e5e7eb; vertical-align: top; }
                table.grid tr { page-break-inside: avoid; }
                tr.total td { font-weight: bold; border-top: 0.8pt solid #6b7280; border-bottom: none; }
                tr.rev td { color: #9ca3af; }
                .r { text-align: right !important; } .nw { white-space: nowrap; } .owe { color: #b45309; font-weight: bold; }
                .sub { color: #6b7280; font-size: 7pt; } .none { color: #6b7280; font-style: italic; text-align: center; padding: 8pt; }
                table.tiles { width: 100%%; table-layout: fixed; border-collapse: separate; border-spacing: 4pt 0; margin: 0 0 8pt 0; }
                table.tiles td { border: 0.6pt solid #d1d5db; border-radius: 3pt; padding: 5pt 7pt; }
                table.tiles .k { color: #6b7280; font-size: 7pt; text-transform: uppercase; } table.tiles .v { font-size: 11pt; font-weight: bold; }
                table.tiles .ok { color: #047857; } table.tiles .owe { color: #b45309; }
                table.who { width: 100%%; border-collapse: collapse; margin-bottom: 8pt; }
                table.who th { text-align: left; color: #6b7280; font-weight: normal; width: 15%%; padding: 2pt 4pt 2pt 0; }
                table.who td { padding: 2pt 8pt 2pt 0; width: 35%%; }
                .page { page-break-before: always; }
                .foot { margin-top: 10pt; color: #6b7280; font-size: 7pt; }
                </style></head><body>""".formatted(x(title), landscape ? "landscape" : "portrait", x(h.shortName()), x(title),
                h.colour(), h.colour(), h.colour(), h.colour());
    }

    private static String letterhead(Head h, String title, String scope) {
        String badge = OfficialMarks.typed(h.logo(), null, null).badge(h.shortName(), 46);
        return "<table class=\"head\"><tr><td style=\"width: 56pt;\">" + badge + "</td><td><div class=\"inst\">" + x(h.name()) + "</div>"
                + (h.nactvetNo() == null || h.nactvetNo().isBlank() ? "" : "<div class=\"muted\">Registered by NACTVET: " + x(h.nactvetNo()) + "</div>")
                + (h.contacts().isBlank() ? "" : "<div class=\"muted\">" + x(h.contacts()) + "</div>")
                + "</td><td class=\"title\"><h1>" + x(title) + "</h1><div class=\"scope\">" + x(scope) + "</div><div class=\"muted\">Printed "
                + WHEN.format(OffsetDateTime.now(ZONE)) + "</div></td></tr></table>";
    }

    private static String tiles(StudentFinanceService.Totals t) {
        return "<table class=\"tiles\"><tr>" + tile("Students", String.valueOf(t.students()), null) + tile("Billed", "TZS " + tzs(t.billed()), null)
                + tile("Paid", "TZS " + tzs(t.paid()), "ok") + tile("Balance", "TZS " + tzs(t.balance()), t.balance().signum() > 0 ? "owe" : "ok")
                + tile("Fully paid / owing", t.fullyPaid() + " / " + t.owing(), null) + "</tr></table>";
    }

    private static String tile(String k, String v, String tone) {
        return "<td><div class=\"k\">" + x(k) + "</div><div class=\"v" + (tone == null ? "" : " " + tone) + "\">" + x(v) + "</div></td>";
    }

    private static String footnote() {
        return "<div class=\"foot\">Amounts in Tanzanian shillings. Fees billed include application and other fees paid before registration; cancelled "
                + "invoices and reversed payments are shown in grey and not counted. Produced by CIMS.</div>";
    }

    // ================================================================== Excel

    byte[] reportXlsx(Report r, String title, List<StudentStatement> statements) {
        Head h = head();
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb, h.colour());
            Sheet sh = wb.createSheet("Summary");
            int row = letterhead(wb, sh, st, h, title, r.scope(), 10);
            String[] k = {"Students", "Billed (TZS)", "Paid (TZS)", "Balance (TZS)", "Fully paid", "Owing"};
            Object[] v = {r.totals().students(), r.totals().billed(), r.totals().paid(), r.totals().balance(), r.totals().fullyPaid(), r.totals().owing()};
            for (int i = 0; i < k.length; i++) {
                Row tr = sh.createRow(row++);
                cell(tr, 1, k[i], st.label);
                cell(tr, 2, v[i], v[i] instanceof BigDecimal ? st.moneyBoldLeft : st.boldLeft);
            }
            row++;
            String[] cols = {"#", "Reg. no.", "Name", "Programme", "NTA level", "Year", "Status", "Billed", "Paid", "Balance", "Payments", "Last payment"};
            Row hr = sh.createRow(row++);
            for (int i = 0; i < cols.length; i++) cell(hr, i, cols[i], st.head);
            int first = row, n = 0;
            for (StudentRow s : r.rows()) {
                Row x = sh.createRow(row++);
                cell(x, 0, ++n, st.text);
                cell(x, 1, s.registrationNo(), st.text);
                cell(x, 2, s.name(), st.text);
                cell(x, 3, s.programmeCode(), st.text);
                cell(x, 4, s.ntaLevel() == null ? "" : "NTA " + s.ntaLevel(), st.text);
                cell(x, 5, s.yearOfStudy(), st.text);
                cell(x, 6, cap(s.status()), st.text);
                cell(x, 7, s.billed(), st.money);
                cell(x, 8, s.paid(), st.money);
                cell(x, 9, s.balance(), s.balance().signum() > 0 ? st.moneyOwe : st.money);
                cell(x, 10, s.payments(), st.text);
                cell(x, 11, s.lastPaidAt() == null ? "" : DAY.format(s.lastPaidAt().atZoneSameInstant(ZONE)), st.text);
            }
            Row t = sh.createRow(row);
            cell(t, 0, "Total", st.totalText);
            for (int i = 1; i < 7; i++) cell(t, i, "", st.totalText);
            for (int c = 7; c <= 9; c++) {
                String col = String.valueOf((char) ('A' + c));
                t.createCell(c).setCellFormula(r.rows().isEmpty() ? "0" : "SUM(" + col + (first + 1) + ":" + col + row + ")");
                t.getCell(c).setCellStyle(st.moneyTotal);
            }
            cell(t, 10, r.totals().payments(), st.totalText);
            cell(t, 11, "", st.totalText);
            int[] widths = {5, 22, 30, 12, 10, 6, 11, 15, 15, 15, 10, 14};
            for (int i = 0; i < widths.length; i++) sh.setColumnWidth(i, widths[i] * 256);
            if (!r.rows().isEmpty()) sh.setAutoFilter(new CellRangeAddress(first - 1, row - 1, 0, cols.length - 1));
            sh.createFreezePane(0, first);
            landscape(sh);
            if (statements != null) {
                Set<String> names = new HashSet<>(Set.of("Summary"));
                for (StudentStatement s : statements) statementSheet(wb, st, h, s, sheetName(s.student().registrationNo(), names));
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    byte[] statementXlsx(StudentStatement s) {
        Head h = head();
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            statementSheet(wb, new Styles(wb, h.colour()), h, s, "Statement");
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void statementSheet(Workbook wb, Styles st, Head h, StudentStatement s, String name) {
        Sheet sh = wb.createSheet(name);
        StudentRow p = s.student();
        int row = letterhead(wb, sh, st, h, "Student fees statement", (s.academicYear() == null ? "All academic years" : "Academic year " + s.academicYear()) + (s.period() == null ? "" : " · " + s.period()), 7);
        String[][] who = {{"Student", p.name(), "Registration no.", p.registrationNo()},
                {"Programme", p.programmeCode() + " " + p.programmeName(), "Level", p.levelLabel()},
                {"Phone", p.phone(), "Status", cap(p.status())}};
        for (String[] w : who) {
            Row r = sh.createRow(row++);
            cell(r, 0, w[0], st.label);
            cell(r, 1, w[1], st.bold);
            cell(r, 4, w[2], st.label);
            cell(r, 5, w[3], st.bold);
            sh.addMergedRegion(new CellRangeAddress(r.getRowNum(), r.getRowNum(), 1, 3));
        }
        row++;
        Row ph = sh.createRow(row++);
        cell(ph, 0, "Payments", st.section);
        String[] pc = {"Date", "Receipt", "Method", "Reference", "Invoice", "For", "Amount (TZS)"};
        Row hr = sh.createRow(row++);
        for (int i = 0; i < pc.length; i++) cell(hr, i, pc[i], st.head);
        BigDecimal sum = BigDecimal.ZERO;
        for (PaymentLine x : s.payments()) {
            boolean rev = "REVERSED".equals(x.status());
            if (!rev) sum = sum.add(x.amount());
            Row r = sh.createRow(row++);
            cell(r, 0, when(x.paidAt()), st.text);
            cell(r, 1, x.receiptNo(), st.text);
            cell(r, 2, x.method(), st.text);
            cell(r, 3, x.reference(), st.text);
            cell(r, 4, x.invoiceNo() + (rev ? " (reversed)" : ""), st.text);
            cell(r, 5, x.invoiceDescription(), st.text);
            cell(r, 6, x.amount(), rev ? st.moneyGrey : st.money);
        }
        if (s.payments().isEmpty()) cell(sh.createRow(row++), 0, "No payments recorded.", st.text);
        Row pt = sh.createRow(row++);
        for (int i = 0; i < 6; i++) cell(pt, i, i == 0 ? "Total paid" : "", st.totalText);
        cell(pt, 6, sum, st.moneyTotal);
        row++;
        cell(sh.createRow(row++), 0, "Fees billed", st.section);
        String[] ic = {"Invoice", "Description", "Year", "Issued", "Amount (TZS)", "Paid (TZS)", "Balance (TZS)", "Status"};
        Row ih = sh.createRow(row++);
        for (int i = 0; i < ic.length; i++) cell(ih, i, ic[i], st.head);
        BigDecimal billed = BigDecimal.ZERO, paid = BigDecimal.ZERO;
        for (InvoiceLine i : s.invoices()) {
            boolean live = live(i.status());
            if (live) {
                billed = billed.add(i.total());
                paid = paid.add(i.paid());
            }
            Row r = sh.createRow(row++);
            cell(r, 0, i.invoiceNo(), st.text);
            cell(r, 1, i.description(), st.text);
            cell(r, 2, i.academicYear() == null ? "" : i.academicYear(), st.text);
            cell(r, 3, i.issuedAt() == null ? "" : DAY.format(i.issuedAt().atZoneSameInstant(ZONE)), st.text);
            cell(r, 4, i.total(), live ? st.money : st.moneyGrey);
            cell(r, 5, i.paid(), live ? st.money : st.moneyGrey);
            cell(r, 6, i.balance(), i.balance().signum() > 0 ? st.moneyOwe : st.money);
            cell(r, 7, cap(i.status()), st.text);
        }
        Row it = sh.createRow(row);
        for (int i = 0; i < 4; i++) cell(it, i, i == 0 ? "Total" : "", st.totalText);
        cell(it, 4, billed, st.moneyTotal);
        cell(it, 5, paid, st.moneyTotal);
        cell(it, 6, billed.subtract(paid), st.moneyTotal);
        cell(it, 7, "", st.totalText);
        int[] widths = {24, 27, 24, 22, 26, 38, 16, 14};
        for (int i = 0; i < widths.length; i++) sh.setColumnWidth(i, widths[i] * 256);
        landscape(sh);
    }

    /** The letterhead rows: logo on the left (when there is one), the college's name, NACTVET number and contacts, then the title. */
    private int letterhead(Workbook wb, Sheet sh, Styles st, Head h, String title, String scope, int span) {
        boolean logo = h.logo() != null && h.logo().data() != null && h.logo().data().length > 0
                && h.logo().type() != null && (h.logo().type().contains("png") || h.logo().type().contains("jpeg") || h.logo().type().contains("jpg"));
        int col = logo ? 1 : 0;
        if (logo) {
            int pic = wb.addPicture(h.logo().data(), h.logo().type().contains("png") ? Workbook.PICTURE_TYPE_PNG : Workbook.PICTURE_TYPE_JPEG);
            ClientAnchor a = wb.getCreationHelper().createClientAnchor();
            a.setCol1(0);
            a.setRow1(0);
            a.setCol2(1);
            a.setRow2(4);
            a.setAnchorType(ClientAnchor.AnchorType.MOVE_DONT_RESIZE);
            sh.createDrawingPatriarch().createPicture(a, pic);
        }
        String[] lines = {h.name(), h.nactvetNo() == null || h.nactvetNo().isBlank() ? "" : "Registered by NACTVET: " + h.nactvetNo(), h.contacts(),
                title + " · " + scope};
        CellStyle[] styles = {st.inst, st.muted, st.muted, st.title};
        for (int i = 0; i < lines.length; i++) {
            Row r = sh.createRow(i);
            r.setHeightInPoints(i == 0 ? 22 : i == 3 ? 18 : 14);
            cell(r, col, lines[i], styles[i]);
            sh.addMergedRegion(new CellRangeAddress(i, i, col, Math.max(col, span)));
        }
        Row printed = sh.createRow(4);
        cell(printed, col, "Printed " + WHEN.format(OffsetDateTime.now(ZONE)), st.muted);
        return 6;
    }

    private static void landscape(Sheet sh) {
        sh.getPrintSetup().setLandscape(true);
        sh.getPrintSetup().setPaperSize(PrintSetup.A4_PAPERSIZE);
        sh.setFitToPage(true);
        sh.getPrintSetup().setFitWidth((short) 1);
        sh.getPrintSetup().setFitHeight((short) 0);
    }

    private static String sheetName(String reg, Set<String> used) {
        String base = reg == null ? "Student" : reg.replaceAll("[\\\\/?*\\[\\]:]", "-");
        if (base.length() > 31) base = base.substring(base.length() - 31);
        String name = base;
        for (int i = 2; used.contains(name.toLowerCase(Locale.ROOT)); i++) {
            String suffix = " (" + i + ")";
            name = (base.length() + suffix.length() > 31 ? base.substring(0, 31 - suffix.length()) : base) + suffix;
        }
        used.add(name.toLowerCase(Locale.ROOT));
        return name;
    }

    private static void cell(Row r, int c, Object v, CellStyle s) {
        var cell = r.createCell(c);
        if (v instanceof BigDecimal d) cell.setCellValue(d.doubleValue());
        else if (v instanceof Number n) cell.setCellValue(n.doubleValue());
        else cell.setCellValue(v == null ? "" : String.valueOf(v));
        cell.setCellStyle(s);
    }

    private static final class Styles {
        final CellStyle inst, muted, title, head, text, label, bold, boldLeft, money, moneyBold, moneyBoldLeft, moneyOwe, moneyGrey, moneyTotal, totalText, section;

        Styles(Workbook wb, String colour) {
            short money = wb.createDataFormat().getFormat("#,##0.00");
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 14);
            Font b = wb.createFont();
            b.setBold(true);
            Font grey = wb.createFont();
            grey.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
            grey.setFontHeightInPoints((short) 9);
            Font white = wb.createFont();
            white.setBold(true);
            white.setColor(IndexedColors.WHITE.getIndex());
            Font orange = wb.createFont();
            orange.setBold(true);
            orange.setColor(IndexedColors.ORANGE.getIndex());
            Font titleFont = wb.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 12);
            titleFont.setColor(IndexedColors.DARK_BLUE.getIndex());
            inst = style(wb, big, null, false);
            muted = style(wb, grey, null, false);
            title = style(wb, titleFont, null, false);
            title.setBorderBottom(BorderStyle.MEDIUM);
            title.setBottomBorderColor(IndexedColors.DARK_BLUE.getIndex());
            head = style(wb, white, null, true);
            head.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            text = style(wb, null, null, true);
            label = style(wb, grey, null, false);
            bold = style(wb, b, null, false);
            boldLeft = style(wb, b, null, false);
            boldLeft.setAlignment(HorizontalAlignment.LEFT);
            moneyBoldLeft = style(wb, b, money, false);
            moneyBoldLeft.setAlignment(HorizontalAlignment.LEFT);
            this.money = style(wb, null, money, true);
            moneyBold = style(wb, b, money, false);
            moneyOwe = style(wb, orange, money, true);
            moneyGrey = style(wb, grey, money, true);
            moneyTotal = style(wb, b, money, true);
            moneyTotal.setBorderTop(BorderStyle.MEDIUM);
            totalText = style(wb, b, null, true);
            totalText.setBorderTop(BorderStyle.MEDIUM);
            section = style(wb, titleFont, null, false);
            for (CellStyle s : List.of(this.money, moneyBold, moneyOwe, moneyGrey, moneyTotal)) s.setAlignment(HorizontalAlignment.RIGHT);
        }

        private static CellStyle style(Workbook wb, Font f, Short format, boolean border) {
            CellStyle s = wb.createCellStyle();
            if (f != null) s.setFont(f);
            if (format != null) s.setDataFormat(format);
            if (border) {
                s.setBorderBottom(BorderStyle.HAIR);
                s.setBottomBorderColor(IndexedColors.GREY_25_PERCENT.getIndex());
            }
            return s;
        }
    }

    // ================================================================== helpers

    private static boolean live(String status) {
        return !"CANCELLED".equals(status) && !"CREDITED".equals(status);
    }

    static String tzs(BigDecimal v) {
        return v == null ? "0.00" : String.format(Locale.ENGLISH, "%,.2f", v);
    }

    private static String when(OffsetDateTime t) {
        return t == null ? "—" : WHEN.format(t.atZoneSameInstant(ZONE));
    }

    static String cap(String s) {
        if (s == null || s.isBlank()) return "";
        String t = s.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    private static String x(String s) {
        return HtmlTemplate.escape(s == null ? "" : s);
    }
}
