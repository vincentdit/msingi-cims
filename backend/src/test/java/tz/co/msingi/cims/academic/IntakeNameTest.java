package tz.co.msingi.cims.academic;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.academic.domain.Intake;

/** b326: an intake's year is the academic year, never part of its name. */
class IntakeNameTest {

    @Test
    void theYearIsTakenOutOfTheName() {
        assertThat(Intake.cleanName("September 2026")).isEqualTo("September");
        assertThat(Intake.cleanName("2026/2027 September Intake")).isEqualTo("September Intake");
        assertThat(Intake.cleanName("September (2026)")).isEqualTo("September");
        assertThat(Intake.cleanName("Sept 2026/27")).isEqualTo("Sept");
        assertThat(Intake.cleanName(" March ")).isEqualTo("March");
        assertThat(Intake.cleanName("2026")).isEqualTo("2026");
    }
}
