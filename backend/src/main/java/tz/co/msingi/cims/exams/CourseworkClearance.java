package tz.co.msingi.cims.exams;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * b215: whether a student's coursework clears them for the semester examination, by the college's (or the department's) rules:
 * every coursework item marked (ABS counts as missed when the rules ask for complete coursework), and the coursework average of at
 * least the minimum (50% unless set otherwise) in the theory component and in the practical component where there is one, the
 * coursework total at least the regulations' CA pass mark (e.g. 30 of 60), and every coursework item at least its minimum pass
 * (50 of 100; ABS counts 0). Averages are weighted as the assessment plan weights the items: 60 on a 6% test and 80 on a 12%
 * assignment average 73.3%. The college (or department) switches the minimum off with 0; completeness still applies then.
 */
public final class CourseworkClearance {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private CourseworkClearance() {
    }

    /** Why the student is not cleared; empty when cleared. */
    public static List<String> reasons(List<AssessmentComponent> ca, Map<Long, Grading.Score> scores, EligibilityRuleBook.Rule rule) {
        return reasons(ca, scores, rule, null);
    }

    /** caPassMark: the regulations' CA pass mark on the module's scale (30 of 60); null to leave it out. */
    public static List<String> reasons(List<AssessmentComponent> ca, Map<Long, Grading.Score> scores, EligibilityRuleBook.Rule rule,
                                       BigDecimal caPassMark) {
        List<String> out = new ArrayList<>();
        List<String> missing = new ArrayList<>(), absent = new ArrayList<>();
        for (AssessmentComponent c : ca) {
            Grading.Score s = scores.get(c.getId());
            if (s == null || (!s.absent() && s.score() == null)) missing.add(label(c));
            else if (s.absent()) absent.add(label(c));
        }
        if (!missing.isEmpty()) out.add("Coursework marks missing: " + String.join(", ", missing));
        if (rule != null && rule.requiresCa() && !absent.isEmpty()) out.add("Missed coursework: " + String.join(", ", absent));
        if (rule != null && rule.caMinPercent() != null && rule.caMinPercent().signum() > 0) {
            Map<Long, BigDecimal> scored = new java.util.HashMap<>();
            scores.forEach((k, v) -> {
                if (v != null && !v.absent() && v.score() != null) scored.put(k, v.score());
            });
            out.addAll(shortfall(ca, scored, rule.caMinPercent()));
            // b215: the regulations' CA pass mark, and every item's minimum pass
            if (missing.isEmpty()) {
                BigDecimal total = BigDecimal.ZERO;
                for (AssessmentComponent c : ca) {
                    BigDecimal v = scored.get(c.getId());
                    if (v != null && c.getMaxScore() != null && c.getMaxScore().signum() > 0 && c.getWeight() != null) {
                        total = total.add(v.multiply(c.getWeight()).divide(c.getMaxScore(), 6, RoundingMode.HALF_UP));
                    }
                }
                total = total.setScale(2, RoundingMode.HALF_UP);
                if (caPassMark != null && total.compareTo(caPassMark) < 0) {
                    BigDecimal of = ca.stream().map(c -> c.getWeight() == null ? BigDecimal.ZERO : c.getWeight()).reduce(BigDecimal.ZERO, BigDecimal::add);
                    out.add("Coursework " + Grading.plain(total) + " of " + Grading.plain(of) + " is below the pass mark of " + Grading.plain(caPassMark));
                }
                List<String> below = new ArrayList<>();
                for (AssessmentComponent c : ca) {
                    if (c.getPassMark() == null) continue;
                    BigDecimal v = scored.getOrDefault(c.getId(), BigDecimal.ZERO);
                    if (v.compareTo(c.getPassMark()) < 0) below.add(label(c) + " " + Grading.plain(v) + " (minimum " + Grading.plain(c.getPassMark()) + ")");
                }
                if (!below.isEmpty()) out.add("Below the minimum pass: " + String.join(", ", below));
            }
        }
        return out;
    }

    /**
     * The theory and practical coursework averages below the minimum, weighted by the items' weights (an item with no mark counts 0);
     * items without a weight count equally.
     */
    public static List<String> shortfall(List<AssessmentComponent> ca, Map<Long, BigDecimal> scored, BigDecimal min) {
        List<String> out = new ArrayList<>();
        for (boolean practical : new boolean[]{false, true}) {
            List<AssessmentComponent> part = ca.stream().filter(c -> c.practical() == practical).toList();
            if (part.isEmpty()) continue;
            BigDecimal got = BigDecimal.ZERO, weights = BigDecimal.ZERO;
            for (AssessmentComponent c : part) {
                BigDecimal w = c.getWeight() == null || c.getWeight().signum() <= 0 ? BigDecimal.ONE : c.getWeight();
                weights = weights.add(w);
                BigDecimal v = scored.get(c.getId());
                if (v != null && c.getMaxScore() != null && c.getMaxScore().signum() > 0) {
                    got = got.add(v.multiply(w).divide(c.getMaxScore(), 8, RoundingMode.HALF_UP));
                }
            }
            if (weights.signum() == 0) continue;
            BigDecimal pct = got.multiply(HUNDRED).divide(weights, 1, RoundingMode.HALF_UP);
            if (pct.compareTo(min) < 0) {
                out.add((practical ? "Practical" : "Theory") + " coursework average " + Grading.plain(pct) + "% is below " + Grading.plain(min) + "%");
            }
        }
        return out;
    }

    private static String label(AssessmentComponent c) {
        return c.getCode() != null ? c.getCode() : c.getName();
    }
}
