package tz.co.msingi.cims.admission.advert;

import tz.co.msingi.cims.academic.domain.Programme;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * b313/b316: the NTA levels of a field offered together are marketed as one award: NTA 4 to 6 as an Ordinary Diploma, NTA 4 to 5 as a
 * Technician Certificate, with the duration and fee of the lowest level offered. (b313 first showed every NTA 4 to 6 programme as an
 * Ordinary Diploma.) The NTA 4 (Basic Technician Certificate), NTA 5 (Technician Certificate)
 * and NTA 6 programmes of the same field are shown to applicants as "Ordinary Diploma in {field}": joining at NTA 4 takes 3 years,
 * at NTA 5 two, at NTA 6 one. Behind the name each level stays its own programme (NACTVET, selection, offers and registration use it),
 * and an applicant's choice goes to the highest level their qualifications admit them to.
 */
public final class DiplomaPaths {

    private DiplomaPaths() {
    }

    private static final Pattern PREFIX = Pattern.compile(
            "^\\s*(?:basic\\s+technician\\s+certificate|technician\\s+certificate|ordinary\\s+diploma|national\\s+technical\\s+award|diploma|certificate)\\s+(?:in|of|on)\\s+",
            Pattern.CASE_INSENSITIVE);

    /** NTA Levels 4 to 6: the levels of an Ordinary Diploma. */
    public static boolean onPath(Programme p) {
        return p != null && p.getAwardFamily() == Programme.AwardFamily.NTA && p.getAwardLevel() >= 4 && p.getAwardLevel() <= 6;
    }

    /** The field of study in a programme's name: "Basic Technician Certificate In Agriculture Production" gives "Agriculture Production". */
    public static String field(String name) {
        String n = name == null ? "" : name.replaceAll("\\s*\\((?:NTA|nta)[^)]*\\)", "").trim();
        String f = PREFIX.matcher(n).replaceFirst("").trim();
        return f.isEmpty() ? n : f;
    }

    /**
     * b316: the award a cluster leads to, by the highest level offered: NTA 6 an Ordinary Diploma, NTA 5 a Technician Certificate,
     * NTA 4 a Basic Technician Certificate.
     */
    public static String award(int top) {
        return top >= 6 ? "Ordinary Diploma" : top == 5 ? "Technician Certificate" : "Basic Technician Certificate";
    }

    public static String awardName(int top) {
        return award(top) + " (NTA Level " + Math.min(6, Math.max(4, top)) + ")";
    }

    /** What applicants see: "Ordinary Diploma in Agriculture Production" (to NTA 6), "Technician Certificate in ..." (to NTA 5). */
    public static String displayName(String name, int top) {
        return award(top) + " in " + field(name);
    }

    /** Years from the level joined to the top level offered: NTA 4 to 6 three, NTA 5 to 6 two, NTA 4 to 5 two. */
    public static int years(int level, int top) {
        return Math.max(1, top - level + 1);
    }

    /** The highest NTA level in a cluster. */
    public static int top(List<Programme> path) {
        return path.stream().mapToInt(Programme::getAwardLevel).max().orElse(4);
    }

    /** b316: a cluster is shown as one award only when more than one level of the field is offered. */
    public static boolean clustered(List<?> path) {
        return path.size() > 1;
    }

    /** The cluster a window programme belongs to among its window's programmes (itself alone when it is in none). */
    public static List<tz.co.msingi.cims.admission.domain.WindowProgramme> pathOf(tz.co.msingi.cims.admission.domain.WindowProgramme wp) {
        String k = key(wp.getProgramme());
        if (k == null || wp.getWindow() == null) return List.of(wp);
        List<tz.co.msingi.cims.admission.domain.WindowProgramme> out = new ArrayList<>(wp.getWindow().getProgrammes().stream()
                .filter(x -> k.equals(key(x.getProgramme()))).toList());
        if (!out.contains(wp)) out.add(wp);
        out.sort(Comparator.comparingInt(x -> x.getProgramme().getAwardLevel()));
        return out;
    }

    /** The key that puts the levels of one field together. */
    public static String key(Programme p) {
        if (!onPath(p)) return null;
        return field(p.getName()).toLowerCase(Locale.ROOT).replace("&", " and ").replaceAll("[^a-z0-9]+", " ").trim();
    }

    /**
     * The items in groups, in their order: an item on the diploma path joins the others of its field (the group sorted by level);
     * every other item stands alone.
     */
    public static <T> List<List<T>> group(List<T> items, Function<T, Programme> programme) {
        Map<String, List<T>> out = new LinkedHashMap<>();
        int alone = 0;
        for (T t : items) {
            String k = key(programme.apply(t));
            out.computeIfAbsent(k == null ? "\u0000" + (alone++) : k, x -> new ArrayList<>()).add(t);
        }
        List<List<T>> groups = new ArrayList<>();
        for (List<T> g : out.values()) {
            g.sort(Comparator.comparingInt(t -> programme.apply(t).getAwardLevel()));
            groups.add(g);
        }
        return groups;
    }
}
