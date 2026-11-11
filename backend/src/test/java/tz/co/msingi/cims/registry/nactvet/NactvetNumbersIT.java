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
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** FR-REG-07: students' NACTVET registration numbers found in NACTVET's list of enrolled students (enrolledall, as NOAS reads it). */
@IntegrationTest
class NactvetNumbersIT {

    static final String OURS = "1b6c88deba258d0f16439fc782e76a5d62a9d6c0";
    static final String OTHER = "ffffffffffffffffffffffffffffffffffffffff";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired NactvetEnrolmentClient client;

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
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private static Enrolled at(String number, String index, String first, String surname, String programmeId) {
        return new Enrolled(number, index, first, null, surname, "F", null, programmeId, "Technician Certificate", "NTA5", "KCHA", "Enrolled");
    }

    @Test
    void numbersAreFoundByIndexNumberSuggestedByNameAndNeverOverwritten() throws Exception {
        String file = """
                registration_no,first_name,surname,sex,date_of_birth,phone,programme_code,entry_year,intake_code,year_of_study,index_number,exam_year,nactvet_reg_no
                OLD/21/0001,Asha,Mwinyi,F,2003-03-14,0712000011,BTCIT,2024/25,SEPTEMBER,2,S0101/0023,2020,
                OLD/21/0002,Baraka,Said,M,2002-07-01,0712000012,BTCIT,2024/25,SEPTEMBER,2,,,
                OLD/21/0003,Chausiku,Ali,F,2002-01-09,0712000013,BTCIT,2024/25,SEPTEMBER,2,S0101/0025,2020,NS0387/0001/2021
                """;
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode batch = s.body(mvc.perform(req).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        s.call(put("/api/academic/programmes/" + inst.programmeId() + "/nactvet-programme-id"), hod, "{\"nactvetProgrammeId\":\"" + OURS + "\"}")
                .andExpect(status().isOk());
        long yearId = db(() -> jdbc.queryForObject("select id from academic_years order by start_date desc limit 1", Long.class));
        String pull = "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\",\"page\":1}";

        s.call(post("/api/registry/nactvet-numbers/pull"), lecturer, pull).andExpect(status().isForbidden());
        JsonNode empty = s.body(s.call(post("/api/registry/nactvet-numbers/pull"), registrar, pull).andExpect(status().isOk()));
        assertThat(empty.get("message").asString()).isEqualTo("No records found");
        String year = empty.get("academicYear").asString();

        nactvet.give(year, "SEPT", at("NS0387/0024/2021", "S0101/0023/2020", "ASHA", "MWINYI", OURS));          // by index number
        nactvet.give(year, "SEPT", at("NS0387/0025/2021", null, "Baraka", "Said", OURS));                        // by names only
        nactvet.give(year, "SEPT", at("NS0387/0026/2021", "S0101-0025-2020", "CHAUSIKU", "ALI", OURS));        // CIMS has another number
        nactvet.give(year, "SEPT", at("NS0387/0027/2021", null, "Zawadi", "Unknown", OURS));                     // not in CIMS
        nactvet.give(year, "SEPT", at("NS9999/0001/2021", "S0909/0001/2020", "Other", "College", OTHER));        // another college's student

        JsonNode r = s.body(s.call(post("/api/registry/nactvet-numbers/pull"), registrar, pull).andExpect(status().isOk()));
        assertThat(r.get("read").asInt()).isEqualTo(5);
        assertThat(r.get("ours").asInt()).isEqualTo(4);
        assertThat(r.get("filled").asInt()).isEqualTo(1);
        Map<String, JsonNode> byNumber = new HashMap<>();
        r.get("lines").forEach(l -> byNumber.put(l.get("nactvetRegNo").asString(), l));
        assertThat(byNumber.get("NS0387/0024/2021").get("outcome").asString()).isEqualTo("FILLED");
        assertThat(byNumber.get("NS0387/0025/2021").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0387/0025/2021").get("registrationNo").asString()).isEqualTo("OLD/21/0002");
        assertThat(byNumber.get("NS0387/0026/2021").get("outcome").asString()).isEqualTo("DIFFERENT");
        assertThat(byNumber.get("NS0387/0027/2021").get("outcome").asString()).isEqualTo("NOT_IN_CIMS");
        assertThat(byNumber).doesNotContainKey("NS9999/0001/2021");
        Map<String, String> numbers = new HashMap<>();
        db(() -> {
            jdbc.query("select registration_no, nactvet_reg_no from students", rs -> {
                numbers.put(rs.getString(1), rs.getString(2));
            });
            return null;
        });
        assertThat(numbers.get("OLD/21/0001")).isEqualTo("NS0387/0024/2021");
        assertThat(numbers.get("OLD/21/0002")).isNull();                      // a name match waits for the Registrar
        assertThat(numbers.get("OLD/21/0003")).isEqualTo("NS0387/0001/2021");  // never overwritten
        assertThat(db(() -> jdbc.queryForObject("select count(*) from integration_calls where system = 'NACTVET_ENROLMENT'", Integer.class))).isEqualTo(2);

        // the Registrar accepts the suggestion; asking again finds both already in CIMS
        long baraka = byNumber.get("NS0387/0025/2021").get("studentId").asLong();
        s.call(put("/api/registry/students/" + baraka + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"NS0387/0025/2021\"}").andExpect(status().isOk());
        s.call(post("/api/registry/nactvet-numbers/pull"), registrar, pull).andExpect(jsonPath("$.filled").value(0)).andExpect(jsonPath("$.same").value(2));
    }
}
