package tz.co.msingi.cims.suggestions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b155: suggestions from staff (and students and families) to management, and from executives to Msingi. */
@IntegrationTest
class SuggestionIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TransactionTemplate tx;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;

    AdmissionScenario s;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "G" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "principal", Role.PRINCIPAL);
        data.staff(inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
    }

    @Test
    void staffSuggestManagementAnswersAndExecutivesSuggestToMsingi() throws Exception {
        String principal = s.staffToken("principal"), viewer = s.staffToken("viewer"), lecturer = s.staffToken("lecturer");
        // a lecturer suggests, not named
        s.call(post("/api/suggestions"), lecturer, "{\"category\":\"NOPE\",\"subject\":\"Library hours\",\"body\":\"Open the library until 22:00 in exam weeks.\"}")
                .andExpect(jsonPath("$.code").value("INVALID_CATEGORY"));
        JsonNode sent = s.body(s.call(post("/api/suggestions"), lecturer,
                "{\"category\":\"FACILITIES\",\"subject\":\"Library hours\",\"body\":\"Open the library until 22:00 in exam weeks.\",\"anonymous\":true}")
                .andExpect(status().isOk()));
        assertThat(sent.get("refNo").asString()).startsWith("SG-");
        assertThat(sent.get("fromName").asString()).isEqualTo("Staff lecturer");   // the sender sees their own name
        long id = sent.get("id").asLong();
        // an applicant is not one of the college's people yet
        s.call(post("/api/suggestions"), s.applicantToken(), "{\"category\":\"OTHER\",\"subject\":\"Hello\",\"body\":\"A suggestion from an applicant.\"}")
                .andExpect(jsonPath("$.code").value("NOT_ALLOWED"));

        // management's inbox: not named, waiting, and in the executive's Needs attention
        s.call(get("/api/executive/suggestions"), lecturer, null).andExpect(status().isForbidden());
        JsonNode inbox = s.body(s.call(get("/api/executive/suggestions"), viewer, null).andExpect(status().isOk()));
        assertThat(inbox.at("/rows/0/fromName").asString()).isEqualTo("Not named");
        assertThat(inbox.at("/counts/NEW").asLong()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/executive"), principal, null)).get("attention").toString()).contains("SUGGESTIONS");

        // only the Principal (or the administrator) answers
        s.call(put("/api/executive/suggestions/" + id), viewer, "{\"status\":\"ANSWERED\",\"response\":\"Yes\"}").andExpect(status().isForbidden());
        s.call(put("/api/executive/suggestions/" + id), principal, "{\"status\":\"ANSWERED\"}").andExpect(jsonPath("$.code").value("ANSWER_REQUIRED"));
        s.call(put("/api/executive/suggestions/" + id), principal, "{\"status\":\"ANSWERED\",\"response\":\"Agreed: from next semester the library opens until 22:00 in exam weeks.\"}")
                .andExpect(jsonPath("$.status").value("ANSWERED"));
        JsonNode mine = s.body(s.call(get("/api/suggestions/mine"), lecturer, null));
        assertThat(mine.get(0).get("response").asString()).startsWith("Agreed");
        assertThat(mine.get(0).get("respondedByName").asString()).isEqualTo("Staff principal");
        assertThat(s.body(s.call(get("/api/executive"), principal, null)).get("attention").toString()).doesNotContain("SUGGESTIONS");

        // executives suggest to Msingi; Msingi answers in the platform console
        s.call(post("/api/executive/suggestions-to-msingi"), lecturer, "{\"category\":\"FEATURE\",\"subject\":\"Group view\",\"body\":\"Show all our colleges on one page.\"}")
                .andExpect(status().isForbidden());
        s.call(post("/api/executive/suggestions-to-msingi"), principal, "{\"category\":\"FACILITIES\",\"subject\":\"Group view\",\"body\":\"Show all our colleges on one page.\"}")
                .andExpect(jsonPath("$.code").value("INVALID_CATEGORY"));
        long toMsingi = s.body(s.call(post("/api/executive/suggestions-to-msingi"), principal,
                "{\"category\":\"FEATURE\",\"subject\":\"Group view\",\"body\":\"Show all our colleges on one page.\"}").andExpect(status().isOk())).get("id").asLong();
        assertThat(s.body(s.call(get("/api/executive/suggestions"), principal, null)).get("rows")).hasSize(1);   // not in management's inbox

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        tx.executeWithoutResult(x -> {
            PlatformUser u = new PlatformUser();
            u.setUsername("sug" + suffix);
            u.setFullName("Msingi " + suffix);
            u.setEmail("sug" + suffix + "@msingi.co.tz");
            u.setPasswordHash(encoder.encode("Sug@2026x"));
            u.setMustChangePassword(false);
            platformUsers.save(u);
        });
        String platform = s.body(mvc.perform(post("/api/platform/auth/login").contentType("application/json")
                .content("{\"username\":\"sug" + suffix + "\",\"password\":\"Sug@2026x\"}"))).get("accessToken").asString();
        JsonNode m = s.body(mvc.perform(get("/api/platform/suggestions").header("Authorization", "Bearer " + platform)).andExpect(status().isOk()));
        assertThat(m.get("rows").toString()).contains("Group view").contains(s.tenant);
        mvc.perform(put("/api/platform/suggestions/" + toMsingi).header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"status\":\"ANSWERED\",\"response\":\"Planned for the next release.\"}")).andExpect(status().isOk());
        JsonNode back = s.body(s.call(get("/api/executive/suggestions-to-msingi"), viewer, null).andExpect(status().isOk()));
        assertThat(back.get(0).get("response").asString()).isEqualTo("Planned for the next release.");
        assertThat(back.get(0).get("respondedByName").asString()).startsWith("Msingi Technologies");
    }
}
