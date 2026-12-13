package tz.co.msingi.cims.academic.curriculum;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** FR-ACA-06: a programme's curriculum from NACTVET into its draft curriculum, approved by someone else. */
@IntegrationTest
class NactvetCurriculumImportIT {

    static final String ID = "1b6c88deba258d0f16439fc782e76a5d62a9d6c0";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired CurriculumService curricula;

    AdmissionScenario s;
    TestData.Institution inst;
    String tenant, hod, dpa, lecturer;
    long yearId;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "C" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "hod", Role.HEAD_OF_DEPARTMENT);
        data.staff(inst.tenant(), "dpa", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        hod = s.staffToken("hod");
        dpa = s.staffToken("dpa");
        lecturer = s.staffToken("lecturer");
        yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), s.staffToken("officer"), null)).get("academicYearId").asLong();
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    @Test
    void importsTheCurriculumIntoADraft() throws Exception {
        String body = "{\"effectiveYearId\":" + yearId + ",\"intake\":\"SEPT\"}";
        s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), lecturer, body).andExpect(status().isForbidden());
        s.call(get("/api/academic/nactvet-curricula"), hod, null).andExpect(jsonPath("$[0].levels[0]").value("NTA4"))
                .andExpect(jsonPath("$[0].nactvetProgrammeId").doesNotExist());
        s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), hod, body).andExpect(jsonPath("$.code").value("NACTVET_ID_MISSING"));
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"bad id!\"}")
                .andExpect(jsonPath("$.code").value("NACTVET_ID_INVALID"));
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"" + ID + "\"}")
                .andExpect(jsonPath("$.nactvetProgrammeId").value(ID));
        s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), hod, "{\"effectiveYearId\":" + yearId + ",\"intake\":\"JUNE\"}")
                .andExpect(jsonPath("$.code").value("INTAKE_INVALID"));

        // two semesters at NTA 4: six modules each (one elective), all new, in draft v1
        JsonNode r = s.body(s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), hod, body).andExpect(status().isOk()));
        assertThat(r.get("outcome").asString()).isEqualTo("IMPORTED");
        assertThat(r.get("modulesCreated").asInt()).isEqualTo(12);
        assertThat(r.get("modulesPlaced").asInt()).isEqualTo(12);
        assertThat(r.get("curriculumVersion").asInt()).isEqualTo(1);
        assertThat(r.get("slots").size()).isEqualTo(2);
        assertThat(r.at("/slots/1/level").asString()).isEqualTo("NTA4");
        assertThat(r.get("notes").toString()).contains("electives");
        long cid = r.get("curriculumId").asLong();
        JsonNode cur = s.body(s.call(get("/api/academic/curricula/" + cid), hod, null));
        assertThat(cur.get("status").asString()).isEqualTo("DRAFT");
        assertThat(cur.get("notes").asString()).contains("From NACTVET curriculum S1B042025, 2027/2028, SEPT intake");
        assertThat(cur.get("modules").size()).isEqualTo(12);
        assertThat(db(() -> jdbc.queryForObject("select count(*) from modules where nta_level = 4 and credits > 0 and department_id is not null", Integer.class)))
                .isEqualTo(12);
        assertThat(db(() -> jdbc.queryForObject("select nactvet_curriculum_code from curricula where id = ?", String.class, cid))).isEqualTo("S1B042025");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from integration_calls where system = 'NACTVET_CURRICULUM'", Integer.class))).isEqualTo(2);

        // again: the same draft is refreshed, no new modules
        JsonNode again = s.body(s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), hod, body));
        assertThat(again.get("curriculumId").asLong()).isEqualTo(cid);
        assertThat(again.get("replacedDraft").asBoolean()).isTrue();
        assertThat(again.get("modulesCreated").asInt()).isZero();
        s.call(get("/api/academic/nactvet-curricula"), hod, null).andExpect(jsonPath("$[0].lastImport.outcome").value("IMPORTED"));

        // approval stays with someone else, once the electives are settled
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(jsonPath("$.code").value("CURRICULUM_INCOMPLETE"));
    }

    @Test
    void nactvetWithoutTheYearsCurriculumGivesTheOneStillInForce() throws Exception {
        String body = "{\"effectiveYearId\":" + yearId + ",\"intake\":\"SEPT\"}";
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"nodata0001\"}").andExpect(status().isOk());
        JsonNode none = s.body(s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), hod, body).andExpect(status().isOk()));
        assertThat(none.get("outcome").asString()).isEqualTo("FAILED");
        assertThat(none.get("message").asString()).contains("NACTVET has no curriculum", "2027/2028", "2022/2023", "enter the curriculum by hand");
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"pastcurric0001\"}").andExpect(status().isOk());
        JsonNode r = s.body(s.call(post("/api/academic/programmes/" + inst.programmeId() + "/nactvet-curriculum"), hod, body).andExpect(status().isOk()));
        assertThat(r.get("outcome").asString()).isEqualTo("IMPORTED");
        assertThat(r.get("notes").get(0).asString()).isEqualTo("NACTVET has no curriculum for 2027/2028; its 2025/2026 curriculum, still in force, was used");
        assertThat(NactvetCurriculumImporter.yearsToAsk("2026/2027")).startsWith("2026/2027", "2025/2026").hasSize(6);
        assertThat(NactvetCurriculumImporter.moduleCode(" gst,06105 ")).isEqualTo("GST 06105");
        assertThat(NactvetCurriculumImporter.moduleCode("CDT  04101")).isEqualTo("CDT 04101");
        assertThat(tz.co.msingi.cims.integration.nactvet.LiveNactvetCurriculumClientTestAccess.said("\n{\"code\":404,\"message\":\"No data found\"}")).isEqualTo("No data found");
    }

    @Test
    void theCurriculumEnteredByHandModuleByModuleWithEachFieldChecked() throws Exception {
        String base = "/api/academic/programmes/" + inst.programmeId() + "/curriculum-entry";
        s.call(get(base), lecturer, null).andExpect(status().isForbidden());
        s.call(get(base), hod, null).andExpect(jsonPath("$.status").value("NONE")).andExpect(jsonPath("$.slots.length()").value(2))
                .andExpect(jsonPath("$.slots[0].level").value("NTA4"));
        java.util.function.BiFunction<String, String, String> mod = (code, extra) -> "{\"effectiveYearId\":" + yearId + ",\"year\":1,\"semester\":1,\"code\":\"" + code
                + "\",\"title\":\"Communication Skills\",\"credits\":10,\"category\":\"CORE\",\"caWeight\":40,\"seWeight\":60,\"caPassMark\":20,\"sePassMark\":30" + extra + "}";
        // each field checked
        s.call(post(base + "/modules"), hod, mod.apply("X1", "")).andExpect(jsonPath("$.code").value("CODE_INVALID"));
        s.call(post(base + "/modules"), hod, mod.apply("cdt 04101", ",\"year\":3")).andExpect(jsonPath("$.code").value("YEAR_INVALID"));
        s.call(post(base + "/modules"), hod, mod.apply("cdt 04101", ",\"credits\":10.3")).andExpect(jsonPath("$.code").value("CREDITS_INVALID"));
        s.call(post(base + "/modules"), hod, mod.apply("cdt 04101", ",\"seWeight\":50")).andExpect(jsonPath("$.code").value("WEIGHTS_INVALID"));
        s.call(post(base + "/modules"), hod, mod.apply("cdt 04101", ",\"caPassMark\":45")).andExpect(jsonPath("$.code").value("PASS_MARKS_INVALID"));
        s.call(post(base + "/modules"), hod, mod.apply("cdt 04101", ",\"category\":\"OPTIONAL\"")).andExpect(jsonPath("$.code").value("CATEGORY_INVALID"));
        s.call(post(base + "/modules"), hod, mod.apply("cdt 04101", ",\"title\":\"12\"")).andExpect(jsonPath("$.code").value("TITLE_INVALID"));
        // added: the draft is started, the code tidied
        JsonNode e = s.body(s.call(post(base + "/modules"), hod, mod.apply("cdt  04101", "")).andExpect(status().isOk()));
        assertThat(e.get("status").asString()).isEqualTo("DRAFT");
        assertThat(e.at("/modules/0/code").asString()).isEqualTo("CDT 04101");
        assertThat(e.at("/slots/0/coreCredits").decimalValue()).isEqualByComparingTo("10");
        s.call(post(base + "/modules"), hod, mod.apply("CDT 04101", "")).andExpect(jsonPath("$.code").value("MODULE_ALREADY_IN"));
        e = s.body(s.call(post(base + "/modules"), hod, mod.apply("CDT 04201", ",\"semester\":2,\"title\":\"Entrepreneurship\",\"category\":\"ELECTIVE\"")));
        long row = e.at("/modules/1/id").asLong();
        // edited, disabled (approval then stops on it), enabled, deleted
        e = s.body(s.call(put(base + "/modules/" + row), hod, mod.apply("CDT 04201", ",\"semester\":2,\"title\":\"Entrepreneurship Skills\",\"credits\":12")));
        assertThat(e.at("/modules/1/title").asString()).isEqualTo("Entrepreneurship Skills");
        assertThat(e.at("/modules/1/category").asString()).isEqualTo("CORE");
        row = e.at("/modules/1/id").asLong();                                   // the draft's rows are saved again
        e = s.body(s.call(post(base + "/modules/" + row + "/disable"), hod, null));
        assertThat(e.at("/modules/1/active").asBoolean()).isFalse();
        assertThat(e.get("problems").toString()).contains("CDT 04201 is inactive");
        e = s.body(s.call(post(base + "/modules/" + row + "/enable"), hod, null));
        assertThat(e.at("/modules/1/active").asBoolean()).isTrue();
        e = s.body(s.call(delete(base + "/modules/" + row), hod, null));
        assertThat(e.get("modules").size()).isEqualTo(1);
        // the draft is the programme's curriculum, approved by someone else as usual
        assertThat(s.body(s.call(get("/api/academic/curricula/" + e.get("curriculumId").asLong()), hod, null)).get("notes").asString()).contains("by hand");
    }

    @Test
    void aCurriculumAgainstNactvetsCreditStandardIsFlaggedAndCannotBeApproved() throws Exception {
        CurriculumService target = org.springframework.test.util.AopTestUtils.getTargetObject(curricula);
        target.enforceStandard = true;
        try {
            String base = "/api/academic/programmes/" + inst.programmeId() + "/curriculum-entry";
            java.util.function.BiFunction<String, String, String> mod = (code, extra) -> "{\"effectiveYearId\":" + yearId + ",\"year\":1,\"semester\":1,\"code\":\""
                    + code + "\",\"title\":\"Module " + code + "\",\"credits\":30,\"category\":\"CORE\",\"caWeight\":40,\"seWeight\":60,\"caPassMark\":20,\"sePassMark\":30" + extra + "}";
            s.call(post(base + "/modules"), hod, mod.apply("STD 04101", "")).andExpect(status().isOk());
            s.call(post(base + "/modules"), hod, mod.apply("STD 04102", ",\"credits\":29")).andExpect(status().isOk());
            s.call(post(base + "/modules"), hod, mod.apply("STD 04201", ",\"semester\":2")).andExpect(status().isOk());
            JsonNode e = s.body(s.call(post(base + "/modules"), hod, mod.apply("STD 04202", ",\"semester\":2")).andExpect(status().isOk()));
            long cid = e.get("curriculumId").asLong();
            // 119 credits for the year: flagged, approval refused, shown in the list too
            JsonNode cur = s.body(s.call(get("/api/academic/curricula/" + cid), hod, null));
            assertThat(cur.get("problems").toString()).contains("Year 1: 119 credits, fewer than the 120 NACTVET requires for a year of study (1 short)");
            assertThat(cur.get("warnings").toString()).contains("Year 1 semester 1: 59 credits");
            assertThat(cur.at("/years/0/meetsStandard").asBoolean()).isFalse();
            s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(jsonPath("$.code").value("CURRICULUM_INCOMPLETE"));
            assertThat(s.body(s.call(get("/api/academic/curricula"), hod, null)).at("/0/flags").toString()).contains("119 credits");
            long row = 0;
            for (JsonNode m : e.get("modules")) if ("STD 04102".equals(m.get("code").asString())) row = m.get("id").asLong();
            // b306: more than 120 does not stop approval, but the approver confirms the credits were checked first
            s.call(put(base + "/modules/" + row), hod, mod.apply("STD 04102", ",\"credits\":31")).andExpect(status().isOk());
            cur = s.body(s.call(get("/api/academic/curricula/" + cid), hod, null));
            assertThat(cur.get("problems").size()).isZero();
            assertThat(cur.get("creditsToVerify").toString()).contains("Year 1: 121 credits, 1 more than the 120 NACTVET sets for a year of study");
            s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(jsonPath("$.code").value("CREDITS_TO_VERIFY"));
            s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, "{\"creditsVerified\":false}").andExpect(jsonPath("$.code").value("CREDITS_TO_VERIFY"));
            s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, "{\"creditsVerified\":true}").andExpect(jsonPath("$.status").value("APPROVED"));

            // b320: a module of the approved curriculum entered with other credits: the catalogue keeps 30, the new draft carries 32
            long v2 = s.body(s.call(post("/api/academic/curricula/" + cid + "/revise"), hod, null).andExpect(status().isOk())).get("id").asLong();
            JsonNode draft = s.body(s.call(get(base), hod, null));
            long std1 = 0;
            for (JsonNode m : draft.get("modules")) if ("STD 04101".equals(m.get("code").asString())) std1 = m.get("id").asLong();
            JsonNode own = s.body(s.call(put(base + "/modules/" + std1), hod, mod.apply("STD 04101", ",\"credits\":32")).andExpect(status().isOk()));
            for (JsonNode m : own.get("modules")) if ("STD 04101".equals(m.get("code").asString())) assertThat(m.get("credits").decimalValue()).isEqualByComparingTo("32");
            for (JsonNode m : s.body(s.call(get("/api/academic/curricula/" + v2), hod, null)).get("modules")) {
                if ("STD 04101".equals(m.get("code").asString())) {
                    assertThat(m.get("credits").decimalValue()).isEqualByComparingTo("32");
                    assertThat(m.get("catalogueCredits").decimalValue()).isEqualByComparingTo("30");
                }
            }
            for (JsonNode m : s.body(s.call(get("/api/academic/curricula/" + cid), hod, null)).get("modules")) {
                if ("STD 04101".equals(m.get("code").asString())) assertThat(m.get("credits").decimalValue()).isEqualByComparingTo("30");
            }
            // the title and weights of a module that is taught stay as they are (the draft's rows are saved again: a new row id)
            for (JsonNode m : own.get("modules")) if ("STD 04101".equals(m.get("code").asString())) std1 = m.get("id").asLong();
            s.call(put(base + "/modules/" + std1), hod, mod.apply("STD 04101", ",\"credits\":32,\"title\":\"Another title\"")).andExpect(jsonPath("$.code").value("MODULE_FIXED"));
        } finally {
            target.enforceStandard = false;
        }
    }

    @Test
    void ntaLevelsByYear() {
        Programme diploma = programme(6, 6, null);
        assertThat(NactvetCurriculumImporter.levels(diploma)).containsExactly("NTA4", "NTA5", "NTA6");
        assertThat(NactvetCurriculumImporter.levels(programme(5, 2, null))).containsExactly("NTA5");
        assertThat(NactvetCurriculumImporter.levels(programme(6, 2, (short) 6))).containsExactly("NTA6");
        assertThat(NactvetCurriculumImporter.levels(programme(8, 6, null))).containsExactly("NTA7", "NTA7", "NTA8");
    }

    private static Programme programme(int award, int semesters, Short entry) {
        Programme p = new Programme();
        p.setAwardFamily(Programme.AwardFamily.NTA);
        p.setAwardLevel((short) award);
        p.setDurationSemesters((short) semesters);
        p.setEntryLevelSet(entry);
        return p;
    }
}
