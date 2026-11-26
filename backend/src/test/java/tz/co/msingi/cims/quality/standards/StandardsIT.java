package tz.co.msingi.cims.quality.standards;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b132: NACTVET's Standards for TVET (2025), phases 1 and 2. */
@IntegrationTest
class StandardsIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired StandardsReminders reminders;

    AdmissionScenario s;
    TestData.Institution inst;
    String qa, hr, lecturer;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "Q" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "qa", Role.QUALITY_ASSURANCE_OFFICER);
        data.staff(inst.tenant(), "hr", Role.HR_OFFICER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        qa = s.staffToken("qa");
        hr = s.staffToken("hr");
        lecturer = s.staffToken("lecturer");
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    @Test
    void capacityTrainersExaminersAttachmentAndTheFee() throws Exception {
        s.call(get("/api/standards/summary"), lecturer, null).andExpect(status().isForbidden());
        JsonNode st = s.body(s.call(get("/api/standards/settings"), qa, null).andExpect(status().isOk()));
        assertThat(st.get("practicalRatio").asInt()).isEqualTo(20);
        assertThat(st.get("trainerRule").asString()).isEqualTo("TIMES");

        // Appendix 3: the office gives seats, space and equipment; CIMS shows the four limits and the one that binds
        long pid = inst.programmeId();
        JsonNode cap = s.body(s.call(put("/api/standards/capacity/" + pid), qa,
                "{\"practical\":true,\"seats\":100,\"spacePerStudent\":5,\"equipment\":30,\"equipmentPerStudent\":1,\"trainers\":10,\"placements\":15}")
                .andExpect(status().isOk()));
        JsonNode row = null;
        for (JsonNode r : cap) if (r.get("programmeId").asLong() == pid) row = r;
        assertThat(row).isNotNull();
        assertThat(row.get("capacity").asInt()).isEqualTo(15);
        assertThat(row.get("limitedBy").asString()).isEqualTo("Placements");
        s.call(put("/api/standards/capacity/" + pid), qa, "{\"seats\":-1}").andExpect(jsonPath("$.code").value("INVALID_CAPACITY"));

        // the trainer register: licence, qualification, industry, training and attachment
        long staff = db(() -> jdbc.queryForObject("""
                insert into staff_members (tenant_id, staff_no, full_name, gender, category, employment, highest_qualification)
                values (cims_current_tenant(), 'TR-1', 'Neema Kweka', 'F', 'ACADEMIC', 'PERMANENT', 'BACHELOR') returning id""", Long.class));
        JsonNode trainers = s.body(s.call(get("/api/standards/trainers"), qa, null));
        assertThat(trainers.get(0).at("/licence/state").asString()).isEqualTo("MISSING");
        assertThat(trainers.get(0).get("compliant").asBoolean()).isFalse();
        s.call(put("/api/standards/trainers/" + staff), lecturer, "{}").andExpect(status().isForbidden());
        s.call(put("/api/standards/trainers/" + staff), hr, "{\"licenceNo\":\"NACTVET/TR/0042\",\"licenceExpiresOn\":\"" + LocalDate.now().plusYears(2)
                + "\",\"industryExperienceMonths\":18}").andExpect(status().isOk());
        s.call(post("/api/standards/trainers/" + staff + "/development"), hr, "{\"kind\":\"TRAINING\",\"title\":\"CBET pedagogy\",\"startsOn\":\""
                + LocalDate.now().minusMonths(6) + "\",\"endsOn\":\"" + LocalDate.now().minusMonths(3) + "\",\"days\":90}").andExpect(status().isOk());
        s.call(post("/api/standards/trainers/" + staff + "/development"), hr, "{\"kind\":\"ATTACHMENT\",\"title\":\"TANESCO workshop\",\"startsOn\":\""
                + LocalDate.now().minusMonths(2) + "\",\"endsOn\":\"" + LocalDate.now().minusMonths(1) + "\",\"days\":30}").andExpect(status().isOk());
        trainers = s.body(s.call(get("/api/standards/trainers"), qa, null));
        assertThat(trainers.get(0).get("compliant").asBoolean()).as(trainers.toString()).isTrue();

        // external examiners: at most two terms of three years; a report a year
        s.call(post("/api/standards/examiners"), qa, "{\"fullName\":\"Dr. Juma Ali\",\"institution\":\"DIT\",\"termNo\":3,\"termStartsOn\":\"2026-01-01\","
                + "\"termEndsOn\":\"2028-12-31\"}").andExpect(jsonPath("$.code").value("TOO_MANY_TERMS"));
        s.call(post("/api/standards/examiners"), qa, "{\"fullName\":\"Dr. Juma Ali\",\"institution\":\"DIT\",\"termStartsOn\":\"2026-01-01\","
                + "\"termEndsOn\":\"2030-01-01\"}").andExpect(jsonPath("$.code").value("TERM_TOO_LONG"));
        JsonNode ex = s.body(s.call(post("/api/standards/examiners"), qa, "{\"fullName\":\"Dr. Juma Ali\",\"institution\":\"DIT\",\"termStartsOn\":\""
                + LocalDate.now().minusMonths(2) + "\",\"termEndsOn\":\"" + LocalDate.now().plusYears(2) + "\"}").andExpect(status().isOk()));
        assertThat(ex.get(0).get("problems").toString()).contains("No NACTVET approval recorded");

        // attachment: an organisation's MoU and places
        long org = db(() -> jdbc.queryForObject("insert into placement_organisations (tenant_id, name) values (cims_current_tenant(), 'TANESCO') returning id",
                Long.class));
        JsonNode at = s.body(s.call(get("/api/standards/attachment"), qa, null));
        assertThat(at.at("/organisations/0/mou/state").asString()).isEqualTo("MISSING");
        at = s.body(s.call(put("/api/standards/attachment/organisations/" + org), qa, "{\"mouSignedOn\":\"" + LocalDate.now().minusYears(1)
                + "\",\"mouExpiresOn\":\"" + LocalDate.now().plusYears(4) + "\",\"places\":12}").andExpect(status().isOk()));
        assertThat(at.at("/organisations/0/mou/state").asString()).isEqualTo("OK");
        assertThat(at.get("guaranteedPlaces").asInt()).isEqualTo(12);

        // the QA fee once NACTVET has set it
        s.call(put("/api/standards/settings"), qa, json.writeValueAsString(new StandardsService.Settings(20, 45, 10, 20, "TIMES", 3, 90, 90, 2, 30, 12, 5,
                3, 2, new BigDecimal("5000"), null))).andExpect(status().isOk());
        JsonNode fee = s.body(s.call(get("/api/standards/qa-fee"), qa, null));
        assertThat(fee.get("perTrainee").decimalValue()).isEqualByComparingTo("5000");
        JsonNode sum = s.body(s.call(get("/api/standards/summary"), qa, null).andExpect(status().isOk()));
        assertThat(sum.get("trainersCompliant").asInt()).isEqualTo(1);
        assertThat(sum.get("examinersWithProblems").asInt()).isEqualTo(1);
    }

    @Test
    void selfAssessmentAnnualReturnsAndReminders() throws Exception {
        // b133: a round: CIMS measures its items at once; the office assesses the rest
        JsonNode a = s.body(s.call(post("/api/standards/assessments"), qa, "{\"title\":\"Self-assessment 2026\"}").andExpect(status().isOk()));
        long id = a.get("id").asLong();
        s.call(post("/api/standards/assessments"), qa, "{}").andExpect(jsonPath("$.code").value("ASSESSMENT_OPEN"));
        assertThat(a.get("items").size()).isEqualTo(StandardsChecklist.ITEMS.size());
        JsonNode licence = null;
        for (JsonNode i : a.get("items")) if ("3.1".equals(i.get("code").asString())) licence = i;
        assertThat(licence.get("auto").asBoolean()).isTrue();
        assertThat(licence.get("state").asString()).isEqualTo("NOT_MET");
        s.call(put("/api/standards/assessment-items/" + licence.get("id").asLong()), qa, "{\"state\":\"MET\"}")
                .andExpect(jsonPath("$.code").value("MEASURED_BY_CIMS"));
        s.call(post("/api/standards/assessments/" + id + "/close"), qa, null).andExpect(jsonPath("$.code").value("ITEMS_OPEN"));
        // every item the office answers: met, except criterion 8 not met
        for (JsonNode i : a.get("items")) {
            if (i.get("auto").asBoolean()) continue;
            String state = i.get("criterion").asInt() == 8 ? "NOT_MET" : "MET";
            s.call(put("/api/standards/assessment-items/" + i.get("id").asLong()), qa, "{\"state\":\"" + state + "\",\"detail\":\"Seen\"}")
                    .andExpect(status().isOk());
        }
        a = s.body(s.call(post("/api/standards/assessments/" + id + "/refresh"), qa, null));
        JsonNode c8 = a.get("criteria").get(7);
        assertThat(c8.get("percent").asInt()).isZero();
        assertThat(c8.get("actionNeeded").asBoolean()).isTrue();
        s.call(post("/api/standards/assessments/" + id + "/close"), qa, null).andExpect(jsonPath("$.code").value("ACTION_PLAN_MISSING"));
        for (JsonNode c : a.get("criteria")) {
            if (!c.get("below").asBoolean()) continue;
            s.call(post("/api/standards/assessments/" + id + "/actions"), qa, "{\"criterion\":" + c.get("no").asInt()
                    + ",\"action\":\"Close the gap\",\"owner\":\"Principal\"}").andExpect(status().isOk());
        }
        a = s.body(s.call(post("/api/standards/assessments/" + id + "/close"), qa, null).andExpect(status().isOk()));
        assertThat(a.get("status").asString()).isEqualTo("CLOSED");
        assertThat(a.get("actions").get(0).get("dueOn").asString()).isEqualTo(LocalDate.now().plusMonths(1).toString());
        s.call(get("/api/standards/assessments"), lecturer, null).andExpect(status().isForbidden());
        JsonNode rounds = s.body(s.call(get("/api/standards/assessments"), hr, null).andExpect(status().isOk()));
        assertThat(rounds.get(0).get("below").asInt()).isPositive();

        // the annual returns workbook
        byte[] x = s.call(get("/api/standards/annual-returns.xlsx"), qa, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(x))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(9);
            assertThat(wb.getSheet("8 Quality").getRow(2).getCell(0).getStringCellValue()).contains("Self-assessment 2026");
        }

        // reminders: a licence running out reaches HR and QA once
        db(() -> jdbc.update("""
                insert into staff_members (tenant_id, staff_no, full_name, gender, category, employment, highest_qualification, nactvet_licence_no,
                    licence_expires_on, phone) values (cims_current_tenant(), 'TR-2', 'Asha Mrisho', 'F', 'ACADEMIC', 'PERMANENT', 'BACHELOR', 'TR/77', ?, '0713000077')""",
                LocalDate.now().plusDays(20)));
        int first = db(() -> reminders.daily());
        int again = db(() -> reminders.daily());
        assertThat(first).isEqualTo(1);
        assertThat(again).isZero();
        assertThat(db(() -> jdbc.queryForList("select subject from standards_reminders", String.class))).singleElement().asString().startsWith("LICENCE:");
    }
}
