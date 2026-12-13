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
 * b313: NTA Levels 4 to 6 marketed as one Ordinary Diploma. The NTA 4 (Basic Technician Certificate), NTA 5 (Technician Certificate)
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

    /** What applicants see: "Ordinary Diploma in Agriculture Production". */
    public static String displayName(String name) {
        return "Ordinary Diploma in " + field(name);
    }

    public static String displayName(Programme p) {
        return onPath(p) ? displayName(p.getName()) : p.getName();
    }

    /** Years to the diploma from the level joined: NTA 4 three, NTA 5 two, NTA 6 one. */
    public static int years(int level) {
        return Math.max(1, 7 - level);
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
