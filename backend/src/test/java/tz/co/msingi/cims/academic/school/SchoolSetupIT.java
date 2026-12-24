package tz.co.msingi.cims.academic.school;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** b450: a school sets up a calendar school year, its classes in a few clicks, and NECTA-style grading without NTA levels or GPA. */
@IntegrationTest
class SchoolSetupIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired tz.co.msingi.cims.console.readiness.ReadinessService readiness;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    AdmissionScenario s;
    @Autowired ClassRegisterService registers;
    TestData.Institution inst;

    @BeforeEach
    void setUp() {
        String tenant = "K" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "head", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "exams", Role.EXAMINATIONS_OFFICER);
        s = new AdmissionScenario(mvc, json, tenant, inst);
    }

    private <T> T in(java.util.function.Supplier<T> work) {
        return tz.co.msingi.cims.platform.tenancy.TenantContext.callAs(inst.tenant().toInfo(), () -> tx.execute(x -> work.get()));
    }

    private long pupil(long classId, long yearId, String name) {
        return in(() -> jdbc.queryForObject("""
                insert into students (tenant_id, registration_no, first_name, surname, sex, date_of_birth, nationality, programme_id, entry_academic_year_id,
                  intake_id, year_of_study, status, admitted_at, admitted_by_name)
                values (cims_current_tenant(), ?, ?, 'Test', 'F', '2019-01-01', 'Tanzanian', ?, ?, (select intake_id from admission_windows where id = ?), 1,
                  'ACTIVE', now(), 'test') returning id""", Long.class, "P-" + UUID.randomUUID().toString().substring(0, 8), name, classId, yearId, inst.windowId()));
    }

    private long idOf(String token, String code) throws Exception {
        for (JsonNode n : s.body(s.call(get("/api/school/classes"), token, null).andExpect(status().isOk()))) {
            if (code.equals(n.get("code").asString())) return n.get("id").asLong();
        }
        throw new AssertionError("no class " + code);
    }

    private static List<String> codes(JsonNode list) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : list) out.add(n.get("code").asString());
        return out;
    }

    @Test
    void aSchoolSetsUpItsYearClassesAndGrading() throws Exception {
        String head = s.staffToken("head");
        // a college's year runs over two calendar years; a college cannot add classes
        s.call(post("/api/academic/years"), head, "{\"code\":\"2031\",\"current\":false,\"intakes\":[{\"name\":\"January\",\"startDate\":\"2031-01-08\"}]}")
                .andExpect(jsonPath("$.code").value("INVALID_YEAR_CODE"));
        s.call(post("/api/school/classes"), head, "{\"code\":\"STD1\",\"name\":\"Standard I\"}").andExpect(jsonPath("$.code").value("NOT_A_SCHOOL"));

        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        // b455: the go-live check of a school asks for its schools-register entry, never for NACTVET
        var report = readiness.forCollege(inst.tenant().getId());
        assertThat(report.checks()).noneMatch(c -> c.key().equals("nactvet"));
        assertThat(report.checks()).anyMatch(c -> c.key().equals("register") && c.status() == tz.co.msingi.cims.console.readiness.ReadinessService.Status.MISSING);
        assertThat(report.checks()).allMatch(c -> !String.valueOf(c.detail()).contains("NACTVET") && !String.valueOf(c.fix()).contains("NACTVET"));
        // the school year is the calendar year, January to December
        JsonNode y = s.body(s.call(post("/api/academic/years"), head,
                "{\"code\":\"2031\",\"current\":false,\"intakes\":[{\"name\":\"January\",\"startDate\":\"2031-01-08\"}]}").andExpect(status().isCreated()));
        assertThat(y.get("startDate").asString()).isEqualTo("2031-01-01");
        assertThat(y.get("endDate").asString()).isEqualTo("2031-12-31");

        // the usual classes in one go, in their order; a class by hand; a class keeps its code
        JsonNode list = s.body(s.call(post("/api/school/classes/standards"), head, "{\"codes\":[\"STD2\",\"PREUNIT\",\"STD1\",\"BABY\"],\"capacity\":40}")
                .andExpect(status().isOk()));
        assertThat(codes(list)).containsSubsequence("BABY", "PREUNIT", "STD1", "STD2");
        s.call(post("/api/school/classes/standards"), head, "{\"codes\":[\"STD1\",\"FORM9\"]}").andExpect(jsonPath("$.code").value("CLASS_UNKNOWN"));
        JsonNode std3 = s.body(s.call(post("/api/school/classes"), head, "{\"code\":\"std3\",\"name\":\"Standard III\",\"capacity\":35}").andExpect(status().isOk()));
        assertThat(std3.get("code").asString()).isEqualTo("STD3");
        s.call(post("/api/school/classes"), head, "{\"code\":\"STD3\",\"name\":\"Another\"}").andExpect(jsonPath("$.code").value("CODE_TAKEN"));
        s.call(put("/api/school/classes/" + std3.get("id").asLong()), head, "{\"code\":\"X\",\"name\":\"Standard 3\",\"capacity\":30,\"active\":true}")
                .andExpect(jsonPath("$.code").value("STD3")).andExpect(jsonPath("$.name").value("Standard 3")).andExpect(jsonPath("$.capacity").value(30));
        assertThat(s.body(s.call(get("/api/school/classes"), head, null)).get(0).get("capacity").asInt()).isEqualTo(40);

        // NECTA-style grading: no NTA award or levels, no GPA classification or supplementaries
        String regs = """
                {"name":"School examination regulations","awardFamily":"NVA","levelFrom":1,"levelTo":1,"effectiveYearId":%d,"caWeight":40,"seWeight":60,
                 "caPassPercent":0,"sePassPercent":0,"gpaDecimals":1,"gpaRounding":"ROUND","suppMaxFailedPercent":0,"suppMaxGrade":null,
                 "discontinueGpaBelow":null,"notes":"","classifications":[],"gradeBands":[
                 {"grade":"A","minMark":81,"maxMark":100,"points":5,"remark":"Excellent","passing":true},
                 {"grade":"B","minMark":61,"maxMark":80,"points":4,"remark":"Very good","passing":true},
                 {"grade":"C","minMark":41,"maxMark":60,"points":3,"remark":"Good","passing":true},
                 {"grade":"D","minMark":21,"maxMark":40,"points":2,"remark":"Satisfactory","passing":false},
                 {"grade":"E","minMark":0,"maxMark":20,"points":1,"remark":"Fail","passing":false}]}""".formatted(y.get("id").asLong());
        s.call(post("/api/exams/regulations"), s.staffToken("exams"), regs).andExpect(status().isCreated());

        // b452: year-end promotion: each class moves up, a pupil held back repeats, the top class leaves; once per year
        long y2 = s.body(s.call(post("/api/academic/years"), head,
                "{\"code\":\"2032\",\"current\":false,\"intakes\":[{\"name\":\"January\",\"startDate\":\"2032-01-08\"}]}").andExpect(status().isCreated())).get("id").asLong();
        long std1 = idOf(head, "STD1"), std2 = idOf(head, "STD2"), std3c = std3.get("id").asLong();
        long a1 = pupil(std1, y.get("id").asLong(), "Amani"), a2 = pupil(std1, y.get("id").asLong(), "Baraka"), b1 = pupil(std3c, y.get("id").asLong(), "Chausiku");
        JsonNode pv = s.body(s.call(get("/api/school/promotion?fromYearId=" + y.get("id").asLong()), head, null).andExpect(status().isOk()));
        assertThat(pv.get("toYearId").asLong()).isEqualTo(y2);
        JsonNode first = null;
        for (JsonNode c : pv.get("classes")) if (c.get("classId").asLong() == std1) first = c;
        assertThat(first.get("nextClassId").asLong()).isEqualTo(std2);
        assertThat(first.get("pupils").size()).isEqualTo(2);
        String body = "{\"fromYearId\":%d,\"toYearId\":%d,\"holdBack\":[%d],\"moves\":[{\"classId\":%d,\"nextClassId\":%d},{\"classId\":%d,\"nextClassId\":null}]}"
                .formatted(y.get("id").asLong(), y2, a2, std1, std2, std3c);
        JsonNode done = s.body(s.call(post("/api/school/promotion"), head, body).andExpect(status().isOk()));
        assertThat(done.get("promoted").asInt()).isEqualTo(1);
        assertThat(done.get("repeated").asInt()).isEqualTo(1);
        assertThat(done.get("left").asInt()).isEqualTo(1);
        assertThat(in(() -> jdbc.queryForObject("select programme_id from students where id = ?", Long.class, a1))).isEqualTo(std2);
        assertThat(in(() -> jdbc.queryForObject("select programme_id from students where id = ?", Long.class, a2))).isEqualTo(std1);
        assertThat(in(() -> jdbc.queryForObject("select status from students where id = ?", String.class, b1))).isEqualTo("COMPLETED");
        // again for the same year: no one moves twice
        JsonNode again = s.body(s.call(post("/api/school/promotion"), head, body).andExpect(status().isOk()));
        assertThat(again.get("promoted").asInt()).isZero();
        assertThat(again.get("skipped").asInt()).isEqualTo(1);

        // b457: subjects by class: saving is approving; codes come from the names; the same list changes nothing; a new list is a new version
        String subjects = "{\"subjects\":[{\"title\":\"Kiswahili\"},{\"title\":\"English\"},{\"title\":\"Mathematics\"},{\"title\":\"Civics and Moral Education\"}]}";
        JsonNode sv = s.body(s.call(put("/api/school/subjects/" + std1), head, subjects).andExpect(status().isOk()));
        assertThat(sv.get("version").asInt()).isEqualTo(1);
        assertThat(codes(sv.get("subjects"))).containsExactly("KISW", "ENGL", "MATH", "CME");
        assertThat(s.body(s.call(put("/api/school/subjects/" + std1), head, subjects).andExpect(status().isOk())).get("version").asInt()).isEqualTo(1);
        long slots = in(() -> jdbc.queryForObject("""
                select count(*) from curriculum_modules cm join curricula c on c.id = cm.curriculum_id where c.programme_id = ? and c.status = 'APPROVED'
                  and cm.year_of_study = 1 and cm.semester_no = 1""", Long.class, std1));
        assertThat(slots).isEqualTo(4);
        JsonNode v2 = s.body(s.call(put("/api/school/subjects/" + std1), head,
                "{\"subjects\":[{\"code\":\"MATH\"},{\"title\":\"english\"},{\"title\":\"Science and Technology\"}]}").andExpect(status().isOk()));
        assertThat(v2.get("version").asInt()).isEqualTo(2);
        assertThat(codes(v2.get("subjects"))).containsExactly("MATH", "ENGL", "ST");
        assertThat(in(() -> jdbc.queryForObject("select count(*) from curricula where programme_id = ? and status = 'RETIRED'", Long.class, std1))).isEqualTo(1);
        // copied to another class: the same subjects (shared), its own approved list
        s.call(post("/api/school/subjects/" + std1 + "/copy"), head, "{\"toClassIds\":[" + std2 + "]}").andExpect(status().isOk());
        JsonNode all = s.body(s.call(get("/api/school/subjects"), s.staffToken("exams"), null).andExpect(status().isOk()));
        for (JsonNode c : all.get("classes")) if (c.get("classId").asLong() == std2) assertThat(codes(c.get("subjects"))).containsExactly("MATH", "ENGL", "ST");
        s.call(put("/api/school/subjects/" + std1), s.staffToken("exams"), subjects).andExpect(status().isForbidden());
        // the pupil held back in Standard I is registered for the term in its subjects (every subject is in every term)
        java.time.LocalDate today = java.time.LocalDate.now();
        long term = s.body(s.call(post("/api/academic/semesters"), head, """
                {"academicYearId":%d,"semesterNo":2,"name":"Term 2","startDate":"2031-07-01","endDate":"2031-12-01","registrationOpens":"%s","registrationCloses":"%s"}"""
                .formatted(y.get("id").asLong(), today.minusDays(1), today.plusDays(10))).andExpect(status().isCreated())).get("id").asLong();
        data.staff(inst.tenant(), "reg", Role.REGISTRAR);
        JsonNode reg = s.body(s.call(post("/api/registry/semester-registrations/register-all"), s.staffToken("reg"),
                "{\"semesterId\":" + term + ",\"programmeId\":" + std1 + ",\"approve\":true}").andExpect(status().isOk()));
        assertThat(reg.get("registered").asInt()).as(reg.toString()).isEqualTo(1);
        assertThat(in(() -> jdbc.queryForObject("""
                select count(*) from module_registrations mr join semester_registrations r on r.id = mr.semester_registration_id where r.student_id = ?""",
                Long.class, a2))).isEqualTo(3);

        // b461: the term report: the pupil's subjects with marks and grades, average, position, conduct and remarks; a PDF per class
        long regSet = in(() -> jdbc.queryForObject("select id from regulation_sets order by id desc limit 1", Long.class));
        in(() -> {
            for (var mr : jdbc.queryForList("""
                    select r.id as reg_id, r.module_id from module_registrations r join semester_registrations sr on sr.id = r.semester_registration_id
                    where sr.student_id = ? and sr.semester_id = ? order by r.module_id""", a2, term)) {
                long mod = ((Number) mr.get("module_id")).longValue();
                Long off = jdbc.query("select id from module_offerings where semester_id = ? and module_id = ?", rs -> rs.next() ? rs.getLong(1) : null, term, mod);
                if (off == null) off = jdbc.queryForObject("insert into module_offerings (tenant_id, semester_id, module_id, regulation_set_id) values (cims_current_tenant(), ?, ?, ?) returning id",
                        Long.class, term, mod, regSet);
                double total = 50 + mod % 40;
                jdbc.update("""
                        insert into module_results (tenant_id, module_registration_id, offering_id, student_id, regulation_set_id, ca_total, se_total, total, grade, credits, remark)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, 'B', 1, 'PASS')""", ((Number) mr.get("reg_id")).longValue(), off, a2, regSet,
                        total * 0.4, total * 0.6, total);
            }
            return null;
        });
        JsonNode terms = s.body(s.call(get("/api/school/reports/terms"), head, null).andExpect(status().isOk()));
        assertThat(terms.size()).isGreaterThan(0);
        JsonNode rep = s.body(s.call(get("/api/school/reports?semesterId=" + term + "&classId=" + std1), head, null).andExpect(status().isOk()));
        assertThat(rep.get("published").asBoolean()).isFalse();
        JsonNode pupilRep = rep.get("pupils").get(0);
        assertThat(pupilRep.get("studentId").asLong()).isEqualTo(a2);
        assertThat(pupilRep.get("subjects").size()).isEqualTo(3);
        assertThat(pupilRep.get("position").asInt()).isEqualTo(1);
        assertThat(pupilRep.get("averageGrade").asString()).isNotBlank();
        s.call(put("/api/school/reports/remarks?semesterId=" + term + "&classId=" + std1), head,
                "[{\"studentId\":" + a2 + ",\"conduct\":\"VERY_GOOD\",\"classTeacherRemark\":\"Works hard\",\"headRemark\":\"Keep it up\"}]")
                .andExpect(status().isOk()).andExpect(jsonPath("$.pupils[0].conduct").value("VERY_GOOD"))
                .andExpect(jsonPath("$.pupils[0].headRemark").value("Keep it up"));
        s.call(put("/api/school/reports/remarks?semesterId=" + term + "&classId=" + std1), head, "[{\"studentId\":" + a2 + ",\"conduct\":\"SUPERB\"}]")
                .andExpect(jsonPath("$.code").value("CONDUCT_INVALID"));
        byte[] pdf = s.call(get("/api/school/reports/pdf?semesterId=" + term + "&classId=" + std1), head, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");

        // b461: the leaving certificate of the pupil who finished the school: issued once, verifiable, revoked and issued again
        JsonNode leavers = s.body(s.call(get("/api/school/leaving"), head, null).andExpect(status().isOk()));
        boolean listed = false;
        for (JsonNode l : leavers) if (l.get("studentId").asLong() == b1) listed = true;
        assertThat(listed).isTrue();
        s.call(post("/api/school/leaving/" + a1), head, "{\"conduct\":\"GOOD\"}").andExpect(jsonPath("$.code").value("STILL_AT_SCHOOL"));
        s.call(post("/api/school/leaving/" + b1), head, "{}").andExpect(jsonPath("$.code").value("CONDUCT_REQUIRED"));
        JsonNode cert = s.body(s.call(post("/api/school/leaving/" + b1), head, "{\"conduct\":\"GOOD\",\"remarks\":\"A helpful pupil\"}").andExpect(status().isOk()));
        assertThat(cert.get("certificateNo").asString()).contains("/SLC/");
        assertThat(cert.get("reason").asString()).isEqualTo("COMPLETED");
        s.call(post("/api/school/leaving/" + b1), head, "{\"conduct\":\"GOOD\"}").andExpect(jsonPath("$.code").value("ALREADY_ISSUED"));
        byte[] slc = s.call(get("/api/school/leaving/certificates/" + cert.get("id").asLong() + "/pdf"), head, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(slc, 0, 4)).isEqualTo("%PDF");
        JsonNode v = s.body(s.call(get("/api/public/verify/" + cert.get("verificationCode").asString()), null, null).andExpect(status().isOk()));
        assertThat(v.get("documentType").asString()).isEqualTo("SCHOOL_LEAVING_CERTIFICATE");
        assertThat(v.get("status").asString()).isEqualTo("VALID");
        s.call(post("/api/school/leaving/certificates/" + cert.get("id").asLong() + "/revoke"), head, "{\"reason\":\"Wrong conduct\"}").andExpect(status().isOk());
        assertThat(s.body(s.call(get("/api/public/verify/" + cert.get("verificationCode").asString()), null, null)).get("status").asString()).isEqualTo("REVOKED");
        s.call(post("/api/school/leaving/" + b1), head, "{\"conduct\":\"VERY_GOOD\"}").andExpect(status().isOk());
        assertThat(readiness.forCollege(inst.tenant().getId()).checks()).anyMatch(c -> c.key().equals("curricula") && c.fix() != null && c.fix().contains("Classes › Subjects")
                && !c.detail().contains("Standard I,") && !c.detail().contains("Standard II"));
        jdbc.update("update tenants set institution_type = 'COLLEGE' where id = ?", inst.tenant().getId());
    }

    /** b477: class teachers and the morning register; a parent hears of an absence by SMS, once; the term report counts the register. */
    @Test
    void theClassTeacherTakesTheMorningRegister() throws Exception {
        String head = s.staffToken("head");
        data.staff(inst.tenant(), "teacher", Role.LECTURER);
        data.staff(inst.tenant(), "other", Role.LECTURER);
        jdbc.update("update tenants set institution_type = 'SCHOOL' where id = ?", inst.tenant().getId());
        s.call(post("/api/school/classes/standards"), head, "{\"codes\":[\"STD4\"]}").andExpect(status().isOk());
        long std4 = idOf(head, "STD4");
        long year = in(() -> jdbc.queryForObject("""
                insert into academic_years (tenant_id, code, start_date, end_date, is_current)
                values (cims_current_tenant(), 'R2026', current_date - 200, current_date + 160, true) returning id""", Long.class));
        long amani = pupil(std4, year, "Amani"), baraka = pupil(std4, year, "Baraka");
        in(() -> jdbc.update("update students set phone = '0712000555' where id = ?", amani));
        long teacherId = in(() -> jdbc.queryForObject("select id from user_accounts where username = 'teacher'", Long.class));

        // no class teacher yet: the go-live check says so, and the teacher may not take the register
        assertThat(readiness.forCollege(inst.tenant().getId()).checks()).anyMatch(c -> c.key().equals("classTeachers")
                && c.status() == tz.co.msingi.cims.console.readiness.ReadinessService.Status.WARNING);
        String teacher = s.staffToken("teacher");
        String today = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).toString();
        String marks = "[{\"studentId\":%d,\"status\":\"ABSENT\",\"note\":\"sick?\"},{\"studentId\":%d,\"status\":\"PRESENT\"}]".formatted(amani, baraka);
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + today), teacher, marks).andExpect(jsonPath("$.code").value("NOT_YOUR_CLASS"));
        s.call(put("/api/school/class-teachers/" + std4), teacher, "{\"userId\":" + teacherId + "}").andExpect(status().isForbidden());
        JsonNode t = s.body(s.call(put("/api/school/class-teachers/" + std4), head, "{\"userId\":" + teacherId + "}").andExpect(status().isOk()));
        assertThat(t.get("staff").size()).isGreaterThan(1);

        JsonNode classes = s.body(s.call(get("/api/school/register/classes"), teacher, null).andExpect(status().isOk()));
        JsonNode mine = null;
        for (JsonNode c : classes) if (c.get("classId").asLong() == std4) mine = c;
        assertThat(mine.get("mine").asBoolean()).isTrue();
        assertThat(mine.get("takenToday").asBoolean()).isFalse();
        JsonNode blank = s.body(s.call(get("/api/school/register?classId=" + std4 + "&day=" + today), teacher, null).andExpect(status().isOk()));
        assertThat(blank.get("taken").asBoolean()).isFalse();
        assertThat(blank.get("pupils").size()).isEqualTo(2);

        JsonNode taken = s.body(s.call(put("/api/school/register?classId=" + std4 + "&day=" + today), teacher, marks).andExpect(status().isOk()));
        assertThat(taken.get("absent").asInt()).isEqualTo(1);
        assertThat(taken.get("present").asInt()).isEqualTo(1);
        // saved again: the parent is not told twice
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + today), teacher, marks).andExpect(status().isOk());
        assertThat(in(() -> jdbc.queryForObject("select count(*) from messages where template_code = 'PUPIL_ABSENT'", Integer.class))).isEqualTo(1);
        assertThat(in(() -> jdbc.queryForObject("select body from messages where template_code = 'PUPIL_ABSENT'", String.class))).contains("Amani");

        // another teacher, a day to come, a day too far back
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + today), s.staffToken("other"), marks).andExpect(jsonPath("$.code").value("NOT_YOUR_CLASS"));
        String tomorrow = java.time.LocalDate.parse(today).plusDays(1).toString(), longAgo = java.time.LocalDate.parse(today).minusDays(20).toString();
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + tomorrow), head, marks).andExpect(jsonPath("$.code").value("FUTURE_DAY"));
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + longAgo), teacher, marks).andExpect(jsonPath("$.code").value("TOO_FAR_BACK"));
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + longAgo), head,
                "[{\"studentId\":%d,\"status\":\"PRESENT\"},{\"studentId\":%d,\"status\":\"LATE\"}]".formatted(amani, baraka)).andExpect(status().isOk());
        s.call(put("/api/school/register?classId=" + std4 + "&day=" + longAgo), head, "[{\"studentId\":%d,\"status\":\"GONE\"}]".formatted(amani))
                .andExpect(jsonPath("$.code").value("STATUS_INVALID"));
        assertThat(in(() -> jdbc.queryForObject("select count(*) from messages where template_code = 'PUPIL_ABSENT'", Integer.class))).isEqualTo(1);   // not today

        // the register gives the attendance: Amani 1 of 2 days, Baraka 2 of 2
        var att = in(() -> registers.attendance(std4, java.time.LocalDate.parse(longAgo), java.time.LocalDate.parse(today)));
        assertThat(att.get(amani).intValue()).isEqualTo(50);
        assertThat(att.get(baraka).intValue()).isEqualTo(100);
    }
}
