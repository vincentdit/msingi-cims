package tz.co.msingi.cims.quality.standards;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** b132: the rules of NACTVET's Standards for TVET (2025) as CIMS applies them. */
class StandardsRulesTest {

    static StandardsService.Settings settings(String rule) {
        return new StandardsService.Settings(20, 45, 10, 20, rule, 3, 90, 90, 2, 30, 12, 5, 3, 2, null, null);
    }

    @Test
    void capacityIsTheSmallestOfTheFourLimits() {
        // Appendix 3's example: 100 seats at 5 each, 10 trainers at 1:20, 20 machines at 1 each, 15 placements
        var ls = StandardsService.limits(settings("TIMES"), true, 100, new BigDecimal("5"), 20, BigDecimal.ONE, 10, 15);
        assertThat(ls).extracting(StandardsService.Limit::value).containsExactly(20, 200, 20, 15);
        // read as the worked example does, trainers limit at 10 ÷ 20 = 0
        var div = StandardsService.limits(settings("DIVIDED"), true, 100, new BigDecimal("5"), 20, BigDecimal.ONE, 10, 15);
        assertThat(div.get(1).value()).isZero();
        // figures not given leave their limit open
        var open = StandardsService.limits(settings("TIMES"), false, null, null, null, null, 2, null);
        assertThat(open).extracting(StandardsService.Limit::value).containsExactly(null, 90, null, null);
    }

    @Test
    void trainersNeedALicenceAndAQualificationAboveTheLevelTaught() {
        LocalDate today = LocalDate.of(2026, 11, 26);
        assertThat(StandardsService.licence(null, null, today, 90).state()).isEqualTo("MISSING");
        assertThat(StandardsService.licence("TR/0001", LocalDate.of(2026, 1, 1), today, 90).state()).isEqualTo("MISSING");
        assertThat(StandardsService.licence("TR/0001", LocalDate.of(2027, 1, 10), today, 90).state()).isEqualTo("WARNING");
        assertThat(StandardsService.licence("TR/0001", LocalDate.of(2028, 1, 10), today, 90).state()).isEqualTo("OK");
        assertThat(StandardsService.qualification("DIPLOMA", 6).state()).isEqualTo("MISSING");
        assertThat(StandardsService.qualification("ADVANCED_DIPLOMA", 6).state()).isEqualTo("OK");
        assertThat(StandardsService.qualification("BACHELOR", null).state()).isEqualTo("OK");
        assertThat(StandardsService.qualification(null, 5).state()).isEqualTo("MISSING");
    }

    @Test
    void anMouRunsAtLeastFiveYears() {
        LocalDate today = LocalDate.of(2026, 11, 26);
        assertThat(StandardsService.mou(null, null, today, 5).state()).isEqualTo("MISSING");
        assertThat(StandardsService.mou(LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1), today, 5).state()).isEqualTo("WARNING");
        assertThat(StandardsService.mou(LocalDate.of(2025, 1, 1), LocalDate.of(2030, 1, 1), today, 5).state()).isEqualTo("OK");
        assertThat(StandardsService.mou(LocalDate.of(2020, 1, 1), LocalDate.of(2025, 1, 1), today, 5).state()).isEqualTo("MISSING");
    }
}
