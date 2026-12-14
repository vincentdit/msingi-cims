package tz.co.msingi.cims.admission.eligibility;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tz.co.msingi.cims.academic.service.NactvetEntryRules;

/** b331: an NTA award counts for an Ordinary Diploma only in the programmes NACTVET names, with its minimum GPA (STIMAT's catalogue). */
class AwardProgrammeRoutesTest {

    private final EligibilityEngine engine = new EligibilityEngine();
    private static final Map<String, List<String>> CATALOGUE = Map.of(
            "TC0017", List.of("Technician Certificate In Agriculture Production"),
            "TC0014", List.of("Technician Certificate In Records, Archives and Information Management"));

    private static EntryRules rules(String text, String routes) {
        return NactvetEntryRules.derive(text, null, JsonMapper.builder().build().readTree(routes),
                code -> CATALOGUE.getOrDefault(code, List.of())).orElseThrow();
    }

    private static EligibilityEngine.Qualification award(int level, String programme, String gpa) {
        return new EligibilityEngine.Qualification("NTA", level, true, List.of(), null, programme, gpa == null ? null : new BigDecimal(gpa));
    }

    private static final EntryRules AGRICULTURE = rules("Holders of Technician Certificate (NTA Level 5) in Agriculture Production.",
            "[{\"priority\": 1, \"exam_type\": 8, \"minimum_GPA\": \"2.0\", \"programme_dip_code\": \"TC0017\", \"programme_dip_name\": \"AGRICULTURE\"}]");
    private static final EntryRules COMMUNITY = rules(
            "Holders of Technician Certificate (NTA Level 5) in Community Development or Technician Certificate (NTA Level 5) in Social Work",
            "[{\"minimum_GPA\": \"2.0\", \"programme_dip_code\": \"TC0048\", \"programme_dip_name\": \"DEVELOPMENT PLANNING\"},"
                    + "{\"minimum_GPA\": \"2.0\", \"programme_dip_code\": \"TC0053\", \"programme_dip_name\": \"Community Development\"}]");
    private static final EntryRules RECORDS = rules("Holders of Technician Certificate (NTA Level 5) in Records, Archives and Information Management",
            "[{\"minimum_GPA\": \"2.0\", \"programme_dip_code\": \"TC0014\", \"programme_dip_name\": \"RECORDS MANAGEMENTS\"}]");
    private static final EntryRules BUSINESS = rules("Holders of  Technician Certificate (NTA Level 5) in Business Administration",
            "[{\"minimum_GPA\": \"2.0\", \"programme_dip_code\": \"TC0012\", \"programme_dip_name\": \"BUSINESS-BUSINESS ADMINISTRATION\"}]");

    private boolean eligible(EntryRules r, EligibilityEngine.Qualification... q) {
        return engine.evaluate("NTA", 6, r, List.of(q)).eligible();
    }

    @Test
    void theAwardMustBeInAProgrammeNactvetNames() {
        var agriculture = award(5, "Technician Certificate in Agriculture Production", "3.1");
        var community = award(5, "TECHNICIAN CERTIFICATE IN COMMUNITY DEVELOPMENT", "2.8");
        var social = award(5, "Technician Certificate in Social Work", "2.5");
        var records = award(5, "Technician Certificate in Records Management", "2.4");
        var business = award(5, "Technician Certificate in Business Administration", "2.4");

        assertThat(eligible(AGRICULTURE, agriculture)).isTrue();
        assertThat(eligible(AGRICULTURE, community)).isFalse();
        assertThat(eligible(COMMUNITY, community)).isTrue();
        assertThat(eligible(COMMUNITY, social)).isTrue();
        assertThat(eligible(COMMUNITY, agriculture)).isFalse();
        assertThat(eligible(RECORDS, records)).isTrue();
        assertThat(eligible(RECORDS, community)).isFalse();
        assertThat(eligible(BUSINESS, business)).isTrue();
        assertThat(eligible(BUSINESS, agriculture)).isFalse();
    }

    @Test
    void theGpaMustReachNactvetsMinimum() {
        assertThat(eligible(AGRICULTURE, award(5, "Technician Certificate in Agriculture Production", "1.9"))).isFalse();
        assertThat(eligible(AGRICULTURE, award(5, "Technician Certificate in Agriculture Production", "2.0"))).isTrue();
        var r = engine.evaluate("NTA", 6, AGRICULTURE, List.of(award(5, "Technician Certificate in Agriculture Production", "1.9")));
        var c = r.pathways().get(0).conditions().get(0);
        assertThat(c.requirement()).isEqualTo("NTA Level 5 award in Agriculture Production with a GPA of 2.0 or above");
        assertThat(c.found()).isEqualTo("NTA Level 5 in Technician Certificate in Agriculture Production, GPA 1.9");
    }

    @Test
    void anAwardWithNoProgrammeDoesNotCount() {
        assertThat(eligible(AGRICULTURE, award(5, null, "3.0"))).isFalse();
    }

    /** b344: another award the office gave NACTVET's code (BT0011, INFORMATION TECHNOLOGY (IT)) matches a route naming that code. */
    @Test
    void anAwardCodeMatchesTheRouteThatNamesIt() {
        EntryRules ict = rules("Holders of Basic Technician Certificate (NTA Level 4) in Information Technology",
                "[{\"minimum_GPA\": \"2.0\", \"programme_dip_code\": \"BT0011\", \"programme_dip_name\": \"INFORMATION TECHNOLOGY (IT)\"}]");
        var byCode = new EligibilityEngine.Qualification("NTA", 4, true, List.of(), null, "Certificate in Computer Studies", new BigDecimal("3.0"), "BT0011");
        var otherCode = new EligibilityEngine.Qualification("NTA", 4, true, List.of(), null, "Certificate in Computer Studies", new BigDecimal("3.0"), "BT0017");
        assertThat(engine.evaluate("NTA", 5, ict, List.of(byCode)).eligible()).isTrue();
        assertThat(engine.evaluate("NTA", 5, ict, List.of(otherCode)).eligible()).isFalse();
    }
}
