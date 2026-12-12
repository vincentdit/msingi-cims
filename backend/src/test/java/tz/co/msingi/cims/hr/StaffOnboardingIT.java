package tz.co.msingi.cims.hr;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * b294: staff onboarding. Records made from the staff accounts already in CIMS, their missing details filled in with the downloaded file,
 * sign-in accounts made by import with the username rule (firstname.lastname) and a temporary password sent by SMS that runs out.
 */
@IntegrationTest
class StaffOnboardingIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired PasswordEncoder encoder;

    AdmissionScenario s;
    TestData.Institution inst;
    String tenant, hr, admin, lecturer;
    long departmentId;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "O" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        departmentId = db(() -> jdbc.queryForObject("select department_id from programmes where id = ?", Long.class, inst.programmeId()));
        data.staff(inst.tenant(), "hr", Role.HR_OFFICER);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        data.staffScoped(inst.tenant(), "hod", Role.HEAD_OF_DEPARTMENT, "DEPARTMENT", departmentId);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        hr = s.staffToken("hr");
        admin = s.staffToken("admin");
        lecturer = s.staffToken("lecturer");
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private JsonNode importFile(byte[] file, String name, String token) throws Exception {
        String type = name.endsWith(".csv") ? "text/csv" : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        return s.body(mvc.perform(multipart("/api/hr/staff/import").file(new MockMultipartFile("file", name, type, file))
                .header("X-Tenant", tenant).header("Authorization", "Bearer " + token)).andExpect(status().isOk()));
    }

    @Test
    void accountsBecomeStaffRecordsAndTheGapsAreFilledFromTheDownloadedFile() throws Exception {
        JsonNode ov = s.body(s.call(get("/api/hr/overview"), hr, null));
        int accounts = ov.get("accountsWithoutRecord").asInt();
        assertThat(accounts).isGreaterThanOrEqualTo(4);
        s.call(post("/api/hr/staff/from-accounts"), lecturer, null).andExpect(status().isForbidden());
        s.call(post("/api/hr/staff/from-accounts"), hr, null).andExpect(status().isOk()).andExpect(jsonPath("$.added").value(accounts));
        ov = s.body(s.call(get("/api/hr/overview"), hr, null));
        assertThat(ov.get("accountsWithoutRecord").asInt()).isZero();
        assertThat(ov.get("missingDetails").asInt()).isEqualTo(accounts);
        // the lecturer and the head of department are academic; the head of department has the department; each has the next staff number
        var hod = db(() -> jdbc.queryForMap("""
                select m.category, m.department_id, m.staff_no, m.gender from staff_members m join user_accounts u on u.id = m.user_id where u.username = 'hod'"""));
        assertThat(hod.get("category")).isEqualTo("ACADEMIC");
        assertThat(((Number) hod.get("department_id")).longValue()).isEqualTo(departmentId);
        assertThat((String) hod.get("staff_no")).startsWith(tenant + "/STF/");
        assertThat(hod.get("gender")).isNull();
        // a second run finds nobody left
        s.call(post("/api/hr/staff/from-accounts"), hr, null).andExpect(jsonPath("$.added").value(0));

        // b303: the missing-details file: only the staff with gaps, under a title, the empty required cells shaded red
        byte[] xlsx = s.call(get("/api/hr/staff/missing-details.xlsx"), hr, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        int h = StaffMissingDetailsSheet.HEADING_ROW - 1;
        byte[] filled;
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var sheet = wb.getSheetAt(0);
            Map<String, Integer> col = new HashMap<>();
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).endsWith("Staff details to complete");
            for (var c : sheet.getRow(h)) col.put(c.getStringCellValue().replace(" *", ""), c.getColumnIndex());
            assertThat(sheet.getLastRowNum()).isEqualTo(h + accounts);
            var gender = sheet.getRow(h + 1).getCell(col.get("Gender"));
            assertThat(gender.getStringCellValue()).isEmpty();
            assertThat(((org.apache.poi.xssf.usermodel.XSSFCellStyle) gender.getCellStyle()).getFillForegroundXSSFColor().getARGBHex()).endsWith("FDE2E1");
            assertThat(sheet.getRow(h + 1).getCell(col.get("Staff no")).getStringCellValue()).startsWith(tenant + "/STF/");
            assertThat(sheet.getDataValidations()).isNotEmpty();
            for (int r = h + 1; r <= h + accounts; r++) {
                var row = sheet.getRow(r);
                row.getCell(col.get("Gender")).setCellValue("Female");
                if (row.getCell(col.get("Category")).getStringCellValue().isEmpty()) row.getCell(col.get("Category")).setCellValue("Administrative");
                row.getCell(col.get("Employment")).setCellValue("Permanent");
            }
            // and one new person with an account asked for: as the HR officer, no account is made
            var row = sheet.createRow(h + accounts + 1);
            String[][] v = {{"Staff no", "NEW-001"}, {"Full name", "Neema Kweka"}, {"Gender", "Female"}, {"Category", "Academic"},
                    {"Employment", "Permanent"}, {"Phone", "0713000111"}, {"Create sign-in account", "Yes"}};
            for (String[] x : v) row.createCell(col.get(x[0])).setCellValue(x[1]);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            filled = out.toByteArray();
        }
        JsonNode res = importFile(filled, "staff.xlsx", hr);
        assertThat(res.get("added").asInt()).isEqualTo(1);
        assertThat(res.get("updated").asInt()).isEqualTo(accounts);
        assertThat(res.get("accountsSent").asInt()).isZero();
        assertThat(res.get("problems").toString()).contains("only the Institution Administrator");
        ov = s.body(s.call(get("/api/hr/overview"), hr, null));
        assertThat(ov.get("missingDetails").asInt()).isZero();
        // the HOD kept the department and the academic category; only the gaps changed
        var after = db(() -> jdbc.queryForMap("""
                select m.category, m.department_id, m.gender, m.employment from staff_members m join user_accounts u on u.id = m.user_id where u.username = 'hod'"""));
        assertThat(after.get("category")).isEqualTo("ACADEMIC");
        assertThat(after.get("gender")).isEqualTo("F");
        assertThat(after.get("employment")).isEqualTo("PERMANENT");
    }

    @Test
    void theAdministratorsImportMakesAccountsWithTheUsernameRuleAndSendsThem() throws Exception {
        String csv = "Staff no,Full name,Gender,Category,Employment,Phone,Email,Create sign-in account,CIMS role\n"
                + "NEW-002,Neema Kweka,Female,Academic,Permanent,0713000222,neema.k@example.com,Yes,\n"
                + "NEW-003,Neema Kweka,Female,Academic,Permanent,0713000333,,Yes,\n"
                + "NEW-004,Peter Mollel,Male,Support,Permanent,0713000444,,Yes,Head of Department\n"
                + "NEW-005,Ali Juma,Male,Support,Permanent,,,Yes,Accountant / Finance Officer\n"
                + "NEW-006,Rehema Said,Female,Administrative,Permanent,0713000666,,Yes,Institution Administrator\n"
                + "NEW-007,Omari Said,Male,Administrative,Contract,0713000777,,Yes,Bursar / Finance Manager\n";
        JsonNode res = importFile(csv.getBytes(StandardCharsets.UTF_8), "staff.csv", admin);
        String problems = res.get("problems").toString();
        // NEW-007 is refused as a record (a contract needs its end date): no account either
        assertThat(res.get("added").asInt()).isEqualTo(5);
        assertThat(res.get("accountsSent").asInt()).isEqualTo(2);
        assertThat(problems).contains("neema.kweka made").contains("neema.kweka2 made").contains("needs the department")
                .contains("Give a phone number or an email address").contains("is given by hand under Users & roles").contains("Give the date the contract ends");

        var u = db(() -> jdbc.queryForMap("""
                select u.id, u.must_change_password, u.temporary_password_expires_at > now() as fresh, u.phone, r.role, m.staff_no
                from user_accounts u join user_roles r on r.user_id = u.id join staff_members m on m.user_id = u.id where u.username = 'neema.kweka'"""));
        assertThat(u.get("must_change_password")).isEqualTo(true);
        assertThat(u.get("fresh")).isEqualTo(true);
        assertThat(u.get("role")).isEqualTo("LECTURER");
        assertThat(u.get("staff_no")).isEqualTo("NEW-002");
        // the SMS went out with the username and the password masked in the log; an email too
        List<String> sms = db(() -> jdbc.queryForList("select body from messages where template_code = 'STAFF_ACCOUNT' and phone like '%713000222'", String.class));
        assertThat(sms).hasSize(1);
        assertThat(sms.get(0)).contains("neema.kweka").contains("******").contains("30 minutes");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from email_messages where to_address = 'neema.k@example.com'", Integer.class))).isEqualTo(1);

        // the temporary password runs out
        db(() -> jdbc.update("update user_accounts set password_hash = ?, temporary_password_expires_at = now() - interval '1 minute' where username = 'neema.kweka'",
                encoder.encode("Temp#2026xyz")));
        s.call(post("/api/auth/login"), null, "{\"username\":\"neema.kweka\",\"password\":\"Temp#2026xyz\"}")
                .andExpect(jsonPath("$.code").value("TEMPORARY_PASSWORD_EXPIRED"));
        db(() -> jdbc.update("update user_accounts set temporary_password_expires_at = now() + interval '5 minutes' where username = 'neema.kweka'"));
        s.call(post("/api/auth/login"), null, "{\"username\":\"neema.kweka\",\"password\":\"Temp#2026xyz\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.mustChangePassword").value(true));

        // new sign-in details: the administrator only
        long id = ((Number) u.get("id")).longValue();
        s.call(post("/api/admin/users/" + id + "/send-sign-in"), hr, null).andExpect(status().isForbidden());
        s.call(post("/api/admin/users/" + id + "/send-sign-in"), admin, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("neema.kweka")).andExpect(jsonPath("$.bySms").value(true));
        s.call(post("/api/auth/login"), null, "{\"username\":\"neema.kweka\",\"password\":\"Temp#2026xyz\"}").andExpect(status().is4xxClientError());

        // the rule, for the New user form
        s.call(get("/api/admin/users/username").param("fullName", "Neema Kweka"), admin, null).andExpect(jsonPath("$.suggested").value("neema.kweka3"));
        s.call(get("/api/admin/users/username").param("fullName", "Neema Kweka").param("username", "neema.kweka"), admin, null)
                .andExpect(jsonPath("$.taken").value(true)).andExpect(jsonPath("$.followsRule").value(true));
        s.call(get("/api/admin/users/username").param("fullName", "Neema Kweka").param("username", "neema"), admin, null)
                .andExpect(jsonPath("$.taken").value(false)).andExpect(jsonPath("$.followsRule").value(false));
    }
}
