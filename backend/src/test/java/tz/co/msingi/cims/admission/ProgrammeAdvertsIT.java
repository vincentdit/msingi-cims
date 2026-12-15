package tz.co.msingi.cims.admission;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Programme pages and adverts: the public list and page of each programme on offer (fee and instalments from the approved fee
 * structure, requirements in English and Kiswahili, selling points), the short link with its preview card, the posters, the
 * institution's contacts and social media, and its logo.
 */
@IntegrationTest
class ProgrammeAdvertsIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;

    TestData.Institution inst;
    AdmissionScenario s;
    String admin, officer, accountant, bursar, viewer;
    @Autowired tz.co.msingi.cims.admission.service.NactvetRulesRefreshJob refreshJob;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "A" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, new BigDecimal("10000"));
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "accountant", Role.ACCOUNTANT);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "viewer", Role.MANAGEMENT_VIEWER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        admin = s.staffToken("admin");
        officer = s.staffToken("officer");
        accountant = s.staffToken("accountant");
        bursar = s.staffToken("bursar");
        viewer = s.staffToken("viewer");
    }

    @Test
    void publicProgrammePageWithFeesRequirementsAndSellingPoints() throws Exception {
        JsonNode list = s.body(s.call(get("/api/public/programmes"), null, null).andExpect(status().isOk()));
        assertThat(list.size()).isEqualTo(1);
        JsonNode a = list.get(0);
        assertThat(a.get("code").asString()).isEqualTo("BTCIT");
        assertThat(a.get("open").asBoolean()).isTrue();
        // the link is the programme's name (b99), never a code
        String key = a.get("key").asString();
        // b316: an NTA 4 programme offered alone keeps its own name (only levels offered together are one award)
        assertThat(key).startsWith("basic-technician-certificate-in-it-");
        assertThat(a.get("entries").size()).isZero();
        assertThat(a.get("path").asString()).isEqualTo("/p/" + key);
        s.call(get("/api/public/programmes/" + key), null, null).andExpect(status().isOk());
        s.call(get("/api/public/programmes/" + inst.windowProgrammeId()), null, null).andExpect(status().isOk());
        assertThat(a.path("fee").isMissingNode() || a.get("fee").isNull()).isTrue();   // no approved fee structure yet
        assertThat(a.get("requirementsEn").asString()).isEqualTo("Four CSEE (Form Four) passes at D or above, including Basic Mathematics (D or above).");
        assertThat(a.get("requirementsSw").asString()).isEqualTo("Ufaulu wa masomo manne kidato cha nne kwa daraja D au zaidi, yakiwemo Basic Mathematics (daraja D au zaidi).");

        // the year's fee and its instalments come from the approved fee structure
        approvedStructure();
        JsonNode fee = s.body(s.call(get("/api/public/programmes/btcit"), null, null).andExpect(status().isOk())).get("fee");
        assertThat(fee.get("total").decimalValue()).isEqualByComparingTo("1220000");
        assertThat(fee.get("instalments").asInt()).isEqualTo(2);
        assertThat(fee.get("firstInstalment").decimalValue()).isEqualByComparingTo("620000");

        // the admissions office writes the selling points (at most six short lines); viewers cannot
        String path = "/api/admission/windows/" + inst.windowId() + "/programmes/" + inst.windowProgrammeId() + "/highlights";
        s.call(put(path), officer, "{\"highlights\":\"Practical training at the hospital\\n\\n  Hostel on campus  \\n\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.highlights").value("Practical training at the hospital\nHostel on campus"));
        s.call(put(path), officer, "{\"highlights\":\"" + "x\\n".repeat(7) + "\"}").andExpect(status().is4xxClientError());
        s.call(put(path), officer, "{\"highlights\":\"" + "y".repeat(81) + "\"}").andExpect(status().is4xxClientError());
        s.call(put(path), viewer, "{\"highlights\":\"Mine\"}").andExpect(status().isForbidden());
        JsonNode hl = s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).get("highlights");
        assertThat(hl.size()).isEqualTo(2);
        assertThat(hl.get(1).asString()).isEqualTo("Hostel on campus");

        // a programme not on offer
        s.call(get("/api/public/programmes/NOPE"), null, null).andExpect(status().isNotFound());
    }

    @Test
    void shortLinkShowsPreviewCardAndOpensTheProgrammePage() throws Exception {
        String key = s.body(s.call(get("/api/public/programmes"), null, null)).get(0).get("key").asString();
        String html = s.text(s.call(get("/p/BTCIT").param("lang", "sw").param("src", "whatsapp").header("Host", "chuo.example.ac.tz")
                .header("X-Forwarded-Proto", "https"), null, null).andExpect(status().isOk()));
        assertThat(html).contains("<meta property=\"og:title\" content=\"Basic Technician Certificate in IT")
                .contains("og:image\" content=\"https://chuo.example.ac.tz/api/public/programmes/" + key + "/poster.png?format=square&#38;lang=sw\"")
                .contains("og:url\" content=\"https://chuo.example.ac.tz/p/" + key + "?lang=sw\"")
                .contains("Sifa: Ufaulu wa masomo manne")
                .contains("Mwisho wa maombi")
                .contains("location.replace(\"https://chuo.example.ac.tz/programmes/" + key + "?lang=sw&src=whatsapp\")");
        // no sign-in needed; a programme not on offer goes to the home page
        assertThat(s.text(s.call(get("/p/NOPE"), null, null).andExpect(status().isOk()))).contains("location.replace(").doesNotContain("og:image");
    }

    @Test
    void postersSquarePortraitPngAndPdf() throws Exception {
        byte[] png = s.call(get("/api/public/programmes/BTCIT/poster.png"), null, null).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png")).andReturn().getResponse().getContentAsByteArray();
        BufferedImage sq = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(sq.getWidth()).isEqualTo(1080);
        assertThat(Math.abs(sq.getHeight() - 1080)).isLessThanOrEqualTo(2);
        BufferedImage pt = ImageIO.read(new ByteArrayInputStream(s.call(get("/api/public/programmes/BTCIT/poster.png?format=portrait&lang=sw&download=true"), null, null)
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("advert-basic-technician-certificate-in-it-")))
                .andReturn().getResponse().getContentAsByteArray()));
        assertThat(Math.abs(pt.getHeight() - 1350)).isLessThanOrEqualTo(2);
        byte[] pdf = s.call(get("/api/public/programmes/BTCIT/poster.pdf"), null, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("%PDF");
    }

    @Test
    void contactsSocialMediaAndLogo() throws Exception {
        s.call(put("/api/admin/institution/profile"), admin, "{\"contactEmail\":\"info@chuo.ac.tz\",\"contactPhone\":\"0754 000 111\","
                + "\"admissionsEmail\":\"Udahili@Chuo.ac.tz\",\"phones\":[\"0754 000 111\",\"0713-222-333\",\"\"],\"website\":\"chuo.ac.tz\","
                + "\"whatsapp\":\"+255 754 000 111\",\"facebook\":\"chuoafyankinga\",\"instagram\":\"@chuo_afya\",\"youtube\":null,\"tiktok\":\"\",\"x\":null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.admissionsEmail").value("udahili@chuo.ac.tz"))
                .andExpect(jsonPath("$.phones.length()").value(1))       // the main phone is not repeated
                .andExpect(jsonPath("$.phones[0]").value("0713 222 333"))
                .andExpect(jsonPath("$.website").value("https://chuo.ac.tz"))
                .andExpect(jsonPath("$.facebook").value("https://facebook.com/chuoafyankinga"))
                .andExpect(jsonPath("$.instagram").value("https://instagram.com/chuo_afya"));
        s.call(put("/api/admin/institution/profile"), admin, "{\"contactEmail\":\"not-an-email\",\"phones\":[]}").andExpect(jsonPath("$.code").value("INVALID_EMAIL"));
        s.call(put("/api/admin/institution/profile"), admin, "{\"phones\":[\"12ab\"]}").andExpect(jsonPath("$.code").value("INVALID_PHONE"));
        s.call(put("/api/admin/institution/profile"), viewer, "{\"phones\":[]}").andExpect(status().isForbidden());
        assertThat(s.body(s.call(get("/api/admin/institution/profile"), admin, null)).get("whatsapp").asString()).isEqualTo("+255 754 000 111");

        // the logo: PNG or JPEG, at least 200 pixels wide; shown to the public and on the posters
        s.call(logo(png(150, 150), "small.png"), admin, null).andExpect(status().is4xxClientError());
        byte[] logo = png(300, 300);
        s.call(logo(logo, "logo.png"), admin, null).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("LOGO"));
        String url = s.body(s.call(get("/api/public/institution"), null, null)).at("/logo/url").asString();
        assertThat(url).startsWith("/api/public/institution/photos/logo");
        // the logo is not the campus photo; the poster renders with it
        assertThat(s.body(s.call(get("/api/public/institution"), null, null)).path("campusPhoto").isMissingNode()
                || s.body(s.call(get("/api/public/institution"), null, null)).get("campusPhoto").isNull()).isTrue();
        s.call(get("/api/public/programmes/BTCIT/poster.png"), null, null).andExpect(status().isOk());
    }

    @Test
    void theCollegeChoosesItsColoursAndSignInPage() throws Exception {
        String path = "/api/admin/institution/appearance";
        JsonNode a = s.body(s.call(get(path), admin, null).andExpect(status().isOk()));
        assertThat(a.get("signInBackground").asString()).isEqualTo("PLAIN");
        // white writing must stay readable on the main colour
        s.call(put(path), admin, "{\"primaryColor\":\"#F5E663\",\"accentColor\":\"#12715B\",\"signInBackground\":\"PLAIN\"}")
                .andExpect(jsonPath("$.code").value("COLOUR_TOO_LIGHT"));
        s.call(put(path), admin, "{\"primaryColor\":\"blue\",\"accentColor\":\"#12715B\"}").andExpect(jsonPath("$.code").value("INVALID_COLOUR"));
        s.call(put(path), admin, "{\"primaryColor\":\"#8E2430\",\"accentColor\":\"#12715B\",\"signInBackground\":\"VIDEO\"}")
                .andExpect(jsonPath("$.code").value("INVALID_BACKGROUND"));
        s.call(put(path), viewer, "{\"primaryColor\":\"#8E2430\",\"accentColor\":\"#12715B\"}").andExpect(status().isForbidden());
        s.call(put(path), admin, "{\"primaryColor\":\"8e2430\",\"accentColor\":\"#12715B\",\"signInTitle\":\"  Chuo cha Afya  \","
                + "\"signInMessage\":\"Semester registration closes on 15 March.\",\"signInBackground\":\"colour\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.primaryColor").value("#8E2430")).andExpect(jsonPath("$.signInTitle").value("Chuo cha Afya"));
        // every page gets it with the institution: the theme, the sign-in pages, the installed app
        JsonNode pub = s.body(s.call(get("/api/public/institution"), null, null));
        assertThat(pub.at("/branding/primaryColor").asString()).isEqualTo("#8E2430");
        assertThat(pub.at("/branding/signInMessage").asString()).isEqualTo("Semester registration closes on 15 March.");
        assertThat(pub.at("/branding/signInBackground").asString()).isEqualTo("COLOUR");
        assertThat(s.call(get("/api/public/manifest.webmanifest"), null, null).andReturn().getResponse().getContentAsString()).contains("#8E2430");
        // the contacts are kept when the look changes, and the other way round
        s.call(put("/api/admin/institution/profile"), admin, "{\"contactEmail\":\"info@chuo.ac.tz\",\"phones\":[],\"website\":\"chuo.ac.tz\"}").andExpect(status().isOk());
        assertThat(s.body(s.call(get(path), admin, null)).get("signInTitle").asString()).isEqualTo("Chuo cha Afya");
        s.call(put(path), admin, "{\"primaryColor\":\"#1F4E8C\",\"accentColor\":\"#12715B\"}").andExpect(jsonPath("$.signInBackground").value("PLAIN"));
        assertThat(s.body(s.call(get("/api/admin/institution/profile"), admin, null)).get("website").asString()).isEqualTo("https://chuo.ac.tz");
    }

    static byte[] png(int w, int h) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    @Test
    void eachProgrammeCanHaveItsOwnPhoto() throws Exception {
        long pid = inst.programmeId();
        String path = "/api/academic/programmes/" + pid + "/photo";
        // b310: none yet: the page uses the built-in picture
        s.call(get(path), admin, null).andExpect(status().isNoContent());
        assertThat(s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).hasNonNull("photoUrl")).isFalse();
        s.call(photo(path, png(500, 300)), admin, null).andExpect(jsonPath("$.code").value("PHOTO_TOO_SMALL"));
        s.call(photo(path, new byte[]{1, 2, 3, 4}), admin, null).andExpect(jsonPath("$.code").value("PHOTO_TYPE"));
        s.call(photo(path, png(1000, 600)), viewer, null).andExpect(status().isForbidden());
        String url = s.body(s.call(photo(path, png(1000, 600)), admin, null).andExpect(status().isOk())).get("url").asString();
        assertThat(url).startsWith("/api/public/programme-photos/" + pid + "?v=0");
        assertThat(s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).get("photoUrl").asString()).isEqualTo(url);
        byte[] served = s.call(get("/api/public/programme-photos/" + pid), null, null).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png")).andReturn().getResponse().getContentAsByteArray();
        assertThat(ImageIO.read(new ByteArrayInputStream(served)).getWidth()).isEqualTo(1000);
        // replaced: a new address, so browsers fetch the new one; removed: back to the built-in picture
        assertThat(s.body(s.call(photo(path, png(1200, 700)), admin, null).andExpect(status().isOk())).get("url").asString()).endsWith("?v=1");
        s.call(delete(path), admin, null).andExpect(status().isNoContent());
        s.call(get("/api/public/programme-photos/" + pid), null, null).andExpect(status().isNotFound());
        assertThat(s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).hasNonNull("photoUrl")).isFalse();
    }

    @Test
    void aProgrammeOnHeslbsLoanListSaysSo() throws Exception {
        String path = "/api/academic/programmes/" + inst.programmeId() + "/heslb";
        // b311: not on the list until the college says so
        assertThat(s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).hasNonNull("heslbCluster")).isFalse();
        s.call(put(path), admin, "{\"cluster\":3}").andExpect(jsonPath("$.code").value("HESLB_CLUSTER"));
        s.call(put(path), viewer, "{\"cluster\":1}").andExpect(status().isForbidden());
        s.call(put(path), admin, "{\"cluster\":1}").andExpect(status().isOk()).andExpect(jsonPath("$.heslbCluster").value(1));
        assertThat(s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).get("heslbCluster").asInt()).isEqualTo(1);
        assertThat(s.body(s.call(get("/api/public/windows"), null, null)).get(0).get("programmes").get(0).get("heslbCluster").asInt()).isEqualTo(1);
        s.call(get("/api/public/programmes/BTCIT/poster.png?lang=sw"), null, null).andExpect(status().isOk());
        s.call(put(path), admin, "{\"cluster\":null}").andExpect(status().isOk());
        // b312: re-reading NACTVET's requirements changes nothing for a programme NACTVET's catalogue does not hold
        s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-rules/refresh"), admin, null).andExpect(jsonPath("$.changed").value(0));
        s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-rules/refresh"), viewer, null).andExpect(status().isForbidden());
        // b390: checking NACTVET for updates reads NACTVET's catalogue afresh, then says which programmes changed and which NACTVET does not list
        JsonNode check = s.body(s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-rules/check"), admin, null).andExpect(status().isOk()));
        assertThat(check.get("checked").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(check.get("changed")).isEmpty();
        assertThat(check.get("notInCatalogue").size()).isEqualTo(check.get("checked").asInt());
        assertThat(check.hasNonNull("readAt")).isTrue();
        s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-rules/check"), viewer, null).andExpect(status().isForbidden());
        // b314: the start-up and nightly re-read goes through every institution without failing
        assertThat(refreshJob.runNow()).isGreaterThanOrEqualTo(0);
        assertThat(s.body(s.call(get("/api/public/programmes/BTCIT"), null, null)).hasNonNull("heslbCluster")).isFalse();
    }

    MockMultipartHttpServletRequestBuilder photo(String path, byte[] bytes) {
        MockMultipartHttpServletRequestBuilder b = multipart(path);
        b.file(new MockMultipartFile("file", "photo.png", "application/octet-stream", bytes));
        b.with(r -> { r.setMethod("PUT"); return r; });
        return b;
    }

    MockMultipartHttpServletRequestBuilder logo(byte[] bytes, String name) {
        MockMultipartHttpServletRequestBuilder b = multipart("/api/admin/institution/photos/logo");
        b.file(new MockMultipartFile("file", name, "application/octet-stream", bytes));
        b.with(r -> { r.setMethod("PUT"); return r; });
        return b;
    }

    private void approvedStructure() throws Exception {
        long yearId = s.body(s.call(get("/api/admission/windows/" + inst.windowId()), officer, null)).get("academicYearId").asLong();
        long reg = s.body(s.call(post("/api/finance/fee-items"), accountant,
                "{\"code\":\"REG\",\"name\":\"Registration fee\",\"category\":\"REGISTRATION\",\"allocationPriority\":10,\"active\":true}")).get("id").asLong();
        long tuition = s.body(s.call(post("/api/finance/fee-items"), accountant,
                "{\"code\":\"TUITION\",\"name\":\"Tuition fee\",\"category\":\"TUITION\",\"allocationPriority\":50,\"active\":true}")).get("id").asLong();
        long id = s.body(s.call(post("/api/finance/fee-structures"), accountant, "{\"academicYearId\":" + yearId + ",\"programmeId\":" + inst.programmeId()
                + ",\"yearOfStudy\":1,\"lines\":[{\"feeItemId\":" + reg + ",\"amount\":20000,\"instalment\":1},{\"feeItemId\":" + tuition
                + ",\"amount\":600000,\"instalment\":1},{\"feeItemId\":" + tuition + ",\"amount\":600000,\"instalment\":2}]}")).get("id").asLong();
        s.call(post("/api/finance/fee-structures/" + id + "/approve"), bursar, null).andExpect(status().isOk());
    }
}
