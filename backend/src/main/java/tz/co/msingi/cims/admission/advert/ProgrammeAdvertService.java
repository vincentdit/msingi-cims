package tz.co.msingi.cims.admission.advert;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.AdmissionWindowRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.WindowProgrammeRepository;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.domain.WindowProgramme;
import tz.co.msingi.cims.common.exception.NotFoundException;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the public sees of each programme on offer (in a window open now or opening later): the award, duration, places, the
 * year's fee and its instalments from the approved fee structure, the entry requirements in English and Kiswahili written from the
 * rules CIMS checks, the selling points, and the dates. Each programme has a short public link, /p/{code}, for sharing.
 */
@Service
@RequiredArgsConstructor
public class ProgrammeAdvertService {

    private final AdmissionWindowRepository windows;
    private final WindowProgrammeRepository windowProgrammes;
    private final JdbcTemplate jdbc;
    private final ProgrammePhotoService photos;

    /** The year's fee for a first-year Tanzanian student, in how many instalments, and the first one. */
    public record Fee(BigDecimal total, int instalments, BigDecimal firstInstalment) {
    }

    public record Advert(Long windowId, String windowName, String academicYear, String intake, OffsetDateTime opensAt, OffsetDateTime closesAt,
                         boolean open, BigDecimal applicationFee, Long windowProgrammeId, String code, String name, String awardName,
                         String awardFamily, short awardLevel, int durationSemesters, String department, int capacity, String requirementSummary,
                         String requirementsEn, String requirementsSw, List<String> routesEn, List<String> routesSw, List<String> highlights,
                         Fee fee, String path, String key, /* b310: the programme's own photo, if uploaded */ String photoUrl,
                         /* b311: HESLB loan priority cluster (1, 2) or null */ Short heslbCluster,
                         /* b313: an Ordinary Diploma's ways in (NTA 4: 3 years, NTA 5: 2 years ...); empty for other programmes */ List<Entry> entries,
                         /* b313: the links and codes of the levels behind it, so links shared earlier still open it */ List<String> aliases) {
        public Advert(Long windowId, String windowName, String academicYear, String intake, OffsetDateTime opensAt, OffsetDateTime closesAt,
                      boolean open, BigDecimal applicationFee, Long windowProgrammeId, String code, String name, String awardName,
                      String awardFamily, short awardLevel, int durationSemesters, String department, int capacity, String requirementSummary,
                      String requirementsEn, String requirementsSw, List<String> routesEn, List<String> routesSw, List<String> highlights,
                      Fee fee, String path, String key) {
            this(windowId, windowName, academicYear, intake, opensAt, closesAt, open, applicationFee, windowProgrammeId, code, name, awardName,
                    awardFamily, awardLevel, durationSemesters, department, capacity, requirementSummary, requirementsEn, requirementsSw, routesEn,
                    routesSw, highlights, fee, path, key, null, null, List.of(), List.of());
        }
    }

    /** b313: one way into an Ordinary Diploma: the level joined, the years to the diploma, its entry requirements and first-year fee. */
    public record Entry(int level, int years, Long windowProgrammeId, String code, String awardName, List<String> routesEn, List<String> routesSw,
                        String requirementSummary, Fee fee) {
    }

    @Transactional(readOnly = true)
    public List<Advert> list() {
        OffsetDateTime now = OffsetDateTime.now();
        List<Advert> out = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        Map<Long, String> photoUrls = photos.urls();
        List<AdmissionWindow> ws = new ArrayList<>(windows.findOpen(now));
        ws.addAll(windows.findUpcoming(now));
        for (AdmissionWindow w : ws) {
            // b313: the NTA 4 to 6 programmes of a field are advertised as one Ordinary Diploma, from the first level offered
            for (List<WindowProgramme> path : DiplomaPaths.group(windowProgrammes.findByWindowIdOrderByIdAsc(w.getId()), WindowProgramme::getProgramme)) {
                WindowProgramme wp = path.get(0);
                String code = wp.getProgramme().getCode().toUpperCase(Locale.ROOT);
                if (seen.putIfAbsent(code, true) != null) continue;   // the open window first, then the next one
                Advert a = advert(w, wp, now, path.stream().map(x -> photoUrls.get(x.getProgramme().getId())).filter(java.util.Objects::nonNull).findFirst().orElse(null));
                out.add(DiplomaPaths.clustered(path) ? diploma(a, w, path) : a);
            }
        }
        return out;
    }

    /** b350: the programmes of one window as the public sees them (the brochure), Ordinary Diplomas with every way in. */
    @Transactional(readOnly = true)
    public List<Advert> forWindow(AdmissionWindow w) {
        OffsetDateTime now = OffsetDateTime.now();
        Map<Long, String> photoUrls = photos.urls();
        List<Advert> out = new ArrayList<>();
        for (List<WindowProgramme> path : DiplomaPaths.group(windowProgrammes.findByWindowIdOrderByIdAsc(w.getId()), WindowProgramme::getProgramme)) {
            WindowProgramme wp = path.get(0);
            Advert a = advert(w, wp, now, path.stream().map(x -> photoUrls.get(x.getProgramme().getId())).filter(java.util.Objects::nonNull).findFirst().orElse(null));
            out.add(DiplomaPaths.clustered(path) ? diploma(a, w, path) : a);
        }
        return out;
    }

    /**
     * The programme in the window open now (or, failing that, the next one to open), by the key of its link: its name as a link
     * (b99, e.g. basic-technician-certificate-in-agriculture-production), its window programme, or its code (links shared earlier).
     */
    @Transactional(readOnly = true)
    public Advert one(String key) {
        String k = key == null ? "" : key.trim();
        List<Advert> all = list();
        return all.stream().filter(a -> slug(a.name()).equals(k.toLowerCase(Locale.ROOT))).findFirst()
                .or(() -> k.matches("\\d{1,18}") ? all.stream().filter(a -> a.windowProgrammeId().equals(Long.valueOf(k))).findFirst() : java.util.Optional.empty())
                .or(() -> all.stream().filter(a -> a.code().equalsIgnoreCase(k)).findFirst())
                .or(() -> all.stream().filter(a -> a.aliases().contains(k.toLowerCase(Locale.ROOT))).findFirst())
                .orElseThrow(() -> new NotFoundException("This programme is not open for applications at the moment"));
    }

    /** A programme's name as a link: lower case, words joined by hyphens. Names are unique in a college (b97). */
    public static String slug(String name) {
        String s = java.text.Normalizer.normalize(name == null ? "" : name, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return s.length() > 120 ? s.substring(0, 120).replaceAll("-+$", "") : s;
    }

    private Advert advert(AdmissionWindow w, WindowProgramme wp, OffsetDateTime now, String photoUrl) {
        Programme p = wp.getProgramme();
        var rules = wp.getEntryRules();
        List<String> highlights = wp.getHighlights() == null ? List.of()
                : Arrays.stream(wp.getHighlights().split("\\R")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        boolean open = !w.getOpensAt().isAfter(now) && w.getClosesAt().isAfter(now);
        return new Advert(w.getId(), w.getName(), w.getAcademicYear().getCode(), w.getIntake().getName(), w.getOpensAt(), w.getClosesAt(), open,
                w.getApplicationFee(), wp.getId(), p.getCode(), p.getName(), p.getAwardName(), p.getAwardFamily().name(), p.getAwardLevel(),
                p.getDurationSemesters(), p.getDepartment().isPlaceholder() ? null : p.getDepartment().getName(), wp.getCapacity(), rules == null ? null : rules.summary(),
                EntryRulesText.sentence(rules, false), EntryRulesText.sentence(rules, true), EntryRulesText.routes(rules, false),
                EntryRulesText.routes(rules, true), highlights, fee(w.getAcademicYear().getId(), p.getId()), path(slug(p.getName())), slug(p.getName()), photoUrl, p.getHeslbCluster(), List.of(), List.of());
    }

    /** b313: the advert of the first level offered, shown as the Ordinary Diploma with every way in. */
    private Advert diploma(Advert a, AdmissionWindow w, List<WindowProgramme> path) {
        int top = DiplomaPaths.top(path.stream().map(WindowProgramme::getProgramme).toList());
        List<Entry> entries = new ArrayList<>();
        List<String> aliases = new ArrayList<>();
        Short heslb = null;
        for (WindowProgramme wp : path) {
            Programme p = wp.getProgramme();
            var rules = wp.getEntryRules();
            entries.add(new Entry(p.getAwardLevel(), DiplomaPaths.years(p.getAwardLevel(), top), wp.getId(), p.getCode(), p.getAwardName(),
                    EntryRulesText.routes(rules, false), EntryRulesText.routes(rules, true), rules == null ? null : rules.summary(),
                    fee(w.getAcademicYear().getId(), p.getId())));
            aliases.add(slug(p.getName()));
            aliases.add(p.getCode().toLowerCase(Locale.ROOT));
            aliases.add(String.valueOf(wp.getId()));
            if (heslb == null || p.getHeslbCluster() != null && p.getHeslbCluster() < heslb) heslb = p.getHeslbCluster() != null ? p.getHeslbCluster() : heslb;
        }
        String name = DiplomaPaths.displayName(a.name(), top);
        int years = DiplomaPaths.years(path.get(0).getProgramme().getAwardLevel(), top);
        return new Advert(a.windowId(), a.windowName(), a.academicYear(), a.intake(), a.opensAt(), a.closesAt(), a.open(), a.applicationFee(),
                a.windowProgrammeId(), a.code(), name, DiplomaPaths.awardName(top), a.awardFamily(), (short) top, years * 2, a.department(), a.capacity(),
                a.requirementSummary(), a.requirementsEn(), a.requirementsSw(), a.routesEn(), a.routesSw(), a.highlights(), a.fee(), path(slug(name)),
                slug(name), a.photoUrl(), heslb, entries, aliases);
    }

    Fee fee(Long academicYearId, Long programmeId) {
        return jdbc.query("""
                select sum(l.amount), max(l.instalment), coalesce(sum(l.amount) filter (where l.instalment = 1), 0)
                from fee_structures s join fee_structure_lines l on l.fee_structure_id = s.id
                where s.academic_year_id = ? and s.programme_id = ? and s.year_of_study = 1 and s.status = 'APPROVED'
                having count(*) > 0""", (rs, i) -> new Fee(rs.getBigDecimal(1), rs.getInt(2), rs.getBigDecimal(3)), academicYearId, programmeId)
                .stream().findFirst().orElse(null);
    }

    public static String path(String code) {
        return "/p/" + URLEncoder.encode(code, StandardCharsets.UTF_8);
    }
}
