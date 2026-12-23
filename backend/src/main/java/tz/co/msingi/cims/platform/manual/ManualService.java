package tz.co.msingi.cims.platform.manual;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.document.HtmlTemplate;
import tz.co.msingi.cims.common.document.OfficialMarks;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.platform.branding.PrincipalService;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b350: each reader's user manual as a PDF, from Document 08 (turned into manual/manual.json and its screenshots by
 * tools/manual/build_manual.py): the applicant's (getting started and applying online), the student's (getting started and the student
 * portal) and a staff member's (getting started, the features all staff share, and the chapter of each of their roles), under the
 * college's name and logo, with contents and page numbers.
 */
@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class ManualService {

    public enum Reader { APPLICANT, STUDENT, STAFF }

    /** The chapters of Document 08 for each role (its section 2.6, with the chapters added since). */
    static final Map<Role, List<String>> CHAPTERS = new EnumMap<>(Role.class);

    static {
        CHAPTERS.put(Role.INSTITUTION_ADMIN, List.of("6"));
        CHAPTERS.put(Role.PRINCIPAL, List.of("7", "30"));
        CHAPTERS.put(Role.GROUP_EXECUTIVE, List.of("7", "30"));
        CHAPTERS.put(Role.MANAGEMENT_VIEWER, List.of("7"));
        CHAPTERS.put(Role.DEPUTY_PRINCIPAL_ACADEMIC, List.of("8"));
        CHAPTERS.put(Role.ADMISSIONS_OFFICER, List.of("9"));
        CHAPTERS.put(Role.REGISTRAR, List.of("10"));
        CHAPTERS.put(Role.HEAD_OF_DEPARTMENT, List.of("11"));
        CHAPTERS.put(Role.PROGRAMME_COORDINATOR, List.of("11"));
        CHAPTERS.put(Role.LECTURER, List.of("12"));
        CHAPTERS.put(Role.ASSESSOR, List.of("13"));
        CHAPTERS.put(Role.EXAMINATIONS_OFFICER, List.of("14"));
        CHAPTERS.put(Role.BURSAR, List.of("15", "26"));
        CHAPTERS.put(Role.ACCOUNTANT, List.of("16", "26"));
        CHAPTERS.put(Role.SPONSOR_OFFICER, List.of("17"));
        CHAPTERS.put(Role.HOSTEL_WARDEN, List.of("18"));
        CHAPTERS.put(Role.IPT_COORDINATOR, List.of("19"));
        CHAPTERS.put(Role.CLEARANCE_OFFICER, List.of("20"));
        CHAPTERS.put(Role.AUDITOR, List.of("21"));
        CHAPTERS.put(Role.LIBRARIAN, List.of("23"));
        CHAPTERS.put(Role.HR_OFFICER, List.of("24", "26"));
        CHAPTERS.put(Role.STORES_OFFICER, List.of("25"));
        CHAPTERS.put(Role.DEAN_OF_STUDENTS, List.of("27", "18"));
        CHAPTERS.put(Role.QUALITY_ASSURANCE_OFFICER, List.of("28"));
        CHAPTERS.put(Role.PROCUREMENT_OFFICER, List.of("29"));
    }

    private static final Pattern IMG = Pattern.compile("src=\"manual-img:([A-Za-z0-9_.-]+)\"");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final TenantRepository tenants;
    private final PrincipalService principal;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, String> images = new ConcurrentHashMap<>();
    private volatile JsonNode manual;
    private volatile JsonNode marks;

    public record Pdf(byte[] bytes, String fileName) {
    }

    /** One chapter (or part of one) chosen for a reader. */
    record Part(JsonNode chapter, Predicate<String> sections) {
    }

    @Transactional(readOnly = true)
    public Pdf applicant() {
        return render("User manual for applicants", "How to apply online, step by step", List.of(
                new Part(chapter("2"), k -> List.of("2.1", "2.2", "2.3", "2.4").contains(k)),
                new Part(chapter("3"), k -> true), new Part(chapter("APP-B"), k -> true)), List.of(), "applicants");
    }

    @Transactional(readOnly = true)
    public Pdf student() {
        return render("User manual for students", "The student portal: fees, registration, results, hostel and more", List.of(
                new Part(chapter("2"), k -> List.of("2.1", "2.2", "2.3", "2.4", "2.5", "2.7").contains(k)),
                new Part(chapter("4"), k -> true), new Part(chapter("APP-A"), k -> true), new Part(chapter("APP-B"), k -> true)), List.of(), "students");
    }

    /** A staff member's manual: everyone's chapters, then those of the roles given (all of them: the whole back-office manual). */
    @Transactional(readOnly = true)
    public Pdf staff(Collection<Role> roles, boolean all) {
        Set<String> keys = new LinkedHashSet<>(List.of("1", "2", "5"));
        Set<Role> chosen = new TreeSet<>();
        for (Role r : all ? CHAPTERS.keySet() : roles) {
            if (CHAPTERS.containsKey(r)) {
                chosen.add(r);
                keys.addAll(CHAPTERS.get(r));
            }
        }
        List<String> ordered = new ArrayList<>(keys.stream().filter(k -> k.matches("\\d+")).sorted((a, b) -> Integer.compare(Integer.parseInt(a), Integer.parseInt(b))).toList());
        ordered.addAll(List.of("APP-A", "APP-B", "APP-C"));
        List<Part> parts = ordered.stream().map(this::chapter).filter(java.util.Objects::nonNull).map(c -> new Part(c, k -> true)).toList();
        List<String> names = chosen.stream().map(ManualService::roleName).toList();
        return render(all ? "Back-office user manual" : "Your back-office user manual",
                all ? "Every staff role" : "For your roles: " + String.join(", ", names), parts, names, all ? "staff-all" : "staff");
    }

    // ------------------------------------------------------------------ rendering

    private Pdf render(String title, String subtitle, List<Part> parts, List<String> roles, String file) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        OfficialMarks.Image logo = principal.logo();
        String shortName = t.getShortName() == null || t.getShortName().isBlank() ? t.getName() : t.getShortName();
        Object c = t.getBranding() == null ? null : t.getBranding().get("primaryColor");
        String colour = c instanceof String s && s.matches("#[0-9A-Fa-f]{6}") ? s : "#1F4E8C";
        ManualImages.Brand brand = brand(t, logo, colour);
        String brandKey = t.getId() + "|" + brand.name() + "|" + brand.shortName() + "|" + brand.regNo() + "|" + brand.phone() + "|" + brand.email() + "|"
                + colour + "|" + brand.accent() + "|" + (logo == null ? 0 : java.util.Arrays.hashCode(logo.data()));
        StringBuilder toc = new StringBuilder();
        StringBuilder body = new StringBuilder();
        int n = 0;
        for (Part p : parts) {
            if (p.chapter() == null) continue;
            String id = "c" + (++n);
            toc.append("<div class=\"toc1\"><a href=\"#").append(id).append("\">").append(x(p.chapter().get("title").asString())).append("</a></div>");
            body.append("<div class=\"chapter\"><h1 id=\"").append(id).append("\">").append(x(p.chapter().get("title").asString())).append("</h1>")
                    .append(images(p.chapter().get("html").asString(), brand, brandKey));
            int m = 0;
            for (JsonNode s : p.chapter().get("sections")) {
                if (!p.sections().test(s.get("key").asString())) continue;
                String sid = id + "s" + (++m);
                toc.append("<div class=\"toc2\"><a href=\"#").append(sid).append("\">").append(x(s.get("title").asString())).append("</a></div>");
                body.append("<h2 id=\"").append(sid).append("\">").append(x(s.get("title").asString())).append("</h2>").append(images(s.get("html").asString(), brand, brandKey));
            }
            body.append("</div>");
        }
        String version = manual().path("version").asString("");
        String html = "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"/><title>" + x(title) + "</title><style>" + css(colour, shortName) + "</style></head><body>"
                + "<div class=\"cover\"><div class=\"band\" style=\"background:" + colour + ";\"></div>"
                + "<div class=\"mark\">" + OfficialMarks.typed(logo, null, null).badge(shortName, 90) + "</div>"
                + "<div class=\"inst\">" + x(t.getName()) + "</div>"
                + "<div class=\"ctitle\">" + x(title) + "</div><div class=\"csub\">" + x(subtitle) + "</div>"
                + "<div class=\"cmeta\">Comprehensive Institution Management System (CIMS)<br/>Printed " + DAY.format(LocalDate.now())
                + (version.isBlank() ? "" : " · from the User Manual, version " + x(version))
                + "<br/><br/>Chapter and section numbers are those of the full CIMS User Manual. Screens can differ slightly as CIMS improves.</div></div>"
                + "<div class=\"toc\"><h1>Contents</h1>" + toc + "</div>" + body + "</body></html>";
        String name = file + "-manual-" + shortName.replaceAll("[^A-Za-z0-9]+", "-").toLowerCase(Locale.ROOT) + ".pdf";
        return new Pdf(PdfRenderer.render(html, title), name);
    }

    private static String css(String colour, String shortName) {
        return "@page { size: A4; margin: 18mm 16mm 18mm 16mm; @bottom-center { content: counter(page); font: 8pt sans-serif; color: #888; }"
                + " @top-right { content: '" + shortName.replace("'", "") + " · CIMS user manual'; font: 7.5pt sans-serif; color: #999; } }"
                + "@page :first { @bottom-center { content: none; } @top-right { content: none; } }"
                + "body { font-family: sans-serif; font-size: 10pt; line-height: 1.45; color: #1d2733; }"
                + ".cover { page-break-after: always; text-align: center; padding-top: 30mm; position: relative; height: 230mm; }"
                + ".band { height: 6mm; margin: -30mm -16mm 24mm -16mm; }"
                + ".mark { width: 90pt; margin: 0 auto 10mm auto; } .badge { width: 90pt; height: 90pt; line-height: 90pt; border-radius: 45pt; background: " + colour
                + "; color: #fff; font-weight: bold; font-size: 26pt; }"
                + ".inst { font-size: 15pt; font-weight: bold; color: #333; } .ctitle { font-size: 28pt; font-weight: bold; color: " + colour + "; margin-top: 18mm; }"
                + ".csub { font-size: 12pt; color: #555; margin-top: 4mm; } .cmeta { margin-top: 30mm; font-size: 9.5pt; color: #666; }"
                + ".cfoot { position: absolute; bottom: 0; left: 0; right: 0; font-size: 8pt; color: #888; }"
                + ".toc { page-break-after: always; } .toc a { color: #1d2733; text-decoration: none; }"
                + ".toc a::after { content: leader('.') target-counter(attr(href), page); }"
                + ".toc1 { font-weight: bold; margin-top: 6pt; } .toc2 { margin-left: 14pt; font-size: 9pt; }"
                + ".chapter { page-break-before: always; } h1 { font-size: 17pt; color: " + colour + "; border-bottom: 2pt solid " + colour + "; padding-bottom: 3pt; }"
                + "h2 { font-size: 12.5pt; color: #1d2733; margin-top: 14pt; page-break-after: avoid; }"
                + ".fig { text-align: center; margin: 6pt 0 2pt 0; page-break-inside: avoid; } .fig img { max-width: 100%; border: 0.5pt solid #ccc; }"
                + ".caption { text-align: center; font-size: 8.5pt; color: #666; margin-top: 0; }"
                + "table.figs { width: 100%; border-collapse: collapse; margin: 6pt 0; page-break-inside: avoid; } table.figs td { text-align: center; vertical-align: top; padding: 2pt 4pt; }"
                + "table.figs img { max-width: 100%; max-height: 150mm; border: 0.5pt solid #ccc; }"
                + "table.grid { width: 100%; border-collapse: collapse; margin: 6pt 0; font-size: 8.5pt; }"
                + "table.grid th, table.grid td { border: 0.5pt solid #bbb; padding: 3pt 4pt; vertical-align: top; text-align: left; }"
                + "table.grid th { background: #eef2f7; } tr { page-break-inside: avoid; } ul, ol { margin-top: 2pt; } li { margin-bottom: 2pt; }";
    }

    /** The screenshots in a chapter, drawn for the college (b358: its name, logo, colour and contacts where the screens show the college). */
    private String images(String html, ManualImages.Brand brand, String brandKey) {
        if (images.size() > 600) images.clear();   // a college's manual holds at most the 121 screenshots: old colleges' or old brandings' go
        Matcher m = IMG.matcher(html);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String file = m.group(1);
            String uri = images.computeIfAbsent(brandKey + "|" + file, k -> dataUri(file, brand));
            m.appendReplacement(sb, Matcher.quoteReplacement("src=\"" + uri + "\""));
        }
        m.appendTail(sb);
        return sb.toString().replace("The screenshots come from the Msingi Demo Technical College, the demonstration institution that ships with the system, so names, numbers and dates are examples.",
                "The screenshots show " + x(brand.name()) + "'s own screens; the people, programmes, numbers and dates in them are examples.");
    }

    private String dataUri(String file, ManualImages.Brand brand) {
        try (InputStream in = new ClassPathResource("manual/img/" + file).getInputStream()) {
            byte[] jpeg = in.readAllBytes();
            JsonNode marks = marks().get(file);
            byte[] drawn = brand == null ? jpeg : ManualImages.draw(jpeg, marks, brand);
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(drawn);
        } catch (IOException | RuntimeException e) {
            log.debug("User manual page not read: {}", e.toString());   // b408 (R-13)
            return "";
        }
    }

    /** The college the screenshots are drawn for. */
    static ManualImages.Brand brand(Tenant t, OfficialMarks.Image logo, String primary) {
        Object a = t.getBranding() == null ? null : t.getBranding().get("accentColor");
        java.awt.image.BufferedImage img = null;
        if (logo != null) {
            try {
                img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(logo.data()));
            } catch (IOException | RuntimeException e) {
                log.debug("User manual image not read: {}", e.toString());   // b408 (R-13)
                img = null;
            }
        }
        String shortName = t.getShortName() == null || t.getShortName().isBlank() ? t.getName() : t.getShortName();
        return new ManualImages.Brand(t.getName(), shortName, t.getNactvetRegNo(), t.getContactPhone(), t.getContactEmail(),
                ManualImages.colour(primary), a instanceof String s ? ManualImages.colour(s) : null, img);
    }

    private JsonNode marks() {
        JsonNode m = marks;
        if (m == null) {
            try (InputStream in = new ClassPathResource("manual/marks.json").getInputStream()) {
                m = json.readTree(in);
            } catch (IOException e) {
                log.debug("User manual index not read: {}", e.toString());   // b408 (R-13)
                m = json.createObjectNode();
            }
            marks = m;
        }
        return m;
    }

    private JsonNode chapter(String key) {
        for (JsonNode c : manual().get("chapters")) if (c.get("key").asString().equals(key)) return c;
        return null;
    }

    private JsonNode manual() {
        JsonNode m = manual;
        if (m == null) {
            try (InputStream in = new ClassPathResource("manual/manual.json").getInputStream()) {
                m = json.readTree(in);
            } catch (IOException e) {
                throw new IllegalStateException("The user manual is missing from this build", e);
            }
            manual = m;
        }
        return m;
    }

    static String roleName(Role r) {
        return switch (r) {
            case INSTITUTION_ADMIN -> "Institution Administrator";
            case PRINCIPAL -> "Principal";
            case GROUP_EXECUTIVE -> "Group executive";
            case MANAGEMENT_VIEWER -> "Management";
            case DEPUTY_PRINCIPAL_ACADEMIC -> "Deputy Principal (Academic)";
            case ADMISSIONS_OFFICER -> "Admissions Officer";
            case REGISTRAR -> "Registrar";
            case HEAD_OF_DEPARTMENT -> "Head of Department";
            case PROGRAMME_COORDINATOR -> "Programme Coordinator";
            case LECTURER -> "Lecturer";
            case ASSESSOR -> "Assessor";
            case EXAMINATIONS_OFFICER -> "Examinations Officer";
            case BURSAR -> "Bursar";
            case ACCOUNTANT -> "Accountant";
            case HOSTEL_WARDEN -> "Hostel Warden";
            case IPT_COORDINATOR -> "IPT Coordinator";
            case CLEARANCE_OFFICER -> "Clearance Officer";
            case SPONSOR_OFFICER -> "Sponsor Officer";
            case AUDITOR -> "Auditor";
            case LIBRARIAN -> "Librarian";
            case HR_OFFICER -> "Human Resources Officer";
            case STORES_OFFICER -> "Stores and Assets Officer";
            case DEAN_OF_STUDENTS -> "Dean of Students";
            case QUALITY_ASSURANCE_OFFICER -> "Quality Assurance Officer";
            case PROCUREMENT_OFFICER -> "Procurement Officer";
            default -> r.name();
        };
    }

    private static String x(String s) {
        return HtmlTemplate.escape(s);
    }
}
