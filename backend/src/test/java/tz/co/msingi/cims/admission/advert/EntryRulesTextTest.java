package tz.co.msingi.cims.admission.advert;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.admission.eligibility.EntryRules;
import tz.co.msingi.cims.admission.eligibility.EntryRules.Condition;
import tz.co.msingi.cims.admission.eligibility.EntryRules.ConditionType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** b309: the subjects after "including" share one grade note, so a long list reads clearly on the programme's page. */
class EntryRulesTextTest {

    private static Condition subject(String s) {
        return new Condition(ConditionType.CSEE_SUBJECT, 1, "D", List.of(s), null, null);
    }

    @Test
    void groupsTheIncludedSubjectsByGrade() {
        EntryRules rules = new EntryRules("", List.of(
                new EntryRules.Pathway("F4", List.of(new Condition(ConditionType.CSEE_MIN_PASSES, 4, "D", null, null, null),
                        subject("BASIC MATHEMATICS"), subject("BIOLOGY"), subject("CHEMISTRY"))),
                new EntryRules.Pathway("NVA", List.of(new Condition(ConditionType.PRIOR_AWARD, null, null, null, "NVA", 3)))));
        assertThat(EntryRulesText.routes(rules, false)).containsExactly(
                "four CSEE (Form Four) passes at D or above, including Basic Mathematics, Biology and Chemistry (D or above)",
                "holder of NVA Level III or above");
        assertThat(EntryRulesText.routes(rules, true).get(0)).endsWith("yakiwemo Basic Mathematics, Biology na Chemistry (daraja D au zaidi)");
    }
}
