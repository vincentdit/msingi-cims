package tz.co.msingi.cims.integration;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.finance.web.GepgCallbackController;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.SimulatedNactvetStudentClient;
import tz.co.msingi.cims.registry.nactvet.NactvetStudentService;
import tz.co.msingi.cims.integration.tamisemi.SimulatedTamisemiClient;
import tz.co.msingi.cims.integration.tamisemi.TamisemiClient;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The government exchanges against CIMS's simulators (FR-INT-05/06/07/08, FR-REG-07): HESLB registration data, beneficiaries
 * and disbursements; NIN encrypted and checked with NIDA; NACTVET student registration; TAMISEMI selections into a checked
 * import; MUSE fee postings.
 */
@IntegrationTest
class GovernmentExchangesIT {

    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingTime":"08:00","reportingVenue":"Main Hall",
             "documentsToBring":["Original CSEE certificate"],"signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";
    static final String SETTINGS = """
            {"gepgSpCode":"SP19921","gepgSubSpCode":"1001","gepgSystemId":"LCIMS001","gepgGfsCode":"140206","heslbEnabled":true,"heslbCode":null,
             "nidaEnabled":%s,"museEnabled":true,"museVoteCode":"V54","museCashAccount":"0150000000","tamisemiEnabled":true,"tamisemiCode":null}""";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired BillingService billing;
    @Autowired TamisemiClient tamisemi;
    @Autowired tz.co.msingi.cims.admission.tamisemi.TamisemiService tamisemiService;
    @Autowired NactvetStudentClient nactvetStudents;
    @Autowired NactvetStudentService nactvetStudentService;

    TestData.Institution inst;
    AdmissionScenario s;
    String tenant, officer, registrar, bursar, admin;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "X" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "chair", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        officer = s.staffToken("officer");
        registrar = s.staffToken("registrar");
        bursar = s.staffToken("bursar");
        admin = s.staffToken("admin");
    }

    <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    /** Two active first-year students: one whose index number ends in 2 (a HESLB beneficiary), one ending in 5. */
    List<Long> students() throws Exception {
        s.call(put("/api/admission/windows/" + inst.windowId() + "/joining-instructions"), officer, INSTRUCTIONS).andExpect(status().isOk());
        Applicant a = s.applyEligibleEndingIn(2, 100);
        Applicant b = s.applyEligibleEndingIn(5, 300);
        s.admit(officer, s.staffToken("chair"), a, b);
        s.call(post("/api/registry/windows/" + inst.windowId() + "/handover"), registrar, "{}").andExpect(status().isOk());
        return db(() -> {
            jdbc.update("update students set status = 'ACTIVE'");
            return jdbc.queryForList("select s.id from students s join applicants a on a.id = s.applicant_id order by a.necta_index_number", Long.class);
        });
    }

    @Test
    void settingsAreTheInstitutionsAndSayWhichSystemsAreLive() throws Exception {
        JsonNode v = s.body(s.call(put("/api/integration-settings"), admin, SETTINGS.formatted(false)).andExpect(status().isOk()));
        assertThat(v.at("/settings/gepgSpCode").asString()).isEqualTo("SP19921");
        assertThat(v.at("/modes/GEPG").asString()).isEqualTo("SIMULATED");
        assertThat(v.get("institutionCode").asString()).isEqualTo("REG/" + tenant + "/001");
        s.call(put("/api/integration-settings"), registrar, SETTINGS.formatted(false)).andExpect(status().isForbidden());
        s.call(put("/api/integration-settings"), admin, SETTINGS.formatted(false).replace("SP19921", "SP 1")).andExpect(status().isBadRequest());
    }

    @Test
    void heslbRegistrationBeneficiariesAndDisbursements() throws Exception {
        students();
        s.call(post("/api/heslb/registrations?kind=REGISTRATION"), registrar, null).andExpect(jsonPath("$.code").value("HESLB_OFF"));
        s.call(put("/api/integration-settings"), admin, SETTINGS.formatted(false)).andExpect(status().isOk());

        JsonNode sent = s.body(s.call(post("/api/heslb/registrations?kind=REGISTRATION"), registrar, null).andExpect(status().isOk()));
        assertThat(sent.get("sent").asInt()).isEqualTo(2);
        assertThat(sent.get("accepted").asInt()).isEqualTo(2);
        s.call(post("/api/heslb/registrations?kind=CONTINUATION"), registrar, null).andExpect(jsonPath("$.code").value("NOTHING_TO_SEND"));
        s.call(post("/api/heslb/beneficiaries"), registrar, null).andExpect(status().isForbidden());

        JsonNode ben = s.body(s.call(post("/api/heslb/beneficiaries"), bursar, null).andExpect(status().isOk()));
        assertThat(ben.get("summary").asString()).isEqualTo("1 beneficiaries: 1 new, 0 updated, 0 unchanged");
        Map<String, Object> sp = db(() -> jdbc.queryForMap("""
                select s.kind, x.cap_amount, x.coverage_percent, x.reference from sponsorships x join sponsors s on s.id = x.sponsor_id where s.code = 'HESLB'"""));
        assertThat(sp.get("kind")).isEqualTo("LOAN_BOARD");
        assertThat((BigDecimal) sp.get("cap_amount")).isEqualByComparingTo("1200000");
        assertThat((String) sp.get("reference")).startsWith("SIM27");
        assertThat(s.body(s.call(post("/api/heslb/beneficiaries"), bursar, null)).get("summary").asString()).endsWith("0 new, 0 updated, 1 unchanged");

        JsonNode dis = s.body(s.call(post("/api/heslb/disbursements"), bursar, null).andExpect(status().isOk()));
        assertThat(dis.get("accepted").asInt()).isEqualTo(1);
        assertThat(s.body(s.call(post("/api/heslb/disbursements"), bursar, null)).get("accepted").asInt()).isZero();   // never twice
        JsonNode o = s.body(s.call(get("/api/heslb"), bursar, null).andExpect(status().isOk()));
        assertThat(o.get("sponsored").asInt()).isEqualTo(1);
        assertThat(o.at("/disbursements/0/batchNo").asString()).isEqualTo("SIM/2027/B1");
        assertThat(o.at("/disbursements/0/amount").decimalValue()).isEqualByComparingTo("600000");
        assertThat(o.get("exchanges")).hasSize(5);
        Long otherInvoice = db(() -> billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.APPLICANT, 1L, "X", null, null, "TEST", null, "X",
                List.of(new BillingService.NewInvoice.Line("TEST", "X", BigDecimal.TEN)))).getId());
        s.call(post("/api/heslb/disbursements/" + o.at("/disbursements/0/id").asLong() + "/record?invoiceId=" + otherInvoice), bursar, null)
                .andExpect(jsonPath("$.code").value("NOT_HESLB_INVOICE"));
    }

    @Test
    void ninIsEncryptedAndCheckedWithNida() throws Exception {
        List<Long> ids = students();
        long id = ids.get(0);
        String dob = db(() -> jdbc.queryForObject("select date_of_birth::text from students where id = ?", String.class, id));
        String nin = dob.replace("-", "") + "-11111-00001-12";
        // NIDA off: kept as given
        JsonNode v = s.body(s.call(put("/api/registry/students/" + id + "/nin"), registrar, "{\"nin\":\"" + nin + "\"}").andExpect(status().isOk()));
        assertThat(v.get("last4").asString()).isEqualTo("0112");
        assertThat(v.get("status").asString()).isEqualTo("UNVERIFIED");
        String stored = db(() -> jdbc.queryForObject("select nin_encrypted from students where id = ?", String.class, id));
        assertThat(stored).doesNotContain(nin.replace("-", "")).isNotBlank();
        s.call(put("/api/registry/students/" + id + "/nin"), registrar, "{\"nin\":\"123\"}").andExpect(jsonPath("$.code").value("INVALID_NIN"));
        s.call(put("/api/registry/students/" + ids.get(1) + "/nin"), registrar, "{\"nin\":\"" + nin + "\"}").andExpect(jsonPath("$.code").value("NIN_IN_USE"));

        // NIDA on: checked against the names and date of birth
        s.call(put("/api/integration-settings"), admin, SETTINGS.formatted(true)).andExpect(status().isOk());
        s.call(post("/api/registry/students/" + id + "/nin/verify"), registrar, null).andExpect(jsonPath("$.status").value("VALID"));
        s.call(put("/api/registry/students/" + ids.get(1) + "/nin"), registrar, "{\"nin\":\"19990101111110000112\"}")
                .andExpect(jsonPath("$.status").value("MISMATCH")).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("different details")));
        s.call(put("/api/registry/students/" + ids.get(1) + "/nin"), registrar, "{\"nin\":\"19990101111110000119\"}").andExpect(jsonPath("$.status").value("NOT_FOUND"));
        List<String> refs = db(() -> jdbc.queryForList("select reference from integration_calls where system = 'NIDA'", String.class));
        assertThat(refs).hasSize(3).allMatch(r -> r.matches("NIN …\\d{4}"));
        s.call(get("/api/registry/students/" + id + "/nin"), bursar, null).andExpect(status().isForbidden());
    }

    @Test
    void nactvetStudentRegistrationLeavesOutThoseWithoutVerification() throws Exception {
        List<Long> ids = students();
        SimulatedNactvetStudentClient sim = AopTestUtils.getTargetObject(nactvetStudents);
        sim.clear();
        db(() -> jdbc.update("update students set nactvet_verification_no = null where id = ?", ids.get(1)));
        JsonNode o = s.body(s.call(get("/api/nactvet-registration"), registrar, null).andExpect(status().isOk()));
        assertThat(o.get("waiting").asInt()).isEqualTo(2);
        assertThat(o.get("withoutVerification").asInt()).isEqualTo(1);

        // NACTVET wants the college's user account and each programme's NACTVET id
        s.call(post("/api/nactvet-registration"), registrar, null).andExpect(jsonPath("$.code").value("NACTVET_USER_ACCOUNT_REQUIRED"));
        s.call(put("/api/nactvet-students/user-account"), registrar, "{\"userAccount\":\"college.registrar\"}").andExpect(status().isOk());
        s.call(get("/api/nactvet-students/user-account"), registrar, null).andExpect(jsonPath("$.userAccount").value("college.registrar"));
        // b265: the college's own NACTVET services key and api_code: the administrator enters them, the Registrar sees only that they are set
        s.call(put("/api/admission/nactvet-service-key/key"), registrar, "{\"key\":\"svc-key-1234567\"}").andExpect(status().isForbidden());
        s.call(put("/api/admission/nactvet-service-key/key"), admin, "{\"key\":\"svc-key-1234567\"}").andExpect(jsonPath("$.set").value(true))
                .andExpect(jsonPath("$.last4").value("4567"));
        s.call(put("/api/admission/nactvet-service-key/code"), admin, "{\"key\":\"CODE79311503\"}").andExpect(jsonPath("$.last4").value("1503"));
        s.call(get("/api/admission/nactvet-service-key/code"), registrar, null).andExpect(jsonPath("$.set").value(true));
        s.call(delete("/api/admission/nactvet-service-key/key"), admin, null).andExpect(jsonPath("$.set").value(false));
        s.call(delete("/api/admission/nactvet-service-key/code"), admin, null).andExpect(jsonPath("$.set").value(false));
        // b238: a settings row with no "updated by" name (as the user account made it before) still opens Integrations
        db(() -> jdbc.update("update integration_settings set updated_by_name = null"));
        s.call(get("/api/integration-settings"), registrar, null).andExpect(status().isOk());
        db(() -> jdbc.update("update programmes set nactvet_programme_id = 'PRG-0001' where id = ?", inst.programmeId()));

        JsonNode b = s.body(s.call(post("/api/nactvet-registration"), registrar, null).andExpect(status().isOk()));
        assertThat(b.get("students").asInt()).isEqualTo(1);
        assertThat(b.get("status").asString()).isEqualTo("SUBMITTED");
        assertThat(b.get("batchRef").asString()).startsWith("REGISTERSTUDENT");
        assertThat(b.get("leftOut").get(0).asString()).contains("no NACTVET admission verification number");
        assertThat(sim.received).hasSize(1);
        assertThat(sim.received.get(0).toString()).contains("PRG-0001").contains("college.registrar");

        // registered once NACTVET's registration number is known
        s.call(put("/api/registry/students/" + ids.get(0) + "/nactvet-number"), registrar, "{\"nactvetRegNo\":\"NS0001/0001/2026\"}").andExpect(status().isOk());
        JsonNode r = s.body(s.call(post("/api/nactvet-registration/" + b.get("id").asLong() + "/refresh"), registrar, null).andExpect(status().isOk()));
        assertThat(r.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(r.get("registered").asInt()).isEqualTo(1);

        // NACTVET refusing the request leaves the student waiting
        db(() -> jdbc.update("update students set nactvet_verification_no = 'NV/2027/999999' where id = ?", ids.get(1)));
        sim.answerNext(new NactvetStudentClient.Answer(400, "Invalid programme"));
        s.call(post("/api/nactvet-registration"), registrar, null).andExpect(jsonPath("$.code").value("NACTVET_REFUSED"));
        JsonNode again = s.body(s.call(post("/api/nactvet-registration"), registrar, null).andExpect(status().isOk()));
        assertThat(again.get("students").asInt()).isEqualTo(1);
        assertThat(again.get("leftOut")).isEmpty();
        s.call(post("/api/nactvet-registration"), registrar, null).andExpect(jsonPath("$.code").value("NOTHING_TO_SEND"));
    }

    @Test
    void statusChangesAndNextLevelsAreQueuedAndSentToNactvet() throws Exception {
        List<Long> ids = students();
        SimulatedNactvetStudentClient sim = AopTestUtils.getTargetObject(nactvetStudents);
        sim.clear();
        db(() -> {
            jdbc.update("update students set nactvet_reg_no = 'NS0001/0001/2026' where id = ?", ids.get(0));
            // only a student known to NACTVET is reported
            nactvetStudentService.statusChanged(ids.get(1), tz.co.msingi.cims.registry.Student.Status.SUSPENDED);
            nactvetStudentService.statusChanged(ids.get(0), tz.co.msingi.cims.registry.Student.Status.POSTPONED);
            nactvetStudentService.statusChanged(ids.get(0), tz.co.msingi.cims.registry.Student.Status.SUSPENDED);   // replaces the postponement
            return null;
        });
        JsonNode o = s.body(s.call(get("/api/nactvet-students/updates"), registrar, null).andExpect(status().isOk()));
        assertThat(o.get("pending").asInt()).isEqualTo(1);
        assertThat(o.at("/updates/0/nactvetStatus").asInt()).isEqualTo(8);

        // sending needs the user account
        s.call(post("/api/nactvet-students/updates/send"), registrar, null).andExpect(jsonPath("$.code").value("NACTVET_USER_ACCOUNT_REQUIRED"));
        s.call(put("/api/nactvet-students/user-account"), registrar, "{\"userAccount\":\"college.registrar\"}").andExpect(status().isOk());
        JsonNode sent = s.body(s.call(post("/api/nactvet-students/updates/send"), registrar, null).andExpect(status().isOk()));
        assertThat(sent.get("sent").asInt()).isEqualTo(1);
        assertThat(sim.received.toString()).contains("NS0001/0001/2026").contains("status=8");
        o = s.body(s.call(get("/api/nactvet-students/updates?state=SENT"), registrar, null));
        assertThat(o.at("/updates/0/state").asString()).isEqualTo("SENT");
        assertThat(o.at("/updates/0/answer").asString()).contains("Success");

        // a refusal is kept and can be cancelled
        db(() -> { nactvetStudentService.statusChanged(ids.get(0), tz.co.msingi.cims.registry.Student.Status.ACTIVE); return null; });
        sim.answerNext(new NactvetStudentClient.Answer(404, "Student not found"));
        sent = s.body(s.call(post("/api/nactvet-students/updates/send"), registrar, null).andExpect(status().isOk()));
        assertThat(sent.get("failed").asInt()).isEqualTo(1);
        assertThat(sent.get("problems").get(0).asString()).contains("Student not found");
        o = s.body(s.call(get("/api/nactvet-students/updates"), registrar, null));
        assertThat(o.get("failed").asInt()).isEqualTo(1);
        long failed = o.at("/updates/0/id").asLong();
        s.call(post("/api/nactvet-students/updates/" + failed + "/cancel"), registrar, null).andExpect(status().isOk());
        assertThat(s.body(s.call(get("/api/nactvet-students/updates"), registrar, null)).get("failed").asInt()).isZero();
        s.call(get("/api/nactvet-students/updates"), bursar, null).andExpect(status().isForbidden());
    }

    @Test
    void gpasAreComparedWithNactvetInTheBackground() throws Exception {
        List<Long> ids = students();
        data.staff(inst.tenant(), "exams", Role.EXAMINATIONS_OFFICER);
        String exams = s.staffToken("exams");
        long yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), officer, null)).get("academicYearId").asLong();
        s.call(post("/api/nactvet-students/gpa-checks"), exams, "{\"academicYearId\":" + yearId + "}").andExpect(jsonPath("$.code").value("NOTHING_TO_CHECK"));
        s.call(post("/api/exams/regulations"), exams, json.writeValueAsString(tz.co.msingi.cims.exams.RegulationDefaults.ntaCertificate(yearId)))
                .andExpect(status().isCreated());
        db(() -> {
            long sem = jdbc.queryForObject("""
                    insert into semesters (tenant_id, academic_year_id, semester_no, name, start_date, end_date, registration_opens, registration_closes)
                    values (cims_current_tenant(), ?, 1, 'Semester 1', date '2027-09-27', date '2028-02-10', date '2027-09-20', date '2027-10-10') returning id""",
                    Long.class, yearId);
            long reg = jdbc.queryForObject("select id from regulation_sets order by id desc limit 1", Long.class);
            long sheet = jdbc.queryForObject("""
                    insert into result_sheets (tenant_id, semester_id, programme_id, year_of_study, regulation_set_id) values (cims_current_tenant(), ?, ?, 1, ?)
                    returning id""", Long.class, sem, inst.programmeId(), reg);
            String[] regNos = {"NS0001/0001/2027", "NS0001/0002/2027"};
            String[] gpas = {"3.80", "2.40"};
            for (int i = 0; i < 2; i++) {
                jdbc.update("update students set nactvet_reg_no = ? where id = ?", regNos[i], ids.get(i));
                jdbc.update("""
                        insert into semester_results (tenant_id, result_sheet_id, student_id, credits_registered, credits_passed, credits_graded, points_total,
                          proposed_decision, decision, gpa) values (cims_current_tenant(), ?, ?, 60, 60, 60, 200, 'PASS', 'PASS', ?::numeric)""",
                        sheet, ids.get(i), gpas[i]);
            }
            return null;
        });
        SimulatedNactvetStudentClient sim = AopTestUtils.getTargetObject(nactvetStudents);
        sim.clear();
        String nactvetYear = db(() -> jdbc.queryForObject("select code from academic_years where id = ?", String.class, yearId));
        sim.gpa("NS0001/0001/2027", nactvetYearOf(nactvetYear), "3.8", null, "3.8");     // the same
        // the second student is not at NACTVET
        JsonNode c = s.body(s.call(post("/api/nactvet-students/gpa-checks"), exams, "{\"academicYearId\":" + yearId + "}").andExpect(status().isOk()));
        assertThat(c.get("students").asInt()).isEqualTo(2);
        for (int i = 0; i < 100 && "RUNNING".equals(c.get("status").asString()); i++) {
            Thread.sleep(100);
            c = s.body(s.call(get("/api/nactvet-students/gpa-checks/latest"), exams, null));
        }
        assertThat(c.get("status").asString()).isEqualTo("DONE");
        assertThat(c.get("same").asInt()).isEqualTo(1);
        assertThat(c.get("missing").asInt()).isEqualTo(1);
        JsonNode lines = s.body(s.call(get("/api/nactvet-students/gpa-checks/" + c.get("id").asLong() + "/lines"), exams, null));
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).get("nactvetRegNo").asString()).isEqualTo("NS0001/0002/2027");
        assertThat(lines.get(0).get("outcome").asString()).isEqualTo("MISSING");

        // a different GPA is listed with both
        sim.gpa("NS0001/0002/2027", nactvetYearOf(nactvetYear), "2.9", null, "2.9");
        c = s.body(s.call(post("/api/nactvet-students/gpa-checks"), registrar, "{\"academicYearId\":" + yearId + "}").andExpect(status().isOk()));
        for (int i = 0; i < 100 && "RUNNING".equals(c.get("status").asString()); i++) {
            Thread.sleep(100);
            c = s.body(s.call(get("/api/nactvet-students/gpa-checks/latest"), exams, null));
        }
        assertThat(c.get("different").asInt()).isEqualTo(1);
        lines = s.body(s.call(get("/api/nactvet-students/gpa-checks/" + c.get("id").asLong() + "/lines"), exams, null));
        assertThat(lines.get(0).get("outcome").asString()).isEqualTo("DIFFERENT");
        assertThat(lines.get(0).get("cimsSem1").decimalValue()).isEqualByComparingTo("2.40");
        assertThat(lines.get(0).get("nactvetSem1").asString()).isEqualTo("2.9");
        s.call(post("/api/nactvet-students/gpa-checks"), bursar, "{\"academicYearId\":" + yearId + "}").andExpect(status().isForbidden());
    }

    /** NACTVET's form of an academic year code ("2027/2028"). */
    static String nactvetYearOf(String code) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(20\\d\\d)").matcher(code);
        int start = m.find() ? Integer.parseInt(m.group(1)) : LocalDate.now().getYear();
        return code.matches("20\\d\\d/20\\d\\d") ? code : start + "/" + (start + 1);
    }

    @Test
    void tamisemiSelectionsComeThroughNactvetIntoACheckedImport() throws Exception {
        int year = LocalDate.now().getYear();
        SimulatedTamisemiClient sim = AopTestUtils.getTargetObject(tamisemi);
        sim.clear();
        // not linked to NACTVET: CIMS cannot tell the college's students from others
        s.call(post("/api/tamisemi/scans?year=" + year), officer, null).andExpect(jsonPath("$.code").value("NOT_LINKED_TO_NACTVET"));
        String nactvetId = "INST-" + tenant;
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                "K-" + tenant, nactvetId, "REG/" + tenant + "/001", inst.tenant().getId());
        db(() -> jdbc.update("update programmes set nactvet_programme_id = 'PRG-77' where id = ?", inst.programmeId()));

        // NACTVET's national list: two of ours (one to a programme CIMS does not have), one of another college's, one without a phone
        sim.add(year, new TamisemiClient.Selected("S0404/0012/2025", "ASHA JUMA MWINYI", year, "Bachelor of IT", "PRG-77", "This college", nactvetId,
                "Female", "2007-05-20", "0712000201", null, null, "Kibaha", "Pwani", "Juma Mwinyi", "0754000201", "Father"));
        sim.add(year, new TamisemiClient.Selected("S0404/0022/2025", "BARAKA SAID", year, "Bachelor of IT", "PRG-77", "This college", nactvetId,
                "M", "2007-01-11", "0712000202", null, null, null, null, null, null, null));
        sim.add(year, new TamisemiClient.Selected("S0404/0033/2025", "NEEMA KWEKA", year, "Diploma in Nursing", "PRG-99", "This college", nactvetId,
                "F", "2006-09-02", "0712000203", null, null, null, null, null, null, null));
        sim.add(year, new TamisemiClient.Selected("S0404/0044/2025", "JOHN DOE", year, "Something", "PRG-77", "Another college", "INST-OTHER",
                "M", "2006-01-01", "0712000204", null, null, null, null, null, null, null));
        sim.add(year, new TamisemiClient.Selected("S0404/0055/2025", "MARIA JOHN", year, "Bachelor of IT", "PRG-77", "This college", nactvetId,
                "F", "2006-03-03", null, null, null, null, null, null, null, null));
        Object service = AopTestUtils.getTargetObject(tamisemiService);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "pageSize", 2);

        JsonNode sc = s.body(s.call(post("/api/tamisemi/scans?year=" + year), officer, null).andExpect(status().isOk()));
        for (int i = 0; i < 100 && "RUNNING".equals(sc.get("status").asString()); i++) {
            Thread.sleep(100);
            sc = s.body(s.call(get("/api/tamisemi/scans/latest"), officer, null));
        }
        assertThat(sc.get("status").asString()).isEqualTo("DONE");
        assertThat(sc.get("totalPages").asInt()).isEqualTo(3);
        assertThat(sc.get("read").asInt()).isEqualTo(5);
        assertThat(sc.get("ours").asInt()).isEqualTo(4);
        assertThat(sc.get("ready").asInt()).isEqualTo(3);
        long id = sc.get("id").asLong();
        JsonNode lines = s.body(s.call(get("/api/tamisemi/scans/" + id + "/lines"), officer, null));
        assertThat(lines).hasSize(4);
        assertThat(lines.toString()).contains("Asha Juma Mwinyi", "BTCIT").doesNotContain("JOHN DOE");

        // into a selections import: the student without a phone and the one to a programme not in CIMS are left out and listed
        s.call(post("/api/tamisemi/scans/" + id + "/import"), officer, null).andExpect(jsonPath("$.code").value("WINDOW_REQUIRED"));
        JsonNode b = s.body(s.call(post("/api/tamisemi/scans/" + id + "/import?windowId=" + inst.windowId()), officer, null).andExpect(status().isOk()));
        assertThat(b.get("rows").asInt()).isEqualTo(2);
        assertThat(b.get("left").toString()).contains("Diploma in Nursing", "S0404/0055");
        long batch = b.get("importBatchId").asLong();
        JsonNode imp = s.body(s.call(get("/api/imports/batches/" + batch), officer, null).andExpect(status().isOk()));
        assertThat(imp.get("externalBody").asString()).isEqualTo("TAMISEMI");
        assertThat(imp.get("errorRows").asInt()).isZero();
        s.call(post("/api/tamisemi/scans/" + id + "/import?windowId=" + inst.windowId()), officer, null).andExpect(jsonPath("$.code").value("ALREADY_BROUGHT"));
        s.call(post("/api/imports/batches/" + batch + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        Integer apps = db(() -> jdbc.queryForObject("select count(*) from applications where external_body = 'TAMISEMI' and status = 'SELECTED'", Integer.class));
        assertThat(apps).isEqualTo(2);
        assertThat(db(() -> jdbc.queryForObject("select first_name || ' ' || surname from applicants where necta_index_number = 'S0404/0012'", String.class)))
                .isEqualTo("Asha Mwinyi");
        assertThat(s.body(s.call(get("/api/tamisemi/fetches"), officer, null))).hasSize(1);
        s.call(post("/api/tamisemi/scans?year=" + year), bursar, null).andExpect(status().isForbidden());
        org.springframework.test.util.ReflectionTestUtils.setField(service, "pageSize", tz.co.msingi.cims.admission.tamisemi.TamisemiService.PAGE_SIZE);
    }

    @Test
    void museReceivesTheSummarisedPostingsOnce() throws Exception {
        s.call(put("/api/integration-settings"), admin, SETTINGS.formatted(false)).andExpect(status().isOk());
        LocalDate yesterday = LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam")).minusDays(1);
        Map<String, String> cn = db(() -> {
            jdbc.update("insert into fee_items (tenant_id, code, name, category, gfs_code) values (cims_current_tenant(), 'TUITION', 'Tuition fee', 'TUITION', '142202080040')");
            Invoice inv = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.APPLICANT, 1L, "Payer", "255700000009", null, "TEST", null, "Fees",
                    List.of(new BillingService.NewInvoice.Line("TUITION", "Tuition", new BigDecimal("300000")),
                            new BillingService.NewInvoice.Line("OTHER", "Other", new BigDecimal("20000")))));
            var c = billing.ensureControlNumber(inv.getId());
            return Map.of("bill", c.getBillId(), "cn", c.getControlNo());
        });
        String body = """
                {"billId":"%s","controlNo":"%s","gepgReceiptNo":"M%s","pspReceiptNo":"P1","pspName":"M-PESA","channel":"MOBILE","amount":320000,
                 "payerPhone":"255700000009","paidAt":"%sT10:00:00+03:00"}""".formatted(cn.get("bill"), cn.get("cn"), UUID.randomUUID().toString().substring(0, 10), yesterday);
        mvc.perform(post("/api/integrations/gepg/payment-notification").contentType(MediaType.APPLICATION_JSON)
                .header("X-Gepg-Signature", GepgCallbackController.sign(body, "test-secret")).content(body)).andExpect(status().isOk());

        JsonNode p = s.body(s.call(get("/api/muse/preview?from=" + yesterday + "&to=" + yesterday), bursar, null).andExpect(status().isOk()));
        assertThat(p.get("problems")).isEmpty();
        assertThat(p.get("total").decimalValue()).isEqualByComparingTo("320000");
        assertThat(p.at("/lines/0/account").asString()).isEqualTo("0150000000");
        assertThat(p.at("/lines/0/debit").decimalValue()).isEqualByComparingTo("320000");
        assertThat(p.get("lines").findValuesAsString("gfsCode")).contains("142202080040", "140206");   // OTHER has no GFS code: the default applies

        JsonNode posted = s.body(s.call(post("/api/muse/postings?from=" + yesterday + "&to=" + yesterday), bursar, null).andExpect(status().isOk()));
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(posted.get("museRef").asString()).startsWith("SIM/JV/");
        s.call(post("/api/muse/postings?from=" + yesterday + "&to=" + yesterday), bursar, null)
                .andExpect(jsonPath("$.code").value("CANNOT_POST"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("already posted")));
        s.call(get("/api/muse/preview?from=" + yesterday.plusDays(1) + "&to=" + yesterday.plusDays(1)), bursar, null).andExpect(jsonPath("$.code").value("PERIOD_OPEN"));
        assertThat(s.body(s.call(get("/api/muse/postings"), bursar, null))).hasSize(1);
    }
}
