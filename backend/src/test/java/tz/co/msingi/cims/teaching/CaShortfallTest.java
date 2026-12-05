package tz.co.msingi.cims.teaching;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.exams.AssessmentComponent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** b207: the HTI guideline's 50% theory and practical coursework averages before the semester examination. */
class CaShortfallTest {

    private static AssessmentComponent c(long id, String max, AssessmentComponent.Kind kind) {
        AssessmentComponent c = new AssessmentComponent();
        org.springframework.test.util.ReflectionTestUtils.setField(c, "id", id);
        c.setCategory(AssessmentComponent.Category.CA);
        c.setMaxScore(new BigDecimal(max));
        c.setWeight(new BigDecimal(max));
        c.setKind(kind);
        return c;
    }

    @Test
    void theoryAndPracticalAreAveragedSeparately() {
        List<AssessmentComponent> ca = List.of(c(1, "10", AssessmentComponent.Kind.THEORY), c(2, "10", AssessmentComponent.Kind.ASSIGNMENT),
                c(3, "20", AssessmentComponent.Kind.PRACTICAL));
        BigDecimal half = new BigDecimal("50");
        assertThat(EligibilityService.caShortfall(ca, Map.of(1L, new BigDecimal("6"), 2L, new BigDecimal("4"), 3L, new BigDecimal("10")), half)).isEmpty();
        assertThat(EligibilityService.caShortfall(ca, Map.of(1L, new BigDecimal("6"), 2L, new BigDecimal("3"), 3L, new BigDecimal("12")), half))
                .containsExactly("Theory coursework average 45% is below 50%");
        assertThat(EligibilityService.caShortfall(ca, Map.of(1L, new BigDecimal("8"), 2L, new BigDecimal("8")), half))
                .containsExactly("Practical coursework average 0% is below 50%");
    }

    @Test
    void aModuleWithoutPracticalComponentsIsJudgedOnTheoryOnly() {
        List<AssessmentComponent> ca = List.of(c(1, "40", null));
        assertThat(EligibilityService.caShortfall(ca, Map.of(1L, new BigDecimal("20")), new BigDecimal("50"))).isEmpty();
    }
}
