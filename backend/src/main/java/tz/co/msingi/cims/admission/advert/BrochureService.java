package tz.co.msingi.cims.admission.advert;

import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.AdmissionWindowRepository;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.letter.JoiningInstructions;
import tz.co.msingi.cims.common.document.HtmlTemplate;
import tz.co.msingi.cims.common.document.OfficialMarks;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.common.document.QrCodes;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.collection.PaymentChannelService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.branding.InstitutionProfileService;
import tz.co.msingi.cims.platform.branding.PrincipalService;
import tz.co.msingi.cims.platform.links.PortalLinks;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * b350: the admission brochure of a window, written from what CIMS already holds: the college (name, logo, NACTVET registration,
 * contacts), the intake and reporting date, the programmes on offer (Ordinary Diplomas with every way in), the entry requirements
 * CIMS checks, the approved first-year fees grouped where programmes pay the same, how to pay, HESLB loans, what to bring on reporting,
 * hostel fees, and how to apply (with a QR code to the portal). The few things CIMS does not hold (a paragraph about the college, its
 * address, hostel notes) are set once. In Kiswahili or English.
 */
@Service
@RequiredArgsConstructor
public class BrochureService {

    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final AdmissionWindowRepository windows;
    private final ProgrammeAdvertService adverts;
    private final PaymentChannelService channels;
    private final InstitutionProfileService profile;
    private final PrincipalService principal;
    private final TenantRepository tenants;
    private final PortalLinks links;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /** What the brochure takes beyond CIMS's data; blank parts are left out. */
    public record Settings(@Size(max = 1500) String aboutSw, @Size(max = 1500) String aboutEn, @Size(max = 300) String address,
                           @Size(max = 600) String hostelSw, @Size(max = 600) String hostelEn, @Size(max = 600) String noteSw, @Size(max = 600) String noteEn) {
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        Map<String, Object> b = brochure(tenant());
        return new Settings(s(b, "aboutSw"), s(b, "aboutEn"), s(b, "address"), s(b, "hostelSw"), s(b, "hostelEn"), s(b, "noteSw"), s(b, "noteEn"));
    }

    @Transactional
    public Settings save(Settings in) {
        Tenant t = tenant();
        Map<String, Object> branding = new HashMap<>(t.getBranding() == null ? Map.of() : t.getBranding());
        Map<String, Object> b = new LinkedHashMap<>();
        put(b, "aboutSw", in.aboutSw());
        put(b, "aboutEn", in.aboutEn());
        put(b, "address", in.address());
        put(b, "hostelSw", in.hostelSw());
        put(b, "hostelEn", in.hostelEn());
        put(b, "noteSw", in.noteSw());
        put(b, "noteEn", in.noteEn());
        branding.put("brochure", b);
        t.setBranding(branding);
        tenants.save(t);
        audit.record("BROCHURE_CHANGED", "Tenant", t.getId(), Map.of());
        return settings();
    }

    public record Pdf(byte[] bytes, String fileName) {
    }

    /** The window the public sees: open now, else the next to open. */
    @Transactional(readOnly = true)
    public Pdf current(boolean sw) {
        OffsetDateTime now = OffsetDateTime.now();
        AdmissionWindow w = windows.findOpen(now).stream().findFirst().or(() -> windows.findUpcoming(now).stream().findFirst())
                .orElseThrow(() -> new NotFoundException("No admission window is open or announced at the moment"));
        return render(w, sw);
    }

    @Transactional(readOnly = true)
    public Pdf forWindow(Long windowId, boolean sw) {
        return render(windows.findById(windowId).orElseThrow(() -> new NotFoundException("AdmissionWindow", windowId)), sw);
    }

    // ================================================================== the brochure

    private Pdf render(AdmissionWindow w, boolean sw) {
        Tenant t = tenant();
        Settings set = settings();
        InstitutionProfileService.Profile p = profile.get();
        List<ProgrammeAdvertService.Advert> list = adverts.forWindow(w);
        JoiningInstructions j = w.getJoiningInstructions();
        String colour = colour(t);
        String gold = "#C9A24A";
        String shortName = t.getShortName() == null || t.getShortName().isBlank() ? t.getName() : t.getShortName();
        Words L = new Words(sw);
        List<String> phones = new ArrayList<>(new LinkedHashSet<>(join(p.contactPhone(), p.phones())));
        String apply = links.url("/");
        StringBuilder b = new StringBuilder();
        b.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"/><title>").append(x(shortName)).append(" brochure</title><style>")
                .append(css(colour, gold)).append("</style></head><body>");

        // ---- masthead
        OfficialMarks.Image logo = principal.logo();
        b.append("<table class=\"mast\" style=\"background:").append(colour).append(";\"><tr><td class=\"logo\">")
                .append(OfficialMarks.typed(logo, null, null).badge(shortName, 70)).append("</td><td class=\"mt\"><div class=\"iname\">")
                .append(x(t.getName().toUpperCase(Locale.ROOT))).append("</div><div class=\"isub\">").append(x(shortName))
                .append(set.address() == null ? "" : " · " + x(firstLine(set.address()))).append("</div>")
                .append(phones.isEmpty() ? "" : "<div class=\"isub\">" + x(String.join(", ", phones)) + "</div>").append("</td></tr></table>");

        // ---- band: accreditation and intake
        LocalDate reporting = j == null ? null : j.reportingDate();
        b.append("<table class=\"band\"><tr><td class=\"acc\"><b>").append(L.t("Accreditation", "Ithibati")).append("</b><br/>")
                .append(L.t("Registered by NACTVET", "Imesajiliwa na NACTVET")).append(t.getNactvetRegNo() == null ? "" : "<br/><b>Reg. No. " + x(t.getNactvetRegNo()) + "</b>")
                .append("</td><td class=\"intk\" style=\"background:").append(colour).append(";\"><span class=\"gold\">").append(x(w.getIntake().getName()))
                .append(" · ").append(x(w.getAcademicYear().getCode())).append("</span><br/>");
        if (reporting != null) {
            b.append(L.t("Reporting date", "Chuo kinafungua")).append(":<br/><b class=\"big\">").append(L.date(reporting)).append("</b>");
        } else {
            b.append(L.t("Applications close", "Mwisho wa maombi")).append(":<br/><b class=\"big\">").append(L.date(w.getClosesAt().atZoneSameInstant(ZONE).toLocalDate())).append("</b>");
        }
        b.append("</td></tr></table>");
        String tagline = t.getBranding() != null && t.getBranding().get("tagline") instanceof String tg && !tg.isBlank() ? tg : null;
        if (tagline != null) b.append("<div class=\"tag\">").append(x(tagline)).append("</div>");
        b.append("<div class=\"sub\">").append(L.t("Certificate and Diploma Programmes · Registered by NACTVET", "Kozi za Cheti na Diploma · Zimesajiliwa na NACTVET")).append("</div>");

        int n = 0;
        // ---- 1. about
        String about = sw ? or(set.aboutSw(), set.aboutEn()) : or(set.aboutEn(), set.aboutSw());
        if (about != null) {
            b.append(h(++n, L.t("About ", "Kuhusu ") + shortName)).append(paras(about));
        }

        // ---- 2. programmes
        b.append(h(++n, L.t("Programmes on offer", "Kozi zinazotolewa")));
        b.append("<table class=\"grid\"><thead><tr><th class=\"n\">#</th><th>").append(L.t("Programme", "Kozi")).append("</th><th>")
                .append(L.t("Level", "Ngazi")).append("</th><th>").append(L.t("Notes", "Maelezo")).append("</th></tr></thead><tbody>");
        int i = 0;
        for (ProgrammeAdvertService.Advert a : list) {
            b.append("<tr").append(i % 2 == 0 ? " class=\"alt\"" : "").append("><td class=\"n\">").append(String.format("%02d", ++i)).append("</td><td><b>")
                    .append(x(a.name())).append("</b>").append(a.department() == null ? "" : "<div class=\"muted\">" + x(a.department()) + "</div>")
                    .append("</td><td><i>").append(x(levelText(a, L))).append("</i></td><td>");
            if (a.heslbCluster() != null) b.append("<span class=\"ok\">").append(L.t("HESLB loans if you apply and qualify", "Mkopo wa HESLB iwapo utaomba na kukidhi vigezo")).append("</span>");
            if (a.capacity() > 0) b.append(a.heslbCluster() != null ? "<br/>" : "").append("<span class=\"muted\">").append(L.t("Places: ", "Nafasi: ")).append(a.capacity()).append("</span>");
            b.append("</td></tr>");
        }
        if (list.isEmpty()) b.append("<tr><td colspan=\"4\">").append(L.t("No programmes added to this window yet.", "Bado hakuna kozi kwenye dirisha hili.")).append("</td></tr>");
        b.append("</tbody></table>");

        // ---- 3. entry requirements, by level; programmes asking the same are listed together
        b.append(h(++n, L.t("Entry requirements (as approved by NACTVET)", "Sifa za kujiunga (kama zilivyoidhinishwa na NACTVET)")));
        Map<String, Req> reqs = new LinkedHashMap<>();
        Map<String, Integer> perLevel = new TreeMap<>();
        for (ProgrammeAdvertService.Advert a : list) {
            if (a.entries().isEmpty()) {
                addReq(reqs, perLevel, a.awardFamily(), a.awardLevel(), a.awardName(), a.name(), sw ? a.routesSw() : a.routesEn(), 0);
            } else {
                for (ProgrammeAdvertService.Entry e : a.entries()) {
                    addReq(reqs, perLevel, a.awardFamily(), e.level(), e.awardName(), a.name(), sw ? e.routesSw() : e.routesEn(), e.years());
                }
            }
        }
        b.append("<table class=\"grid\"><thead><tr><th style=\"width:22%;\">").append(L.t("Level", "Ngazi")).append("</th><th style=\"width:26%;\">")
                .append(L.t("Programmes", "Kozi")).append("</th><th>").append(L.t("Requirements", "Sifa za kujiunga")).append("</th></tr></thead><tbody>");
        i = 0;
        for (Req r : reqs.values().stream().sorted(java.util.Comparator.comparing(Req::family).thenComparingInt(Req::level)).toList()) {
            boolean all = r.programmes.size() == perLevel.getOrDefault(r.family + r.level, 0) && perLevel.getOrDefault(r.family + r.level, 0) > 1;
            b.append("<tr").append(i++ % 2 == 0 ? " class=\"alt\"" : "").append("><td><b>").append(r.family).append(" Level ").append(r.level).append("</b><br/><span class=\"muted\">")
                    .append(x(r.award)).append("</span></td><td>").append(all ? L.t("All programmes", "Kozi zote") : x(String.join(", ", r.programmes)))
                    .append("</td><td>").append(routes(r.routes, L)).append(r.years > 0 ? "<div class=\"muted\">" + L.t("Joins here: ", "Anaanzia hapa: ")
                            + r.years + L.t(" year(s) to the diploma", " mwaka/miaka hadi diploma") + "</div>" : "").append("</td></tr>");
        }
        b.append("</tbody></table>");

        // ---- 4. fees
        Fees fees = fees(w.getAcademicYear().getId(), list);
        if (!fees.groups.isEmpty()) {
            b.append(h(++n, L.t("Fees for the first year · ", "Muundo wa malipo · mwaka wa kwanza ") + x(w.getAcademicYear().getCode())));
            b.append("<table class=\"grid fees\"><thead><tr><th>").append(L.t("Item", "Aina ya malipo")).append("</th>");
            for (FeeGroup g : fees.groups) b.append("<th class=\"r\">").append(x(g.label())).append("</th>");
            b.append("</tr></thead><tbody>");
            i = 0;
            for (String row : fees.rows) {
                b.append("<tr").append(i++ % 2 == 0 ? " class=\"alt\"" : "").append("><td>").append(x(rowLabel(row, fees.split.contains(row.split("\u0001")[0]), L))).append("</td>");
                for (FeeGroup g : fees.groups) {
                    BigDecimal v = g.lines().get(row);
                    b.append("<td class=\"r\">").append(v == null ? "—" : "TZS " + tzs(v)).append("</td>");
                }
                b.append("</tr>");
            }
            b.append("<tr class=\"total\"><td>").append(L.t("TOTAL FOR THE YEAR", "JUMLA KUU (kwa mwaka)")).append("</td>");
            for (FeeGroup g : fees.groups) b.append("<td class=\"r\" style=\"background:").append(gold).append(";\">TZS ").append(tzs(g.total())).append("</td>");
            b.append("</tr></tbody></table>");
            if (fees.groups.stream().anyMatch(g -> g.instalments() > 1)) {
                b.append("<p class=\"note\">").append(L.t("Fees can be paid in instalments.", "Ada zinaweza kulipwa kwa awamu.")).append("</p>");
            }
        }
        if (j != null && j.feesNote() != null && !j.feesNote().isBlank()) b.append("<p class=\"note\">").append(x(j.feesNote())).append("</p>");
        PaymentChannelService.PublicPayment pay = channels.forPayers();
        if ("GEPG".equals(pay.mode())) {
            b.append("<p class=\"pay\">").append(L.t("Fees are paid with the GePG control number on each invoice (bank, mobile money or agent).",
                    "Ada hulipwa kwa namba ya malipo ya GePG iliyo kwenye kila ankara (benki, simu au wakala).")).append("</p>");
        } else if (!pay.channels().isEmpty()) {
            b.append("<p class=\"pay\"><b>").append(L.t("Pay with the CIMS payment reference on your invoice into:", "Lipa kwa namba ya malipo ya CIMS iliyo kwenye ankara yako kwenda:")).append("</b>");
            for (PaymentChannelService.ChannelView c : pay.channels()) {
                b.append("<br/>").append(x(c.label())).append(" · No. <b>").append(x(c.accountNumber())).append("</b> · ").append(x(c.accountName()))
                        .append(c.branch() == null || c.branch().isBlank() ? "" : " (" + x(c.branch()) + ")");
            }
            b.append("</p>");
        }

        // ---- 5. HESLB
        List<String> heslb = list.stream().filter(a -> a.heslbCluster() != null).map(ProgrammeAdvertService.Advert::name).toList();
        if (!heslb.isEmpty()) {
            b.append(h(++n, L.t("HESLB student loans", "Mikopo ya HESLB")));
            b.append("<p>").append(L.t("The Higher Education Students' Loans Board (HESLB) may lend to students of ", "Bodi ya Mikopo ya Wanafunzi wa Elimu ya Juu (HESLB) inaweza kutoa mikopo kwa wanafunzi wa "))
                    .append(x(String.join(", ", heslb))).append(L.t(", following the year's guidelines. Apply on OLAMS, upload the documents asked for and pay the application fee. Fees are paid to the college directly; meals and accommodation to the student's account.",
                            ", kwa kuzingatia mwongozo wa mwaka husika. Omba kupitia OLAMS, pakia vielelezo vinavyotakiwa na ulipie ada ya maombi. Ada hulipwa moja kwa moja chuoni, na fedha za kujikimu hutumwa kwenye akaunti ya mwanafunzi.")).append("</p>");
            b.append("<table class=\"two\"><tr><td class=\"soft\"><b>").append(L.t("The college's loans officer helps", "Afisa Mikopo wa chuo husaidia")).append("</b><ul><li>")
                    .append(L.t("with the documents needed", "kutoa mwongozo wa nyaraka zinazohitajika")).append("</li><li>").append(L.t("with filling in OLAMS", "kusaidia kujaza fomu za OLAMS"))
                    .append("</li><li>").append(L.t("explaining HESLB's guidelines", "kufafanua masharti ya mwongozo wa HESLB")).append("</li><li>")
                    .append(L.t("following up during verification", "kufuatilia changamoto wakati wa uhakiki")).append("</li></ul></td><td class=\"warn\"><b>")
                    .append(L.t("A loan is not guaranteed", "Mkopo hauna uhakika")).append("</b><br/>").append(L.t("HESLB alone decides who gets a loan. Be ready to pay your fees and costs yourself if the loan is late or not given.",
                            "HESLB pekee ndiyo huamua nani apate mkopo. Jiandae kugharamia ada na mahitaji mengine endapo mkopo utachelewa au hautatolewa.")).append("</td></tr></table>");
        }

        // ---- 6. reporting: documents and the date
        if (j != null && (!j.documentsToBring().isEmpty() || j.reportingDate() != null)) {
            b.append(h(++n, L.t("Registration and the documents to bring", "Usajili na nyaraka zinazohitajika")));
            if (!j.documentsToBring().isEmpty()) b.append(list(j.documentsToBring()));
            if (j.reportingDate() != null) {
                b.append("<div class=\"date\" style=\"background:").append(colour).append(";\"><span class=\"gold\">").append(L.t("IMPORTANT DATE", "TAREHE MUHIMU"))
                        .append("</span><br/><b class=\"big\">").append(L.t("Reporting: ", "Chuo kinafungua: ")).append(L.date(j.reportingDate()))
                        .append(j.reportingTime() == null || j.reportingTime().isBlank() ? "" : ", " + x(j.reportingTime())).append("</b>")
                        .append(j.reportingVenue() == null ? "" : "<br/>" + x(j.reportingVenue()))
                        .append(j.registrationDeadline() == null ? "" : "<br/><i>" + L.t("Registration closes ", "Usajili unafungwa ") + L.date(j.registrationDeadline()) + "</i>")
                        .append("</div>");
            }
        }

        // ---- 7. hostel and what to bring
        List<Object[]> hostels = jdbc.query("select name, amount from hostel_fee_categories where active order by amount, name",
                (rs, k) -> new Object[]{rs.getString(1), rs.getBigDecimal(2)});
        String hostelNote = sw ? or(set.hostelSw(), set.hostelEn()) : or(set.hostelEn(), set.hostelSw());
        boolean items = j != null && !j.itemsToBring().isEmpty();
        if (!hostels.isEmpty() || hostelNote != null || items) {
            b.append(h(++n, L.t("Hostels and what to bring", "Huduma za hosteli na vifaa vya kuja navyo")));
            b.append("<table class=\"two\"><tr><td class=\"soft\"><b>").append(L.t("Hostels", "Huduma za hosteli")).append("</b>");
            for (Object[] h : hostels) b.append("<br/>").append(x((String) h[0])).append(": <b>TZS ").append(tzs((BigDecimal) h[1])).append("</b> ").append(L.t("a year", "kwa mwaka"));
            if (hostelNote != null) b.append(paras(hostelNote));
            if (hostels.isEmpty() && hostelNote == null) b.append("<br/>").append(L.t("Ask the college about accommodation.", "Uliza chuo kuhusu malazi."));
            b.append("</td><td class=\"plain\"><b>").append(L.t("Things to bring", "Vifaa vya kuja navyo")).append("</b>")
                    .append(items ? list(j.itemsToBring()) : "<br/>" + L.t("As in your joining instructions.", "Kama ilivyo kwenye maelekezo ya kujiunga.")).append("</td></tr></table>");
        }
        if (j != null && !j.notes().isEmpty()) b.append(list(j.notes()));
        String note = sw ? or(set.noteSw(), set.noteEn()) : or(set.noteEn(), set.noteSw());
        if (note != null) b.append(paras(note));

        // ---- contacts and how to apply
        b.append("<div style=\"page-break-inside: avoid;\">");
        b.append("<div class=\"contact\" style=\"background:").append(colour).append(";\"><span class=\"gold\">").append(L.t("CONTACT US", "TUWASILIANE")).append("</span><br/><b>")
                .append(x(t.getName())).append(" (").append(x(shortName)).append(")</b></div>");
        b.append("<table class=\"three\"><tr><td><b>").append(L.t("ADDRESS", "MAHALI")).append("</b><br/>")
                .append(set.address() == null ? x(t.getName()) : x(set.address()).replace("\n", "<br/>"))
                .append("</td><td><b>").append(L.t("PHONE &amp; WHATSAPP", "SIMU &amp; WHATSAPP")).append("</b><br/>")
                .append(phones.isEmpty() ? "—" : x(String.join("\n", phones)).replace("\n", "<br/>"))
                .append(p.whatsapp() == null || phones.contains(p.whatsapp()) ? "" : "<br/>WhatsApp " + x(p.whatsapp()))
                .append("</td><td><b>").append(L.t("WEB &amp; EMAIL", "MTANDAO &amp; BARUA PEPE")).append("</b><br/>")
                .append(String.join("<br/>", join(p.website(), List.of(nz(p.admissionsEmail()), nz(p.contactEmail()))).stream().filter(s -> !s.isBlank()).distinct().map(BrochureService::x).toList()))
                .append("</td></tr></table>");
        byte[] qr = QrCodes.png(apply, 260);
        b.append("<table class=\"cta\" style=\"background:").append(gold).append(";\"><tr><td><div class=\"ctah\">").append(L.t("APPLY ONLINE NOW!", "OMBA SASA MTANDAONI!")).append("</div>")
                .append(L.t("Apply at ", "Omba kupitia ")).append("<b>").append(x(apply.replaceAll("^https?://", "").replaceAll("/$", ""))).append("</b>")
                .append(" · ").append(L.t("application fee ", "ada ya maombi ")).append("TZS ").append(tzs(w.getApplicationFee()))
                .append("<br/><i>").append(L.t("Applications close ", "Mwisho wa kutuma maombi ")).append(L.date(w.getClosesAt().atZoneSameInstant(ZONE).toLocalDate()))
                .append(L.t(". Places are limited.", ". Nafasi ni chache.")).append("</i></td><td class=\"qr\"><img src=\"data:image/png;base64,")
                .append(Base64.getEncoder().encodeToString(qr)).append("\" style=\"width:72pt;height:72pt;\"/></td></tr></table></div>");
        b.append("</body></html>");
        String file = shortName.replaceAll("[^A-Za-z0-9]+", "-") + "-Brochure-" + w.getAcademicYear().getCode().replaceAll("[^0-9]+", "-") + (sw ? "-SW" : "-EN") + ".pdf";
        return new Pdf(PdfRenderer.render(b.toString(), "Brochure"), file);
    }

    // ------------------------------------------------------------------ requirements

    private record Req(String family, int level, String award, List<String> routes, int years, Set<String> programmes) {
    }

    private static void addReq(Map<String, Req> reqs, Map<String, Integer> perLevel, String family, int level, String award, String programme,
                               List<String> routes, int years) {
        perLevel.merge(family + level, 1, Integer::sum);
        String key = family + level + "|" + String.join("\u0002", routes) + "|" + years;
        reqs.computeIfAbsent(key, k -> new Req(family, level, award, routes, years, new LinkedHashSet<>())).programmes().add(programme);
    }

    private static String routes(List<String> routes, Words L) {
        if (routes == null || routes.isEmpty()) return "<span class=\"muted\">" + L.t("As NACTVET publishes them", "Kama zilivyochapishwa na NACTVET") + "</span>";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < routes.size(); i++) {
            if (i > 0) b.append("<div class=\"or\">").append(L.t("OR", "AU")).append("</div>");
            String r = routes.get(i);
            b.append("<div>").append(x(r.isEmpty() ? r : Character.toUpperCase(r.charAt(0)) + r.substring(1))).append("</div>");
        }
        return b.toString();
    }

    private static String levelText(ProgrammeAdvertService.Advert a, Words L) {
        if (!a.entries().isEmpty()) {
            int lo = a.entries().stream().mapToInt(ProgrammeAdvertService.Entry::level).min().orElse(a.awardLevel());
            return L.t("Certificate to Diploma", "Cheti hadi Diploma") + " (NTA Level " + lo + "–" + a.awardLevel() + ")";
        }
        return a.awardName() + " (" + a.awardFamily() + " Level " + a.awardLevel() + ")";
    }

    // ------------------------------------------------------------------ fees

    private record FeeGroup(List<String> programmes, Map<String, BigDecimal> lines, BigDecimal total, int instalments) {
        String label() {
            return programmes.size() > 3 ? String.join(" / ", programmes.subList(0, 3)) + " …" : String.join(" / ", programmes);
        }
    }

    private record Fees(List<String> rows, List<FeeGroup> groups, Set<String> split) {
    }

    /** The approved first-year fees of each programme (of an Ordinary Diploma, its first level), grouped where they are the same. */
    private Fees fees(Long yearId, List<ProgrammeAdvertService.Advert> list) {
        Map<Map<String, BigDecimal>, List<String>> byLines = new LinkedHashMap<>();
        for (ProgrammeAdvertService.Advert a : list) {
            String code = a.entries().isEmpty() ? a.code() : a.entries().get(0).code();
            Map<String, BigDecimal> lines = new LinkedHashMap<>();
            jdbc.query("""
                    select i.name, l.instalment, sum(l.amount) from fee_structures s join fee_structure_lines l on l.fee_structure_id = s.id
                      join fee_items i on i.id = l.fee_item_id join programmes p on p.id = s.programme_id
                    where s.academic_year_id = ? and upper(p.code) = upper(?) and s.year_of_study = 1 and s.status = 'APPROVED'
                    group by i.name, l.instalment, i.allocation_priority order by l.instalment, i.allocation_priority, i.name""", rs -> {
                lines.put(rs.getString(1) + "\u0001" + rs.getInt(2), rs.getBigDecimal(3));
            }, yearId, code);
            if (lines.isEmpty()) continue;
            byLines.computeIfAbsent(lines, k -> new ArrayList<>()).add(shortName(a.name()));
        }
        Set<String> rows = new LinkedHashSet<>();
        Map<String, Set<String>> instalmentsOf = new HashMap<>();
        List<FeeGroup> groups = new ArrayList<>();
        for (var e : byLines.entrySet()) {
            rows.addAll(e.getKey().keySet());
            for (String k : e.getKey().keySet()) instalmentsOf.computeIfAbsent(k.split("\u0001")[0], x -> new LinkedHashSet<>()).add(k.split("\u0001")[1]);
            int inst = e.getKey().keySet().stream().mapToInt(k -> Integer.parseInt(k.split("\u0001")[1])).max().orElse(1);
            groups.add(new FeeGroup(e.getValue(), e.getKey(), e.getKey().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add), inst));
        }
        List<String> ordered = rows.stream().sorted((a, c) -> {
            int ia = Integer.parseInt(a.split("\u0001")[1]), ic = Integer.parseInt(c.split("\u0001")[1]);
            return ia != ic ? Integer.compare(ia, ic) : 0;
        }).toList();
        Set<String> split = new LinkedHashSet<>();
        instalmentsOf.forEach((k, v) -> { if (v.size() > 1) split.add(k); });
        // more than four fee schedules do not fit across a page: the first four, the rest in the programme pages
        return new Fees(ordered, groups.size() > 4 ? groups.subList(0, 4) : groups, split);
    }

    private static String rowLabel(String row, boolean split, Words L) {
        String[] p = row.split("\u0001");
        return split ? p[0] + " – " + L.t("instalment ", "awamu ya ") + p[1] : p[0];
    }

    private static String shortName(String name) {
        return name.replaceAll("^(Ordinary Diploma|Basic Technician Certificate|Technician Certificate|Diploma|Certificate) in ", "");
    }

    // ------------------------------------------------------------------ helpers

    /** Kiswahili or English, and dates in that language. */
    private record Words(boolean sw) {
        String t(String en, String swText) {
            return sw ? swText : en;
        }

        String date(LocalDate d) {
            if (!sw) return d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH));
            String[] m = {"Januari", "Februari", "Machi", "Aprili", "Mei", "Juni", "Julai", "Agosti", "Septemba", "Oktoba", "Novemba", "Desemba"};
            return d.getDayOfMonth() + " " + m[d.getMonthValue() - 1] + " " + d.getYear();
        }
    }

    private static String css(String colour, String gold) {
        return "@page { size: A4; margin: 12mm 13mm 14mm 13mm; @bottom-right { content: counter(page); font: 8pt sans-serif; color: #777; } }"
                + "body { font-family: sans-serif; font-size: 9.5pt; color: #1d2733; line-height: 1.38; }"
                + "table { border-collapse: collapse; width: 100%; }"
                + ".mast td { padding: 10pt 12pt; color: #fff; vertical-align: middle; } .mast .logo { width: 78pt; } .badge { width: 70pt; height: 70pt; line-height: 70pt; text-align: center;"
                + " border-radius: 35pt; background: " + gold + "; color: #fff; font-weight: bold; font-size: 18pt; }"
                + ".iname { color: " + gold + "; font-size: 19pt; font-weight: bold; line-height: 1.1; text-align: center; } .isub { text-align: center; font-size: 9.5pt; color: #e9edf3; }"
                + ".band { margin-top: 6pt; } .band td { padding: 7pt 10pt; vertical-align: top; } .acc { background: #F5E6C3; border-left: 3pt solid " + gold + "; width: 50%; }"
                + ".intk { color: #fff; } .gold { color: " + gold + "; font-weight: bold; font-size: 8.5pt; letter-spacing: 0.5pt; } .big { font-size: 13pt; }"
                + ".tag { text-align: center; font-size: 16pt; font-weight: bold; font-style: italic; color: " + colour + "; margin-top: 10pt; }"
                + ".sub { text-align: center; color: #666; margin: 3pt 0 4pt 0; }"
                + "h2 { font-size: 13.5pt; color: " + colour + "; border-bottom: 1.5pt solid " + gold + "; padding-bottom: 2pt; margin: 13pt 0 6pt 0; page-break-after: avoid; }"
                + ".grid th { background: " + colour + "; color: " + gold + "; text-align: left; padding: 5pt 6pt; font-size: 8.8pt; }"
                + ".grid td { padding: 4pt 6pt; border-bottom: 0.5pt solid #ddd; vertical-align: top; } .grid tr.alt td { background: #FBF6EA; }"
                + ".grid .n { width: 20pt; font-weight: bold; } tr { page-break-inside: avoid; } .r { text-align: right; white-space: nowrap; }"
                + ".fees td.r { font-weight: bold; } .total td { background: " + colour + "; color: #fff; font-weight: bold; padding: 6pt; }"
                + ".muted { color: #777; font-size: 8.3pt; } .ok { color: #2E7D32; font-weight: bold; font-size: 8.5pt; } .or { color: #999; font-size: 8pt; font-weight: bold; }"
                + ".note { font-style: italic; color: #555; margin: 4pt 0; } .pay { font-size: 9pt; margin: 4pt 0; }"
                + ".two td { width: 50%; vertical-align: top; padding: 8pt 10pt; } .soft { background: #F5E6C3; border: 0.5pt solid " + gold + "; }"
                + ".warn { background: #FDECEA; border: 0.5pt solid #D9534F; } .warn b { color: #C62828; } .plain { background: #F6F7F9; border: 0.5pt solid #ddd; }"
                + "ul { margin: 3pt 0 3pt 14pt; padding: 0; } li { margin-bottom: 1.5pt; }"
                + ".date, .contact { color: #fff; text-align: center; padding: 8pt; margin: 8pt 0; page-break-inside: avoid; }"
                + ".contact { margin-bottom: 0; margin-top: 14pt; } .three td { width: 33%; vertical-align: top; padding: 7pt 9pt; background: #F5E6C3; border: 0.5pt solid " + gold + "; font-size: 8.8pt; }"
                + ".cta { margin-top: 8pt; page-break-inside: avoid; } .cta td { padding: 9pt 12pt; color: #1d2733; vertical-align: middle; } .ctah { font-size: 15pt; font-weight: bold; color: " + colour + "; }"
                + ".qr { width: 80pt; text-align: right; }";
    }

    private static String h(int n, String title) {
        return "<h2>" + n + ". " + x(title) + "</h2>";
    }

    private static String paras(String text) {
        StringBuilder b = new StringBuilder();
        for (String p : text.split("\\R\\s*\\R")) if (!p.isBlank()) b.append("<p>").append(x(p.strip()).replace("\n", "<br/>")).append("</p>");
        return b.toString();
    }

    private static String list(List<String> items) {
        StringBuilder b = new StringBuilder("<ul>");
        for (String s : items) b.append("<li>").append(x(s)).append("</li>");
        return b.append("</ul>").toString();
    }

    private static List<String> join(String one, List<String> more) {
        List<String> out = new ArrayList<>();
        if (one != null && !one.isBlank()) out.add(one.trim());
        if (more != null) more.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).forEach(out::add);
        return out;
    }

    private static String firstLine(String s) {
        return s.split("\\R")[0];
    }

    private static String or(String a, String b) {
        return a != null && !a.isBlank() ? a : b != null && !b.isBlank() ? b : null;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String colour(Tenant t) {
        Object c = t.getBranding() == null ? null : t.getBranding().get("primaryColor");
        return c instanceof String s && s.matches("#[0-9A-Fa-f]{6}") ? s : "#0F2341";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> brochure(Tenant t) {
        Object b = t.getBranding() == null ? null : t.getBranding().get("brochure");
        return b instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static String s(Map<String, Object> b, String k) {
        return b.get(k) instanceof String v && !v.isBlank() ? v : null;
    }

    private static void put(Map<String, Object> b, String k, String v) {
        if (v != null && !v.isBlank()) b.put(k, v.strip());
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private static String tzs(BigDecimal v) {
        return v == null ? "—" : NumberFormat.getIntegerInstance(Locale.US).format(v.setScale(0, java.math.RoundingMode.HALF_UP));
    }

    private static String x(String s) {
        return HtmlTemplate.escape(s);
    }
}
