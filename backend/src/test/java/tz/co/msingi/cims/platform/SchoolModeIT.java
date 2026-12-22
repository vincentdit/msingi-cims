package tz.co.msingi.cims.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b445: a Tanzanian school in CIMS: a Head Teacher, no IPT, no NACTVET in its letters, reports or roles. */
@IntegrationTest
class SchoolModeIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    AdmissionScenario s;
    TestData.Institution inst;

    @BeforeEach
    void setUp() {
        String tenant = "S" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "head", Role.INSTITUTION_ADMIN);
        s = new AdmissionScenario(mvc, json, tenant, inst);
    }

    private List<String> codes(JsonNode list, String field) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : list) out.add(n.get(field).asString());
        return out;
    }

    private static JsonNode find(JsonNode list, String code) {
        for (JsonNode n : list) if (code.equals(n.get("code").asString())) return n;
        throw new AssertionError(code + " not listed");
    }

    @Test
    void aSchoolHasNoIptNoNactvetAndAHeadTeacher() throws Exception {
        String head = s.staffToken("head");
        // a college has them all
        assertThat(codes(s.body(s.call(get("/api/letter-templates"), head, null)), "code")).contains("IPT_LETTER_INTRO");
        assertThat(codes(s.body(s.call(get("/api/reports"), head, null)), "code")).contains("IPT-01", "ADM-05");
        assertThat(codes(s.body(s.call(get("/api/admin/roles"), head, null)), "role")).contains("IPT_COORDINATOR", "ASSESSOR");

        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        JsonNode letters = s.body(s.call(get("/api/letter-templates"), head, null));
        assertThat(codes(letters, "code")).doesNotContain("IPT_LETTER_INTRO", "IPT_LETTER_REQUESTS").contains("ADMISSION_LETTER_INTRO");
        JsonNode intro = find(letters, "ADMISSION_LETTER_INTRO");
        assertThat(intro.get("body").asString()).doesNotContain("NACTVET").contains("{applicantName}", "class");
        assertThat(codes(intro.get("placeholders"), "name")).doesNotContain("nactvetVerificationNo");
        assertThat(find(letters, "ADMISSION_LETTER_TERMS").get("body").asString())
                .doesNotContain("NACTVET").contains("birth certificate");

        assertThat(codes(s.body(s.call(get("/api/reports"), head, null)), "code")).doesNotContain("IPT-01", "IPT-02", "ADM-05", "REG-08")
                .contains("FIN-01", "REG-02");
        s.call(get("/api/reports/IPT-01"), head, null).andExpect(status().isNotFound());
        assertThat(codes(s.body(s.call(get("/api/admin/roles"), head, null)), "role")).doesNotContain("IPT_COORDINATOR", "ASSESSOR").contains("PRINCIPAL");
        jdbc.update("update tenants set institution_type = 'COLLEGE' where id = ?", inst.tenant().getId());
    }
}
