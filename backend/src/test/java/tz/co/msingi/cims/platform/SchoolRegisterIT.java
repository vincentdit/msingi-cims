package tz.co.msingi.cims.platform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.console.auth.PlatformRole;
import tz.co.msingi.cims.console.auth.PlatformUser;
import tz.co.msingi.cims.console.auth.PlatformUserRepository;
import tz.co.msingi.cims.platform.security.SessionGuard;
import tz.co.msingi.cims.support.IntegrationTest;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b440: the national schools register, and a school from it onboarded as a CIMS institution of the school kind. */
@IntegrationTest
class SchoolRegisterIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PlatformUserRepository platformUsers;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;
    @Autowired SessionGuard guard;

    String s, support, finance;

    @BeforeEach
    void setUp() throws Exception {
        s = UUID.randomUUID().toString().replaceAll("[^0-9]", "").substring(0, 5);
        support = token("sup" + s, PlatformRole.SUPPORT);
        finance = token("fin" + s, PlatformRole.FINANCE);
    }

    @Test
    void listsComeInByCentreNumberAndNeverBlankWhatAnotherListGave() throws Exception {
        String ps = "PS99" + s, sec = "S9" + s.substring(0, 3);
        String csv = "Centre No,School Name,Ownership,Region,District\n"
                + ps + ",Mwanzo " + s + " Primary School,Non-Government,RUVUMA,Songea MC\n"
                + sec.toLowerCase() + ",\"Kilele " + s + " Secondary School, Songea\",Government,Ruvuma,Songea MC\n"
                + "P0101,Private candidates centre,,DAR ES SALAAM,Ilala\n"   // a private candidates' centre, not a school
                + ",,,,\n"                                                     // no name
                + ",Furaha " + s + " Nursery School,,RUVUMA,SONGEA MC\n";       // no centre number: the level comes from the form
        importCsv(support, csv, "NECTA PSLE", 2025, "PRE_PRIMARY").andExpect(status().isOk());
        JsonNode r = last;
        assertThat(r.get("added").asInt()).isEqualTo(3);
        assertThat(r.get("skipped").toString()).contains("P0101 is not a school's centre number").contains("no school name");

        JsonNode p = find(ps);
        assertThat(p.get("level").asString()).isEqualTo("PRIMARY");
        assertThat(p.get("ownership").asString()).isEqualTo("NON_GOVERNMENT");
        assertThat(p.get("district").asString()).isEqualTo("SONGEA MC");
        JsonNode k = find(sec);
        assertThat(k.get("level").asString()).isEqualTo("SECONDARY");
        assertThat(k.get("name").asString()).isEqualTo("Kilele " + s + " Secondary School, Songea");
        assertThat(search("Furaha " + s).at("/content/0/level").asString()).isEqualTo("PRE_PRIMARY");

        // a later list with less in it renames, but does not blank the ownership or region
        importCsv(support, "centre,name\n" + ps + ",Mwanzo " + s + " English Medium Primary School\n", "PO-RALG", 2026, null).andExpect(status().isOk());
        assertThat(last.get("updated").asInt()).isEqualTo(1);
        p = find(ps);
        assertThat(p.get("name").asString()).isEqualTo("Mwanzo " + s + " English Medium Primary School");
        assertThat(p.get("ownership").asString()).isEqualTo("NON_GOVERNMENT");
        assertThat(p.get("region").asString()).isEqualTo("RUVUMA");
        assertThat(p.get("sourceYear").asInt()).isEqualTo(2026);

        // by hand: the same centre number twice is refused; Finance reads the register but does not keep it
        call(post("/api/platform/schools"), support, "{\"centreNumber\":\"" + ps + "\",\"name\":\"Again\",\"level\":\"PRIMARY\"}")
                .andExpect(jsonPath("$.code").value("CENTRE_TAKEN"));
        call(get("/api/platform/schools?q=" + s + "&ownership=GOVERNMENT"), finance, null).andExpect(jsonPath("$.totalElements").value(1));
        call(post("/api/platform/schools"), finance, "{\"name\":\"X\",\"level\":\"PRIMARY\"}").andExpect(status().isForbidden());
        assertThat(body(call(get("/api/platform/schools/summary"), finance, null)).get("schools").asLong()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void aSchoolFromTheRegisterBecomesASchoolInstitution() throws Exception {
        String ps = "PS98" + s;
        long school = body(call(post("/api/platform/schools"), support, "{\"centreNumber\":\"" + ps + "\",\"name\":\"Upendo " + s
                + " Primary School\",\"level\":\"PRIMARY\",\"ownership\":\"NON_GOVERNMENT\",\"region\":\"Ruvuma\",\"district\":\"Songea MC\"}")
                .andExpect(status().isOk())).get("id").asLong();
        String code = "UPS" + s, host = "ups" + s + ".example.ac.tz";
        String onboard = """
                {"code":"%s","name":"Upendo %s Primary School","ownership":"PRIVATE","domains":["%s"],"schoolId":%d,
                 "admin":{"username":"head%s","fullName":"Head Teacher","email":"head@upendo.example.tz","phone":"0754000999"}}"""
                .formatted(code, s, host, school, s);
        JsonNode issued = body(call(post("/api/platform/institutions"), support, onboard).andExpect(status().isCreated()));
        long tenant = issued.at("/institution/id").asLong();
        assertThat(issued.at("/institution/kind").asString()).isEqualTo("SCHOOL");
        assertThat(issued.at("/institution/school/centreNumber").asString()).isEqualTo(ps);
        String setup = issued.at("/institution/setup").toString();
        assertThat(setup).contains("Classes").contains("Pupils").doesNotContain("Approved curricula").doesNotContain("Admission window");
        assertThat(find(ps).get("tenantCode").asString()).isEqualTo(code);

        // its portals know it is a school
        JsonNode pub = body(mvc.perform(get("/api/public/institution").with(r -> { r.setServerName(host); return r; })).andExpect(status().isOk()));
        assertThat(pub.get("kind").asString()).isEqualTo("SCHOOL");

        // one school per institution, and back to a college when that was a mistake
        long other = body(call(post("/api/platform/schools"), support, "{\"name\":\"Other " + s + "\",\"level\":\"PRIMARY\"}")).get("id").asLong();
        call(put("/api/platform/schools/" + other + "/institution"), support, "{\"tenantId\":" + tenant + "}")
                .andExpect(jsonPath("$.code").value("INSTITUTION_LINKED"));
        call(put("/api/platform/institutions/" + tenant + "/kind"), support, "{\"kind\":\"COLLEGE\"}").andExpect(jsonPath("$.kind").value("COLLEGE"));
        call(put("/api/platform/institutions/" + tenant + "/kind"), finance, "{\"kind\":\"SCHOOL\"}").andExpect(status().isForbidden());
    }

    // ---- helpers

    JsonNode last;

    ResultActions importCsv(String token, String csv, String source, Integer year, String level) throws Exception {
        var req = multipart("/api/platform/schools/import").file(new MockMultipartFile("file", "schools.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .param("source", source);
        if (year != null) req.param("year", String.valueOf(year));
        if (level != null) req.param("level", level);
        req.header("Authorization", "Bearer " + token);
        ResultActions r = mvc.perform(req);
        last = body(r);
        return r;
    }

    JsonNode search(String q) throws Exception {
        return body(call(get("/api/platform/schools").param("q", q), support, null).andExpect(status().isOk()));
    }

    JsonNode find(String centre) throws Exception {
        JsonNode page = search(centre);
        assertThat(page.get("totalElements").asInt()).as(centre).isEqualTo(1);
        return page.at("/content/0");
    }

    String token(String username, PlatformRole role) throws Exception {
        tx.executeWithoutResult(t -> {
            PlatformUser u = new PlatformUser();
            u.setUsername(username);
            u.setFullName("Platform " + username);
            u.setPasswordHash(encoder.encode("Ops@2026x"));
            u.setMustChangePassword(false);
            u.setPlatformRole(role);
            platformUsers.save(u);
            guard.evictPlatform(u.getId());
        });
        return body(call(post("/api/platform/auth/login"), null, "{\"username\":\"" + username + "\",\"password\":\"Ops@2026x\"}")
                .andExpect(status().isOk())).get("accessToken").asString();
    }

    ResultActions call(AbstractMockHttpServletRequestBuilder<?> req, String token, String body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
