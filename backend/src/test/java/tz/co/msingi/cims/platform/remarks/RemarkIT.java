package tz.co.msingi.cims.platform.remarks;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b186: built-in remark suggestions - from the record, from what staff used before, and common ones. */
@IntegrationTest
class RemarkIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;

    AdmissionScenario s, other;
    String registrar, otherRegistrar;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "R" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        registrar = s.staffToken("registrar");
        String tenant2 = "R" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        TestData.Institution inst2 = data.institution(tenant2, BigDecimal.ZERO);
        data.staff(inst2.tenant(), "registrar", Role.REGISTRAR);
        other = new AdmissionScenario(mvc, json, tenant2, inst2);
        otherRegistrar = other.staffToken("registrar");
    }

    private List<String> texts(AdmissionScenario sc, String token, String query) throws Exception {
        var req = get("/api/remarks/suggestions");
        for (String kv : query.split("&")) {
            String[] p = kv.split("=", 2);
            req.param(p[0], java.net.URLDecoder.decode(p[1], java.nio.charset.StandardCharsets.UTF_8));
        }
        JsonNode r = sc.body(sc.call(req, token, null).andExpect(status().isOk()));
        List<String> out = new ArrayList<>();
        r.forEach(x -> out.add(x.get("text").asString()));
        return out;
    }

    @Test
    void suggestsFromTheRecordFromWhatWasUsedAndCommonOnes() throws Exception {
        // from the record: which documents were seen and which were not
        List<String> first = texts(s, registrar, "field=registry.first-registration&seen=Original%20academic%20certificates&missing=Original%20birth%20certificate");
        assertThat(first.get(0)).contains("Not presented: original birth certificate", "To bring before registration is approved");
        assertThat(first).contains("All original documents seen and verified.");
        assertThat(texts(s, registrar, "field=registry.first-registration&seen=A|B").get(0)).endsWith("All original documents seen and verified.");

        // used twice: offered; used once or with a phone number: not
        String used = "{\"items\":[{\"field\":\"registry.first-registration\",\"text\":\"Birth certificate to follow from RITA.\"},"
                + "{\"field\":\"registry.first-registration\",\"text\":\"Call him on 0755123456.\"}]}";
        s.call(post("/api/remarks/used"), registrar, used).andExpect(jsonPath("$.remembered").value(1));
        assertThat(texts(s, registrar, "field=registry.first-registration")).doesNotContain("Birth certificate to follow from RITA.");
        s.call(post("/api/remarks/used"), registrar, used).andExpect(status().isOk());
        assertThat(texts(s, registrar, "field=registry.first-registration")).contains("Birth certificate to follow from RITA.")
                .doesNotContain("Call him on 0755123456.");
        // another institution does not see it
        assertThat(texts(other, otherRegistrar, "field=registry.first-registration")).doesNotContain("Birth certificate to follow from RITA.");

        // removed: no longer offered, common ones too
        s.call(post("/api/remarks/hide"), registrar, "{\"field\":\"registry.first-registration\",\"text\":\"Birth certificate to follow from RITA.\"}").andExpect(status().isOk());
        s.call(post("/api/remarks/hide"), registrar, "{\"field\":\"registry.first-registration\",\"text\":\"Originals seen; copies kept in the student's file.\"}").andExpect(status().isOk());
        assertThat(texts(s, registrar, "field=registry.first-registration")).doesNotContain("Birth certificate to follow from RITA.",
                "Originals seen; copies kept in the student's file.");

        // an area's common ones serve its fields; a bad field name is refused
        assertThat(texts(s, registrar, "field=hostel.move")).contains("Room under repair.");
        s.call(get("/api/remarks/suggestions").param("field", "Bad Field"), registrar, null).andExpect(jsonPath("$.code").value("INVALID_FIELD"));
    }

    @Test
    void textBoxesRememberShortValuesButNoContactDetails() throws Exception {
        // b370: a text box (auto.*) remembers short values like a venue or a code, never an e-mail or a link
        String used = "{\"items\":[{\"field\":\"auto.joining-instructions.reporting-venue\",\"text\":\"Hall B\"},"
                + "{\"field\":\"auto.joining-instructions.reporting-venue\",\"text\":\"admissions@college.ac.tz\"},"
                + "{\"field\":\"auto.joining-instructions.reporting-venue\",\"text\":\"See www.college.ac.tz\"}]}";
        s.call(post("/api/remarks/used"), registrar, used).andExpect(jsonPath("$.remembered").value(1));
        s.call(post("/api/remarks/used"), registrar, used).andExpect(status().isOk());
        assertThat(texts(s, registrar, "field=auto.joining-instructions.reporting-venue")).containsExactly("Hall B");
        // a box's common values come in full, for the box to filter as one types
        assertThat(texts(s, registrar, "field=auto.ask-for-a-document.name")).contains("Birth certificate", "Medical examination form").hasSizeGreaterThan(6);
        // a remark still needs four letters
        s.call(post("/api/remarks/used"), registrar, "{\"items\":[{\"field\":\"registry.first-registration\",\"text\":\"OK\"}]}")
                .andExpect(jsonPath("$.remembered").value(0));
    }
}
