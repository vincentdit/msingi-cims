package tz.co.msingi.cims.academic.school;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b450: a school sets up a calendar school year, its classes in a few clicks, and NECTA-style grading without NTA levels or GPA. */
@IntegrationTest
class SchoolSetupIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    AdmissionScenario s;
    TestData.Institution inst;

    @BeforeEach
    void setUp() {
        String tenant = "K" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "head", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "exams", Role.EXAMINATIONS_OFFICER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
    }

    private static List<String> codes(JsonNode list) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : list) out.add(n.get("code").asString());
        return out;
    }

    @Test
    void aSchoolSetsUpItsYearClassesAndGrading() throws Exception {
        String head = s.staffToken("head");
        // a college's year runs over two calendar years; a college cannot add classes
        s.call(post("/api/academic/years"), head, "{\"code\":\"2031\",\"current\":false,\"intakes\":[{\"name\":\"January\",\"startDate\":\"2031-01-08\"}]}")
                .andExpect(jsonPath("$.code").value("INVALID_YEAR_CODE"));
        s.call(post("/api/school/classes"), head, "{\"code\":\"STD1\",\"name\":\"Standard I\"}").andExpect(jsonPath("$.code").value("NOT_A_SCHOOL"));

        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        // the school year is the calendar year, January to December
        JsonNode y = s.body(s.call(post("/api/academic/years"), head,
                "{\"code\":\"2031\",\"current\":false,\"intakes\":[{\"name\":\"January\",\"startDate\":\"2031-01-08\"}]}").andExpect(status().isCreated()));
        assertThat(y.get("startDate").asString()).isEqualTo("2031-01-01");
        assertThat(y.get("endDate").asString()).isEqualTo("2031-12-31");

        // the usual classes in one go, in their order; a class by hand; a class keeps its code
        JsonNode list = s.body(s.call(post("/api/school/classes/standards"), head, "{\"codes\":[\"STD2\",\"PREUNIT\",\"STD1\",\"BABY\"],\"capacity\":40}")
                .andExpect(status().isOk()));
        assertThat(codes(list)).containsSubsequence("BABY", "PREUNIT", "STD1", "STD2");
        s.call(post("/api/school/classes/standards"), head, "{\"codes\":[\"STD1\",\"FORM9\"]}").andExpect(jsonPath("$.code").value("CLASS_UNKNOWN"));
        JsonNode std3 = s.body(s.call(post("/api/school/classes"), head, "{\"code\":\"std3\",\"name\":\"Standard III\",\"capacity\":35}").andExpect(status().isOk()));
        assertThat(std3.get("code").asString()).isEqualTo("STD3");
        s.call(post("/api/school/classes"), head, "{\"code\":\"STD3\",\"name\":\"Another\"}").andExpect(jsonPath("$.code").value("CODE_TAKEN"));
        s.call(put("/api/school/classes/" + std3.get("id").asLong()), head, "{\"code\":\"X\",\"name\":\"Standard 3\",\"capacity\":30,\"active\":true}")
                .andExpect(jsonPath("$.code").value("STD3")).andExpect(jsonPath("$.name").value("Standard 3")).andExpect(jsonPath("$.capacity").value(30));
        assertThat(s.body(s.call(get("/api/school/classes"), head, null)).get(0).get("capacity").asInt()).isEqualTo(40);

        // NECTA-style grading: no NTA award or levels, no GPA classification or supplementaries
        String regs = """
                {"name":"School examination regulations","awardFamily":"NVA","levelFrom":1,"levelTo":1,"effectiveYearId":%d,"caWeight":40,"seWeight":60,
                 "caPassPercent":0,"sePassPercent":0,"gpaDecimals":1,"gpaRounding":"ROUND","suppMaxFailedPercent":0,"suppMaxGrade":null,
                 "discontinueGpaBelow":null,"notes":"","classifications":[],"gradeBands":[
                 {"grade":"A","minMark":81,"maxMark":100,"points":5,"remark":"Excellent","passing":true},
                 {"grade":"B","minMark":61,"maxMark":80,"points":4,"remark":"Very good","passing":true},
                 {"grade":"C","minMark":41,"maxMark":60,"points":3,"remark":"Good","passing":true},
                 {"grade":"D","minMark":21,"maxMark":40,"points":2,"remark":"Satisfactory","passing":false},
                 {"grade":"E","minMark":0,"maxMark":20,"points":1,"remark":"Fail","passing":false}]}""".formatted(y.get("id").asLong());
        s.call(post("/api/exams/regulations"), s.staffToken("exams"), regs).andExpect(status().isCreated());
        jdbc.update("update tenants set institution_type = 'COLLEGE' where id = ?", inst.tenant().getId());
    }
}
