package tz.co.msingi.cims.academic;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * b437 (review N-11, Document 15): FR-ACA-08, the college's departments are created, renamed, given programmes and deleted with care;
 * FR-ACA-03, a module taught in several programmes is one record, and stays with its department while any programme there still uses it.
 */
@IntegrationTest
class DepartmentsAndSharedModulesIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;

    AdmissionScenario s;
    String admin, dpa;
    long yearId;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "D" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "dpa", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        admin = s.staffToken("admin");
        dpa = s.staffToken("dpa");
        yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), s.staffToken("officer"), null)).get("academicYearId").asLong();
    }

    @Test
    void departmentsAreCreatedRenamedGivenProgrammesAndDeletedWithCare() throws Exception {
        long csc = department("CSC", "Computing Department");
        s.call(post("/api/academic/departments"), admin, "{\"code\":\"CSC\",\"name\":\"Another\",\"active\":true}")
                .andExpect(jsonPath("$.code").value("DEPARTMENT_CODE_TAKEN"));
        s.call(post("/api/academic/departments"), admin, "{\"code\":\"CSC2\",\"name\":\"computing department\",\"active\":true}")
                .andExpect(jsonPath("$.code").value("DEPARTMENT_NAME_TAKEN"));
        JsonNode renamed = s.body(s.call(put("/api/academic/departments/" + csc), admin,
                "{\"code\":\"CSC\",\"name\":\"Computer Science\",\"active\":true}").andExpect(status().isOk()));
        assertThat(renamed.get("name").asString()).isEqualTo("Computer Science");

        // a programme moves from Computing to Business when Business is saved with it ticked
        long odit = programme(csc, "ODIT2", "Ordinary Diploma in Information Technology Two");
        long bus = department("BUS", "Business Studies");
        JsonNode b = s.body(s.call(put("/api/academic/departments/" + bus), admin,
                "{\"code\":\"BUS\",\"name\":\"Business Studies\",\"active\":true,\"programmeIds\":[" + odit + "]}").andExpect(status().isOk()));
        assertThat(b.get("programmes").asInt()).isEqualTo(1);
        assertThat(dept(csc).get("programmes").asInt()).isZero();

        // deleting: only by the administrator, only when inactive, with the code typed and a reason
        String why = "{\"confirmCode\":\"CSC\",\"reason\":\"Merged into Business Studies in 2027\"}";
        s.call(post("/api/academic/departments/" + csc + "/delete"), dpa, why).andExpect(status().isForbidden());
        s.call(post("/api/academic/departments/" + csc + "/delete"), admin, why).andExpect(jsonPath("$.code").value("DEPARTMENT_ACTIVE"));
        s.call(put("/api/academic/departments/" + csc), admin,
                "{\"code\":\"CSC\",\"name\":\"Computer Science\",\"active\":false}").andExpect(status().isOk());
        s.call(post("/api/academic/departments/" + csc + "/delete"), admin, "{\"confirmCode\":\"CSX\",\"reason\":\"Merged into Business Studies\"}")
                .andExpect(jsonPath("$.code").value("CONFIRM_CODE"));
        s.call(post("/api/academic/departments/" + csc + "/delete"), admin, "{\"confirmCode\":\"CSC\",\"reason\":\"merged\"}")
                .andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/academic/departments/" + csc + "/delete"), admin, why).andExpect(status().isNoContent());
        assertThat(s.body(s.call(get("/api/academic/departments"), admin, null)).findValuesAsString("code")).doesNotContain("CSC");

        // a department still running a programme is deleted only by moving the programme to an active department
        long agr = department("AGR", "Agriculture");
        s.call(put("/api/academic/departments/" + bus), admin, "{\"code\":\"BUS\",\"name\":\"Business Studies\",\"active\":false}").andExpect(status().isOk());
        s.call(post("/api/academic/departments/" + bus + "/delete"), admin, "{\"confirmCode\":\"BUS\",\"reason\":\"Business closes this year\"}")
                .andExpect(jsonPath("$.code").value("DEPARTMENT_IN_USE"));
        s.call(post("/api/academic/departments/" + bus + "/delete"), admin,
                "{\"moveTo\":" + bus + ",\"confirmCode\":\"BUS\",\"reason\":\"Business closes this year\"}").andExpect(jsonPath("$.code").value("MOVE_TO_ITSELF"));
        s.call(post("/api/academic/departments/" + bus + "/delete"), admin,
                "{\"moveTo\":" + agr + ",\"confirmCode\":\"BUS\",\"reason\":\"Business closes this year\"}").andExpect(status().isNoContent());
        assertThat(dept(agr).get("programmes").asInt()).isEqualTo(1);
    }

    @Test
    void aModuleSharedByProgrammesIsOneRecordAndStaysWithADepartmentStillUsingIt() throws Exception {
        long a = department("ENG", "Engineering");
        long b = department("MEC", "Mechanical");
        long p1 = programme(a, "ODEE", "Ordinary Diploma in Electrical Engineering");
        long p2 = programme(a, "ODME", "Ordinary Diploma in Mechanical Engineering");
        long shared = s.body(s.call(post("/api/academic/modules"), dpa,
                "{\"code\":\"GST 04101\",\"title\":\"Communication Skills\",\"credits\":6,\"ntaLevel\":4,\"assessmentType\":\"GRADED\",\"departmentId\":" + a
                        + ",\"active\":true}").andExpect(status().isCreated())).get("id").asLong();
        s.call(post("/api/academic/modules"), dpa, "{\"code\":\"gst 04101\",\"title\":\"Again\",\"credits\":6,\"ntaLevel\":4,\"assessmentType\":\"GRADED\","
                + "\"departmentId\":" + a + ",\"active\":true}").andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        for (long p : new long[] {p1, p2}) {
            s.call(post("/api/academic/curricula"), dpa, "{\"programmeId\":" + p + ",\"effectiveYearId\":" + yearId
                    + ",\"modules\":[{\"moduleId\":" + shared + ",\"yearOfStudy\":1,\"semesterNo\":1,\"category\":\"CORE\"}],\"electiveRules\":[]}")
                    .andExpect(status().isCreated());
        }
        JsonNode m = module("GST 04101");
        assertThat(m.get("usedInCurricula").asInt()).isEqualTo(2);
        assertThat(m.get("departmentId").asLong()).isEqualTo(a);

        // one programme moves to Mechanical: the module stays in Engineering, where the other programme still uses it
        s.call(put("/api/academic/departments/" + b), admin, "{\"code\":\"MEC\",\"name\":\"Mechanical\",\"active\":true,\"programmeIds\":[" + p2 + "]}")
                .andExpect(status().isOk());
        assertThat(module("GST 04101").get("departmentId").asLong()).isEqualTo(a);
        // the other follows: now only Mechanical uses it, and it goes with them
        s.call(put("/api/academic/departments/" + b), admin, "{\"code\":\"MEC\",\"name\":\"Mechanical\",\"active\":true,\"programmeIds\":[" + p1 + "," + p2 + "]}")
                .andExpect(status().isOk());
        JsonNode moved = module("GST 04101");
        assertThat(moved.get("departmentId").asLong()).isEqualTo(b);
        assertThat(moved.get("id").asLong()).isEqualTo(shared);
    }

    // ---- helpers

    long department(String code, String name) throws Exception {
        return s.body(s.call(post("/api/academic/departments"), admin, "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"active\":true}")
                .andExpect(status().isCreated())).get("id").asLong();
    }

    long programme(long dept, String code, String name) throws Exception {
        return s.body(s.call(post("/api/academic/programmes"), admin, "{\"departmentId\":" + dept + ",\"code\":\"" + code + "\",\"name\":\"" + name
                + "\",\"awardFamily\":\"NTA\",\"awardLevel\":6,\"awardName\":\"Ordinary Diploma\",\"durationSemesters\":4,\"active\":true}")
                .andExpect(status().isCreated())).get("id").asLong();
    }

    JsonNode dept(long id) throws Exception {
        for (JsonNode d : s.body(s.call(get("/api/academic/departments"), admin, null))) if (d.get("id").asLong() == id) return d;
        throw new AssertionError("department " + id + " not listed");
    }

    JsonNode module(String code) throws Exception {
        JsonNode found = null;
        for (JsonNode m : s.body(s.call(get("/api/academic/modules"), dpa, null))) {
            if (m.get("code").asString().equalsIgnoreCase(code)) {
                assertThat(found).as("one record for " + code).isNull();
                found = m;
            }
        }
        assertThat(found).isNotNull();
        return found;
    }
}
