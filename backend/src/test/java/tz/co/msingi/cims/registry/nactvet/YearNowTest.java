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

    @Test
    void aMarchListsYearRunsFromMarchToFebruary() {
        // b480: NACTVET's 2025/2026 March list is March 2025 to February 2026: in December 2026 its NTA4 student of a one-level
        // programme has finished, one of a two-year programme is in year 2, a three-year diploma student is in year 2
        assertThat(NactvetNumberService.yearNow(1, 1, 2025, 3, DEC_2026)).containsExactly(1, 1);
        assertThat(NactvetNumberService.yearNow(1, 2, 2025, 3, DEC_2026)).containsExactly(2, 0);
        assertThat(NactvetNumberService.yearNow(1, 3, 2025, 3, DEC_2026)).containsExactly(2, 0);
        // the 2026/2027 March list is the current year in December 2026
        assertThat(NactvetNumberService.yearNow(1, 1, 2026, 3, DEC_2026)).containsExactly(1, 0);
    }
}
