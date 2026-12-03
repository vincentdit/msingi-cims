package tz.co.msingi.cims.executive;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b156: a group of colleges, set up by Msingi, seen side by side by the Group executive. */
@IntegrationTest
class GroupIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired TransactionTemplate tx;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;

    @Test
    void msingiGroupsCollegesAndTheGroupExecutiveSeesThemSideBySide() throws Exception {
        String a = "H" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), b = "H" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
                c = "H" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution ia = data.institution(a, BigDecimal.ZERO), ib = data.institution(b, BigDecimal.ZERO), ic = data.institution(c, BigDecimal.ZERO);
        data.staff(ia.tenant(), "owner", Role.GROUP_EXECUTIVE);
        data.staff(ia.tenant(), "principal", Role.PRINCIPAL);
        AdmissionScenario sa = new AdmissionScenario(mvc, json, a, ia);
        String owner = sa.staffToken("owner"), principal = sa.staffToken("principal");

        // not in a group yet; only the Group executive opens the group view
        sa.call(get("/api/executive/group"), owner, null).andExpect(jsonPath("$.code").value("NO_GROUP"));
        sa.call(get("/api/executive/group"), principal, null).andExpect(status().isForbidden());
        sa.call(get("/api/executive"), owner, null).andExpect(status().isOk());   // and all that Management sees

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        tx.executeWithoutResult(x -> {
            PlatformUser u = new PlatformUser();
            u.setUsername("grp" + suffix);
            u.setFullName("Msingi " + suffix);
            u.setEmail("grp" + suffix + "@msingi.co.tz");
            u.setPasswordHash(encoder.encode("Grp@2026x"));
            u.setMustChangePassword(false);
            platformUsers.save(u);
        });
        String platform = sa.body(mvc.perform(post("/api/platform/auth/login").contentType("application/json")
                .content("{\"username\":\"grp" + suffix + "\",\"password\":\"Grp@2026x\"}"))).get("accessToken").asString();
        long ta = ia.tenant().getId(), tb = ib.tenant().getId(), tc = ic.tenant().getId();
        mvc.perform(post("/api/platform/groups").header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"name\":\"Group " + suffix + "\",\"tenantIds\":[" + ta + "]}")).andExpect(jsonPath("$.code").value("TWO_COLLEGES"));
        JsonNode g = sa.body(mvc.perform(post("/api/platform/groups").header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"name\":\"Group " + suffix + "\",\"tenantIds\":[" + ta + "," + tb + "]}")).andExpect(status().isOk()));
        assertThat(g.get("members")).hasSize(2);
        long gid = g.get("id").asLong();
        // a college is in one group at most
        mvc.perform(post("/api/platform/groups").header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"name\":\"Other " + suffix + "\",\"tenantIds\":[" + tb + "," + tc + "]}")).andExpect(jsonPath("$.code").value("IN_ANOTHER_GROUP"));
        sa.call(get("/api/platform/groups"), owner, null).andExpect(status().is4xxClientError());   // platform console only

        JsonNode view = sa.body(sa.call(get("/api/executive/group"), owner, null).andExpect(status().isOk()));
        assertThat(view.get("name").asString()).isEqualTo("Group " + suffix);
        assertThat(view.get("colleges")).hasSize(2);
        assertThat(view.get("colleges").findValuesAsString("code")).containsExactlyInAnyOrder(a, b);
        for (JsonNode col : view.get("colleges")) {
            assertThat(col.get("kpis")).hasSize(ExecutiveService.KPIS.size());
            assertThat(col.get("current").asBoolean()).isEqualTo(col.get("code").asString().equals(a));
            assertThat(col.get("attention").toString()).doesNotContain("APPROVALS");
        }
        assertThat(view.get("totals").has("STUDENTS")).isTrue();

        // Msingi adds the third college, then removes the group
        mvc.perform(put("/api/platform/groups/" + gid).header("Authorization", "Bearer " + platform).contentType("application/json")
                .content("{\"name\":\"Group " + suffix + "\",\"tenantIds\":[" + ta + "," + tb + "," + tc + "]}")).andExpect(jsonPath("$.members.length()").value(3));
        assertThat(sa.body(sa.call(get("/api/executive/group"), owner, null)).get("colleges")).hasSize(3);
        mvc.perform(delete("/api/platform/groups/" + gid).header("Authorization", "Bearer " + platform)).andExpect(status().isOk());
        sa.call(get("/api/executive/group"), owner, null).andExpect(jsonPath("$.code").value("NO_GROUP"));
    }
}
