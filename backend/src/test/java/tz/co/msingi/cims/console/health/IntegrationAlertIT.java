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
    @Autowired tz.co.msingi.cims.support.TestData data;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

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

    /** b437 (review N-14): the colleges' e-mail is in the morning report when over a tenth failed, by college, with the last error. */
    @Test
    void collegesEmailFailingOverATenthIsReported() {
        String code = "E" + java.util.UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        var inst = data.institution(code, java.math.BigDecimal.ZERO);
        tz.co.msingi.cims.platform.tenancy.TenantContext.runAs(inst.info(), () -> tx.executeWithoutResult(t -> {
            for (int i = 0; i < 3; i++) jdbc.update("insert into email_messages (tenant_id, to_address, kind, subject, body, status, sent_at)"
                    + " values (?, 'a@example.tz', 'EVENT', 'Offer', 'x', 'SENT', now())", inst.tenant().getId());
            for (int i = 0; i < 2; i++) jdbc.update("insert into email_messages (tenant_id, to_address, kind, subject, body, status, error)"
                    + " values (?, 'b@example.tz', 'EVENT', 'Offer', 'x', 'FAILED', '550 5.7.1 Message rejected: SPF check failed')", inst.tenant().getId());
        }));
        IntegrationAlertJob.Report r = job.runNow();
        assertThat(r.email().colleges()).contains(code + " 2 of 5"); // whether it is sent depends on all colleges together: over a tenth failed
        assertThat(new IntegrationAlertJob.Email(3, 2, java.util.List.of(), null).failing()).isTrue();
        assertThat(new IntegrationAlertJob.Email(30, 2, java.util.List.of(), null).failing()).isFalse();
        String body = IntegrationAlertJob.body(r.failing(), r.email());
        assertThat(body).contains("E-mail from the colleges: ").contains(code + " 2 of 5").contains("SPF check failed");
    }

    @Test
    void aSystemWithFewFailuresIsNotReported() {
        for (int i = 0; i < 30; i++) call("NHIF", "SUCCESS", null);
        call("NHIF", "FAILURE", "timeout");
        for (int i = 0; i < 3; i++) call("NHIF", "SUCCESS", null);   // the latest call succeeded: 1 of 34 is under a tenth
        assertThat(job.runNow().failing()).noneMatch(f -> f.health().system().equals("NHIF"));
    }
}
