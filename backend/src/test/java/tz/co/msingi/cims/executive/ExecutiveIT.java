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
