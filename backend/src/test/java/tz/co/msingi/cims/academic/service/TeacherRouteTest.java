package tz.co.msingi.cims.academic.service;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.admission.eligibility.EntryRules;

import static org.assertj.core.api.Assertions.assertThat;

/** b124: the teacher route read from NACTVET's entry requirements. */
class TeacherRouteTest {

    private static EntryRules.Condition only(String text) {
        return ProgrammeNactvetLink.teacherRoute(text).orElseThrow().conditions().get(0);
    }

    @Test
    void gradeIiiaHoldersGetTheCertificateRoute() {
        EntryRules.Condition c = only("Holder of Grade IIIA Teacher Certificate with at least four passes in CSEE");
        assertThat(c.type()).isEqualTo(EntryRules.ConditionType.TEACHER_AWARD);
        assertThat(c.subjects()).containsExactly("GATCE", "GATSCEE");
        assertThat(c.minGrade()).isEqualTo("PASS");
        assertThat(ProgrammeNactvetLink.teacherRoute("Grade III A certificate").orElseThrow().label()).isEqualTo("Grade IIIA teacher certificate");
    }

    @Test
    void theDivisionAndDiplomasAreRead() {
        assertThat(only("Grade IIIA teacher certificate with a Credit").minGrade()).isEqualTo("CREDIT");
        EntryRules.Condition d = only("Diploma in Secondary Education or Diploma in Teacher Education");
        assertThat(d.subjects()).containsExactly("DSEE", "DTE");
        assertThat(ProgrammeNactvetLink.teacherRoute("GATCE or DSEE holders").orElseThrow().label()).isEqualTo("Teacher certificate or diploma");
    }

    @Test
    void otherRequirementsHaveNoTeacherRoute() {
        assertThat(ProgrammeNactvetLink.teacherRoute("Four passes in CSEE at grade A to D including Basic Mathematics")).isEmpty();
        assertThat(ProgrammeNactvetLink.teacherRoute(null)).isEmpty();
    }
}
