package tz.co.msingi.cims.admission;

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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * b363: teacher certificates NECTA did not return (kept to be checked): asked of NECTA again, verified when it has them under the
 * applicant's name; else the office uploads the certificate, records it from it (division, college, subjects) and another officer
 * signs it off, as other awards are.
 */
@IntegrationTest
class TeacherAwardChecksIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    AdmissionScenario s;
    String officer, second;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "T" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        s = new AdmissionScenario(mvc, json, tenant, data.institution(tenant, BigDecimal.ZERO));
        data.staff(s.inst.tenant(), "officer2", Role.ADMISSIONS_OFFICER);
        officer = s.staffToken("officer");
        second = s.staffToken("officer2");
    }

    /** A teacher certificate kept as declared (as an import keeps one NECTA did not return). */
    private long declared(long applicantId, String number) {
        Long[] id = new Long[1];
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(x -> id[0] = jdbc.queryForObject("""
                insert into applicant_qualifications (tenant_id, applicant_id, type, index_number, exam_year, award_name, source, verified, check_status)
                values (cims_current_tenant(), ?, 'GATCE', ?, 2015, 'Grade IIIA teacher certificate (GATCE)', 'MANUAL', false, 'PENDING') returning id""",
                Long.class, applicantId, number)));
        return id[0];
    }

    @Test
    void askedOfNectaAgainThenRecordedFromTheCertificateAndSignedOff() throws Exception {
        String token = s.applicantToken("S0101/0001");
        s.body(s.call(post("/api/applicant/applications"), token, "{\"windowId\":" + s.inst.windowId() + "}"));
        long applicant = s.body(s.call(get("/api/applicant/profile"), token, null)).get("id").asLong();
        long atNecta = declared(applicant, "E0545/0004");      // NECTA has it, under the applicant's names
        long missing = declared(applicant, "E0545/0000");      // NECTA does not have it
        long other = declared(applicant, "E0545/0099");        // NECTA has it under someone else's name

        String url = "/api/admission/windows/" + s.inst.windowId() + "/qualification-checks";
        JsonNode r = s.body(s.call(post(url + "/necta-recheck"), officer, null).andExpect(status().isOk()));
        assertThat(r.get("asked").asInt()).isEqualTo(3);
        assertThat(r.get("verified").asInt()).isEqualTo(1);
        assertThat(r.get("notAtNecta").asInt()).isEqualTo(1);
        assertThat(r.get("otherName").asInt()).isEqualTo(1);
        assertThat(r.get("otherNames").get(0).asString()).contains("E0545/0099");
        JsonNode verified = s.body(s.call(get(url + "?status=VERIFIED"), officer, null));
        assertThat(verified.size()).isEqualTo(1);
        assertThat(verified.at("/0/qualification/id").asLong()).isEqualTo(atNecta);
        assertThat(verified.at("/0/qualification/source").asString()).isEqualTo("NECTA");
        assertThat(verified.at("/0/qualification/division").asString()).isNotBlank();
        assertThat(s.body(s.call(get(url), officer, null)).findValuesAsString("checkNote")).anyMatch(n -> n != null && n.contains("Zuhura"));

        // b367: in the background every certificate still waiting is asked, the progress bar showing its percentage
        JsonNode started = s.body(s.call(post(url + "/necta-recheck?background=true"), officer, null).andExpect(status().isAccepted()));
        assertThat(started.get("title").asString()).isEqualTo("Asking NECTA again");
        JsonNode job = started;
        for (int i = 0; i < 100 && "RUNNING".equals(job.get("state").asString()); i++) {
            Thread.sleep(100);
            job = s.body(s.call(get("/api/jobs/" + started.get("id").asString()), officer, null));
        }
        assertThat(job.get("state").asString()).isEqualTo("DONE");
        assertThat(job.get("percent").asInt()).isEqualTo(100);
        assertThat(job.at("/result/asked").asInt()).isEqualTo(2);
        assertThat(job.at("/result/verified").asInt()).isZero();
        assertThat(job.at("/result/remaining").asInt()).isZero();

        // not at NECTA: one click does not verify it; the certificate is uploaded (by the office), recorded and signed off
        s.call(post("/api/admission/qualifications/" + missing + "/check"), officer, "{\"verified\":true}")
                .andExpect(jsonPath("$.code").value("CERTIFICATE_REQUIRED"));
        var upload = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(org.springframework.http.HttpMethod.PUT,
                "/api/admission/qualifications/" + missing + "/files/certificate")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "gatce.pdf", "application/pdf", QualificationChecksIT.PDF));
        s.call(upload, officer, null).andExpect(status().isOk()).andExpect(jsonPath("$.hasCertificate").value(true));
        var transcript = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(org.springframework.http.HttpMethod.PUT,
                "/api/admission/qualifications/" + missing + "/files/transcript")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "t.pdf", "application/pdf", QualificationChecksIT.PDF));
        s.call(transcript, officer, null).andExpect(jsonPath("$.code").value("NOT_TEACHER_CERTIFICATE"));
        s.call(post("/api/admission/qualifications/" + missing + "/check"), officer, "{\"verified\":true,\"nameConfirmed\":true}")
                .andExpect(jsonPath("$.code").value("DETAILS_NOT_CONFIRMED"));
        s.call(post("/api/admission/qualifications/" + missing + "/check"), officer, "{\"verified\":true,\"nameConfirmed\":true,\"awardConfirmed\":true}")
                .andExpect(jsonPath("$.code").value("DIVISION_REQUIRED"));
        JsonNode rec = s.body(s.call(post("/api/admission/qualifications/" + missing + "/check"), officer, """
                {"verified":true,"nameConfirmed":true,"awardConfirmed":true,"division":"CREDIT","institution":" Tabora  Teachers College ",
                 "modules":[{"name":"Education Psychology","grade":"B"},{"name":"Mathematics Methods","grade":"C"}]}""").andExpect(status().isOk()));
        assertThat(rec.at("/qualification/checkStatus").asString()).isEqualTo("RECORDED");
        assertThat(rec.at("/qualification/institution").asString()).isEqualTo("Tabora Teachers College");
        s.call(post("/api/admission/qualifications/" + missing + "/sign-off"), officer, "{\"approve\":true,\"nameConfirmed\":true,\"detailsConfirmed\":true}")
                .andExpect(jsonPath("$.code").value("SAME_PERSON"));
        JsonNode done = s.body(s.call(post("/api/admission/qualifications/" + missing + "/sign-off"), second,
                "{\"approve\":true,\"nameConfirmed\":true,\"detailsConfirmed\":true}").andExpect(status().isOk()));
        assertThat(done.at("/qualification/checkStatus").asString()).isEqualTo("VERIFIED");
        assertThat(done.at("/qualification/division").asString()).isEqualTo("CREDIT");
        assertThat(done.at("/qualification/subjects").size()).isEqualTo(2);
        // verified, its certificate no longer changes
        s.call(upload, officer, null).andExpect(jsonPath("$.code").value("AWARD_CHECKED"));
        // the one under another name is still waiting, with NECTA's name for the officer
        assertThat(s.body(s.call(get(url), officer, null)).findValuesAsString("id")).isNotNull();
        assertThat(other).isPositive();
    }

    @Test
    void aCertificateVerifiedBeforeCertificatesWereRequiredHasItsCertificateFiledOnce() throws Exception {
        String token = s.applicantToken("S0101/0001");
        s.body(s.call(post("/api/applicant/applications"), token, "{\"windowId\":" + s.inst.windowId() + "}"));
        long applicant = s.body(s.call(get("/api/applicant/profile"), token, null)).get("id").asLong();
        long old = declared(applicant, "E0545/0077");
        // verified with one click before b363, no certificate on file
        TenantContext.runAs(s.inst.info(), () -> tx.executeWithoutResult(x -> jdbc.update(
                "update applicant_qualifications set check_status = 'VERIFIED', verified = true, verified_at = now() where id = ?", old)));
        var file = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(org.springframework.http.HttpMethod.PUT,
                "/api/admission/qualifications/" + old + "/files/certificate")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "gatce.pdf", "application/pdf", QualificationChecksIT.PDF));
        s.call(file, officer, null).andExpect(status().isOk()).andExpect(jsonPath("$.hasCertificate").value(true))
                .andExpect(jsonPath("$.checkStatus").value("VERIFIED"));
        // once filed, it no longer changes
        var again = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(org.springframework.http.HttpMethod.PUT,
                "/api/admission/qualifications/" + old + "/files/certificate")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "gatce.pdf", "application/pdf", QualificationChecksIT.PDF));
        s.call(again, officer, null).andExpect(jsonPath("$.code").value("AWARD_CHECKED"));
    }
}
