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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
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

/** The Msingi platform console: platform sign-in, onboarding and supporting institutions, integration health. */
@IntegrationTest
class PlatformConsoleIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;

    String platform;
    String suffix;

    @BeforeEach
    void setUp() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        platformUser("ops" + suffix, "Ops@2026x", false);
        platform = login("ops" + suffix, "Ops@2026x").get("accessToken").asString();
    }

    void platformUser(String username, String password, boolean mustChange) {
        tx.executeWithoutResult(s -> {
            PlatformUser u = new PlatformUser();
            u.setUsername(username);
            u.setFullName("Platform " + username);
            u.setPasswordHash(encoder.encode(password));
            u.setMustChangePassword(mustChange);
            platformUsers.save(u);
        });
    }

    JsonNode login(String username, String password) throws Exception {
        return body(call(post("/api/platform/auth/login"), null, null,
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}").andExpect(status().isOk()));
    }

    ResultActions call(org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> req, String token, String tenant, String body) throws Exception {
        if (tenant != null) req.header("X-Tenant", tenant);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    String onboardBody(String code, String host, String admin) {
        return """
                {"code":"%s","name":"%s Polytechnic College","shortName":"%sPC","nactvetRegNo":"REG/%s/009","ownership":"PRIVATE",
                 "contactEmail":"info@college.ac.tz","contactPhone":"+255 754 000 111","primaryColor":"#0B6E4F",
                 "domains":["https://%s/"],"admin":{"username":"%s","fullName":"Grace Mwakyusa","email":"grace@college.ac.tz","phone":"0754000222"}}"""
                .formatted(code, code, code, code, host, admin);
    }

    @Test
    void msingiTurnsPartsOfCimsOffForACollegeWithAReason() throws Exception {
        String code = "M" + suffix.toUpperCase();
        TestData.Institution inst = data.institution(code, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "warden", Role.HOSTEL_WARDEN);
        AdmissionScenario sc = new AdmissionScenario(mvc, json, code, inst);
        String admin = sc.staffToken("admin"), warden = sc.staffToken("warden");
        long id = inst.tenant().getId();
        String path = "/api/platform/institutions/" + id + "/pages";

        JsonNode pages = body(call(get(path), platform, null, null).andExpect(status().isOk()));
        assertThat(pages.get("pages").size()).isEqualTo(62);
        assertThat(pages.get("reasons").size()).isEqualTo(6);
        call(get(path), admin, code, null).andExpect(status().is4xxClientError());
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(status().isOk());

        // off needs a reason; the always-on parts stay on
        call(put(path + "/hostels"), platform, null, "{\"on\":false}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        call(put(path + "/users"), platform, null, "{\"on\":false,\"reason\":\"OTHER\"}").andExpect(jsonPath("$.code").value("ALWAYS_ON"));
        call(put(path + "/nonsense"), platform, null, "{\"on\":false,\"reason\":\"OTHER\"}").andExpect(status().isNotFound());
        JsonNode after = body(call(put(path + "/hostels"), platform, null, "{\"on\":false,\"reason\":\"NOT_SUBSCRIBED\",\"note\":\"Hostels are in the Standard plan\"}")
                .andExpect(status().isOk()));
        assertThat(after.get("pages").findValues("on").stream().filter(v -> !v.asBoolean()).count()).isEqualTo(1);

        // the college sees it off, with the reason, and CIMS refuses its use for staff and students
        call(get("/api/auth/pages-off"), warden, code, null).andExpect(jsonPath("$[0].page").value("hostels"))
                .andExpect(jsonPath("$[0].reasonText").value("Not part of the college's subscription"))
                .andExpect(jsonPath("$[0].note").value("Hostels are in the Standard plan"));
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PAGE_TURNED_OFF"))
                .andExpect(jsonPath("$.page").value("hostels"));
        call(get("/api/student/hostel"), warden, code, null).andExpect(jsonPath("$.code").value("PAGE_TURNED_OFF"));
        call(get("/api/registry/students"), admin, code, null).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from platform_audit_logs where action = 'PAGE_TURNED_OFF' and tenant_id = ?", Integer.class, id))
                .isEqualTo(1);

        // on again, as it was
        call(put(path + "/hostels"), platform, null, "{\"on\":true}").andExpect(status().isOk());
        call(get("/api/auth/pages-off"), warden, code, null).andExpect(jsonPath("$.length()").value(0));
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(status().isOk());
    }

    @Test
    void aContractsMenuPlanTurnsThePartsOutsideItOff() throws Exception {
        String code = "P" + suffix.toUpperCase();
        TestData.Institution inst = data.institution(code, BigDecimal.ZERO);
        data.staff(inst.tenant(), "warden", Role.HOSTEL_WARDEN);
        String warden = new AdmissionScenario(mvc, json, code, inst).staffToken("warden");
        long id = inst.tenant().getId();
        String pages = "/api/platform/institutions/" + id + "/pages";

        JsonNode plans = body(call(get("/api/platform/menu-plans"), platform, null, null).andExpect(status().isOk()));
        assertThat(plans.get("plans").findValuesAsString("code")).contains("BASIC", "STANDARD", "FULL");
        assertThat(plans.get("pages").size()).isEqualTo(62);
        long basic = 0, full = 0;
        for (JsonNode p : plans.get("plans")) {
            if (p.get("code").asString().equals("BASIC")) basic = p.get("id").asLong();
            if (p.get("code").asString().equals("FULL")) full = p.get("id").asLong();
        }

        // Msingi turns the library off by hand; then the contract gets the Basic plan (no hostels, no HR)
        call(put(pages + "/library"), platform, null, "{\"on\":false,\"reason\":\"COLLEGE_ASKED\"}").andExpect(status().isOk());
        call(put("/api/platform/billing/contracts/" + id), platform, null, "{\"startDate\":\"2026-01-01\",\"menuPlanId\":" + basic + "}")
                .andExpect(jsonPath("$.menuPlanName").value("Basic"));
        JsonNode state = body(call(get(pages), platform, null, null));
        assertThat(state.at("/plan/code").asString()).isEqualTo("BASIC");
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(jsonPath("$.code").value("PAGE_TURNED_OFF"));
        call(get("/api/auth/pages-off"), warden, code, null).andExpect(jsonPath("$[?(@.page == 'hostels')].note").value("Not in the Basic plan"))
                .andExpect(jsonPath("$[?(@.page == 'hr')].reason").value("NOT_SUBSCRIBED"));

        // the Full plan brings them back; the library stays off, as Msingi turned it off by hand
        call(put("/api/platform/billing/contracts/" + id), platform, null, "{\"startDate\":\"2026-01-01\",\"menuPlanId\":" + full + "}").andExpect(status().isOk());
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(status().isOk());
        call(get("/api/auth/pages-off"), warden, code, null).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].page").value("library"));

        // a plan of Msingi's own: changing its parts changes the menus of the colleges on it at once
        String mine = "T" + suffix.toUpperCase();
        JsonNode made = body(call(post("/api/platform/menu-plans"), platform, null,
                "{\"code\":\"" + mine + "\",\"name\":\"Trial\",\"pages\":[\"students\",\"hostels\",\"users\"]}").andExpect(status().isOk()));
        assertThat(made.get("pages").size()).isEqualTo(2);   // users is always on, so not kept
        call(post("/api/platform/menu-plans"), platform, null, "{\"code\":\"" + mine + "\",\"name\":\"Again\",\"pages\":[\"students\"]}")
                .andExpect(jsonPath("$.code").value("CODE_TAKEN"));
        call(post("/api/platform/menu-plans"), platform, null, "{\"code\":\"X" + mine + "\",\"name\":\"Odd\",\"pages\":[\"nonsense\"]}")
                .andExpect(jsonPath("$.code").value("UNKNOWN_PAGE"));
        long trial = made.get("id").asLong();
        call(put("/api/platform/billing/contracts/" + id), platform, null, "{\"startDate\":\"2026-01-01\",\"menuPlanId\":" + trial + "}").andExpect(status().isOk());
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(status().isOk());
        call(put("/api/platform/menu-plans/" + trial), platform, null, "{\"code\":\"" + mine + "\",\"name\":\"Trial\",\"pages\":[\"students\"]}")
                .andExpect(jsonPath("$.institutions").value(1));
        call(get("/api/hostel/hostels"), warden, code, null).andExpect(jsonPath("$.code").value("PAGE_TURNED_OFF"));

        // no plan: every part a plan turned off comes back
        call(put("/api/platform/billing/contracts/" + id), platform, null, "{\"startDate\":\"2026-01-01\"}").andExpect(status().isOk());
        call(get("/api/auth/pages-off"), warden, code, null).andExpect(jsonPath("$.length()").value(1));
        call(get("/api/platform/menu-plans"), warden, code, null).andExpect(status().is4xxClientError());
    }

    @Test
    void theGoLiveCheckSaysWhatIsMissingAndWhereToPutItRight() throws Exception {
        String code = "G" + suffix.toUpperCase();
        TestData.Institution inst = data.institution(code, BigDecimal.ZERO);
        long id = inst.tenant().getId();
        String path = "/api/platform/institutions/" + id + "/readiness";
        JsonNode r = body(call(get(path), platform, null, null).andExpect(status().isOk()));
        assertThat(r.get("checks").findValuesAsString("key")).contains("admin", "roles", "year", "intakes", "programmes", "curricula", "fees", "payments",
                "sms", "sender", "nactvet", "students", "brand", "principal", "contract", "domains");
        assertThat(r.get("verdict").asString()).isEqualTo("NOT_READY");
        java.util.function.Function<JsonNode, java.util.Map<String, String>> byKey = rep -> {
            java.util.Map<String, String> m = new java.util.HashMap<>();
            rep.get("checks").forEach(c -> m.put(c.get("key").asString(), c.get("status").asString()));
            return m;
        };
        // a new college: no NACTVET link, no SMS, no web address yet; its administrator has not turned on two-step sign-in
        assertThat(byKey.apply(r)).containsEntry("nactvet", "MISSING").containsEntry("sms", "MISSING").containsEntry("domains", "MISSING")
                .containsEntry("admin", "WARNING").containsEntry("intakes", "OK")
                .containsEntry("mfa", "WARNING");   // b377 (M-1): two-step sign-in is optional until the college makes it compulsory
        tx.executeWithoutResult(st -> {
            jdbc.queryForObject("select set_config('app.tenant_id', ?, true)", String.class, String.valueOf(id));
            jdbc.update("insert into security_settings (tenant_id, mfa_policy) values (?, 'PRIVILEGED')", id);
        });
        assertThat(byKey.apply(body(call(get(path), platform, null, null)))).containsEntry("mfa", "OK");
        tx.executeWithoutResult(st -> {   // back to optional: the administrator below has no authenticator app
            jdbc.queryForObject("select set_config('app.tenant_id', ?, true)", String.class, String.valueOf(id));
            jdbc.update("update security_settings set mfa_policy = 'OPTIONAL'");
        });
        JsonNode nactvet = java.util.stream.StreamSupport.stream(r.get("checks").spliterator(), false).filter(c -> c.get("key").asString().equals("nactvet")).findFirst().orElseThrow();
        assertThat(nactvet.get("fix").asString()).contains("Programmes from NACTVET");
        assertThat(r.get("missing").asInt() + r.get("warnings").asInt() + r.get("ok").asInt()).isEqualTo(r.get("checks").size());
        // programmes go by name, never by code
        java.util.function.BiFunction<JsonNode, String, String> detail = (rep, key) -> java.util.stream.StreamSupport.stream(rep.get("checks").spliterator(), false)
                .filter(c -> c.get("key").asString().equals(key)).findFirst().orElseThrow().get("detail").asString();
        assertThat(detail.apply(r, "programmes")).contains("Basic Technician Certificate in IT (" + code + ")").doesNotContain("BTCIT");
        assertThat(detail.apply(r, "curricula")).contains("Basic Technician Certificate in IT").doesNotContain("BTCIT");

        // put right: the link to NACTVET, and a web address
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        jdbc.update("insert into tenant_domains (tenant_id, host) values (?, ?)", id, code.toLowerCase() + ".cims.test");
        jdbc.update("insert into nactvet_institutions (nactvet_key, nactvet_id, code, name, tenant_id) values (?, ?, ?, 'This college', ?)",
                "K-" + code, "N-" + code, "REG/" + code, id);
        // NACTVET's catalogue has the programme: its registered name and its full id come from there
        Long niId = jdbc.queryForObject("select id from nactvet_institutions where tenant_id = ?", Long.class, id);
        jdbc.update("insert into nactvet_programmes (institution_id, programme_key, nactvet_programme_id, name) values (?, ?, ?, ?)",
                niId, "NTA4-IT-" + code + "-FULL-ID", "NTA4-IT-" + code + "-FULL-ID", "Basic Technician Certificate In Information Technology");
        JsonNode linked = body(call(get(path), platform, null, null));
        assertThat(byKey.apply(linked)).containsEntry("programmes", "OK");
        assertThat(detail.apply(linked, "curricula")).contains("Basic Technician Certificate In Information Technology").doesNotContain("BTCIT");
        java.util.Map<String, String> after = byKey.apply(body(call(get(path), platform, null, null)));
        assertThat(after).containsEntry("nactvet", "WARNING")      // linked; the NACTVET user account still to give
                .containsEntry("domains", "OK");

        JsonNode all = body(call(get("/api/platform/readiness"), platform, null, null).andExpect(status().isOk()));
        assertThat(all.findValuesAsString("code")).contains(code);
        AdmissionScenario sc = new AdmissionScenario(mvc, json, code, inst);
        String admin = sc.staffToken("admin");
        call(get(path), admin, code, null).andExpect(status().is4xxClientError());

        // the college's administrator sees the same checks on the dashboard, without Msingi's contract; Msingi's items point to Help
        JsonNode mine = body(call(get("/api/admin/readiness"), admin, code, null).andExpect(status().isOk()));
        assertThat(mine.get("checks").findValuesAsString("key")).contains("nactvet", "sms").doesNotContain("contract");
        assertThat(mine.get("checks").toString()).doesNotContain("Console ›");
        data.staff(inst.tenant(), "clerk", Role.REGISTRAR);
        call(get("/api/admin/readiness"), sc.staffToken("clerk"), code, null).andExpect(status().isForbidden());

        // usage this month: the administrator and the registrar signed in
        String month = java.time.YearMonth.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).toString();
        JsonNode usage = body(call(get("/api/platform/usage?month=" + month), platform, null, null).andExpect(status().isOk()));
        JsonNode row = java.util.stream.StreamSupport.stream(usage.get("rows").spliterator(), false)
                .filter(x -> x.get("code").asString().equals(code)).findFirst().orElseThrow();
        assertThat(row.at("/usage/staffSignedIn").asInt()).isEqualTo(2);
        assertThat(row.at("/usage/signIns").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(row.at("/previous/staffSignedIn").asInt()).isZero();
        assertThat(usage.at("/total/staffSignedIn").asInt()).isGreaterThanOrEqualTo(2);
        JsonNode trend = body(call(get("/api/platform/institutions/" + id + "/usage?months=12"), platform, null, null).andExpect(status().isOk()));
        assertThat(trend.get("months")).hasSize(12);
        assertThat(trend.at("/months/11/month").asString()).isEqualTo(month);
        call(get("/api/platform/usage?month=2019-01"), platform, null, null).andExpect(jsonPath("$.code").value("INVALID_MONTH"));
        call(get("/api/platform/usage"), admin, code, null).andExpect(status().is4xxClientError());
    }

    @Test
    void msingisExecutivePageShowsEveryCollegeAgainstTargets() throws Exception {
        // b171: Msingi's own key figures, every college side by side, targets, the Excel report
        String code = "X" + suffix.toUpperCase();
        TestData.Institution inst = data.institution(code, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        String admin = new AdmissionScenario(mvc, json, code, inst).staffToken("admin");
        int year = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).getYear();

        JsonNode d = body(call(get("/api/platform/executive"), platform, null, null).andExpect(status().isOk()));
        assertThat(d.get("year").asInt()).isEqualTo(year);
        assertThat(d.get("kpis")).hasSize(11);
        JsonNode college = java.util.stream.StreamSupport.stream(d.get("colleges").spliterator(), false)
                .filter(x -> x.get("code").asString().equals(code)).findFirst().orElseThrow();
        assertThat(college.get("staffActive").asInt()).isEqualTo(1);            // the admin signed in
        assertThat(college.path("contract").isMissingNode() || college.path("contract").isNull()).isTrue();
        assertThat(d.get("attention").toString()).contains("Active colleges without a contract");   // the list names up to 6
        long live = kpi(d, "COLLEGES_LIVE").get("actual").asLong();
        assertThat(live).isGreaterThanOrEqualTo(1);

        // targets: a live-colleges target above today's figure is red; a percentage over 100 is refused
        JsonNode t = body(call(put("/api/platform/executive/targets?year=" + year), platform, null,
                "[{\"kpi\":\"COLLEGES_LIVE\",\"target\":" + (live * 10) + ",\"note\":\"Strategic plan 2026\"},{\"kpi\":\"OVERDUE\",\"target\":0}]")
                .andExpect(status().isOk()));
        assertThat(kpi(t, "COLLEGES_LIVE").get("status").asString()).isEqualTo("RED");
        assertThat(kpi(t, "COLLEGES_LIVE").get("note").asString()).isEqualTo("Strategic plan 2026");
        assertThat(t.get("targetsSet").asInt()).isEqualTo(2);
        call(put("/api/platform/executive/targets?year=" + year), platform, null, "[{\"kpi\":\"SUPPORT_ON_TIME\",\"target\":120}]")
                .andExpect(jsonPath("$.code").value("INVALID_TARGET"));
        call(get("/api/platform/executive?year=2019"), platform, null, null).andExpect(jsonPath("$.code").value("INVALID_YEAR"));

        byte[] xlsx = call(get("/api/platform/executive/report.xlsx"), platform, null, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheet("Key figures")).isNotNull();
            assertThat(wb.getSheet("Colleges").getRow(0).getCell(1).getStringCellValue()).isEqualTo("Institution");
        }
        // b172: the report as a PDF, and the weekly briefing
        byte[] pdf = call(get("/api/platform/executive/report.pdf"), platform, null, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        JsonNode b = body(call(get("/api/platform/executive/briefing"), platform, null, null).andExpect(status().isOk()));
        assertThat(b.get("dayOfWeek").asInt()).isEqualTo(1);
        assertThat(b.get("sendHour").asInt()).isEqualTo(7);
        call(put("/api/platform/executive/briefing"), platform, null,
                "{\"enabled\":true,\"dayOfWeek\":1,\"sendHour\":7,\"sms\":true,\"extraEmails\":\"md@msingi.co.tz, not-an-email\"}")
                .andExpect(jsonPath("$.code").value("INVALID_EMAIL"));
        call(put("/api/platform/executive/briefing"), platform, null,
                "{\"enabled\":true,\"dayOfWeek\":3,\"sendHour\":6,\"sms\":false,\"extraEmails\":\"md@msingi.co.tz; board@msingi.co.tz\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.extraEmails").value("md@msingi.co.tz, board@msingi.co.tz"))
                .andExpect(jsonPath("$.dayOfWeek").value(3));
        JsonNode sent = body(call(post("/api/platform/executive/briefing/send"), platform, null, null).andExpect(status().isOk()));
        assertThat(sent.get("lastStatus").asString()).startsWith("Sent ").contains("email(s)").doesNotContain("refused");
        assertThat(sent.get("recipients").toString()).contains("md@msingi.co.tz").contains("board@msingi.co.tz");

        // a college's staff cannot see Msingi's page
        assertThat(call(get("/api/platform/executive"), admin, code, null).andReturn().getResponse().getStatus()).isIn(401, 403);
    }

    private static JsonNode kpi(JsonNode d, String key) {
        for (JsonNode k : d.get("kpis")) if (key.equals(k.get("key").asString())) return k;
        throw new AssertionError(key);
    }

    @Test
    void platformAndInstitutionSignInsAreKeptApart() throws Exception {
        String code = "Q" + suffix.toUpperCase();
        TestData.Institution inst = data.institution(code, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        String staff = new AdmissionScenario(mvc, json, code, inst).staffToken("admin");

        // a platform token is refused in an institution, an institution token on the console
        call(get("/api/registry/students"), platform, code, null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("WRONG_REALM"));
        int refused = call(get("/api/platform/institutions"), staff, code, null).andReturn().getResponse().getStatus();
        assertThat(refused).isIn(401, 403);
        call(get("/api/platform/institutions"), null, null, null).andExpect(status().isUnauthorized());
        call(get("/api/platform/auth/me"), platform, null, null).andExpect(jsonPath("$.username").value("ops" + suffix));
        // b374: the console's bell, for the Msingi team only: each line with how many, what and where it is dealt with
        String bell = call(get("/api/platform/attention"), platform, null, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(bell).startsWith("[");
        if (!bell.equals("[]")) assertThat(bell).contains("\"count\"").contains("\"to\":\"/platform/");
        assertThat(call(get("/api/platform/attention"), staff, code, null).andReturn().getResponse().getStatus()).isIn(401, 403);

        // wrong password, and a temporary password allows only the password change
        call(post("/api/platform/auth/login"), null, null, "{\"username\":\"ops" + suffix + "\",\"password\":\"nope\"}").andExpect(status().isUnauthorized());
        platformUser("new" + suffix, "Temp@2026x", true);
        String temp = login("new" + suffix, "Temp@2026x").get("accessToken").asString();
        call(get("/api/platform/institutions"), temp, null, null).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        String fresh = body(call(post("/api/platform/auth/password"), temp, null,
                "{\"currentPassword\":\"Temp@2026x\",\"newPassword\":\"Mine@2026x\"}").andExpect(status().isOk())).get("accessToken").asString();
        call(get("/api/platform/institutions"), fresh, null, null).andExpect(status().isOk());
        call(get("/api/platform/institutions"), temp, null, null).andExpect(jsonPath("$.code").value("SESSION_ENDED"));
    }

    @Test
    void anInstitutionIsOnboardedSuspendedReactivatedAndSupported() throws Exception {
        String code = "N" + suffix.toUpperCase();
        String host = "apply." + suffix + ".example.ac.tz";
        JsonNode issued = body(call(post("/api/platform/institutions"), platform, null, onboardBody(code, host, "grace")).andExpect(status().isCreated()));
        long id = issued.at("/institution/id").asLong();
        String temporary = issued.get("temporaryPassword").asString();
        assertThat(issued.get("username").asString()).isEqualTo("grace");
        assertThat(issued.at("/institution/status").asString()).isEqualTo("ACTIVE");
        assertThat(issued.at("/institution/domains/0/host").asString()).isEqualTo(host);
        assertThat(issued.at("/institution/administrators/0/mustChangePassword").asBoolean()).isTrue();
        assertThat(issued.at("/institution/primaryColor").asString()).isEqualTo("#0B6E4F");
        assertThat(issued.at("/institution/setup").size()).isEqualTo(12);   // private: also "Payment accounts"; curricula and continuing students (b75)
        assertThat(issued.get("signInUrl").asString()).contains(host);

        // the same code or address cannot be used twice; addresses must be bare host names
        call(post("/api/platform/institutions"), platform, null, onboardBody(code, "other." + host, "x1x")).andExpect(jsonPath("$.code").value("CODE_TAKEN"));
        call(post("/api/platform/institutions"), platform, null, onboardBody("X" + code, host, "x1x")).andExpect(jsonPath("$.code").value("DOMAIN_TAKEN"));
        call(post("/api/platform/institutions"), platform, null, onboardBody("Y" + code, "bad host/path", "x1x")).andExpect(jsonPath("$.code").value("INVALID_DOMAIN"));
        assertThat(body(call(get("/api/platform/institutions"), platform, null, null)).findValuesAsString("code")).contains(code).doesNotContain("X" + code, "Y" + code);

        // the address now reaches the institution, and its administrator signs in with the temporary password
        JsonNode inst = body(mvc.perform(get("/api/public/institution").with(r -> { r.setServerName(host); return r; })).andExpect(status().isOk()));
        assertThat(inst.toString()).contains(code + " Polytechnic College");
        JsonNode adminLogin = body(call(post("/api/auth/login"), null, code, "{\"username\":\"grace\",\"password\":\"" + temporary + "\"}").andExpect(status().isOk()));
        assertThat(adminLogin.at("/user/mustChangePassword").asBoolean()).isTrue();
        String adminToken = body(call(post("/api/auth/password"), adminLogin.get("accessToken").asString(), code,
                "{\"currentPassword\":\"" + temporary + "\",\"newPassword\":\"Grace@2026x\"}").andExpect(status().isOk())).get("accessToken").asString();

        // the institution's own audit trail shows what Msingi did
        JsonNode trail = body(call(get("/api/audit/logs?action=INSTITUTION_ONBOARDED"), adminToken, code, null).andExpect(status().isOk()));
        assertThat(trail.toString()).contains("(Msingi platform)");

        // suspension needs a reason; while suspended the institution answers "temporarily unavailable"
        call(post("/api/platform/institutions/" + id + "/suspend"), platform, null, "{}").andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        call(post("/api/platform/institutions/" + id + "/suspend"), platform, null, "{\"reason\":\"Subscription unpaid since August\"}")
                .andExpect(jsonPath("$.status").value("SUSPENDED")).andExpect(jsonPath("$.statusReason").value("Subscription unpaid since August"));
        call(get("/api/public/institution"), null, code, null).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("INSTITUTION_SUSPENDED"));
        call(get("/api/registry/students"), adminToken, code, null).andExpect(status().isServiceUnavailable());
        call(post("/api/platform/institutions/" + id + "/suspend"), platform, null, "{\"reason\":\"again\"}").andExpect(jsonPath("$.code").value("SAME_STATUS"));
        call(post("/api/platform/institutions/" + id + "/reactivate"), platform, null, "{\"reason\":\"Paid\"}").andExpect(jsonPath("$.status").value("ACTIVE"));
        call(get("/api/public/institution"), null, code, null).andExpect(status().isOk());

        // support: a locked-out administrator gets a temporary password; their sessions end
        long adminId = issued.at("/institution/administrators/0/id").asLong();
        JsonNode reset = body(call(post("/api/platform/institutions/" + id + "/administrators/" + adminId + "/reset-password"), platform, null, null)
                .andExpect(status().isOk()));
        call(get("/api/registry/students"), adminToken, code, null).andExpect(jsonPath("$.code").value("SESSION_ENDED"));
        call(post("/api/auth/login"), null, code, "{\"username\":\"grace\",\"password\":\"Grace@2026x\"}").andExpect(status().isUnauthorized());
        call(post("/api/auth/login"), null, code, "{\"username\":\"grace\",\"password\":\"" + reset.get("temporaryPassword").asString() + "\"}")
                .andExpect(status().isOk());
        JsonNode second = body(call(post("/api/platform/institutions/" + id + "/administrators"), platform, null,
                "{\"username\":\"juma\",\"fullName\":\"Juma Ally\"}").andExpect(status().isOk()));
        assertThat(second.at("/institution/administrators").size()).isEqualTo(2);
        call(post("/api/platform/institutions/" + id + "/administrators"), platform, null, "{\"username\":\"juma\",\"fullName\":\"Again\"}")
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));

        // domains: add another, and the last one cannot be removed
        JsonNode withTwo = body(call(post("/api/platform/institutions/" + id + "/domains"), platform, null,
                "{\"host\":\"students." + suffix + ".example.ac.tz\",\"purpose\":\"STUDENT\"}").andExpect(status().isOk()));
        assertThat(withTwo.get("domains").size()).isEqualTo(2);
        long firstDomain = withTwo.at("/domains/0/id").asLong(), secondDomain = withTwo.at("/domains/1/id").asLong();
        // HTTPS is asked for each new address; the server's certificate sync takes it from there (b100)
        assertThat(withTwo.at("/domains/1/https").asString()).isEqualTo("REQUESTED");
        call(post("/api/platform/institutions/" + id + "/domains/" + secondDomain + "/https"), platform, null, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.domains[1].https").value("REQUESTED"));
        call(delete("/api/platform/institutions/" + id + "/domains/" + firstDomain), platform, null, null).andExpect(status().isOk());
        call(delete("/api/platform/institutions/" + id + "/domains/" + secondDomain), platform, null, null).andExpect(jsonPath("$.code").value("LAST_DOMAIN"));

        // b323: payment simulation for the institution's testing period only, at most 30 days, and Msingi can stop it at once
        // (the test system allows simulation everywhere; PaymentSimulationTest checks one institution's period)
        call(post("/api/platform/institutions/" + id + "/payment-simulation"), platform, null, "{\"days\":31}").andExpect(status().isBadRequest());
        JsonNode simOn = body(call(post("/api/platform/institutions/" + id + "/payment-simulation"), platform, null, "{\"days\":7}").andExpect(status().isOk()));
        assertThat(simOn.hasNonNull("paymentSimulationUntil")).isTrue();
        JsonNode simOff = body(call(post("/api/platform/institutions/" + id + "/payment-simulation"), platform, null, "{\"days\":0}").andExpect(status().isOk()));
        assertThat(simOff.hasNonNull("paymentSimulationUntil")).isFalse();

        // SMS credit shows as the institution's balance; details change
        call(post("/api/platform/institutions/" + id + "/sms-credit"), platform, null, "{\"units\":5000,\"amountPaid\":125000,\"reference\":\"MSG-INV-0042\"}")
                .andExpect(jsonPath("$.usage.smsBalance").value(5000));
        call(put("/api/platform/institutions/" + id), platform, null, """
                {"name":"%s Polytechnic College","shortName":"NPC","ownership":"PUBLIC","primaryColor":"#123456","notes":"Contract to 2028"}""".formatted(code))
                .andExpect(jsonPath("$.ownership").value("PUBLIC")).andExpect(jsonPath("$.notes").value("Contract to 2028"));

        // the platform's own audit trail has every step, newest first
        JsonNode audit = body(call(get("/api/platform/audit?tenantId=" + id), platform, null, null).andExpect(status().isOk()));
        assertThat(audit.findValuesAsString("action")).contains("INSTITUTION_ONBOARDED", "INSTITUTION_SUSPENDED", "INSTITUTION_REACTIVATED",
                "INSTITUTION_ADMIN_PASSWORD_RESET", "DOMAIN_ADDED", "DOMAIN_REMOVED", "SMS_BUNDLE_CREDITED", "INSTITUTION_UPDATED");
        assertThat(audit.at("/content/0/actorName").asString()).isEqualTo("Platform ops" + suffix);
        call(get("/api/platform/overview"), platform, null, null).andExpect(status().isOk()).andExpect(jsonPath("$.health.length()").value(19));
    }

    @Test
    void integrationCallsAreLoggedForThePlatformAndEachInstitutionsAuditor() throws Exception {
        String a = "I" + suffix.toUpperCase(), b = "J" + suffix.toUpperCase();
        TestData.Institution ia = data.institution(a, BigDecimal.ZERO), ib = data.institution(b, BigDecimal.ZERO);
        data.staff(ia.tenant(), "auditor", Role.AUDITOR);
        data.staff(ib.tenant(), "auditor", Role.AUDITOR);
        AdmissionScenario sa = new AdmissionScenario(mvc, json, a, ia), sb = new AdmissionScenario(mvc, json, b, ib);
        sa.lookup("S0101/0001");
        sa.lookup("S0101/0002");
        sb.lookup("S0101/0003");

        // each institution's auditor sees only its own calls
        JsonNode mine = sa.body(sa.call(get("/api/audit/integrations?system=NECTA"), sa.staffToken("auditor"), null).andExpect(status().isOk()));
        assertThat(mine.get("totalElements").asLong()).isEqualTo(2);
        assertThat(mine.at("/content/0/mode").asString()).isEqualTo("SIMULATED");
        assertThat(mine.at("/content/0/outcome").asString()).isEqualTo("SUCCESS");
        assertThat(mine.toString()).contains("S0101/0002").doesNotContain("S0101/0003");
        JsonNode health = sb.body(sb.call(get("/api/audit/integrations/health"), sb.staffToken("auditor"), null));
        // every outside system has a name (none shows as a blank row)
        for (JsonNode h : health) assertThat(h.path("label").asString()).as(h.get("system").asString()).isNotBlank();
        JsonNode necta = null;
        for (JsonNode h : health) if (h.get("system").asString().equals("NECTA")) necta = h;
        assertThat(necta.get("calls").asLong()).isEqualTo(1);
        assertThat(necta.get("status").asString()).isEqualTo("OK");
        sa.call(get("/api/audit/integrations"), sa.staffToken("officer"), null).andExpect(status().isOk()); // the administrator too

        // the platform sees every institution's calls, with the institution named
        JsonNode all = body(call(get("/api/platform/integrations/calls?system=NECTA&size=200"), platform, null, null).andExpect(status().isOk()));
        assertThat(all.findValuesAsString("tenantCode")).contains(a, b);
        call(get("/api/platform/integrations/health?hours=1"), platform, null, null).andExpect(status().isOk());

        // a GePG notification with a bad signature is logged as a failed inbound call belonging to no institution
        mvc.perform(post("/api/integrations/gepg/payment-notification").contentType(MediaType.APPLICATION_JSON)
                .header("X-Gepg-Signature", "bad").content("{\"billId\":\"1-2-3\"}")).andExpect(status().isUnauthorized());
        Long rejected = TenantContext.callAs(ia.info(), () -> tx.execute(s ->
                jdbc.queryForObject("select count(*) from integration_calls where system = 'GEPG'", Long.class)));
        assertThat(rejected).isZero(); // not visible inside an institution
        JsonNode gepg = body(call(get("/api/platform/integrations/calls?system=GEPG&outcome=FAILURE"), platform, null, null));
        assertThat(gepg.toString()).contains("invalid signature");
    }

    @Test
    void platformStaffManageEachOther() throws Exception {
        JsonNode created = body(call(post("/api/platform/users"), platform, null,
                "{\"username\":\"Neema" + suffix + "\",\"fullName\":\"Neema Support\",\"email\":\"neema@msingi.co.tz\"}").andExpect(status().isOk()));
        long id = created.at("/user/id").asLong();
        assertThat(created.at("/user/username").asString()).isEqualTo("neema" + suffix);
        assertThat(created.get("temporaryPassword").asString()).hasSize(12);
        call(post("/api/platform/users"), platform, null, "{\"username\":\"neema" + suffix + "\",\"fullName\":\"x\"}").andExpect(jsonPath("$.code").value("USERNAME_TAKEN"));
        long me = body(call(get("/api/platform/auth/me"), platform, null, null)).get("id").asLong();
        call(post("/api/platform/users/" + me + "/disable"), platform, null, null).andExpect(jsonPath("$.code").value("OWN_ACCOUNT"));
        call(post("/api/platform/users/" + id + "/disable"), platform, null, null).andExpect(jsonPath("$.status").value("DISABLED"));
        call(post("/api/platform/auth/login"), null, null, "{\"username\":\"neema" + suffix + "\",\"password\":\"" + created.get("temporaryPassword").asString() + "\"}")
                .andExpect(status().isUnauthorized());
        call(post("/api/platform/users/" + id + "/enable"), platform, null, null).andExpect(jsonPath("$.status").value("ACTIVE"));
        JsonNode reset = body(call(post("/api/platform/users/" + id + "/reset-password"), platform, null, null).andExpect(status().isOk()));
        login("neema" + suffix, reset.get("temporaryPassword").asString());
    }

    @Test
    void standardsAcrossCollegesShowsScoresOnly() throws Exception {
        // b135: each college's latest self-assessment, for Msingi to support colleges before their audits
        var inst = data.institution("S" + suffix.toUpperCase(), java.math.BigDecimal.ZERO);
        JsonNode o = body(call(get("/api/platform/standards"), platform, null, null).andExpect(status().isOk()));
        JsonNode mine = null;
        for (JsonNode c : o.get("list")) if (c.get("code").asString().equals(inst.tenant().getCode())) mine = c;
        assertThat(mine).isNotNull();
        assertThat(mine.has("assessmentId") && !mine.get("assessmentId").isNull()).isFalse();
        assertThat(o.get("colleges").asInt()).isGreaterThan(0);
    }
}
