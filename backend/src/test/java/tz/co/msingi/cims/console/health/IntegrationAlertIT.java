package tz.co.msingi.cims.console.health;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tz.co.msingi.cims.support.IntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Review R-9 (b407): a system failing more than a tenth of its calls is reported each morning, by college, to the operations address. */
@IntegrationTest
class IntegrationAlertIT {

    @Autowired IntegrationAlertJob job;
    @Autowired OpsAlertRecipients recipients;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void tidy() {
        jdbc.update("delete from integration_calls where reference = 'r9-test'");
        ReflectionTestUtils.setField(recipients, "opsEmail", "");
    }

    private void call(String system, String outcome, String detail) {
        jdbc.update("insert into integration_calls (tenant_id, system, operation, direction, mode, outcome, duration_ms, reference, detail)"
                + " values (null, ?, 'lookup', 'OUT', 'LIVE', ?, 120, 'r9-test', ?)", system, outcome, detail);
    }

    @Test
    void aSystemFailingOverATenthIsReportedToTheOperationsAddress() {
        ReflectionTestUtils.setField(recipients, "opsEmail", "ops@msingi.example, ops@msingi.example; second@msingi.example");
        assertThat(recipients.all()).extracting(OpsAlertRecipients.Recipient::email)
                .contains("ops@msingi.example", "second@msingi.example").doesNotHaveDuplicates();

        for (int i = 0; i < 6; i++) call("NIDA", "SUCCESS", null);
        for (int i = 0; i < 3; i++) call("NIDA", "FAILURE", "HTTP 503 from the NIDA service");
        call("HESLB", "SUCCESS", null);   // a healthy system is not reported

        IntegrationAlertJob.Report r = job.runNow();
        IntegrationAlertJob.Failing nida = r.failing().stream().filter(f -> f.health().system().equals("NIDA")).findFirst().orElseThrow();
        assertThat(nida.health().failures()).isGreaterThanOrEqualTo(3);
        assertThat(nida.colleges()).anySatisfy(c -> assertThat(c).startsWith("Msingi 3 of"));
        assertThat(r.failing()).noneMatch(f -> f.health().system().equals("HESLB") && f.health().failures() == 0);
        assertThat(r.sentTo()).isGreaterThanOrEqualTo(2);
        String body = IntegrationAlertJob.body(r.failing());
        assertThat(body).contains("NIDA national ID check: ").contains("HTTP 503 from the NIDA service").contains("By college: Msingi 3 of");
    }

    @Test
    void aSystemWithFewFailuresIsNotReported() {
        for (int i = 0; i < 30; i++) call("NHIF", "SUCCESS", null);
        call("NHIF", "FAILURE", "timeout");
        for (int i = 0; i < 3; i++) call("NHIF", "SUCCESS", null);   // the latest call succeeded: 1 of 34 is under a tenth
        assertThat(job.runNow().failing()).noneMatch(f -> f.health().system().equals("NHIF"));
    }
}
