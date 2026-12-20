package tz.co.msingi.cims.registry.nactvet;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** b426: students brought in from an earlier year's NACTVET list come in at the year they are in today, or as finished. */
class YearNowTest {

    private static final LocalDate DEC_2026 = LocalDate.of(2026, 12, 20);

    @Test
    void aOneYearCertificateOnTheListOfThreeYearsAgoHasFinished() {
        assertThat(NactvetNumberService.yearNow(1, 1, 2023, 9, DEC_2026)).containsExactly(1, 1);
    }

    @Test
    void theCurrentListKeepsTheYearNactvetGives() {
        assertThat(NactvetNumberService.yearNow(2, 3, 2026, 9, DEC_2026)).containsExactly(2, 0);
    }

    @Test
    void aDiplomaStudentInTheFirstYearTwoYearsAgoIsInTheThirdYearNow() {
        assertThat(NactvetNumberService.yearNow(1, 3, 2024, 9, DEC_2026)).containsExactly(3, 0);
    }

    @Test
    void beforeTheIntakeMonthTheYearHasNotTurned() {
        // the March intake of 2026/2027 has not begun in February 2027: still the year the list began
        assertThat(NactvetNumberService.yearNow(1, 2, 2026, 3, LocalDate.of(2027, 2, 1))).containsExactly(1, 0);
    }
}
