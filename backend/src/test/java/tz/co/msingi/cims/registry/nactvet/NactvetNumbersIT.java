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

    private static Enrolled at(String number, String index, String first, String surname, String institution) {
        return new Enrolled(number, index, first, null, surname, "F", null, OURS, "Technician Certificate", "NTA5", institution, "Enrolled");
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
    void onlyThisCollegesStudentsAreKeptNumbersAreFoundByIndexNumberSuggestedByNameAndNeverOverwritten() throws Exception {
        String file = """
                registration_no,first_name,surname,sex,date_of_birth,phone,programme_code,entry_year,intake_code,year_of_study,index_number,exam_year,nactvet_reg_no
                OLD/21/0001,Asha,Mwinyi,F,2003-03-14,0712000011,BTCIT,2024/25,SEPTEMBER,2,S0101/0023,2020,
                OLD/21/0002,Baraka,Said,M,2002-07-01,0712000012,BTCIT,2024/25,SEPTEMBER,2,,,
                OLD/21/0003,Chausiku,Ali,F,2002-01-09,0712000013,BTCIT,2024/25,SEPTEMBER,2,S0101/0025,2020,NS0387/0001/2021
                OLD/21/0004,Dotto,Juma,M,2002-05-05,0712000014,BTCIT,2024/25,SEPTEMBER,2,S0101/0026,2020,
                """;
        var req = multipart("/api/imports/STUDENTS").file(new MockMultipartFile("file", "s.csv", "text/csv", file.getBytes(StandardCharsets.UTF_8)));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + registrar);
        JsonNode batch = s.body(mvc.perform(req).andExpect(status().isCreated()));
        assertThat(batch.get("errorRows").asInt()).as(batch.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + batch.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        // the college as NACTVET knows it (Msingi links it in the console)
        String me = "INST" + tenant;
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        long yearId = db(() -> jdbc.queryForObject("select id from academic_years order by start_date desc limit 1", Long.class));
        String start = "{\"academicYearId\":" + yearId + ",\"intake\":\"SEPT\"}";
        service.pageSize(2);

        s.call(get("/api/registry/nactvet-numbers/scans/latest"), registrar, null).andExpect(status().isNoContent());
        s.call(post("/api/registry/nactvet-numbers/scans"), lecturer, start).andExpect(status().isForbidden());
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode empty = finished();
        assertThat(empty.get("status").asString()).isEqualTo("DONE");
        assertThat(empty.get("institutionRef").asString()).isEqualTo(me);
        String year = empty.get("academicYear").asString();

        nactvet.give(year, "SEPT", at("NS9999/0001/2021", "S0909/0001/2020", "ABEID", "TAJI", "OTHER"));         // another college, same programme
        nactvet.give(year, "SEPT", at("NS0387/0024/2021", "S0101/0023/2020", "ASHA", "MWINYI", me));             // by index number
        nactvet.give(year, "SEPT", at("NS0387/0025/2021", null, "Baraka", "Said", me));                           // by names only
        nactvet.give(year, "SEPT", at("NS9999/0002/2021", "S0909/0002/2020", "VICTORY", "JACKOBO", "OTHER"));   // another college
        nactvet.give(year, "SEPT", at("NS0387/0026/2021", "S0101-0025-2020", "CHAUSIKU", "ALI", me));           // CIMS has another number
        nactvet.give(year, "SEPT", at("NS0387/0027/2021", null, "Zawadi", "Unknown", me));                        // not in CIMS
        nactvet.give(year, "SEPT", at("NS1111/0005/2022", "S0101/0026/2020", "DOTTO", "JUMA", "OTHER"));         // transferred: found by index

        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode r = finished();
        assertThat(r.get("status").asString()).isEqualTo("DONE");
        assertThat(r.get("totalPages").asInt()).isEqualTo(4);
        assertThat(r.get("read").asInt()).isEqualTo(7);
        assertThat(r.get("ours").asInt()).isEqualTo(5);
        assertThat(r.get("filled").asInt()).isEqualTo(2);
        assertThat(r.get("filteredByNactvet").asBoolean()).isFalse();
        Map<String, JsonNode> byNumber = new HashMap<>();
        s.body(s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null))
                .forEach(l -> byNumber.put(l.get("nactvetRegNo").asString(), l));
        assertThat(byNumber.get("NS0387/0024/2021").get("outcome").asString()).isEqualTo("FILLED");
        assertThat(byNumber.get("NS1111/0005/2022").get("outcome").asString()).isEqualTo("FILLED");
        assertThat(byNumber.get("NS0387/0025/2021").get("outcome").asString()).isEqualTo("SUGGESTED");
        assertThat(byNumber.get("NS0387/0025/2021").get("registrationNo").asString()).isEqualTo("OLD/21/0002");
        assertThat(byNumber.get("NS0387/0026/2021").get("outcome").asString()).isEqualTo("DIFFERENT");
        assertThat(byNumber.get("NS0387/0027/2021").get("outcome").asString()).isEqualTo("NOT_IN_CIMS");
        assertThat(byNumber).doesNotContainKeys("NS9999/0001/2021", "NS9999/0002/2021");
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
        assertThat(numbers.get("OLD/21/0004")).isEqualTo("NS1111/0005/2022");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from integration_calls where system = 'NACTVET_ENROLMENT'", Integer.class))).isEqualTo(5);

        // the Registrar accepts the suggestion; when NACTVET answers with this college's students only, CIMS says so
        long baraka = byNumber.get("NS0387/0025/2021").get("studentId").asLong();
        s.call(put("/api/registry/students/" + baraka + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"NS0387/0025/2021\"}").andExpect(status().isOk());
        s.call(get("/api/registry/nactvet-numbers/scans/" + r.get("id").asLong() + "/lines"), registrar, null)
                .andExpect(jsonPath("$[?(@.nactvetRegNo == 'NS0387/0025/2021')].accepted").value(true));
        nactvet.filtersByInstitution(true);
        s.call(post("/api/registry/nactvet-numbers/scans"), registrar, start).andExpect(status().isOk());
        JsonNode again = finished();
        assertThat(again.get("filteredByNactvet").asBoolean()).isTrue();
        assertThat(again.get("read").asInt()).isEqualTo(4);
        assertThat(again.get("filled").asInt()).isZero();
        assertThat(again.get("same").asInt()).isEqualTo(2);
    }
}
