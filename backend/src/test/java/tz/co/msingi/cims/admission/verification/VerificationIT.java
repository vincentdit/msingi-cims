package tz.co.msingi.cims.admission.verification;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.WindowProgrammeRepository;
import tz.co.msingi.cims.admission.offer.OfferService;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.AdmissionScenario.Applicant;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BP-04: submit selected applicants to NACTVET → record outcomes → resolve queries → offers →
 * acceptance (with multiple-admission confirmation), decline and lapse → released places go to the next round.
 */
@IntegrationTest
class VerificationIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired WindowProgrammeRepository windowProgrammes;
    @Autowired ProgrammeRepository programmes;
    @Autowired ApplicationRepository applications;
    @Autowired OfferService offers;
    @Autowired TransactionTemplate tx;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired NactvetUploadKeyService keys;

    static final String INSTRUCTIONS = """
            {"reportingDate":"2027-09-27","reportingTime":"08:00","reportingVenue":"Main Hall",
             "documentsToBring":["Original CSEE certificate"],"signatoryName":"Dr. Amina Salum","signatoryTitle":"Principal"}""";

    AdmissionScenario s;
    String officer;
    String chair;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "V" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "chair", Role.DEPUTY_PRINCIPAL_ACADEMIC);
        data.staff(inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        TenantContext.runAs(inst.info(), () -> tx.executeWithoutResult(t ->
                windowProgrammes.findById(inst.windowProgrammeId()).orElseThrow().setCapacity(5)));
        s = new AdmissionScenario(mvc, json, tenant, inst);
        officer = s.staffToken("officer");
        chair = s.staffToken("chair");
    }

    @Test
    void theInstitutionsOwnUploadKeyIsKeptEncryptedAndNeverShown() throws Exception {
        data.staff(s.inst.tenant(), "keyadmin", Role.INSTITUTION_ADMIN);
        String admin = s.staffToken("keyadmin");
        String body = "{\"key\":\"a1b2c3d4e5f6college9876\"}";
        s.call(get("/api/admission/nactvet-upload-key"), officer, null).andExpect(jsonPath("$.set").value(false));
        s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admission/nactvet-upload-key"), chair, body)
                .andExpect(status().isForbidden());
        s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admission/nactvet-upload-key"), admin, "{\"key\":\"short\"}")
                .andExpect(jsonPath("$.code").value("INVALID_KEY"));
        String shown = s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admission/nactvet-upload-key"), admin, body)
                .andExpect(status().isOk()).andExpect(jsonPath("$.set").value(true)).andExpect(jsonPath("$.last4").value("9876"))
                .andReturn().getResponse().getContentAsString();
        assertThat(shown).doesNotContain("a1b2c3d4");
        assertThat(s.call(get("/api/admission/nactvet-upload-key"), officer, null).andReturn().getResponse().getContentAsString()).doesNotContain("a1b2c3d4");
        String stored = TenantContext.callAs(s.inst.info(), () -> tx.execute(t -> jdbc.queryForObject("select key_encrypted from nactvet_upload_keys where purpose = 'UPLOAD'", String.class)));
        assertThat(stored).doesNotContain("a1b2c3d4");
        String key = TenantContext.callAs(s.inst.info(), () -> tx.execute(t -> keys.current()));
        assertThat(key).isEqualTo("a1b2c3d4e5f6college9876");
        // b165: the payment key, kept apart from the upload key; the balance is checked by the Admissions Office
        var put = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admission/nactvet-payment-key");
        s.call(get("/api/admission/nactvet-payment-key"), officer, null).andExpect(jsonPath("$.set").value(false));
        s.call(put, chair, "{\"key\":\"pay0key0college5555\"}").andExpect(status().isForbidden());
        assertThat(s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admission/nactvet-payment-key"), admin,
                "{\"key\":\"pay0key0college5555\"}").andExpect(jsonPath("$.last4").value("5555")).andReturn().getResponse().getContentAsString()).doesNotContain("pay0key0");
        String payKey = TenantContext.callAs(s.inst.info(), () -> tx.execute(t -> keys.current(NactvetUploadKeyService.Purpose.PAYMENT)));
        assertThat(payKey).isEqualTo("pay0key0college5555");
        String upKey = TenantContext.callAs(s.inst.info(), () -> tx.execute(t -> keys.current()));
        assertThat(upKey).isEqualTo("a1b2c3d4e5f6college9876");   // the upload key unchanged
        s.call(get("/api/admission/nactvet-payment-balance?reference=926306503150382"), officer, null).andExpect(jsonPath("$.found").value(true));
        s.call(get("/api/admission/nactvet-payment-balance?reference=926306503150382"), chair, null).andExpect(status().isForbidden());
        // b146: what Submit by API sends, without the key
        String preview = s.call(get("/api/admission/windows/" + s.inst.windowId() + "/nactvet-upload-preview?paymentReference=99"), officer, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).doesNotContain("a1b2c3d4");
        s.call(get("/api/admission/windows/" + s.inst.windowId() + "/nactvet-upload-preview"), chair, null).andExpect(status().isForbidden());
        s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/admission/nactvet-upload-key"), admin, null)
                .andExpect(jsonPath("$.set").value(false));
    }

    @Test
    void verificationAndOfferWorkflow() throws Exception {
        Applicant single = s.apply("S0101/0001");                 // verified
        Applicant multiple = s.applyEligibleEndingIn(3, 100);      // verified, admitted elsewhere too
        Applicant queried = s.applyEligibleEndingIn(7, 400);       // queried until resubmitted with remarks
        Applicant rejected = s.applyEligibleEndingIn(9, 700);      // rejected
        s.selectAndApprove(officer, chair);

        JsonNode overview = overview();
        assertThat(overview.at("/counts/SELECTED").asInt()).isEqualTo(4);
        assertThat(overview.get("ready")).hasSize(4);
        assertThat(overview.at("/ready/0/issues")).isEmpty();
        assertThat(overview.get("institutionNactvetNo").asString()).isEqualTo("REG/" + s.tenant + "/001");

        // submit by API: NACTVET needs the payment reference of the verification fee with every upload
        submit("API", null).andExpect(jsonPath("$.code").value("PAYMENT_REFERENCE_REQUIRED"));
        // b146: exactly what the upload sends, one programme per entry, the key left for the user to paste in
        JsonNode preview = s.body(s.call(get("/api/admission/windows/" + s.inst.windowId() + "/nactvet-upload-preview?paymentReference=PAY-1"), officer, null));
        assertThat(preview.get(0).get("applicants").asInt()).isEqualTo(4);
        JsonNode heading = preview.get(0).at("/body/0/heading");
        assertThat(heading.get("authorization").asString()).isEqualTo("PASTE THE COLLEGE'S UPLOAD KEY");
        assertThat(heading.get("payment_reference_number").asString()).isEqualTo("PAY-1");
        assertThat(preview.get(0).at("/body/0/students")).hasSize(4);
        JsonNode batch = s.body(submit("API").andExpect(status().isOk()));
        long batchId = batch.get("id").asLong();
        assertThat(batch.get("batchNo").asInt()).isEqualTo(1);
        assertThat(batch.get("pending").asInt()).isEqualTo(4);
        // outcomes come from NACTVET's feedback for the intake's application year and intake (as NOAS pulls them)
        assertThat(batch.get("externalRef").asString()).matches("\\d{4}/(SEPTEMBER|MARCH)");
        assertThat(batch.get("paymentReference").asString()).isEqualTo("991100223344");
        submit("API").andExpect(jsonPath("$.code").value("NOTHING_TO_SUBMIT"));
        assertThat(statusOf(single)).isEqualTo("PENDING_VERIFICATION");

        // outcomes
        JsonNode result = s.body(s.call(post("/api/admission/nactvet-submissions/" + batchId + "/fetch-outcomes"), officer, null)
                .andExpect(status().isOk()));
        assertThat(result.get("verified").asInt()).isEqualTo(2);
        assertThat(result.get("queried").asInt()).isEqualTo(1);
        assertThat(result.get("rejected").asInt()).isEqualTo(1);
        assertThat(result.at("/submission/status").asString()).isEqualTo("COMPLETED");
        s.call(post("/api/admission/nactvet-submissions/" + batchId + "/fetch-outcomes"), officer, null)
                .andExpect(jsonPath("$.code").value("SUBMISSION_COMPLETE"));

        JsonNode singleApp = app(single);
        assertThat(singleApp.get("status").asString()).isEqualTo("OFFERED");
        assertThat(singleApp.at("/offer/verificationNo").asString()).startsWith("NV/");
        assertThat(singleApp.at("/offer/open").asBoolean()).isTrue();
        assertThat(singleApp.at("/offer/multipleAdmission").asBoolean()).isFalse();
        assertThat(app(rejected).get("status").asString()).isEqualTo("NACTVET_REJECTED");
        assertThat(app(rejected).at("/offer/rejectionReason").asString()).contains("minimum entry requirements");
        assertThat(app(queried).get("status").asString()).isEqualTo("QUERIED");
        assertThat(app(queried).hasNonNull("offer")).isFalse(); // queries are handled by the office, not shown to the applicant

        // resolve the query and resubmit: NACTVET verifies the corrected record
        s.call(post("/api/admission/applications/" + queried.applicationId() + "/resolve-query"), officer,
                "{\"remarks\":\"Name corrected to match the NECTA certificate\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SELECTED"));
        long batch2 = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + batch2 + "/fetch-outcomes"), officer, null)
                .andExpect(jsonPath("$.verified").value(1));
        assertThat(statusOf(queried)).isEqualTo("OFFERED");

        // single admission: accept without a code
        accept(single, null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        accept(single, null).andExpect(jsonPath("$.code").value("NO_OPEN_OFFER"));

        // multiple admission: NACTVET's confirmation code is required
        accept(multiple, null).andExpect(jsonPath("$.code").value("CONFIRMATION_CODE_REQUIRED"));
        accept(multiple, "000000x").andExpect(jsonPath("$.code").value("INVALID_CONFIRMATION_CODE"));
        JsonNode multi = app(multiple);
        assertThat(multi.at("/offer/confirmationAttemptsLeft").asInt()).isEqualTo(4); // wrong attempt was recorded
        String code = multi.at("/offer/devConfirmationCode").asString();
        assertThat(code).hasSize(6);
        accept(multiple, code).andExpect(jsonPath("$.status").value("ACCEPTED"));

        // decline
        s.call(post("/api/applicant/applications/" + queried.applicationId() + "/offer/decline"), queried.token(),
                "{\"reason\":\"Joining another college\"}").andExpect(jsonPath("$.status").value("DECLINED"));

        overview = overview();
        assertThat(overview.at("/counts/ACCEPTED").asInt()).isEqualTo(2);
        assertThat(overview.at("/counts/DECLINED").asInt()).isEqualTo(1);
        assertThat(overview.at("/counts/NACTVET_REJECTED").asInt()).isEqualTo(1);
        assertThat(overview.get("acceptanceRate").asDouble()).isEqualTo(66.7);
        assertThat(overview.get("submissions")).hasSize(2);

        // only the two accepted applicants still hold places: 3 of 5 are available to the next round
        s.applyEligibleEndingIn(1, 900);
        JsonNode round2 = s.body(s.call(post("/api/admission/windows/" + s.inst.windowId() + "/selection-rounds"), officer, null));
        assertThat(round2.at("/programmes/0/availableThisRound").asInt()).isEqualTo(3);
    }

    @Test
    void whileNactvetVerifiesTheApplicantAcceptsProvisionallyAndPaysAndIsFlaggedIfNotVerified() throws Exception {
        data.staff(s.inst.tenant(), "accountant", Role.ACCOUNTANT);
        data.staff(s.inst.tenant(), "bursar", Role.BURSAR);
        data.staff(s.inst.tenant(), "registrar", Role.REGISTRAR);
        String accountant = s.staffToken("accountant"), bursar = s.staffToken("bursar"), registrar = s.staffToken("registrar");
        long yearId = s.body(s.call(get("/api/admission/windows/" + s.inst.windowId()), officer, null)).get("academicYearId").asLong();
        long item = s.body(s.call(post("/api/finance/fee-items"), accountant,
                "{\"code\":\"TUI\",\"name\":\"Tuition\",\"category\":\"TUITION\",\"allocationPriority\":10,\"active\":true}")).get("id").asLong();
        long st = s.body(s.call(post("/api/finance/fee-structures"), accountant, "{\"academicYearId\":" + yearId + ",\"programmeId\":" + s.inst.programmeId()
                + ",\"yearOfStudy\":1,\"lines\":[{\"feeItemId\":" + item + ",\"amount\":400000,\"instalment\":1}]}")).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + st + "/approve"), bursar, null).andExpect(status().isOk());

        Applicant single = s.apply("S0101/0001");                 // NACTVET verifies
        Applicant rejected = s.applyEligibleEndingIn(9, 700);      // NACTVET does not verify
        Applicant multiple = s.applyEligibleEndingIn(3, 100);      // verified, admitted elsewhere too
        // not selected yet: nothing to accept
        s.call(post("/api/applicant/applications/" + single.applicationId() + "/accept-provisionally"), single.token(), null)
                .andExpect(jsonPath("$.code").value("NOT_AWAITING_NACTVET"));
        s.selectAndApprove(officer, chair);

        // selected, waiting for NACTVET: the applicant accepts the place and the fees invoice is raised at once
        for (Applicant a : List.of(single, rejected, multiple)) {
            s.call(post("/api/applicant/applications/" + a.applicationId() + "/accept-provisionally"), a.token(), null)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SELECTED"))
                    .andExpect(jsonPath("$.provisionallyAcceptedAt").isNotEmpty());
        }
        s.call(post("/api/applicant/applications/" + single.applicationId() + "/accept-provisionally"), single.token(), null).andExpect(status().isOk());
        JsonNode inv = s.body(s.call(get("/api/applicant/account"), single.token(), null)).get("invoices").get(0);
        assertThat(inv.get("purpose").asString()).isEqualTo("ANNUAL_FEES");
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("400000");
        s.call(post("/api/applicant/invoices/" + inv.get("id").asLong() + "/simulate-payment"), single.token(), "{}").andExpect(status().isOk());
        long rejectedInvoice = s.body(s.call(get("/api/applicant/account"), rejected.token(), null)).get("invoices").get(0).get("id").asLong();
        s.call(post("/api/applicant/invoices/" + rejectedInvoice + "/simulate-payment"), rejected.token(), "{}").andExpect(status().isOk());
        assertThat(overview().at("/ready/0/provisionallyAcceptedAt").isNull()).isFalse();
        // b184: the three who accepted while NACTVET verifies count as accepted and are waiting for their letter
        assertThat(overview().at("/counts/PROVISIONALLY_ACCEPTED").asInt()).isEqualTo(3);
        assertThat(overview().get("lettersPending").asInt()).isEqualTo(3);
        // b179: the admission letter comes at once, without NACTVET's verification sentence, and Registry hands the applicant over
        s.call(put("/api/admission/windows/" + s.inst.windowId() + "/joining-instructions"), officer,
                INSTRUCTIONS).andExpect(status().isOk());
        s.call(post("/api/admission/windows/" + s.inst.windowId() + "/admission-letters"), officer, null).andExpect(status().isOk());
        assertThat(app(single).at("/letter/letterNo").asString()).isNotBlank();
        assertThat(overview().get("lettersPending").asInt()).isZero();
        JsonNode handover = s.body(s.call(post("/api/registry/windows/" + s.inst.windowId() + "/handover"), registrar, "{}").andExpect(status().isOk()));
        assertThat(handover.get("created").asInt()).isEqualTo(3);
        assertThat(handover.at("/students/0/nactvetPending").asBoolean()).isTrue();
        assertThat(app(single).at("/student/registrationNo").asString()).isNotBlank();
        assertThat(statusOf(single)).isEqualTo("SELECTED");          // NACTVET's verification goes on with the offices

        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null).andExpect(jsonPath("$.verified").value(2));

        // verified: the offer counts as accepted at once, the letter and the paid invoice stay
        assertThat(statusOf(single)).isEqualTo("ACCEPTED");
        assertThat(app(single).at("/offer/respondedAt").isNull()).isFalse();
        assertThat(s.body(s.call(get("/api/applicant/account"), single.token(), null)).get("invoices")).hasSize(1);
        assertThat(app(single).at("/letter/edition").asInt()).isEqualTo(1);
        // admitted by more than one institution: still confirms with NACTVET's code
        assertThat(statusOf(multiple)).isEqualTo("OFFERED");
        assertThat(TenantContext.callAs(s.inst.info(), offers::lapseExpired)).isZero();   // the place is kept while the code is awaited
        accept(multiple, app(multiple).at("/offer/devConfirmationCode").asString()).andExpect(jsonPath("$.status").value("ACCEPTED"));

        // not verified after paying: flagged for the admissions office and Registry; the payment stays
        assertThat(statusOf(rejected)).isEqualTo("NACTVET_REJECTED");
        assertThat(s.body(s.call(get("/api/applicant/account"), rejected.token(), null)).get("payments")).hasSize(1);
        JsonNode pending = s.body(s.call(get("/api/staff/pending"), registrar, null));
        assertThat(pending.at("/windows/count").asInt()).isEqualTo(1);
        assertThat(pending.at("/windows/hint").asString()).contains("accepted their place while NACTVET verified");
        assertThat(s.body(s.call(get("/api/staff/pending"), officer, null)).at("/windows/count").asInt()).isEqualTo(1);
        JsonNode row = null;
        for (JsonNode r : overview().get("applicants")) if (r.get("applicationId").asLong() == rejected.applicationId()) row = r;
        assertThat(row.get("provisionallyAcceptedAt").isNull()).isFalse();

        // b267: corrected in CIMS, the particulars go to NACTVET's error correction under the payment reference first paid with
        String correction = "/api/admission/applications/" + rejected.applicationId() + "/nactvet-correction";
        JsonNode draft = s.body(s.call(get(correction), officer, null).andExpect(status().isOk()));
        assertThat(draft.get("status").asString()).isEqualTo("NACTVET_REJECTED");
        assertThat(draft.get("paymentReference").asString()).isEqualTo("991100223344");
        assertThat(draft.get("issues")).isEmpty();
        assertThat(draft.get("sent")).isEmpty();
        // b273: the request it sends, for Postman: the college's key left out
        JsonNode payload = s.body(s.call(get(correction + "/payload"), officer, null).andExpect(status().isOk()));
        assertThat(payload.get("url").asString()).endsWith("/api-out-service/error-correction");
        assertThat(payload.at("/body/0/heading/authorization").asString()).isEqualTo("PASTE THE COLLEGE'S UPLOAD KEY");
        assertThat(payload.at("/body/0/heading/payment_reference_number").asString()).isEqualTo("991100223344");
        assertThat(payload.at("/body/0/students/0/particulars/firstname").asString()).isNotBlank();
        s.call(post(correction), registrar, "{\"note\":\"x\"}").andExpect(status().isOk());   // the Registrar may correct too
        JsonNode sent = s.body(s.call(post(correction), officer, "{\"note\":\"Form Four results corrected to the NECTA certificate\"}")
                .andExpect(status().isOk()));
        assertThat(sent.get("status").asString()).isEqualTo("PENDING_VERIFICATION");
        assertThat(sent.get("sent")).hasSize(2);
        assertThat(sent.at("/sent/0/ok").asBoolean()).isTrue();
        assertThat(sent.at("/sent/0/answer").asString()).contains("Successfully received");
        assertThat(sent.at("/sent/0/note").asString()).contains("NECTA certificate");
        assertThat(statusOf(rejected)).isEqualTo("PENDING_VERIFICATION");
        // b268: all at once: those NACTVET's lists show not verified, linked here, with no correction taken since NACTVET's decision
        assertThat(s.body(s.call(get("/api/admission/nactvet-corrections/candidates?year=2026&intake=SEPT"), officer, null)
                .andExpect(status().isOk())).isArray()).isTrue();
        // only applicants waiting for NACTVET, queried or not verified are corrected
        s.call(post("/api/admission/applications/" + single.applicationId() + "/nactvet-correction"), officer, "{}")
                .andExpect(jsonPath("$.code").value("NOT_READY_FOR_CORRECTION"));
    }

    @Test
    void aLetterIssuedBeforeNactvetsVerificationLeavesOutItsSentence() {
        String intro = tz.co.msingi.cims.platform.letters.LetterTemplateService.defaultBody(
                tz.co.msingi.cims.platform.letters.LetterTemplateService.ADMISSION_INTRO, false);
        String before = tz.co.msingi.cims.admission.letter.AdmissionLetterService.introFor(intro, null);
        assertThat(before).doesNotContain("NACTVET", "{nactvetVerificationNo}").contains("{institutionName}", "You accepted the offer on {acceptedDate}.");
        assertThat(tz.co.msingi.cims.admission.letter.AdmissionLetterService.introFor(intro, "NV/1")).isEqualTo(intro);
    }

    @Test
    void fileSubmissionAndOutcomeImport() throws Exception {
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 200);
        s.selectAndApprove(officer, chair);
        String refA = app(a).get("referenceNo").asString();
        String refB = app(b).get("referenceNo").asString();

        JsonNode batch = s.body(submit("FILE").andExpect(status().isOk()));
        long id = batch.get("id").asLong();
        assertThat(batch.hasNonNull("externalRef")).isFalse();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null)
                .andExpect(jsonPath("$.code").value("NOT_AN_API_SUBMISSION"));

        String file = s.text(s.call(get("/api/admission/nactvet-submissions/" + id + "/file"), officer, null).andExpect(status().isOk()));
        assertThat(file).contains("Application Ref", refA, refB, "NTA4-IT-" + s.tenant, "S0101/0001",
                "payment_reference_number", "impairement", "form_four_indexnumber", "next_kin_relation");
        String template = s.text(s.call(get("/api/admission/nactvet-submissions/" + id + "/file?kind=outcomes"), officer, null));
        assertThat(template).startsWith("﻿reference,index_number,outcome").contains(refA, refB);

        // a file with mistakes is rejected as a whole
        String bad = "reference,outcome,reason,verification_no\n" + refA + ",VERIFIED,,\nAPP/XYZ,REJECTED,Wrong,\n";
        s.call(post("/api/admission/nactvet-submissions/" + id + "/outcomes"), officer, csvBody(bad))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_FILE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("verification_no is required")))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("APP/XYZ is not awaiting")));
        assertThat(statusOf(a)).isEqualTo("PENDING_VERIFICATION");

        // partial outcome file: B still pending at NACTVET
        String partial = "reference,index_number,outcome,reason,verification_no,multiple_admission\n"
                + refA + ",S0101/0001,VERIFIED,,NV/2026/123456,no\n" + refB + ",,,,,\n";
        s.call(post("/api/admission/nactvet-submissions/" + id + "/outcomes"), officer, csvBody(partial))
                .andExpect(jsonPath("$.applied").value(1))
                .andExpect(jsonPath("$.submission.status").value("SUBMITTED"));
        assertThat(app(a).at("/offer/verificationNo").asString()).isEqualTo("NV/2026/123456");
        s.call(post("/api/admission/nactvet-submissions/" + id + "/withdraw"), officer, "{\"reason\":\"Send by API\"}")
                .andExpect(jsonPath("$.code").value("PARTLY_ANSWERED"));

        s.call(post("/api/admission/nactvet-submissions/" + id + "/outcomes"), officer,
                        csvBody("reference,outcome,reason\n\"" + refB + "\",rejected,\"Age, below minimum\"\n"))
                .andExpect(jsonPath("$.rejected").value(1))
                .andExpect(jsonPath("$.submission.status").value("COMPLETED"));
        assertThat(app(b).at("/offer/rejectionReason").asString()).isEqualTo("Age, below minimum");
    }

    @Test
    void oneApplicantOrThoseTickedAreSubmittedAndTheRestWait() throws Exception {
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 200);
        Applicant c = s.applyEligibleEndingIn(3, 100);
        s.selectAndApprove(officer, chair);
        long idA = a.applicationId(), idB = b.applicationId(), idC = c.applicationId();
        String path = "/api/admission/windows/" + s.inst.windowId() + "/nactvet-submissions";
        // what one applicant's upload would be
        JsonNode preview = s.body(s.call(get("/api/admission/windows/" + s.inst.windowId() + "/nactvet-upload-preview?paymentReference=P&applicationIds=" + idA), officer, null));
        assertThat(preview.get(0).get("applicants").asInt()).isEqualTo(1);
        // one applicant
        JsonNode one = s.body(s.call(post(path), officer, "{\"channel\":\"API\",\"paymentReference\":\"991100223344\",\"applicationIds\":[" + idA + "]}")
                .andExpect(status().isOk()));
        assertThat(one.get("total").asInt()).isEqualTo(1);
        assertThat(statusOf(a)).isEqualTo("PENDING_VERIFICATION");
        assertThat(statusOf(b)).isEqualTo("SELECTED");
        // one already sent cannot be chosen again
        s.call(post(path), officer, "{\"channel\":\"FILE\",\"applicationIds\":[" + idA + "," + idB + "]}")
                .andExpect(jsonPath("$.code").value("NOT_AWAITING_SUBMISSION"));
        // those ticked
        JsonNode two = s.body(s.call(post(path), officer, "{\"channel\":\"FILE\",\"applicationIds\":[" + idB + "," + idC + "]}").andExpect(status().isOk()));
        assertThat(two.get("total").asInt()).isEqualTo(2);
        assertThat(two.get("batchNo").asInt()).isEqualTo(2);
        submit("FILE").andExpect(jsonPath("$.code").value("NOTHING_TO_SUBMIT"));
    }

    private static long stageCount(JsonNode pipeline, String key) {
        for (JsonNode x : pipeline.get("stages")) if (key.equals(x.get("key").asString())) return x.get("count").asLong();
        return 0;
    }

    /** b269: inserts NACTVET's decision for an application in its lists, as Pull from NACTVET does, for the window's year and intake. */
    private void listed(long applicationId, String indexKey, String outcome, String status, String svid, String remarks) {
        Integer n = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update("""
                insert into nactvet_verified_applicants (tenant_id, academic_year, intake, index_key, outcome, verification_status,
                  verification_id, multiple_selection, remarks, applicant_id)
                select cims_current_tenant(),
                       to_char(y.start_date + case when i.start_month > 0 and i.start_month < extract(month from y.start_date)
                               then interval '1 year' else interval '0 day' end, 'YYYY'),
                       case when upper(coalesce(i.name, '') || coalesce(i.code, '')) like '%MAR%' then 'MARCH' else 'SEPT' end,
                       ?, ?, ?, ?, 'No', ?, ap.applicant_id
                from applications ap join admission_windows w on w.id = ap.window_id join academic_years y on y.id = w.academic_year_id
                join intakes i on i.id = w.intake_id where ap.id = ?""", indexKey, outcome, status, svid, remarks, applicationId)));
        assertThat(n).isEqualTo(1);
    }

    @Test
    void theDecisionsInNactvetsListsAreRecordedForThoseSentAndStillWaiting() throws Exception {
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 200);
        Applicant c = s.applyEligibleEndingIn(3, 100);
        s.selectAndApprove(officer, chair);
        s.body(submit("FILE").andExpect(status().isOk()));
        assertThat(statusOf(a)).isEqualTo("PENDING_VERIFICATION");
        String path = "/api/admission/windows/" + s.inst.windowId() + "/nactvet-list-outcomes";
        s.call(post(path), officer, null).andExpect(jsonPath("$.code").value("NO_LIST_OUTCOMES"));
        // b269: NACTVET's lists (as last pulled) decide A and B; C is still in progress there
        listed(a.applicationId(), "S010100012025", "VERIFIED", "Verified and Approved", "SVID-901", null);
        listed(b.applicationId(), "B1", "REJECTED", "Not Approved", null, "Required qualification not found");
        listed(c.applicationId(), "C1", "PENDING", "In Progress", null, null);
        // b271: A is already a student here (brought in from the old system): recorded without an offer message
        Integer made = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update("""
                insert into students (tenant_id, registration_no, first_name, surname, sex, date_of_birth, nationality, programme_id,
                  entry_academic_year_id, intake_id, year_of_study, status, admitted_at, admitted_by_name, applicant_id)
                select cims_current_tenant(), 'OLD/26/0001', 'Asha', 'Old', 'F', '2005-01-01', 'Tanzanian', wp.programme_id,
                       w.academic_year_id, w.intake_id, 1, 'ACTIVE', now(), 'test', ap.applicant_id
                from applications ap join admission_windows w on w.id = ap.window_id join window_programmes wp on wp.id = ap.selected_window_programme_id
                where ap.id = ?""", a.applicationId())));
        assertThat(made).isEqualTo(1);
        JsonNode preview = s.body(s.call(get(path), officer, null).andExpect(status().isOk()));
        assertThat(preview.get("alreadyStudents").asInt()).isEqualTo(1);
        assertThat(preview.get("verified").asInt()).isEqualTo(1);
        assertThat(preview.get("rejected").asInt()).isEqualTo(1);
        assertThat(preview.get("waiting").asInt()).isEqualTo(3);
        assertThat(preview.get("stillWaiting").asInt()).isEqualTo(1);
        s.call(post(path), s.staffToken("viewer"), null).andExpect(status().isForbidden());
        JsonNode taken = s.body(s.call(post(path), officer, null).andExpect(status().isOk()));
        assertThat(taken.get("verified").asInt()).isEqualTo(1);
        assertThat(taken.get("rejected").asInt()).isEqualTo(1);
        assertThat(taken.get("stillWaiting").asInt()).isEqualTo(1);
        assertThat(statusOf(a)).isEqualTo("ACCEPTED");   // b271: already a student: the place counts as taken, no offer SMS
        assertThat(statusOf(b)).isEqualTo("NACTVET_REJECTED");
        Integer offerAudits = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select count(*) from audit_logs where action = 'OFFER_ALREADY_STUDENT' and entity_id = ?", Integer.class, a.applicationId())));
        assertThat(offerAudits).isEqualTo(1);
        assertThat(statusOf(c)).isEqualTo("PENDING_VERIFICATION");
        String why = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select verification_reason from applications where id = ?", String.class, b.applicationId())));
        assertThat(why).contains("Required qualification not found");
        s.call(post(path), officer, null).andExpect(jsonPath("$.code").value("NO_LIST_OUTCOMES"));
    }

    @Test
    void anApplicantNactvetHasAlreadyVerifiedIsTakenNotSubmittedAgain() throws Exception {
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 200);
        s.selectAndApprove(officer, chair);
        // b168: NACTVET's results (Pull from NACTVET) already give A as verified and approved for the window's year and intake
        Integer inserted = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update("""
                insert into nactvet_verified_applicants (tenant_id, academic_year, intake, index_key, outcome, verification_status,
                  verification_id, multiple_selection, applicant_id)
                select cims_current_tenant(),
                       to_char(y.start_date + case when i.start_month > 0 and i.start_month < extract(month from y.start_date)
                               then interval '1 year' else interval '0 day' end, 'YYYY'),
                       case when upper(coalesce(i.name, '') || coalesce(i.code, '')) like '%MAR%' then 'MARCH' else 'SEPT' end,
                       'S010100012025', 'VERIFIED', 'Verified and Approved', 'SVID-777', 'No', ap.applicant_id
                from applications ap join admission_windows w on w.id = ap.window_id join academic_years y on y.id = w.academic_year_id
                join intakes i on i.id = w.intake_id where ap.id = ?""", a.applicationId())));
        assertThat(inserted).isEqualTo(1);
        JsonNode ready = overview().get("ready");
        JsonNode rowA = null;
        for (JsonNode r : ready) if (r.get("applicationId").asLong() == a.applicationId()) rowA = r;
        assertThat(rowA.get("issues").get(0).asString()).startsWith("Already verified by NACTVET (SVID SVID-777)");
        // b170: CIMS's own check had found A not eligible; NACTVET's verification settles it
        Integer marked = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update(
                "update applications set eligibility_check = 'NOT_ELIGIBLE', eligibility_reasons = 'Fewer passes than the programme needs' where id = ?", a.applicationId())));
        assertThat(marked).isEqualTo(1);
        JsonNode steps = s.body(s.call(get("/api/signoffs/admissions?windowId=" + s.inst.windowId()), officer, null).andExpect(status().isOk()));
        assertThat(stageCount(steps, "TAKE")).isEqualTo(1);
        assertThat(stageCount(steps, "SUBMIT")).isEqualTo(1);              // B, as Submit all would send
        assertThat(stageCount(steps, "NOT_ELIGIBLE")).isZero();            // A is counted once, as verified by NACTVET
        assertThat(stageCount(steps, "FIX")).isZero();

        // Submit all sends only B; A is taken: verified with its SVID and offered, with nothing sent
        JsonNode sent = s.body(submit("FILE").andExpect(status().isOk()));
        assertThat(sent.get("total").asInt()).isEqualTo(1);
        // b169: no submission running now
        s.call(get("/api/admission/windows/" + s.inst.windowId() + "/nactvet-submit-progress"), officer, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        s.call(post("/api/admission/windows/" + s.inst.windowId() + "/nactvet-verification-taken"), s.staffToken("viewer"), null).andExpect(status().isForbidden());
        s.call(post("/api/admission/windows/" + s.inst.windowId() + "/nactvet-verification-taken"), officer, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.offered").value(1));
        assertThat(statusOf(a)).isEqualTo("OFFERED");
        assertThat(statusOf(b)).isEqualTo("PENDING_VERIFICATION");
        String svid = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select nactvet_verification_no from applications where id = ?", String.class, a.applicationId())));
        assertThat(svid).isEqualTo("SVID-777");
        String eligibility = TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.queryForObject(
                "select eligibility_check || ' / ' || eligibility_reasons from applications where id = ?", String.class, a.applicationId())));
        assertThat(eligibility).startsWith("ELIGIBLE / Verified and approved by NACTVET (SVID SVID-777); CIMS had found: Fewer passes");
        s.call(post("/api/admission/windows/" + s.inst.windowId() + "/nactvet-verification-taken"), officer, null)
                .andExpect(jsonPath("$.code").value("NONE_VERIFIED"));
    }

    @Test
    void anApplicantMissingContactsIsHeldBackUntilTheOfficeFillsThemIn() throws Exception {
        Applicant a = s.apply("S0101/0001");
        s.selectAndApprove(officer, chair);
        // the applicant had no next of kin's email or relationship
        TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update(
                "update applicants set next_of_kin_email = null, next_of_kin_relation = null where id = (select applicant_id from applications where id = ?)",
                a.applicationId())));
        JsonNode ready = overview().get("ready").get(0);
        assertThat(ready.get("issues").get(0).asString()).isEqualTo("Missing for NACTVET: next of kin's relationship");   // b154: the next of kin's email is optional
        assertThat(ready.get("indexNumber").asString() + "/" + ready.get("examYear").asInt()).isEqualTo("S0101/0001/2025");   // b152: shown with its year
        submit("FILE").andExpect(jsonPath("$.code").value("NOTHING_TO_SUBMIT"));

        String path = "/api/admission/applications/" + a.applicationId() + "/nactvet-contacts";
        s.call(get(path), s.staffToken("viewer"), null).andExpect(status().isForbidden());
        JsonNode c = s.body(s.call(get(path), officer, null).andExpect(status().isOk()));
        assertThat(c.get("region").asString()).isEqualTo("Dodoma");
        s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path), officer, "{\"nextOfKinEmail\":\"AMOSI MICHAEL\"}").andExpect(jsonPath("$.code").value("INVALID_EMAIL"))
                .andExpect(jsonPath("$.detail").value("Next of kin's email: \"AMOSI MICHAEL\" is not an email address (like name@example.com)"));
        // b153: a name brought in where the email goes is not an email for NACTVET either
        TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update(
                "update applicants set email = 'AMOSI MICHAEL' where id = (select applicant_id from applications where id = ?)", a.applicationId())));
        assertThat(overview().get("ready").get(0).get("issues").get(0).asString()).startsWith("Missing for NACTVET: email (not an email address), ");
        TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update(
                "update applicants set email = 'a@example.tz' where id = (select applicant_id from applications where id = ?)", a.applicationId())));
        c = s.body(s.call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path), officer, "{\"nextOfKinEmail\":\"kin@example.tz\",\"nextOfKinRelation\":\"Brother\"}").andExpect(status().isOk()));
        assertThat(c.get("nextOfKinRelation").asString()).isEqualTo("Brother");
        assertThat(c.get("region").asString()).isEqualTo("Dodoma");   // an empty field keeps what CIMS has
        assertThat(overview().get("ready").get(0).get("issues")).isEmpty();
        submit("FILE").andExpect(status().isOk());
    }

    @Test
    void theOfficeFillsTheContactsOfAllApplicantsInOneWorkbook() throws Exception {
        Applicant a = s.apply("S0101/0001");
        Applicant b = s.applyEligibleEndingIn(5, 200);
        s.selectAndApprove(officer, chair);
        // neither gave an email, address or next of kin's address and relationship
        TenantContext.callAs(s.inst.info(), () -> tx.execute(x -> jdbc.update(
                "update applicants set email = null, postal_address = null, next_of_kin_address = null, next_of_kin_relation = null")));
        String w = "/api/admission/windows/" + s.inst.windowId();
        s.call(get(w + "/nactvet-contacts.xlsx"), s.staffToken("viewer"), null).andExpect(status().isForbidden());
        byte[] xlsx = s.call(get(w + "/nactvet-contacts.xlsx"), officer, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        org.apache.poi.ss.usermodel.Workbook wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(xlsx));
        org.apache.poi.ss.usermodel.Sheet sh = wb.getSheet("Contacts for NACTVET");
        assertThat(sh.getRow(3).getCell(0).getStringCellValue()).isEqualTo("Application Ref");
        assertThat(sh.getLastRowNum()).isEqualTo(5);   // two applicants
        assertThat(sh.getRow(4).getCell(5).getStringCellValue()).isEqualTo("email, address, next of kin's address, next of kin's relationship");
        assertThat(sh.getRow(4).getCell(9).getStringCellValue()).isEqualTo("Dodoma");   // what CIMS has
        assertThat(sh.getRow(4).getCell(13).getStringCellValue()).isEqualTo("0713000111");   // the phone as 07...

        // the office fills in the first row; the second has a name where the email goes
        org.apache.poi.ss.usermodel.Row r1 = sh.getRow(4), r2 = sh.getRow(5);
        r1.getCell(7).setCellValue("asha@example.tz");
        r1.getCell(8).setCellValue("P.O. Box 45");
        r1.getCell(12).setCellValue("mother");
        r1.getCell(15).setCellValue("P.O. Box 45");
        r2.getCell(7).setCellValue("JUMA ALLY");
        r2.getCell(8).setCellValue("P.O. Box 9");
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        wb.write(out);
        String ref1 = r1.getCell(0).getStringCellValue(), ref2 = r2.getCell(0).getStringCellValue();

        org.springframework.mock.web.MockMultipartFile file = new org.springframework.mock.web.MockMultipartFile("file", "contacts.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        JsonNode res = s.body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(w + "/nactvet-contacts").file(file)
                .header("Authorization", "Bearer " + officer).header("X-Tenant", s.tenant)).andExpect(status().isOk()));
        assertThat(res.get("rows").asInt()).isEqualTo(2);
        assertThat(res.get("updated").asInt()).isEqualTo(1);
        assertThat(res.get("nowReady").asInt()).isEqualTo(1);
        assertThat(res.at("/problems/0/referenceNo").asString()).isEqualTo(ref2);
        assertThat(res.at("/problems/0/problem").asString()).startsWith("Email: \"JUMA ALLY\" is not an email address");
        JsonNode ready = overview().get("ready");
        for (JsonNode x : ready) {
            if (x.get("referenceNo").asString().equals(ref1)) assertThat(x.get("issues")).isEmpty();
            else assertThat(x.get("issues").get(0).asString()).startsWith("Missing for NACTVET: email, address");   // nothing of the wrong row saved
        }
        assertThat(s.body(s.call(get("/api/admission/applications/" + (ref1.equals(app(a).get("referenceNo").asString()) ? a : b).applicationId()
                + "/nactvet-contacts"), officer, null)).get("nextOfKinRelation").asString()).isEqualTo("Mother");
    }

    @Test
    void aPendingBatchIsWithdrawnAndSentByTheOtherMethod() throws Exception {
        Applicant a = s.apply("S0101/0001");
        s.selectAndApprove(officer, chair);
        long file = s.body(submit("FILE").andExpect(status().isOk())).get("id").asLong();
        assertThat(statusOf(a)).isEqualTo("PENDING_VERIFICATION");
        s.call(post("/api/admission/nactvet-submissions/" + file + "/withdraw"), s.staffToken("viewer"), "{\"reason\":\"x\"}").andExpect(status().isForbidden());
        s.call(post("/api/admission/nactvet-submissions/" + file + "/withdraw"), officer, "{\"reason\":\"\"}").andExpect(status().isBadRequest());

        JsonNode w = s.body(s.call(post("/api/admission/nactvet-submissions/" + file + "/withdraw"), officer, "{\"reason\":\"To send by API instead\"}")
                .andExpect(status().isOk()));
        assertThat(w.get("status").asString()).isEqualTo("WITHDRAWN");
        assertThat(w.get("withdrawReason").asString()).isEqualTo("To send by API instead");
        assertThat(w.get("pending").asLong()).isZero();
        assertThat(statusOf(a)).isEqualTo("SELECTED");
        assertThat(overview().get("ready")).hasSize(1);
        s.call(post("/api/admission/nactvet-submissions/" + file + "/withdraw"), officer, "{\"reason\":\"again\"}")
                .andExpect(jsonPath("$.code").value("NOT_PENDING"));
        s.call(post("/api/admission/nactvet-submissions/" + file + "/outcomes"), officer,
                csvBody("reference,outcome,reason\n\"" + app(a).get("referenceNo").asString() + "\",rejected,\"x\"\n"))
                .andExpect(jsonPath("$.code").value("SUBMISSION_WITHDRAWN"));

        // the same applicant goes by API now, and NACTVET's answer comes back as usual
        long api = s.body(submit("API").andExpect(status().isOk())).get("id").asLong();
        assertThat(statusOf(a)).isEqualTo("PENDING_VERIFICATION");
        s.call(post("/api/admission/nactvet-submissions/" + api + "/fetch-outcomes"), officer, null).andExpect(status().isOk());
        JsonNode subs = overview().get("submissions");
        assertThat(subs.findValuesAsString("status")).contains("WITHDRAWN");
    }

    @Test
    void unansweredOfferLapsesAndReleasesThePlace() throws Exception {
        Applicant a = s.apply("S0101/0001");
        s.selectAndApprove(officer, chair);
        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null);

        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(t ->
                applications.findById(a.applicationId()).orElseThrow().setOfferExpiresAt(OffsetDateTime.now().minusMinutes(1))));
        accept(a, null).andExpect(jsonPath("$.code").value("OFFER_EXPIRED"));
        assertThat(app(a).at("/offer/open").asBoolean()).isFalse();

        int lapsed = TenantContext.callAs(s.inst.info(), offers::lapseExpired);
        assertThat(lapsed).isEqualTo(1);
        assertThat(statusOf(a)).isEqualTo("OFFER_LAPSED");
        assertThat(overview().at("/counts/OFFER_LAPSED").asInt()).isEqualTo(1);
    }

    @Test
    void wrongConfirmationCodesLockTheOnlineAcceptance() throws Exception {
        Applicant a = s.applyEligibleEndingIn(3, 300);
        s.selectAndApprove(officer, chair);
        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null);
        String code = app(a).at("/offer/devConfirmationCode").asString();

        for (int i = 0; i < OfferService.MAX_CONFIRMATION_ATTEMPTS; i++) {
            accept(a, "999999".equals(code) ? "111111" : "999999").andExpect(jsonPath("$.code").value("INVALID_CONFIRMATION_CODE"));
        }
        accept(a, code).andExpect(jsonPath("$.code").value("CONFIRMATION_LOCKED"));
        assertThat(statusOf(a)).isEqualTo("OFFERED");
    }

    @Test
    void theOfficeRecordsTheApplicantsAnswerForThem() throws Exception {
        // b385: an applicant answers by phone; the admissions office records the acceptance for them
        Applicant a = s.apply("S0101/0001");
        s.selectAndApprove(officer, chair);
        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null);
        assertThat(statusOf(a)).isEqualTo("OFFERED");
        String path = "/api/admission/applications/" + a.applicationId() + "/offer/";

        s.call(post(path + "accept-for-applicant"), officer, "{\"how\":\"PHONE\",\"note\":\"\"}").andExpect(status().isBadRequest());
        s.call(post(path + "accept-for-applicant"), officer, "{\"how\":\"PHONE\",\"note\":\"Called on 16 Dec from the number on the application\"}")
                .andExpect(status().isNoContent());
        assertThat(statusOf(a)).isEqualTo("ACCEPTED");
        JsonNode row = null;
        for (JsonNode r : overview().get("applicants")) if (r.get("applicationId").asLong() == a.applicationId()) row = r;
        assertThat(row).isNotNull();
        assertThat(row.get("answeredHow").asString()).isEqualTo("PHONE");
        assertThat(row.get("answeredByName").asString()).isNotBlank();
        assertThat(row.get("answeredNote").asString()).contains("Called on 16 Dec");
        s.call(post(path + "accept-for-applicant"), officer, "{\"how\":\"PHONE\",\"note\":\"again\"}")
                .andExpect(jsonPath("$.code").value("NO_OPEN_OFFER"));
    }

    @Test
    void theOfficeConfirmsALockedMultipleAdmissionWithNactvetsCode() throws Exception {
        Applicant a = s.applyEligibleEndingIn(3, 300);
        s.selectAndApprove(officer, chair);
        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null);
        String code = app(a).at("/offer/devConfirmationCode").asString();
        for (int i = 0; i < OfferService.MAX_CONFIRMATION_ATTEMPTS; i++) accept(a, "999999".equals(code) ? "111111" : "999999");
        accept(a, code).andExpect(jsonPath("$.code").value("CONFIRMATION_LOCKED"));

        // the applicant comes to the office: the code is still checked with NACTVET, but the online lock does not hold the office
        String path = "/api/admission/applications/" + a.applicationId() + "/offer/accept-for-applicant";
        s.call(post(path), officer, "{\"how\":\"VISIT\",\"note\":\"Came to the office with ID\"}")
                .andExpect(jsonPath("$.code").value("CONFIRMATION_CODE_REQUIRED"));
        s.call(post(path), officer, "{\"how\":\"VISIT\",\"note\":\"Came to the office\",\"confirmationCode\":\"" + ("999999".equals(code) ? "111111" : "999999") + "\"}")
                .andExpect(jsonPath("$.code").value("INVALID_CONFIRMATION_CODE"));
        s.call(post(path), officer, "{\"how\":\"VISIT\",\"note\":\"Came to the office\",\"confirmationCode\":\"" + code + "\"}")
                .andExpect(status().isNoContent());
        assertThat(statusOf(a)).isEqualTo("ACCEPTED");
    }

    @Test
    void aLapsedOfferIsExtendedThenDeclinedThroughTheOffice() throws Exception {
        Applicant a = s.apply("S0101/0001");
        s.selectAndApprove(officer, chair);
        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null);
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(t ->
                applications.findById(a.applicationId()).orElseThrow().setOfferExpiresAt(OffsetDateTime.now().minusMinutes(1))));
        TenantContext.callAs(s.inst.info(), offers::lapseExpired);
        assertThat(statusOf(a)).isEqualTo("OFFER_LAPSED");
        String path = "/api/admission/applications/" + a.applicationId() + "/offer/";

        s.call(post(path + "accept-for-applicant"), officer, "{\"how\":\"PHONE\",\"note\":\"late call\"}")
                .andExpect(jsonPath("$.code").value("NO_OPEN_OFFER"));
        s.call(post(path + "extend"), officer, "{\"days\":5,\"reason\":\"\"}").andExpect(status().isBadRequest());
        s.call(post(path + "extend"), officer, "{\"days\":5,\"reason\":\"Was in hospital and could not answer\"}").andExpect(status().isNoContent());
        assertThat(statusOf(a)).isEqualTo("OFFERED");
        assertThat(app(a).at("/offer/open").asBoolean()).isTrue();

        s.call(post(path + "decline-for-applicant"), officer, "{\"how\":\"LETTER\",\"note\":\"Letter received 17 Dec\",\"reason\":\"Joined another college\"}")
                .andExpect(status().isNoContent());
        assertThat(statusOf(a)).isEqualTo("DECLINED");
    }

    @Test
    void preValidationHoldsBackRecordsNactvetWouldQuery() throws Exception {
        s.apply("S0101/0001");
        s.selectAndApprove(officer, chair);
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(t ->
                programmes.findById(s.inst.programmeId()).orElseThrow().setNactvetCode(null)));

        assertThat(overview().at("/ready/0/issues/0").asString()).contains("has no NACTVET programme ID");
        submit("API").andExpect(jsonPath("$.code").value("NOTHING_TO_SUBMIT"));

        // a code of 30 characters may be NACTVET's 40-character id cut short: not sent (b89) ...
        String full = "4F1C2B7E9A0D4C3B8E6F1A2B3C4D5E6F7A8B9C0D";
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(t ->
                programmes.findById(s.inst.programmeId()).orElseThrow().setNactvetCode(full.substring(0, 30))));
        assertThat(overview().at("/ready/0/issues/0").asString()).contains("has no NACTVET programme ID");
        // ... until the whole id is known, which is what NACTVET is sent, as NOAS sends it
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(t ->
                jdbc.update("update programmes set nactvet_programme_id = ? where id = ?", full, s.inst.programmeId())));
        assertThat(overview().at("/ready/0/issues")).isEmpty();
    }

    @Test
    void accessIsLimitedByRoleOwnershipAndInstitution() throws Exception {
        Applicant a = s.apply("S0101/0001");
        Applicant other = s.applyEligibleEndingIn(5, 500);
        s.selectAndApprove(officer, chair);
        String viewer = s.staffToken("viewer");

        s.call(get("/api/admission/windows/" + s.inst.windowId() + "/verification"), viewer, null).andExpect(status().isOk());
        s.call(post("/api/admission/windows/" + s.inst.windowId() + "/nactvet-submissions"), viewer, "{\"channel\":\"API\"}")
                .andExpect(status().isForbidden());
        s.call(get("/api/admission/windows/" + s.inst.windowId() + "/verification"), a.token(), null).andExpect(status().isForbidden());

        long id = s.body(submit("API")).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + id + "/fetch-outcomes"), officer, null);
        // one applicant cannot act on another's offer
        s.call(post("/api/applicant/applications/" + other.applicationId() + "/offer/accept"), a.token(), "{}")
                .andExpect(status().isNotFound());

        // another institution cannot see this window's verification data
        String otherTenant = "W" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        data.institution(otherTenant, BigDecimal.ZERO);
        AdmissionScenario o = new AdmissionScenario(mvc, json, otherTenant, null);
        o.call(get("/api/admission/windows/" + s.inst.windowId() + "/verification"), o.staffToken("officer"), null)
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode overview() throws Exception {
        return s.body(s.call(get("/api/admission/windows/" + s.inst.windowId() + "/verification"), officer, null).andExpect(status().isOk()));
    }

    private org.springframework.test.web.servlet.ResultActions submit(String channel) throws Exception {
        return submit(channel, "API".equals(channel) ? "991100223344" : null);
    }

    private org.springframework.test.web.servlet.ResultActions submit(String channel, String paymentReference) throws Exception {
        return s.call(post("/api/admission/windows/" + s.inst.windowId() + "/nactvet-submissions"), officer, "{\"channel\":\"" + channel
                + "\"" + (paymentReference == null ? "" : ",\"paymentReference\":\"" + paymentReference + "\"") + "}");
    }

    private org.springframework.test.web.servlet.ResultActions accept(Applicant a, String code) throws Exception {
        return s.call(post("/api/applicant/applications/" + a.applicationId() + "/offer/accept"), a.token(),
                code == null ? "{}" : "{\"confirmationCode\":\"" + code + "\"}");
    }

    private JsonNode app(Applicant a) throws Exception {
        return s.body(s.call(get("/api/applicant/applications/" + a.applicationId()), a.token(), null).andExpect(status().isOk()));
    }

    private String statusOf(Applicant a) throws Exception {
        return app(a).get("status").asString();
    }

    private String csvBody(String csv) throws Exception {
        return json.writeValueAsString(java.util.Map.of("csv", csv));
    }
}
