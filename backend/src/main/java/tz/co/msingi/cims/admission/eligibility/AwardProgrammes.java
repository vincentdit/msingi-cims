package tz.co.msingi.cims.admission.eligibility;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * b331: an NTA award counts for a programme only when it is in one of the programmes NACTVET names for it, with the GPA NACTVET asks
 * for. NACTVET publishes, for example, that the Ordinary Diploma in Agriculture Production takes holders of the Technician Certificate
 * (NTA Level 5) in Agriculture Production (TC0017, "AGRICULTURE") with a GPA of 2.0. Before this, any NTA Level 5 award was enough for
 * every Ordinary Diploma.
 * <p>
 * Names are compared by their words, leaving out the award's own words (Technician Certificate, Ordinary Diploma, in, NTA Level 5) and a
 * plural s: the award "Technician Certificate in Agriculture Production" is in "AGRICULTURE", and "Records Management" in "RECORDS
 * MANAGEMENTS", but "Community Development" is not in "Social Work".
 */
final class AwardProgrammes {

    private AwardProgrammes() {
    }

    private static final Set<String> AWARD_WORDS = Set.of("BASIC", "TECHNICIAN", "CERTIFICATE", "ORDINARY", "DIPLOMA", "HIGHER", "BACHELOR",
            "DEGREE", "NTA", "LEVEL", "IN", "OF", "AND", "THE", "FOR", "WITH", "PROGRAMME", "PROGRAM");

    /** The programme names among a condition's entries (NACTVET's category codes such as TC0017 left out), each once. */
    static List<String> names(List<String> entries) {
        if (entries == null) return List.of();
        Map<String, String> byKey = new LinkedHashMap<>();
        for (String e : entries) {
            if (e == null || e.isBlank() || e.trim().matches("(?i)[A-Z]{2}\\d{3,5}")) continue;
            // NACTVET's "BUSINESS-BUSINESS ADMINISTRATION": the board, then the programme; a part inside another part is left out
            List<String> parts = Arrays.stream(e.split("\\s*-\\s*")).filter(x -> !words(x).isEmpty()).toList();
            for (String part : parts) {
                Set<String> w = words(part);
                if (parts.stream().anyMatch(o -> o != part && words(o).size() > w.size() && words(o).containsAll(w))) continue;
                byKey.putIfAbsent(String.join(" ", w), title(part.trim()));
            }
        }
        // a name inside a fuller one (NACTVET's short "AGRICULTURE" beside "Agriculture Production") gives way to it; the award's own words go
        List<String> out = new ArrayList<>();
        for (String n : byKey.values()) {
            Set<String> w = words(n);
            if (byKey.values().stream().anyMatch(o -> !o.equals(n) && words(o).size() > w.size() && words(o).containsAll(w))) continue;
            out.add(n.replaceFirst("(?i)^(basic\\s+)?technician\\s+certificate\\s+(\\(nta level \\d\\)\\s+)?in\\s+|^(?i)ordinary\\s+diploma\\s+in\\s+", ""));
        }
        return out;
    }

    /** NACTVET's category codes among a condition's entries (TC0017), in capitals. */
    static Set<String> codes(List<String> entries) {
        if (entries == null) return Set.of();
        return entries.stream().filter(e -> e != null && e.trim().matches("(?i)[A-Z]{2}\\d{3,5}")).map(e -> e.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    static EligibilityResult.ConditionResult check(String family, int minLevel, List<String> programmes, Set<String> codes, String minGpa,
                                                   List<EligibilityEngine.Qualification> quals) {
        BigDecimal need = gpa(minGpa);
        String requirement = family + " Level " + minLevel + " award" + (programmes.isEmpty() ? "" : " in " + String.join(" or ", programmes))
                + (need == null ? "" : " with a GPA of " + need.toPlainString() + " or above");
        List<EligibilityEngine.Qualification> held = quals.stream()
                .filter(q -> family.equals(q.type()) && q.awardLevel() != null && q.awardLevel() >= minLevel).toList();
        if (held.isEmpty()) {
            int best = quals.stream().filter(q -> family.equals(q.type()) && q.awardLevel() != null).mapToInt(EligibilityEngine.Qualification::awardLevel).max().orElse(0);
            return new EligibilityResult.ConditionResult(requirement, false, best == 0 ? "No verified " + family + " award" : family + " level " + best);
        }
        boolean ok = false;
        List<String> seen = new ArrayList<>();
        for (EligibilityEngine.Qualification q : held) {
            // b335: an award the Admissions Office gave NACTVET's code (another award it verified) matches by the code too
            boolean byCode = q.awardCode() != null && codes.contains(q.awardCode().trim().toUpperCase(Locale.ROOT));
            boolean inProgramme = programmes.isEmpty() || byCode || in(q.awardName(), programmes);
            boolean gpaOk = need == null || q.gpa() == null || q.gpa().compareTo(need) >= 0;
            ok |= inProgramme && gpaOk;
            seen.add(family + " Level " + q.awardLevel() + (q.awardName() == null || q.awardName().isBlank() ? " (programme not known)" : " in " + title(q.awardName().trim()))
                    + (q.gpa() == null ? "" : ", GPA " + q.gpa().stripTrailingZeros().toPlainString()));
        }
        return new EligibilityResult.ConditionResult(requirement, ok, String.join("; ", seen));
    }

    /** Whether the award's programme is one of these. */
    static boolean in(String award, List<String> programmes) {
        Set<String> a = words(award);
        if (a.isEmpty()) return false;
        for (String p : programmes) {
            Set<String> w = words(p);
            if (!w.isEmpty() && (a.containsAll(w) || w.containsAll(a))) return true;
        }
        return false;
    }

    static Set<String> words(String s) {
        if (s == null) return Set.of();
        return Arrays.stream(s.toUpperCase(Locale.ROOT).replaceAll("\\(.*?\\)", " ").replaceAll("[^A-Z]+", " ").trim().split(" "))
                .filter(w -> !w.isEmpty() && !AWARD_WORDS.contains(w))
                .map(w -> w.length() > 3 && w.endsWith("S") && !w.endsWith("SS") ? w.substring(0, w.length() - 1) : w)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static BigDecimal gpa(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            BigDecimal g = new BigDecimal(s.trim());
            return g.signum() > 0 ? g.stripTrailingZeros().scale() < 1 ? g.setScale(1) : g.stripTrailingZeros() : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String title(String s) {
        return Arrays.stream(s.toLowerCase(Locale.ROOT).split(" ")).filter(w -> !w.isEmpty())
                .map(w -> Set.of("in", "and", "of", "the", "for").contains(w) ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1))
                .collect(Collectors.joining(" "));
    }
}
