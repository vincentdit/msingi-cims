package tz.co.msingi.cims.academic;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** FR-ACA-02/03/04 and FR-REG-03: modules, versioned curricula, the calendar and semester registration. */
@IntegrationTest
class CurriculumAndRegistrationIT {

    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingVenue":"Main Hall","documentsToBring":["Original CSEE certificate"],
             "signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";
    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));

    @Autowired MockMvc mvc;
    String tenant;
    @Autowired ObjectMapper json;
    @Autowired TestData data;

    AdmissionScenario s;
    String admin, dpa, hod, officer, registrar, viewer, accountant, bursar;
    long yearId;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "C" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "dpa", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "hod", Role.HEAD_OF_DEPARTMENT);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        data.staff(inst.tenant(), "accountant", Role.ACCOUNTANT);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        admin = s.staffToken("admin");
        dpa = s.staffToken("dpa");
        hod = s.staffToken("hod");
        officer = s.staffToken("officer");
        registrar = s.staffToken("registrar");
        viewer = s.staffToken("viewer");
        accountant = s.staffToken("accountant");
        bursar = s.staffToken("bursar");
        s.call(put("/api/admission/windows/" + inst.windowId() + "/joining-instructions"), officer, INSTRUCTIONS).andExpect(status().isOk());
        yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), officer, null)).get("academicYearId").asLong();
    }

    @Test
    void aYearsKeyDatesAreImportedFromTheTemplate() throws Exception {
        // b297: STIMAT's almanac 2026/2027 (October to September) as a filled template, into a year that runs September to August
        long y = s.body(s.call(post("/api/academic/years"), admin,
                "{\"code\":\"2026/2027\",\"startDate\":\"2026-09-01\",\"endDate\":\"2027-08-31\",\"current\":false}").andExpect(status().isCreated())).get("id").asLong();
        byte[] tpl = s.call(get("/api/academic/calendar-events/template.xlsx?academicYearId=" + y), dpa, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(tpl))) {
            assertThat(wb.getSheetName(0)).isEqualTo("Key dates");
            assertThat(wb.getSheetAt(0).getRow(0).getCell(2).getStringCellValue()).isEqualTo("What *");
            assertThat(wb.getSheetAt(0).getDataValidations()).hasSizeGreaterThanOrEqualTo(2);
        }
        s.call(get("/api/academic/calendar-events/template.xlsx?academicYearId=" + y), viewer, null).andExpect(status().isForbidden());
        byte[] file;
        try (var in = getClass().getResourceAsStream("/calendar/key-dates-2026-27.xlsx")) {
            file = in.readAllBytes();
        }
        org.springframework.mock.web.MockMultipartFile mf = new org.springframework.mock.web.MockMultipartFile("file", "key-dates.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", file);
        JsonNode r = s.body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/academic/calendar-events/import")
                .file(mf).param("academicYearId", String.valueOf(y)).header("X-Tenant", tenant).header("Authorization", "Bearer " + dpa))
                .andExpect(status().isOk()));
        // the eight September 2027 rows fall outside a year that ends in August
        assertThat(r.get("added").asInt()).isEqualTo(74);
        assertThat(r.get("skipped").asInt()).isEqualTo(8);
        assertThat(r.get("problems").toString()).contains("must fall within 2026/2027");
        JsonNode cal = s.body(s.call(get("/api/academic/calendar?academicYearId=" + y), dpa, null));
        assertThat(cal.get("events").size()).isEqualTo(74);
        JsonNode xmas = null;
        for (JsonNode e : cal.get("events")) if (e.get("title").asString().equals("Christmas Day")) xmas = e;
        assertThat(xmas.get("kind").asString()).isEqualTo("HOLIDAY");
        assertThat(xmas.get("startDate").asString()).isEqualTo("2026-12-25");
        // importing again adds nothing twice; bad rows are named
        r = s.body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/academic/calendar-events/import")
                .file(mf).param("academicYearId", String.valueOf(y)).header("X-Tenant", tenant).header("Authorization", "Bearer " + dpa)));
        assertThat(r.get("added").asInt()).isZero();
        assertThat(r.get("alreadyThere").asInt()).isEqualTo(74);
        String csv = "Start date,End date,What,Kind,Who,For,Semester\n"
                + "2026-11-10,,Staff meeting,Meeting,Management,Staff,\n"
                + "10/11/2026,,Sports day,Party,,,\n"
                + "2026-11-11,,,Holiday,,,\n"
                + "2026-13-01,,Bad date,Holiday,,,\n"
                + "2026-11-12,,Unknown semester,Teaching,,,Semester 9\n"
                + "2026-11-13,2026-11-12,Backwards,Teaching,,,\n";
        r = s.body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/academic/calendar-events/import")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "d.csv", "text/csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .param("academicYearId", String.valueOf(y)).header("X-Tenant", tenant).header("Authorization", "Bearer " + dpa)));
        assertThat(r.get("added").asInt()).isEqualTo(1);
        assertThat(r.get("skipped").asInt()).isEqualTo(5);
        assertThat(r.get("problems").toString()).contains("Row 3: Choose the Kind").contains("Row 4: Write what happens").contains("Row 5: Write the start date")
                .contains("Row 6: No semester Semester 9").contains("Row 7: The event must end on or after its start");
    }

    @Test
    void administratorsAddAcademicYearsAndIntakesWithPlainErrors() throws Exception {
        String year = "{\"code\":\"2091/2092\",\"startDate\":\"2091-10-01\",\"endDate\":\"2092-09-30\",\"current\":false}";
        s.call(post("/api/academic/years"), viewer, year).andExpect(status().isForbidden());
        s.call(post("/api/academic/years"), admin, year).andExpect(status().isCreated());
        s.call(post("/api/academic/years"), dpa, year).andExpect(jsonPath("$.code").value("YEAR_EXISTS"));
        s.call(post("/api/academic/years"), admin, year.replace("2091/2092", "2093/2095")).andExpect(jsonPath("$.code").value("INVALID_YEAR_CODE"));
        String intake = "{\"code\":\"JUNE_TEST\",\"name\":\"June\",\"startMonth\":6,\"active\":true}";
        s.call(post("/api/academic/intakes"), admin, intake).andExpect(status().isCreated());
        s.call(post("/api/academic/intakes"), admin, intake).andExpect(jsonPath("$.code").value("INTAKE_EXISTS"));
        JsonNode list = s.body(s.call(get("/api/academic/intakes"), officer, null).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("code")).contains("JUNE_TEST");
    }

    @Test
    void anAcademicYearIsSetWithItsIntakes() throws Exception {
        // no dates: the year runs twelve months from its first intake; a new intake joins the college's list
        JsonNode y = s.body(s.call(post("/api/academic/years"), admin, """
                {"code":"2095/2096","current":false,"intakes":[{"name":"Septemba","startDate":"2095-09-01"},{"name":"Machi","startDate":"2096-03-01"}]}""")
                .andExpect(status().isCreated()));
        assertThat(y.get("startDate").asText()).isEqualTo("2095-09-01");
        assertThat(y.get("endDate").asText()).isEqualTo("2096-08-31");
        assertThat(y.get("intakes").findValuesAsString("code")).containsExactly("SEPTEMBA", "MACHI");
        long yearId2 = y.get("id").asLong();
        long sept = y.get("intakes").get(0).get("intakeId").asLong();
        long march = y.get("intakes").get(1).get("intakeId").asLong();
        JsonNode years = s.body(s.call(get("/api/academic/years"), officer, null));
        for (JsonNode one : years) {
            if (one.get("id").asLong() == yearId2) {
                assertThat(one.get("intakes")).hasSize(2);
            }
        }
        s.call(post("/api/academic/years"), admin, "{\"code\":\"2097/2098\",\"current\":false,\"intakes\":[]}")
                .andExpect(jsonPath("$.code").value("INTAKE_REQUIRED"));
        s.call(put("/api/academic/years/" + yearId2), admin, """
                {"code":"2095/2096","startDate":"2095-09-01","endDate":"2096-08-31","current":false,"intakes":[{"intakeId":%d,"startDate":"2096-09-01"}]}"""
                .formatted(sept)).andExpect(jsonPath("$.code").value("INTAKE_OUTSIDE_YEAR"));

        // windows of the year choose among its intakes, and an intake in use stays on the year
        long june = s.body(s.call(post("/api/academic/intakes"), admin, "{\"code\":\"JUNI\",\"name\":\"Juni\",\"startMonth\":6,\"active\":true}")).get("id").asLong();
        String window = """
                {"name":"Septemba 2095","academicYearId":%d,"intakeId":%d,"opensAt":"2095-05-01T08:00:00Z","closesAt":"2095-07-01T20:00:00Z",
                 "applicationFee":10000,"maxChoices":3}""";
        s.call(post("/api/admission/windows"), officer, window.formatted(yearId2, june)).andExpect(jsonPath("$.code").value("INTAKE_NOT_IN_YEAR"));
        s.call(post("/api/admission/windows"), officer, window.formatted(yearId2, sept)).andExpect(status().isCreated());
        s.call(put("/api/academic/years/" + yearId2), admin, """
                {"code":"2095/2096","current":false,"intakes":[{"intakeId":%d,"startDate":"2096-03-01"}]}""".formatted(march))
                .andExpect(jsonPath("$.code").value("INTAKE_IN_USE"));
        JsonNode moved = s.body(s.call(put("/api/academic/years/" + yearId2), admin, """
                {"code":"2095/2096","startDate":"2095-09-01","endDate":"2096-08-31","current":false,
                 "intakes":[{"intakeId":%d,"startDate":"2095-09-15"},{"intakeId":%d,"startDate":"2096-03-01"}]}""".formatted(sept, march))
                .andExpect(status().isOk()));
        assertThat(moved.get("intakes").get(0).get("startDate").asText()).isEqualTo("2095-09-15");
    }

    @Test
    void curriculaAreVersionedCheckedAndApprovedBySomeoneElse() throws Exception {
        long m1 = module(hod, "ITU 04101", 12), m2 = module(hod, "ITU 04102", 10), e1 = module(hod, "ITU 04103", 8), e2 = module(hod, "ITU 04104", 8);
        s.call(post("/api/academic/modules"), hod, moduleJson("itu 04101", 5)).andExpect(jsonPath("$.code").value("DUPLICATE_CODE"));
        s.call(post("/api/academic/modules"), viewer, moduleJson("X 1", 5)).andExpect(status().isForbidden());

        // year 1 semester 2 is empty and the electives have no rule
        JsonNode c = s.body(s.call(post("/api/academic/curricula"), hod, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(e1, 1, 1, "ELECTIVE"),
                slot(e2, 1, 1, "ELECTIVE")), "")).andExpect(status().isCreated()));
        long id = c.get("id").asLong();
        assertThat(c.get("curriculumVersion").asInt()).isEqualTo(1);
        assertThat(c.get("problems").findValuesAsString("")).isEmpty();
        assertThat(texts(c.get("problems"))).containsExactly("Year 1 semester 1: say how many of the 2 electives a student takes", "Year 1 semester 2: no modules");
        s.call(post("/api/academic/curricula"), hod, curriculum(List.of(slot(m1, 3, 1, "CORE")), ""))
                .andExpect(jsonPath("$.code").value("DRAFT_EXISTS"));
        s.call(put("/api/academic/curricula/" + id), hod, curriculum(List.of(slot(m1, 2, 1, "CORE")), ""))
                .andExpect(jsonPath("$.code").value("OUTSIDE_PROGRAMME"));
        s.call(post("/api/academic/curricula/" + id + "/approve"), dpa, null).andExpect(jsonPath("$.code").value("CURRICULUM_INCOMPLETE"));

        s.call(put("/api/academic/curricula/" + id), dpa, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(e1, 1, 1, "ELECTIVE"), slot(e2, 1, 1, "ELECTIVE"),
                slot(m2, 1, 2, "CORE")), "{\"yearOfStudy\":1,\"semesterNo\":1,\"minElectives\":1,\"maxElectives\":1}")).andExpect(status().isOk());
        // b299: a draft is corrected with its modules' credits (the module's own credits change)
        String withCredits = slot(m2, 1, 2, "CORE").replace("}", ",\"credits\":11}");
        JsonNode corrected = s.body(s.call(put("/api/academic/curricula/" + id), dpa, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(e1, 1, 1, "ELECTIVE"),
                slot(e2, 1, 1, "ELECTIVE"), withCredits), "{\"yearOfStudy\":1,\"semesterNo\":1,\"minElectives\":1,\"maxElectives\":1}")).andExpect(status().isOk()));
        for (JsonNode m : corrected.get("modules")) if (m.get("moduleId").asLong() == m2) assertThat(m.get("credits").asDouble()).isEqualTo(11.0);
        s.call(put("/api/academic/curricula/" + id), dpa, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(m2, 1, 2, "CORE").replace("}", ",\"credits\":0}")), ""))
                .andExpect(status().isBadRequest());
        s.call(post("/api/academic/curricula/" + id + "/approve"), hod, null).andExpect(status().isForbidden());
        // the HOD prepared it: the Deputy Principal approves (the admin could too, but not whoever created it)
        JsonNode approved = s.body(s.call(post("/api/academic/curricula/" + id + "/approve"), dpa, null).andExpect(status().isOk()));
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("approvedByName").asString()).isEqualTo("Staff dpa");

        s.call(put("/api/academic/curricula/" + id), hod, curriculum(List.of(slot(m1, 1, 1, "CORE")), "")).andExpect(jsonPath("$.code").value("NOT_A_DRAFT"));
        s.call(put("/api/academic/modules/" + m1), hod, moduleJson("ITU 04101", 15)).andExpect(jsonPath("$.code").value("MODULE_IN_USE"));
        s.call(put("/api/academic/modules/" + m1), hod, moduleJson("ITU 04101", 12).replace("Module ITU 04101", "Renamed")).andExpect(status().isOk());

        JsonNode v2 = s.body(s.call(post("/api/academic/curricula/" + id + "/revise"), hod, null).andExpect(status().isOk()));
        assertThat(v2.get("curriculumVersion").asInt()).isEqualTo(2);
        assertThat(v2.get("modules").size()).isEqualTo(4);
        // b299: a module in an approved curriculum keeps its catalogue credits; b320: the draft carries its own credits for it instead
        // (NACTVET can give a cross-cutting module different credits in different programmes)
        String rule = "{\"yearOfStudy\":1,\"semesterNo\":1,\"minElectives\":1,\"maxElectives\":1}";
        long v2id = v2.get("id").asLong();
        JsonNode own = s.body(s.call(put("/api/academic/curricula/" + v2id), hod, curriculum(List.of(slot(m1, 1, 1, "CORE").replace("}", ",\"credits\":13}"),
                slot(e1, 1, 1, "ELECTIVE"), slot(e2, 1, 1, "ELECTIVE"), slot(m2, 1, 2, "CORE")), rule)).andExpect(status().isOk()));
        for (JsonNode m : own.get("modules")) if (m.get("moduleId").asLong() == m1) {
            assertThat(m.get("credits").asDouble()).isEqualTo(13.0);
            assertThat(m.get("catalogueCredits").asDouble()).isEqualTo(12.0);
        }
        // the catalogue and the approved v1 keep 12
        for (JsonNode m : s.body(s.call(get("/api/academic/curricula/" + id), viewer, null)).get("modules")) {
            if (m.get("moduleId").asLong() == m1) assertThat(m.get("credits").asDouble()).isEqualTo(12.0);
        }
        // an edit that does not send credits keeps the curriculum's own; sending the catalogue's goes back to them
        JsonNode kept = s.body(s.call(put("/api/academic/curricula/" + v2id), hod, curriculum(List.of(slot(m1, 1, 1, "CORE"),
                slot(e1, 1, 1, "ELECTIVE"), slot(e2, 1, 1, "ELECTIVE"), slot(m2, 1, 2, "CORE")), rule)).andExpect(status().isOk()));
        for (JsonNode m : kept.get("modules")) if (m.get("moduleId").asLong() == m1) assertThat(m.get("credits").asDouble()).isEqualTo(13.0);
        JsonNode back = s.body(s.call(put("/api/academic/curricula/" + v2id), hod, curriculum(List.of(slot(m1, 1, 1, "CORE").replace("}", ",\"credits\":12}"),
                slot(e1, 1, 1, "ELECTIVE"), slot(e2, 1, 1, "ELECTIVE"), slot(m2, 1, 2, "CORE")), rule)).andExpect(status().isOk()));
        for (JsonNode m : back.get("modules")) if (m.get("moduleId").asLong() == m1) assertThat(m.hasNonNull("catalogueCredits")).isFalse();
        s.call(put("/api/academic/curricula/" + v2id), hod, curriculum(List.of(slot(m1, 1, 1, "CORE").replace("}", ",\"credits\":13}"),
                slot(e1, 1, 1, "ELECTIVE"), slot(e2, 1, 1, "ELECTIVE"), slot(m2, 1, 2, "CORE")), rule)).andExpect(status().isOk());
        s.call(post("/api/academic/curricula/" + v2.get("id").asLong() + "/approve"), dpa, null).andExpect(status().isOk()); // HOD prepared v2
        JsonNode list = s.body(s.call(get("/api/academic/curricula?programmeId=" + s.inst.programmeId()), viewer, null));
        assertThat(list.findValuesAsString("status")).containsExactly("APPROVED", "APPROVED");
        assertThat(s.body(s.call(get("/api/academic/modules"), viewer, null)).findValuesAsString("usedInCurricula")).contains("2");

        // b387: a draft is discarded (one, or all at once); an approved version is not
        s.call(delete("/api/academic/curricula/" + id), hod, null).andExpect(jsonPath("$.code").value("NOT_A_DRAFT"));
        long v3 = s.body(s.call(post("/api/academic/curricula/" + v2id + "/revise"), hod, null).andExpect(status().isOk())).get("id").asLong();
        s.call(delete("/api/academic/curricula/" + v3), viewer, null).andExpect(status().isForbidden());
        s.call(delete("/api/academic/curricula/" + v3), hod, null).andExpect(status().isNoContent());
        s.call(get("/api/academic/curricula/" + v3), viewer, null).andExpect(status().isNotFound());
        JsonNode again = s.body(s.call(post("/api/academic/curricula/" + v2id + "/revise"), hod, null).andExpect(status().isOk()));
        assertThat(again.get("curriculumVersion").asInt()).isEqualTo(3);
        assertThat(s.body(s.call(post("/api/academic/curricula/discard-drafts"), hod, null).andExpect(status().isOk())).get("discarded").asInt()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/academic/curricula?programmeId=" + s.inst.programmeId()), viewer, null)).findValuesAsString("status"))
                .containsExactly("APPROVED", "APPROVED");

        // another institution sees none of it
        String other = "D" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution o = data.institution(other, BigDecimal.ZERO);
        data.staff(o.tenant(), "admin", Role.INSTITUTION_ADMIN);
        AdmissionScenario os = new AdmissionScenario(mvc, json, other, o);
        String oAdmin = os.staffToken("admin");
        os.call(get("/api/academic/curricula/" + id), oAdmin, null).andExpect(status().isNotFound());
        assertThat(os.body(os.call(get("/api/academic/modules"), oAdmin, null))).isEmpty();
    }

    @Test
    void theCalendarHoldsSemestersAndKeyDates() throws Exception {
        s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-08-01", "2028-02-10", TODAY.minusDays(1), TODAY.plusDays(10), null))
                .andExpect(jsonPath("$.code").value("INVALID_DATES"));
        s.call(post("/api/academic/semesters"), registrar, semester(1, "2027-09-27", "2028-02-10", TODAY, TODAY.plusDays(10), null)).andExpect(status().isForbidden());
        JsonNode sem = s.body(s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY.minusDays(1), TODAY.plusDays(10),
                TODAY.plusDays(20))).andExpect(status().isCreated()));
        assertThat(sem.get("window").asString()).isEqualTo("OPEN");
        s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY, TODAY.plusDays(10), null))
                .andExpect(jsonPath("$.code").value("DUPLICATE_SEMESTER"));
        s.call(post("/api/academic/calendar-events"), dpa, "{\"academicYearId\":" + yearId
                + ",\"kind\":\"EXAMINATIONS\",\"title\":\"Too early\",\"startDate\":\"2027-01-24\",\"endDate\":\"2027-02-04\"}")
                .andExpect(jsonPath("$.code").value("INVALID_DATES"));
        s.call(post("/api/academic/calendar-events"), dpa, "{\"academicYearId\":" + yearId + ",\"semesterId\":" + sem.get("id").asLong()
                + ",\"kind\":\"EXAMINATIONS\",\"title\":\"Semester 1 examinations\",\"startDate\":\"2028-01-24\",\"endDate\":\"2028-02-04\"}").andExpect(status().isCreated());
        JsonNode cal = s.body(s.call(get("/api/academic/calendar?academicYearId=" + yearId), viewer, null).andExpect(status().isOk()));
        assertThat(cal.at("/semesters/0/name").asString()).isEqualTo("Semester 1");
        assertThat(cal.at("/events/0/semesterName").asString()).isEqualTo("Semester 1");
    }

    @Test
    void studentsRegisterForTheSemesterAndRegistryApproves() throws Exception {
        long m1 = module(hod, "ITU 04101", 12), m2 = module(hod, "ITU 04102", 10), e1 = module(hod, "ITU 04103", 8), e2 = module(hod, "ITU 04104", 8);
        long m3 = module(hod, "ITU 04201", 10);
        // b302: a fundamental module is compulsory like a core one
        long cid = s.body(s.call(post("/api/academic/curricula"), hod, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(m2, 1, 1, "FUNDAMENTAL"),
                slot(e1, 1, 1, "ELECTIVE"), slot(e2, 1, 1, "ELECTIVE"), slot(m3, 1, 2, "CORE")),
                "{\"yearOfStudy\":1,\"semesterNo\":1,\"minElectives\":1,\"maxElectives\":1}"))).get("id").asLong();
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(status().isOk());
        long semId = s.body(s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY.minusDays(1), TODAY.plusDays(10),
                TODAY.plusDays(20)))).get("id").asLong();

        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 400);
        s.admit(officer, s.staffToken("dpa"), a, b);
        JsonNode handover = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}"));
        List<Long> ids = new ArrayList<>();
        handover.get("students").forEach(x -> ids.add(x.get("studentId").asLong()));
        String aPhone = s.body(s.call(get("/api/applicant/profile"), a.token(), null)).get("phone").asString();
        long aId = -1, bId = -1;
        String aReg = null, bReg = null;
        for (long id : ids) {
            JsonNode d = s.body(s.call(get("/api/registry/students/" + id), registrar, null));
            if (d.at("/summary/phone").asString().equals(aPhone)) { aId = id; aReg = d.at("/summary/registrationNo").asString(); }
            else { bId = id; bReg = d.at("/summary/registrationNo").asString(); }
        }
        String aTok = studentToken(aReg), bTok = studentToken(bReg);

        // not yet through first registration
        assertThat(s.body(s.call(get("/api/student/semester-registration"), aTok, null).andExpect(status().isOk())).get("state").asString()).isEqualTo("NOT_ACTIVE");
        firstRegistration(aId);
        firstRegistration(bId);

        JsonNode page = s.body(s.call(get("/api/student/semester-registration"), aTok, null));
        assertThat(page.get("state").asString()).isEqualTo("OPEN");
        assertThat(page.get("core").findValuesAsString("code")).containsExactly("ITU 04101", "ITU 04102");
        assertThat(page.get("electives").findValuesAsString("code")).containsExactly("ITU 04103", "ITU 04104");
        assertThat(page.get("minElectives").asInt()).isEqualTo(1);
        assertThat(page.at("/clearance/cleared").asBoolean()).isTrue();

        String url = "/api/student/semester-registration";
        s.call(post(url), aTok, submit(semId, List.of(), true)).andExpect(jsonPath("$.code").value("ELECTIVE_COUNT"));
        s.call(post(url), aTok, submit(semId, List.of(m3), true)).andExpect(jsonPath("$.code").value("NOT_AN_ELECTIVE"));
        s.call(post(url), aTok, submit(semId, List.of(e1), false)).andExpect(jsonPath("$.code").value("DETAILS_NOT_CONFIRMED"));
        JsonNode mine = s.body(s.call(post(url), aTok, submit(semId, List.of(e2), true)).andExpect(status().isOk()));
        assertThat(mine.at("/registration/status").asString()).isEqualTo("SUBMITTED");
        assertThat(mine.at("/registration/totalCredits").decimalValue()).isEqualByComparingTo("30");
        assertThat(mine.at("/registration/modules").findValuesAsString("code")).containsExactly("ITU 04101", "ITU 04102", "ITU 04104");
        assertThat(mine.at("/registration/modules").findValuesAsString("category")).containsExactly("CORE", "FUNDAMENTAL", "ELECTIVE");
        assertThat(mine.at("/registration/late").asBoolean()).isFalse();
        // a change of mind before approval replaces the elective
        mine = s.body(s.call(post(url), aTok, submit(semId, List.of(e1), true)));
        assertThat(mine.at("/registration/modules").findValuesAsString("code")).containsExactly("ITU 04101", "ITU 04102", "ITU 04103");

        // the second student registers after the Bursar requires the first instalment: blocked
        requireFirstInstalment();
        s.call(post(url), bTok, submit(semId, List.of(e1), true)).andExpect(jsonPath("$.code").value("FINANCIAL_CLEARANCE_REQUIRED"));

        // Registry approves; approval re-checks fees, so the first student must now pay as well
        long regId = mine.at("/registration/id").asLong();
        JsonNode list = s.body(s.call(get("/api/registry/semester-registrations?semesterId=" + semId), viewer, null).andExpect(status().isOk()));
        assertThat(list.findValuesAsString("registrationNo")).containsExactly(aReg);
        s.call(post("/api/registry/semester-registrations/" + regId + "/approve"), viewer, null).andExpect(status().isForbidden());
        s.call(post("/api/registry/semester-registrations/" + regId + "/approve"), registrar, null).andExpect(jsonPath("$.code").value("FINANCIAL_CLEARANCE_REQUIRED"));
        JsonNode all = s.body(s.call(post("/api/registry/semester-registrations/approve-all"), registrar, "{\"semesterId\":" + semId + "}"));
        assertThat(all.get("approved").asInt()).isZero();
        assertThat(all.get("skipped").get(0).asString()).startsWith(aReg + ": TZS ");
        payAnnualFees(a);
        s.call(post("/api/registry/semester-registrations/" + regId + "/approve"), registrar, null)
                .andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.decidedByName").value("Staff registrar"));
        s.call(post(url), aTok, submit(semId, List.of(e2), true)).andExpect(jsonPath("$.code").value("ALREADY_APPROVED"));

        // the second pays, registers, is returned for correction and registers again
        payAnnualFees(b);
        long bReg2 = s.body(s.call(post(url), bTok, submit(semId, List.of(e2), true))).at("/registration/id").asLong();
        s.call(post("/api/registry/semester-registrations/" + bReg2 + "/reject"), registrar, "{\"note\":\"\"}").andExpect(status().isBadRequest());
        s.call(post("/api/registry/semester-registrations/" + bReg2 + "/reject"), registrar, "{\"note\":\"Take ITU 04103 as advised by your HOD\"}")
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertThat(s.body(s.call(get(url), bTok, null)).at("/registration/decisionNote").asString()).isEqualTo("Take ITU 04103 as advised by your HOD");
        s.call(post(url), bTok, submit(semId, List.of(e1), true)).andExpect(jsonPath("$.registration.status").value("SUBMITTED"));
        assertThat(s.body(s.call(post("/api/registry/semester-registrations/approve-all"), registrar, "{\"semesterId\":" + semId + "}")).get("approved").asInt()).isEqualTo(1);

        JsonNode summary = s.body(s.call(get("/api/registry/semester-registrations/summary?semesterId=" + semId), registrar, null));
        assertThat(summary.at("/byStatus/APPROVED").asInt()).isEqualTo(2);
        assertThat(summary.get("notRegistered").asInt()).isZero();

        // reports: registration status and the class list of the elective
        JsonNode st = s.body(s.call(get("/api/reports/REG-06?semesterId=" + semId), registrar, null).andExpect(status().isOk()));
        assertThat(st.at("/rows/0/2").asInt()).isEqualTo(2);
        assertThat(st.at("/rows/0/4").asInt()).isEqualTo(2);
        JsonNode cl = s.body(s.call(get("/api/reports/REG-07?semesterId=" + semId + "&moduleId=" + e1), registrar, null));
        assertThat(cl.get("rowCount").asInt()).isEqualTo(2);
        assertThat(cl.at("/rows/0/6").asString()).isEqualTo("Elective");
        assertThat(s.body(s.call(get("/api/reports/REG-07?semesterId=" + semId + "&moduleId=" + e2), registrar, null)).get("rowCount").asInt()).isZero();
    }

    @Test
    void registryRegistersStudentsInBulkWithTheSameChecks() throws Exception {
        // b231: core modules only, no electives to choose
        long m1 = module(hod, "ITU 04101", 12), m2 = module(hod, "ITU 04102", 10), m3 = module(hod, "ITU 04201", 10);
        long cid = s.body(s.call(post("/api/academic/curricula"), hod, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(m2, 1, 1, "CORE"), slot(m3, 1, 2, "CORE")), "")))
                .get("id").asLong();
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(status().isOk());
        long semId = s.body(s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY.minusDays(1), TODAY.plusDays(10),
                TODAY.plusDays(20)))).get("id").asLong();
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 400);
        s.admit(officer, s.staffToken("dpa"), a, b);
        JsonNode handover = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}"));
        for (JsonNode x : handover.get("students")) firstRegistration(x.get("studentId").asLong());
        // the first instalment is required: only the student who paid is registered
        requireFirstInstalment();
        payAnnualFees(a);
        String body = "{\"semesterId\":" + semId + ",\"approve\":true}";
        s.call(post("/api/registry/semester-registrations/register-all"), viewer, body).andExpect(status().isForbidden());
        JsonNode started = s.body(s.call(post("/api/registry/semester-registrations/register-all?background=true"), registrar, body).andExpect(status().isAccepted()));
        JsonNode job = started;
        for (int i = 0; i < 100 && "RUNNING".equals(job.get("state").asString()); i++) {
            Thread.sleep(100);
            job = s.body(s.call(get("/api/jobs/" + started.get("id").asString()), registrar, null));
        }
        assertThat(job.get("state").asString()).isEqualTo("DONE");
        JsonNode r = job.get("result");
        assertThat(r.get("students").asInt()).isEqualTo(2);
        assertThat(r.get("registered").asInt()).isEqualTo(1);
        assertThat(r.get("approved").asInt()).isEqualTo(1);
        assertThat(r.at("/reasons/Fees not cleared").asInt()).isEqualTo(1);
        JsonNode list = s.body(s.call(get("/api/registry/semester-registrations?semesterId=" + semId + "&status=APPROVED"), registrar, null));
        assertThat(list).hasSize(1);
        assertThat(list.at("/0/modules").findValuesAsString("code")).containsExactly("ITU 04101", "ITU 04102");
        // again, after the second pays: the approved one is left as it is
        payAnnualFees(b);
        JsonNode again = s.body(s.call(post("/api/registry/semester-registrations/register-all"), registrar, body).andExpect(status().isOk()));
        assertThat(again.get("students").asInt()).isEqualTo(1);
        assertThat(again.get("approved").asInt()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/registry/semester-registrations/summary?semesterId=" + semId), registrar, null)).get("notRegistered").asInt()).isZero();
    }

    @Test
    void registrationFollowsTheSemesterWindow() throws Exception {
        long m1 = module(hod, "ITU 04101", 12), m2 = module(hod, "ITU 04201", 12);
        long cid = s.body(s.call(post("/api/academic/curricula"), hod, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(m2, 1, 2, "CORE")), ""))).get("id").asLong();
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(status().isOk());
        long closed = s.body(s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY.minusDays(30), TODAY.minusDays(10),
                TODAY.minusDays(1)))).get("id").asLong();
        long future = s.body(s.call(post("/api/academic/semesters"), dpa, semester(2, "2028-03-06", "2028-07-28", TODAY.plusDays(30), TODAY.plusDays(40), null)))
                .get("id").asLong();
        Applicant a = s.apply("S0101/0001");
        s.admit(officer, dpa, a);
        long id = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}")).at("/students/0/studentId").asLong();
        String reg = s.body(s.call(get("/api/registry/students/" + id), registrar, null)).at("/summary/registrationNo").asString();
        firstRegistration(id);
        String tok = studentToken(reg);
        JsonNode page = s.body(s.call(get("/api/student/semester-registration"), tok, null));
        assertThat(page.get("state").asString()).isEqualTo("NOT_OPEN"); // the next semester to open is shown
        assertThat(page.at("/semester/id").asLong()).isEqualTo(future);
        s.call(post("/api/student/semester-registration"), tok, submit(future, List.of(), true)).andExpect(jsonPath("$.code").value("REGISTRATION_NOT_OPEN"));
        s.call(post("/api/student/semester-registration"), tok, submit(closed, List.of(), true)).andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    void lateRegistrationIsBilledOnceAndAWithdrawalProposesWaiversOfWhatIsUnpaid() throws Exception {
        long m1 = module(hod, "ITU 04101", 12), m2 = module(hod, "ITU 04201", 12);
        long cid = s.body(s.call(post("/api/academic/curricula"), hod, curriculum(List.of(slot(m1, 1, 1, "CORE"), slot(m2, 1, 2, "CORE")), ""))).get("id").asLong();
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(status().isOk());
        // a late fee needs a late period
        s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY.minusDays(20), TODAY.minusDays(5), null, 20000))
                .andExpect(jsonPath("$.code").value("LATE_FEE_WITHOUT_LATE_PERIOD"));
        JsonNode sem = s.body(s.call(post("/api/academic/semesters"), dpa, semester(1, "2027-09-27", "2028-02-10", TODAY.minusDays(20), TODAY.minusDays(5),
                TODAY.plusDays(5), 20000)).andExpect(status().isCreated()));
        assertThat(sem.get("lateRegistrationFee").decimalValue()).isEqualByComparingTo("20000");
        assertThat(sem.get("window").asString()).isEqualTo("LATE");
        long semId = sem.get("id").asLong();

        Applicant a = s.apply("S0101/0001");
        s.admit(officer, dpa, a);
        // annual fees billed (no clearance gate): they stay unpaid
        long reg = s.body(s.call(post("/api/finance/fee-items"), accountant,
                "{\"code\":\"REG\",\"name\":\"Registration fee\",\"category\":\"REGISTRATION\",\"allocationPriority\":10,\"active\":true}")).get("id").asLong();
        long st = s.body(s.call(post("/api/finance/fee-structures"), accountant, "{\"academicYearId\":" + yearId + ",\"programmeId\":" + s.inst.programmeId()
                + ",\"yearOfStudy\":1,\"lines\":[{\"feeItemId\":" + reg + ",\"amount\":50000,\"instalment\":1}]}")).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + st + "/approve"), bursar, null).andExpect(status().isOk());
        s.call(post("/api/finance/billing-runs"), accountant, "{\"academicYearId\":" + yearId + "}").andExpect(status().isOk());
        long id = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}")).at("/students/0/studentId").asLong();
        String regNo = s.body(s.call(get("/api/registry/students/" + id), registrar, null)).at("/summary/registrationNo").asString();
        firstRegistration(id);
        String tok = studentToken(regNo);

        JsonNode page = s.body(s.call(get("/api/student/semester-registration"), tok, null));
        assertThat(page.get("state").asString()).isEqualTo("LATE");
        assertThat(page.get("message").asString()).contains("TZS 20,000");
        String url = "/api/student/semester-registration";
        JsonNode r1 = s.body(s.call(post(url), tok, submit(semId, List.of(), true)).andExpect(status().isOk())).get("registration");
        assertThat(r1.get("late").asBoolean()).isTrue();
        assertThat(r1.at("/lateFee/amount").decimalValue()).isEqualByComparingTo("20000");
        assertThat(r1.at("/lateFee/status").asString()).isEqualTo("ISSUED");
        assertThat(r1.at("/lateFee/controlNo").asString()).isNotBlank();
        long firstInvoice = r1.at("/lateFee/invoiceId").asLong();
        // cancelling the registration cancels the unpaid late fee; registering again bills it again, once
        s.call(post(url + "/" + r1.get("id").asLong() + "/cancel"), tok, null).andExpect(status().isOk());
        JsonNode r2 = s.body(s.call(post(url), tok, submit(semId, List.of(), true))).get("registration");
        long secondInvoice = r2.at("/lateFee/invoiceId").asLong();
        assertThat(secondInvoice).isNotEqualTo(firstInvoice);
        assertThat(s.body(s.call(post(url), tok, submit(semId, List.of(), true))).at("/registration/lateFee/invoiceId").asLong()).isEqualTo(secondInvoice);
        JsonNode account = s.body(s.call(get("/api/student/account"), tok, null));
        assertThat(account.get("invoices").findParents("purpose").stream().filter(i -> i.get("purpose").asString().equals("LATE_REGISTRATION"))
                .map(i -> i.get("status").asString()).toList()).containsExactlyInAnyOrder("CANCELLED", "ISSUED");
        assertThat(s.body(s.call(get("/api/registry/semester-registrations/" + r2.get("id").asLong()), registrar, null)).at("/lateFee/balance").decimalValue())
                .isEqualByComparingTo("20000");

        // the student withdraws: the bursary is asked to waive what is unpaid (annual fees and the late fee), and decides
        long change = s.body(s.call(post("/api/registry/students/" + id + "/status-changes"), registrar,
                "{\"type\":\"WITHDRAWAL\",\"reason\":\"Moved abroad with family\",\"reference\":\"WD/3/2027\",\"effectiveDate\":\"" + TODAY + "\"}")).get("id").asLong();
        s.call(post("/api/registry/status-changes/" + change + "/decision"), dpa, "{\"approve\":true}").andExpect(jsonPath("$.state").value("APPLIED"));
        JsonNode list = s.body(s.call(get("/api/finance/adjustments"), bursar, null));
        List<JsonNode> raised = list.findParents("origin").stream().filter(x -> "STATUS_CHANGE".equals(x.get("origin").asString())).toList();
        assertThat(raised).hasSize(2);
        assertThat(raised.stream().map(x -> x.get("amount").decimalValue().intValue()).toList()).containsExactlyInAnyOrder(50000, 20000);
        assertThat(raised.get(0).get("kind").asString()).isEqualTo("WAIVER");
        assertThat(raised.get(0).get("status").asString()).isEqualTo("PENDING");
        assertThat(raised.get(0).get("evidenceRef").asString()).isEqualTo("WD/3/2027");
        assertThat(raised.get(0).get("reason").asString()).contains("withdrew");
        long lateWaiver = raised.stream().filter(x -> x.get("amount").decimalValue().intValue() == 20000).findFirst().orElseThrow().get("id").asLong();
        s.call(post("/api/finance/adjustments/" + lateWaiver + "/approve"), bursar, "{}").andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(s.body(s.call(get("/api/registry/semester-registrations/" + r2.get("id").asLong()), registrar, null)).at("/lateFee/balance").decimalValue())
                .isZero();
    }

    // ------------------------------------------------------------------ helpers

    private long module(String token, String code, int credits) throws Exception {
        return s.body(s.call(post("/api/academic/modules"), token, moduleJson(code, credits)).andExpect(status().isCreated())).get("id").asLong();
    }

    private static String moduleJson(String code, int credits) {
        return "{\"code\":\"" + code + "\",\"title\":\"Module " + code + "\",\"credits\":" + credits + ",\"ntaLevel\":4,\"assessmentType\":\"GRADED\",\"active\":true}";
    }

    private static String slot(long moduleId, int year, int sem, String category) {
        return "{\"moduleId\":" + moduleId + ",\"yearOfStudy\":" + year + ",\"semesterNo\":" + sem + ",\"category\":\"" + category + "\"}";
    }

    private String curriculum(List<String> modules, String rules) {
        return "{\"programmeId\":" + s.inst.programmeId() + ",\"effectiveYearId\":" + yearId + ",\"modules\":[" + String.join(",", modules)
                + "],\"electiveRules\":[" + rules + "]}";
    }

    private String semester(int no, String start, String end, LocalDate opens, LocalDate closes, LocalDate late) {
        return "{\"academicYearId\":" + yearId + ",\"semesterNo\":" + no + ",\"name\":\"Semester " + no + "\",\"startDate\":\"" + start + "\",\"endDate\":\""
                + end + "\",\"registrationOpens\":\"" + opens + "\",\"registrationCloses\":\"" + closes + "\",\"lateRegistrationCloses\":"
                + (late == null ? "null" : "\"" + late + "\"") + "}";
    }

    private String semester(int no, String start, String end, LocalDate opens, LocalDate closes, LocalDate late, int lateFee) {
        String base = semester(no, start, end, opens, closes, late);
        return base.substring(0, base.length() - 1) + ",\"lateRegistrationFee\":" + lateFee + "}";
    }

    private static String submit(long semesterId, List<Long> electives, boolean confirmed) {
        return "{\"semesterId\":" + semesterId + ",\"electiveModuleIds\":" + electives + ",\"detailsConfirmed\":" + confirmed + "}";
    }

    private void firstRegistration(long studentId) throws Exception {
        s.call(put("/api/registry/students/" + studentId + "/first-registration"), registrar,
                "{\"documents\":[{\"item\":\"Original CSEE certificate\",\"verified\":true}]}").andExpect(status().isOk());
        s.call(post("/api/registry/students/" + studentId + "/first-registration/approve"), registrar, null).andExpect(status().isOk());
    }

    private String studentToken(String regNo) throws Exception {
        return s.body(s.call(post("/api/student-auth/login"), null, "{\"login\":\"" + regNo + "\",\"password\":\"Kifaru#Mto47\"}").andExpect(status().isOk()))
                .get("accessToken").asString();
    }

    private void requireFirstInstalment() throws Exception {
        long reg = s.body(s.call(post("/api/finance/fee-items"), accountant,
                "{\"code\":\"REG\",\"name\":\"Registration fee\",\"category\":\"REGISTRATION\",\"allocationPriority\":10,\"active\":true}")).get("id").asLong();
        long st = s.body(s.call(post("/api/finance/fee-structures"), accountant, "{\"academicYearId\":" + yearId + ",\"programmeId\":" + s.inst.programmeId()
                + ",\"yearOfStudy\":1,\"lines\":[{\"feeItemId\":" + reg + ",\"amount\":50000,\"instalment\":1}]}")).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + st + "/approve"), bursar, null).andExpect(status().isOk());
        s.call(post("/api/finance/billing-runs"), accountant, "{\"academicYearId\":" + yearId + "}").andExpect(status().isOk());
        s.call(put("/api/finance/clearance-gates/REGISTRATION"), bursar, "{\"enabled\":true,\"minPercentPaid\":0,\"firstInstalmentRequired\":true}")
                .andExpect(status().isOk());
    }

    private void payAnnualFees(Applicant a) throws Exception {
        for (JsonNode inv : s.body(s.call(get("/api/applicant/account"), a.token(), null)).get("invoices")) {
            if (inv.get("purpose").asString().equals("ANNUAL_FEES") && inv.get("balance").decimalValue().signum() > 0) {
                s.call(post("/api/applicant/invoices/" + inv.get("id").asLong() + "/simulate-payment"), a.token(), "{}").andExpect(status().isOk());
            }
        }
    }

    private static List<String> texts(JsonNode arr) {
        List<String> out = new ArrayList<>();
        arr.forEach(x -> out.add(x.asString()));
        return out;
    }
}
