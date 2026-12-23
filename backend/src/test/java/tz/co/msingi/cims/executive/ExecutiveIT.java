package tz.co.msingi.cims.executive;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** b147: the executives module - the Principal role, the dashboard and the year's targets. */
@IntegrationTest
class ExecutiveIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    AdmissionScenario s;
    TestData.Institution inst;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "E" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "principal", Role.PRINCIPAL);
        data.staff(inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
    }

    @Test
    void thePrincipalSeesTheFiguresSetsTargetsAndAllThatManagementSees() throws Exception {
        String principal = s.staffToken("principal"), viewer = s.staffToken("viewer"), lecturer = s.staffToken("lecturer");
        s.call(get("/api/executive"), lecturer, null).andExpect(status().isForbidden());
        // the Principal sees all that Management sees
        s.call(get("/api/dashboard/overview"), principal, null).andExpect(status().isOk());

        JsonNode d = s.body(s.call(get("/api/executive"), principal, null).andExpect(status().isOk()));
        assertThat(d.get("kpis")).hasSize(ExecutiveService.KPIS.size());
        assertThat(d.get("canSetTargets").asBoolean()).isTrue();
        assertThat(d.get("targetsSet").asInt()).isZero();
        long year = d.at("/year/id").asLong();
        assertThat(d.get("kpis").get(0).get("status").asString()).isEqualTo("NONE");

        // targets: Management sees them but does not set them; a percentage is at most 100
        String body = "[{\"kpi\":\"STUDENTS\",\"target\":1,\"note\":\"Strategic plan 1.1\"},{\"kpi\":\"OUTSTANDING\",\"target\":0},{\"kpi\":\"PASS_RATE\",\"target\":80}]";
        s.call(put("/api/executive/targets?academicYearId=" + year), viewer, body).andExpect(status().isForbidden());
        s.call(put("/api/executive/targets?academicYearId=" + year), principal, "[{\"kpi\":\"PASS_RATE\",\"target\":120}]")
                .andExpect(jsonPath("$.code").value("INVALID_TARGET"));
        s.call(put("/api/executive/targets?academicYearId=" + year), principal, "[{\"kpi\":\"NOPE\",\"target\":1}]")
                .andExpect(jsonPath("$.code").value("INVALID_TARGET"));
        d = s.body(s.call(put("/api/executive/targets?academicYearId=" + year), principal, body).andExpect(status().isOk()));
        assertThat(d.get("targetsSet").asInt()).isEqualTo(3);
        JsonNode students = null;
        for (JsonNode k : d.get("kpis")) if ("STUDENTS".equals(k.get("key").asString())) students = k;
        assertThat(students.get("note").asString()).isEqualTo("Strategic plan 1.1");
        assertThat(students.get("target").decimalValue()).isEqualByComparingTo("1");
        // an empty target removes it
        d = s.body(s.call(put("/api/executive/targets?academicYearId=" + year), principal, "[{\"kpi\":\"STUDENTS\",\"target\":null}]"));
        assertThat(d.get("targetsSet").asInt()).isEqualTo(2);
        assertThat(s.body(s.call(get("/api/executive"), viewer, null)).get("canSetTargets").asBoolean()).isFalse();
    }

    /** b444: a school tracks pupils, and has no accredited places or NACTVET standards. */
    @Test
    void aSchoolSeesASchoolsFigures() throws Exception {
        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        String principal = s.staffToken("principal");
        JsonNode d = s.body(s.call(get("/api/executive"), principal, null).andExpect(status().isOk()));
        List<String> keys = new java.util.ArrayList<>(), labels = new java.util.ArrayList<>();
        for (JsonNode k : d.get("kpis")) { keys.add(k.get("key").asString()); labels.add(k.get("label").asString()); }
        assertThat(keys).doesNotContain("INTAKE_RATE", "STANDARDS_MET").contains("STUDENTS", "PASS_RATE", "COLLECTION_RATE");
        assertThat(labels).contains("Pupils", "New pupils", "Girls").doesNotContain("NACTVET standards met", "Places filled");
        // b459: a school's applicants are its requests for places, not an admission window's applications
        assertThat(labels).contains("Requests for places");
        for (JsonNode k : d.get("kpis")) if (k.get("key").asString().equals("APPLICANTS")) assertThat(k.get("actual").asInt()).isZero();
        assertThat(s.body(s.call(get("/api/executive/kpis"), principal, null)).size()).isEqualTo(keys.size());
        jdbc.update("update tenants set institution_type = 'COLLEGE' where id = ?", inst.tenant().getId());
    }

    @Test
    void theBoardReportDownloadsAndTheWeeklyBriefingGoesToThePrincipal() throws Exception {
        String principal = s.staffToken("principal"), viewer = s.staffToken("viewer"), lecturer = s.staffToken("lecturer");
        long year = s.body(s.call(get("/api/executive"), principal, null)).at("/year/id").asLong();
        s.call(put("/api/executive/targets?academicYearId=" + year), principal, "[{\"kpi\":\"STUDENTS\",\"target\":100}]").andExpect(status().isOk());

        // the report as PDF and Excel, for whoever sees the Executive page
        byte[] pdf = s.call(get("/api/executive/report.pdf"), viewer, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
        byte[] xlsx = s.call(get("/api/executive/report.xlsx"), viewer, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(xlsx[0]).isEqualTo((byte) 'P');
        s.call(get("/api/executive/report.pdf"), lecturer, null).andExpect(status().isForbidden());

        // the briefing: Monday 07:00 unless changed; only the Principal (or the administrator) changes it
        JsonNode b = s.body(s.call(get("/api/executive/briefing"), viewer, null).andExpect(status().isOk()));
        assertThat(b.get("dayOfWeek").asInt()).isEqualTo(1);
        assertThat(b.get("recipients")).hasSize(1);
        String settings = "{\"enabled\":true,\"dayOfWeek\":3,\"sendHour\":8,\"sms\":true,\"includeManagement\":false}";
        s.call(put("/api/executive/briefing"), viewer, settings).andExpect(status().isForbidden());
        s.call(put("/api/executive/briefing"), principal, "{\"enabled\":true,\"dayOfWeek\":3,\"sendHour\":23,\"sms\":true,\"includeManagement\":false}")
                .andExpect(jsonPath("$.code").value("INVALID_HOUR"));
        b = s.body(s.call(put("/api/executive/briefing"), principal, settings).andExpect(status().isOk()));
        assertThat(b.get("dayOfWeek").asInt()).isEqualTo(3);

        // the Principal has a verified email and a phone: one email with the report attached, one SMS
        TenantContext.TenantInfo info = inst.tenant().toInfo();
        TenantContext.callAs(info, () -> tx.execute(x -> jdbc.update(
                "update user_accounts set email = 'head@example.tz', email_verified_at = now(), phone = '255712345678' where username = 'principal'")));
        b = s.body(s.call(post("/api/executive/briefing/send"), principal, null).andExpect(status().isOk()));
        assertThat(b.get("lastStatus").asString()).contains("1 email(s), 1 SMS to 1 person(s)");
        String mail = TenantContext.callAs(info, () -> tx.execute(x -> jdbc.queryForObject(
                "select attachment_name || '|' || body from email_messages where template_code = 'EXECUTIVE_BRIEFING'", String.class)));
        assertThat(mail).contains(".pdf|Dear Staff principal").contains("Students studying: 0 (target 100");
        String sms = TenantContext.callAs(info, () -> tx.execute(x -> jdbc.queryForObject(
                "select body from messages where template_code = 'EXECUTIVE_BRIEFING'", String.class)));
        assertThat(sms).contains("weekly briefing: 0 of 1 targets met").contains("Details: CIMS > Executive.");
    }

    @Test
    void theBriefingIsDueOnItsDayFromItsHourOnceAWeek() {
        java.time.ZoneId z = ExecutiveService.ZONE;
        var wed9 = java.time.ZonedDateTime.of(2026, 12, 2, 9, 0, 0, 0, z); // a Wednesday
        var s = new ExecutiveBriefingService.Settings(true, 3, 8, true, false, null, null, null, java.util.List.of());
        assertThat(ExecutiveBriefingService.due(s, wed9)).isTrue();
        assertThat(ExecutiveBriefingService.due(s, wed9.withHour(7))).isFalse();
        assertThat(ExecutiveBriefingService.due(s, wed9.plusDays(1))).isFalse();
        var sent = new ExecutiveBriefingService.Settings(true, 3, 8, true, false, wed9.withHour(8).plusMinutes(5).toOffsetDateTime(), null, null, java.util.List.of());
        assertThat(ExecutiveBriefingService.due(sent, wed9)).isFalse();
        assertThat(ExecutiveBriefingService.due(sent, wed9.plusWeeks(1))).isTrue();
        var off = new ExecutiveBriefingService.Settings(false, 3, 8, true, false, null, null, null, java.util.List.of());
        assertThat(ExecutiveBriefingService.due(off, wed9)).isFalse();
    }

    @Test
    void aFigureIsGreenAtItsTargetAmberWithinATenthAndRedBelow() {
        assertThat(ExecutiveService.status(new BigDecimal("80"), new BigDecimal("80"), false)).isEqualTo("GREEN");
        assertThat(ExecutiveService.status(new BigDecimal("73"), new BigDecimal("80"), false)).isEqualTo("AMBER");
        assertThat(ExecutiveService.status(new BigDecimal("70"), new BigDecimal("80"), false)).isEqualTo("RED");
        assertThat(ExecutiveService.status(new BigDecimal("1050"), new BigDecimal("1000"), true)).isEqualTo("AMBER");
        assertThat(ExecutiveService.status(new BigDecimal("900"), new BigDecimal("1000"), true)).isEqualTo("GREEN");
        assertThat(ExecutiveService.status(null, new BigDecimal("1000"), true)).isEqualTo("NONE");
    }
}
