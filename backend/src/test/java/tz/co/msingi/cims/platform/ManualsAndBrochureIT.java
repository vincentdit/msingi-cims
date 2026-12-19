package tz.co.msingi.cims.platform;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b350: the admission brochure written from the college's data, and each reader's user manual. */
@IntegrationTest
class ManualsAndBrochureIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d).replaceAll("\\s+", " ");
        }
    }

    private byte[] pub(String tenant, String path) throws Exception {
        return mvc.perform(get(path).header("X-Tenant", tenant)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    @Test
    void theBrochureIsWrittenFromTheWindowAndTheManualsFollowTheReader() throws Exception {
        String tenant = "W" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.TEN);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        AdmissionScenario s = new AdmissionScenario(mvc, json, tenant, inst);
        String officer = s.staffToken("officer"), lecturer = s.staffToken("lecturer"), bursar = s.staffToken("bursar");

        // what CIMS does not hold is set once; the rest comes from the window and its programmes
        s.call(put("/api/admission/brochure"), lecturer, "{\"aboutSw\":\"x\"}").andExpect(status().isForbidden());
        s.call(put("/api/admission/brochure"), officer, """
                {"aboutSw":"Chuo chetu kipo mjini.","aboutEn":"Our college is in town.","address":"P.O. Box 1036, Songea"}""")
                .andExpect(status().isOk()).andExpect(jsonPath("$.address").value("P.O. Box 1036, Songea"));
        String sw = text(pub(tenant, "/api/public/brochure.pdf?lang=sw"));
        assertThat(sw).contains("Kozi zinazotolewa", "Sifa za kujiunga", "Chuo chetu kipo mjini.", "P.O. Box 1036, Songea", "OMBA SASA MTANDAONI");
        String en = text(pub(tenant, "/api/public/brochure.pdf?lang=en"));
        assertThat(en).contains("Programmes on offer", "Entry requirements", "Our college is in town.", "APPLY ONLINE NOW");
        String win = text(s.call(get("/api/admission/windows/" + inst.windowId() + "/brochure.pdf?lang=en"), officer, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(win).contains("Programmes on offer");

        // the applicant's and the student's manuals, for anyone
        assertThat(text(pub(tenant, "/api/public/manuals/applicant.pdf"))).contains("User manual for applicants", "Applicants: Applying Online")
                .doesNotContain("Students: The Student Portal");
        assertThat(text(pub(tenant, "/api/public/manuals/student.pdf"))).contains("User manual for students", "Students: The Student Portal")
                .doesNotContain("Applicants: Applying Online");
        // staff: the chapters of their own roles; only the administrator prints others'
        String lect = text(s.call(get("/api/staff/manual.pdf"), lecturer, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(lect).contains("5. Staff: Common Features", "12. Lecturer / Tutor").doesNotContain("15. Bursar / Finance Manager");
        String burs = text(s.call(get("/api/staff/manual.pdf"), bursar, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(burs).contains("15. Bursar / Finance Manager", "26. Payroll").doesNotContain("12. Lecturer / Tutor");
        s.call(get("/api/staff/manual.pdf?all=true"), lecturer, null).andExpect(jsonPath("$.code").value("NOT_ALLOWED"));
    }
}
