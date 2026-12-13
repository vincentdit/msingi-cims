package tz.co.msingi.cims.academic.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tz.co.msingi.cims.admission.eligibility.EntryRules;

import static org.assertj.core.api.Assertions.assertThat;

/** b162: NACTVET's published entry requirements read into routes. */
class NactvetEntryRulesTest {

    private static String routes(String text) {
        EntryRules r = NactvetEntryRules.derive(text, null, null).orElseThrow();
        StringBuilder sb = new StringBuilder();
        for (var p : r.pathways()) {
            sb.append(p.label()).append(':');
            for (var c : p.conditions()) {
                sb.append(' ').append(c.type()).append(c.count() == null ? "" : "=" + c.count()).append(c.minGrade() == null ? "" : "/" + c.minGrade())
                        .append(c.subjects() == null ? "" : c.subjects()).append(c.family() == null ? "" : c.family() + c.minLevel());
            }
            sb.append(" | ");
        }
        return sb.toString();
    }

    @Test
    void nactvetsWordsBecomeRoutes() {
        assertThat(routes("CSEE with four passes")).isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D | ");
        assertThat(routes("Certificate of Secondary Education Examination (CSEE) with at least four (4) passes including Basic Mathematics and English Language"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=1/D[BASIC MATHEMATICS] CSEE_SUBJECT=1/D[ENGLISH LANGUAGE] | ");
        assertThat(routes("Holders of CSEE with four passes including any two of Physics, Chemistry or Biology"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=2/D[BIOLOGY, CHEMISTRY, PHYSICS] | ");
        assertThat(routes("Holders of Basic Technician Certificate (NTA Level 4) in Diagnostic Radiography"))
                .isEqualTo("NTA Level 4 holders in the programmes NACTVET names: PRIOR_AWARD[DIAGNOSTIC RADIOGRAPHY]NTA4 | ");
        assertThat(routes("CSEE with four passes or NVA Level III"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D | NVA Level 3 holders: PRIOR_AWARDNVA3 | ");
        // b163: as NACTVET writes it for TEAPCT's ICT certificate
        assertThat(routes("Holders of Certificate of Secondary Education Examination (CSEE) with four (4) Passes in non-religious Subjects or Holders of "
                + "National Vocational Award (NVA III) with Certificate of Secondary Education Examination (CSEE)."))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D | NVA Level 3 holders: PRIOR_AWARDNVA3 | ");
        assertThat(routes("ACSEE with one principal pass and one subsidiary")).isEqualTo("Form Six (ACSEE): ACSEE_MIN_PRINCIPAL_PASSES=1/E | ");
        assertThat(routes("Holders of Grade IIIA Teacher Certificate with CSEE")).contains("Grade IIIA teacher certificate: TEACHER_AWARD");
        // the text itself is what applicants read
        assertThat(NactvetEntryRules.derive("CSEE with four passes", null, null).orElseThrow().summary()).isEqualTo("CSEE with four passes");
    }

    @Test
    void subjectListsThatAreAChoiceAreReadAsOne() {
        // b312: "two of which", "any two", "passes in [a list]", and a list longer than the passes asked for
        assertThat(routes("Holders of CSEE with at least four (4) passes, two of which must be in Biology, Chemistry, Physics, Basic Mathematics, Geography, Agriculture or Nutrition"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=2/D[BASIC MATHEMATICS, BIOLOGY, CHEMISTRY, PHYSICS, GEOGRAPHY, AGRICULTURE, FOOD AND HUMAN NUTRITION] | ");
        assertThat(routes("CSEE with four passes in Biology, Chemistry, Physics, Basic Mathematics, Geography, Agriculture and Nutrition"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=4/D[BASIC MATHEMATICS, BIOLOGY, CHEMISTRY, PHYSICS, GEOGRAPHY, AGRICULTURE, FOOD AND HUMAN NUTRITION] | ");
        assertThat(routes("CSEE with four passes including Basic Mathematics, Biology, Chemistry, Physics, Geography, Agriculture and Nutrition"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=1/D[BASIC MATHEMATICS, BIOLOGY, CHEMISTRY, PHYSICS, GEOGRAPHY, AGRICULTURE, FOOD AND HUMAN NUTRITION] | ");
        // b314: as NACTVET writes it for STIMAT's agriculture certificate
        assertThat(routes("Holders of Certificate of Secondary Education Examination (CSEE) with at least Four (4) passes in non-religious subjects including two passes in "
                + "Biology, Chemistry, Physics/ Engineering Sciences, Basic Mathematics, Nutrition, Agriculture Science and Geography. A pass in English Language will be an "
                + "added advantage. OR National Vocational Award (NVA) Level III in Agriculture  with a  Certificate of Secondary Education Examination (CSEE)."))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=2/D[BASIC MATHEMATICS, BIOLOGY, CHEMISTRY, PHYSICS, GEOGRAPHY, AGRICULTURE, FOOD AND HUMAN NUTRITION] | "
                        + "NVA Level 3 holders: PRIOR_AWARDNVA3 | ");
        assertThat(routes("CSEE with four passes including two science subjects among Biology, Chemistry and Physics"))
                .isEqualTo("Form Four (CSEE): CSEE_MIN_PASSES=4/D CSEE_SUBJECT=2/D[BIOLOGY, CHEMISTRY, PHYSICS] | ");
    }

    @Test
    void nactvetsNtaRoutesCountAndNothingTestableIsEmpty() {
        var nta = JsonMapper.builder().build().readTree("[{\"programme_dip_name\":\"X\",\"programme_dip_code\":\"BT0064\",\"minimum_GPA\":\"2.0\"}]");
        assertThat(NactvetEntryRules.derive("Holders of a relevant certificate", null, nta).orElseThrow().pathways().get(0).conditions().get(0).minLevel()).isEqualTo(4);
        assertThat(NactvetEntryRules.derive("As approved by the Governing Board", null, null)).isEmpty();
        assertThat(NactvetEntryRules.derive(null, null, null)).isEmpty();
    }
}
