package tz.co.msingi.cims.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** CIMS's own programme codes are found in any text, but not inside links or other identifiers (b99). */
class ProgrammeCodesTest {

    @Test
    void cimsCodesAreFoundInTextOnly() {
        assertThat(ProgrammeCodes.N_CODE.matcher("NDE055980E317C317AA86354CF · Basic Technician Certificate").find()).isTrue();
        assertThat(ProgrammeCodes.N_CODE.matcher("Fees 2026/2027 - NDE055980E317C317AA86354CF-2 year 1").find()).isTrue();
        assertThat(ProgrammeCodes.N_CODE.matcher("/p/NDE055980E317C317AA86354CF").find()).isFalse();
        assertThat(ProgrammeCodes.N_CODE.matcher("code=NDE055980E317C317AA86354CF").find()).isFalse();
        assertThat(ProgrammeCodes.N_CODE.matcher("XNDE055980E317C317AA86354CF").find()).isFalse();
        assertThat(ProgrammeCodes.N_CODE.matcher("de055980e317c317aa86354cf1234567890abcde").find()).isFalse();
        assertThat(ProgrammeCodes.scrub("short")).isEqualTo("short");
    }
}
