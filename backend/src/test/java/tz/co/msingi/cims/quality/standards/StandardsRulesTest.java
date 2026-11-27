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

    @Test
    void vocationalCentreCategoriesFollowStdSix() {
        // b134: a multi-sector centre with 8 occupations, 4 above level II and a Board of 7 meets A
        var a = StandardsEvidenceService.categories(8, 4, 3, 7, false);
        assertThat(a).extracting(StandardsEvidenceService.CategoryCheck::met).containsExactly(true, true, true, true);
        // a sector-specific centre needs only 4 occupations for A
        assertThat(StandardsEvidenceService.categories(4, 4, 3, 7, true).get(0).met()).isTrue();
        assertThat(StandardsEvidenceService.categories(4, 4, 3, 7, false).get(0).met()).isFalse();
        // one occupation up to level I with a Board of 3: D only
        var d = StandardsEvidenceService.categories(1, 0, 1, 3, false);
        assertThat(d).extracting(StandardsEvidenceService.CategoryCheck::met).containsExactly(false, false, false, true);
        assertThat(d.get(2).reasons()).containsExactly("Training up to level 2 needed");
    }

    @Test
    void registersFlagWhatIsOutOfLine() {
        var th = StandardsService.DEFAULT_THRESHOLDS;
        LocalDate today = LocalDate.of(2026, 11, 27);
        var member = new java.util.HashMap<String, Object>(java.util.Map.of("active", true, "termNo", 3, "termEndsOn", LocalDate.of(2026, 1, 31)));
        assertThat(StandardsRegisters.problems("board-members", member, today, th))
                .containsExactly("Term ended on 2026-01-31", "Term 3: the standards allow 2");
        member.put("active", false);
        assertThat(StandardsRegisters.problems("board-members", member, today, th)).isEmpty();
        var item = new java.util.HashMap<String, Object>(java.util.Map.of("status", "PLANNED", "dueOn", LocalDate.of(2026, 11, 1)));
        assertThat(StandardsRegisters.problems("work-plan", item, today, th)).containsExactly("Overdue since 2026-11-01");
        item.put("status", "DONE");
        assertThat(StandardsRegisters.problems("work-plan", item, today, th)).isEmpty();
    }

    @Test
    void evidencePackNamesAreSafe() {
        assertThat(StandardsEvidencePack.safePath("governance/a:b?c*.pdf")).isEqualTo("governance/a_b_c_.pdf");
        assertThat(StandardsEvidencePack.clean("..", 10)).isEqualTo("file");
        var used = new java.util.HashSet<String>();
        assertThat(StandardsEvidencePack.unique(used, "x/a.pdf")).isEqualTo("x/a.pdf");
        assertThat(StandardsEvidencePack.unique(used, "x/A.pdf")).isEqualTo("x/A (2).pdf");
    }
}
