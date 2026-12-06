package tz.co.msingi.cims.platform.imports;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Data migration with validation and sign-off (BR-39 / FR-ADM-S07) and students selected by external bodies (BR-08 / FR-ADM-15). */
@IntegrationTest
class ImportIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired tz.co.msingi.cims.integration.necta.NectaClient necta;

    AdmissionScenario s;
    TestData.Institution inst;
    String tenant, registrar, admin, bursar, accountant, officer, lecturer, auditor;

    @BeforeEach
    void setUp() throws Exception {
        tenant = "I" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "registrar", Role.REGISTRAR);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "bursar", Role.BURSAR);
        data.staff(inst.tenant(), "accountant", Role.ACCOUNTANT);
        data.staff(inst.tenant(), "auditor", Role.AUDITOR);
        data.staff(inst.tenant(), "lecturer", Role.LECTURER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        registrar = s.staffToken("registrar");
        admin = s.staffToken("admin");
        bursar = s.staffToken("bursar");
        accountant = s.staffToken("accountant");
        auditor = s.staffToken("auditor");
        officer = s.staffToken("officer");
        lecturer = s.staffToken("lecturer");
    }

    private <T> T db(Supplier<T> work) {
        return TenantContext.callAs(inst.info(), () -> tx.execute(x -> work.get()));
    }

    private ResultActions upload(String token, String kind, String name, byte[] file, String query) throws Exception {
        var req = multipart("/api/imports/" + kind + (query == null ? "" : "?" + query)).file(new MockMultipartFile("file", name, "text/csv", file));
        req.header("X-Tenant", tenant).header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    private static final String STUDENTS = """
            registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,email,nationality,programme_code,entry_year,intake_code,year_of_study,status
            OLD/19/0001,Asha,Juma,Mwinyi,F,14/03/2001,0712000001,,Tanzanian,BTCIT,2019/20,SEPTEMBER,2,ACTIVE
            OLD/19/0002,Baraka,,Said,Male,2000-07-01,0712000002,baraka@example.com,,BTCIT,2019,SEPTEMBER,1,
            """;

    @Test
    void studentsAreCheckedSignedOffByAnotherPersonAndBroughtIn() throws Exception {
        String bad = STUDENTS + "OLD/19/0001,Neema,,Kato,X,2001-01-01,0712000003,,,NOPE,2019/2020,SEPTEMBER,9,ACTIVE\n";
        JsonNode b1 = s.body(upload(registrar, "STUDENTS", "students.csv", bad.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        assertThat(b1.get("totalRows").asInt()).isEqualTo(3);
        assertThat(b1.get("errorRows").asInt()).isEqualTo(1);
        assertThat(b1.get("errors").toString()).contains("Appears twice in the file", "Use M or F", "No programme with this code", "Must be from 1 to 8");
        String report = s.text(s.call(get("/api/imports/batches/" + b1.get("id").asLong() + "/errors.csv"), registrar, null).andExpect(status().isOk()));
        assertThat(report).contains("Row,Column,Problem", "4,sex,Use M or F");
        s.call(post("/api/imports/batches/" + b1.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.code").value("IMPORT_HAS_ERRORS"));
        s.call(post("/api/imports/batches/" + b1.get("id").asLong() + "/discard"), registrar, null).andExpect(jsonPath("$.status").value("DISCARDED"));

        JsonNode b2 = s.body(upload(registrar, "STUDENTS", "students.csv", STUDENTS.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        assertThat(b2.get("errorRows").asInt()).isZero();
        assertThat(b2.get("notes").toString()).contains("Academic year 2019/2020 will be added");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from students", Integer.class))).isZero();   // nothing yet
        s.call(post("/api/imports/batches/" + b2.get("id").asLong() + "/apply"), registrar, null).andExpect(jsonPath("$.code").value("SIGN_OFF_OWN"));
        s.call(post("/api/imports/batches/" + b2.get("id").asLong() + "/apply"), lecturer, null).andExpect(status().isForbidden());
        s.call(post("/api/imports/batches/" + b2.get("id").asLong() + "/apply"), admin, "{\"note\":\"Checked against the 2019 register\"}")
                .andExpect(jsonPath("$.status").value("APPLIED")).andExpect(jsonPath("$.summary.students").value(2))
                .andExpect(jsonPath("$.summary.academicYearsAdded[0]").value("2019/2020"));
        assertThat(db(() -> jdbc.queryForObject("select count(*) from students where import_batch_id is not null and status = 'ACTIVE'", Integer.class))).isEqualTo(2);

        // the same file again: the students are there now
        JsonNode b3 = s.body(upload(registrar, "STUDENTS", "students.csv", STUDENTS.getBytes(StandardCharsets.UTF_8), null));
        assertThat(b3.get("errors").toString()).contains("Already in CIMS");

        // a migrated student sets a password with the phone and signs in to the student portal by registration number
        String code = s.body(s.call(post("/api/applicant-auth/forgot-password"), null, "{\"phone\":\"0712000001\"}")).get("devOtp").asString();
        s.call(post("/api/applicant-auth/reset-password"), null, "{\"phone\":\"0712000001\",\"code\":\"" + code + "\",\"newPassword\":\"Mbuyu#Kijani83\"}")
                .andExpect(status().is2xxSuccessful());
        String studentToken = s.body(s.call(post("/api/student-auth/login"), null, "{\"login\":\"OLD/19/0001\",\"password\":\"Mbuyu#Kijani83\"}")
                .andExpect(status().isOk())).get("accessToken").asString();

        // results from before CIMS, from an Excel file
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sh = wb.createSheet();
            String[][] rows = {
                    {"Registration No", "Academic Year", "Semester", "Year of study", "Module code", "Module title", "Credits", "Marks", "Grade", "Points", "GPA", "CGPA", "Decision"},
                    {"OLD/19/0001", "2019/2020", "1", "1", "ITU 04101", "Computer Applications", "12", "68", "B", "3", "3.4", "3.4", "PASS"},
                    {"OLD/19/0001", "2019/2020", "1", "1", "ITU 04102", "Communication Skills", "8", "75", "A", "4", "3.4", "3.4", "PASS"}};
            for (int r = 0; r < rows.length; r++) for (int c = 0; c < rows[r].length; c++) sh.createRow(r).getCell(c);
            for (int r = 0; r < rows.length; r++) { var row = sh.getRow(r); for (int c = 0; c < rows[r].length; c++) row.createCell(c).setCellValue(rows[r][c]); }
            wb.write(out);
            xlsx = out.toByteArray();
        }
        JsonNode res = s.body(upload(registrar, "RESULTS", "results.xlsx", xlsx, null).andExpect(status().isCreated()));
        assertThat(res.get("errorRows").asInt()).isZero();
        s.call(post("/api/imports/batches/" + res.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.summary.modules").value(2));
        Long studentId = db(() -> jdbc.queryForObject("select id from students where registration_no = 'OLD/19/0001'", Long.class));
        s.call(get("/api/registry/students/" + studentId + "/earlier-results"), registrar, null)
                .andExpect(jsonPath("$[0].gpa").value(3.4)).andExpect(jsonPath("$[0].modules.length()").value(2));

        // b136: past graduates, after their student records: an approved list per year, the student graduated, AVN kept
        String grads = "registration_no,graduation_year,ceremony_date,award_name,classification,cgpa,completed_semester,certificate_no,avn\n"
                + "OLD/19/0002,2021,2021-11-20,Technician Certificate in IT,Pass,2.9,,CERT/21/9,AVN-21-9\n"
                + "NOBODY/1,2021,,Technician Certificate in IT,,,,,\n"
                + "OLD/19/0002,2030,,X,,,,,\n";
        JsonNode g1 = s.body(upload(registrar, "GRADUATES", "graduates.csv", grads.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        assertThat(g1.get("errors").toString()).contains("import the student first", "Appears twice in the file");
        s.call(post("/api/imports/batches/" + g1.get("id").asLong() + "/discard"), registrar, null).andExpect(status().isOk());
        String good = "registration_no,graduation_year,ceremony_date,award_name,classification,cgpa,completed_semester,certificate_no,avn\n"
                + "OLD/19/0002,2021,2021-11-20,Technician Certificate in IT,Pass,2.9,,CERT/21/9,AVN-21-9\n";
        JsonNode g2 = s.body(upload(registrar, "GRADUATES", "graduates.csv", good.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        assertThat(g2.get("errorRows").asInt()).isZero();
        s.call(post("/api/imports/batches/" + g2.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.summary.graduates").value(1))
                .andExpect(jsonPath("$.summary.lists").value(1));
        assertThat(db(() -> jdbc.queryForObject("""
                select g.name || '|' || g.status || '|' || d.nactvet_avn || '|' || s.status from graduands d join graduations g on g.id = d.graduation_id
                join students s on s.id = d.student_id where s.registration_no = 'OLD/19/0002'""", String.class)))
                .isEqualTo("Past graduates 2021 (20 November 2021)|APPROVED|AVN-21-9|GRADUATED");
        JsonNode g3 = s.body(upload(registrar, "GRADUATES", "graduates.csv", good.getBytes(StandardCharsets.UTF_8), null));
        assertThat(g3.get("errors").toString()).contains("Already on a graduation list in CIMS");

        // opening balances: owed and in credit, by the Bursar's office, signed off by another member of it
        // b217: with the old system's payment reference and method; a method not on the list is refused
        String wrongMethod = "registration_no,amount,as_at,description,payment_reference,payment_method\nOLD/19/0001,350000,2026-06-30,,RCT 1,Pigeon\n";
        JsonNode wrong = s.body(upload(accountant, "BALANCES", "balances.csv", wrongMethod.getBytes(StandardCharsets.UTF_8), null));
        assertThat(wrong.toString()).contains("Choose one of: Mobile money, M-Pesa");
        String balances = "registration_no,amount,as_at,description,payment_reference,payment_method\nOLD/19/0001,350000,2026-06-30,,,\n"
                + "OLD/19/0002,-20000,2026-06-30,Overpaid in 2025/2026,RCT/2026/00451,mpesa\n";
        JsonNode bal = s.body(upload(accountant, "BALANCES", "balances.csv", balances.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        upload(registrar, "BALANCES", "balances.csv", balances.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isForbidden());
        // b218: the Bursar approves, then the Internal Auditor gives the final approval, which applies the file
        long balId = bal.get("id").asLong();
        upload(auditor, "BALANCES", "balances.csv", balances.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isForbidden());
        s.call(post("/api/imports/batches/" + balId + "/apply"), auditor, null).andExpect(jsonPath("$.code").value("BURSAR_APPROVAL_FIRST"));
        s.call(post("/api/imports/batches/" + balId + "/approve"), accountant, null).andExpect(status().isForbidden());
        s.call(post("/api/imports/batches/" + balId + "/approve"), bursar, "{\"note\":\"Agreed with the ledger\"}")
                .andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.approvalNote").value("Agreed with the ledger"));
        assertThat(db(() -> jdbc.queryForObject("select count(*) from invoices where purpose = 'OPENING_BALANCE'", Integer.class))).isZero();
        s.call(post("/api/imports/batches/" + balId + "/apply"), bursar, null).andExpect(status().isForbidden());
        s.call(post("/api/imports/batches/" + balId + "/apply"), auditor, "{\"note\":\"Final\"}")
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.summary.amountOwed").value(350000)).andExpect(jsonPath("$.summary.amountInCredit").value(20000));
        assertThat(db(() -> jdbc.queryForObject("""
                select total_amount from invoices where purpose = 'OPENING_BALANCE' and payer_id = (select id from students where registration_no = 'OLD/19/0001')""",
                BigDecimal.class))).isEqualByComparingTo("350000");
        assertThat(db(() -> jdbc.queryForObject("""
                select sum(p.unallocated_amount) from payments p join invoices i on i.id = p.invoice_id
                where i.payer_id = (select id from students where registration_no = 'OLD/19/0002')""", BigDecimal.class))).isEqualByComparingTo("20000");
        assertThat(db(() -> jdbc.queryForObject("""
                select p.psp_receipt_no || ' ' || p.channel from payments p join invoices i on i.id = p.invoice_id
                where i.payer_id = (select id from students where registration_no = 'OLD/19/0002')""", String.class))).isEqualTo("RCT/2026/00451 M-Pesa");

        // the migrated student (no application in CIMS) sees the portal and the opening balance, and can get its payment reference
        s.call(get("/api/student/dashboard"), studentToken, null).andExpect(status().isOk());
        JsonNode account = s.body(s.call(get("/api/student/account"), studentToken, null).andExpect(status().isOk()));
        assertThat(account.get("balance").decimalValue()).isEqualByComparingTo("350000");
        long opening = account.at("/invoices/0/id").asLong();
        s.call(post("/api/student/invoices/" + opening + "/control-number"), studentToken, null).andExpect(status().isOk());

        // b228: payments made outside CIMS, several per student, each reference once; Bursar then Internal Auditor; set against what is owed
        String badPays = "registration_no,amount,paid_date,payment_method,payment_reference,description\n"
                + "OLD/19/0001,200000,01/10/2026,NMB,GWX1,\nOLD/19/0001,5000,02/10/2026,NMB,GWX1,\nOLD/19/0001,5000,02/10/2026,NMB,RCT/2026/00451,\n";
        JsonNode badFile = s.body(upload(accountant, "PAYMENTS", "payments.csv", badPays.getBytes(StandardCharsets.UTF_8), null));
        assertThat(badFile.get("errors").toString()).contains("Appears twice in the file", "Already recorded in CIMS");
        long sms = db(() -> jdbc.queryForObject("select count(*) from messages", Long.class));
        String pays = "registration_no,amount,paid_date,payment_method,payment_reference,description\n"
                + "OLD/19/0001,200000,01/10/2026,NMB,GWX103518057708,Fees\nOLD/19/0001,172000,22/11/2026,M-Pesa,QK81HS2L0P,\n";
        long payId = s.body(upload(accountant, "PAYMENTS", "payments.csv", pays.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.errorRows").value(0))).get("id").asLong();
        s.call(post("/api/imports/batches/" + payId + "/apply"), auditor, null).andExpect(jsonPath("$.code").value("BURSAR_APPROVAL_FIRST"));
        s.call(post("/api/imports/batches/" + payId + "/approve"), bursar, null).andExpect(jsonPath("$.status").value("APPROVED"));
        s.call(post("/api/imports/batches/" + payId + "/apply"), auditor, null).andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.summary.payments").value(2)).andExpect(jsonPath("$.summary.amountInCredit").value(22000));
        JsonNode after = s.body(s.call(get("/api/student/account"), studentToken, null));
        assertThat(after.get("balance").decimalValue()).isEqualByComparingTo("0");
        assertThat(db(() -> jdbc.queryForObject("""
                select string_agg(p.psp_receipt_no || ' ' || p.channel || ' ' || p.amount, '; ' order by p.paid_at) from payments p join invoices i on i.id = p.invoice_id
                where i.purpose = 'OPENING_BALANCE' and i.payer_id = (select id from students where registration_no = 'OLD/19/0001')""", String.class)))
                .isEqualTo("GWX103518057708 Bank (NMB) 200000.00; QK81HS2L0P M-Pesa 172000.00");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from messages", Long.class))).isEqualTo(sms);   // no SMS for money paid before
        // the same file again: the references are in CIMS now
        assertThat(s.body(upload(accountant, "PAYMENTS", "payments.csv", pays.getBytes(StandardCharsets.UTF_8), null)).get("errors").toString())
                .contains("Already recorded in CIMS");
    }

    /** A copy of BTCIT as a programme from NACTVET's catalogue, with CIMS's own N code and NACTVET's (shared) category code. */
    private void nactvetProgramme(String code, String name, String nactvetId, String category) {
        db(() -> {
            List<String> cols = jdbc.queryForList("select column_name from information_schema.columns where table_name = 'programmes' and column_name <> 'id'"
                    + " and is_generated = 'NEVER' and identity_generation is null order by ordinal_position", String.class);
            String list = String.join(", ", cols);
            String pick = cols.stream().map(c -> switch (c) {
                case "code" -> "'" + code + "'";
                case "name" -> "'" + name + "'";
                case "nactvet_programme_id" -> "'" + nactvetId + "'";
                case "nactvet_category_code" -> "'" + category + "'";
                default -> c;
            }).collect(java.util.stream.Collectors.joining(", "));
            jdbc.update("insert into programmes (" + list + ") select " + pick + " from programmes where code = 'BTCIT'");
            tz.co.msingi.cims.common.ProgrammeCodes.forget();
            return null;
        });
    }

    @Test
    void importedStudentsGetACollegeNumberInTheCimsFormatAndAreDatedFromTheirEntryYear() throws Exception {
        // b222: an empty registration_no gets the college number; a file that used NACTVET's number as the college number is numbered later
        String file = """
                registration_no,first_name,middle_name,surname,sex,date_of_birth,phone,email,nationality,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no
                ,Asha,Juma,Mwinyi,F,14/03/2001,0712000001,,Tanzanian,BTCIT,2019/20,SEPTEMBER,2,ACTIVE,NS0101/0001/2017
                NS0101/0002/2017,Baraka,,Said,M,2000-07-01,0712000002,,,BTCIT,2019,SEPTEMBER,1,,NS0101/0002/2017
                """;
        JsonNode b = s.body(upload(registrar, "STUDENTS", "students.csv", file.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).isZero();
        s.call(post("/api/imports/batches/" + b.get("id").asLong() + "/apply"), admin, null)
                .andExpect(jsonPath("$.status").value("APPLIED")).andExpect(jsonPath("$.summary.registrationNumbersGiven").value(1));
        String asha = db(() -> jdbc.queryForObject("select registration_no from students where nactvet_reg_no = 'NS0101/0001/2017'", String.class));
        assertThat(asha).matches(".+/NTA\\d/19/\\d{4}");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from user_accounts where username = ?", Integer.class, asha))).isEqualTo(1);
        // admitted when 2019/2020 began, not today
        assertThat(db(() -> jdbc.queryForObject("select extract(year from admitted_at)::int from students where nactvet_reg_no = 'NS0101/0001/2017'",
                Integer.class))).isEqualTo(2019);

        // the student numbered with NACTVET's number gets a college number once; the NACTVET number still signs in to the portal
        s.call(get("/api/registry/college-numbers"), registrar, null).andExpect(jsonPath("$.students").value(1));
        s.call(post("/api/registry/college-numbers"), lecturer, null).andExpect(status().isForbidden());
        // b225: in the background, followed by its progress; the result is what the request would have answered
        JsonNode started = s.body(s.call(post("/api/registry/college-numbers?background=true"), registrar, null).andExpect(status().isAccepted()));
        String jobId = started.get("id").asString();
        JsonNode job = started;
        for (int i = 0; i < 100 && !"DONE".equals(job.get("state").asString()) && !"FAILED".equals(job.get("state").asString()); i++) {
            Thread.sleep(100);
            job = s.body(s.call(get("/api/jobs/" + jobId), registrar, null).andExpect(status().isOk()));
        }
        assertThat(job.get("state").asString()).isEqualTo("DONE");
        assertThat(job.get("percent").asInt()).isEqualTo(100);
        s.call(get("/api/jobs/" + jobId), admin, null).andExpect(status().isForbidden());   // only the person who started it
        JsonNode n = job.get("result");
        String baraka = n.at("/first/0/registrationNo").asString();
        assertThat(baraka).matches(".+/NTA\\d/19/\\d{4}").isNotEqualTo(asha);
        assertThat(db(() -> jdbc.queryForObject("select nactvet_reg_no from students where registration_no = ?", String.class, baraka))).isEqualTo("NS0101/0002/2017");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from user_accounts where username = ?", Integer.class, baraka))).isEqualTo(1);
        s.call(post("/api/registry/college-numbers"), registrar, null).andExpect(jsonPath("$.code").value("NOTHING_TO_NUMBER"));
        // any other change of a registration number is still refused
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> db(() -> jdbc.update("update students set registration_no = 'X/1' where registration_no = ?", asha)))
                .hasMessageContaining("never changes");
    }

    @Test
    void studentsFromNactvetKeepTheirProgrammeWhenNactvetGivesSeveralTheSameCategoryCode() throws Exception {
        // NACTVET gives two of the college's programmes category code TC0008 (b167, TEAPCT)
        nactvetProgramme("NA1B2C3D", "Technician Certificate in Accountancy", "a1b2c3d4e5f60718", "TC0008");
        nactvetProgramme("NA1B2C3E", "Technician Certificate in Procurement", "a1b2c3e5f6071829", "TC0008");
        String head = "registration_no,first_name,middle_name,surname,sex,date_of_birth,programme_code,entry_year,intake_code,year_of_study,status,nactvet_reg_no\n";

        // as the NACTVET number scan writes it: CIMS's code. The file is kept as uploaded, so it still passes when it is signed off.
        String fromNactvet = head + "NS0001/0001/2026,Judith,,Malongo,F,1999-01-01,NA1B2C3D,2026/2027,SEPTEMBER,1,ACTIVE,NS0001/0001/2026\n"
                + "NS0001/0002/2026,Pius,,Sulle,M,1999-01-01,NA1B2C3E,2026/2027,SEPTEMBER,1,ACTIVE,NS0001/0002/2026\n";
        JsonNode b = s.body(upload(registrar, "STUDENTS", "NACTVET 2026-2027 SEPT.csv", fromNactvet.getBytes(StandardCharsets.UTF_8), null)
                .andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).isZero();
        long id = b.get("id").asLong();
        assertThat(db(() -> jdbc.queryForObject("select coalesce(rows -> 1 ->> 'programme_code', rows -> 1 ->> 'programmecode') from import_batches where id = ?", String.class, id))).isEqualTo("NA1B2C3E");
        assertThat(b.toString()).doesNotContain("NA1B2C3");                     // people still see NACTVET's code
        s.call(post("/api/imports/batches/" + id + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        assertThat(db(() -> jdbc.queryForList("select p.code from students s join programmes p on p.id = s.programme_id order by s.registration_no", String.class)))
                .containsExactly("NA1B2C3D", "NA1B2C3E");

        // a file that carries NACTVET's category code: the NACTVET registration number settles the programme from NACTVET's own list
        db(() -> {
            Long scan = jdbc.queryForObject("insert into nactvet_number_scans (tenant_id, academic_year, intake, status, started_by_name)"
                    + " values (cims_current_tenant(), '2026/2027', 'SEPTEMBER', 'DONE', 'test') returning id", Long.class);
            jdbc.update("insert into nactvet_number_lines (tenant_id, scan_id, outcome, nactvet_reg_no, nactvet_programme_id) values"
                    + " (cims_current_tenant(), ?, 'NOT_IN_CIMS', 'NS0001/0003/2026', 'a1b2c3e5f6071829')", scan);
            return null;
        });
        String byCategory = head + "NS0001/0003/2026,Faith,,Mwita,F,2006-04-08,TC0008,2026/2027,SEPTEMBER,1,ACTIVE,NS0001/0003/2026\n"
                + "NS0001/0004/2026,Adolf,,Venance,M,1999-01-01,TC0008,2026/2027,SEPTEMBER,1,ACTIVE,NS0001/0004/2026\n";
        JsonNode c = s.body(upload(registrar, "STUDENTS", "students.csv", byCategory.getBytes(StandardCharsets.UTF_8), null).andExpect(status().isCreated()));
        assertThat(c.get("errorRows").asInt()).isEqualTo(1);                   // the second: NACTVET's list does not have it
        assertThat(c.get("errors").toString()).contains("\"row\":3", "give the programme's name or its NACTVET programme ID instead").doesNotContain("\"row\":2");
    }

    @Test
    void studentsSelectedByTamisemiJoinTheWindowAsSelectedAndGoOnToVerification() throws Exception {
        String file = """
                index_number,exam_year,first_name,middle_name,surname,sex,date_of_birth,nationality,phone,programme_code,reference
                S0101/0001,2025,Asha,,Mwinyi,F,2008-05-20,,0713111001,BTCIT,TAM/26/001
                S0101/0003,2025,Juma,,Ali,M,2008-01-02,,0713111002,ODIT,TAM/26/002
                """;
        upload(officer, "SELECTIONS", "tamisemi.csv", file.getBytes(StandardCharsets.UTF_8), "windowId=" + inst.windowId())
                .andExpect(jsonPath("$.code").value("BODY_REQUIRED"));
        JsonNode b = s.body(upload(officer, "SELECTIONS", "tamisemi.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=TAMISEMI").andExpect(status().isCreated()));
        assertThat(b.get("errors").toString()).contains("This programme is not offered in the window");
        String ok = file.lines().limit(2).reduce((a, c) -> a + "\n" + c).orElseThrow() + "\n";
        JsonNode b2 = s.body(upload(officer, "SELECTIONS", "tamisemi.csv", ok.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=TAMISEMI"));
        assertThat(b2.get("errorRows").asInt()).isZero();
        s.call(post("/api/imports/batches/" + b2.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.summary.applications").value(1));
        assertThat(db(() -> jdbc.queryForObject("select status || ' ' || source || ' ' || external_body from applications", String.class)))
                .isEqualTo("SELECTED EXTERNAL TAMISEMI");
        // b142: one SMS, without the selecting body ("OTHER" was sent as it is)
        String sms = db(() -> jdbc.queryForObject("select body from messages where template_code = 'EXTERNAL_SELECTION'", String.class));
        assertThat(sms).contains(": you are selected for IT (").doesNotContain("Certificate").endsWith("with your Form Four index no.").doesNotContain("OTHER");

        // b151: the office fills in the contacts NACTVET requires (an imported list does not carry them)
        db(() -> jdbc.update("update applicants set email = 'x@example.tz', postal_address = 'P.O. Box 1', region = coalesce(region, 'Dodoma'), "
                + "district = coalesce(district, 'Dodoma CBD'), next_of_kin_name = coalesce(next_of_kin_name, 'Parent'), next_of_kin_address = 'P.O. Box 1', "
                + "next_of_kin_email = 'k@example.tz', next_of_kin_phone = coalesce(next_of_kin_phone, '255713000111'), next_of_kin_region = 'Dodoma', "
                + "next_of_kin_relation = 'Father'"));
        // NACTVET verification takes them like any selected applicant
        long batch = s.body(s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-submissions"), officer, "{\"channel\":\"API\",\"paymentReference\":\"991100223344\"}")
                .andExpect(status().isOk())).get("id").asLong();
        s.call(post("/api/admission/nactvet-submissions/" + batch + "/fetch-outcomes"), officer, null).andExpect(status().isOk());
        assertThat(db(() -> jdbc.queryForObject("select status from applications", String.class))).isEqualTo("OFFERED");

        // the student signs up with the index number and takes over the account
        JsonNode reg = s.body(s.call(post("/api/applicant-auth/register"), null,
                "{\"indexNumber\":\"S0101/0001\",\"examYear\":2025,\"phone\":\"0713111001\",\"password\":\"Kifaru#Mto47\",\"acceptPrivacyNotice\":true}")
                .andExpect(status().isCreated()));
        String token = s.body(s.call(post("/api/applicant-auth/verify"), null, "{\"phone\":\"0713111001\",\"code\":\"" + reg.get("devOtp").asString() + "\"}"))
                .get("accessToken").asString();
        s.call(get("/api/applicant/applications"), token, null).andExpect(jsonPath("$[0].status").value("OFFERED"));

        // a second import of the same student is refused
        JsonNode again = s.body(upload(officer, "SELECTIONS", "tamisemi.csv", ok.getBytes(StandardCharsets.UTF_8), "windowId=" + inst.windowId() + "&externalBody=TAMISEMI"));
        assertThat(again.get("errors").toString()).contains("Already has an application in this window");
        String template = s.text(s.call(get("/api/imports/templates/SELECTIONS"), officer, null).andExpect(status().isOk()));
        assertThat(template).contains("index_number,exam_year");
    }

    /** b106: the Excel sheet for one programme carries every column of the online application, and the applicant gets them all. */
    @Test
    void selectedApplicantsComeInFromTheExcelSheetWithEverythingAnOnlineApplicationHas() throws Exception {
        byte[] xlsx = s.call(get("/api/imports/templates/SELECTIONS/xlsx?windowId=" + inst.windowId() + "&programmeId=" + inst.programmeId()), officer, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String programmeName = db(() -> jdbc.queryForObject("select name from programmes where id = ?", String.class, inst.programmeId()));
        byte[] filled;
        try (var wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheetName(0)).isEqualTo("Applicants");
            assertThat(wb.getSheet("How to fill")).isNotNull();
            assertThat(wb.getSheet("Programmes").getRow(1).getCell(0).getStringCellValue()).isEqualTo(programmeName);
            var sheet = wb.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Programme *");
            assertThat(sheet.getRow(1).getCell(0).getCellFormula()).contains(programmeName.replace("\"", "\"\""));
            Map<String, String> asha = new java.util.HashMap<>(Map.ofEntries(
                    Map.entry("indexnumber", "S0101/0001"), Map.entry("examyear", "2025"), Map.entry("firstname", "Asha"), Map.entry("surname", "Mwinyi"),
                    Map.entry("sex", "F"), Map.entry("dateofbirth", "2008-05-20"), Map.entry("phone", "+255 713 111 001"), Map.entry("email", "Asha.Mwinyi@example.com"),
                    Map.entry("disability", "albinism"), Map.entry("region", "Pwani"), Map.entry("ward", "Tumbi"), Map.entry("street", "Mwendapole"),
                    Map.entry("postaladdress", "P.O. Box 30112"), Map.entry("nextofkinname", "Juma Mwinyi"), Map.entry("nextofkinrelation", "father"),
                    Map.entry("nextofkinphone", "0754321098"), Map.entry("nextofkinregion", "Pwani"), Map.entry("primaryschool", "Tumbi Primary School"),
                    Map.entry("olevelschool", "Kibaha Secondary School"), Map.entry("ntaawardlevel", "NTA 4"), Map.entry("ntaregistrationno", "NS0387/0001/2023"),
                    Map.entry("ntaawardname", "Basic Technician Certificate in IT"), Map.entry("ntainstitution", "Kibaha College"), Map.entry("ntagpa", "3.8"),
                    Map.entry("ntaawardyear", "2024"), Map.entry("reference", "MOH/26/001")));
            Map<String, String> bad = new java.util.HashMap<>(Map.of("indexnumber", "S0101/0003", "examyear", "2025", "firstname", "Juma", "surname", "Ali",
                    "sex", "M", "dateofbirth", "2008-01-02", "phone", "0713111002", "email", "not-an-email", "region", "Atlantis", "nextofkinrelation", "Neighbour"));
            int row = 1;
            for (Map<String, String> person : List.of(asha, bad)) {
                var r = sheet.getRow(row) == null ? sheet.createRow(row) : sheet.getRow(row);
                for (int c = 0; c < SelectionTemplate.COLUMNS.size(); c++) {
                    String v = person.get(SelectionTemplate.COLUMNS.get(c).key());
                    if (v != null) (r.getCell(c) == null ? r.createCell(c) : r.getCell(c)).setCellValue(v);
                }
                row++;
            }
            var out = new java.io.ByteArrayOutputStream();
            wb.write(out);
            filled = out.toByteArray();
        }
        JsonNode checked = s.body(upload(officer, "SELECTIONS", "moh.xlsx", filled, "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH")
                .andExpect(status().isCreated()));
        assertThat(checked.get("totalRows").asInt()).isEqualTo(2);         // the 1,998 empty rows of the sheet are not rows
        assertThat(checked.get("errorRows").asInt()).isEqualTo(1);
        assertThat(checked.get("errors").toString()).contains("Not an email address", "Not a region of Tanzania", "Choose one of: Father")
                .doesNotContain("\"row\":2,");
        // without the wrong row
        try (var wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(filled))) {
            var r = wb.getSheetAt(0).getRow(2);
            for (int c = 1; c < SelectionTemplate.COLUMNS.size(); c++) if (r.getCell(c) != null) r.removeCell(r.getCell(c));
            var out = new java.io.ByteArrayOutputStream();
            wb.write(out);
            filled = out.toByteArray();
        }
        JsonNode ok = s.body(upload(officer, "SELECTIONS", "moh.xlsx", filled, "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH"));
        assertThat(ok.get("errorRows").asInt()).as(ok.get("errors").toString()).isZero();
        s.call(post("/api/imports/batches/" + ok.get("id").asLong() + "/apply"), admin, null)
                .andExpect(jsonPath("$.summary.applications").value(1)).andExpect(jsonPath("$.summary.earlierAwardsToCheck").value(1));
        Map<String, Object> a = db(() -> jdbc.queryForMap("select * from applicants where necta_index_number = 'S0101/0001'"));
        assertThat(a.get("email")).isEqualTo("asha.mwinyi@example.com");
        assertThat(a.get("phone")).isEqualTo("255713111001");
        assertThat(a.get("disability")).isEqualTo("Albinism");
        assertThat(a.get("region")).isEqualTo("Pwani");
        assertThat(a.get("next_of_kin_relation")).isEqualTo("Father");
        assertThat(a.get("next_of_kin_phone")).isEqualTo("255754321098");
        assertThat(a.get("olevel_school")).isEqualTo("Kibaha Secondary School");
        assertThat(db(() -> jdbc.queryForObject("""
                select type || ' ' || award_level || ' ' || source || ' ' || check_status from applicant_qualifications q
                join applicants a on a.id = q.applicant_id where a.necta_index_number = 'S0101/0001' and q.type = 'NTA'""", String.class)))
                .isEqualTo("NTA 4 MANUAL PENDING");
        assertThat(db(() -> jdbc.queryForObject("""
                select p.name from applications ap join window_programmes wp on wp.id = ap.selected_window_programme_id join programmes p on p.id = wp.programme_id
                where ap.external_ref = 'MOH/26/001'""", String.class))).isEqualTo(programmeName);
        s.call(get("/api/imports/templates/SELECTIONS/xlsx?windowId=" + inst.windowId() + "&programmeId=999999"), officer, null)
                .andExpect(jsonPath("$.code").value("PROGRAMME_NOT_IN_WINDOW"));
    }

    /** b120: teacher certificates and diplomas are read from NECTA; a teachers' college number in the NTA columns is one. */
    @Test
    void teacherQualificationsAreReadFromNecta() throws Exception {
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme,nta_award_level,nta_registration_no,teacher_exam,teacher_index_number,teacher_exam_year
                S0101/0031,2010,Kulwa,Charles,F,35105,0713111031,BTCIT,4,E0554-0027-2016,,,
                S0101/0032,2009,Peter,Julius,M,1995-03-14,0713111032,BTCIT,,,DSEE,E0545/0001,2018
                S0101/0033,2009,Rehema,Ali,F,1995-03-14,0713111033,BTCIT,,,Grade IIIA,E0545/0000,2015
                S0101/0034,2009,Juma,Ali,M,1995-03-14,0713111034,BTCIT,,,Certificate of Nursing,E0545/0002,2015
                """;
        JsonNode b = s.body(upload(officer, "SELECTIONS", "teachers.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isEqualTo(1);
        assertThat(b.get("errors").toString()).contains("teacher_exam").contains("Certificate of Nursing");
        assertThat(b.get("notes").toString()).contains("Grade IIIA (GATCE)");
        s.call(post("/api/imports/batches/" + b.get("id").asLong() + "/discard"), officer, null);

        String good = file.lines().filter(l -> !l.contains("Nursing")).collect(java.util.stream.Collectors.joining("\n"));
        b = s.body(upload(officer, "SELECTIONS", "teachers.csv", good.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isZero();
        JsonNode applied = s.body(s.call(post("/api/imports/batches/" + b.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk()));
        assertThat(applied.at("/summary/teacherQualifications").asInt()).isEqualTo(3);
        assertThat(applied.at("/summary/notFoundAtNecta").toString()).contains("E0545/0000/2015 (GATCE)");

        java.util.List<java.util.Map<String, Object>> quals = db(() -> jdbc.queryForList("""
                select q.type, q.index_number, q.exam_year, q.division, q.gpa, q.verified, q.source from applicant_qualifications q
                join applicants a on a.id = q.applicant_id where a.necta_index_number in ('S0101/0031', 'S0101/0032', 'S0101/0033') and q.type <> 'CSEE'
                order by a.necta_index_number"""));
        assertThat(quals).hasSize(3);
        // moved from the NTA columns: Grade IIIA E0554/0027 of 2016, from NECTA
        assertThat(quals.get(0)).containsEntry("type", "GATCE").containsEntry("index_number", "E0554/0027").containsEntry("verified", true);
        assertThat(((Number) quals.get(0).get("exam_year")).intValue()).isEqualTo(2016);
        assertThat(quals.get(1)).containsEntry("type", "DSEE").containsEntry("division", "Distinction").containsEntry("verified", true);
        assertThat(quals.get(1).get("gpa").toString()).isEqualTo("4.60");
        // NECTA did not have it: kept to be looked up again, not an NTA award
        assertThat(quals.get(2)).containsEntry("type", "GATCE").containsEntry("verified", false).containsEntry("source", "MANUAL");
        assertThat(db(() -> jdbc.queryForObject("""
                select count(*) from applicant_qualifications q join applicants a on a.id = q.applicant_id
                where a.necta_index_number = 'S0101/0031' and q.type = 'NTA'""", Integer.class))).isZero();
    }

    /** b127: an NTA award level with no registration number is left out (a teacher's Grade IIIA is read from NECTA instead). */
    @Test
    void anNtaLevelWithoutItsNumberIsLeftOut() throws Exception {
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme,teacher_exam,teacher_index_number,nta_award_level
                S0101/0061,2011,Peter,Julius,M,36526,0713999061,BTCIT,GATCE,E0544-0186-2008,4
                """;
        JsonNode b = s.body(upload(officer, "SELECTIONS", "levels.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=OTHER").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isZero();
        assertThat(b.get("notes").toString()).contains("without an NTA registration number");
        s.call(post("/api/imports/batches/" + b.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.status").value("APPLIED"));
        assertThat(db(() -> jdbc.queryForList("""
                select q.type from applicant_qualifications q join applicants a on a.id = q.applicant_id where a.necta_index_number = 'S0101/0061'
                order by q.type""", String.class))).containsExactly("CSEE", "GATCE");
    }

    /** b126: signing off in the background, with where it has got to. */
    @Test
    void signingOffShowsItsProgress() throws Exception {
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme,teacher_exam,teacher_index_number,teacher_exam_year
                S0101/0051,2015,Asha,Musa,F,14/03/1999,0713999051,BTCIT,GATCE,E0545/0051,2018
                S0101/0052,2015,Juma,Ali,M,14/03/1999,0713999052,BTCIT,,,
                """;
        JsonNode b = s.body(upload(officer, "SELECTIONS", "progress.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH").andExpect(status().isCreated()));
        long id = b.get("id").asLong();
        s.call(get("/api/imports/batches/" + id + "/progress"), admin, null).andExpect(jsonPath("$.state").value("NONE"));
        s.call(post("/api/imports/batches/" + id + "/sign-off"), officer, null).andExpect(jsonPath("$.code").value("SIGN_OFF_OWN"));
        JsonNode started = s.body(s.call(post("/api/imports/batches/" + id + "/sign-off"), admin, "{\"note\":\"checked\"}").andExpect(status().isAccepted()));
        assertThat(started.get("state").asString()).isIn("RUNNING", "DONE");
        JsonNode p = started;
        for (int i = 0; i < 100 && !"DONE".equals(p.get("state").asString()) && !"FAILED".equals(p.get("state").asString()); i++) {
            Thread.sleep(200);
            p = s.body(s.call(get("/api/imports/batches/" + id + "/progress"), admin, null));
        }
        assertThat(p.get("state").asString()).as(p.toString()).isEqualTo("DONE");
        assertThat(p.get("percent").asInt()).isEqualTo(100);
        JsonNode after = s.body(s.call(get("/api/imports/batches/" + id), admin, null));
        assertThat(after.get("status").asString()).isEqualTo("APPLIED");
        assertThat(after.get("decidedByName").asString()).isNotBlank();
        assertThat(after.get("signOffNote").asString()).isEqualTo("checked");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from audit_logs where action = 'IMPORT_APPLIED' and entity_id = ?", Integer.class, id))).isEqualTo(1);
        // signed off once only
        s.call(post("/api/imports/batches/" + id + "/sign-off"), admin, null).andExpect(jsonPath("$.code").value("BATCH_CLOSED"));
    }

    /** b125: a phone that is another account's, or a withdrawn application, is named at upload, not refused at sign-off. */
    @Test
    void conflictsWithWhatIsInCimsAreNamed() throws Exception {
        db(() -> jdbc.update("""
                insert into user_accounts (tenant_id, username, phone, full_name, password_hash, user_type, status)
                values (cims_current_tenant(), '0713999041', '255713999041', 'Existing Person', 'x', 'APPLICANT', 'ACTIVE')"""));
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme
                S0101/0041,2015,Asha,Musa,F,14/03/1999,0713999041,BTCIT
                S0101/0042,2015,Juma,Ali,M,14/03/1999,0713999042,BTCIT
                """;
        JsonNode b = s.body(upload(officer, "SELECTIONS", "conflicts.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isEqualTo(1);
        assertThat(b.get("errors").toString()).contains("belongs to another account (Existing Person)");
    }

    @Test
    void aRowTheDatabaseRefusesIsNamedInWords() {
        var e = new org.springframework.dao.DataIntegrityViolationException("x", new RuntimeException(
                "ERROR: duplicate key value violates unique constraint \"uq_user_accounts_phone\""));
        var r = java.util.Map.of("_row", "57", "firstName", "Kulwa", "surname", "Charles", "indexNumber", "S1785/0031", "examYear", "2009", "phone", "255621904947");
        String m = ImportApplier.rowConflict(r, e).getMessage();
        assertThat(m).startsWith("Row 57, Kulwa Charles (S1785/0031, 2009): the phone number 255621904947 already belongs to another CIMS account");
        assertThat(ImportApplier.conflictReason("ERROR: value too long for type character varying(60)", r)).contains("character varying(60)");
    }

    /** b118: the same NTA award on two rows is the same applicant twice, even under another Form Four index or year. */
    @Test
    void theSameNtaAwardTwiceIsFlagged() throws Exception {
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme,nta_award_level,nta_registration_no,district,region
                S0101/0011,2015,Eliasafu,Masatu,M,35105.0,0713111011,BTCIT,4,E0518-0184-2015,Tabora Dc,Tabora
                S0101/0012,2008,Eliasafu,Masatu,M,14/03/1995,0713111012,BTCIT,4,E0518-0184-2015 ,Tabora Municipal,Tabora
                """;
        JsonNode b = s.body(upload(officer, "SELECTIONS", "dup.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isEqualTo(1);
        assertThat(b.get("errors").toString()).contains("appears twice in the file").doesNotContain("date_of_birth").doesNotContain("district");
        assertThat(b.toString()).contains("10/02/1996").doesNotContain("35105");
    }

    /** b107: with the check, NECTA and NACTVET are read at sign-off and only eligible applicants go to NACTVET; the rest are corrected and checked again. */
    @Test
    void selectedApplicantsAreCheckedForEligibilityBeforeNactvetAndCorrectedWhenNot() throws Exception {
        // b131: Juma carries NECTA's names, since the office's corrections must be the applicant's results
        var juma0 = necta.fetchResults(tz.co.msingi.cims.integration.necta.NectaClient.ExamType.CSEE, "S0101/0002", 2025).orElseThrow();
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme,nta_award_level,nta_registration_no,nta_award_year
                S0101/0001,2025,Asha,Mwinyi,F,2008-05-20,0713111001,BTCIT,,,
                S0101/0002,2025,%s,%s,%s,2008-01-02,0713111002,BTCIT,4,NS4387/0000/2023,2023
                """.formatted(juma0.firstName(), juma0.surname(), juma0.sex());
        JsonNode b = s.body(upload(officer, "SELECTIONS", "moh.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH&checkEligibility=true").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isZero();
        assertThat(b.get("checkEligibility").asBoolean()).isTrue();
        s.call(post("/api/imports/batches/" + b.get("id").asLong() + "/apply"), admin, null).andExpect(jsonPath("$.summary.eligibilityCheck").value("started"));

        JsonNode list = null;
        for (int i = 0; i < 100; i++) {
            list = s.body(s.call(get("/api/admission/external-eligibility?windowId=" + inst.windowId()), officer, null).andExpect(status().isOk()));
            if (list.at("/counts/pending").asLong() == 0) break;
            Thread.sleep(100);
        }
        assertThat(list.at("/counts/eligible").asLong()).as(list.toString()).isEqualTo(1);
        assertThat(list.at("/counts/notEligible").asLong()).isEqualTo(1);
        JsonNode juma = list.get("rows").get(0);
        assertThat(juma.get("state").asString()).isEqualTo("NOT_ELIGIBLE");
        assertThat(juma.get("reasons").asString()).contains("NACTVET has no NTA award NS4387/0000/2023");
        long jumaApp = juma.get("applicationId").asLong();

        // b151: the office fills in the contacts NACTVET requires (an imported list does not carry them)
        db(() -> jdbc.update("update applicants set email = 'x@example.tz', postal_address = 'P.O. Box 1', region = coalesce(region, 'Dodoma'), "
                + "district = coalesce(district, 'Dodoma CBD'), next_of_kin_name = coalesce(next_of_kin_name, 'Parent'), next_of_kin_address = 'P.O. Box 1', "
                + "next_of_kin_email = 'k@example.tz', next_of_kin_phone = coalesce(next_of_kin_phone, '255713000111'), next_of_kin_region = 'Dodoma', "
                + "next_of_kin_relation = 'Father'"));
        // only the eligible one goes to NACTVET; the other shows why
        JsonNode overview = s.body(s.call(get("/api/admission/windows/" + inst.windowId() + "/verification"), officer, null).andExpect(status().isOk()));
        assertThat(overview.get("ready").toString()).contains("Not eligible");
        JsonNode sub = s.body(s.call(post("/api/admission/windows/" + inst.windowId() + "/nactvet-submissions"), officer,
                "{\"channel\":\"API\",\"paymentReference\":\"991100223344\"}").andExpect(status().isOk()));
        assertThat(sub.get("total").asInt()).isEqualTo(1);

        // the office corrects Juma's qualifications: the right Form Four results from NECTA, the wrong award taken off
        JsonNode detail = s.body(s.call(get("/api/admission/external-eligibility/" + jumaApp), officer, null));
        assertThat(detail.get("editable").asBoolean()).isTrue();
        s.call(post("/api/admission/external-eligibility/" + jumaApp + "/necta"), officer, "{\"type\":\"CSEE\",\"indexNumber\":\"S0101/0000\",\"year\":2024}")
                .andExpect(jsonPath("$.code").value("NECTA_NOT_FOUND"));
        JsonNode fixed = s.body(s.call(post("/api/admission/external-eligibility/" + jumaApp + "/necta"), officer,
                "{\"type\":\"CSEE\",\"indexNumber\":\"S0101/0001\",\"year\":2024}").andExpect(status().isOk()));
        long award = 0;
        for (JsonNode q : fixed.get("qualifications")) if (q.get("type").asString().equals("NTA")) award = q.get("id").asLong();
        JsonNode after = s.body(s.call(delete("/api/admission/external-eligibility/" + jumaApp + "/qualifications/" + award), officer, null).andExpect(status().isOk()));
        assertThat(after.at("/row/state").asString()).as(after.toString()).isEqualTo("ELIGIBLE");
        assertThat(after.at("/row/indexNumber").asString()).isEqualTo("S0101/0001/2024");
        s.call(post("/api/admission/external-eligibility/" + jumaApp + "/check"), lecturer, null).andExpect(status().isForbidden());
        // the sent one cannot be changed here
        long ashaApp = list.get("rows").get(1).get("applicationId").asLong();
        s.call(post("/api/admission/external-eligibility/" + ashaApp + "/check"), officer, null).andExpect(jsonPath("$.code").value("ALREADY_SENT"));
    }


    /** b130: a number NECTA does not have is reported as given: CIMS never tries another year, letter or examination. */
    @Test
    void theEligibilityCheckOnlyAsksForTheNumbersGiven() throws Exception {
        var person = necta.fetchResults(tz.co.msingi.cims.integration.necta.NectaClient.ExamType.CSEE, "S0101/0085", 2014).orElseThrow();
        String file = """
                index_number,exam_year,first_name,surname,sex,date_of_birth,phone,programme,teacher_exam,teacher_index_number,teacher_exam_year
                S0101/0085,2015,%s,%s,%s,14/03/1999,0713999085,BTCIT,GATCE,E0545/0083,2018
                """.formatted(person.firstName(), person.surname(), person.sex());
        JsonNode b = s.body(upload(officer, "SELECTIONS", "chase.csv", file.getBytes(StandardCharsets.UTF_8),
                "windowId=" + inst.windowId() + "&externalBody=MINISTRY_OF_HEALTH&checkEligibility=true").andExpect(status().isCreated()));
        assertThat(b.get("errorRows").asInt()).as(b.get("errors").toString()).isZero();
        JsonNode applied = s.body(s.call(post("/api/imports/batches/" + b.get("id").asLong() + "/apply"), admin, null).andExpect(status().isOk()));
        assertThat(applied.at("/summary/notFoundAtNecta").toString()).contains("S0101/0085/2015", "E0545/0083/2018 (GATCE)");
        JsonNode list = null;
        for (int i = 0; i < 300; i++) {
            list = s.body(s.call(get("/api/admission/external-eligibility?windowId=" + inst.windowId()), officer, null));
            if (list.at("/counts/pending").asLong() == 0) break;
            Thread.sleep(100);
        }
        String reasons = list.get("rows").get(0).get("reasons").asString();
        // b130: only the numbers and years given: never another year, letter or examination, so nothing is corrected
        assertThat(reasons).contains("NECTA has no Form Four results for S0101/0085 (2015): correct the index number or year");
        assertThat(reasons).contains("NECTA has no Grade IIIA teacher certificate (GATCE) results for E0545/0083 (2018)").doesNotContain("corrected");
        assertThat(db(() -> jdbc.queryForObject("select count(*) from applicants where necta_index_number = 'S0101/0085' and necta_exam_year = 2015",
                Integer.class))).isEqualTo(1);
        assertThat(db(() -> jdbc.queryForList("""
                select q.type || ':' || q.verified from applicant_qualifications q join applicants a on a.id = q.applicant_id
                where a.necta_index_number = 'S0101/0085' order by q.type""", String.class))).containsExactly("GATCE:false");
        // b129: what to fix, for the uploader: the row, where it stands and the cells the corrections are about
        byte[] x = s.call(get("/api/imports/batches/" + b.get("id").asLong() + "/to-fix.xlsx"), officer, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(x))) {
            var sheet = wb.getSheet("What to fix");
            var f = new org.apache.poi.ss.usermodel.DataFormatter();
            assertThat(f.formatCellValue(sheet.getRow(0).getCell(2))).isEqualTo("What to fix");
            assertThat(f.formatCellValue(sheet.getRow(1).getCell(0))).isEqualTo("2");
            assertThat(f.formatCellValue(sheet.getRow(1).getCell(2))).contains("NECTA has no Form Four results for S0101/0085 (2015)", "Check the Form Four index number");
            assertThat(f.formatCellValue(sheet.getRow(1).getCell(5))).isEqualTo("S0101/0085");
            assertThat(sheet.getRow(1).getCell(5).getCellStyle().getFillForegroundColor())
                    .isEqualTo(org.apache.poi.ss.usermodel.IndexedColors.ROSE.getIndex());
            var how = wb.getSheet("How to fix");
            boolean listed = false;
            for (var r : how) listed |= "Form Four not at NECTA".equals(f.formatCellValue(r.getCell(0)));
            assertThat(listed).isTrue();
        }
        s.call(get("/api/imports/to-fix.xlsx?windowId=" + inst.windowId()), officer, null).andExpect(status().isOk());
        // b131: the uploader is told once the file's check has finished, and Data import shows their file with applicants to fix
        long batchId = b.get("id").asLong();
        Object told = null;
        for (int i = 0; i < 100 && told == null; i++) {
            told = db(() -> jdbc.queryForObject("select check_notified_at from import_batches where id = ?", Object.class, batchId));
            if (told == null) Thread.sleep(100);
        }
        assertThat(told).isNotNull();
        JsonNode batch = s.body(s.call(get("/api/imports/batches/" + batchId), officer, null));
        assertThat(batch.at("/standing/notEligible").asInt()).isEqualTo(1);
        assertThat(batch.at("/standing/pending").asInt()).isZero();
        JsonNode pending = s.body(s.call(get("/api/staff/pending"), officer, null));
        assertThat(pending.at("/imports/hint").asString("")).contains("of your selections file(s) with applicants to fix");
        // b131: the office corrects them from the reasons: the number and year NECTA has, read again; the typed-in GATCE is replaced
        long appId = list.get("rows").get(0).get("applicationId").asLong();
        Long gatce = db(() -> jdbc.queryForObject("select q.id from applicant_qualifications q join applicants a on a.id = q.applicant_id"
                + " where a.necta_index_number = 'S0101/0085' and q.type = 'GATCE'", Long.class));
        s.call(post("/api/admission/external-eligibility/" + appId + "/necta"), officer,
                json.writeValueAsString(Map.of("type", "CSEE", "indexNumber", "S0101/0085", "year", 2014))).andExpect(status().isOk());
        JsonNode fixed = s.body(s.call(post("/api/admission/external-eligibility/" + appId + "/necta"), officer,
                json.writeValueAsString(Map.of("type", "DTE", "indexNumber", "E0545/0083", "year", 2018, "replaces", gatce))).andExpect(status().isOk()));
        assertThat(fixed.at("/row/reasons").asString("")).doesNotContain("NECTA has no");
        assertThat(db(() -> jdbc.queryForList("select q.type || ':' || q.verified from applicant_qualifications q join applicants a on a.id = q.applicant_id"
                + " where a.necta_index_number = 'S0101/0085' and a.necta_exam_year = 2014 order by q.type", String.class))).containsExactly("CSEE:true", "DTE:true");
    }
}
