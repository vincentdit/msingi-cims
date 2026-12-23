package tz.co.msingi.cims.registry.nactvet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient.Enrolled;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetEnrolmentClient;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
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

/** FR-REG-07: students' NACTVET registration numbers found in NACTVET's list of enrolled students (enrolledall, as NOAS reads it). */
@IntegrationTest
class NactvetNumbersIT {

    static final String OURS = "1b6c88deba258d0f16439fc782e76a5d62a9d6c0";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired NactvetEnrolmentClient client;
    @Autowired NactvetNumberService service;

    String tenant, registrar, admin, hod, lecturer;
    TestData.Institution inst;
    AdmissionScenario s;
    SimulatedNactvetEnrolmentClient nactvet;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "N" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "hod", Role.HEAD_OF_DEPARTMENT);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        registrar = s.staffToken("registrar");
        admin = s.staffToken("admin");
        hod = s.staffToken("hod");
        lecturer = s.staffToken("lecturer");
        nactvet = AopTestUtils.getTargetObject(client);
        nactvet.clear();
    }

    @AfterEach
    void tearDown() {
        nactvet.clear();
        service.pageSize(NactvetNumberService.PAGE_SIZE);
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private static Enrolled at(String number, String first, String middle, String surname, LocalDate dob, String institution) {
        return new Enrolled(number, null, first, middle, surname, "F", dob, "51bb3a30123b806417c5b9407be9c33ceb2c2e4b", "Technician Certificate", "NTA5",
                institution, "Enrolled");
    }

    /** Waits for the background scan to finish. */
    private JsonNode finished() throws Exception {
        for (int i = 0; i < 100; i++) {
            JsonNode scan = s.body(s.call(get("/api/registry/nactvet-numbers/scans/latest"), registrar, null).andExpect(status().isOk()));
            if (!"RUNNING".equals(scan.get("status").asString())) return scan;
            Thread.sleep(100);
        }
        throw new AssertionError("The scan did not finish");
    }

    @Test
    void namesWrittenDifferentlyAreSuggestedAndNeverBroughtInTwice() throws Exception {
        // b423: TEAPC's 2022 and 2024 lists: NACTVET writes some names differently from CIMS
        String file = """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,programme_code,entry_year,intake_code,year_of_study,nactvet_reg_no
                OLD/22/0001,Fatuma,Hassan,Omary,F,2002-02-02,0712000021,BTCIT,2024/25,SEPTEMBER,2,
                OLD/22/0002,Grace,,Mollel,F,2003-04-04,0712000022,BTCIT,2024/25,SEPTEMBER,2,
                OLD/22/0003,Hamisi,,Kombo,M,2001-06-06,0712000023,BTCIT,2024/25,SEPTEMBER,2,
                OLD/22/0004,Idd,,Kombo,M,2001-06-06,0712000024,BTCIT,2024/25,SEPTEMBER,2,
                """;
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode batch = s.body(mvc.perform(req).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        long yearId = db(() -> jdbc.queryForObject("select id from academic_years order by start_date desc limit 1", Long.class));
        String start = "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\"}";
        String me = "002da16811883cf57051ff4a42f0f4af4bb97" + tenant.substring(0, 3).toLowerCase();
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        String year = finished().get("academicYear").asString();

        nactvet.give(year, "SEPT", at("NS0388/0001/2022", "FATMA", null, "OMARY", LocalDate.of(2002, 2, 2), me));    // first name spelt otherwise
        nactvet.give(year, "SEPT", at("NS0388/0002/2022", "MOLLEL", null, "GRACE", LocalDate.of(2003, 4, 4), me));   // the other way round
        nactvet.give(year, "SEPT", at("NS0388/0003/2022", "HAMIS", null, "KOMBO", LocalDate.of(2001, 6, 6), me));    // two Kombos born that day
        nactvet.give(year, "SEPT", at("NS0388/0004/2022", "FATUMA", null, "OMARY", LocalDate.of(1999, 9, 9), me));   // another person
        // b425: NACTVET's stand-in date for a birth date it does not have: read as none, so the same names are suggested
        nactvet.give(year, "SEPT", at("NS0388/0005/2022", "Hamisi", null, "Kombo", LocalDate.of(2025, 3, 1), me));
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode r = finished();
        assertThat(r.get("status").asString()).isEqualTo("DONE");
        Map<String, JsonNode> byNumber = new HashMap<>();
        s.body(s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null))
                .forEach(l -> byNumber.put(l.get("nactvetRegNo").asString(), l));
        assertThat(byNumber.get("NS0388/0001/2022").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0388/0001/2022").get("registrationNo").asString()).isEqualTo("OLD/22/0001");
        assertThat(byNumber.get("NS0388/0001/2022").get("reason").asString()).contains("first name differs", "Fatuma Hassan Omary");
        assertThat(byNumber.get("NS0388/0002/2022").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0388/0002/2022").get("reason").asString()).contains("other way round");
        assertThat(byNumber.get("NS0388/0003/2022").get("outcome").asString()).isEqualTo("NOT_IN_CIMS");
        assertThat(byNumber.get("NS0388/0003/2022").get("reason").asString()).contains("2 students in CIMS have a similar name");
        assertThat(byNumber.get("NS0388/0004/2022").get("outcome").asString()).isEqualTo("NOT_IN_CIMS");
        assertThat(byNumber.get("NS0388/0005/2022").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0388/0005/2022").get("registrationNo").asString()).isEqualTo("OLD/22/0003");
        assertThat(byNumber.get("NS0388/0005/2022").get("reason").asString()).contains("no date of birth from NACTVET");
        // nothing is filled in on a near match: the Registrar accepts it
        assertThat(db(() -> jdbc.queryForObject("select count(*) from students where nactvet_reg_no like 'NS0388/%'", Integer.class))).isZero();
        // only the other person is brought in; the two Kombos wait for someone to check them
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod,
                "{\"nactvetProgrammeId\":\"51bb3a30123b806417c5b9407be9c33ceb2c2e4b\"}").andExpect(status().isOk());
        JsonNode brought = s.body(s.call(post("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/bring-in"), registrar, null)
                .andExpect(status().isOk()));
        assertThat(brought.get("rows").asInt()).isEqualTo(1);
    }

    @Test
    void numbersAreFilledByNamesAndDateOfBirthSuggestedOnWeakerMatchesAndNeverOverwritten() throws Exception {
        String file = """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,programme_code,entry_year,intake_code,year_of_study,nactvet_reg_no
                OLD/21/0001,Asha,Juma,Mwinyi,F,2003-03-14,0712000011,BTCIT,2024/25,SEPTEMBER,2,
                OLD/21/0002,Baraka,,Said,M,2002-07-01,0712000012,BTCIT,2024/25,SEPTEMBER,2,
                OLD/21/0003,Chausiku,,Ali,F,2002-01-09,0712000013,BTCIT,2024/25,SEPTEMBER,2,NS0387/0001/2021
                OLD/21/0004,Dotto,Peter,Juma,M,2002-05-05,0712000014,BTCIT,2024/25,SEPTEMBER,2,
                """;
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode batch = s.body(mvc.perform(req).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        long yearId = db(() -> jdbc.queryForObject("select id from academic_years order by start_date desc limit 1", Long.class));
        String start = "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\"}";
        service.pageSize(2);

        s.call(get("/api/registry/nactvet-numbers/scans/latest"), registrar, null).andExpect(status().isNoContent());
        s.call(post("/api/registry/nactvet-numbers/scans"), lecturer, start).andExpect(status().isForbidden());
        // CIMS asks NACTVET for the college's students by its NACTVET id: the college must be linked to its NACTVET record first
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(jsonPath("$.code").value("NOT_LINKED_TO_NACTVET"));
        String me = "002da16811883cf57051ff4a42f0f4af4bb97" + tenant.substring(0, 3).toLowerCase();
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode empty = finished();
        assertThat(empty.get("status").asString()).isEqualTo("DONE");
        assertThat(empty.get("institutionRef").asString()).isEqualTo(me);
        String year = empty.get("academicYear").asString();

        nactvet.give(year, "SEPT", at("NS0387/0024/2021", "ASHA", "J", "MWINYI", LocalDate.of(2003, 3, 14), me));        // names and date of birth
        nactvet.give(year, "SEPT", at("NS0387/0025/2021", "Baraka", null, "Said", null, me));                             // no date of birth
        nactvet.give(year, "SEPT", at("NS0387/0026/2021", "CHAUSIKU", null, "ALI", LocalDate.of(2002, 1, 9), me));       // CIMS has another number
        nactvet.give(year, "SEPT", at("NS0387/0028/2021", "DOTTO", "PAULO", "JUMA", LocalDate.of(2002, 5, 5), me));      // middle names differ
        nactvet.give(year, "SEPT", at("NS0387/0027/2021", "Zawadi", null, "Unknown", LocalDate.of(2001, 1, 1), me));     // not in CIMS
        nactvet.give(year, "SEPT", at("NS0387/0029/2021", "Old", null, "Record", LocalDate.of(1900, 1, 1), me));          // a date CIMS refuses
        nactvet.give(year, "SEPT", at("NP0882/0007/2025", "ABEID", "HUSSEIN", "TAJI", LocalDate.of(2003, 3, 14), "OTHER")); // another college

        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode r = finished();
        assertThat(r.get("status").asString()).isEqualTo("DONE");
        assertThat(r.get("totalPages").asInt()).isEqualTo(3);
        assertThat(r.get("read").asInt()).isEqualTo(6);
        assertThat(r.get("ours").asInt()).isEqualTo(6);
        assertThat(r.get("filled").asInt()).isEqualTo(1);
        assertThat(r.get("filteredByNactvet").asBoolean()).isTrue();
        Map<String, JsonNode> byNumber = new HashMap<>();
        s.body(s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null))
                .forEach(l -> byNumber.put(l.get("nactvetRegNo").asString(), l));
        assertThat(byNumber.get("NS0387/0024/2021").get("outcome").asString()).isEqualTo("FILLED");
        assertThat(byNumber.get("NS0387/0025/2021").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0387/0025/2021").get("registrationNo").asString()).isEqualTo("OLD/21/0002");
        assertThat(byNumber.get("NS0387/0028/2021").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0387/0028/2021").get("reason").asString()).contains("middle names differ");
        assertThat(byNumber.get("NS0387/0026/2021").get("outcome").asString()).isEqualTo("DIFFERENT");
        assertThat(byNumber.get("NS0387/0027/2021").get("outcome").asString()).isEqualTo("NOT_IN_CIMS");
        assertThat(byNumber).doesNotContainKey("NP0882/0007/2025");
        Map<String, String> numbers = new HashMap<>();
        db(() -> {
            jdbc.query("select registration_no, nactvet_reg_no from students", rs -> {
                numbers.put(rs.getString(1), rs.getString(2));
            });
            return null;
        });
        assertThat(numbers.get("OLD/21/0001")).isEqualTo("NS0387/0024/2021");
        assertThat(numbers.get("OLD/21/0002")).isNull();                      // a weaker match waits for the Registrar
        assertThat(numbers.get("OLD/21/0003")).isEqualTo("NS0387/0001/2021");  // never overwritten
        assertThat(numbers.get("OLD/21/0004")).isNull();
        assertThat(db(() -> jdbc.queryForObject("select count(*) from integration_calls where system = 'NACTVET_ENROLMENT'", Integer.class))).isEqualTo(4);

        // the student NACTVET lists but CIMS does not have is brought into CIMS through Data import, signed off by someone else
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod,
                "{\"nactvetProgrammeId\":\"51bb3a30123b806417c5b9407be9c33ceb2c2e4b\"}").andExpect(status().isOk());
        JsonNode brought = s.body(s.call(post("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/bring-in"), registrar, null)
                .andExpect(status().isOk()));
        assertThat(brought.get("rows").asInt()).isEqualTo(1);
        assertThat(brought.get("errorRows").asInt()).isZero();
        // a student CIMS cannot take as NACTVET gives them is left out of the file and listed, so the file can be signed off
        assertThat(brought.get("left").toString()).contains("NS0387/0029/2021", "No date of birth from NACTVET");   // b425: an impossible date is no date
        // b424: grouped by reason for the screen, each student with the row to complete and import
        assertThat(brought.get("leftOut").get("reasons").get(0).get("reason").asString()).isEqualTo("No date of birth from NACTVET");
        assertThat(brought.get("leftOut").get("students").get(0).get("row").get("nactvet_reg_no").asString()).isEqualTo("NS0387/0029/2021");
        s.call(post("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/bring-in"), registrar, null)
                .andExpect(jsonPath("$.code").value("ALREADY_BROUGHT"));
        JsonNode batch2 = s.body(s.call(get("/api/imports/batches/" + brought.get("batchId").asLong()), admin, null));
        assertThat(batch2.get("notes").toString()).contains("no phone number");
        s.call(post("/api/imports/batches/" + brought.get("batchId").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        Map<String, Object> zawadi = db(() -> jdbc.queryForMap("select registration_no, nactvet_reg_no, phone, date_of_birth, year_of_study from students"
                + " where nactvet_reg_no = 'NS0387/0027/2021'"));
        // b222: a college number in the CIMS format; NACTVET's number stays the NACTVET number
        assertThat((String) zawadi.get("registration_no")).isNotEqualTo("NS0387/0027/2021").matches(".+/NTA\\d/\\d{2}/\\d{4}");
        assertThat(db(() -> jdbc.queryForObject("""
                select abs(extract(epoch from s.admitted_at - least(y.start_date::timestamp at time zone 'Africa/Dar_es_Salaam', now()))) < 120
                from students s join academic_years y on y.id = s.entry_academic_year_id where s.nactvet_reg_no = 'NS0387/0027/2021'""",
                Boolean.class))).isTrue();                                       // dated from the entry year, not the sign-off day


        assertThat(zawadi.get("phone")).isNull();
        assertThat(zawadi.get("date_of_birth").toString()).isEqualTo("2001-01-01");
        s.call(post("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/bring-in"), registrar, null)
                .andExpect(jsonPath("$.code").value("NOTHING_TO_BRING"));

        // the Registrar accepts the suggestions; asking again finds them in CIMS
        for (String n : new String[]{"NS0387/0025/2021", "NS0387/0028/2021"}) {
            s.call(put("/api/registry/students/" + byNumber.get(n).get("studentId").asLong() + "/nactvet-number"), registrar,
                    "{\"nactvetRegNo\":\"" + n + "\"}").andExpect(status().isOk());
        }
        s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null)
                .andExpect(jsonPath("$[?(@.nactvetRegNo == 'NS0387/0025/2021')].accepted").value(true));
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode again = finished();
        assertThat(again.get("filled").asInt()).isZero();
        assertThat(again.get("same").asInt()).isEqualTo(4);

        // b102: numbers NACTVET listed are confirmed and fixed; a number typed in and not yet confirmed can still be corrected
        Map<String, Boolean> confirmed = new HashMap<>();
        db(() -> {
            jdbc.query("select registration_no, nactvet_reg_no_confirmed_at is not null from students", rs -> {
                confirmed.put(rs.getString(1), rs.getBoolean(2));
            });
            return null;
        });
        assertThat(confirmed.get("OLD/21/0001")).isTrue();   // filled from NACTVET's list
        assertThat(confirmed.get("OLD/21/0002")).isTrue();   // suggestion accepted
        assertThat(confirmed.get("OLD/21/0003")).isFalse();  // CIMS has a number NACTVET lists differently
        long filledId = byNumber.get("NS0387/0024/2021").get("studentId").asLong();
        s.call(get("/api/registry/students/" + filledId), registrar, null).andExpect(jsonPath("$.nactvetRegNoConfirmed").value(true));
        s.call(put("/api/registry/students/" + filledId + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"NS0387/0099/2021\"}")
                .andExpect(jsonPath("$.code").value("NACTVET_NUMBER_CONFIRMED"));
        s.call(put("/api/registry/students/" + filledId + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"\"}")
                .andExpect(jsonPath("$.code").value("NACTVET_NUMBER_CONFIRMED"));
        long differentId = byNumber.get("NS0387/0026/2021").get("studentId").asLong();
        s.call(put("/api/registry/students/" + differentId + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"NS0387/0026/2021\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.nactvetRegNoConfirmed").value(true));
    }

    /** b289: a student NACTVET lists at the next NTA level gets a new record there, continuing the earlier one, which hands over the number. */
    @Autowired tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository programmes;

    @Test
    void aStudentWhoWentOnToTheNextLevelGetsANewRecordThatContinuesTheEarlierOne() throws Exception {
        String nta4 = "4444444444444444444444444444444444444444", nta5 = "5555555555555555555555555555555555555555";
        String file = """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                OLD/24/0002,Joyce,Matumika,Salimu,F,2004-02-02,0712000021,BTCIT,2024/25,SEPTEMBER,1,COMPLETED,NP0967/0036/2018
                """;
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode batch = s.body(mvc.perform(req).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        long joyce = db(() -> jdbc.queryForObject("select id from students where registration_no = 'OLD/24/0002'", Long.class));
        Long account = db(() -> jdbc.queryForObject("select user_id from students where id = ?", Long.class, joyce));
        // the college's NTA4 and NTA5 programmes, each with its NACTVET programme id
        db(() -> {
            var p4 = programmes.findById(inst.programmeId()).orElseThrow();
            var p5 = new tz.co.msingi.cims.academic.domain.Programme();
            p5.setDepartment(p4.getDepartment());
            p5.setCode("TCIT");
            p5.setName("Technician Certificate in IT");
            p5.setAwardFamily(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA);
            p5.setAwardLevel((short) 5);
            p5.setAwardName(tz.co.msingi.cims.academic.domain.Programme.defaultAwardName(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA, 5));
            p5.setDurationSemesters((short) 2);
            p5.setAccreditedCapacity(100);
            p5.setNactvetCode("NTA5-IT-" + tenant);
            long id5 = programmes.save(p5).getId();
            jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", nta4, inst.programmeId());
            jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", nta5, id5);
            return null;
        });
        String me = "003da16811883cf57051ff4a42f0f4af4bb97" + tenant.substring(0, 3).toLowerCase();
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        long yearId = db(() -> jdbc.queryForObject("select id from academic_years order by start_date desc limit 1", Long.class));
        String year = db(() -> jdbc.queryForObject("select code from academic_years where id = ?", String.class, yearId));
        nactvet.give(year, "SEPT", new Enrolled("NP0967/0036/2018", null, "JOYCE", "MATUMIKA", "SALIMU", "F", LocalDate.of(2004, 2, 2), nta5,
                "Technician Certificate in IT", "NTA5", me, "Enrolled"));
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\"}").andExpect(status().isOk());
        JsonNode r = finished();
        JsonNode line = s.body(s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null)).get(0);
        assertThat(line.get("outcome").asString()).isEqualTo("NEW_LEVEL");
        // b292: what NACTVET's list shows is recorded on the student (the earlier record holds the number until the new one is brought in)
        s.call(get("/api/registry/students/" + joyce + "/nactvet-status"), registrar, null)
                .andExpect(jsonPath("$.enrolment.academicYear").value(tz.co.msingi.cims.integration.nactvet.LiveNactvetEnrolmentClient.year(year)))
                .andExpect(jsonPath("$.enrolment.level").value("NTA5")).andExpect(jsonPath("$.enrolment.intake").value("September"));
        assertThat(line.get("registrationNo").asString()).isEqualTo("OLD/24/0002");
        assertThat(line.get("reason").asString()).contains("NTA5");

        JsonNode brought = s.body(s.call(post("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/bring-in"), registrar, null)
                .andExpect(status().isOk()));
        assertThat(brought.get("rows").asInt()).isEqualTo(1);
        assertThat(brought.get("errorRows").asInt()).as(brought.toString()).isZero();
        s.call(post("/api/imports/batches/" + brought.get("batchId").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        Map<String, Object> now = db(() -> jdbc.queryForMap("""
                select s.id, s.registration_no, s.nactvet_reg_no, s.nactvet_reg_no_confirmed_at is not null as confirmed, s.continued_from_student_id, s.user_id,
                       p.code as programme, s.status
                from students s join programmes p on p.id = s.programme_id where s.continued_from_student_id = ?""", joyce));
        assertThat((String) now.get("registration_no")).matches(".+/NTA\\d/\\d{2}/\\d{4}").isNotEqualTo("OLD/24/0002");
        assertThat(now.get("nactvet_reg_no")).isEqualTo("NP0967/0036/2018");
        assertThat(now.get("confirmed")).isEqualTo(true);
        assertThat(now.get("programme")).isEqualTo("TCIT");
        assertThat(now.get("status")).isEqualTo("ACTIVE");
        assertThat(((Number) now.get("user_id")).longValue()).isEqualTo(account);            // the same portal sign-in
        Map<String, Object> before = db(() -> jdbc.queryForMap("select nactvet_reg_no, earlier_nactvet_reg_no, status from students where id = ?", joyce));
        assertThat(before.get("nactvet_reg_no")).isNull();
        assertThat(before.get("earlier_nactvet_reg_no")).isEqualTo("NP0967/0036/2018");
        assertThat(before.get("status")).isEqualTo("COMPLETED");
        // each record shows the other
        long newId = ((Number) now.get("id")).longValue();
        s.call(get("/api/registry/students/" + newId), registrar, null).andExpect(jsonPath("$.continuesFrom.registrationNo").value("OLD/24/0002"));
        s.call(get("/api/registry/students/" + joyce), registrar, null).andExpect(jsonPath("$.continuedAs.id").value(newId))
                .andExpect(jsonPath("$.earlierNactvetRegNo").value("NP0967/0036/2018"));
        // asking NACTVET again finds her in CIMS at the new level
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\"}").andExpect(status().isOk());
        assertThat(finished().get("same").asInt()).isEqualTo(1);
    }

    /** b464: the later level came into CIMS first (SMART, 23 December 2026): NACTVET's earlier year brings in the level before it. */
    @Test
    void anEarlierLevelBroughtInAfterTheLaterOneComesBeforeIt() throws Exception {
        String nta4 = "4444444444444444444444444444444444444444", nta5 = "5555555555555555555555555555555555555555";
        db(() -> {
            var p4 = programmes.findById(inst.programmeId()).orElseThrow();
            var p5 = new tz.co.msingi.cims.academic.domain.Programme();
            p5.setDepartment(p4.getDepartment());
            p5.setCode("TCIT");
            p5.setName("Technician Certificate in IT");
            p5.setAwardFamily(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA);
            p5.setAwardLevel((short) 5);
            p5.setAwardName(tz.co.msingi.cims.academic.domain.Programme.defaultAwardName(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA, 5));
            p5.setDurationSemesters((short) 2);
            p5.setAccreditedCapacity(100);
            p5.setNactvetCode("NTA5-IT-" + tenant);
            long id5 = programmes.save(p5).getId();
            jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", nta4, inst.programmeId());
            jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", nta5, id5);
            return null;
        });
        // the NTA5 record, from the later year's list
        String file = """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                NEW/26/0001,Steven,,Benuart,M,2003-03-03,0712000031,TCIT,2026/27,SEPTEMBER,1,ACTIVE,NP0596/0010/2022
                """;
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode batch = s.body(mvc.perform(req).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        long steven = db(() -> jdbc.queryForObject("select id from students where registration_no = 'NEW/26/0001'", Long.class));
        Long account = db(() -> jdbc.queryForObject("select user_id from students where id = ?", Long.class, steven));

        // NACTVET's earlier year lists him at NTA4
        String me = "003da16811883cf57051ff4a42f0f4af4bb97" + tenant.substring(0, 3).toLowerCase();
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        long yearId = db(() -> jdbc.queryForObject("select id from academic_years order by start_date desc limit 1", Long.class));
        String year = db(() -> jdbc.queryForObject("select code from academic_years where id = ?", String.class, yearId));
        nactvet.give(year, "SEPT", new Enrolled("NP0596/0010/2022", null, "STEVEN", null, "BENUART", "M", LocalDate.of(2003, 3, 3), nta4,
                "Basic Technician Certificate in IT", "NTA4", me, "Enrolled"));
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\"}").andExpect(status().isOk());
        JsonNode r = finished();
        JsonNode line = s.body(s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null)).get(0);
        assertThat(line.get("outcome").asString()).isEqualTo("EARLIER_LEVEL");
        JsonNode brought = s.body(s.call(post("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/bring-in"), registrar, null)
                .andExpect(status().isOk()));
        assertThat(brought.get("rows").asInt()).isEqualTo(1);
        assertThat(brought.get("errorRows").asInt()).as(brought.toString()).isZero();
        JsonNode view = s.body(s.call(get("/api/imports/batches/" + brought.get("batchId").asLong()), admin, null));
        assertThat(view.get("notes").toString()).contains("earlier level of a student already in CIMS");
        // checked again as it stands: the same
        JsonNode rechecked = s.body(s.call(post("/api/imports/batches/" + brought.get("batchId").asLong() + "/check"), admin, null).andExpect(status().isOk()));
        assertThat(rechecked.get("errorRows").asInt()).isZero();
        assertThat(rechecked.get("notes").toString()).contains("earlier level");
        s.call(post("/api/imports/batches/" + brought.get("batchId").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));

        Map<String, Object> early = db(() -> jdbc.queryForMap("""
                select s.id, s.nactvet_reg_no, s.earlier_nactvet_reg_no, s.user_id, s.status, p.code as programme, s.continued_from_student_id
                from students s join programmes p on p.id = s.programme_id where s.import_batch_id = ?""", brought.get("batchId").asLong()));
        assertThat(early.get("programme")).isEqualTo(db(() -> jdbc.queryForObject("select code from programmes where id = ?", String.class, inst.programmeId())));
        assertThat(early.get("nactvet_reg_no")).isNull();
        assertThat(early.get("earlier_nactvet_reg_no")).isEqualTo("NP0596/0010/2022");
        assertThat(early.get("user_id")).isNull();                       // the sign-in stays with the current record
        assertThat(early.get("status")).isEqualTo("COMPLETED");
        assertThat(early.get("continued_from_student_id")).isNull();
        Map<String, Object> later = db(() -> jdbc.queryForMap("select nactvet_reg_no, continued_from_student_id, user_id from students where id = ?", steven));
        assertThat(later.get("nactvet_reg_no")).isEqualTo("NP0596/0010/2022");
        assertThat(((Number) later.get("continued_from_student_id")).longValue()).isEqualTo(((Number) early.get("id")).longValue());
        assertThat(((Number) later.get("user_id")).longValue()).isEqualTo(account);
        // b472: the list shows the earlier record with the person's NACTVET number, finds it by that number, and counts it as having one
        JsonNode found = s.body(s.call(get("/api/registry/students?q=NP0596/0010/2022&size=10"), registrar, null).andExpect(status().isOk()));
        assertThat(found.get("content").size()).isEqualTo(2);
        found.get("content").forEach(x -> assertThat(x.get("nactvetRegNo").asString()).isEqualTo("NP0596/0010/2022"));
        assertThat(s.body(s.call(get("/api/registry/students/completeness?q=NP0596/0010/2022"), registrar, null)).get("NACTVET").asInt()).isZero();

        // the same programme again is left out (b468); another person with the number is still refused
        String again = """
                first_name,surname,sex,date_of_birth,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                Steven,Benuart,M,2003-03-03,TCIT,2025/26,SEPTEMBER,1,COMPLETED,NP0596/0010/2022
                Other,Person,F,2003-03-03,%s,2024/25,SEPTEMBER,1,COMPLETED,NP0596/0010/2022
                """.formatted(db(() -> jdbc.queryForObject("select code from programmes where id = ?", String.class, inst.programmeId())));
        var req2 = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s2.csv", "text/csv", again.getBytes(StandardCharsets.UTF_8)));
        req2.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode refused = s.body(mvc.perform(req2).andExpect(status().isCreated()));
        assertThat(refused.get("errors").toString()).contains("Already the NACTVET number of another student");
        // b468: Steven's row is his TCIT programme again (left out as already in CIMS); the other person's stays refused
        s.call(post("/api/imports/batches/" + refused.get("id").asLong() + "/check"), admin, null).andExpect(jsonPath("$.errorRows").value(1));
    }

    /** b466: SMART's March files: the next level's file read before the earlier level was signed off continues it all the same. */
    @Test
    void aNextLevelReadBeforeTheEarlierOneWasSignedOffContinuesIt() throws Exception {
        String p4 = db(() -> jdbc.queryForObject("select code from programmes where id = ?", String.class, inst.programmeId()));
        db(() -> {
            var base = programmes.findById(inst.programmeId()).orElseThrow();
            var p5 = new tz.co.msingi.cims.academic.domain.Programme();
            p5.setDepartment(base.getDepartment());
            p5.setCode("TCIT");
            p5.setName("Technician Certificate in IT");
            p5.setAwardFamily(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA);
            p5.setAwardLevel((short) 5);
            p5.setAwardName(tz.co.msingi.cims.academic.domain.Programme.defaultAwardName(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA, 5));
            p5.setDurationSemesters((short) 2);
            p5.setAccreditedCapacity(100);
            p5.setNactvetCode("NTA5-IT-" + tenant);
            programmes.save(p5);
            return null;
        });
        String earlier = """
                first_name,middle_name,surname,sex,date_of_birth,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                Daudi,Benjamini,Lupindu,M,1993-04-01,%s,2025/26,SEPTEMBER,1,COMPLETED,NS3563/0011/2013
                """.formatted(p4);
        String later = """
                first_name,middle_name,surname,sex,date_of_birth,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                DAUDI,BENJAMINI,LUPINDU,M,1993-04-01,TCIT,2026/27,SEPTEMBER,1,ACTIVE,NS3563/0011/2013
                """;
        JsonNode first = upload(earlier);
        JsonNode second = upload(later);        // both read before either is signed off
        assertThat(second.get("errorRows").asInt()).isZero();
        s.call(post("/api/imports/batches/" + first.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        JsonNode rechecked = s.body(s.call(post("/api/imports/batches/" + second.get("id").asLong() + "/check"), admin, null));
        assertThat(rechecked.get("errorRows").asInt()).as(rechecked.get("errors").toString()).isZero();
        assertThat(rechecked.get("notes").toString()).contains("next level");
        s.call(post("/api/imports/batches/" + second.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        Map<String, Object> now = db(() -> jdbc.queryForMap("""
                select s.nactvet_reg_no, p.code, e.nactvet_reg_no as before_no, e.earlier_nactvet_reg_no as before_earlier
                from students s join programmes p on p.id = s.programme_id join students e on e.id = s.continued_from_student_id
                where s.import_batch_id = ?""", second.get("id").asLong()));
        assertThat(now.get("nactvet_reg_no")).isEqualTo("NS3563/0011/2013");
        assertThat(now.get("code")).isEqualTo("TCIT");
        assertThat(now.get("before_no")).isNull();
        assertThat(now.get("before_earlier")).isEqualTo("NS3563/0011/2013");
    }

    /** b468: NACTVET lists a student in each year of a programme: a year whose programme the student already has in CIMS is left out. */
    @Test
    void anotherYearOfAProgrammeTheStudentHasIsLeftOut() throws Exception {
        String p4 = db(() -> jdbc.queryForObject("select code from programmes where id = ?", String.class, inst.programmeId()));
        String row = """
                first_name,middle_name,surname,sex,date_of_birth,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                Miriam,T,Kabwe,F,2001-10-25,%s,%s,SEPTEMBER,1,COMPLETED,NP0330/0119/2020
                """;
        JsonNode first = upload(row.formatted(p4, "2022/23"));
        s.call(post("/api/imports/batches/" + first.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        JsonNode again = upload(row.formatted(p4, "2021/22") + "Other,,Person,M,2000-01-01," + p4 + ",2021/22,SEPTEMBER,1,COMPLETED,NP9999/0001/2020\n");
        assertThat(again.get("errorRows").asInt()).as(again.get("errors").toString()).isZero();
        assertThat(again.get("notes").toString()).contains("1 student is already in CIMS in the same programme");
        s.call(post("/api/imports/batches/" + again.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        assertThat(db(() -> jdbc.queryForObject("select count(*) from students where upper(nactvet_reg_no) = 'NP0330/0119/2020' or upper(earlier_nactvet_reg_no) = 'NP0330/0119/2020'",
                Integer.class))).isEqualTo(1);
        assertThat(db(() -> jdbc.queryForObject("select count(*) from students where import_batch_id = ?", Integer.class, again.get("id").asLong()))).isEqualTo(1);
        // a file with nothing new says it can be discarded
        JsonNode same = upload(row.formatted(p4, "2023/24"));
        assertThat(same.get("errorRows").asInt()).isZero();
        assertThat(same.get("notes").toString()).contains("nothing else to bring in");
    }

    /** b469: a change of course at the same NTA level is placed by entry year (SMART: David Mwaitabila, ICT NTA4, then Pharmaceutical NTA4). */
    @Test
    void aChangeOfCourseAtTheSameLevelIsPlacedByYear() throws Exception {
        String p4 = db(() -> jdbc.queryForObject("select code from programmes where id = ?", String.class, inst.programmeId()));
        db(() -> {
            var base = programmes.findById(inst.programmeId()).orElseThrow();
            var other = new tz.co.msingi.cims.academic.domain.Programme();
            other.setDepartment(base.getDepartment());
            other.setCode("BTPS");
            other.setName("Basic Technician Certificate in Pharmaceutical Sciences");
            other.setAwardFamily(tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA);
            other.setAwardLevel(base.getAwardLevel());
            other.setAwardName(base.getAwardName());
            other.setDurationSemesters((short) 2);
            other.setAccreditedCapacity(100);
            other.setNactvetCode("NTA4-PS-" + tenant);
            programmes.save(other);
            return null;
        });
        String row = """
                first_name,middle_name,surname,sex,date_of_birth,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                David,M,Mwaitabila,M,2004-07-06,%s,%s,SEPTEMBER,1,COMPLETED,NS2922/0158/2020
                """;
        JsonNode later = upload(row.formatted("BTPS", "2025/26"));
        s.call(post("/api/imports/batches/" + later.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        // the same year in another programme at the same level stays for a person
        assertThat(upload(row.formatted(p4, "2025/26")).get("errorRows").asInt()).isEqualTo(1);
        JsonNode earlier = upload(row.formatted(p4, "2024/25"));
        assertThat(earlier.get("errorRows").asInt()).as(earlier.get("errors").toString()).isZero();
        assertThat(earlier.get("notes").toString()).contains("an earlier course");
        s.call(post("/api/imports/batches/" + earlier.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        Map<String, Object> chain = db(() -> jdbc.queryForMap("""
                select e.earlier_nactvet_reg_no as early_no, e.nactvet_reg_no as early_holds, l.nactvet_reg_no as later_no, l.continued_from_student_id = e.id as linked
                from students e join students l on l.continued_from_student_id = e.id where e.import_batch_id = ?""", earlier.get("id").asLong()));
        assertThat(chain.get("early_no")).isEqualTo("NS2922/0158/2020");
        assertThat(chain.get("early_holds")).isNull();
        assertThat(chain.get("later_no")).isEqualTo("NS2922/0158/2020");
        assertThat(chain.get("linked")).isEqualTo(true);
    }

    private JsonNode upload(String csv) throws Exception {
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "f.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        return s.body(mvc.perform(req).andExpect(status().isCreated()));
    }
}
