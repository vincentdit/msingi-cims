package tz.co.msingi.cims.exams.nactvet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.exams.RegulationDefaults;
import tz.co.msingi.cims.integration.nactvet.NactvetMarksClient;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetMarksClient;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * FR-EXM-16: students' CA components and SE results from NACTVET into the mark sheets not yet submitted, graded by the module's own
 * weights and pass marks from NACTVET's curriculum.
 */
@IntegrationTest
class NactvetMarksIT {

    static final String ID = "1b6c88deba258d0f16439fc782e76a5d62a9d6c0";
    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingVenue":"Main Hall","documentsToBring":["Original CSEE certificate"],
             "signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";
    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired NactvetMarksClient client;

    AdmissionScenario s;
    TestData.Institution inst;
    String hod, dpa, officer, registrar, exams, lecturer;
    long yearId;
    SimulatedNactvetMarksClient nactvet;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "K" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "dpa", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "hod", Role.HEAD_OF_DEPARTMENT);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "exams", Role.EXAMINATIONS_OFFICER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        hod = s.staffToken("hod");
        dpa = s.staffToken("dpa");
        officer = s.staffToken("officer");
        registrar = s.staffToken("registrar");
        exams = s.staffToken("exams");
        lecturer = s.staffToken("lecturer");
        s.call(put("/api/admission/windows/" + inst.windowId() + "/joining-instructions"), officer, INSTRUCTIONS).andExpect(status().isOk());
        yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), officer, null)).get("academicYearId").asLong();
        nactvet = AopTestUtils.getTargetObject(client);
        nactvet.clear();
    }

    @AfterEach
    void tearDown() {
        nactvet.clear();
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    @Test
    void marksFromNactvetFillTheMarkSheetsAndAreGradedByTheModulesRules() throws Exception {
        s.call(post("/api/exams/regulations"), exams, json.writeValueAsString(RegulationDefaults.ntaCertificate(yearId))).andExpect(status().isCreated());
        long m1 = module("ITU 04101"), m2 = module("ITU 04102");
        // NACTVET's curriculum gave ITU 04101 its own rules: CA 40 (20 to pass), SE 60 from a written (20) and a practical (40) paper,
        // and 40 of the 60 SE marks to pass
        db(() -> jdbc.update("""
                update modules set ca_weight = 40, se_weight = 60, ca_pass_mark = 20, se_pass_mark = 40, se_written_weight = 20, se_practical_weight = 40
                where id = ?""", m1));
        JsonNode catalogue = s.body(s.call(get("/api/academic/modules"), hod, null));
        JsonNode own = catalogue.findParents("code").stream().filter(x -> x.get("code").asString().equals("ITU 04101")).findFirst().orElseThrow();
        assertThat(own.at("/assessment/sePassMark").decimalValue()).isEqualByComparingTo("40");
        assertThat(own.at("/assessment/practicalWeight").decimalValue()).isEqualByComparingTo("40");
        assertThat(catalogue.findParents("code").stream().filter(x -> x.get("code").asString().equals("ITU 04102")).findFirst().orElseThrow()
                .path("assessment").isEmpty()).isTrue();
        String[] reg = classOfThree(m1, m2);
        long semId = semesterId;
        String sem = "{\"semesterId\":" + semId + "}";
        s.call(post("/api/exams/offerings/setup"), exams, sem).andExpect(status().isOk());
        s.approvePlans(dpa, semId);
        Map<String, Long> off = new HashMap<>();
        s.body(s.call(get("/api/exams/offerings?semesterId=" + semId), exams, null)).forEach(o -> off.put(o.get("code").asString(), o.get("id").asLong()));

        // the module's own plan: coursework, written and practical papers
        JsonNode v1 = s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04101")), exams, null));
        assertThat(v1.get("components").findValuesAsString("name")).containsExactly("Written test I", "Written examination", "Practical examination");
        assertThat(v1.get("sePassMark").decimalValue()).isEqualByComparingTo("40");
        JsonNode v2 = s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04102")), exams, null));
        assertThat(v2.get("components").findValuesAsString("name")).containsExactly("Written test I", "Semester examination");

        // what NACTVET holds (the first student's ITU 04101 as in NACTVET's own sample: CA 26.5, WR 67%, PR 61%, SE 37.8)
        nactvet.give(reg[0], "ITU 04101", dec("26.5"), dec("67"), dec("61"), dec("37.8"), true);
        nactvet.give(reg[0], "XYZ 09999", dec("30"), dec("50"), null, dec("30"), true);
        nactvet.give(reg[1], "ITU 04101", dec("30"), dec("70"), dec("70"), dec("42"), false);
        nactvet.give(reg[1], "ITU 04102", dec("35"), dec("45"), null, dec("27"), true);

        s.call(get("/api/exams/nactvet-marks?semesterId=" + semId), lecturer, null).andExpect(status().isForbidden());
        s.call(get("/api/exams/nactvet-marks?semesterId=" + semId), exams, null).andExpect(jsonPath("$.nactvetSemester").value("ONE"))
                .andExpect(jsonPath("$.programmes[0].students").value(3)).andExpect(jsonPath("$.programmes[0].nactvetProgrammeId").doesNotExist());
        JsonNode students = s.body(s.call(get("/api/exams/nactvet-marks/students?semesterId=" + semId + "&programmeId=" + inst.programmeId()), exams, null));
        assertThat(students).hasSize(3);
        assertThat(students.get(0).get("level").asString()).isEqualTo("NTA4");
        List<Long> ids = new ArrayList<>();
        students.forEach(x -> ids.add(x.get("studentId").asLong()));
        String fetch = "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + ",\"intake\":\"SEPT\",\"studentIds\":" + ids + "}";
        s.call(post("/api/exams/nactvet-marks/fetch"), exams, fetch).andExpect(jsonPath("$.code").value("NACTVET_ID_MISSING"));
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"" + ID + "\"}")
                .andExpect(status().isOk());
        s.call(post("/api/exams/nactvet-marks/apply"), exams, "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + "}")
                .andExpect(jsonPath("$.code").value("NOTHING_FETCHED"));

        JsonNode fetched = s.body(s.call(post("/api/exams/nactvet-marks/fetch"), exams, fetch).andExpect(status().isOk()));
        Map<String, JsonNode> byReg = new HashMap<>();
        fetched.forEach(x -> byReg.put(x.get("registrationNo").asString(), x));
        assertThat(byReg.get(reg[0]).get("caModules").asInt()).isEqualTo(2);
        assertThat(byReg.get(reg[1]).get("seModules").asInt()).isEqualTo(2);
        assertThat(byReg.get(reg[2]).get("message").asString()).isEqualTo("No records found");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from integration_calls where system = 'NACTVET_MARKS'", Integer.class))).isEqualTo(6);
        assertThat(db(() -> jdbc.queryForObject("select ca_components::text from nactvet_student_marks where module_code = 'ITU 04101' and ca_total = 26.5",
                String.class))).contains("WRI");

        // into the mark sheets
        JsonNode applied = s.body(s.call(post("/api/exams/nactvet-marks/apply"), exams,
                "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + ",\"replace\":false}").andExpect(status().isOk()));
        assertThat(applied.get("modules").asInt()).isEqualTo(2);
        assertThat(applied.get("seNotConfirmed").asInt()).isEqualTo(1);
        assertThat(applied.get("skipped").toString()).contains("XYZ 09999: not set up for this semester");

        Map<String, JsonNode> r1 = rows(s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04101")), exams, null)));
        // 26.5 CA; SE = 67% of 20 + 61% of 40 = 37.8; 64 overall, but the module needs 40 of the 60 SE marks
        assertThat(r1.get(reg[0]).get("caTotal").decimalValue()).isEqualByComparingTo("26.5");
        assertThat(r1.get(reg[0]).get("seTotal").decimalValue()).isEqualByComparingTo("37.8");
        assertThat(r1.get(reg[0]).get("total").decimalValue()).isEqualByComparingTo("64");
        assertThat(r1.get(reg[0]).get("remark").asString()).isEqualTo("FAIL");
        assertThat(r1.get(reg[0]).get("failReason").asString()).isEqualTo("Examination 37.8 is below the pass mark of 40");
        // the second student's examination is not confirmed at NACTVET yet: coursework only
        assertThat(r1.get(reg[1]).get("caTotal").decimalValue()).isEqualByComparingTo("30");
        assertThat(r1.get(reg[1]).get("remark").asString()).isEqualTo("INCOMPLETE");
        Map<String, JsonNode> r2 = rows(s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04102")), exams, null)));
        assertThat(r2.get(reg[1]).get("seTotal").decimalValue()).isEqualByComparingTo("27");
        assertThat(r2.get(reg[1]).get("failReason").asString()).isEqualTo("Examination 27 is below the pass mark of 30");

        // NACTVET changes a mark: kept unless replacing
        nactvet.give(reg[0], "ITU 04101", dec("30"), dec("80"), dec("75"), dec("46"), true);
        s.call(post("/api/exams/nactvet-marks/fetch"), exams, fetch).andExpect(status().isOk());
        JsonNode keep = s.body(s.call(post("/api/exams/nactvet-marks/apply"), exams,
                "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + ",\"replace\":false}"));
        assertThat(keep.get("kept").asInt()).isEqualTo(3);
        assertThat(rows(s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04101")), exams, null))).get(reg[0]).get("caTotal").decimalValue())
                .isEqualByComparingTo("26.5");
        s.call(post("/api/exams/nactvet-marks/apply"), exams, "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + ",\"replace\":true}")
                .andExpect(status().isOk());
        JsonNode after = rows(s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04101")), exams, null))).get(reg[0]);
        assertThat(after.get("caTotal").decimalValue()).isEqualByComparingTo("30");
        assertThat(after.get("seTotal").decimalValue()).isEqualByComparingTo("46");
        assertThat(after.get("remark").asString()).isEqualTo("PASS");
        s.call(get("/api/exams/nactvet-marks/students?semesterId=" + semId + "&programmeId=" + inst.programmeId()), exams, null)
                .andExpect(jsonPath("$[?(@.registrationNo == '" + reg[0] + "')].modules[0].appliedAt").exists());
        s.call(get("/api/exams/nactvet-marks?semesterId=" + semId), exams, null).andExpect(jsonPath("$.programmes[0].fetched").value(2))
                .andExpect(jsonPath("$.programmes[0].applied").value(2));
    }

    @Test
    void theWholeClassIsCheckedAtNactvetInTheBackgroundAndWhatIsWrongThereComesOutInTheUploadWorkbook() throws Exception {
        s.call(post("/api/exams/regulations"), exams, json.writeValueAsString(RegulationDefaults.ntaCertificate(yearId))).andExpect(status().isCreated());
        long m1 = module("ITU 04101"), m2 = module("ITU 04102");
        db(() -> jdbc.update("""
                update modules set ca_weight = 40, se_weight = 60, ca_pass_mark = 20, se_pass_mark = 40, se_written_weight = 20, se_practical_weight = 40
                where id = ?""", m1));
        String[] reg = classOfThree(m1, m2);
        long semId = semesterId;
        long pid = inst.programmeId();
        s.call(post("/api/exams/offerings/setup"), exams, "{\"semesterId\":" + semId + "}").andExpect(status().isOk());
        s.approvePlans(dpa, semId);
        String check = "{\"semesterId\":" + semId + ",\"programmeId\":" + pid + ",\"intake\":\"SEPT\"}";
        s.call(post("/api/exams/nactvet-marks/checks"), exams, check).andExpect(jsonPath("$.code").value("NACTVET_ID_MISSING"));
        s.call(put("/api/academic/programmes/" + pid + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"" + ID + "\"}").andExpect(status().isOk());

        // CIMS's marks, here taken from NACTVET once
        nactvet.give(reg[0], "ITU 04101", dec("26.5"), dec("67"), dec("61"), dec("37.8"), true);
        nactvet.give(reg[1], "ITU 04101", dec("30"), dec("70"), dec("70"), dec("42"), true);
        nactvet.give(reg[1], "ITU 04102", dec("35"), dec("45"), null, dec("27"), true);
        JsonNode students = s.body(s.call(get("/api/exams/nactvet-marks/students?semesterId=" + semId + "&programmeId=" + pid), exams, null));
        List<Long> ids = new ArrayList<>();
        students.forEach(x -> ids.add(x.get("studentId").asLong()));
        s.call(post("/api/exams/nactvet-marks/fetch"), exams, "{\"semesterId\":" + semId + ",\"programmeId\":" + pid + ",\"intake\":\"SEPT\",\"studentIds\":" + ids + "}")
                .andExpect(status().isOk());
        s.call(post("/api/exams/nactvet-marks/apply"), exams, "{\"semesterId\":" + semId + ",\"programmeId\":" + pid + ",\"replace\":true}")
                .andExpect(status().isOk());

        // later NACTVET has: the first student's ITU 04101 the same and a module CIMS does not have; the second student's ITU 04102 CA
        // differently, and nothing for ITU 04101 any more
        nactvet.clear();
        nactvet.give(reg[0], "ITU 04101", dec("26.5"), dec("67"), dec("61"), dec("37.8"), true);
        nactvet.give(reg[0], "XYZ 09999", dec("30"), dec("50"), null, dec("30"), true);
        nactvet.give(reg[1], "ITU 04102", dec("20"), dec("45"), null, dec("27"), true);

        s.call(post("/api/exams/nactvet-marks/checks"), lecturer, check).andExpect(status().isForbidden());
        s.call(get("/api/exams/nactvet-marks/comparison?semesterId=" + semId + "&programmeId=" + pid), lecturer, null).andExpect(status().isForbidden());
        JsonNode started = s.body(s.call(post("/api/exams/nactvet-marks/checks"), exams, check).andExpect(status().isOk()));
        assertThat(started.get("students").asInt()).isEqualTo(3);
        long checkId = started.get("id").asLong();
        JsonNode done = null;
        for (int i = 0; i < 200; i++) {
            done = s.body(s.call(get("/api/exams/nactvet-marks/checks/" + checkId), exams, null));
            if (done.get("status").asString().matches("DONE|FAILED")) break;
            Thread.sleep(100);
        }
        assertThat(done.get("status").asString()).isEqualTo("DONE");
        assertThat(done.get("asked").asInt()).isEqualTo(3);
        s.call(post("/api/exams/nactvet-marks/checks/" + checkId + "/resume"), exams, null).andExpect(jsonPath("$.code").value("NOT_STOPPED"));

        JsonNode c = s.body(s.call(get("/api/exams/nactvet-marks/comparison?semesterId=" + semId + "&programmeId=" + pid), exams, null).andExpect(status().isOk()));
        assertThat(c.get("studentsAsked").asInt()).isEqualTo(3);
        assertThat(c.at("/latest/id").asLong()).isEqualTo(checkId);
        Map<String, JsonNode> lines = new HashMap<>();
        c.get("lines").forEach(l -> lines.put(l.get("registrationNo").asString() + "|" + l.get("moduleCode").asString(), l));
        assertThat(lines.get(reg[0] + "|ITU 04101").get("outcome").asString()).isEqualTo("SAME");
        assertThat(lines.get(reg[0] + "|XYZ 09999").get("outcome").asString()).isEqualTo("NOT_IN_CIMS");
        assertThat(lines.get(reg[1] + "|ITU 04101").get("outcome").asString()).isEqualTo("NOT_AT_NACTVET");
        JsonNode diff = lines.get(reg[1] + "|ITU 04102");
        assertThat(diff.get("outcome").asString()).isEqualTo("DIFFERENT");
        assertThat(diff.get("note").asString()).isEqualTo("CA 35 in CIMS, 20 at NACTVET");
        assertThat(c.at("/totals/DIFFERENT").asInt()).isEqualTo(1);
        JsonNode fix = s.body(s.call(get("/api/exams/nactvet-marks/comparison?semesterId=" + semId + "&programmeId=" + pid + "&outcome=TO_FIX"), exams, null));
        assertThat(fix.get("lines").findValuesAsString("outcome")).allMatch(o -> o.equals("DIFFERENT") || o.equals("NOT_AT_NACTVET")).isNotEmpty();
        JsonNode itu = null;
        for (JsonNode m : c.get("modules")) if (m.get("moduleCode").asString().equals("ITU 04102")) itu = m;
        assertThat(itu.get("different").asInt()).isEqualTo(1);

        // the workbook of what to fix: the CA NACTVET has differently or not at all; the SE it has right is left out
        byte[] book = s.call(get("/api/exams/nactvet-marks/workbook?semesterId=" + semId + "&programmeId=" + pid + "&onlyToFix=true"), exams, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(book))) {
            assertThat(wb.getSheet("Summary").getRow(0).getCell(1).getStringCellValue()).doesNotStartWith("N");
            org.apache.poi.ss.usermodel.Sheet ca = wb.getSheet("CA");
            List<String> rows = new ArrayList<>();
            for (int i = 1; i <= ca.getLastRowNum(); i++) {
                rows.add(ca.getRow(i).getCell(1).getStringCellValue() + "|" + ca.getRow(i).getCell(5).getStringCellValue() + "|"
                        + ca.getRow(i).getCell(8).getNumericCellValue());
            }
            assertThat(rows).contains(reg[1] + "|ITU 04102|35.0", reg[1] + "|ITU 04101|30.0").doesNotContain(reg[0] + "|ITU 04101|26.5");
            org.apache.poi.ss.usermodel.Sheet se = wb.getSheet("SE");
            for (int i = 1; i <= se.getLastRowNum(); i++) {
                assertThat(se.getRow(i).getCell(5).getStringCellValue()).isNotEqualTo("ITU 04102");
            }
        }
        byte[] all = s.call(get("/api/exams/nactvet-marks/workbook?semesterId=" + semId + "&programmeId=" + pid), exams, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(all))) {
            org.apache.poi.ss.usermodel.Sheet se = wb.getSheet("SE");
            boolean found = false;
            for (int i = 1; i <= se.getLastRowNum(); i++) {
                org.apache.poi.ss.usermodel.Row r = se.getRow(i);
                if (r.getCell(1).getStringCellValue().equals(reg[0]) && r.getCell(5).getStringCellValue().equals("ITU 04101")) {
                    found = true;
                    assertThat(r.getCell(7).getNumericCellValue()).isEqualTo(67.0);
                    assertThat(r.getCell(8).getNumericCellValue()).isEqualTo(61.0);
                    assertThat(r.getCell(9).getNumericCellValue()).isEqualTo(37.8);
                }
            }
            assertThat(found).isTrue();
        }
        // one check at a time per class
        s.call(post("/api/exams/nactvet-marks/checks"), exams, check).andExpect(status().isOk());
        s.call(post("/api/exams/nactvet-marks/checks"), exams, check).andExpect(jsonPath("$.code").value("CHECK_RUNNING"));
    }

    // ------------------------------------------------------------------ set-up

    long semesterId;

    private String[] classOfThree(long m1, long m2) throws Exception {
        long cid = s.body(s.call(post("/api/academic/curricula"), hod, "{\"programmeId\":" + inst.programmeId() + ",\"effectiveYearId\":" + yearId
                + ",\"modules\":[" + slot(m1, 1) + "," + slot(m2, 1) + "," + slot(module("ITU 04201"), 2) + "],\"electiveRules\":[]}")).get("id").asLong();
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(status().isOk());
        semesterId = s.body(s.call(post("/api/academic/semesters"), dpa, "{\"academicYearId\":" + yearId + ",\"semesterNo\":1,\"name\":\"Semester 1\","
                + "\"startDate\":\"2027-09-27\",\"endDate\":\"2028-02-10\",\"registrationOpens\":\"" + TODAY.minusDays(1) + "\",\"registrationCloses\":\""
                + TODAY.plusDays(10) + "\",\"marksEntryOpens\":\"" + TODAY.minusDays(1) + "\",\"marksEntryCloses\":\"" + TODAY.plusDays(30) + "\"}")
                .andExpect(status().isCreated())).get("id").asLong();
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 400);
        Applicant c = s.applyEligibleEndingIn(5, 900);
        s.admit(officer, dpa, a, b, c);
        JsonNode handover = s.body(s.call(post("/api/registry/windows/" + inst.windowId() + "/handover"), registrar, "{}"));
        Map<String, String> byPhone = new HashMap<>();
        for (JsonNode st : handover.get("students")) {
            long id = st.get("studentId").asLong();
            JsonNode d = s.body(s.call(get("/api/registry/students/" + id), registrar, null));
            s.call(put("/api/registry/students/" + id + "/first-registration"), registrar,
                    "{\"documents\":[{\"item\":\"Original CSEE certificate\",\"verified\":true}]}").andExpect(status().isOk());
            s.call(post("/api/registry/students/" + id + "/first-registration/approve"), registrar, null).andExpect(status().isOk());
            byPhone.put(d.at("/summary/phone").asString(), d.at("/summary/registrationNo").asString());
        }
        String[] regNos = new String[3];
        Applicant[] apps = {a, b, c};
        for (int i = 0; i < 3; i++) {
            String phone = s.body(s.call(get("/api/applicant/profile"), apps[i].token(), null)).get("phone").asString();
            regNos[i] = byPhone.get(phone);
            String token = s.body(s.call(post("/api/student-auth/login"), null, "{\"login\":\"" + regNos[i] + "\",\"password\":\"Kifaru#Mto47\"}"))
                    .get("accessToken").asString();
            s.call(post("/api/student/semester-registration"), token, "{\"semesterId\":" + semesterId + ",\"electiveModuleIds\":[],\"detailsConfirmed\":true}")
                    .andExpect(status().isOk());
        }
        s.call(post("/api/registry/semester-registrations/approve-all"), registrar, "{\"semesterId\":" + semesterId + "}").andExpect(jsonPath("$.approved").value(3));
        return regNos;
    }

    private long module(String code) throws Exception {
        return s.body(s.call(post("/api/academic/modules"), hod, "{\"code\":\"" + code + "\",\"title\":\"Module " + code
                + "\",\"credits\":10,\"ntaLevel\":4,\"assessmentType\":\"GRADED\",\"active\":true}").andExpect(status().isCreated())).get("id").asLong();
    }

    private static String slot(long moduleId, int sem) {
        return "{\"moduleId\":" + moduleId + ",\"yearOfStudy\":1,\"semesterNo\":" + sem + ",\"category\":\"CORE\"}";
    }

    private static Map<String, JsonNode> rows(JsonNode offering) {
        Map<String, JsonNode> m = new HashMap<>();
        offering.get("rows").forEach(x -> m.put(x.get("registrationNo").asString(), x));
        return m;
    }

    private static BigDecimal dec(String v) {
        return new BigDecimal(v);
    }
}
