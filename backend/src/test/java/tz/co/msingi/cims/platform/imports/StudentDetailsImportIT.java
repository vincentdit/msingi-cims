package tz.co.msingi.cims.platform.imports;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pilot onboarding (b75): continuing students brought in with their NACTVET registration number, Form Four index number and next of kin;
 * details of students already in CIMS filled in from a file; the Registrar keeps a student's NACTVET number (FR-REG-07).
 */
@IntegrationTest
class StudentDetailsImportIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    String tenant, registrar, admin, lecturer;
    TestData.Institution inst;
    AdmissionScenario s;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "D" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        registrar = s.staffToken("registrar");
        admin = s.staffToken("admin");
        lecturer = s.staffToken("lecturer");
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private ResultActions upload(String token, String kind, String file) throws Exception {
        var req = multipart("/api/imports/" + kind).file(new MockMultipartFile("file", kind.toLowerCase() + ".csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    private long apply(JsonNode batch) throws Exception {
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        return batch.get("id").asLong();
    }

    private long studentId(String reg) {
        return db(() -> jdbc.queryForObject("select id from students where registration_no = ?", Long.class, reg));
    }

    @Test
    void continuingStudentsComeWithTheirNactvetNumbersIndexNumbersAndNextOfKin() throws Exception {
        String students = """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,email,nationality,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no,index_number,exam_year,avn,region,district,next_of_kin_name,next_of_kin_phone,next_of_kin_relation
                OLD/21/0001,Asha,Juma,Mwinyi,F,14/03/2003,0712000011,,Tanzanian,BTCIT,2021/22,SEPTEMBER,2,ACTIVE,ns0387/0024/2021,S0101/0023,2020,AVN24001,Pwani,Kibaha,Juma Mwinyi,0754321098,Father
                OLD/21/0002,Baraka,,Said,M,2002-07-01,0712000012,,,BTCIT,2021,SEPTEMBER,2,,,,,,,,,,
                """;
        apply(s.body(upload(registrar, "STUDENTS", students).andExpect(status().isCreated())));
        Map<String, Object> asha = db(() -> jdbc.queryForMap("""
                select s.nactvet_reg_no, s.nactvet_verification_no, s.region, s.next_of_kin_phone, a.necta_index_number, a.necta_exam_year,
                       (select count(*) from applications x where x.applicant_id = a.id) as applications
                from students s join applicants a on a.id = s.applicant_id where s.registration_no = 'OLD/21/0001'"""));
        assertThat(asha.get("nactvet_reg_no")).isEqualTo("NS0387/0024/2021");
        assertThat(asha.get("nactvet_verification_no")).isEqualTo("AVN24001");
        assertThat(asha.get("region")).isEqualTo("Pwani");
        assertThat(asha.get("next_of_kin_phone")).isEqualTo("255754321098");
        assertThat(asha.get("necta_index_number")).isEqualTo("S0101/0023");
        assertThat(((Number) asha.get("necta_exam_year")).intValue()).isEqualTo(2020);
        assertThat(((Number) asha.get("applications")).intValue()).isZero();

        // details of students already in CIMS: problems first
        String bad = """
                registration_no,nactvet_reg_no,index_number,exam_year,phone
                OLD/21/0002,NS0387/0024/2021,,,
                OLD/21/0002,,,,
                OLD/99/0009,NS0387/0099/2021,,,
                OLD/21/0001,,S0101/0023,2020,
                """;
        JsonNode b = s.body(upload(registrar, "DETAILS", bad).andExpect(status().isCreated()));
        assertThat(b.get("errors").toString()).contains("Already the NACTVET number of another student", "No student with this registration number");
        assertThat(b.get("notes").toString()).contains("nothing filled in and is skipped");   // b270: an empty row is skipped, not refused
        assertThat(b.get("errorRows").asInt()).isEqualTo(3);
        upload(lecturer, "DETAILS", bad).andExpect(status().isForbidden());

        // b270: the students lacking a phone, as a Student details file to fill in; empty rows are skipped, a file with nothing is refused
        JsonNode missing = s.body(s.call(get("/api/imports/student-details/missing"), registrar, null).andExpect(status().isOk()));
        assertThat(missing.get("noEmail").asLong()).isPositive();   // the students here have phones but no email
        byte[] book = s.call(get("/api/imports/student-details/to-fill.xlsx?missing=EMAIL"), registrar, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(book))) {
            var sh = wb.getSheetAt(0);
            assertThat(sh.getRow(0).getCell(0).getStringCellValue()).isEqualTo("registration_no");
            assertThat(sh.getRow(0).getCell(4).getStringCellValue()).isEqualTo("phone");
            assertThat(sh.getLastRowNum()).isEqualTo((int) missing.get("noEmail").asLong());
        }
        s.call(get("/api/imports/student-details/to-fill.xlsx"), lecturer, null).andExpect(status().isForbidden());
        JsonNode empty = s.body(upload(registrar, "DETAILS", "registration_no,student_name,phone\nOLD/21/0002,Baraka,\n").andExpect(status().isCreated()));
        assertThat(empty.get("errors").toString()).contains("Nothing to change");

        String good = """
                registration_no,nactvet_reg_no,index_number,exam_year,phone,next_of_kin_name
                OLD/21/0002,NS0387/0025/2021,S0101/0024/2019,,0712000099,Mama Said
                """;
        long id = apply(s.body(upload(registrar, "DETAILS", good).andExpect(status().isCreated())));
        s.call(get("/api/imports/batches/" + id), admin, null).andExpect(jsonPath("$.summary.nactvetNumbers").value(1))
                .andExpect(jsonPath("$.summary.indexNumbers").value(1));
        long baraka = studentId("OLD/21/0002");
        JsonNode d = s.body(s.call(get("/api/registry/students/" + baraka), registrar, null));
        assertThat(d.get("nactvetRegNo").asString()).isEqualTo("NS0387/0025/2021");
        // b275: the students list shows NACTVET's number, and finds the student by it
        JsonNode found = s.body(s.call(get("/api/registry/students?q=NS0387/0025"), registrar, null).andExpect(status().isOk()));
        assertThat(found.get("content")).hasSize(1);
        assertThat(found.at("/content/0/nactvetRegNo").asString()).isEqualTo("NS0387/0025/2021");
        // b277: filter by having a NACTVET number or not
        JsonNode has = s.body(s.call(get("/api/registry/students?nactvet=HAS&size=100"), registrar, null).andExpect(status().isOk()));
        assertThat(has.get("content").findValuesAsString("registrationNo")).contains("OLD/21/0002", "OLD/21/0001");
        JsonNode none = s.body(s.call(get("/api/registry/students?nactvet=NONE&size=100"), registrar, null).andExpect(status().isOk()));
        assertThat(none.get("content").findValuesAsString("registrationNo")).doesNotContain("OLD/21/0001", "OLD/21/0002");
        JsonNode all = s.body(s.call(get("/api/registry/students?size=100"), registrar, null).andExpect(status().isOk()));
        assertThat(has.get("totalElements").asLong() + none.get("totalElements").asLong()).isEqualTo(all.get("totalElements").asLong());
        // b278: the filtered list as Excel, with NACTVET's number
        byte[] x = s.call(get("/api/registry/students/list.xlsx?nactvet=HAS&q=OLD/21/0002"), registrar, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(x))) {
            var sh = wb.getSheetAt(0);
            assertThat(sh.getRow(0).getCell(2).getStringCellValue()).isEqualTo("NACTVET reg. no.");
            assertThat(sh.getLastRowNum()).isEqualTo(1);
            assertThat(sh.getRow(1).getCell(1).getStringCellValue()).isEqualTo("OLD/21/0002");
            assertThat(sh.getRow(1).getCell(2).getStringCellValue()).isEqualTo("NS0387/0025/2021");
        }
        assertThat(d.get("nextOfKinName").asString()).isEqualTo("Mama Said");
        assertThat(d.at("/summary/phone").asString()).isEqualTo("255712000099");
        assertThat(db(() -> jdbc.queryForObject("select a.necta_exam_year from students s join applicants a on a.id = s.applicant_id where s.id = ?",
                Integer.class, baraka))).isEqualTo(2019);

        // the Registrar corrects a NACTVET number by hand
        long ashaId = studentId("OLD/21/0001");
        String path = "/api/registry/students/" + ashaId + "/nactvet-number";
        s.call(put(path), lecturer, "{\"nactvetRegNo\":\"NS0387/0030/2021\"}").andExpect(status().isForbidden());
        s.call(put(path), registrar, "{\"nactvetRegNo\":\"NS 0387\"}").andExpect(jsonPath("$.code").value("NACTVET_NUMBER_INVALID"));
        s.call(put(path), registrar, "{\"nactvetRegNo\":\"ns0387/0025/2021\"}").andExpect(jsonPath("$.code").value("NACTVET_NUMBER_TAKEN"));
        s.call(put(path), registrar, "{\"nactvetRegNo\":\"ns0387/0030/2021\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.nactvetRegNo").value("NS0387/0030/2021"));
        assertThat(db(() -> jdbc.queryForObject("select count(*) from audit_logs where action = 'STUDENT_NACTVET_NUMBER_SET'", Integer.class))).isEqualTo(1);
        s.call(put(path), registrar, "{\"nactvetRegNo\":\"\"}").andExpect(status().isOk()).andExpect(jsonPath("$.nactvetRegNo").doesNotExist());

        // b279: Registry fills in contact details directly
        String cpath = "/api/registry/students/" + ashaId + "/contacts";
        s.call(put(cpath), lecturer, "{\"phone\":\"0712000123\"}").andExpect(status().isForbidden());
        s.call(put(cpath), registrar, "{\"firstName\":\"Zawadi\"}").andExpect(jsonPath("$.code").value("FIELD_NOT_EDITABLE"));
        s.call(put(cpath), registrar, "{\"phone\":\"0712000123\",\"nextOfKinName\":\"Mama Asha\",\"nextOfKinRelation\":\"Mother\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.phone").value("255712000123"))
                .andExpect(jsonPath("$.nextOfKinName").value("Mama Asha"));
        s.call(put(cpath), registrar, "{\"phone\":\"0712000123\"}").andExpect(jsonPath("$.code").value("NO_CHANGES"));
        assertThat(db(() -> jdbc.queryForObject("select count(*) from audit_logs where action = 'STUDENT_DETAILS_EDITED'", Integer.class))).isEqualTo(1);
        // b280: the list of students missing a detail
        JsonNode noPhone = s.body(s.call(get("/api/registry/students?missing=PHONE&size=100"), registrar, null).andExpect(status().isOk()));
        assertThat(noPhone.get("content").findValuesAsString("registrationNo")).doesNotContain("OLD/21/0001");
        long dbNoPhone = db(() -> jdbc.queryForObject("select count(*) from students where trim(coalesce(phone, '')) = ''", Long.class));
        assertThat(noPhone.get("totalElements").asLong()).isEqualTo(dbNoPhone);
        long dbNoEmail = db(() -> jdbc.queryForObject("select count(*) from students where trim(coalesce(email, '')) = ''", Long.class));
        assertThat(s.body(s.call(get("/api/registry/students?missing=EMAIL&size=1"), registrar, null)).get("totalElements").asLong()).isEqualTo(dbNoEmail);
        // b282: students with no NIN; recording one takes the student off the list
        long noNin = s.body(s.call(get("/api/registry/students?missing=NIN&size=1"), registrar, null)).get("totalElements").asLong();
        assertThat(noNin).isEqualTo(db(() -> jdbc.queryForObject("select count(*) from students where nin_status is null", Long.class)));
        s.call(put("/api/registry/students/" + ashaId + "/nin"), registrar, "{\"nin\":\"19990101123450000123\"}").andExpect(status().isOk());
        JsonNode noNinAfter = s.body(s.call(get("/api/registry/students?missing=NIN&size=100"), registrar, null));
        assertThat(noNinAfter.get("totalElements").asLong()).isEqualTo(noNin - 1);
        assertThat(noNinAfter.get("content").findValuesAsString("registrationNo")).doesNotContain("OLD/21/0001");
        // b285: values of the wrong kind are the caller's error, naming the value
        s.call(get("/api/registry/students?status=SOMETHING"), registrar, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED")).andExpect(jsonPath("$.detail").value("Invalid value for status."));
        s.call(get("/api/registry/students?programmeId=abc"), registrar, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid value for programme id."));
        // b283: the counts behind the list
        JsonNode c = s.body(s.call(get("/api/registry/students/completeness"), registrar, null).andExpect(status().isOk()));
        assertThat(c.get("students").asLong()).isEqualTo(all.get("totalElements").asLong());
        assertThat(c.get("PHONE").asLong()).isEqualTo(dbNoPhone);
        assertThat(c.get("NIN").asLong()).isEqualTo(noNin - 1);
        assertThat(c.get("NACTVET").asLong()).isEqualTo(
                db(() -> jdbc.queryForObject("select count(*) from students where coalesce(nactvet_reg_no, '') = ''", Long.class)));

        // the templates carry the new columns
        assertThat(s.text(s.call(get("/api/imports/templates/DETAILS"), registrar, null))).contains("registration_no,nactvet_reg_no,index_number");
    }
}
