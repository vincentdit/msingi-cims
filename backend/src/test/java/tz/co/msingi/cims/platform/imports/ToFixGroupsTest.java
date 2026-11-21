package tz.co.msingi.cims.platform.imports;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** b129: the reasons of the eligibility check read as the same kinds of problem as on Selected by other bodies. */
class ToFixGroupsTest {

    @Test
    void reasonsFallIntoTheirGroups() {
        assertThat(ToFixWorkbook.group("Form Four found at NECTA as S0101/0085 (2014), not S0101/0085 (2015): corrected").name()).isEqualTo("Corrected by CIMS");
        assertThat(ToFixWorkbook.group("NECTA has no Form Four results for S0101/0000 (2015)").name()).isEqualTo("Form Four not at NECTA");
        assertThat(ToFixWorkbook.group("NECTA has no teacher results for E0545/0001 under GATCE, GATSCEE, DSEE or DTE").name())
                .isEqualTo("Teacher certificate not at NECTA");
        assertThat(ToFixWorkbook.group("NECTA could not be reached: try again").name()).isEqualTo("NECTA or NACTVET not reachable");
        assertThat(ToFixWorkbook.group("Needs four passes in O-level").name()).isEqualTo("Entry requirements not met");
    }

    @Test
    void whatToFixSaysEachReasonAndHowToFixItOnce() {
        var a = new ToFixWorkbook.App("TPC/APP/2026/000001", "Asha Mwinyi", "S0101/0000/2015", "NOT_ELIGIBLE",
                "NECTA has no Form Four results for S0101/0000 (2015) · Needs four passes", "SELECTED", "IMP-2026-0001");
        String t = ToFixWorkbook.toFix(a);
        assertThat(t).contains("• NECTA has no Form Four results", "→ Check the Form Four index number", "• Needs four passes");
        assertThat(ToFixWorkbook.status(a)).isEqualTo("Not eligible");
        assertThat(ToFixWorkbook.status(null)).isEqualTo("Not found in CIMS");
        assertThat(ToFixWorkbook.toFix(new ToFixWorkbook.App("r", "n", "i", null, null, "SELECTED", "f"))).startsWith("Check eligibility");
    }
}
