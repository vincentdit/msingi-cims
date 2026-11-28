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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
    String qa, hr, lecturer, stores;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "Q" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "qa", Role.QUALITY_ASSURANCE_OFFICER);
        data.staff(inst.tenant(), "hr", Role.HR_OFFICER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        data.staff(inst.tenant(), "stores", Role.STORES_OFFICER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        qa = s.staffToken("qa");
        hr = s.staffToken("hr");
        lecturer = s.staffToken("lecturer");
        stores = s.staffToken("stores");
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
        // b139: CIMS measures every item now, so none is left for the office to answer; criterion 8 (no budget, other income or QA fee) is not met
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

    private static JsonNode find(JsonNode rows, String key, String value) {
        for (JsonNode r : rows) if (value.equals(r.get(key).asString())) return r;
        return null;
    }

    @Test
    void governanceQaCommitteeAndEvidenceFeedTheSelfAssessment() throws Exception {
        LocalDate today = LocalDate.now();
        // b134: the Board; only the QA office writes, others may read
        String member = "{\"fullName\":\"Dr. Neema Kweka\",\"role\":\"CHAIR\",\"representing\":\"OWNER\",\"appointedOn\":\"" + today.minusYears(1) + "\"}";
        s.call(post("/api/standards/registers/board-members"), lecturer, member).andExpect(status().isForbidden());
        s.call(post("/api/standards/registers/board-members"), hr, member).andExpect(status().isForbidden());
        JsonNode board = s.body(s.call(post("/api/standards/registers/board-members"), qa, member).andExpect(status().isOk()));
        assertThat(board.get(0).get("termEndsOn").asString()).isEqualTo(today.minusYears(1).plusYears(3).minusDays(1).toString());
        assertThat(board.get(0).get("problems").size()).isZero();
        s.call(post("/api/standards/registers/board-members"), qa, "{\"fullName\":\"\"}").andExpect(jsonPath("$.code").value("FIELD_MISSING"));
        s.call(post("/api/standards/registers/board-members"), qa, "{\"fullName\":\"X\",\"role\":\"KING\",\"appointedOn\":\"2025-01-01\"}")
                .andExpect(jsonPath("$.code").value("FIELD_INVALID"));
        s.call(get("/api/standards/registers/nonsense"), qa, null).andExpect(status().isNotFound());
        // a member past two terms is flagged
        board = s.body(s.call(post("/api/standards/registers/board-members"), qa, "{\"fullName\":\"Mr. Juma Ally\",\"termNo\":3,\"appointedOn\":\""
                + today.minusYears(2) + "\"}").andExpect(status().isOk()));
        JsonNode juma = find(board, "fullName", "Mr. Juma Ally");
        assertThat(juma.get("problems").get(0).asString()).contains("the standards allow 2");
        s.call(put("/api/standards/registers/board-members/" + juma.get("id").asLong()), qa, "{\"active\":false}").andExpect(status().isOk());
        for (int m : new int[]{2, 8}) {
            s.call(post("/api/standards/registers/meetings"), qa, "{\"heldOn\":\"" + today.minusMonths(m) + "\",\"minuteRef\":\"GB/" + m + "\"}")
                    .andExpect(status().isOk());
        }
        JsonNode boardMeetings = s.body(s.call(get("/api/standards/registers/meetings?parent=BOARD"), hr, null).andExpect(status().isOk()));
        assertThat(boardMeetings.size()).isEqualTo(2);

        // the QA committee, chaired by the Principal; each required committee once
        JsonNode cs = s.body(s.call(post("/api/standards/registers/committees"), qa, "{\"kind\":\"QUALITY_ASSURANCE\"}").andExpect(status().isOk()));
        long qac = cs.get(0).get("id").asLong();
        assertThat(cs.get(0).get("name").asString()).isEqualTo("Quality Assurance Committee");
        s.call(post("/api/standards/registers/committees"), qa, "{\"kind\":\"QUALITY_ASSURANCE\"}").andExpect(jsonPath("$.code").value("REGISTER_CONFLICT"));
        s.call(post("/api/standards/registers/committee-members"), qa, "{\"committeeId\":" + qac
                + ",\"fullName\":\"Eng. Asha Said\",\"role\":\"CHAIR\",\"principal\":true,\"position\":\"Principal\"}").andExpect(status().isOk());
        JsonNode qaMembers = s.body(s.call(post("/api/standards/registers/committee-members"), qa, "{\"committeeId\":" + qac
                + ",\"fullName\":\"Ms. Rehema Mushi\",\"role\":\"SECRETARY\"}").andExpect(status().isOk()));
        assertThat(qaMembers.size()).isEqualTo(2);
        // approved documents, this year's work plan, an internal audit with its corrective action
        s.call(post("/api/standards/registers/documents"), qa, "{\"kind\":\"STRATEGIC_PLAN\",\"title\":\"Strategic plan 2024-2029\",\"approvedOn\":\""
                + today.minusYears(2) + "\"}").andExpect(status().isOk());
        JsonNode docs = s.body(s.call(post("/api/standards/registers/documents"), qa, "{\"kind\":\"QA_POLICY\",\"title\":\"QA policy\",\"approvedOn\":\""
                + today.minusYears(1) + "\",\"reviewDueOn\":\"" + today.plusDays(10) + "\"}").andExpect(status().isOk()));
        long policy = find(docs, "kind", "QA_POLICY").get("id").asLong();
        assertThat(find(docs, "kind", "QA_POLICY").get("problems").get(0).asString()).isEqualTo("No copy attached");
        var file = new org.springframework.mock.web.MockMultipartFile("file", "qa-policy.pdf", "application/pdf", new byte[]{1, 2, 3});
        docs = s.body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/standards/registers/documents/" + policy + "/file")
                .file(file).header("Authorization", "Bearer " + qa).header("X-Tenant", inst.tenant().getCode())).andExpect(status().isOk()));
        assertThat(find(docs, "kind", "QA_POLICY").get("fileName").asString()).isEqualTo("qa-policy.pdf");
        s.call(post("/api/standards/registers/work-plan"), qa, "{\"planYear\":" + today.getYear() + ",\"activity\":\"Internal audit of the examinations office\",\"dueOn\":\""
                + today.plusMonths(1) + "\"}").andExpect(status().isOk());
        JsonNode audits = s.body(s.call(post("/api/standards/registers/audits"), qa, "{\"auditedOn\":\"" + today.minusDays(5)
                + "\",\"scope\":\"Examinations office\",\"findings\":\"Moderation forms missing\"}").andExpect(status().isOk()));
        long auditId = audits.get(0).get("id").asLong();
        assertThat(audits.get(0).get("problems").get(0).asString()).contains("No corrective");
        JsonNode actions = s.body(s.call(post("/api/standards/registers/audit-actions"), qa, "{\"auditId\":" + auditId
                + ",\"finding\":\"Moderation forms missing\",\"action\":\"File the forms for every module\",\"dueOn\":\"" + today.minusDays(1) + "\"}")
                .andExpect(status().isOk()));
        assertThat(actions.get(0).get("problems").get(0).asString()).startsWith("Overdue since");
        s.call(post("/api/standards/registers/audit-actions"), qa, "{\"auditId\":999999,\"finding\":\"x\",\"action\":\"y\"}").andExpect(status().isNotFound());
        JsonNode q = s.body(s.call(get("/api/standards/qa"), hr, null).andExpect(status().isOk()));
        assertThat(q.get("chairIsPrincipal").asBoolean()).isTrue();
        assertThat(q.get("members").asInt()).isEqualTo(2);
        assertThat(q.get("overdueActions").asInt()).isEqualTo(1);
        JsonNode g = s.body(s.call(get("/api/standards/governance"), qa, null).andExpect(status().isOk()));
        assertThat(g.get("boardMeetings").asInt()).isEqualTo(2);
        assertThat(g.get("boardMembers").asInt()).isEqualTo(1);
        assertThat(find(g.get("committees"), "kind", "QUALITY_ASSURANCE").get("state").asString()).isEqualTo("WARNING");   // no terms of reference yet
        assertThat(find(g.get("committees"), "kind", "AUDIT").get("state").asString()).isEqualTo("MISSING");

        // employers' feedback; the IPT coordinator may record it too
        s.call(post("/api/standards/registers/employer-feedback"), qa, "{\"receivedOn\":\"" + today.minusDays(3) + "\"}")
                .andExpect(jsonPath("$.code").value("FIELD_MISSING"));
        s.call(post("/api/standards/registers/employer-feedback"), qa, "{\"employerName\":\"Tanga Cement\",\"receivedOn\":\"" + today.minusDays(3)
                + "\",\"channel\":\"IPT_VISIT\",\"rating\":4,\"comments\":\"Good workshop skills\"}").andExpect(status().isOk());
        s.call(post("/api/standards/registers/employer-feedback"), qa, "{\"employerName\":\"X\",\"receivedOn\":\"2026-01-01\",\"rating\":9}")
                .andExpect(jsonPath("$.code").value("FIELD_INVALID"));

        // the further figures, and Std 6
        JsonNode th = s.body(s.call(get("/api/standards/thresholds"), qa, null).andExpect(status().isOk()));
        assertThat(th.get("practicalMinPct").asInt()).isEqualTo(75);
        s.call(put("/api/standards/thresholds"), qa, "{\"practicalMinPct\":75,\"softSkillsMinPct\":20,\"hospitalitySoftSkillsPct\":40,\"digitalLibraryPct\":60,"
                + "\"resultsUploadDays\":30,\"boardMinMeetings\":2,\"boardTermYears\":3,\"boardMaxTerms\":2,\"strategicPlanYears\":5,\"meFrameworkYears\":3,"
                + "\"vtcCategory\":\"Z\"}").andExpect(jsonPath("$.code").value("INVALID_SETTING"));
        JsonNode vtc = s.body(s.call(get("/api/standards/vtc"), qa, null).andExpect(status().isOk()));
        assertThat(vtc.get("categories").size()).isEqualTo(4);

        // module hours: the curriculum check and the hospitality share
        long pid = inst.programmeId();
        JsonNode hours = s.body(s.call(put("/api/standards/curriculum-hours/" + pid + "/hospitality"), qa, "{\"hospitality\":true}").andExpect(status().isOk()));
        JsonNode prog = find(hours, "programmeId", String.valueOf(pid));
        assertThat(prog.get("hospitality").asBoolean()).isTrue();
        assertThat(prog.get("softSkillsTarget").asInt()).isEqualTo(40);

        // an asset's maintenance schedule and insurance
        JsonNode asset = s.body(s.call(post("/api/assets"), stores, "{\"name\":\"Lathe machine\",\"category\":\"WORKSHOP\"}").andExpect(status().isOk()));
        long assetId = asset.get("asset").get("id").asLong();
        asset = s.body(s.call(put("/api/assets/" + assetId + "/care"), stores, "{\"maintenanceEveryMonths\":6,\"insured\":true,\"insuranceRef\":\"POL-9\",\"insuranceExpiresOn\":\""
                + today.plusDays(10) + "\"}").andExpect(status().isOk()));
        assertThat(asset.get("asset").get("nextMaintenanceOn").asString()).isEqualTo(today.plusMonths(6).toString());
        asset = s.body(s.call(post("/api/assets/" + assetId + "/maintained"), stores, "{\"note\":\"Oiled and aligned\"}").andExpect(status().isOk()));
        assertThat(asset.get("history").get(0).get("kind").asString()).isEqualTo("MAINTAINED");

        // the self-assessment reads all of it
        JsonNode a = s.body(s.call(post("/api/standards/assessments"), qa, "{}").andExpect(status().isOk()));
        assertThat(a.get("items").size()).isEqualTo(StandardsChecklist.ITEMS.size());
        assertThat(find(a.get("items"), "code", "1.1").get("state").asString()).isEqualTo("MET");
        assertThat(find(a.get("items"), "code", "1.2").get("state").asString()).isEqualTo("MET");
        assertThat(find(a.get("items"), "code", "1.3").get("state").asString()).isEqualTo("NOT_MET");
        JsonNode qaItem = find(a.get("items"), "code", "1.4");
        assertThat(qaItem.get("state").asString()).isEqualTo("MET");
        assertThat(find(a.get("items"), "code", "2.1").get("state").asString()).isEqualTo("MET");
        assertThat(find(a.get("items"), "code", "7.5").get("state").asString()).isEqualTo("MET");
        assertThat(find(a.get("items"), "code", "1.6").get("auto").asBoolean()).isTrue();
        // an open round takes up items it lacks when refreshed
        long aid = a.get("id").asLong();
        db(() -> jdbc.update("delete from standards_assessment_items where assessment_id = ? and code = '5.5'", aid));
        a = s.body(s.call(post("/api/standards/assessments/" + aid + "/refresh"), qa, null).andExpect(status().isOk()));
        assertThat(find(a.get("items"), "code", "5.5")).isNotNull();

        // reminders: the policy's review, the insurance and the overdue audit action
        db(() -> reminders.daily());
        assertThat(db(() -> jdbc.queryForList("select subject from standards_reminders order by subject", String.class)))
                .anyMatch(x -> x.startsWith("DOC:")).anyMatch(x -> x.startsWith("INSURE:")).anyMatch(x -> x.startsWith("QA-ACTION:"));

        // removing a record
        JsonNode left = s.body(s.call(delete("/api/standards/registers/work-plan/" + s.body(s.call(get("/api/standards/registers/work-plan"), qa, null)).get(0)
                .get("id").asLong()), qa, null).andExpect(status().isOk()));
        assertThat(left.size()).isZero();
    }

    @Test
    void theEvidencePackAndTheLastChecks() throws Exception {
        // b135: a document with a copy, then the report and the pack for NACTVET's auditors
        JsonNode docs = s.body(s.call(post("/api/standards/registers/documents"), qa, "{\"kind\":\"HR_POLICY\",\"title\":\"HR policy 2025\",\"approvedOn\":\"2025-03-01\"}")
                .andExpect(status().isOk()));
        long doc = docs.get(0).get("id").asLong();
        var copy = new org.springframework.mock.web.MockMultipartFile("file", "hr:policy?.pdf", "application/pdf", new byte[]{9, 9});
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/standards/registers/documents/" + doc + "/file")
                .file(copy).header("Authorization", "Bearer " + qa).header("X-Tenant", inst.tenant().getCode())).andExpect(status().isOk());
        s.call(put("/api/standards/thresholds"), qa, "{\"practicalMinPct\":75,\"softSkillsMinPct\":20,\"hospitalitySoftSkillsPct\":40,\"digitalLibraryPct\":60,"
                + "\"resultsUploadDays\":30,\"boardMinMeetings\":2,\"boardTermYears\":3,\"boardMaxTerms\":2,\"strategicPlanYears\":5,\"meFrameworkYears\":3,"
                + "\"trainerMaxHours\":0}").andExpect(jsonPath("$.code").value("INVALID_SETTING"));
        JsonNode th = s.body(s.call(put("/api/standards/thresholds"), qa, "{\"practicalMinPct\":75,\"softSkillsMinPct\":20,\"hospitalitySoftSkillsPct\":40,"
                + "\"digitalLibraryPct\":60,\"resultsUploadDays\":30,\"boardMinMeetings\":2,\"boardTermYears\":3,\"boardMaxTerms\":2,\"strategicPlanYears\":5,"
                + "\"meFrameworkYears\":3,\"librarySeats\":40}").andExpect(status().isOk()));
        assertThat(th.get("librarySeats").asInt()).isEqualTo(40);
        assertThat(th.get("trainerMaxHours").asInt()).isEqualTo(40);   // not sent: kept
        assertThat(th.get("mentorMaxPerDay").asInt()).isEqualTo(5);

        JsonNode a = s.body(s.call(post("/api/standards/assessments"), qa, "{}").andExpect(status().isOk()));
        long id = a.get("id").asLong();
        assertThat(find(a.get("items"), "code", "3.10")).isNotNull();
        assertThat(find(a.get("items"), "code", "4.5").get("auto").asBoolean()).isTrue();
        assertThat(find(a.get("items"), "code", "6.4").get("detail").asString()).contains("no help desk category is marked as the gender desk");
        assertThat(find(a.get("items"), "code", "2.4").get("detail").asString()).contains("40 seat(s)");
        assertThat(find(a.get("items"), "code", "3.8").get("state").asString()).isEqualTo("PARTLY");   // HR policy, no scheme of service

        s.call(get("/api/standards/assessments/" + id + "/report.pdf"), hr, null).andExpect(status().isForbidden());
        var pdf = s.call(get("/api/standards/assessments/" + id + "/report.pdf"), qa, null).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(pdf.getContentType()).isEqualTo("application/pdf");
        assertThat(new String(pdf.getContentAsByteArray(), 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF");
        byte[] zip = s.call(get("/api/standards/assessments/" + id + "/evidence.zip"), qa, null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
        java.util.List<String> names = new java.util.ArrayList<>();
        String index = null;
        try (var z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (var e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
                names.add(e.getName());
                if (e.getName().equals("index.csv")) index = new String(z.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        assertThat(names).contains("00 Self-assessment report.pdf", "index.csv", "governance/documents/2025-03-01 HR_POLICY - hr_policy_.pdf");
        assertThat(names).anyMatch(n -> n.startsWith("01 ") && n.endsWith(".xlsx"));
        assertThat(index).contains("Approved document");
        JsonNode load = s.body(s.call(get("/api/standards/workload"), hr, null).andExpect(status().isOk()));
        assertThat(load.isArray()).isTrue();
    }

    @Test
    void appraisalResearchIncomeQaFeeFacilitiesAndInformationOnline() throws Exception {
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        String bursar = s.staffToken("bursar");
        LocalDate today = LocalDate.now();
        int year = today.getYear();
        JsonNode more = s.body(s.call(get("/api/standards/more-evidence"), qa, null).andExpect(status().isOk()));
        assertThat(more.at("/RESEARCH_LINKS/state").asString()).isEqualTo("NOT_MET");
        assertThat(more.at("/OTHER_INCOME/state").asString()).isEqualTo("NOT_MET");
        assertThat(more.at("/SAFETY_ICT/state").asString()).isEqualTo("NOT_MET");
        assertThat(more.at("/QA_FEE_PAID/state").asString()).isEqualTo("NOT_MET");

        // 3.9: appraisals, kept to HR (and the auditor)
        long staff = db(() -> jdbc.queryForObject("""
                insert into staff_members (tenant_id, staff_no, full_name, gender, category, employment) values (cims_current_tenant(), 'AP-1', 'Asha Juma', 'F',
                'ACADEMIC', 'PERMANENT') returning id""", Long.class));
        String appraisal = "{\"staffMemberId\":" + staff + ",\"appraisalYear\":" + year + ",\"status\":\"DONE\",\"rating\":\"VERY_GOOD\"}";
        s.call(post("/api/standards/registers/staff-appraisals"), qa, appraisal).andExpect(status().isForbidden());
        s.call(get("/api/standards/registers/staff-appraisals"), qa, null).andExpect(status().isForbidden());
        JsonNode ap = s.body(s.call(post("/api/standards/registers/staff-appraisals"), hr, appraisal).andExpect(status().isOk()));
        assertThat(ap.get(0).get("staffName").asString()).isEqualTo("Asha Juma");
        assertThat(ap.get(0).get("appraisedOn").asString()).isEqualTo(today.toString());   // done: today unless given
        s.call(post("/api/standards/registers/staff-appraisals"), hr, appraisal).andExpect(jsonPath("$.code").value("REGISTER_CONFLICT"));
        s.call(post("/api/standards/registers/staff-appraisals"), hr, "{\"staffMemberId\":999999,\"appraisalYear\":" + year + "}")
                .andExpect(status().isNotFound());

        // 7.4: research and a link with industry
        s.call(post("/api/standards/registers/research-projects"), hr, "{\"title\":\"X\",\"startedOn\":\"2026-01-01\"}").andExpect(status().isForbidden());
        s.call(post("/api/standards/registers/research-projects"), qa, "{\"title\":\"Solar dryer\",\"startedOn\":\"2026-02-01\",\"endsOn\":\"2025-01-01\"}")
                .andExpect(jsonPath("$.code").value("FIELD_INVALID"));
        JsonNode rp = s.body(s.call(post("/api/standards/registers/research-projects"), qa, "{\"title\":\"Solar fish dryer for Kigoma\",\"kind\":\"INNOVATION\","
                + "\"startedOn\":\"" + today.minusMonths(8) + "\",\"endsOn\":\"" + today.minusDays(1) + "\",\"budget\":\"4,500,000\"}").andExpect(status().isOk()));
        assertThat(rp.get(0).get("budget").decimalValue()).isEqualByComparingTo("4500000");
        assertThat(rp.get(0).get("problems").get(0).asString()).startsWith("Past its end date");
        JsonNode links = s.body(s.call(post("/api/standards/registers/industry-links"), qa, "{\"partner\":\"Tanga Cement\",\"signedOn\":\"" + today.minusYears(1)
                + "\",\"active\":true}").andExpect(status().isOk()));
        assertThat(links.get(0).get("problems").get(0).asString()).isEqualTo("No copy of the MoU attached");

        // 8.2 and 8.3: other income and the QA fee, by the bursar
        s.call(post("/api/standards/registers/other-income"), qa, "{\"receivedOn\":\"" + today + "\",\"description\":\"x\",\"amount\":5}").andExpect(status().isForbidden());
        s.call(post("/api/standards/registers/other-income"), bursar, "{\"receivedOn\":\"" + today + "\",\"description\":\"Short course\",\"amount\":0}")
                .andExpect(jsonPath("$.code").value("FIELD_INVALID"));
        s.call(post("/api/standards/registers/other-income"), bursar, "{\"receivedOn\":\"" + today.minusDays(10) + "\",\"source\":\"SHORT_COURSES\","
                + "\"description\":\"Welding short course\",\"amount\":2500000}").andExpect(status().isOk());
        long ay = db(() -> jdbc.queryForObject("select id from academic_years order by is_current desc, code desc limit 1", Long.class));
        s.call(post("/api/standards/registers/qa-fee-payments"), bursar, "{\"academicYearId\":" + ay + ",\"paidOn\":\"" + today + "\",\"amount\":150000,"
                + "\"reference\":\"991234567890\"}").andExpect(status().isOk());

        // 2.3 and 2.5: a workshop's details and this year's checks
        long venue = db(() -> jdbc.queryForObject("""
                insert into teaching_venues (tenant_id, code, name, kind, capacity) values (cims_current_tenant(), 'WS1', 'Welding workshop', 'WORKSHOP', 20)
                returning id""", Long.class));
        s.call(put("/api/standards/thresholds"), qa, "{\"practicalMinPct\":75,\"softSkillsMinPct\":20,\"hospitalitySoftSkillsPct\":40,\"digitalLibraryPct\":60,"
                + "\"resultsUploadDays\":30,\"boardMinMeetings\":2,\"boardTermYears\":3,\"boardMaxTerms\":2,\"strategicPlanYears\":5,\"meFrameworkYears\":3,"
                + "\"minAreaPerTrainee\":2.5}").andExpect(jsonPath("$.minAreaPerTrainee").value(2.5));
        JsonNode fd = s.body(s.call(post("/api/standards/registers/facility-details"), qa, "{\"venueId\":" + venue + ",\"areaSqm\":40,\"accessible\":true}")
                .andExpect(status().isOk()));
        assertThat(fd.get(0).get("venue").asString()).isEqualTo("WS1 Welding workshop");
        assertThat(fd.get(0).get("problems").get(0).asString()).contains("2.00 m² a trainee for 20 seats: the minimum is 2.5 m²");
        s.call(post("/api/standards/registers/facility-details"), qa, "{\"venueId\":" + venue + "}").andExpect(jsonPath("$.code").value("REGISTER_CONFLICT"));
        s.call(put("/api/standards/registers/facility-details/" + fd.get(0).get("id").asLong()), qa, "{\"areaSqm\":60}").andExpect(status().isOk());
        for (String k : new String[]{"FIRE_SAFETY", "FIRST_AID", "ACCESSIBILITY"}) {
            s.call(post("/api/standards/registers/facility-checks"), qa, "{\"kind\":\"" + k + "\",\"checkedOn\":\"" + today.minusDays(20) + "\"}").andExpect(status().isOk());
        }

        // 6.5: a published prospectus is on the public site; an unpublished handbook is not
        JsonNode docs = s.body(s.call(post("/api/standards/registers/trainee-documents"), qa, "{\"kind\":\"PROSPECTUS\",\"title\":\"Prospectus 2026/2027\","
                + "\"published\":true}").andExpect(status().isOk()));
        assertThat(docs.get(0).get("problems").get(0).asString()).isEqualTo("Published without a file: attach it");
        long prospectus = docs.get(0).get("id").asLong();
        s.call(post("/api/standards/registers/trainee-documents"), qa, "{\"kind\":\"HANDBOOK\",\"title\":\"Handbook\"}").andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/standards/registers/trainee-documents/" + prospectus + "/file")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "prospectus.pdf", "application/pdf", new byte[]{1, 2, 3}))
                .header("Authorization", "Bearer " + qa).header("X-Tenant", inst.tenant().getCode())).andExpect(status().isOk());
        JsonNode pub = s.body(mvc.perform(get("/api/public/trainee-documents").header("X-Tenant", inst.tenant().getCode())).andExpect(status().isOk()));
        assertThat(pub).hasSize(1);
        assertThat(pub.get(0).get("title").asString()).isEqualTo("Prospectus 2026/2027");
        byte[] file = mvc.perform(get("/api/public/trainee-documents/" + prospectus + "/file").header("X-Tenant", inst.tenant().getCode()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(file).containsExactly(1, 2, 3);
        JsonNode online = s.body(s.call(get("/api/standards/online-info"), qa, null).andExpect(status().isOk()));
        assertThat(find(online.get("items"), "key", "PROSPECTUS").get("available").asBoolean()).isTrue();
        assertThat(find(online.get("items"), "key", "HANDBOOK").get("detail").asString()).isEqualTo("Recorded but not published, or without its file");
        assertThat(online.get("target").asInt()).isEqualTo(95);

        more = s.body(s.call(get("/api/standards/more-evidence"), bursar, null).andExpect(status().isOk()));
        assertThat(more.at("/APPRAISAL/state").asString()).isEqualTo("MET");
        assertThat(more.at("/APPRAISAL/detail").asString()).startsWith("1 of 1 active member(s) of staff appraised");
        assertThat(more.at("/RESEARCH_LINKS/state").asString()).isEqualTo("MET");
        assertThat(more.at("/OTHER_INCOME/state").asString()).isEqualTo("MET");
        assertThat(more.at("/OTHER_INCOME/detail").asString()).startsWith("TZS 2,500,000 from 1 kind(s) of source");
        assertThat(more.at("/QA_FEE_PAID/state").asString()).isEqualTo("MET");
        assertThat(more.at("/QA_FEE_PAID/detail").asString()).contains("TZS 150,000 paid");
        assertThat(more.at("/FACILITIES/state").asString()).isEqualTo("MET");
        assertThat(more.at("/SAFETY_ICT/state").asString()).isEqualTo("PARTLY");
        assertThat(more.at("/SAFETY_ICT/detail").asString()).contains("ICT and internet for trainees: no check in the last 12 months", "1 teaching venue(s) accessible");
        assertThat(more.at("/ONLINE_INFO/detail").asString()).contains("missing:").doesNotContain("Prospectus,");

        // the self-assessment takes them up as measured items
        JsonNode a = s.body(s.call(post("/api/standards/assessments"), qa, "{}").andExpect(status().isOk()));
        for (String code : new String[]{"2.3", "2.5", "3.9", "6.5", "7.4", "8.2", "8.3"}) {
            assertThat(find(a.get("items"), "code", code).get("auto").asBoolean()).as(code).isTrue();
        }
        assertThat(find(a.get("items"), "code", "3.9").get("state").asString()).isEqualTo("MET");
        assertThat(find(a.get("items"), "code", "8.3").get("state").asString()).isEqualTo("MET");
    }
}
