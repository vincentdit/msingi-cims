package tz.co.msingi.cims.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.platform.security.mfa.Totp;
import tz.co.msingi.cims.support.IntegrationTest;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * b376 (security assessment H-2): the platform console needs an authenticator app. A new account may only set one up; after
 * that every sign-in asks for a code (or a single-use recovery code); wrong codes count towards the lock-out even when the
 * password is typed again; another administrator can reset a lost app.
 */
@IntegrationTest
@TestPropertySource(properties = "cims.security.platform-mfa-required=true")
class PlatformMfaIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PlatformUserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;

    String name;

    @BeforeEach
    void setUp() {
        name = "mfa" + UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        account(name);
    }

    @Test
    void aNewAccountMaySetUpItsAppOnlyThenSignsInWithACode() throws Exception {
        JsonNode first = login(name).andExpect(status().isOk()).andReturn().getResponse().getContentAsString().transform(this::read);
        assertThat(first.get("user").get("mfaSetupRequired").asBoolean()).isTrue();
        String limited = first.get("accessToken").asString();

        // nothing but the set-up until the app is on
        call(get("/api/platform/users"), limited, null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MFA_SETUP_REQUIRED"));
        call(get("/api/platform/auth/mfa"), limited, null).andExpect(status().isOk()).andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.enabled").value(false));

        String secret = read(call(post("/api/platform/auth/mfa/setup"), limited, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("secret").asString();
        call(post("/api/platform/auth/mfa/enable"), limited, "{\"code\":\"000000\"}".replace("000000", wrong(secret)))
                .andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").value("MFA_CODE_WRONG"));
        JsonNode on = read(call(post("/api/platform/auth/mfa/enable"), limited, "{\"code\":\"" + code(secret) + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(on.get("recoveryCodes").size()).isEqualTo(10);
        String full = on.get("token").get("accessToken").asString();
        call(get("/api/platform/users"), full, null).andExpect(status().isOk());

        // the next sign-in: the password earns only the challenge
        JsonNode second = read(login(name).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(second.get("accessToken") == null || second.get("accessToken").isNull()).isTrue();   // empty fields are left out
        String challenge = second.get("mfa").get("challenge").asString();
        verify(challenge, wrong(secret)).andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").value("MFA_CODE_WRONG"));
        verify(challenge.substring(0, challenge.length() - 2) + "xx", code(secret)).andExpect(jsonPath("$.code").value("MFA_CHALLENGE_EXPIRED"));
        String token = read(verify(challenge, code(secret)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("accessToken").asString();
        call(get("/api/platform/users"), token, null).andExpect(status().isOk());

        // a recovery code works once
        String recovery = on.get("recoveryCodes").get(0).asString();
        String c2 = read(login(name).andReturn().getResponse().getContentAsString()).get("mfa").get("challenge").asString();
        verify(c2, recovery).andExpect(status().isOk());
        String c3 = read(login(name).andReturn().getResponse().getContentAsString()).get("mfa").get("challenge").asString();
        verify(c3, recovery).andExpect(status().is4xxClientError());
    }

    @Test
    void wrongCodesLockTheAccountEvenWhenThePasswordIsTypedAgain() throws Exception {
        String secret = turnOn(name);
        for (int i = 0; i < 5; i++) {
            String c = read(login(name).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("mfa").get("challenge").asString();
            verify(c, wrong(secret)).andExpect(status().is4xxClientError());
        }
        login(name).andExpect(status().is4xxClientError());
        assertThat(users.findByUsernameIgnoreCase(name).orElseThrow().getStatus()).isEqualTo(PlatformUser.Status.LOCKED);
    }

    @Test
    void anotherAdministratorResetsALostAppAndTheOldSessionsEnd() throws Exception {
        String secret = turnOn(name);
        String c = read(login(name).andReturn().getResponse().getContentAsString()).get("mfa").get("challenge").asString();
        String token = read(verify(c, code(secret)).andReturn().getResponse().getContentAsString()).get("accessToken").asString();

        String colleague = name + "b";
        account(colleague);
        String other = turnOn(colleague);
        String oc = read(login(colleague).andReturn().getResponse().getContentAsString()).get("mfa").get("challenge").asString();
        String otherToken = read(verify(oc, code(other)).andReturn().getResponse().getContentAsString()).get("accessToken").asString();

        Long id = users.findByUsernameIgnoreCase(name).orElseThrow().getId();
        call(post("/api/platform/users/" + id + "/mfa/reset"), token, null).andExpect(status().is4xxClientError());   // not one's own
        call(post("/api/platform/users/" + id + "/mfa/reset"), otherToken, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaEnabled").value(false));
        call(get("/api/platform/users"), token, null).andExpect(status().isUnauthorized());
        JsonNode again = read(login(name).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(again.get("user").get("mfaSetupRequired").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------------ helpers

    private void account(String username) {
        tx.executeWithoutResult(s -> {
            PlatformUser u = new PlatformUser();
            u.setUsername(username);
            u.setFullName("Platform " + username);
            u.setPasswordHash(encoder.encode("Ops@2026x"));
            u.setMustChangePassword(false);
            users.save(u);
        });
    }

    /** Signs in once and turns the app on; returns its secret. */
    private String turnOn(String username) throws Exception {
        String limited = read(login(username).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
        String secret = read(call(post("/api/platform/auth/mfa/setup"), limited, null).andReturn().getResponse().getContentAsString()).get("secret").asString();
        call(post("/api/platform/auth/mfa/enable"), limited, "{\"code\":\"" + code(secret) + "\"}").andExpect(status().isOk());
        return secret;
    }

    private ResultActions login(String username) throws Exception {
        return call(post("/api/platform/auth/login"), null, "{\"username\":\"" + username + "\",\"password\":\"Ops@2026x\"}");
    }

    private ResultActions verify(String challenge, String code) throws Exception {
        return call(post("/api/platform/auth/mfa/verify"), null, "{\"challenge\":\"" + challenge + "\",\"code\":\"" + code + "\"}");
    }

    private ResultActions call(AbstractMockHttpServletRequestBuilder<?> req, String token, String body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    private JsonNode read(String s) {
        return json.readTree(s);
    }

    private static String code(String secret) {
        return Totp.code(secret, Instant.now().getEpochSecond() / 30);
    }

    /** A code from a step far from now, so it is never accepted. */
    private static String wrong(String secret) {
        String c = Totp.code(secret, Instant.now().getEpochSecond() / 30 + 1000);
        return c.equals(code(secret)) ? "000001" : c;
    }
}
