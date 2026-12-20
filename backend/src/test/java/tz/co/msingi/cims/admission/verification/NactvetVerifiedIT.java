package tz.co.msingi.cims.admission.verification;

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
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.FeedbackRow;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetGateway;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Year;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b103: the college pulls its own applicants' verification results and SVIDs from NACTVET, for several years and intakes. */
@IntegrationTest
class NactvetVerifiedIT {

    static final String PROGRAMME = "51bb3a30123b806417c5b9407be9c33ceb2c2e4b";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired NactvetGateway gateway;
    @Autowired NactvetVerifiedService service;
    @Autowired NactvetVerifiedSweep sweep;
    @Autowired NactvetEnrolmentClient enrolmentClient;
    @Autowired NactvetStudentClient studentClient;

    String tenant, office, lecturer, me;
    TestData.Institution inst;
    AdmissionScenario s;
    SimulatedNactvetGateway nactvet;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "V" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "office", Role.ADMISSIONS_OFFICER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        office = s.staffToken("office");
        lecturer = s.staffToken("lecturer");
        nactvet = AopTestUtils.getTargetObject(gateway);
        nactvet.clearFeedback();
        me = "00aa16811883cf57051ff4a42f0f4af4bb97" + tenant.substring(1, 5).toLowerCase();
    }

    @AfterEach
    void tearDown() {
        nactvet.clearFeedback();
        service.pageSize(500);
        service.byInstitution(true);
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private static FeedbackRow row(String userId, String svid, String first, String surname, String status, String eligibility, String institution) {
        return new FeedbackRow(userId, svid, first, null, surname, "F", LocalDate.of(2006, 1, 1), null, PROGRAMME, institution, status, eligibility,
                "No", null, null, null);
    }

    private JsonNode settled() throws Exception {
        for (int i = 0; i < 200; i++) {
            JsonNode pulls = s.body(s.call(get("/api/admission/nactvet-verified/pulls"), office, null).andExpect(status().isOk()));
            boolean busy = false;
            for (JsonNode p : pulls) busy |= p.get("status").asString().matches("QUEUED|RUNNING");
            if (!busy) return pulls;
            Thread.sleep(100);
        }
        throw new AssertionError("The pulls did not finish");
    }

    private Map<String, JsonNode> summaries() throws Exception {
        Map<String, JsonNode> out = new HashMap<>();
        for (JsonNode x : s.body(s.call(get("/api/admission/nactvet-verified/summary"), office, null))) {
            out.put(x.get("academicYear").asString() + " " + x.get("intake").asString(), x);
        }
        return out;
    }

    @Test
    void theCollegePullsItsOwnVerifiedApplicantsWithTheirSvidsForSeveralYearsAndIntakes() throws Exception {
        String y = String.valueOf(Year.now().getValue());
        String before = String.valueOf(Year.now().getValue() - 1);
        AdmissionScenario.Applicant a = s.apply("S0101/0001");
        db(() -> jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", PROGRAMME, inst.programmeId()));
        service.pageSize(2);
        service.byInstitution(false);   // the whole country's pages, as NOAS asks (b137 asks for the college's own by default)

        JsonNode options = s.body(s.call(get("/api/admission/nactvet-verified/options"), office, null));
        assertThat(options.get("years")).hasSize(6);
        assertThat(options.get("years").get(0).asString()).isEqualTo(y);
        assertThat(options.get("linked").asBoolean()).isFalse();
        String both = "{\"years\":[\"" + y + "\",\"" + before + "\"],\"intakes\":[\"SEPT\",\"MARCH\"]}";
        s.call(post("/api/admission/nactvet-verified/pulls"), lecturer, both).andExpect(status().isForbidden());
        s.call(post("/api/admission/nactvet-verified/pulls"), office, both).andExpect(jsonPath("$.code").value("NOT_LINKED_TO_NACTVET"));
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"2015\"],\"intakes\":[\"SEPT\"]}")
                .andExpect(jsonPath("$.code").value("YEAR_INVALID"));
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"" + y + "\"],\"intakes\":[]}")
                .andExpect(jsonPath("$.code").value("NOTHING_CHOSEN"));

        // NACTVET's national list: this college's rows and another college's
        nactvet.giveFeedback(y, "SEPT", row("S0101/0001/2025", "SVID-0001", "Asha", "Mwinyi", "Approved", "Eligible", me));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0002/2025", null, "Baraka", "Said", "Queried", null, me));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0003/2025", "SVID-0003", "Chausiku", "Ali", "Approved", "Not Eligible", me));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0004/2025", null, "Dotto", "Juma", "Not Approved", "Eligible", me));   // not taken as approved
        nactvet.giveFeedback(y, "SEPT", row("S0202/0005/2025", "SVID-9", "Other", "College", "Approved", "Eligible", "ANOTHER"));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0001/2025", "SVID-X", "Asha", "Mwinyi", "Approved", "Eligible", "ANOTHER"));  // our applicant, elsewhere
        nactvet.giveFeedback(y, "SEPT", row("S0101/0006/2025", null, "Eliya", "Peter", "", null, me));
        // the year before answers to SEPTEMBER only
        nactvet.giveFeedback(before, "SEPTEMBER", row("S0101/0007/2024", "SVID-0007", "Fatma", "Hassan", "Approved", "Eligible", me));

        JsonNode started = s.body(s.call(post("/api/admission/nactvet-verified/pulls"), office, both).andExpect(status().isOk()));
        assertThat(started).hasSize(4);
        JsonNode pulls = settled();
        for (JsonNode p : pulls) assertThat(p.get("status").asString()).as(p.toString()).isEqualTo("DONE");

        Map<String, JsonNode> sum = summaries();
        JsonNode now = sum.get(y + " SEPT");
        assertThat(now.get("total").asLong()).isEqualTo(5);           // the other college's row is not kept
        assertThat(now.get("verified").asLong()).isEqualTo(1);
        assertThat(now.get("queried").asLong()).isEqualTo(1);
        assertThat(now.get("rejected").asLong()).isEqualTo(2);        // approved but not eligible, and "Not Approved"
        assertThat(now.get("pending").asLong()).isEqualTo(1);
        assertThat(now.get("matched").asLong()).isEqualTo(1);
        assertThat(now.get("missing").asLong()).isEqualTo(1);
        assertThat(sum.get(before + " SEPT").get("verified").asLong()).isEqualTo(1);
        assertThat(sum).doesNotContainKey(y + " MARCH");

        JsonNode pullNow = null;
        for (JsonNode p : pulls) if (p.get("academicYear").asString().equals(y) && p.get("intake").asString().equals("SEPT")) pullNow = p;
        assertThat(pullNow.get("totalPages").asInt()).isEqualTo(4);
        assertThat(pullNow.get("read").asInt()).isEqualTo(7);
        assertThat(pullNow.get("institutionsSeen").asString()).contains("ANOTHER");
        assertThat(pullNow.get("ours").asInt()).isEqualTo(5);
        assertThat(pullNow.get("created").asInt()).isEqualTo(5);
        assertThat(pullNow.get("matched").asInt()).isEqualTo(1);

        // the verified and eligible ones not registered at NACTVET, with their SVIDs and CIMS application
        JsonNode missing = s.body(s.call(get("/api/admission/nactvet-verified?outcome=MISSING&year=" + y), office, null));
        assertThat(missing.get("totalElements").asLong()).isEqualTo(1);
        JsonNode m = missing.get("content").get(0);
        assertThat(m.get("verificationId").asString()).isEqualTo("SVID-0001");
        assertThat(m.get("applicantId").isNull()).isFalse();
        assertThat(m.get("applicationRef").asString()).isNotBlank();
        assertThat(m.get("programme").asString()).isNotBlank();
        assertThat(s.body(s.call(get("/api/admission/nactvet-verified?q=svid-0003"), office, null)).get("totalElements").asLong()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/admission/nactvet-verified?q=S0101.0002"), office, null)).get("totalElements").asLong()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/admission/nactvet-verified?match=UNMATCHED&year=" + y), office, null)).get("totalElements").asLong()).isEqualTo(4);
        s.call(get("/api/admission/nactvet-verified?outcome=SOMETHING"), office, null).andExpect(jsonPath("$.code").value("OUTCOME_INVALID"));
        String csv = s.text(s.call(get("/api/admission/nactvet-verified/export.csv?year=" + y), office, null).andExpect(status().isOk()));
        assertThat(csv).contains("SVID-0001", "SVID-0003").doesNotContain("SVID-9");

        // pulling again: NACTVET decided the queried one; what did not change is only touched
        nactvet.clearFeedback();
        nactvet.giveFeedback(y, "SEPT", row("S0101/0001/2025", "SVID-0001", "Asha", "Mwinyi", "Approved", "Eligible", me));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0002/2025", "SVID-0002", "Baraka", "Said", "Approved", "Eligible", me));
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"" + y + "\"],\"intakes\":[\"SEPT\"]}").andExpect(status().isOk());
        JsonNode again = settled().get(0);
        assertThat(again.get("status").asString()).isEqualTo("DONE");
        assertThat(again.get("created").asInt()).isZero();
        assertThat(again.get("changed").asInt()).isEqualTo(1);
        assertThat(summaries().get(y + " SEPT").get("verified").asLong()).isEqualTo(2);

        // a pull that died part way resumes from the page it stopped at
        long failed = again.get("id").asLong();
        db(() -> jdbc.update("update nactvet_verified_pulls set status = 'FAILED', next_page = 2, message = 'NACTVET did not answer' where id = ?", failed));
        s.call(post("/api/admission/nactvet-verified/pulls/" + failed + "/resume"), office, null).andExpect(status().isOk());
        JsonNode resumed = settled().get(0);
        assertThat(resumed.get("id").asLong()).isEqualTo(failed);
        assertThat(resumed.get("status").asString()).isEqualTo("DONE");
        s.call(post("/api/admission/nactvet-verified/pulls/" + failed + "/resume"), office, null).andExpect(jsonPath("$.code").value("PULL_NOT_RESUMABLE"));

        // a pull whose heartbeat stopped long ago died with the server and can be resumed
        db(() -> jdbc.update("update nactvet_verified_pulls set status = 'RUNNING', heartbeat_at = now() - interval '1 hour' where id = ?", failed));
        JsonNode stale = settled().get(0);
        assertThat(stale.get("status").asString()).isEqualTo("FAILED");
        assertThat(stale.get("message").asString()).contains("Resume");

        // b105: a job whose worker stopped carries on by itself, from where it stopped
        db(() -> jdbc.update("update nactvet_verified_pulls set status = 'RUNNING', next_page = 2, heartbeat_at = now() - interval '11 minutes' where id = ?", failed));
        sweep.runNow();
        JsonNode carried = settled().get(0);
        assertThat(carried.get("status").asString()).as(carried.toString()).isEqualTo("DONE");

        // b105: NACTVET's results have no SVID field: the user_id is the id it verified the applicant under
        JsonNode noSvid = s.body(s.call(get("/api/admission/nactvet-verified?q=S0101/0006"), office, null)).get("content").get(0);
        assertThat(noSvid.get("verificationId").asString()).isEqualTo("S0101/0006/2025");

        // another college sees none of it
        String other = "W" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst2 = data.institution(other, BigDecimal.ZERO);
        data.staff(inst2.tenant(), "office", Role.ADMISSIONS_OFFICER);
        AdmissionScenario s2 = new AdmissionScenario(mvc, json, other, inst2);
        JsonNode theirs = s2.body(s2.call(get("/api/admission/nactvet-verified"), s2.staffToken("office"), null));
        assertThat(theirs.get("totalElements").asLong()).isZero();
        assertThat(m.get("applicantId").asLong()).isPositive();
        assertThat(a.applicationId()).isEqualTo(m.get("applicationId").asLong());
    }

    @Test
    void theCollegesNactvetListsAreRefreshedEveryNightUnlessSwitchedOff() throws Exception {
        // b274: not linked to NACTVET: nothing to refresh
        assertThat(TenantContext.callAs(inst.info(), service::nightly)).isZero();
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        assertThat(s.body(s.call(get("/api/admission/nactvet-verified/options"), office, null)).get("nightly").asBoolean()).isTrue();
        // b436 (N-10): linked, with a published window, but no batch sent to NACTVET and no feedback yet: NACTVET would answer 400,
        // so the window is left out
        assertThat(TenantContext.callAs(inst.info(), service::nightly)).isZero();
        db(() -> jdbc.update("insert into nactvet_submissions (tenant_id, window_id, batch_no, channel, status, submitted_at, submitted_by, submitted_by_name)"
                + " values (?, ?, 1, 'FILE', 'SUBMITTED', now(), 1, 'Admissions office')", inst.tenant().getId(), inst.windowId()));
        // with a batch sent: its year and intake are pulled, by CIMS, with nothing recorded or sent
        int queued = TenantContext.callAs(inst.info(), service::nightly);
        assertThat(queued).isPositive();
        JsonNode pulls = settled();
        assertThat(pulls.get(0).get("requestedByName").asString()).isEqualTo("CIMS (every night)");
        assertThat(pulls.get(0).get("kind").asString()).isEqualTo("FEEDBACK");
        // switched off by the office
        s.call(put("/api/admission/nactvet-verified/nightly"), lecturer, "{\"on\":false}").andExpect(status().isForbidden());
        JsonNode off = s.body(s.call(put("/api/admission/nactvet-verified/nightly"), office, "{\"on\":false}").andExpect(status().isOk()));
        assertThat(off.get("nightly").asBoolean()).isFalse();
        assertThat(TenantContext.callAs(inst.info(), service::nightly)).isZero();
        s.call(put("/api/admission/nactvet-verified/nightly"), office, "{\"on\":true}").andExpect(status().isOk());
    }

    @Test
    void thePullAsksNactvetForTheCollegesOwnApplicantsByInstitutionId() throws Exception {
        // b137: institution_id in the request; the pull keeps it so a resumed pull reads the same pages
        String y = String.valueOf(Year.now().getValue());
        s.apply("S0101/0001");
        db(() -> jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", PROGRAMME, inst.programmeId()));
        service.pageSize(2);
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        nactvet.giveFeedback(y, "SEPT", row("S0101/0001/2025", "SVID-0001", "Asha", "Mwinyi", "Approved", "Eligible", me));
        for (int i = 0; i < 5; i++) nactvet.giveFeedback(y, "SEPT", row("S0202/000" + i + "/2025", "SVID-9" + i, "Other", "College", "Approved", "Eligible", "ANOTHER"));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0002/2025", null, "Baraka", "Said", "Queried", null, me));
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"" + y + "\"],\"intakes\":[\"SEPT\"]}").andExpect(status().isOk());
        JsonNode p = settled().get(0);
        assertThat(p.get("status").asString()).isEqualTo("DONE");
        assertThat(p.get("read").asInt()).isEqualTo(2);         // only this college's rows came back
        assertThat(p.get("totalPages").asInt()).isEqualTo(1);
        assertThat(p.get("ours").asInt()).isEqualTo(2);
        assertThat(db(() -> jdbc.queryForObject("select institution_id from nactvet_verified_pulls where id = ?", String.class, p.get("id").asLong())))
                .isEqualTo(me);

        // nothing at NACTVET under the college's id (an id NACTVET files differently): the country's pages instead, as before
        String before = String.valueOf(Year.now().getValue() - 1);
        nactvet.giveFeedback(before, "SEPT", row("S0101/0003/2024", "SVID-0003", "Chausiku", "Ali", "Approved", "Eligible", tenant));   // filed under the college code
        nactvet.giveFeedback(before, "SEPT", row("S0202/0009/2024", "SVID-99", "Other", "College", "Approved", "Eligible", "ANOTHER"));
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"" + before + "\"],\"intakes\":[\"SEPT\"]}").andExpect(status().isOk());
        JsonNode q = null;
        for (JsonNode x : settled()) if (x.get("academicYear").asString().equals(before)) q = x;
        assertThat(q.get("status").asString()).isEqualTo("DONE");
        assertThat(q.get("read").asInt()).isEqualTo(2);
        long qid = q.get("id").asLong();
        assertThat(db(() -> jdbc.queryForObject("select institution_id from nactvet_verified_pulls where id = ?", String.class, qid))).isNull();
    }

    @Test
    void applicantsNactvetRegisteredBecomeCimsStudentsThroughADataImportSignedOffBySomeoneElse() throws Exception {
        String y = String.valueOf(Year.now().getValue() - 1);
        db(() -> jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", PROGRAMME, inst.programmeId()));
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        SimulatedNactvetEnrolmentClient enrolled = AopTestUtils.getTargetObject(enrolmentClient);
        enrolled.clear();
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        String registrar = s.staffToken("registrar"), admin = s.staffToken("admin");
        String other = "ffffeeee0000111122223333444455556666aaaa";
        nactvet.giveFeedback(y, "SEPT", row("S0101/0002/2021", "SVID-0002", "Baraka", "Said", "Approved", "Eligible", me));
        nactvet.giveFeedback(y, "SEPT", row("S0101/0008/2021", "SVID-0008", "Neema", "Laizer", "Approved", "Eligible", me));
        nactvet.giveFeedback(y, "SEPT", new FeedbackRow("S0101/0009/2021", "SVID-0009", "Zuberi", null, "Kweka", "M", LocalDate.of(2005, 5, 5), null, other,
                me, "Approved", "Eligible", "No", null, null, null));
        String year = y + "/" + (Integer.parseInt(y) + 1);
        enrolled.give(year, "SEPT", new NactvetEnrolmentClient.Enrolled("NS0387/0002/" + y, "S0101/0002/2021", "BARAKA", null, "SAID", "F",
                LocalDate.of(2006, 1, 1), PROGRAMME, "Basic Technician Certificate", "NTA4", me, "Enrolled"));
        enrolled.give(year, "SEPT", new NactvetEnrolmentClient.Enrolled("NS0387/0008/" + y, "S0101/0008/2021", "NEEMA", null, "LAIZER", "F",
                LocalDate.of(2006, 1, 1), PROGRAMME, "Basic Technician Certificate", "NTA4", me, "Enrolled"));
        enrolled.give(year, "SEPT", new NactvetEnrolmentClient.Enrolled("NS0387/0009/" + y, "S0101/0009/2021", "ZUBERI", null, "KWEKA", "M",
                LocalDate.of(2005, 5, 5), other, "Some other programme", "NTA4", me, "Enrolled"));
        String sept = "{\"year\":\"" + y + "\",\"intake\":\"SEPT\"}";
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"" + y + "\"],\"intakes\":[\"SEPT\"]}").andExpect(status().isOk());
        settled();
        s.call(post("/api/admission/nactvet-verified/checks"), office, sept).andExpect(status().isOk());
        settled();
        assertThat(summaries().get(y + " SEPT").get("registered").asLong()).isEqualTo(3);

        // making students is the registry's
        String preview = "/api/admission/nactvet-verified/students?year=" + y + "&intake=SEPT";
        s.call(get(preview), office, null).andExpect(status().isForbidden());
        JsonNode p = s.body(s.call(get(preview), registrar, null).andExpect(status().isOk()));
        assertThat(p.get("toMake").asInt()).isEqualTo(2);
        assertThat(p.get("active").asInt() + p.get("completed").asInt()).isEqualTo(2);
        assertThat(p.get("left").toString()).contains("1 student of NACTVET programme " + other + ": the programme is not in CIMS");
        JsonNode b = s.body(s.call(post("/api/admission/nactvet-verified/students"), registrar, sept).andExpect(status().isOk()));
        assertThat(b.get("rows").asInt()).isEqualTo(2);
        assertThat(b.get("errorRows").asInt()).isZero();
        assertThat(s.body(s.call(get(preview), registrar, null)).get("waitingBatchNo").asString()).isEqualTo(b.get("batchNo").asString());
        s.call(post("/api/admission/nactvet-verified/students"), registrar, sept).andExpect(jsonPath("$.code").value("ALREADY_BROUGHT"));
        assertThat(db(() -> jdbc.queryForObject("select count(*) from students where nactvet_reg_no like 'NS0387/%'", Integer.class))).isZero();

        // signed off by someone else: students with NACTVET's number, confirmed, and linked to NACTVET's rows
        s.call(post("/api/imports/batches/" + b.get("batchId").asLong() + "/apply"), registrar, null).andExpect(jsonPath("$.code").value("SIGN_OFF_OWN"));
        s.call(post("/api/imports/batches/" + b.get("batchId").asLong() + "/apply"), admin, null).andExpect(status().isOk());
        Map<String, Object> neema = db(() -> jdbc.queryForMap("""
                select s.registration_no, s.nactvet_reg_no, s.nactvet_reg_no_confirmed_at, s.sex, s.date_of_birth, s.status, a.necta_index_number
                from students s left join applicants a on a.id = s.applicant_id where s.nactvet_reg_no = ?""", "NS0387/0008/" + y));
        // b222: the college number in the CIMS format; NACTVET's number is the NACTVET number
        assertThat((String) neema.get("registration_no")).isNotEqualTo("NS0387/0008/" + y).matches(".+/NTA\\d/\\d{2}/\\d{4}");
        assertThat(neema.get("nactvet_reg_no")).isEqualTo("NS0387/0008/" + y);
        assertThat(neema.get("nactvet_reg_no_confirmed_at")).isNotNull();
        assertThat(neema.get("sex")).isEqualTo("F");
        assertThat(neema.get("necta_index_number")).isNull();     // NACTVET gives no phone, and an applicant record needs one
        assertThat(db(() -> jdbc.queryForObject("select phone from students where nactvet_reg_no = ?", String.class, "NS0387/0002/" + y))).isNull();
        JsonNode sum = summaries().get(y + " SEPT");
        assertThat(sum.get("students").asLong()).isEqualTo(2);
        assertThat(s.body(s.call(get(preview), registrar, null)).get("toMake").asInt()).isZero();
        s.call(post("/api/admission/nactvet-verified/students"), registrar, sept).andExpect(jsonPath("$.code").value("NOTHING_TO_BRING"));
        // NACTVET's confirmed number can no longer be changed
        long id = db(() -> jdbc.queryForObject("select id from students where nactvet_reg_no = ?", Long.class, "NS0387/0008/" + y));
        s.call(put("/api/registry/students/" + id + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"NS0387/9999/" + y + "\"}")
                .andExpect(jsonPath("$.code").value("NACTVET_NUMBER_CONFIRMED"));
    }

    @Test
    void approvedApplicantsNactvetHasNotRegisteredAreRegisteredBySvidOnceTheirParticularsAreComplete() throws Exception {
        String y = String.valueOf(Year.now().getValue());
        AdmissionScenario.Applicant a = s.apply("S0101/0001");
        // the applicant gave no email or next of kin's details (the scenario fills them since b151)
        db(() -> jdbc.update("update applicants set email = null, next_of_kin_email = null, next_of_kin_relation = null, next_of_kin_address = null, "
                + "next_of_kin_region = null where id = (select applicant_id from applications where id = ?)", a.applicationId()));
        db(() -> jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", PROGRAMME, inst.programmeId()));
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                me, me, tenant, inst.tenant().getId());
        SimulatedNactvetEnrolmentClient enrolled = AopTestUtils.getTargetObject(enrolmentClient);
        SimulatedNactvetStudentClient students = AopTestUtils.getTargetObject(studentClient);
        enrolled.clear();
        students.clear();
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        String admin = s.staffToken("admin");

        nactvet.giveFeedback(y, "SEPT", row("S0101/0001/2025", "SVID-0001", "Asha", "Mwinyi", "Approved", "Eligible", me));     // our applicant
        nactvet.giveFeedback(y, "SEPT", row("S0101/0002/2025", "SVID-0002", "Baraka", "Said", "Approved", "Eligible", me));      // registered already
        nactvet.giveFeedback(y, "SEPT", row("S0101/0003/2025", "SVID-0003", "Chausiku", "Ali", "Approved", "Not Eligible", me)); // not eligible
        String sept = "{\"year\":\"" + y + "\",\"intake\":\"SEPT\"}";
        s.call(post("/api/admission/nactvet-verified/pulls"), office, "{\"years\":[\"" + y + "\"],\"intakes\":[\"SEPT\"]}").andExpect(status().isOk());
        settled();

        // registering waits for a check at NACTVET: the registration number comes only from NACTVET
        s.call(post("/api/admission/nactvet-verified/registrations"), office, sept).andExpect(jsonPath("$.code").value("CHECK_AT_NACTVET_FIRST"));
        enrolled.give(y + "/" + (Integer.parseInt(y) + 1), "SEPT", new NactvetEnrolmentClient.Enrolled("NS0387/0002/" + y, "S0101/0002/2025", "BARAKA", null,
                "SAID", "M", LocalDate.of(2006, 1, 1), PROGRAMME, "Basic Technician Certificate", "NTA4", me, "Enrolled",
                (Integer.parseInt(y) + 1) + "/" + (Integer.parseInt(y) + 2)));   // b286: NACTVET registered him under the next year
        // b287: Baraka did not apply through CIMS but is a CIMS student already (brought in from the old system), with no NACTVET number yet
        long baraka = db(() -> jdbc.queryForObject("""
                insert into students (tenant_id, registration_no, first_name, surname, sex, date_of_birth, nationality, programme_id, entry_academic_year_id,
                  intake_id, year_of_study, status, admitted_at, admitted_by_name)
                values (cims_current_tenant(), 'OLD/25/0002', 'Baraka', 'Said', 'M', '2006-01-01', 'Tanzanian', ?, (select min(id) from academic_years),
                  (select min(id) from intakes), 1, 'ACTIVE', now(), 'test') returning id""", Long.class, inst.programmeId()));
        s.call(post("/api/admission/nactvet-verified/checks"), office, sept).andExpect(status().isOk());
        JsonNode check = settled().get(0);
        assertThat(check.get("kind").asString()).isEqualTo("ENROLMENT");
        assertThat(check.get("status").asString()).as(check.toString()).isEqualTo("DONE");
        assertThat(check.get("changed").asInt()).isEqualTo(1);
        JsonNode sum = summaries().get(y + " SEPT");
        assertThat(sum.get("verified").asLong()).isEqualTo(2);
        assertThat(sum.get("registered").asLong()).isEqualTo(1);
        assertThat(sum.get("missing").asLong()).isEqualTo(1);
        // b287: linked to the CIMS student, who now carries NACTVET's number
        JsonNode linked = s.body(s.call(get("/api/admission/nactvet-verified?outcome=REGISTERED&year=" + y), office, null)).get("content").get(0);
        assertThat(linked.get("studentId").asLong()).isEqualTo(baraka);
        assertThat(linked.get("registrationNo").asString()).isEqualTo("OLD/25/0002");
        assertThat(db(() -> jdbc.queryForObject("select nactvet_reg_no from students where id = ?", String.class, baraka))).isEqualTo("NS0387/0002/" + y);
        // b286: registered, but under another academic year than the list's: shown so, and found with its own filter
        JsonNode other = s.body(s.call(get("/api/admission/nactvet-verified?registration=OTHER_YEAR&year=" + y), office, null).andExpect(status().isOk()));
        assertThat(other.get("totalElements").asLong()).isEqualTo(1);
        assertThat(other.get("content").get(0).get("nactvetRegYear").asString()).isEqualTo((Integer.parseInt(y) + 1) + "/" + (Integer.parseInt(y) + 2));
        assertThat(other.get("content").get(0).get("registeredOtherYear").asBoolean()).isTrue();

        // the applicant's particulars lack what NACTVET needs: nothing is ready, so nothing is sent
        JsonNode waiting = s.body(s.call(get("/api/admission/nactvet-verified?outcome=MISSING&year=" + y), office, null)).get("content").get(0);
        long asha = waiting.get("id").asLong();
        assertThat(waiting.get("verificationId").asString()).isEqualTo("SVID-0001");
        assertThat(waiting.get("missing").toString()).contains("Email", "Next of kin");
        s.call(post("/api/admission/nactvet-verified/registrations"), office, sept).andExpect(jsonPath("$.code").value("NOTHING_TO_REGISTER"));

        // the applicant sees what is missing in their portal and completes part of it; the office completes the rest
        JsonNode mine = s.body(s.call(get("/api/applicant/nactvet-details"), a.token(), null).andExpect(status().isOk()));
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("verificationId").asString()).isEqualTo("SVID-0001");
        s.call(put("/api/applicant/nactvet-details/" + asha), a.token(), "{\"email\":\"not-an-email\"}").andExpect(jsonPath("$.code").value("EMAIL_INVALID"));
        s.call(put("/api/applicant/nactvet-details/" + asha), a.token(), "{\"email\":\"asha@example.com\",\"nextOfKinPhone\":\"+255 713 000 111\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.particulars.email").value("asha@example.com"))
                .andExpect(jsonPath("$.particulars.nextOfKinPhone").value("0713000111"));
        s.call(put("/api/admission/nactvet-verified/" + asha + "/biodata"), lecturer, "{}").andExpect(status().isForbidden());
        JsonNode bio = s.body(s.call(put("/api/admission/nactvet-verified/" + asha + "/biodata"), office,
                "{\"nextOfKinName\":\"Juma Mwinyi\",\"nextOfKinRelationship\":\"Father\",\"nextOfKinRegion\":\"Dodoma\",\"impairment\":\"none\"}"));
        assertThat(bio.get("missing")).as(bio.toString()).isEmpty();
        assertThat(bio.get("givenBy").asString()).isEqualTo("OFFICE");

        // registering needs the college's user account at NACTVET
        s.call(post("/api/admission/nactvet-verified/registrations"), office, sept).andExpect(status().isOk());
        JsonNode noAccount = settled().get(0);
        assertThat(noAccount.get("status").asString()).isEqualTo("FAILED");
        assertThat(noAccount.get("message").asString()).contains("user account");
        s.call(put("/api/nactvet-students/user-account"), admin, "{\"userAccount\":\"college.upload\"}").andExpect(status().isOk());
        // b249: NACTVET failing the particulars as a service (here an HTTP 500): the job stops and says why, in plain words
        students.answerNext(new NactvetStudentClient.Answer(0, "NACTVET refused the biodata update (HTTP 500: A PHP Error was encountered)"));
        s.call(post("/api/admission/nactvet-verified/registrations"), office, sept).andExpect(status().isOk());
        JsonNode halted = null;
        for (JsonNode p : settled()) if (p.get("kind").asString().equals("REGISTER") && p.get("status").asString().equals("DONE")) { halted = p; break; }
        assertThat(halted.get("message").asString()).startsWith("Stopped after the first 1").contains("HTTP 500: A PHP Error was encountered");
        // b255: Try with NACTVET sends one applicant the way NACTVET's own working request does; NACTVET's answer is shown
        s.call(post("/api/admission/nactvet-verified/" + asha + "/try-biodata"), lecturer, null).andExpect(status().isForbidden());
        students.crashOn.add(NactvetStudentClient.BiodataFormat.ARRAY_WRAPPED);
        JsonNode trial = s.body(s.call(post("/api/admission/nactvet-verified/" + asha + "/try-biodata"), office, null).andExpect(status().isOk()));
        assertThat(trial.get("attempts")).hasSize(1);
        assertThat(trial.get("attempts").get(0).get("intake").asString()).isEqualTo("SEPT");
        assertThat(trial.get("attempts").get(0).get("crashed").asBoolean()).isTrue();
        assertThat(trial.get("chosen") == null || trial.get("chosen").isNull()).isTrue();
        assertThat(trial.get("outcome").asString()).contains("Error (#2)");
        students.crashOn.clear();
        students.crashOnIntake.clear();
        students.crashOnOriginal = false;
        int before = students.received.size();
        // a check after the last registration attempt is no longer needed for a failed one: the check stays fresh
        s.call(post("/api/admission/nactvet-verified/registrations"), office, sept).andExpect(status().isOk());
        JsonNode reg = null;
        for (JsonNode p : settled()) if (p.get("kind").asString().equals("REGISTER") && p.get("status").asString().equals("DONE") && p.get("ours").asInt() > 0) { reg = p; break; }
        assertThat(reg).isNotNull();
        assertThat(reg.get("ours").asInt()).isEqualTo(1);
        assertThat(reg.get("archiveKey").asString()).startsWith("tenant/" + tenant + "/nactvet/registration/" + y + "-SEPT/");
        assertThat(students.received.toString()).contains("SVID-0001", "college.upload", "asha@example.com", "0713000111").doesNotContain("SVID-0003");
        assertThat(students.received.subList(before, students.received.size()).toString()).contains("format=ARRAY_WRAPPED", "intake=SEPT", "uploadUser=college.upload");
        // b252: NACTVET's student services get the programme id in full and the academic year
        assertThat(students.received.subList(before, students.received.size()).toString()).contains("programmeId=" + PROGRAMME, "applicationYear=" + y + ",");   // b255: the year as listed
        assertThat(students.received.subList(before, students.received.size()).toString()).contains("year=" + y + "]").doesNotContain(y + "/");   // b257: registration too
        // b258: one applicant per registration request, and the registration number in NACTVET's answer is that applicant's
        assertThat(students.received.subList(before, students.received.size()).stream().filter(m -> m instanceof Map<?, ?> mm && mm.containsKey("register"))
                .allMatch(m -> ((java.util.List<?>) ((Map<?, ?>) m).get("register")).size() == 1)).isTrue();
        assertThat(NactvetVerifiedJobs.registrationNumber(new NactvetStudentClient.Answer(200, "Successfully enrolled-registration_number-ns2083/0067/2025")))
                .isEqualTo("NS2083/0067/2025");
        assertThat(NactvetVerifiedJobs.registrationNumber(new NactvetStudentClient.Answer(200, "Alreday registered in your institution"))).isNull();
        Integer archived = jdbc.queryForObject("select count(*) from stored_objects where object_key like ?", Integer.class, reg.get("archiveKey").asString() + "/%");
        assertThat(archived).isEqualTo(1);
        JsonNode sent = s.body(s.call(get("/api/admission/nactvet-verified?registration=SENT&year=" + y), office, null));
        assertThat(sent.get("totalElements").asLong()).isEqualTo(1);
        // the registered one was never sent again
        assertThat(students.received.toString()).doesNotContain("SVID-0002");
        // a check at NACTVET followed the registration by itself; nothing is left to send, and Asha is not sent twice
        JsonNode followUp = settled().get(0);
        assertThat(followUp.get("kind").asString()).isEqualTo("ENROLMENT");
        assertThat(followUp.get("status").asString()).isEqualTo("DONE");
        s.call(post("/api/admission/nactvet-verified/registrations"), office, sept).andExpect(jsonPath("$.code").value("NOTHING_TO_REGISTER"));
        // NACTVET registers Asha meanwhile, and the next check picks her number up
        enrolled.give(y + "/" + (Integer.parseInt(y) + 1), "SEPT", new NactvetEnrolmentClient.Enrolled("NS0387/0001/" + y, "S0101/0001", "ASHA", null,
                "MWINYI", "F", LocalDate.of(2006, 1, 1), PROGRAMME, "Basic Technician Certificate", "NTA4", me, "Enrolled"));
        s.call(post("/api/admission/nactvet-verified/checks"), office, sept).andExpect(status().isOk());
        settled();
        sum = summaries().get(y + " SEPT");
        assertThat(sum.get("registered").asLong()).isEqualTo(2);
        assertThat(sum.get("missing").asLong()).isZero();
        assertThat(s.body(s.call(get("/api/applicant/nactvet-details"), a.token(), null))).isEmpty();
        s.call(put("/api/admission/nactvet-verified/" + asha + "/biodata"), office, "{\"email\":\"x@example.com\"}")
                .andExpect(jsonPath("$.code").value("NOT_WAITING"));
        enrolled.clear();
        students.clear();
    }
}
