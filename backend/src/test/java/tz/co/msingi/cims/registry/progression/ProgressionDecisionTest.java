package tz.co.msingi.cims.registry.progression;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.exams.ResultSheetService.FailedModule;
import tz.co.msingi.cims.exams.ResultSheetService.FinalSemester;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** b322: year-end progression from confirmed results, and the modules a student carries over until passed. */
class ProgressionDecisionTest {

    static final Long P = 7L, Y1 = 1L, Y2 = 2L;
    static final FailedModule M3 = new FailedModule(103L, "ITU 04103", "CORE", new BigDecimal("10"));
    static final FailedModule M5 = new FailedModule(205L, "ITU 04205", "CORE", new BigDecimal("8"));

    static FinalSemester sem(Long ay, int no, int year, String decision, List<FailedModule> failed, Long... passed) {
        LocalDate start = ay.equals(Y1) ? LocalDate.of(2026, 9, 1) : LocalDate.of(2027, 9, 1);
        return new FinalSemester(ay * 10 + no, ay, start, ay.equals(Y1) ? "2026/2027" : "2027/2028", (short) no, P, (short) year, decision, failed, Set.of(passed));
    }

    @Test
    void passedOrCarryingOverMovesUpWithTheFailedModules() {
        var fs = List.of(sem(Y1, 1, 1, "CARRY_OVER", List.of(M3)), sem(Y1, 2, 1, "PASS", List.of()));
        var o = ProgressionService.decide(fs, (short) 1, P, 4, null);
        assertThat(o.kind()).isEqualTo("MOVES");
        assertThat(o.toYear()).isEqualTo((short) 2);
        assertThat(o.carried()).containsExactly(M3);
        assertThat(o.reason()).isEqualTo("Moves to year 2, carrying 1 module(s)");
        assertThat(ProgressionService.carried(fs)).singleElement().satisfies(c -> {
            assertThat(c.semesterNo()).isEqualTo((short) 1);                // taken again in a first semester
            assertThat(c.failedIn()).isEqualTo("2026/2027");
        });
    }

    @Test
    void aCarriedModulePassedLaterIsNoLongerCarried() {
        var fs = List.of(sem(Y1, 1, 1, "CARRY_OVER", List.of(M3)), sem(Y1, 2, 1, "PASS", List.of()),
                sem(Y2, 1, 2, "CARRY_OVER", List.of(M5), 103L), sem(Y2, 2, 2, "PASS", List.of()));
        assertThat(ProgressionService.carried(fs)).extracting(c -> c.module().code()).containsExactly("ITU 04205");
        // the final year of a two-year programme: finished, still carrying one
        var o = ProgressionService.decide(fs, (short) 2, P, 4, null);
        assertThat(o.kind()).isEqualTo("COMPLETED");
        assertThat(o.reason()).isEqualTo("Finished the final year, still carrying 1 module(s)");
    }

    @Test
    void repeatStaysAndPendingExaminationsOrMissingResultsHold() {
        assertThat(ProgressionService.decide(List.of(sem(Y1, 1, 1, "PASS", List.of()), sem(Y1, 2, 1, "REPEAT", List.of())), (short) 1, P, 4, null).kind())
                .isEqualTo("REPEATS");
        var held = ProgressionService.decide(List.of(sem(Y1, 1, 1, "PASS", List.of())), (short) 1, P, 4, null);
        assertThat(held.kind()).isEqualTo("HELD");
        assertThat(held.reason()).isEqualTo("Semester 2 of year 1 has no confirmed result yet");
        assertThat(ProgressionService.decide(List.of(sem(Y1, 1, 1, "PASS", List.of()), sem(Y1, 2, 1, "SUPPLEMENTARY", List.of())), (short) 1, P, 4, null)
                .reason()).isEqualTo("Semester 2: supplementary examinations still to sit");
        assertThat(ProgressionService.decide(List.of(sem(Y1, 1, 1, "DISCONTINUE", List.of()), sem(Y1, 2, 1, "PASS", List.of())), (short) 1, P, 4, null)
                .kind()).isEqualTo("HELD");
        // a one-semester programme finishes after its only semester; no results at all: nothing to do
        assertThat(ProgressionService.decide(List.of(sem(Y1, 1, 1, "PASS", List.of())), (short) 1, P, 1, null).kind()).isEqualTo("COMPLETED");
        assertThat(ProgressionService.decide(List.of(), (short) 1, P, 4, null).kind()).isEqualTo("NONE");
        // results of another programme (an earlier NTA level) do not count
        assertThat(ProgressionService.decide(List.of(sem(Y1, 1, 1, "PASS", List.of())), (short) 1, 99L, 2, null).kind()).isEqualTo("NONE");
    }
}
