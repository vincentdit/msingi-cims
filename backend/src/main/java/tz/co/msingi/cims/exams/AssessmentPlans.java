package tz.co.msingi.cims.exams;

import tz.co.msingi.cims.academic.curriculum.Module;
import tz.co.msingi.cims.exams.ExamDtos.ComponentDto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Assessment plans as rules with no data behind them (b414, review R-10): the starting plan a curriculum suggests, NACTVET's item
 * codes (WR I, Assgm II …) read and written, and the names of the item types. Taken out of {@link OfferingService}, which keeps
 * the plans themselves.
 */
final class AssessmentPlans {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private AssessmentPlans() {
    }

    /**
     * b213: the plan the curriculum suggests. CA: NACTVET's CA item codes for the module when it holds marks for them (WR I, WR II,
     * Assgm I ...), sharing the CA weight equally; otherwise one written test. SE: the written and the practical paper when the
     * curriculum splits the examination, else one theory paper. Weights are shares of the total mark.
     */
    static List<ComponentDto> starting(Module m, Grading.Rules rules, List<String> nactvetCaCodes) {
        List<ComponentDto> out = new ArrayList<>();
        if (rules.caWeight().signum() > 0) {
            List<String> codes = nactvetCaCodes.isEmpty() ? List.of("WR I") : nactvetCaCodes;
            List<BigDecimal> shares = split(rules.caWeight(), codes.size());
            for (int i = 0; i < codes.size(); i++) {
                AssessmentComponent.Kind k = kindOf(codes.get(i));
                out.add(new ComponentDto(null, label(k, AssessmentComponent.Category.CA) + " " + roman(numberOf(codes.get(i))), AssessmentComponent.Category.CA,
                        shares.get(i), HUNDRED, null, null, null, HALF_OF_HUNDRED, false, k, codes.get(i), null, null, null));
            }
        }
        if (m != null && rules.own() && m.examSplit()) {
            out.add(new ComponentDto(null, "Written examination", AssessmentComponent.Category.SE, m.getSeWrittenWeight(), HUNDRED, null, null, null,
                    HALF_OF_HUNDRED, false, AssessmentComponent.Kind.THEORY, "WR", null, null, null));
            out.add(new ComponentDto(null, "Practical examination", AssessmentComponent.Category.SE, m.getSePracticalWeight(), HUNDRED, null, null, null,
                    HALF_OF_HUNDRED, false, AssessmentComponent.Kind.PRACTICAL, "PR", null, null, null));
        } else if (rules.seWeight().signum() > 0) {
            out.add(new ComponentDto(null, "Semester examination", AssessmentComponent.Category.SE, rules.seWeight(), HUNDRED, null, null, null,
                    HALF_OF_HUNDRED, false, AssessmentComponent.Kind.THEORY, "WR", null, null, null));
        }
        return out;
    }

    private static final BigDecimal HALF_OF_HUNDRED = new BigDecimal("50");

    /** A total split into n shares of two decimals, the last taking what is left (40 in 3: 13.33, 13.33, 13.34). */
    static List<BigDecimal> split(BigDecimal total, int n) {
        List<BigDecimal> out = new ArrayList<>();
        BigDecimal each = total.divide(BigDecimal.valueOf(n), 2, java.math.RoundingMode.DOWN), used = BigDecimal.ZERO;
        for (int i = 0; i < n; i++) {
            BigDecimal v = i == n - 1 ? total.subtract(used) : each;
            out.add(v);
            used = used.add(v);
        }
        return out;
    }

    private static final java.util.regex.Pattern NUMERAL = java.util.regex.Pattern.compile("^(.*?)\\s*([IVX]+|\\d+)$");

    /** The type of a NACTVET item code: WR I is written, Assgm II an assignment, PR I practical ... (unknown stems count as written). */
    static AssessmentComponent.Kind kindOf(String code) {
        String c = code == null ? "" : code.trim();
        java.util.regex.Matcher mt = NUMERAL.matcher(c);
        String stem = (mt.matches() ? mt.group(1) : c).trim().toUpperCase(java.util.Locale.ROOT);
        for (AssessmentComponent.Kind k : AssessmentComponent.Kind.values()) {
            if (k.codeStem().toUpperCase(java.util.Locale.ROOT).equals(stem)) return k;
        }
        if (stem.startsWith("ASS")) return AssessmentComponent.Kind.ASSIGNMENT;
        return AssessmentComponent.Kind.THEORY;
    }

    /** "WRII" or "WR II" → 2; no numeral → 1. */
    static int numberOf(String code) {
        java.util.regex.Matcher mt = NUMERAL.matcher(code == null ? "" : code.trim());
        if (!mt.matches()) return 1;
        String r = mt.group(2);
        if (r.chars().allMatch(Character::isDigit)) return Integer.parseInt(r);
        int total = 0, prev = 0;
        for (int i = r.length() - 1; i >= 0; i--) {
            int v = switch (r.charAt(i)) { case 'I' -> 1; case 'V' -> 5; default -> 10; };
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI", "XII", "XIII", "XIV", "XV"};
        return n > 0 && n < r.length ? r[n] : String.valueOf(n);
    }

    /** "WRII" → "WR II", "AssgmI" → "Assgm I", as Form 2 prints them. */
    static String formatCode(String code) {
        String c = code == null ? "" : code.trim().replaceAll("\\s+", " ");
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("^([A-Za-z]*?[a-z]|[A-Z]+?)\\s?([IVX]+)$").matcher(c);
        return mt.matches() ? mt.group(1) + " " + mt.group(2) : c;
    }

    /** The same code however it is spaced or cased: "WRI" and "wr i" are one code. */
    static String codeKey(String code) {
        return code == null ? "" : code.replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
    }

    /** b371: a group name that is only the type's own name (Written, Written test, Practical paper (OSPE)): no group of its own. */
    static boolean ownGroupName(AssessmentComponent.Kind k, AssessmentComponent.Category cat, String name) {
        if (k == null) return false;
        String n = name.trim().toLowerCase(java.util.Locale.ROOT);
        boolean ca = cat == AssessmentComponent.Category.CA;
        String page = switch (k) {   // the names the plan page shows
            case THEORY -> ca ? "written" : "theory paper";
            case ASSIGNMENT -> "assignment";
            case PRACTICAL -> ca ? "practical (ospe)" : "practical paper (ospe)";
            case CLINICAL -> ca ? "clinical (osce)" : "clinical paper (osce)";
            case ORAL -> ca ? "oral" : "oral examination";
            case PROJECT -> ca ? "project" : "project / operational research";
            case FIELD_WORK -> "field work";
            case LOGBOOK -> "logbook";
        };
        return n.equals(page) || n.equals(label(k, cat).toLowerCase(java.util.Locale.ROOT));
    }

    static String label(AssessmentComponent.Kind k, AssessmentComponent.Category cat) {
        if (k == null) return cat == AssessmentComponent.Category.CA ? "Coursework" : "Semester examination";
        boolean ca = cat == AssessmentComponent.Category.CA;
        return switch (k) {
            case THEORY -> ca ? "Written test" : "Theory paper";
            case ASSIGNMENT -> "Assignment";
            case PRACTICAL -> ca ? "Practical test" : "Practical examination";
            case CLINICAL -> ca ? "Clinical test" : "Clinical examination";
            case ORAL -> ca ? "Oral test" : "Oral examination";
            case PROJECT -> "Project work";
            case FIELD_WORK -> "Field work";
            case LOGBOOK -> "Logbook";
        };
    }
}
