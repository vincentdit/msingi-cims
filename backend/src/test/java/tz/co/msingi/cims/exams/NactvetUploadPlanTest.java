package tz.co.msingi.cims.exams;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.exams.ModuleResult.Remark;
import tz.co.msingi.cims.exams.ResultSheetService.UploadLine;
import tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload;
import tz.co.msingi.cims.registry.semester.ModuleRegistration.Attempt;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** b129: which of NACTVET's exams uploads each module goes with. */
class NactvetUploadPlanTest {

    private static final Map<Long, String> REG = Map.of(1L, "NS0001/0001/2025", 2L, "NS0001/0002/2025", 3L, "");

    private static BigDecimal d(String s) {
        return s == null ? null : new BigDecimal(s);
    }

    private static UploadLine line(long student, String module, Attempt a, Resit.Kind resit, String ca, String se, Remark first, Remark remark) {
        return new UploadLine(student, module, a, resit, d(ca), d(se), first, remark);
    }

    @Test
    void theSemesterSheetSendsFirstSittingsAndRepeatsAndKeepsTheAbsentForLater() {
        var plan = NactvetResultsService.plan(ResultSheet.Round.MAIN, List.of(
                line(1, "ITU04101", Attempt.FIRST, null, "28", "42", Remark.PASS, Remark.PASS),
                line(1, "ITU04102", Attempt.REPEAT, null, "30", "35", Remark.PASS, Remark.PASS),
                line(2, "ITU04101", Attempt.FIRST, null, "20", null, Remark.ABSENT, Remark.ABSENT),
                line(2, "ITU04102", Attempt.FIRST, null, "25", null, Remark.INCOMPLETE, Remark.INCOMPLETE),
                line(3, "ITU04101", Attempt.FIRST, null, "25", "30", Remark.PASS, Remark.PASS)), REG);
        assertThat(plan.uploads()).containsOnlyKeys(Upload.SEMESTER, Upload.REPEAT);
        assertThat(plan.uploads().get(Upload.SEMESTER)).hasSize(1);
        var m = plan.uploads().get(Upload.SEMESTER).get(0).results().get(0);
        assertThat(m.ca()).isEqualByComparingTo("28");
        assertThat(m.se()).isEqualByComparingTo("42");
        assertThat(plan.left()).extracting(x -> x.get("reason")).anyMatch(r -> r.contains("absent"))
                .anyMatch(r -> r.contains("no examination (SE) mark")).anyMatch(r -> r.contains("No registration number"));
    }

    @Test
    void theResitSheetSendsSupplementaryAbsentAndIncomplete() {
        var plan = NactvetResultsService.plan(ResultSheet.Round.RESIT, List.of(
                line(1, "ITU04101", Attempt.FIRST, null, "28", "42", Remark.PASS, Remark.PASS),
                line(1, "ITU04103", Attempt.FIRST, Resit.Kind.SUPPLEMENTARY, "20", "30", Remark.FAIL, Remark.PASS),
                line(2, "ITU04101", Attempt.FIRST, Resit.Kind.SPECIAL, "20", "40", Remark.ABSENT, Remark.PASS),
                line(2, "ITU04102", Attempt.FIRST, Resit.Kind.SPECIAL, "25", "33", Remark.INCOMPLETE, Remark.PASS)), REG);
        assertThat(plan.uploads()).containsOnlyKeys(Upload.SUPPLEMENTARY, Upload.ABSENT, Upload.INCOMPLETE);
        assertThat(plan.uploads().get(Upload.SUPPLEMENTARY).get(0).results().get(0).ca()).isNull();
        assertThat(plan.uploads().get(Upload.ABSENT).get(0).results().get(0).ca()).isEqualByComparingTo("20");
        assertThat(plan.left()).isEmpty();
    }
}
