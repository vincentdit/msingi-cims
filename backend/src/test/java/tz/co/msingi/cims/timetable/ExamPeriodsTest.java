package tz.co.msingi.cims.timetable;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** b298: which semester an examination key date belongs to, read from its title. */
class ExamPeriodsTest {

    @Test
    void aTitleThatNamesSemestersBelongsToThoseOnly() {
        assertThat(ExamPeriods.names("Semester I and II examinations", 1)).isTrue();
        assertThat(ExamPeriods.names("Semester I and II examinations", 2)).isTrue();
        assertThat(ExamPeriods.names("Agriculture: Semester I examinations", 2)).isFalse();
        assertThat(ExamPeriods.names("Agriculture: Semester II examinations", 1)).isFalse();
        assertThat(ExamPeriods.names("Agriculture: Semester II examinations", 2)).isTrue();
        assertThat(ExamPeriods.names("Semester II and Semester I examinations for 2026/2027 March and September intakes", 1)).isTrue();
        assertThat(ExamPeriods.names("Semester 2 written test 1", 2)).isTrue();
        assertThat(ExamPeriods.names("Continuation and completion of scheduled semester examinations", 2)).isTrue();
        assertThat(ExamPeriods.names("Agriculture: Semester II written test 1 (NTA 4 and 5)", 1)).isFalse();
    }
}
