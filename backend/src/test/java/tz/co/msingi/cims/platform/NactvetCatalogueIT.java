package tz.co.msingi.cims.platform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.support.IntegrationTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Onboarding institutions from the NACTVET institution/programme catalogue (as NOAS reads it), here the simulated one. */
@IntegrationTest
class NactvetCatalogueIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PlatformUserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;

    ResultActions call(org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> req, String token, String tenant, String body) throws Exception {
        if (tenant != null) req.header("X-Tenant", tenant);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void institutionsAreOnboardedFromTheNactvetCatalogueWithTheirProgrammes() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        tx.executeWithoutResult(s -> {
            PlatformUser u = new PlatformUser();
            u.setUsername("cat" + suffix);
            u.setFullName("Catalogue Tester");
            u.setPasswordHash(encoder.encode("Cat@2026x"));
            u.setMustChangePassword(false);
            users.save(u);
        });
        String token = body(call(post("/api/platform/auth/login"), null, null, "{\"username\":\"cat" + suffix + "\",\"password\":\"Cat@2026x\"}"))
                .get("accessToken").asString();

        // sync: every institution and programme NACTVET lists; a second sync finds nothing new
        JsonNode run = body(call(post("/api/platform/nactvet/sync?wait=true"), token, null, null).andExpect(status().isOk()));
        assertThat(run.get("status").asString()).isEqualTo("DONE");
        assertThat(run.get("mode").asString()).isEqualTo("SIMULATED");
        assertThat(run.get("institutions").asInt()).isEqualTo(7);
        // every programme is new on the first sync; a college checking NACTVET for updates (b390) may have read the catalogue before
        assertThat(run.get("programmes").asInt()).isPositive();
        assertThat(run.get("newProgrammes").asInt()).isIn(0, run.get("programmes").asInt());
        JsonNode again = body(call(post("/api/platform/nactvet/sync?wait=true"), token, null, null));
        assertThat(again.get("newInstitutions").asInt()).isZero();
        assertThat(again.get("withdrawn").asInt()).isZero();
        JsonNode st = body(call(get("/api/platform/nactvet/status"), token, null, null));
        assertThat(st.get("institutions").asLong()).isEqualTo(7);
        assertThat(st.get("regions").toString()).contains("Arusha");

        // browse and search
        JsonNode page = body(call(get("/api/platform/nactvet/institutions?q=jabali"), token, null, null));
        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        JsonNode row = page.at("/content/0");
        assertThat(row.get("registrationNumber").asString()).isEqualTo("REG/SIM/103");
        assertThat(row.get("programmes").asLong()).isEqualTo(12);
        assertThat(row.get("minLevel").asInt()).isEqualTo(4);
        assertThat(row.get("maxLevel").asInt()).isEqualTo(6);
        assertThat(body(call(get("/api/platform/nactvet/institutions?ownership=Government"), token, null, null)).get("totalElements").asLong()).isEqualTo(3);
        long nid = row.get("id").asLong();
        JsonNode detail = body(call(get("/api/platform/nactvet/institutions/" + nid), token, null, null));
        assertThat(detail.at("/suggestion/code").asString()).isEqualTo("JTC");
        assertThat(detail.at("/suggestion/ownership").asString()).isEqualTo("PUBLIC");
        assertThat(detail.at("/suggestion/nactvetRegNo").asString()).isEqualTo("REG/SIM/103");
        JsonNode programmes = detail.get("programmes");
        assertThat(programmes.size()).isEqualTo(12);
        JsonNode tc = null;
        for (JsonNode p : programmes) if (p.get("name").asString().startsWith("Technician Certificate in Civil")) tc = p;
        assertThat(tc.get("ntaLevel").asInt()).isEqualTo(5);
        assertThat(tc.get("ntaEntryHolderLevel").asInt()).isEqualTo(4);
        assertThat(tc.get("totalCapacity").asInt()).isEqualTo(80);

        // onboard it with the civil engineering programmes
        List<Long> civil = new ArrayList<>();
        for (JsonNode p : programmes) if (p.get("name").asString().contains("Civil")) civil.add(p.get("id").asLong());
        String code = "JTC" + suffix.substring(0, 3).toUpperCase();
        String onboard = """
                {"code":"%s","name":"Jabali Technical College","shortName":"JTC","nactvetRegNo":"REG/SIM/103","ownership":"PUBLIC",
                 "domains":["cims.%s.example.ac.tz"],"admin":{"username":"ictadmin","fullName":"ICT Officer"},
                 "nactvetInstitutionId":%d,"importProgrammeIds":%s}""".formatted(code, suffix, nid, civil);
        JsonNode issued = body(call(post("/api/platform/institutions"), token, null, onboard).andExpect(status().isCreated()));
        long tenantId = issued.at("/institution/id").asLong();
        assertThat(issued.at("/institution/nactvet/id").asLong()).isEqualTo(nid);
        assertThat(issued.at("/institution/nactvet/notImported").asLong()).isEqualTo(9);
        assertThat(issued.at("/institution/usage/programmes").asLong()).isEqualTo(3);
        // the same catalogue entry cannot become a second institution
        call(post("/api/platform/institutions"), token, null, onboard.replace(code, code + "X").replace("cims." + suffix, "x." + suffix))
                .andExpect(jsonPath("$.code").value("ALREADY_ONBOARDED"));

        // the institution's administrator sees the programmes as NACTVET lists them
        String temp = issued.get("temporaryPassword").asString();
        JsonNode login = body(call(post("/api/auth/login"), null, code, "{\"username\":\"ictadmin\",\"password\":\"" + temp + "\"}"));
        String admin = body(call(post("/api/auth/password"), login.get("accessToken").asString(), code,
                "{\"currentPassword\":\"" + temp + "\",\"newPassword\":\"Ict@2026xx\"}")).get("accessToken").asString();
        JsonNode list = body(call(get("/api/academic/programmes"), admin, code, null).andExpect(status().isOk()));
        assertThat(list.size()).isEqualTo(3);
        JsonNode cert = null, diploma = null;
        for (JsonNode p : list) {
            if (p.get("awardLevel").asInt() == 5) cert = p;
            if (p.get("awardLevel").asInt() == 6) diploma = p;
        }
        // CIMS keeps its own code ("N..."), and no answer carries it: people see NACTVET's category code (b99)
        assertThat(cert.get("code").asString()).isEqualTo(cert.get("displayCode").asString());
        assertThat(list.toString()).doesNotContainPattern("N[0-9A-F]{25}");
        assertThat(cert.get("displayCode").asString()).isEqualTo(cert.get("nactvetCategoryCode").asString()).startsWith("TC");
        assertThat(cert.get("awardName").asString()).isEqualTo("Technician Certificate (NTA Level 5)");
        assertThat(cert.get("durationSemesters").asInt()).isEqualTo(2);
        assertThat(cert.get("entryLevel").asInt()).isEqualTo(5);
        assertThat(cert.get("accreditedCapacity").asInt()).isEqualTo(80);
        assertThat(cert.get("nactvetCode").asString()).isNotBlank();
        // NACTVET's programme ID and programme category as the catalogue gives them
        String certId = tc.get("nactvetProgrammeId").asString();
        assertThat(cert.get("nactvetProgrammeId").asString()).isEqualTo(certId);
        assertThat(cert.get("nactvetCategory").asString()).isEqualTo("Civil Engineering");
        assertThat(cert.get("nactvetCategoryCode").asString()).matches("TC\\d{4}");
        JsonNode entry = body(call(get("/api/academic/programmes/" + cert.get("id").asLong() + "/nactvet"), admin, code, null).andExpect(status().isOk()));
        assertThat(entry.get("categoryCode").asString()).isEqualTo(cert.get("displayCode").asString());
        assertThat(entry.get("totalCapacity").asInt()).isEqualTo(80);
        assertThat(entry.get("boardCode").asString()).isEqualTo("SAT");
        String put = """
                {"departmentId":%d,"code":"%s","name":"%s","awardFamily":"NTA","awardLevel":5,"durationSemesters":2,"active":true,"nactvetProgrammeId":"%s"}""";
        long certPk = cert.get("id").asLong(), dept = cert.get("departmentId").asLong();
        // what NACTVET gives cannot be changed in CIMS: NACTVET corrects it and the next catalogue reading brings it
        assertThat(cert.get("fromNactvet").asBoolean()).isTrue();
        call(put("/api/academic/programmes/" + certPk), admin, code, put.formatted(dept, cert.get("code").asString(), "Another name", certId))
                .andExpect(jsonPath("$.code").value("FROM_NACTVET"));
        String same = """
                {"departmentId":%d,"code":"%s","name":"%s","awardFamily":"NTA","awardLevel":5,"durationSemesters":%d,"accreditedCapacity":%d,"active":false,"entryLevel":%s}"""
                .formatted(dept, cert.get("code").asString(), cert.get("name").asString(), cert.get("durationSemesters").asInt(), cert.get("accreditedCapacity").asInt(),
                        cert.get("entryLevelSet").asBoolean() ? cert.get("entryLevel").asString() : "null");
        JsonNode kept = body(call(put("/api/academic/programmes/" + certPk), admin, code, same).andExpect(status().isOk()));
        assertThat(kept.get("active").asBoolean()).isFalse();             // the college's own settings still change
        assertThat(kept.get("nactvetProgrammeId").asString()).isEqualTo(certId);
        // one programme per name in the college
        call(post("/api/academic/programmes"), admin, code, """
                {"departmentId":%d,"code":"DUP1","name":"%s","awardFamily":"NTA","awardLevel":5,"durationSemesters":2,"active":true}"""
                .formatted(dept, cert.get("name").asString().toUpperCase())).andExpect(jsonPath("$.code").value("PROGRAMME_NAME_EXISTS"));
        assertThat(diploma.get("durationSemesters").asInt()).isEqualTo(6);
        assertThat(diploma.get("entryLevel").asInt()).isEqualTo(4);
        JsonNode depts = body(call(get("/api/academic/departments"), admin, code, null));
        // b295: NACTVET's board (SAT) is not made a department: the programmes wait in the placeholder until the college places them
        assertThat(depts.findValuesAsString("name")).containsExactly("Not yet in a department");
        assertThat(depts.get(0).get("placeholder").asBoolean()).isTrue();
        assertThat(cert.get("departmentPlaceholder").asBoolean()).isTrue();

        // later, the rest are imported from the institution's page; importing again adds nothing
        JsonNode imported = body(call(post("/api/platform/institutions/" + tenantId + "/nactvet"), token, null, "{}").andExpect(status().isOk()));
        assertThat(imported.at("/result/created").asInt()).isEqualTo(9);
        assertThat(imported.at("/institution/nactvet/notImported").asLong()).isZero();
        assertThat(body(call(post("/api/platform/institutions/" + tenantId + "/nactvet"), token, null, "{}")).at("/result/created").asInt()).isZero();
        assertThat(body(call(get("/api/platform/nactvet/institutions?onboarded=yes"), token, null, null)).at("/content/0/tenantCode").asString()).isEqualTo(code);

        // the pull is in the integration log and the platform audit trail
        JsonNode calls = body(call(get("/api/platform/integrations/calls?system=NACTVET_CATALOGUE"), token, null, null));
        // (at least this test's two pulls: a college checking NACTVET for updates, b390, pulls too)
        assertThat(calls.get("totalElements").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(body(call(get("/api/platform/audit?action=NACTVET_CATALOGUE_SYNCED"), token, null, null)).get("totalElements").asLong()).isGreaterThanOrEqualTo(2);

        // b227: a programme linked to the wrong NACTVET programme is unlinked by clearing its NACTVET programme ID, and corrected in the same save
        JsonNode fixed = body(call(put("/api/academic/programmes/" + certPk), admin, code, """
                {"departmentId":%d,"code":"NVA3CIV","name":"Civil Works (NVA III)","awardFamily":"NVA","awardLevel":3,"durationSemesters":2,"active":true,"nactvetProgrammeId":""}"""
                .formatted(dept)).andExpect(status().isOk()));
        assertThat(fixed.get("fromNactvet").asBoolean()).isFalse();
        assertThat(fixed.get("name").asString()).isEqualTo("Civil Works (NVA III)");
        assertThat(fixed.get("awardFamily").asString()).isEqualTo("NVA");
        assertThat(fixed.path("nactvetProgrammeId").isMissingNode() || fixed.path("nactvetProgrammeId").isNull()).isTrue();

        // b295: the college's own departments, with the programmes each runs
        call(post("/api/academic/programmes"), admin, code, """
                {"departmentId":%d,"code":"NEW1","name":"A new programme","awardFamily":"NVA","awardLevel":2,"durationSemesters":2,"active":true}"""
                .formatted(dept)).andExpect(jsonPath("$.code").value("DEPARTMENT_PLACEHOLDER"));
        call(put("/api/academic/departments/" + dept), admin, code, "{\"code\":\"UNASSIGNED\",\"name\":\"Science\",\"active\":true}")
                .andExpect(jsonPath("$.code").value("DEPARTMENT_CODE_RESERVED"));
        JsonNode civilDept = body(call(post("/api/academic/departments"), admin, code,
                "{\"code\":\"CE\",\"name\":\"Civil Engineering\",\"active\":true,\"programmeIds\":[" + certPk + "]}").andExpect(status().isCreated()));
        assertThat(civilDept.get("programmes").asInt()).isEqualTo(1);
        assertThat(civilDept.get("placeholder").asBoolean()).isFalse();
        long ce = civilDept.get("id").asLong();
        call(post("/api/academic/departments"), admin, code, "{\"code\":\"CE\",\"name\":\"Another\",\"active\":true}")
                .andExpect(jsonPath("$.code").value("DEPARTMENT_CODE_TAKEN"));
        JsonNode certNow = body(call(get("/api/academic/programmes/" + certPk), admin, code, null));
        assertThat(certNow.get("departmentId").asLong()).isEqualTo(ce);
        assertThat(certNow.get("departmentPlaceholder").asBoolean()).isFalse();
        // the placeholder still holds the others; once the last is moved it is switched off
        java.util.List<Long> rest = new java.util.ArrayList<>();
        for (JsonNode p : body(call(get("/api/academic/programmes"), admin, code, null))) if (p.get("departmentPlaceholder").asBoolean()) rest.add(p.get("id").asLong());
        assertThat(rest).isNotEmpty();
        // b301: the placeholder renamed with the college's own name and code becomes its department, keeping the programmes it holds
        JsonNode ict = body(call(put("/api/academic/departments/" + dept), admin, code,
                "{\"code\":\"ICT\",\"name\":\"Information and Communication Technology\",\"active\":true}").andExpect(status().isOk()));
        assertThat(ict.get("programmes").asInt()).isEqualTo(rest.size());
        assertThat(ict.get("placeholder").asBoolean()).isFalse();
        assertThat(ict.get("active").asBoolean()).isTrue();
        assertThat(body(call(get("/api/academic/programmes/" + rest.get(0)), admin, code, null)).get("departmentPlaceholder").asBoolean()).isFalse();
        JsonNode after = body(call(get("/api/academic/departments"), admin, code, null));
        for (JsonNode d : after) {
            if (d.get("placeholder").asBoolean()) {
                assertThat(d.get("active").asBoolean()).isFalse();
                assertThat(d.get("programmes").asInt()).isZero();
            }
        }

        // b305-b308: deleting a department is guarded: only an inactive one, its code typed again and a reason; one still running programmes
        // moves them (with their modules) to another department in the same step; the old DELETE is gone
        long ictId = ict.get("id").asLong();
        String why = "{\"confirmCode\":\"%s\",\"reason\":\"%s\"%s}";
        call(delete("/api/academic/departments/" + ictId), admin, code, null).andExpect(status().is4xxClientError());
        call(post("/api/academic/departments/" + ictId + "/delete"), admin, code, why.formatted("ICT", "Merged into another department", ""))
                .andExpect(jsonPath("$.code").value("DEPARTMENT_ACTIVE"));
        call(put("/api/academic/departments/" + ictId), admin, code, "{\"code\":\"ICT\",\"name\":\"Information and Communication Technology\",\"active\":false}")
                .andExpect(status().isOk());
        call(post("/api/academic/departments/" + ictId + "/delete"), admin, code, why.formatted("ICX", "Merged into another department", ""))
                .andExpect(jsonPath("$.code").value("CONFIRM_CODE"));
        call(post("/api/academic/departments/" + ictId + "/delete"), admin, code, why.formatted("ict", "oops", ""))
                .andExpect(jsonPath("$.code").value("REASON_REQUIRED"));
        call(post("/api/academic/departments/" + ictId + "/delete"), admin, code, why.formatted("ict", "Merged into another department", ""))
                .andExpect(jsonPath("$.code").value("DEPARTMENT_IN_USE")).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("programme(s)")));
        long other = body(call(post("/api/academic/departments"), admin, code, "{\"code\":\"OTHER\",\"name\":\"Other department\",\"active\":true}")
                .andExpect(status().isCreated())).get("id").asLong();
        call(post("/api/academic/departments/" + ictId + "/delete"), admin, code, why.formatted("ICT", "Merged into another department", ",\"moveTo\":" + ictId))
                .andExpect(jsonPath("$.code").value("MOVE_TO_ITSELF"));
        call(post("/api/academic/departments/" + ictId + "/delete"), admin, code, why.formatted("ICT", "Merged into another department", ",\"moveTo\":" + other))
                .andExpect(status().isNoContent());
        JsonNode afterMove = body(call(get("/api/academic/departments"), admin, code, null));
        assertThat(afterMove.findValuesAsString("code")).doesNotContain("ICT");
        for (JsonNode d : afterMove) if (d.get("id").asLong() == other) assertThat(d.get("programmes").asInt()).isEqualTo(rest.size());
        assertThat(body(call(get("/api/platform/audit?action=DELETE"), token, null, null)).toString()).isNotEmpty();

        // b229: a programme entered by mistake is deleted while nothing uses it; NACTVET's are not; one in use is made inactive instead
        long typo = body(call(post("/api/academic/programmes"), admin, code, """
                {"departmentId":%d,"code":"TYPO1","name":"Entered by mistake","awardFamily":"NVA","awardLevel":2,"durationSemesters":2,"active":true}"""
                .formatted(ce)).andExpect(status().isCreated())).get("id").asLong();
        call(delete("/api/academic/programmes/" + typo), admin, code, null).andExpect(status().isNoContent());
        assertThat(body(call(get("/api/academic/programmes"), admin, code, null)).findValues("id").stream().map(tools.jackson.databind.JsonNode::asLong))
                .doesNotContain(typo);
        call(delete("/api/academic/programmes/" + diploma.get("id").asLong()), admin, code, null).andExpect(jsonPath("$.code").value("FROM_NACTVET"));
    }
}
