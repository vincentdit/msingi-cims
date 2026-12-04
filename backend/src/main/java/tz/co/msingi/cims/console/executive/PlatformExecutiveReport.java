package tz.co.msingi.cims.console.executive;

import tz.co.msingi.cims.common.document.PdfRenderer;

import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** b172: Msingi's executive report as a PDF (A4 landscape): key figures against targets, every college, and what needs attention. */
final class PlatformExecutiveReport {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", Locale.ENGLISH);

    private PlatformExecutiveReport() {
    }

    static byte[] pdf(PlatformExecutiveService.Dashboard d, String by) {
        StringBuilder h = new StringBuilder();
        h.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><style>")
                .append("@page{size:A4 landscape;margin:14mm 12mm 14mm 12mm;@bottom-right{content:'Page ' counter(page) ' of ' counter(pages);font-size:8pt;color:#666}}")
                .append("body{font-family:sans-serif;font-size:9pt;color:#1b2433}h1{font-size:17pt;color:#14213D;margin:0}h2{font-size:12pt;color:#14213D;margin:14px 0 6px 0}")
                .append(".sub{color:#5b6575;margin:2px 0 10px 0}table{width:100%;border-collapse:collapse}th{background:#14213D;color:#fff;text-align:left;padding:4px 5px;font-size:8.5pt}")
                .append("td{padding:4px 5px;border-bottom:1px solid #dde3ea;vertical-align:top}tr:nth-child(even) td{background:#f4f6f9}.r{text-align:right;white-space:nowrap}.nw{white-space:nowrap}")
                .append(".GREEN{color:#13705A;font-weight:bold}.AMBER{color:#B7791F;font-weight:bold}.RED{color:#B5432F;font-weight:bold}.NONE{color:#5b6575}")
                .append(".error{color:#B5432F;font-weight:bold}.warning{color:#B7791F;font-weight:bold}.info{color:#1F4E8C;font-weight:bold}")
                .append("</style></head><body>");
        h.append("<h1>Msingi Technologies Ltd - CIMS executive report ").append(d.year()).append("</h1>")
                .append("<p class=\"sub\">").append(esc(WHEN.format(ZonedDateTime.now(PlatformExecutiveService.EAT)))).append("  |  prepared by ").append(esc(by))
                .append("  |  ").append(d.colleges().size()).append(d.colleges().size() == 1 ? " college  |  " : " colleges  |  ").append(d.targetsSet()).append(" of ").append(d.kpis().size()).append(" figures with a target</p>");

        h.append("<h2>Key figures</h2><table><tr><th>Figure</th><th class=\"r\">Now</th><th class=\"r\">Target</th><th>Status</th><th>What it is</th></tr>");
        for (var k : d.kpis()) {
            h.append("<tr><td>").append(esc(k.label())).append("</td><td class=\"r\">").append(fig(k.actual(), k.unit())).append("</td><td class=\"r\">")
                    .append(k.target() == null ? "-" : fig(k.target(), k.unit())).append("</td><td class=\"").append(k.status()).append("\">")
                    .append(esc(PlatformExecutiveWorkbook.word(k.status(), k.lowerIsBetter()))).append(k.note() == null ? "" : "  |  " + esc(k.note()))
                    .append("</td><td>").append(esc(k.hint())).append("</td></tr>");
        }
        h.append("</table>");

        h.append("<h2>Needs attention</h2>");
        if (d.attention().isEmpty()) h.append("<p>Nothing needs attention.</p>");
        else {
            h.append("<table><tr><th>What</th><th class=\"r\">How many</th><th>Detail</th></tr>");
            for (var a : d.attention()) {
                h.append("<tr><td class=\"").append(a.severity()).append("\">").append(esc(a.title())).append("</td><td class=\"r\">").append(a.count())
                        .append("</td><td>").append(esc(a.detail())).append("</td></tr>");
            }
            h.append("</table>");
        }

        h.append("<h2>Colleges</h2><table><tr><th>College</th><th class=\"r\">Students</th><th class=\"r\">Applications</th><th class=\"r\">Staff active</th>")
                .append("<th>Last sign-in</th><th class=\"r\">At NACTVET</th><th class=\"r\">SMS waiting</th><th class=\"r\">Owed to Msingi</th><th class=\"r\">Overdue</th>")
                .append("<th>Contract</th><th class=\"r\">Support open</th></tr>");
        long students = 0, apps = 0;
        BigDecimal owed = BigDecimal.ZERO;
        for (var c : d.colleges()) {
            students += c.students();
            apps += c.applications();
            owed = owed.add(c.outstanding());
            h.append("<tr><td><b>").append(esc(c.code())).append("</b> ").append(esc(c.name())).append("ACTIVE".equals(c.status()) ? "" : " (" + esc(c.status()) + ")")
                    .append("</td><td class=\"r\">").append(n(c.students())).append("</td><td class=\"r\">").append(n(c.applications()))
                    .append("</td><td class=\"r\">").append(c.staffActive()).append("</td><td class=\"nw\">")
                    .append(c.lastSignIn() == null ? "never" : c.lastSignIn().atZoneSameInstant(PlatformExecutiveService.EAT).toLocalDate())
                    .append("</td><td class=\"r\">").append(c.atNactvet()).append("</td><td class=\"r\">").append(c.smsWaiting())
                    .append("</td><td class=\"r\">").append(fig(c.outstanding(), "TZS")).append("</td><td class=\"r\">").append(c.overdue().signum() > 0 ? fig(c.overdue(), "TZS") : "-")
                    .append("</td><td class=\"nw\">").append(c.contract() == null ? "none" : esc(c.contract()) + (c.contractEnds() == null ? "" : " to " + c.contractEnds()))
                    .append("</td><td class=\"r\">").append(c.openTickets()).append("</td></tr>");
        }
        h.append("<tr><td><b>All colleges</b></td><td class=\"r\"><b>").append(n(students)).append("</b></td><td class=\"r\"><b>").append(n(apps))
                .append("</b></td><td></td><td></td><td></td><td></td><td class=\"r\"><b>").append(fig(owed, "TZS")).append("</b></td><td></td><td></td><td></td></tr></table>");
        h.append("<p class=\"sub\" style=\"margin-top:12px\">CIMS - Msingi Technologies Ltd. Figures read from every college's own records and from Msingi's billing and support.</p>");
        h.append("</body></html>");
        return PdfRenderer.render(h.toString(), "the executive report");
    }

    static String fig(BigDecimal v, String unit) {
        if (v == null) return "-";
        if ("PERCENT".equals(unit)) return v.setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
        String s = String.format(Locale.ENGLISH, "%,.0f", v);
        return "TZS".equals(unit) ? "TZS " + s : s;
    }

    private static String n(long v) {
        return String.format(Locale.ENGLISH, "%,d", v);
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
