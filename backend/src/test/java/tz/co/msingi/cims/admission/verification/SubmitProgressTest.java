package tz.co.msingi.cims.admission.verification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** b169: the progress of a submission to NACTVET, in per cent, kept per college and window. */
class SubmitProgressTest {

    @Test
    void showsThePerCentSentAndForgetsTheSubmissionWhenItEnds() {
        SubmitProgress p = new SubmitProgress();
        assertThat(p.of(1L, 3L).active()).isFalse();
        p.start(1L, 3L, 195, 11);
        assertThat(p.of(1L, 3L).active()).isTrue();
        assertThat(p.of(1L, 3L).percent()).isZero();
        p.at(1L, 3L, 60, 4, "Technician Certificate in Pharmaceutical Sciences");
        SubmitProgress.Progress now = p.of(1L, 3L);
        assertThat(now.percent()).isEqualTo(30);                       // 60 of 195
        assertThat(now.part()).isEqualTo(4);
        assertThat(now.parts()).isEqualTo(11);
        assertThat(now.programme()).isEqualTo("Technician Certificate in Pharmaceutical Sciences");
        assertThat(p.of(2L, 3L).active()).isFalse();                    // another college's window 3 is another submission
        p.at(1L, 3L, 195, 11, "Ordinary Diploma in Educational Management and Administration");
        assertThat(p.of(1L, 3L).percent()).isEqualTo(100);
        p.finish(1L, 3L);
        assertThat(p.of(1L, 3L).active()).isFalse();
    }
}
