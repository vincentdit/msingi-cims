package tz.co.msingi.cims.registry.nactvet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.integration.nactvet.NactvetMarksClient;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetMarksClient;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetStudentClient;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b112: results of students CIMS has none for, read from NACTVET; and the menu's counts of what waits for the signed-in person. */
@IntegrationTest
class NactvetResultsPullIT {

    static final String PROGRAMME = "51bb3a30123b806417c5b9407be9c33ceb2c2e4b";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired NactvetMarksClient marksClient;
    @Autowired NactvetStudentClient studentClient;

    TestData.Institution inst;
    AdmissionScenario s;
    SimulatedNactvetMarksClient marks;
    SimulatedNactvetStudentClient gpas;
    String registrar, exams, lecturer;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "R" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "exams", Role.EXAMINATIONS_OFFICER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        registrar = s.staffToken("registrar");
        exams = s.staffToken("exams");
        lecturer = s.staffToken("lecturer");
        marks = AopTestUtils.getTargetObject(marksClient);
        gpas = AopTestUtils.getTargetObject(studentClient);
        marks.clear();
        gpas.clear();
    }

    @AfterEach
    void tearDown() {
        marks.clear();
        gpas.clear();
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private long student(long year, long intake, String reg, String nactvetNo, String name) {
        return db(() -> jdbc.queryForObject("""
                insert into students (tenant_id, registration_no, first_name, surname, sex, date_of_birth, nationality, programme_id, entry_academic_year_id,
                  intake_id, year_of_study, status, admitted_at, admitted_by_name, nactvet_reg_no)
                values (cims_current_tenant(), ?, ?, 'Test', 'F', '2005-01-01', 'Tanzanian', ?, ?, ?, 1, 'COMPLETED', now(), 'test', ?) returning id""",
                Long.class, reg, name, inst.programmeId(), year, intake, nactvetNo));
    }

    @Test
    void resultsOfStudentsBroughtInAreReadFromNactvetYearByYearAndShownAsEarlierResults() throws Exception {
        db(() -> jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", PROGRAMME, inst.programmeId()));
        long year = db(() -> jdbc.queryForObject("""
                insert into academic_years (tenant_id, code, start_date, end_date) values (cims_current_tenant(), '2024/2025', '2024-09-01', '2025-08-31') returning id""",
                Long.class));
        long intake = db(() -> jdbc.queryForObject("select id from intakes where code = 'SEPTEMBER'", Long.class));
        long asha = student(year, intake, "NS0001/0000/2024", "NS0001/0000/2024", "Asha");
        student(year, intake, "NS0001/0002/2024", "NS0001/0002/2024", "Baraka");     // NACTVET has nothing for him
        student(year, intake, "OLD/0003", null, "Chausiku");                          // no NACTVET number: not asked
        student(year, intake, "NS0003/0000/2024", "NS0003/0000/2024", "Daudi");      // b124: NACTVET has nothing at all: a gap

        marks.giveFor("2024/2025", "ONE", "NS0001/0000/2024", "ITU 04101", new BigDecimal("30"), new BigDecimal("70"), new BigDecimal("60"),
                new BigDecimal("40"), true);
        marks.giveFor("2024/2025", "TWO", "NS0001/0000/2024", "ITU 04102", new BigDecimal("20"), new BigDecimal("40"), null,
                new BigDecimal("25"), false);
        gpas.gpa("NS0001/0000/2024", "2024/2025", "3.0", "1.5", "2.3");

        String cohort = "/api/registry/nactvet-results/cohort?entryYearId=" + year + "&intakeId=" + intake;
        s.call(get(cohort), lecturer, null).andExpect(status().isForbidden());
        JsonNode c = s.body(s.call(get(cohort), registrar, null).andExpect(status().isOk()));
        assertThat(c.get("students").asInt()).isEqualTo(4);
        assertThat(c.get("withNumber").asInt()).isEqualTo(3);
        assertThat(c.get("notAsked").toString()).contains("1 student: no NACTVET registration number");

        String start = "{\"entryYearId\":" + year + ",\"intakeId\":" + intake + "}";
        JsonNode p = s.body(s.call(post("/api/registry/nactvet-results/pulls"), exams, start).andExpect(status().isOk()));
        JsonNode done = waitFor(p.get("id").asLong());
        assertThat(done.get("status").asString()).as(done.toString()).isEqualTo("DONE");
        assertThat(done.get("asked").asInt()).isEqualTo(3);
        assertThat(done.get("found").asInt()).isEqualTo(2);         // Baraka: NACTVET has only his award
        assertThat(done.get("semesters").asInt()).isEqualTo(4);
        // b124: who has gaps, and which years
        assertThat(done.get("gaps").asInt()).isEqualTo(1);
        JsonNode gaps = s.body(s.call(get("/api/registry/nactvet-results/pulls/" + done.get("id").asLong() + "/gaps"), registrar, null).andExpect(status().isOk()));
        assertThat(gaps).hasSize(1);
        assertThat(gaps.get(0).get("registrationNo").asString()).isEqualTo("NS0003/0000/2024");
        assertThat(gaps.get(0).get("missing").asString()).isEqualTo("2024/2025 (NTA4): nothing for the year");
        s.call(get("/api/registry/nactvet-results/pulls/" + done.get("id").asLong() + "/gaps"), lecturer, null).andExpect(status().isForbidden());

        // Baraka finished the level: NACTVET's award gives each module's final grade and credits, and the level's GPA and class
        long baraka = db(() -> jdbc.queryForObject("select id from students where registration_no = 'NS0001/0002/2024'", Long.class));
        JsonNode award = s.body(s.call(get("/api/registry/students/" + baraka + "/earlier-results"), registrar, null));
        assertThat(award).hasSize(2);
        JsonNode first = award.get(0).get("modules").get(0);
        assertThat(first.get("code").asString()).isEqualTo("GST04101");
        assertThat(first.get("grade").asString()).isEqualTo("B");
        assertThat(first.get("points").decimalValue()).isEqualByComparingTo("3");
        assertThat(first.get("credits").decimalValue()).isEqualByComparingTo("6");
        assertThat(first.has("marks") && !first.get("marks").isNull()).isFalse();
        assertThat(award.get(1).get("cgpa").isNull()).isFalse();
        assertThat(award.get(1).get("decision").asString()).endsWith("· PASS");

        JsonNode earlier = s.body(s.call(get("/api/registry/students/" + asha + "/earlier-results"), registrar, null).andExpect(status().isOk()));
        assertThat(earlier).hasSize(2);
        JsonNode one = earlier.get(0);
        assertThat(one.get("source").asString()).isEqualTo("NACTVET");
        assertThat(one.get("ntaLevel").asString()).isEqualTo("NTA4");
        assertThat(one.get("gpa").decimalValue()).isEqualByComparingTo("3.0");
        assertThat(one.get("decision").asString()).isEqualTo("PASS");
        JsonNode m = one.get("modules").get(0);
        assertThat(m.get("code").asString()).isEqualTo("ITU 04101");
        assertThat(m.get("marks").decimalValue()).isEqualByComparingTo("70");
        assertThat(m.get("grade").asString()).isEqualTo("B");                // 65-79 for NTA level 4
        assertThat(m.get("points").decimalValue()).isEqualByComparingTo("3");
        assertThat(m.get("seConfirmed").asBoolean()).isTrue();
        assertThat(m.at("/caItems/WRI").decimalValue()).isEqualByComparingTo("30");
        assertThat(m.get("written").decimalValue()).isEqualByComparingTo("70");
        assertThat(m.get("practical").decimalValue()).isEqualByComparingTo("60");
        JsonNode two = earlier.get(1);
        assertThat(two.get("cgpa").decimalValue()).isEqualByComparingTo("2.3");
        assertThat(two.at("/modules/0/grade").asString()).isEqualTo("D");    // 45: 40-49
        assertThat(two.at("/modules/0/seConfirmed").asBoolean()).isFalse();

        // b292: each semester's results status at NACTVET, and the student with nothing at NACTVET
        JsonNode st = s.body(s.call(get("/api/registry/students/" + asha + "/nactvet-status"), registrar, null).andExpect(status().isOk()));
        assertThat(st.get("nactvetRegNo").asString()).isEqualTo("NS0001/0000/2024");
        assertThat(st.at("/results/0/status").asString()).isEqualTo("CONFIRMED");
        assertThat(st.at("/results/1/status").asString()).isEqualTo("PENDING");
        long gapStudent = db(() -> jdbc.queryForObject("select id from students where nactvet_reg_no = 'NS0003/0000/2024'", Long.class));
        JsonNode none = s.body(s.call(get("/api/registry/students/" + gapStudent + "/nactvet-status"), registrar, null));
        assertThat(none.get("results").findValuesAsString("status")).containsExactly("NOT_SUBMITTED", "NOT_SUBMITTED");
        s.call(get("/api/registry/students/" + asha + "/nactvet-status"), lecturer, null).andExpect(status().isForbidden());

        // b175: who got results in this reading, to open their records
        JsonNode kept = s.body(s.call(get("/api/registry/nactvet-results/pulls/" + done.get("id").asLong() + "/kept"), registrar, null).andExpect(status().isOk()));
        assertThat(kept.findValuesAsString("registrationNo")).containsExactlyInAnyOrder("NS0001/0000/2024", "NS0001/0002/2024");
        assertThat(kept.toString()).contains("2024/2025 sem 1, 2024/2025 sem 2");
        assertThat(c.get("withResultsFromNactvet").asInt()).isZero();
        assertThat(s.body(s.call(get(cohort), registrar, null)).get("withResultsFromNactvet").asInt()).isEqualTo(2);

        // b175: read again (only what is missing, the default): the semesters already in CIMS are left as they are and NACTVET is not asked
        JsonNode missing = waitFor(s.body(s.call(post("/api/registry/nactvet-results/pulls"), registrar, start).andExpect(status().isOk())
                .andExpect(jsonPath("$.onlyMissing").value(true))).get("id").asLong());
        assertThat(missing.get("skipped").asInt()).isEqualTo(4);
        assertThat(missing.get("semesters").asInt()).isZero();
        assertThat(missing.get("message").asString()).contains("4 semester(s) already in CIMS left as they were");

        // read again, every semester, for every intake of the year: what came from NACTVET is replaced, not repeated
        String anyIntake = "{\"entryYearId\":" + year + ",\"onlyMissing\":false}";
        assertThat(s.body(s.call(get("/api/registry/nactvet-results/cohort?entryYearId=" + year), registrar, null)).get("withNumber").asInt()).isEqualTo(3);
        s.call(post("/api/registry/nactvet-results/pulls"), registrar, anyIntake).andExpect(status().isOk()).andExpect(jsonPath("$.intake").value("All intakes"));
        JsonNode again = null;
        for (JsonNode x : s.body(s.call(get("/api/registry/nactvet-results/pulls"), registrar, null))) { again = x; break; }
        waitFor(again.get("id").asLong());
        JsonNode after = s.body(s.call(get("/api/registry/students/" + asha + "/earlier-results"), registrar, null));
        assertThat(after).hasSize(2);
        assertThat(after.get(0).get("modules")).hasSize(1);
    }

    /** b470: an earlier NTA level's record keeps the person's one NACTVET number as its earlier number, and is asked about with it. */
    @Test
    void anEarlierLevelIsAskedAboutWithThePersonsNumber() throws Exception {
        db(() -> jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", PROGRAMME, inst.programmeId()));
        long year = db(() -> jdbc.queryForObject("""
                insert into academic_years (tenant_id, code, start_date, end_date) values (cims_current_tenant(), '2021/2022', '2021-09-01', '2022-08-31') returning id""",
                Long.class));
        long intake = db(() -> jdbc.queryForObject("select id from intakes where code = 'SEPTEMBER'", Long.class));
        long miriam = student(year, intake, "SMART/NTA4/21/0001", null, "Miriam");
        db(() -> jdbc.update("update students set earlier_nactvet_reg_no = 'NP0330/0119/2020' where id = ?", miriam));
        JsonNode c = s.body(s.call(get("/api/registry/nactvet-results/cohort?entryYearId=" + year + "&intakeId=" + intake), registrar, null).andExpect(status().isOk()));
        assertThat(c.get("withNumber").asInt()).isEqualTo(1);
        assertThat(c.get("notAsked").toString()).doesNotContain("no NACTVET registration number");
    }

    @Test
    void studentsAreAskedFromTheYearTheyJoinedNotTheYearAtTheEndOfTheirNactvetNumber() {
        int now = NactvetResultsPull.currentYearStart();
        // b290: the year at the end of the number is the Form Four examination year (NEQ2025002244/2024 joined in 2025/2026): not used
        assertThat(NactvetResultsPull.startAndYears(now, 1, "ACTIVE", 3, "NS0279/0011/" + (now - 2))).containsExactly(now, 1);
        assertThat(NactvetResultsPull.startAndYears(now - 1, 1, "ACTIVE", 1, "NEQ2025002244/" + (now - 2))).containsExactly(now - 1, 1);
        // a student in the second year is asked about both years
        assertThat(NactvetResultsPull.startAndYears(now - 1, 2, "ACTIVE", 3, "NS0001/0000/" + (now - 1))).containsExactly(now - 1, 2);
        assertThat(NactvetResultsPull.startAndYears(now - 1, 2, "ACTIVE", 3, "OLD-17")).containsExactly(now - 1, 2);
        assertThat(NactvetResultsPull.startAndYears(now - 4, 1, "COMPLETED", 3, null)).containsExactly(now - 4, 3);
    }

    @Test
    void theMenuShowsWhatWaitsForTheSignedInPerson() throws Exception {
        db(() -> jdbc.update("""
                insert into import_batches (tenant_id, batch_no, kind, file_name, status, total_rows, error_rows, rows, errors, uploaded_by_name)
                values (cims_current_tenant(), 'IMP-T-1', 'STUDENTS', 'students.csv', 'VALIDATED', 3, 0, '[]'::jsonb, '[]'::jsonb, 'Someone else')"""));
        JsonNode mine = s.body(s.call(get("/api/staff/pending"), registrar, null).andExpect(status().isOk()));
        assertThat(mine.at("/imports/count").asInt()).isEqualTo(1);
        assertThat(mine.at("/imports/hint").asString()).isEqualTo("1 file(s) to check and sign off");
        JsonNode none = s.body(s.call(get("/api/staff/pending"), lecturer, null).andExpect(status().isOk()));
        assertThat(none.has("imports")).isFalse();
        // the examinations officer signs off results files, not students files
        assertThat(s.body(s.call(get("/api/staff/pending"), exams, null)).has("imports")).isFalse();
    }

    private JsonNode waitFor(long id) throws Exception {
        JsonNode p = null;
        for (int i = 0; i < 200; i++) {
            p = s.body(s.call(get("/api/registry/nactvet-results/pulls/" + id), registrar, null));
            if (p.get("status").asString().matches("DONE|FAILED|STOPPED")) return p;
            Thread.sleep(100);
        }
        return p;
    }
}
