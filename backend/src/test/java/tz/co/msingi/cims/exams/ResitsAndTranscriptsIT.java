package tz.co.msingi.cims.exams;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * FR-EXM-08 (supplementary and special examinations, BP-10), amendments to confirmed results, FR-EXM-13 (statements of results with
 * verification) and FR-EXM-11 (NACTVET results file and submission record).
 */
@IntegrationTest
class ResitsAndTranscriptsIT {

    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingVenue":"Main Hall","documentsToBring":["Original CSEE certificate"],
             "signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";
    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired tz.co.msingi.cims.registry.progression.ProgressionService progression;

    AdmissionScenario s;
    TestData.Institution inst;
    String admin, dpa, hod, officer, registrar, lecturer, exams;
    long yearId, semId, curriculumId;
    Map<String, Long> off = new HashMap<>();
    String[] reg = new String[3];
    String[] tok = new String[3];
    long[] studentId = new long[3];
    long mainSheet;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "T" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "dpa", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "hod", Role.HEAD_OF_DEPARTMENT);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        data.staff(inst.tenant(), "exams", Role.EXAMINATIONS_OFFICER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        admin = s.staffToken("admin");
        dpa = s.staffToken("dpa");
        hod = s.staffToken("hod");
        officer = s.staffToken("officer");
        registrar = s.staffToken("registrar");
        lecturer = s.staffToken("lecturer");
        exams = s.staffToken("exams");
        s.call(put("/api/admission/windows/" + inst.windowId() + "/joining-instructions"), officer, INSTRUCTIONS).andExpect(status().isOk());
        yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), officer, null)).get("academicYearId").asLong();
        s.call(post("/api/exams/regulations"), exams, json.writeValueAsString(RegulationDefaults.ntaCertificate(yearId))).andExpect(status().isCreated());
        publishedMainResults();
    }

    @Test
    void supplementaryAndSpecialExaminationsLeadToFinalResults() throws Exception {
        String session = "{\"supplementaryFee\":20000,\"specialFee\":0,\"registrationCloses\":\"" + TODAY.plusDays(7) + "\",\"examPeriod\":\"Week of 10 July\"}";
        s.call(put("/api/exams/semesters/" + semId + "/resit-session"), lecturer, session).andExpect(status().isForbidden());
        JsonNode sv = s.body(s.call(put("/api/exams/semesters/" + semId + "/resit-session"), exams, session).andExpect(status().isOk()));
        assertThat(sv.get("eligibleStudents").asInt()).isEqualTo(2);
        assertThat(sv.get("eligibleModules").asInt()).isEqualTo(3);

        // who may register for what
        assertThat(s.body(s.call(get("/api/student/resits"), tok[0], null)).get("modules")).isEmpty();
        JsonNode b = s.body(s.call(get("/api/student/resits"), tok[1], null));
        assertThat(b.get("modules").findValuesAsString("code")).containsExactly("ITU 04102");
        assertThat(b.at("/modules/0/kind").asString()).isEqualTo("SUPPLEMENTARY");
        JsonNode c = s.body(s.call(get("/api/student/resits"), tok[2], null));
        assertThat(c.get("modules").findValuesAsString("kind")).containsExactly("SPECIAL", "SUPPLEMENTARY");
        long sessionId = b.get("sessionId").asLong();
        long bM2 = b.at("/modules/0/moduleResultId").asLong();
        long cM1 = c.at("/modules/0/moduleResultId").asLong(), cM3 = c.at("/modules/1/moduleResultId").asLong();
        s.call(post("/api/student/resits"), tok[1], "{\"sessionId\":" + sessionId + ",\"moduleResultIds\":[" + cM1 + "]}")
                .andExpect(jsonPath("$.code").value("NOT_ELIGIBLE"));
        b = s.body(s.call(post("/api/student/resits"), tok[1], "{\"sessionId\":" + sessionId + ",\"moduleResultIds\":[" + bM2 + "]}").andExpect(status().isOk()));
        assertThat(b.get("amountDue").decimalValue()).isEqualByComparingTo("20000");
        assertThat(b.get("controlNo").asString()).isNotBlank();
        s.call(post("/api/student/resits"), tok[1], "{\"sessionId\":" + sessionId + ",\"moduleResultIds\":[" + bM2 + "]}")
                .andExpect(jsonPath("$.code").value("ALREADY_REGISTERED"));
        c = s.body(s.call(post("/api/student/resits"), tok[2], "{\"sessionId\":" + sessionId + ",\"moduleResultIds\":[" + cM1 + "," + cM3 + "]}"));
        assertThat(c.get("amountDue").decimalValue()).isEqualByComparingTo("20000"); // the special examination is free

        // resit marks: only once paid; the supplementary grade is capped at C
        JsonNode m2 = s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04102") + "/resits"), lecturer, null));
        long bResit = m2.at("/rows/0/resitId").asLong();
        assertThat(m2.at("/rows/0/paid").asBoolean()).isFalse();
        s.call(put("/api/exams/offerings/" + off.get("ITU 04102") + "/resits"), lecturer, resit(bResit, "85")).andExpect(jsonPath("$.code").value("FEE_NOT_PAID"));
        s.call(post("/api/student/invoices/" + b.get("invoiceId").asLong() + "/simulate-payment"), tok[1], "{}").andExpect(status().isOk());
        m2 = s.body(s.call(put("/api/exams/offerings/" + off.get("ITU 04102") + "/resits"), lecturer, resit(bResit, "85")).andExpect(status().isOk()));
        assertThat(m2.at("/rows/0/total").decimalValue()).isEqualByComparingTo("75");   // CA 24 + 85% of 60 = 51
        assertThat(m2.at("/rows/0/grade").asString()).isEqualTo("C");                     // a B, capped
        assertThat(m2.at("/rows/0/capped").asBoolean()).isTrue();
        resitsApproved("ITU 04102");

        JsonNode m1 = s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04101") + "/resits"), lecturer, null));
        assertThat(m1.at("/rows/0/kind").asString()).isEqualTo("SPECIAL");
        m1 = s.body(s.call(put("/api/exams/offerings/" + off.get("ITU 04101") + "/resits"), lecturer, resit(m1.at("/rows/0/resitId").asLong(), "70")));
        assertThat(m1.at("/rows/0/grade").asString()).isEqualTo("B");                     // 28 + 42 = 70, not capped
        assertThat(m1.at("/rows/0/capped").asBoolean()).isFalse();
        resitsApproved("ITU 04101");

        s.call(post("/api/student/invoices/" + c.get("invoiceId").asLong() + "/simulate-payment"), tok[2], "{}").andExpect(status().isOk());
        JsonNode m3 = s.body(s.call(get("/api/exams/offerings/" + off.get("ITU 04103") + "/resits"), lecturer, null));
        m3 = s.body(s.call(put("/api/exams/offerings/" + off.get("ITU 04103") + "/resits"), lecturer, resit(m3.at("/rows/0/resitId").asLong(), "90")));
        assertThat(m3.at("/rows/0/remark").asString()).isEqualTo("FAIL");                 // coursework 12 cannot be fixed by an examination
        s.call(post("/api/exams/offerings/" + off.get("ITU 04103") + "/resits/submit"), lecturer, null).andExpect(status().isOk());

        String compute = "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + ",\"yearOfStudy\":1,\"round\":\"RESIT\"}";
        s.call(post("/api/exams/sheets/compute"), exams, compute).andExpect(jsonPath("$.code").value("RESITS_NOT_APPROVED"));
        s.call(post("/api/exams/offerings/" + off.get("ITU 04103") + "/resits/approve"), hod, null).andExpect(jsonPath("$.status").value("APPROVED"));

        // the RESIT sheet: only the students who sat resits; carry over for a module still failed
        JsonNode sheet = s.body(s.call(post("/api/exams/sheets/compute"), exams, compute).andExpect(status().isOk()));
        assertThat(sheet.get("round").asString()).isEqualTo("RESIT");
        Map<String, JsonNode> rows = rows(sheet);
        assertThat(rows).containsOnlyKeys(reg[1], reg[2]);
        assertThat(rows.get(reg[1]).get("gpa").decimalValue()).isEqualByComparingTo("2.3");   // C, C (capped), B
        assertThat(rows.get(reg[1]).get("decision").asString()).isEqualTo("PASS");
        assertThat(rows.get(reg[1]).at("/cells/ITU 04102/attempt").asString()).isEqualTo("SUPPLEMENTARY");
        assertThat(rows.get(reg[2]).get("decision").asString()).isEqualTo("CARRY_OVER");
        long resitSheet = sheet.get("id").asLong();
        s.call(post("/api/exams/sheets/" + resitSheet + "/recommend"), dpa, "{}").andExpect(status().isOk());
        s.call(post("/api/exams/sheets/" + resitSheet + "/confirm"), admin, null).andExpect(status().isOk());
        s.call(post("/api/exams/sheets/" + resitSheet + "/publish"), exams, null).andExpect(jsonPath("$.status").value("PUBLISHED"));

        JsonNode mine = s.body(s.call(get("/api/student/results"), tok[1], null)).get("semesters");
        assertThat(mine.findValuesAsString("round")).containsExactly("RESIT", "MAIN");
        assertThat(mine.get(0).get("decision").asString()).isEqualTo("PASS");
        JsonNode m2line = null;
        for (JsonNode m : mine.get(0).get("modules")) if (m.get("code").asString().equals("ITU 04102")) m2line = m;
        assertThat(m2line.get("grade").asString()).isEqualTo("C");
        assertThat(m2line.get("attempt").asString()).isEqualTo("SUPPLEMENTARY");
        s.call(post("/api/exams/offerings/" + off.get("ITU 04102") + "/resits/return"), exams, "{\"note\":\"x\"}").andExpect(jsonPath("$.code").value("RESULTS_LOCKED"));

        // the statement of results shows the final (after resits) semester, and can be verified
        byte[] pdf = mvc.perform(get("/api/student/transcript").header("Authorization", "Bearer " + tok[1]).header("X-Tenant", s.tenant))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            text = new PDFTextStripper().getText(doc);
        }
        assertThat(text).contains("PROVISIONAL TRANSCRIPT", reg[1], "ITU 04102", "after supplementary", "Pass");
        JsonNode docs = s.body(s.call(get("/api/exams/students/" + studentId[1] + "/transcripts"), registrar, null));
        assertThat(docs).hasSize(1);
        String code = docs.get(0).get("verificationCode").asString();
        mvc.perform(get("/api/student/transcript").header("Authorization", "Bearer " + tok[1]).header("X-Tenant", s.tenant)).andExpect(status().isOk());
        assertThat(s.body(s.call(get("/api/exams/students/" + studentId[1] + "/transcripts"), registrar, null))).hasSize(1); // unchanged: same document
        JsonNode v = s.body(s.call(get("/api/public/verify/" + code), null, null).andExpect(status().isOk()));
        assertThat(v.get("documentType").asString()).isEqualTo("STATEMENT_OF_RESULTS");
        assertThat(v.get("status").asString()).isEqualTo("VALID");
        assertThat(v.get("registrationNo").asString()).isEqualTo(reg[1]);
        assertThat(v.get("cgpa").decimalValue()).isEqualByComparingTo("2.3");

        // b322: year-end progression. Semester 2 has no confirmed results yet: everyone is held
        String prog = "/api/registry/progression?academicYearId=" + yearId + "&programmeId=" + inst.programmeId();
        JsonNode pv = s.body(s.call(get(prog), registrar, null).andExpect(status().isOk()));
        assertThat(pv.get("lines")).hasSize(3);
        assertThat(pv.findValuesAsString("kind")).containsOnly("HELD");
        assertThat(pv.at("/lines/0/outcome/reason").asString()).isEqualTo("Semester 2 of year 1 has no confirmed result yet");
        String apply = "{\"academicYearId\":" + yearId + ",\"programmeId\":" + inst.programmeId() + "}";
        s.call(post("/api/registry/progression/apply"), exams, apply).andExpect(status().isForbidden());
        assertThat(s.body(s.call(post("/api/registry/progression/apply"), registrar, apply)).get("held").asInt()).isEqualTo(3);
        // the student who carries a module over carries ITU 04103 (failed after the supplementary), the others carry none
        var carried = tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> progression.carried(studentId[2]));
        assertThat(carried).extracting(x -> x.module().code()).containsExactly("ITU 04103");
        assertThat(tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> progression.carried(studentId[1]))).isEmpty();
        // a one-semester programme: that semester was the whole programme, so all three have finished (one still carrying a module)
        tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.update(
                "update programmes set duration_semesters = 1 where id = ?", inst.programmeId())));
        pv = s.body(s.call(get(prog), registrar, null));
        assertThat(pv.findValuesAsString("kind")).containsOnly("COMPLETED");
        assertThat(pv.toString()).contains("Finished the final year, still carrying 1 module(s)");
        JsonNode done = s.body(s.call(post("/api/registry/progression/apply"), registrar, apply).andExpect(status().isOk()));
        assertThat(done.get("completed").asInt()).isEqualTo(3);
        assertThat(s.body(s.call(post("/api/registry/progression/apply"), registrar, apply)).get("alreadyDone").asInt()).isEqualTo(3);
        assertThat(s.body(s.call(get(prog), registrar, null)).at("/counts/DONE").asInt()).isEqualTo(3);
        tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.update(
                "update programmes set duration_semesters = 2 where id = ?", inst.programmeId())));
    }

    @Test
    void confirmedResultsChangeOnlyByApprovedAmendment() throws Exception {
        // a statement issued before the amendment
        mvc.perform(post("/api/exams/students/" + studentId[0] + "/transcript").header("Authorization", "Bearer " + exams).header("X-Tenant", s.tenant))
                .andExpect(status().isOk());
        String oldCode = s.body(s.call(get("/api/exams/students/" + studentId[0] + "/transcripts"), exams, null)).get(0).get("verificationCode").asString();

        JsonNode records = s.body(s.call(get("/api/exams/students/" + studentId[0] + "/module-results"), exams, null));
        long m3 = 0;
        for (JsonNode r : records) if (r.get("code").asString().equals("ITU 04103")) m3 = r.get("moduleResultId").asLong();
        assertThat(records.findValuesAsString("locked")).containsOnly("true");
        String body = "{\"moduleResultId\":" + m3 + ",\"caTotal\":36,\"seTotal\":54,\"reason\":\"Marks of the second script were not added\",\"evidenceRef\":\"Script 23\"}";
        s.call(post("/api/exams/amendments"), lecturer, body).andExpect(status().isForbidden());
        s.call(post("/api/exams/amendments"), exams, body.replace("\"caTotal\":36", "\"caTotal\":45")).andExpect(jsonPath("$.code").value("INVALID_SCORE"));
        JsonNode a = s.body(s.call(post("/api/exams/amendments"), exams, body).andExpect(status().isCreated()));
        assertThat(a.get("oldGrade").asString()).isEqualTo("B");
        assertThat(a.get("newGrade").asString()).isEqualTo("A");
        s.call(post("/api/exams/amendments"), exams, body).andExpect(jsonPath("$.code").value("AMENDMENT_PENDING"));
        s.call(post("/api/exams/amendments/" + a.get("id").asLong() + "/approve"), exams, "{}").andExpect(status().isForbidden());
        JsonNode adminReq = s.body(s.call(get("/api/exams/amendments"), admin, null));
        assertThat(adminReq.get(0).get("canDecide").asBoolean()).isTrue();
        s.call(post("/api/exams/amendments/" + a.get("id").asLong() + "/approve"), admin, "{\"note\":\"Checked against the script\"}")
                .andExpect(jsonPath("$.status").value("APPROVED"));

        JsonNode sheet = s.body(s.call(get("/api/exams/sheets/" + mainSheet), exams, null));
        JsonNode row = rows(sheet).get(reg[0]);
        assertThat(row.at("/cells/ITU 04103/grade").asString()).isEqualTo("A");
        assertThat(row.get("gpa").decimalValue()).isEqualByComparingTo("3.7");          // A, B, A → (4+3+4) x 10 / 30
        assertThat(s.body(s.call(get("/api/messaging/messages?size=50"), admin, null)).get("content").findValuesAsString("templateCode")).contains("RESULT_AMENDED");

        // the earlier statement is superseded by a new one
        mvc.perform(post("/api/exams/students/" + studentId[0] + "/transcript").header("Authorization", "Bearer " + exams).header("X-Tenant", s.tenant))
                .andExpect(status().isOk());
        JsonNode docs = s.body(s.call(get("/api/exams/students/" + studentId[0] + "/transcripts"), exams, null));
        assertThat(docs.findValuesAsString("status")).containsExactly("VALID", "SUPERSEDED");
        assertThat(s.body(s.call(get("/api/public/verify/" + oldCode), null, null)).get("status").asString()).isEqualTo("SUPERSEDED");

        // NACTVET: the results file of the confirmed sheet, its submission and NACTVET's response
        byte[] xlsx = mvc.perform(get("/api/exams/sheets/" + mainSheet + "/nactvet-file").header("Authorization", "Bearer " + exams).header("X-Tenant", s.tenant))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            var sh = wb.getSheetAt(0);
            List<String> header = new ArrayList<>();
            sh.getRow(11).forEach(cell -> header.add(cell.getStringCellValue()));
            assertThat(header).contains("NACTVET verification no.", "Registration no.", "ITU 04101", "ITU 04102", "ITU 04103", "GPA", "Remark");
            assertThat(sh.getLastRowNum()).isEqualTo(14);
        }
        // b321: the Examinations Office sets the columns to NACTVET's current template: no heading block, own headings, marks per module
        String base = "/api/exams/export-layouts/nactvet-results";
        assertThat(s.body(s.call(get(base), exams, null)).get("custom").asBoolean()).isFalse();
        s.call(put(base), exams, "{\"columns\":[{\"field\":\"SURNAME\"},{\"field\":\"GPA\"}]}").andExpect(jsonPath("$.code").value("NO_IDENTITY"));
        s.call(put(base), exams, "{\"columns\":[{\"field\":\"NACTVET_REG_NO\"},{\"field\":\"MODULE_MARKS\",\"heading\":\"Marks\"}]}")
                .andExpect(jsonPath("$.code").value("HEADING_NEEDS_CODE"));
        s.call(put(base), exams, "{\"columns\":[{\"field\":\"NACTVET_REG_NO\"},{\"field\":\"NACTVET_REG_NO\"}]}").andExpect(jsonPath("$.code").value("FIELD_TWICE"));
        s.call(put(base), exams, "{\"columns\":[{\"field\":\"SALARY\"}]}").andExpect(jsonPath("$.code").value("UNKNOWN_FIELD"));
        JsonNode lay = s.body(s.call(put(base), exams, "{\"headingBlock\":false,\"sheetName\":\"RESULTS\",\"columns\":[{\"field\":\"NACTVET_REG_NO\",\"heading\":\"REGNO\"},"
                + "{\"field\":\"FULL_NAME\",\"heading\":\"NAME\"},{\"field\":\"SEX_WORD\"},{\"field\":\"MODULE_MARKS\",\"heading\":\"{code}_TOTAL\"},"
                + "{\"field\":\"BLANK\",\"heading\":\"SIGNATURE\"},{\"field\":\"GPA\",\"heading\":\"\"}]}").andExpect(status().isOk()));
        assertThat(lay.get("custom").asBoolean()).isTrue();
        assertThat(lay.at("/columns/5/heading").asString()).isEqualTo("GPA");   // an empty heading takes the usual one
        xlsx = mvc.perform(get("/api/exams/sheets/" + mainSheet + "/nactvet-file").header("Authorization", "Bearer " + exams).header("X-Tenant", s.tenant))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            var sh = wb.getSheet("RESULTS");
            List<String> header = new ArrayList<>();
            sh.getRow(0).forEach(cell -> header.add(cell.getStringCellValue()));
            assertThat(header).containsExactly("REGNO", "NAME", "Gender", "ITU 04101_TOTAL", "ITU 04102_TOTAL", "ITU 04103_TOTAL", "SIGNATURE", "GPA");
            assertThat(sh.getLastRowNum()).isEqualTo(3);
            assertThat(sh.getRow(1).getCell(2).getStringCellValue()).isIn("Male", "Female");
            assertThat(sh.getRow(1).getCell(0).getStringCellValue()).isNotBlank();
        }
        s.call(get(base), s.staffToken("hod"), null).andExpect(status().isForbidden());
        assertThat(s.body(s.call(delete(base), exams, null)).get("custom").asBoolean()).isFalse();
        JsonNode sub = s.body(s.call(post("/api/exams/sheets/" + mainSheet + "/nactvet-submissions"), exams,
                "{\"reference\":\"NACTVET/RES/2028/0042\",\"note\":\"Uploaded on the NACTVET portal\"}").andExpect(status().isOk()));
        s.call(put("/api/exams/nactvet-submissions/" + sub.get("id").asLong()), exams, "{\"status\":\"ACCEPTED\"}").andExpect(jsonPath("$.status").value("ACCEPTED"));
        assertThat(s.body(s.call(get("/api/exams/sheets/" + mainSheet), exams, null)).at("/nactvetSubmissions/0/status").asString()).isEqualTo("ACCEPTED");

        // the same results through NACTVET's exams service (b129: examsnta, CA and SE per module; simulated NACTVET answers at once)
        s.call(post("/api/exams/sheets/" + mainSheet + "/nactvet-api"), exams, null).andExpect(jsonPath("$.code").value("NACTVET_ID_MISSING"));
        tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.update(
                "update programmes set nactvet_programme_id = 'SIMPROGRAMMEID0000000000000000000000000' where id = (select programme_id from result_sheets where id = ?)",
                mainSheet)));
        // b131: what would go, before sending
        JsonNode preview = s.body(s.call(get("/api/exams/sheets/" + mainSheet + "/nactvet-api/preview?intake=SEPT"), exams, null).andExpect(status().isOk()));
        assertThat(preview.get("uploads").get(0).get("kind").asString()).isEqualTo("SEMESTER");
        assertThat(preview.get("uploads").get(0).get("students").asInt()).isPositive();
        assertThat(preview.get("semester").asString()).isEqualTo("ONE");
        assertThat(preview.get("alreadySent").asBoolean()).isFalse();
        JsonNode online = s.body(s.call(post("/api/exams/sheets/" + mainSheet + "/nactvet-api?intake=SEPT"), exams, null).andExpect(status().isOk()));
        assertThat(online.get("channel").asString()).isEqualTo("API");
        assertThat(online.get("externalRef").asString()).startsWith("NTA examsnta").endsWith(" ONE SEPT");
        assertThat(online.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(online.get("responseByName").asString()).isEqualTo("NACTVET");
        assertThat(online.get("note").asString()).contains("Semester results (", "): accepted");
        s.call(post("/api/exams/sheets/" + mainSheet + "/nactvet-api"), exams, null).andExpect(jsonPath("$.code").value("ALREADY_SENT"));
        s.call(post("/api/exams/nactvet-submissions/" + online.get("id").asLong() + "/refresh"), exams, null).andExpect(jsonPath("$.status").value("ACCEPTED"));
        s.call(post("/api/exams/nactvet-submissions/" + sub.get("id").asLong() + "/refresh"), exams, null).andExpect(jsonPath("$.code").value("NOT_API"));
        String log = tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select string_agg(operation, ',') from integration_calls where system = 'NACTVET_SUBMISSION'", String.class)));
        assertThat(log).contains("upload");
    }

    @Test
    void remarksAndAppealsOfPublishedResults() throws Exception {
        data.staff(inst.tenant(), "examiner", Role.LECTURER);
        String examiner = s.staffToken("examiner");
        s.call(put("/api/exams/settings"), exams, "{\"appealFee\":0}").andExpect(status().isForbidden());
        s.call(put("/api/exams/settings"), dpa, "{\"appealWindowDays\":14,\"appealFee\":0}").andExpect(jsonPath("$.appealWindowDays").value(14));

        // student A asks for ITU 04103 (B: CA 28 + SE 42) to be re-marked
        JsonNode mine = s.body(s.call(get("/api/student/appeals"), tok[0], null).andExpect(status().isOk()));
        assertThat(mine.get("windowDays").asInt()).isEqualTo(14);
        assertThat(mine.get("eligible").findValuesAsString("moduleCode")).contains("ITU 04101", "ITU 04102", "ITU 04103");
        long m3 = 0;
        for (JsonNode e : mine.get("eligible")) if (e.get("moduleCode").asString().equals("ITU 04103")) m3 = e.get("moduleResultId").asLong();
        assertThat(LocalDate.parse(mine.at("/eligible/0/lastDay").asString())).isEqualTo(TODAY.plusDays(14));
        s.call(post("/api/student/appeals"), tok[1], "{\"moduleResultId\":" + m3 + ",\"kind\":\"REMARK\",\"reason\":\"x\"}")
                .andExpect(jsonPath("$.code").value("NOT_ELIGIBLE"));   // not student B's result
        mine = s.body(s.call(post("/api/student/appeals"), tok[0], "{\"moduleResultId\":" + m3 + ",\"kind\":\"REMARK\","
                + "\"reason\":\"I answered all five questions; I expected a higher mark\"}").andExpect(status().isOk()));
        long id = mine.at("/appeals/0/id").asLong();
        assertThat(mine.at("/appeals/0/status").asString()).isEqualTo("REQUESTED");
        assertThat(mine.get("eligible").findValuesAsString("moduleCode")).doesNotContain("ITU 04103");
        s.call(post("/api/student/appeals"), tok[0], "{\"moduleResultId\":" + m3 + ",\"kind\":\"APPEAL\",\"reason\":\"again\"}")
                .andExpect(jsonPath("$.code").value("ALREADY_REQUESTED"));
        assertThat(s.body(s.call(get("/api/approvals"), exams, null)).findValuesAsString("kind")).contains("APPEAL_ASSIGN");

        // the module's own lecturer cannot examine it; another lecturer can
        JsonNode options = s.body(s.call(get("/api/exams/appeals/" + id + "/examiners"), exams, null));
        assertThat(options.findValuesAsString("name")).contains("Staff examiner", "Staff hod").doesNotContain("Staff lecturer");
        long lecturerId = s.body(s.call(get("/api/exams/staff"), exams, null)).findParents("fullName").stream()
                .filter(x -> x.get("fullName").asString().equals("Staff lecturer")).findFirst().orElseThrow().get("id").asLong();
        long examinerId = options.findParents("name").stream().filter(x -> x.get("name").asString().equals("Staff examiner")).findFirst().orElseThrow().get("id").asLong();
        s.call(post("/api/exams/appeals/" + id + "/assign"), exams, "{\"examinerUserId\":" + lecturerId + "}").andExpect(jsonPath("$.code").value("CONFLICT_OF_INTEREST"));
        s.call(post("/api/exams/appeals/" + id + "/assign"), lecturer, "{\"examinerUserId\":" + examinerId + "}").andExpect(status().isForbidden());
        s.call(post("/api/exams/appeals/" + id + "/assign"), exams, "{\"examinerUserId\":" + examinerId + "}").andExpect(jsonPath("$.status").value("ASSIGNED"));
        assertThat(s.body(s.call(get("/api/exams/appeals"), examiner, null)).findValuesAsString("id")).containsExactly(String.valueOf(id));
        assertThat(s.body(s.call(get("/api/exams/appeals"), lecturer, null)).size()).isZero();

        // the examiner re-marks the examination only (SE 54 of 60): A
        s.call(post("/api/exams/appeals/" + id + "/marks"), lecturer, "{\"seTotal\":54,\"comment\":\"x\"}").andExpect(status().isForbidden());
        s.call(post("/api/exams/appeals/" + id + "/marks"), examiner, "{\"seTotal\":61,\"comment\":\"x\"}").andExpect(jsonPath("$.code").value("INVALID_SCORE"));
        JsonNode marked = s.body(s.call(post("/api/exams/appeals/" + id + "/marks"), examiner,
                "{\"caTotal\":40,\"seTotal\":54,\"comment\":\"Question 4 was not added to the total\"}").andExpect(status().isOk()));
        assertThat(marked.get("newCaTotal").decimalValue()).isEqualByComparingTo("28");    // a remark keeps the coursework
        assertThat(marked.get("newTotal").decimalValue()).isEqualByComparingTo("82");
        assertThat(marked.get("newGrade").asString()).isEqualTo("A");
        assertThat(marked.get("originalGrade").asString()).isEqualTo("B");
        // the student does not see the new marks until the request is decided, nor who examined it
        JsonNode studentView = s.body(s.call(get("/api/student/appeals"), tok[0], null)).at("/appeals/0");
        assertThat(studentView.has("newGrade")).isFalse();
        assertThat(studentView.has("examinerName")).isFalse();

        // forwarded: an amendment for the administrator; on approval the result is A and the request closes as changed
        JsonNode fwd = s.body(s.call(post("/api/exams/appeals/" + id + "/forward"), exams, "{}").andExpect(status().isOk()));
        assertThat(fwd.get("status").asString()).isEqualTo("AMENDMENT_PENDING");
        long amendment = fwd.get("amendmentId").asLong();
        s.call(post("/api/exams/amendments/" + amendment + "/approve"), admin, "{\"note\":\"Remark accepted\"}").andExpect(jsonPath("$.status").value("APPROVED"));
        JsonNode closed = s.body(s.call(get("/api/exams/appeals/" + id), exams, null));
        assertThat(closed.get("status").asString()).isEqualTo("CLOSED");
        assertThat(closed.get("outcome").asString()).isEqualTo("CHANGED");
        assertThat(rows(s.body(s.call(get("/api/exams/sheets/" + mainSheet), exams, null))).get(reg[0]).at("/cells/ITU 04103/grade").asString()).isEqualTo("A");
        assertThat(s.body(s.call(get("/api/student/appeals"), tok[0], null)).at("/appeals/0/newGrade").asString()).isEqualTo("A");

        // student C appeals ITU 04102; the marks stand, so it closes unchanged with an SMS
        JsonNode c = s.body(s.call(get("/api/student/appeals"), tok[2], null));
        long m2 = 0;
        for (JsonNode e : c.get("eligible")) if (e.get("moduleCode").asString().equals("ITU 04102")) m2 = e.get("moduleResultId").asLong();
        long id2 = s.body(s.call(post("/api/student/appeals"), tok[2], "{\"moduleResultId\":" + m2 + ",\"kind\":\"APPEAL\",\"reason\":\"Coursework test 2 missing\"}"))
                .at("/appeals/0/id").asLong();
        JsonNode v2 = s.body(s.call(get("/api/exams/appeals/" + id2), exams, null));
        s.call(post("/api/exams/appeals/" + id2 + "/assign"), exams, "{\"examinerUserId\":" + examinerId + "}").andExpect(status().isOk());
        s.call(post("/api/exams/appeals/" + id2 + "/marks"), examiner, "{\"caTotal\":" + v2.get("originalCaTotal").asString() + ",\"seTotal\":"
                + v2.get("originalSeTotal").asString() + ",\"comment\":\"Test 2 was recorded correctly\"}").andExpect(status().isOk());
        s.call(post("/api/exams/appeals/" + id2 + "/forward"), exams, "{}").andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.outcome").value("UNCHANGED"));
        assertThat(s.body(s.call(get("/api/messaging/messages?size=50"), admin, null)).get("content").findValuesAsString("templateCode")).contains("APPEAL_OUTCOME");

        // with a fee: an invoice with a control number; no examiner before payment; withdrawing cancels the unpaid invoice
        s.call(put("/api/exams/settings"), dpa, "{\"appealFee\":15000}").andExpect(status().isOk());
        JsonNode b = s.body(s.call(get("/api/student/appeals"), tok[1], null));
        assertThat(b.get("fee").decimalValue()).isEqualByComparingTo("15000");
        long mb = b.at("/eligible/0/moduleResultId").asLong();
        JsonNode bReq = s.body(s.call(post("/api/student/appeals"), tok[1], "{\"moduleResultId\":" + mb + ",\"kind\":\"REMARK\",\"reason\":\"Please re-mark\"}"))
                .at("/appeals/0");
        assertThat(bReq.get("paid").asBoolean()).isFalse();
        assertThat(bReq.get("controlNo").asString()).isNotBlank();
        long id3 = bReq.get("id").asLong();
        s.call(post("/api/exams/appeals/" + id3 + "/assign"), exams, "{\"examinerUserId\":" + examinerId + "}").andExpect(jsonPath("$.code").value("FEE_NOT_PAID"));
        s.call(post("/api/exams/appeals/" + id3 + "/reject"), exams, "{}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/student/appeals/" + id3 + "/withdraw"), tok[0], null).andExpect(status().isNotFound());
        JsonNode withdrawn = s.body(s.call(post("/api/student/appeals/" + id3 + "/withdraw"), tok[1], null));
        assertThat(withdrawn.at("/appeals/0/status").asString()).isEqualTo("WITHDRAWN");
        assertThat(s.body(s.call(get("/api/student/appeals"), tok[1], null)).at("/appeals/0/invoiceNo").asString()).isNotBlank();

        // after the appeal period nothing can be asked
        s.call(put("/api/exams/settings"), dpa, "{\"appealWindowDays\":0}").andExpect(status().isOk());
        assertThat(s.body(s.call(get("/api/student/appeals"), tok[1], null)).get("eligible").size()).isZero();
        s.call(post("/api/student/appeals"), tok[1], "{\"moduleResultId\":" + mb + ",\"kind\":\"REMARK\",\"reason\":\"x\"}")
                .andExpect(jsonPath("$.code").value("NOT_ELIGIBLE"));
    }

    @Test
    void aSemesterWithLockedResultsKeepsItsModules() throws Exception {
        // b234: semester 1's results are approved by the Board: a new version keeps its modules; semester 2 (no results yet) can change
        JsonNode v = s.body(s.call(get("/api/academic/curricula/" + curriculumId), hod, null).andExpect(status().isOk()));
        assertThat(v.get("totalCredits").decimalValue().signum()).isPositive();
        assertThat(v.at("/lockedSlots/0/semesterNo").asInt()).isEqualTo(1);
        assertThat(v.at("/lockedSlots/0/students").asInt()).isEqualTo(3);
        assertThat(v.get("lockedSlots")).hasSize(1);
        long draft = s.body(s.call(post("/api/academic/curricula/" + curriculumId + "/revise"), hod, null)).get("id").asLong();
        assertThat(s.body(s.call(get("/api/academic/curricula/" + draft), hod, null)).get("lockedSlots")).hasSize(1);
        Map<String, Long> ids = new HashMap<>();
        v.get("modules").forEach(x -> ids.put(x.get("code").asString(), x.get("moduleId").asLong()));
        long m1 = ids.get("ITU 04101"), m2 = ids.get("ITU 04102"), m3 = ids.get("ITU 04103"), m4 = ids.get("ITU 04201");
        String body = "{\"programmeId\":" + inst.programmeId() + ",\"effectiveYearId\":" + yearId + ",\"modules\":[%s],\"electiveRules\":[]}";
        s.call(put("/api/academic/curricula/" + draft), hod, body.formatted(slot(m1, 1) + "," + slot(m2, 1) + "," + slot(m4, 2)))
                .andExpect(jsonPath("$.code").value("SEMESTER_LOCKED"));
        s.call(put("/api/academic/curricula/" + draft), hod, body.formatted(slot(m1, 1) + "," + slot(m2, 1) + "," + slot(m3, 1) + "," + slot(m4, 2)
                .replace("CORE", "ELECTIVE"))).andExpect(status().isOk());
        s.call(put("/api/academic/curricula/" + draft), hod, body.formatted(slot(m1, 1) + "," + slot(m2, 1) + "," + slot(m3, 1)))
                .andExpect(status().isOk());
        // b241: a draft made otherwise (a NACTVET fetch) without a module students have locked results in cannot be approved
        tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.update(
                "delete from curriculum_modules where curriculum_id = ? and module_id = ?", draft, m1)));
        JsonNode d = s.body(s.call(get("/api/academic/curricula/" + draft), hod, null));
        List<String> problems = new java.util.ArrayList<>();
        d.get("problems").forEach(x -> problems.add(x.asString()));
        assertThat(problems).anyMatch(p -> p.contains("locked results in ITU 04101"));
    }

    @Test
    void theExaminationsOfficeBoardShowsWhereTheSemesterStands() throws Exception {
        JsonNode board = s.body(s.call(get("/api/exams/office?semesterId=" + semId), exams, null).andExpect(status().isOk()));
        assertThat(board.at("/semester/id").asLong()).isEqualTo(semId);
        assertThat(board.at("/marksWindow/state").asString()).isEqualTo("OPEN");
        assertThat(board.at("/modules/total").asLong()).isEqualTo(3);
        assertThat(board.at("/modules/boardApproved").asLong()).isEqualTo(3);
        assertThat(board.at("/modules/withoutLecturer").asLong()).isZero();
        assertThat(board.at("/modules/behind").size()).isZero();
        assertThat(board.at("/sheets/published").asLong()).isEqualTo(1);
        assertThat(board.at("/sheets/classes").asLong()).isEqualTo(1);
        assertThat(board.at("/sheets/sheets/0/nactvetSubmitted").asBoolean()).isFalse();
        assertThat(board.at("/resits/open").asBoolean()).isFalse();
        String steps = board.get("next").toString();
        assertThat(steps).contains("not yet submitted to NACTVET", "open the supplementary and special examinations session");
        s.call(get("/api/exams/office"), dpa, null).andExpect(status().isOk());
        s.call(get("/api/exams/office"), lecturer, null).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ a published class: A passes, B supplementary, C special exam

    private void publishedMainResults() throws Exception {
        long m1 = module("ITU 04101"), m2 = module("ITU 04102"), m3 = module("ITU 04103"), m4 = module("ITU 04201");
        long cid = s.body(s.call(post("/api/academic/curricula"), hod, "{\"programmeId\":" + inst.programmeId() + ",\"effectiveYearId\":" + yearId
                + ",\"modules\":[" + slot(m1, 1) + "," + slot(m2, 1) + "," + slot(m3, 1) + "," + slot(m4, 2) + "],\"electiveRules\":[]}")).get("id").asLong();
        s.call(post("/api/academic/curricula/" + cid + "/approve"), dpa, null).andExpect(status().isOk());
        curriculumId = cid;
        semId = s.body(s.call(post("/api/academic/semesters"), dpa, "{\"academicYearId\":" + yearId + ",\"semesterNo\":1,\"name\":\"Semester 1\","
                + "\"startDate\":\"2027-09-27\",\"endDate\":\"2028-02-10\",\"registrationOpens\":\"" + TODAY.minusDays(1) + "\",\"registrationCloses\":\""
                + TODAY.plusDays(10) + "\",\"marksEntryOpens\":\"" + TODAY.minusDays(1) + "\",\"marksEntryCloses\":\"" + TODAY.plusDays(30) + "\"}")
                .andExpect(status().isCreated())).get("id").asLong();
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 400);
        Applicant c = s.applyEligibleEndingIn(5, 900);
        s.admit(officer, dpa, a, b, c);
        JsonNode handover = s.body(s.call(post("/api/registry/windows/" + inst.windowId() + "/handover"), registrar, "{}"));
        Map<String, String> byPhone = new HashMap<>();
        Map<String, Long> idByReg = new HashMap<>();
        for (JsonNode st : handover.get("students")) {
            long id = st.get("studentId").asLong();
            JsonNode d = s.body(s.call(get("/api/registry/students/" + id), registrar, null));
            s.call(put("/api/registry/students/" + id + "/first-registration"), registrar,
                    "{\"documents\":[{\"item\":\"Original CSEE certificate\",\"verified\":true}]}").andExpect(status().isOk());
            s.call(post("/api/registry/students/" + id + "/first-registration/approve"), registrar, null).andExpect(status().isOk());
            byPhone.put(d.at("/summary/phone").asString(), d.at("/summary/registrationNo").asString());
            idByReg.put(d.at("/summary/registrationNo").asString(), id);
        }
        Applicant[] apps = {a, b, c};
        for (int i = 0; i < 3; i++) {
            String phone = s.body(s.call(get("/api/applicant/profile"), apps[i].token(), null)).get("phone").asString();
            reg[i] = byPhone.get(phone);
            studentId[i] = idByReg.get(reg[i]);
            tok[i] = s.body(s.call(post("/api/student-auth/login"), null, "{\"login\":\"" + reg[i] + "\",\"password\":\"Kifaru#Mto47\"}")).get("accessToken").asString();
            s.call(post("/api/student/semester-registration"), tok[i], "{\"semesterId\":" + semId + ",\"electiveModuleIds\":[],\"detailsConfirmed\":true}")
                    .andExpect(status().isOk());
        }
        s.call(post("/api/registry/semester-registrations/approve-all"), registrar, "{\"semesterId\":" + semId + "}").andExpect(status().isOk());
        s.call(post("/api/exams/offerings/setup"), exams, "{\"semesterId\":" + semId + "}").andExpect(status().isOk());
        s.approvePlans(dpa, semId);
        s.body(s.call(get("/api/exams/offerings?semesterId=" + semId), exams, null)).forEach(o -> off.put(o.get("code").asString(), o.get("id").asLong()));
        long lecturerId = s.body(s.call(get("/api/exams/staff"), exams, null)).findParents("fullName").stream()
                .filter(x -> x.get("fullName").asString().equals("Staff lecturer")).findFirst().orElseThrow().get("id").asLong();
        // CA (of 100, weight 40) and SE (of 100, weight 60) per student: A, B, C
        Map<String, String[][]> marks = Map.of(
                "ITU 04101", new String[][]{{"80", "80"}, {"60", "60"}, {"70", "ABS"}},
                "ITU 04102", new String[][]{{"70", "70"}, {"60", "30"}, {"70", "60"}},
                "ITU 04103", new String[][]{{"70", "70"}, {"70", "70"}, {"30", "80"}});
        for (Map.Entry<String, String[][]> e : marks.entrySet()) {
            long id = off.get(e.getKey());
            s.call(put("/api/exams/offerings/" + id + "/staff"), exams, "{\"userIds\":[" + lecturerId + "]}").andExpect(status().isOk());
            JsonNode v = s.body(s.call(get("/api/exams/offerings/" + id), lecturer, null));
            long ca = v.at("/components/0/id").asLong(), se = v.at("/components/1/id").asLong();
            Map<String, Long> regIds = new HashMap<>();
            v.get("rows").forEach(r -> regIds.put(r.get("registrationNo").asString(), r.get("moduleRegistrationId").asLong()));
            List<String> entries = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                entries.add(entry(regIds.get(reg[i]), ca, e.getValue()[i][0]));
                entries.add(entry(regIds.get(reg[i]), se, e.getValue()[i][1]));
            }
            // b215: these marks include low coursework with examination marks (the failures this test follows): no coursework minimum
            s.call(put("/api/exams/settings"), dpa, "{\"caMinPercent\":0}").andExpect(status().isOk());
            s.enterMarks(lecturer, id, String.join(",", entries)).andExpect(status().isOk());
            s.call(post("/api/exams/offerings/" + id + "/submit"), lecturer, null).andExpect(status().isOk());
            s.call(post("/api/exams/offerings/" + id + "/hod-approve"), hod, null).andExpect(status().isOk());
            s.call(post("/api/exams/offerings/" + id + "/board-approve"), exams, null).andExpect(status().isOk());
        }
        s.call(put("/api/exams/semesters/" + semId + "/resit-session"), exams,
                "{\"supplementaryFee\":0,\"specialFee\":0,\"registrationCloses\":\"" + TODAY.plusDays(7) + "\"}").andExpect(jsonPath("$.code").value("NO_PUBLISHED_RESULTS"));
        JsonNode sheet = s.body(s.call(post("/api/exams/sheets/compute"), exams,
                "{\"semesterId\":" + semId + ",\"programmeId\":" + inst.programmeId() + ",\"yearOfStudy\":1}").andExpect(status().isOk()));
        mainSheet = sheet.get("id").asLong();
        Map<String, JsonNode> rows = rows(sheet);
        assertThat(rows.get(reg[0]).get("decision").asString()).isEqualTo("PASS");
        assertThat(rows.get(reg[1]).get("decision").asString()).isEqualTo("SUPPLEMENTARY");
        assertThat(rows.get(reg[2]).get("decision").asString()).isEqualTo("SPECIAL_EXAM");
        s.call(post("/api/exams/sheets/" + mainSheet + "/recommend"), dpa, "{}").andExpect(status().isOk());
        s.call(post("/api/exams/sheets/" + mainSheet + "/confirm"), admin, null).andExpect(status().isOk());
        s.call(post("/api/exams/sheets/" + mainSheet + "/publish"), exams, null).andExpect(status().isOk());
    }

    private void resitsApproved(String code) throws Exception {
        s.call(post("/api/exams/offerings/" + off.get(code) + "/resits/submit"), lecturer, null).andExpect(jsonPath("$.status").value("SUBMITTED"));
        s.call(post("/api/exams/offerings/" + off.get(code) + "/resits/approve"), hod, null).andExpect(jsonPath("$.status").value("APPROVED"));
    }

    private long module(String code) throws Exception {
        return s.body(s.call(post("/api/academic/modules"), hod, "{\"code\":\"" + code + "\",\"title\":\"Module " + code
                + "\",\"credits\":10,\"ntaLevel\":4,\"assessmentType\":\"GRADED\",\"active\":true}").andExpect(status().isCreated())).get("id").asLong();
    }

    private static String slot(long moduleId, int sem) {
        return "{\"moduleId\":" + moduleId + ",\"yearOfStudy\":1,\"semesterNo\":" + sem + ",\"category\":\"CORE\"}";
    }

    private static String entry(long reg, long comp, String score) {
        return score.equals("ABS") ? "{\"moduleRegistrationId\":" + reg + ",\"componentId\":" + comp + ",\"absent\":true}"
                : "{\"moduleRegistrationId\":" + reg + ",\"componentId\":" + comp + ",\"score\":" + score + "}";
    }

    private static String resit(long id, String score) {
        return "{\"entries\":[{\"resitId\":" + id + ",\"score\":" + score + "}]}";
    }

    private static Map<String, JsonNode> rows(JsonNode sheet) {
        Map<String, JsonNode> m = new HashMap<>();
        sheet.get("rows").forEach(x -> m.put(x.get("registrationNo").asString(), x));
        return m;
    }
}
