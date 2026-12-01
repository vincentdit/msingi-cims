package tz.co.msingi.cims.notification;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CourseNamesTest {

    @Test
    void theAwardInFrontOfTheCourseIsLeftOut() {
        assertThat(CourseNames.course("Technician Certificate In Educational Management and Administration")).isEqualTo("Educational Management and Administration");
        assertThat(CourseNames.course("Basic Technician Certificate in Information Technology")).isEqualTo("Information Technology");
        assertThat(CourseNames.course("Ordinary Diploma in Clinical Medicine")).isEqualTo("Clinical Medicine");
        assertThat(CourseNames.course("Diploma in Accountancy")).isEqualTo("Accountancy");
        assertThat(CourseNames.course("Certificate in Nursing")).isEqualTo("Nursing");
        assertThat(CourseNames.course("NTA Level 4 Certificate in Laboratory Sciences")).isEqualTo("Laboratory Sciences");
        assertThat(CourseNames.course("National Vocational Award (Level 2) in Welding")).isEqualTo("Welding");
        assertThat(CourseNames.course("Bachelor Degree in Procurement")).isEqualTo("Procurement");
    }

    @Test
    void aNameWithoutAnAwardIsKept() {
        assertThat(CourseNames.course("Electrical Installation")).isEqualTo("Electrical Installation");
        assertThat(CourseNames.course("Diploma")).isEqualTo("Diploma");
        assertThat(CourseNames.course(null)).isEmpty();
    }
}
