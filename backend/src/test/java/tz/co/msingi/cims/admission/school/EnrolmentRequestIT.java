package tz.co.msingi.cims.admission.school;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b447: a parent asks a school for a place; the school offers it and enrols the child as a pupil, with the parent as guardian. */
@IntegrationTest
class EnrolmentRequestIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired EnrolmentRequestService service;
    AdmissionScenario s;
    TestData.Institution inst;
    Long yearId;
    String phone;

    /** Reads and writes under the school's row-level security. */
    private <T> T in(java.util.function.Supplier<T> work) {
        return tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.tenant().toInfo(), () -> tx.execute(x -> work.get()));
    }

    @BeforeEach
    void setUp() {
        String tenant = "E" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "head", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "enrolling", Role.ADMISSIONS_OFFICER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        yearId = in(() -> jdbc.queryForObject("select academic_year_id from admission_windows where id = ?", Long.class, inst.windowId()));
        phone = "07" + String.format("%08d", Math.abs(UUID.randomUUID().getMostSignificantBits() % 100_000_000L));
    }

    private String request(String first) {
        return """
                {"firstName":"%s","surname":"mwinyi","sex":"F","dateOfBirth":"%s","classId":%d,"previousSchool":"Mwenge Primary School",
                 "previousCentreNo":"ps1604001","parentName":"Juma Mwinyi","parentRelation":"Father","parentPhone":"%s",
                 "region":"Ruvuma","district":"Songea Municipal","ward":"Mjini","street":"Mfaranyaki","otherContactName":"Mama Asha","otherContactPhone":"0754 111 222","message":"She is in Standard 2 now"}"""
                .formatted(first, LocalDate.now().minusYears(7), inst.programmeId(), phone);
    }

    private org.springframework.test.web.servlet.ResultActions submit(String body, boolean certificate) throws Exception {
        var req = multipart("/api/public/enrolment").file(new MockMultipartFile("request", "", "application/json", body.getBytes(StandardCharsets.UTF_8)));
        if (certificate) req.file(new MockMultipartFile("birthCertificate", "cheti.pdf", "application/pdf", "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8)));
        return s.call(req, null, null);
    }

    @Test
    void aParentAsksForAPlaceAndTheSchoolEnrolsThePupil() throws Exception {
        String head = s.staffToken("head");
        // a college takes no requests for places
        s.call(get("/api/public/enrolment"), null, null).andExpect(jsonPath("$.school").value(false));
        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        // closed until the school opens it
        s.call(get("/api/public/enrolment"), null, null).andExpect(jsonPath("$.open").value(false)).andExpect(jsonPath("$.classes.length()").value(0));
        submit(request("Asha"), true).andExpect(jsonPath("$.code").value("ENROLMENT_CLOSED"));
        s.call(put("/api/enrolment-requests/settings"), head, "{\"open\":true}").andExpect(jsonPath("$.code").value("YEAR_REQUIRED"));
        s.call(put("/api/enrolment-requests/settings"), head, "{\"open\":true,\"academicYearId\":" + yearId + ",\"note\":\"Assessment on Saturdays\"}")
                .andExpect(status().isOk());
        JsonNode info = s.body(s.call(get("/api/public/enrolment"), null, null));
        assertThat(info.get("open").asBoolean()).isTrue();
        assertThat(info.get("classes").size()).isGreaterThan(0);

        // a parent's request: names tidied, a reference, the birth certificate kept, an SMS
        JsonNode sub = s.body(submit(request("aSHA"), true).andExpect(status().isOk()));
        String ref = sub.get("referenceNo").asString();
        assertThat(ref).contains("/ENR/");
        assertThat(sub.get("childName").asString()).isEqualTo("Asha Mwinyi");
        assertThat(in(() -> jdbc.queryForObject("select count(*) from messages where template_code = 'ENROLMENT_RECEIVED' and phone like ?", Integer.class,
                "%" + phone.substring(1)))).isEqualTo(1);
        // bad input is refused with a plain reason
        submit(request("Asha").replace("\"sex\":\"F\"", "\"sex\":\"\""), false).andExpect(jsonPath("$.code").value("SEX_REQUIRED"));
        submit(request("Asha").replace(phone, "12345"), false).andExpect(jsonPath("$.code").value("PHONE_INVALID"));
        // b460: a file must be what it says: a web page sent as a PDF is refused
        var fake = multipart("/api/public/enrolment").file(new MockMultipartFile("request", "", "application/json", request("Asha").getBytes(StandardCharsets.UTF_8)))
                .file(new MockMultipartFile("birthCertificate", "cheti.pdf", "application/pdf", "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8)));
        s.call(fake, null, null).andExpect(jsonPath("$.code").value("DOCUMENT_TYPE"));

        // the parent checks it with the reference and the phone; another phone sees nothing
        s.call(get("/api/public/enrolment/status").param("reference", ref).param("phone", phone), null, null)
                .andExpect(jsonPath("$.status").value("SUBMITTED")).andExpect(jsonPath("$.childName").value("Asha Mwinyi"));
        s.call(get("/api/public/enrolment/status").param("reference", ref).param("phone", "0799 000 000"), null, null).andExpect(status().isNotFound());

        // the office: the list, the request with its document, an offer with an assessment date
        JsonNode list = s.body(s.call(get("/api/enrolment-requests").param("status", "SUBMITTED"), head, null));
        assertThat(list.size()).isEqualTo(1);
        long id = list.get(0).get("id").asLong();
        assertThat(list.get(0).get("documents").asInt()).isEqualTo(1);
        JsonNode d = s.body(s.call(get("/api/enrolment-requests/" + id), head, null));
        assertThat(d.get("previousCentreNo").asString()).isEqualTo("PS1604001");
        long doc = d.get("documents").get(0).get("id").asLong();
        s.call(get("/api/enrolment-requests/" + id + "/documents/" + doc), head, null).andExpect(status().isOk());
        s.call(post("/api/enrolment-requests/" + id + "/enrol"), head, null).andExpect(jsonPath("$.code").value("NOT_OFFERED"));
        s.call(post("/api/enrolment-requests/" + id + "/decision"), head, "{\"action\":\"DECLINE\",\"sms\":true}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        s.call(post("/api/enrolment-requests/" + id + "/decision"), head,
                "{\"action\":\"OFFER\",\"assessmentAt\":\"2027-01-09T09:00:00+03:00\",\"note\":\"Bring her latest report\",\"sms\":true}")
                .andExpect(jsonPath("$.status").value("OFFERED"));
        assertThat(in(() -> jdbc.queryForObject("select body from messages where template_code = 'ENROLMENT_OFFERED' and phone like ? order by id desc limit 1",
                String.class, "%" + phone.substring(1)))).contains("9 January 2027 at 09:00", "Bring her latest report");

        // enrolled: a pupil of the class, active, the parent and the other contact as guardians, the parent told by SMS
        // b460: the Enrolment Officer enrols; a second click makes no second pupil
        JsonNode e = s.body(s.call(post("/api/enrolment-requests/" + id + "/enrol"), s.staffToken("enrolling"), "{}").andExpect(status().isOk()));
        s.call(post("/api/enrolment-requests/" + id + "/enrol"), head, "{}").andExpect(jsonPath("$.code").value("NOT_OFFERED"));
        assertThat(e.get("status").asString()).isEqualTo("ENROLLED");
        long student = e.get("studentId").asLong();
        assertThat(e.get("registrationNo").asString()).isNotBlank();
        assertThat(in(() -> jdbc.queryForObject("select status || '|' || programme_id || '|' || next_of_kin_name from students where id = ?", String.class, student)))
                .isEqualTo("ACTIVE|" + inst.programmeId() + "|Juma Mwinyi");
        assertThat(in(() -> jdbc.queryForObject("select region || '|' || ward || '|' || street from students where id = ?", String.class, student)))
                .isEqualTo("Ruvuma|Mjini|Mfaranyaki");
        assertThat(in(() -> jdbc.queryForObject("select count(*) from guardian_links where student_id = ?", Integer.class, student))).isEqualTo(2);
        assertThat(in(() -> jdbc.queryForObject("select count(*) from messages where template_code = 'PUPIL_ENROLLED' and phone like ?", Integer.class,
                "%" + phone.substring(1)))).isEqualTo(1);
        s.call(post("/api/enrolment-requests/" + id + "/decision"), head, "{\"action\":\"WAITLIST\"}").andExpect(jsonPath("$.code").value("ALREADY_ENROLLED"));
        jdbc.update("update tenants set institution_type = 'COLLEGE' where id = ?", inst.tenant().getId());
    }

    /** b467 (N-2): the documents of a request that came to nothing go after 90 days; the request stays; an enrolled child's stay. */
    @Test
    void documentsOfRequestsThatCameToNothingAreRemovedAfterNinetyDays() throws Exception {
        String head = s.staffToken("head");
        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        s.call(put("/api/enrolment-requests/settings"), head, "{\"open\":true,\"academicYearId\":" + yearId + "}").andExpect(status().isOk());
        String old = s.body(submit(request("Asha"), true).andExpect(status().isOk())).get("referenceNo").asString();
        String recent = s.body(submit(request("Bahati"), true).andExpect(status().isOk())).get("referenceNo").asString();
        in(() -> jdbc.update("update enrolment_requests set status = 'DECLINED', decided_at = now() - interval '91 days' where reference_no = ?", old));
        in(() -> jdbc.update("update enrolment_requests set status = 'DECLINED', decided_at = now() - interval '89 days' where reference_no = ?", recent));
        assertThat((int) in(() -> service.removeLapsedDocuments())).isEqualTo(1);
        assertThat((int) in(() -> jdbc.queryForObject("""
                select count(*) from enrolment_request_documents d join enrolment_requests e on e.id = d.request_id where e.reference_no = ?""", Integer.class, old))).isZero();
        assertThat((int) in(() -> jdbc.queryForObject("""
                select count(*) from enrolment_request_documents d join enrolment_requests e on e.id = d.request_id where e.reference_no = ?""", Integer.class, recent))).isEqualTo(1);
        assertThat(in(() -> jdbc.queryForObject("select documents_removed_at is not null from enrolment_requests where reference_no = ?", Boolean.class, old))).isTrue();
        assertThat((int) in(() -> service.removeLapsedDocuments())).isZero();   // once only
    }
}
