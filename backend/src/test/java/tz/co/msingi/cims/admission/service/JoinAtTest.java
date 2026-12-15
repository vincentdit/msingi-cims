package tz.co.msingi.cims.admission.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** b383: the level of an Ordinary Diploma (NTA 4, 5, 6) an applicant is shown and joins at. */
class JoinAtTest {

    static final List<Integer> DIPLOMA = List.of(4, 5, 6);

    static Integer pick(Set<Integer> eligible, Set<Integer> allowed) {
        return ApplicationService.pick(DIPLOMA, eligible::contains, allowed::contains);
    }

    @Test
    void theHighestLevelTheyMeetAndMayJoinComesFirst() {
        assertThat(pick(Set.of(4, 5), Set.of(4, 5))).isEqualTo(5);
        assertThat(pick(Set.of(4), Set.of(4))).isEqualTo(4);   // a Form Four leaver
    }

    @Test
    void anNtaLevel5HolderOutsideTheFieldSeesTheLevel6YearWithItsReasons() {
        // meets the NTA 4 requirements (Form Four), may only join at NTA 6, does not hold the right Technician Certificate:
        // shown the NTA 6 year (and why not), not the NTA 4 year that is hidden as "another level"
        assertThat(pick(Set.of(4), Set.of(6))).isEqualTo(6);
    }

    @Test
    void withoutAnyLevelTheyMayJoinTheyQualifyForComesNextThenTheFirst() {
        assertThat(pick(Set.of(4), Set.of())).isEqualTo(4);
        assertThat(pick(Set.of(), Set.of())).isEqualTo(4);
        assertThat(ApplicationService.pick(List.of(5), x -> false, x -> false)).isEqualTo(5);
    }
}
