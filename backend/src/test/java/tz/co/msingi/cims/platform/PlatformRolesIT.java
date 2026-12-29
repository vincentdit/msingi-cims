package tz.co.msingi.cims.platform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.console.auth.PlatformRole;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.support.IntegrationTest;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b430: Msingi's platform roles, and managing platform accounts (edit, unlock, sign out, activity, own profile, mails). */
@IntegrationTest
class PlatformRolesIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired tz.co.msingi.cims.platform.security.SessionGuard guard;

    String s;
    String admin;

    @BeforeEach
    void setUp() throws Exception {
        s = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        account("adm" + s, PlatformRole.ADMINISTRATOR);
        admin = token("adm" + s);
    }

    @Test
    void eachRoleReachesOnlyItsPartOfTheConsole() throws Exception {
        account("sup" + s, PlatformRole.SUPPORT);
        account("fin" + s, PlatformRole.FINANCE);
        account("view" + s, PlatformRole.VIEWER);
        String support = token("sup" + s), finance = token("fin" + s), viewer = token("view" + s);

        // everyone: the overview, the executive dashboard, their own account
        for (String t : new String[] {admin, support, finance, viewer}) {
            call(get("/api/platform/overview"), t, null).andExpect(status().isOk());
            call(get("/api/platform/executive"), t, null).andExpect(status().isOk());
            call(get("/api/platform/auth/profile"), t, null).andExpect(status().isOk());
        }
        // institutions: seen by support and finance, not by a viewer; changed by support only
        call(get("/api/platform/institutions"), support, null).andExpect(status().isOk());
        call(get("/api/platform/institutions"), finance, null).andExpect(status().isOk());
        call(get("/api/platform/institutions"), viewer, null).andExpect(status().isForbidden());
        call(post("/api/platform/groups"), finance, "{\"name\":\"x\"}").andExpect(status().isForbidden());
        // helpdesk and SMS: support, not finance
        call(get("/api/platform/support/tickets"), support, null).andExpect(status().isOk());
        call(get("/api/platform/support/tickets"), finance, null).andExpect(status().isForbidden());
        call(get("/api/platform/sms/sender-names"), finance, null).andExpect(status().isForbidden());
        // billing: finance, not support
        call(get("/api/platform/billing/overview"), finance, null).andExpect(status().isOk());
        call(get("/api/platform/billing/overview"), support, null).andExpect(status().isForbidden());
        // bank credentials, platform users and the audit trail: administrators only
        call(put("/api/platform/billing/crdb"), finance, "{}").andExpect(status().isForbidden());
        call(get("/api/platform/users"), support, null).andExpect(status().isForbidden());
        call(get("/api/platform/users"), finance, null).andExpect(status().isForbidden());
        call(get("/api/platform/audit"), viewer, null).andExpect(status().isForbidden());
        call(get("/api/platform/users"), admin, null).andExpect(status().isOk());
        call(get("/api/platform/audit"), admin, null).andExpect(status().isOk());
        // a viewer changes nothing on the executive dashboard
        call(post("/api/platform/executive/briefing/send"), viewer, null).andExpect(status().isForbidden());

        JsonNode me = body(call(get("/api/platform/auth/me"), finance, null).andExpect(status().isOk()));
        assertThat(me.get("role").asString()).isEqualTo("FINANCE");
        assertThat(me.get("authorities").toString()).contains("PLATFORM_FINANCE").doesNotContain("PLATFORM_ADMIN");
    }

    @Test
    void aNewRoleEndsTheSessionsAndNobodyChangesTheirOwn() throws Exception {
        JsonNode created = body(call(post("/api/platform/users"), admin,
                "{\"username\":\"new" + s + "\",\"fullName\":\"Asha Kweka\"}").andExpect(status().isOk()));
        long id = created.at("/user/id").asLong();
        assertThat(created.at("/user/role").asString()).isEqualTo("VIEWER"); // the least, unless chosen
        account("rol" + s, PlatformRole.VIEWER);
        String old = token("rol" + s);
        long rol = platformUsers.findByUsernameIgnoreCase("rol" + s).orElseThrow().getId();
        call(put("/api/platform/users/" + rol), admin, "{\"fullName\":\"Platform rol\",\"role\":\"FINANCE\",\"receivesBriefing\":true,\"receivesAlerts\":true}")
                .andExpect(status().isOk());
        call(get("/api/platform/overview"), old, null).andExpect(status().isUnauthorized());
        call(get("/api/platform/billing/overview"), token("rol" + s), null).andExpect(status().isOk());

        JsonNode updated = body(call(put("/api/platform/users/" + id), admin,
                "{\"fullName\":\"Asha Kweka\",\"email\":\"asha@msingi.co.tz\",\"phone\":\"0754000333\",\"role\":\"SUPPORT\",\"receivesBriefing\":false,\"receivesAlerts\":true}")
                .andExpect(status().isOk()));
        assertThat(updated.get("role").asString()).isEqualTo("SUPPORT");
        assertThat(updated.get("email").asString()).isEqualTo("asha@msingi.co.tz");
        assertThat(updated.get("receivesBriefing").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select details->>'role' from platform_audit_logs where action = 'PLATFORM_USER_UPDATED' and entity_id = ? order by id desc limit 1",
                String.class, id)).isEqualTo("VIEWER → SUPPORT");

        long me = body(call(get("/api/platform/auth/me"), admin, null)).get("id").asLong();
        call(put("/api/platform/users/" + me), admin,
                "{\"fullName\":\"Platform adm\",\"role\":\"VIEWER\",\"receivesBriefing\":true,\"receivesAlerts\":true}")
                .andExpect(jsonPath("$.code").value("OWN_ROLE"));
        call(put("/api/platform/users/" + id), admin,
                "{\"fullName\":\"Asha Kweka\",\"role\":\"OWNER\",\"receivesBriefing\":true,\"receivesAlerts\":true}")
                .andExpect(jsonPath("$.code").value("UNKNOWN_ROLE"));
    }

    @Test
    void lockedAccountsAreUnlockedAndSessionsEndedByAnAdministrator() throws Exception {
        account("lock" + s, PlatformRole.SUPPORT);
        String before = token("lock" + s);
        long id = platformUsers.findByUsernameIgnoreCase("lock" + s).orElseThrow().getId();

        call(post("/api/platform/users/" + id + "/unlock"), admin, null).andExpect(jsonPath("$.code").value("NOT_LOCKED"));
        call(post("/api/platform/users/" + id + "/sign-out"), admin, null).andExpect(status().isOk());
        call(get("/api/platform/overview"), before, null).andExpect(status().isUnauthorized());

        for (int i = 0; i < 5; i++) {
            call(post("/api/platform/auth/login"), null, "{\"username\":\"lock" + s + "\",\"password\":\"Wrong@2026x\"}");
        }
        assertThat(platformUsers.findById(id).orElseThrow().getStatus()).isEqualTo(PlatformUser.Status.LOCKED);
        call(post("/api/platform/users/" + id + "/unlock"), admin, null).andExpect(jsonPath("$.status").value("ACTIVE"));
        token("lock" + s); // their own password works again

        JsonNode activity = body(call(get("/api/platform/users/" + id + "/activity?q=failed"), admin, null).andExpect(status().isOk()));
        assertThat(activity.get("totalElements").asLong()).isGreaterThanOrEqualTo(5);
        for (JsonNode e : activity.get("content")) assertThat(e.get("action").asString()).isIn("LOGIN_FAILED", "ACCOUNT_LOCKED");
        call(get("/api/platform/users/" + id + "/activity"), before, null).andExpect(status().isUnauthorized());
    }

    @Test
    void eachPersonKeepsTheirOwnDetailsAndChoosesTheirMails() throws Exception {
        account("own" + s, PlatformRole.VIEWER);
        String viewer = token("own" + s);
        JsonNode p = body(call(put("/api/platform/auth/profile"), viewer,
                "{\"fullName\":\"Juma Own\",\"email\":\"juma" + s + "@msingi.co.tz\",\"phone\":\"\",\"receivesBriefing\":false,\"receivesAlerts\":false}")
                .andExpect(status().isOk()));
        assertThat(p.get("fullName").asString()).isEqualTo("Juma Own");
        assertThat(p.get("role").asString()).isEqualTo("VIEWER"); // the profile cannot change the role
        call(get("/api/platform/users"), viewer, null).andExpect(status().isForbidden());

        // b430: the briefing and the alerts leave out someone who turned them off
        JsonNode briefing = body(call(get("/api/platform/executive/briefing"), admin, null).andExpect(status().isOk()));
        assertThat(briefing.toString()).doesNotContain("juma" + s + "@msingi.co.tz");
        call(put("/api/platform/auth/profile"), viewer,
                "{\"fullName\":\"Juma Own\",\"email\":\"juma" + s + "@msingi.co.tz\",\"receivesBriefing\":true,\"receivesAlerts\":false}")
                .andExpect(status().isOk());
        briefing = body(call(get("/api/platform/executive/briefing"), admin, null).andExpect(status().isOk()));
        assertThat(briefing.toString()).contains("juma" + s + "@msingi.co.tz");

        JsonNode mine = body(call(get("/api/platform/auth/activity"), viewer, null).andExpect(status().isOk()));
        assertThat(mine.toString()).contains("PLATFORM_PROFILE_UPDATED");
    }

    // ---- helpers

    void account(String username, PlatformRole role) {
        tx.executeWithoutResult(t -> {
            PlatformUser u = new PlatformUser();
            u.setUsername(username);
            u.setFullName("Platform " + username);
            u.setPasswordHash(encoder.encode("Ops@2026x"));
            u.setMustChangePassword(false);
            u.setPlatformRole(role);
            platformUsers.save(u);
            // another test class's context may have emptied the table, so this id can be one the session cache still remembers
            guard.evictPlatform(u.getId());
        });
    }

    String token(String username) throws Exception {
        return signIn(username, "Ops@2026x");
    }

    String signIn(String username, String password) throws Exception {
        Thread.sleep(2); // a session ended in the same millisecond would end this one too
        return body(call(post("/api/platform/auth/login"), null, "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk())).get("accessToken").asString();
    }

    ResultActions call(AbstractMockHttpServletRequestBuilder<?> req, String token, String body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** b483: one person can hold several roles; an administrator holds that role alone, and Viewer goes when another role covers it. */
    @Test
    void anAccountCanHoldMoreThanOneRole() throws Exception {
        JsonNode created = body(call(post("/api/platform/users"), admin,
                "{\"username\":\"two" + s + "\",\"fullName\":\"Neema Two\",\"roles\":[\"FINANCE\",\"SUPPORT\",\"VIEWER\"]}").andExpect(status().isOk()));
        long id = created.at("/user/id").asLong();
        assertThat(created.at("/user/role").asString()).isEqualTo("SUPPORT");
        assertThat(created.at("/user/roles").toString()).isEqualTo("[\"SUPPORT\",\"FINANCE\"]");
        assertThat(created.at("/user/roleLabel").asString()).isEqualTo("Support + Finance");
        tx.executeWithoutResult(t -> {
            PlatformUser u = platformUsers.findByUsernameIgnoreCase("two" + s).orElseThrow();
            u.setPasswordHash(encoder.encode("Ops@2026x"));
            u.setMustChangePassword(false);
            platformUsers.save(u);
        });
        String both = token("two" + s);
        call(get("/api/platform/billing/overview"), both, null).andExpect(status().isOk());
        call(get("/api/platform/support/tickets"), both, null).andExpect(status().isOk());
        call(get("/api/platform/users"), both, null).andExpect(status().isForbidden());
        JsonNode me = body(call(get("/api/platform/auth/me"), both, null));
        assertThat(me.get("authorities").toString()).contains("PLATFORM_FINANCE", "PLATFORM_SUPPORT").doesNotContain("PLATFORM_ADMIN");
        assertThat(jdbc.queryForObject("select count(*) from platform_users where id = ? and (platform_role in ('ADMINISTRATOR', 'FINANCE') or extra_roles like '%FINANCE%')",
                Integer.class, id)).isEqualTo(1);

        // an update without roles keeps them; with Administrator, that role alone
        JsonNode kept = body(call(put("/api/platform/users/" + id), admin,
                "{\"fullName\":\"Neema Two\",\"receivesBriefing\":true,\"receivesAlerts\":true}").andExpect(status().isOk()));
        assertThat(kept.get("roles").toString()).isEqualTo("[\"SUPPORT\",\"FINANCE\"]");
        JsonNode adm = body(call(put("/api/platform/users/" + id), admin,
                "{\"fullName\":\"Neema Two\",\"roles\":[\"ADMINISTRATOR\",\"FINANCE\"],\"receivesBriefing\":true,\"receivesAlerts\":true}").andExpect(status().isOk()));
        assertThat(adm.get("roles").toString()).isEqualTo("[\"ADMINISTRATOR\"]");
        assertThat(jdbc.queryForObject("select details->>'role' from platform_audit_logs where action = 'PLATFORM_USER_UPDATED' and entity_id = ? order by id desc limit 1",
                String.class, id)).isEqualTo("SUPPORT,FINANCE → ADMINISTRATOR");
    }
}
