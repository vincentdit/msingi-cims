package tz.co.msingi.cims.exams.school;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.document.HtmlTemplate;
import tz.co.msingi.cims.common.document.OfficialMarks;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.branding.PrincipalService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * b461: a school's term report for each pupil: the subjects of the term with coursework, examination and total marks and the
 * grade, the average and its grade, the position in the class, attendance, conduct, the class teacher's and the Head Teacher's
 * remarks and the date the next term opens; signed by the Head Teacher. Marks come from the term's computed results; the report
 * says "provisional" until the class's results are published. A college keeps its statement of results.
 */
@Service
@RequiredArgsConstructor
public class SchoolReportService {

    static final Set<String> CONDUCT = Set.of("EXCELLENT", "VERY_GOOD", "GOOD", "FAIR", "POOR");
    private static final HtmlTemplate TEMPLATE = HtmlTemplate.classpath("templates/school-report.html");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final PrincipalService principal;
    private final AuditService audit;
    private final tz.co.msingi.cims.academic.school.ClassRegisterService registers;   // b477

    public record Subject(String code, String title, BigDecimal ca, BigDecimal exam, BigDecimal total, String grade, String remark) {
    }

    public record PupilReport(Long studentId, String registrationNo, String name, String sex, List<Subject> subjects, BigDecimal average,
                              String averageGrade, Integer position, int outOf, BigDecimal attendance, String conduct,
                              String classTeacherRemark, String headRemark) {
    }

    public record ClassReport(Long semesterId, String term, String year, Long classId, String className, boolean published,
                              LocalDate nextTermOpens, List<PupilReport> pupils) {
    }

    public record RemarkInput(Long studentId, String conduct, String classTeacherRemark, String headRemark) {
    }

    public record TermOption(Long semesterId, String term, String year, Long classId, String className, int pupils, boolean published) {
    }

    void requireSchool() {
        String kind = jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null, TenantContext.requireTenantId());
        if (!"SCHOOL".equals(kind)) throw new BusinessRuleException("NOT_A_SCHOOL", "Term reports are for schools; a college issues statements of results.");
    }

    /** Terms and classes that have pupils registered, newest first. */
    @Transactional(readOnly = true)
    public List<TermOption> terms() {
        requireSchool();
        return jdbc.query("""
                select s.id, s.name, y.code, p.id, p.name, count(distinct sr.student_id),
                  bool_or(rs.status = 'PUBLISHED' and rs.round = 'MAIN')
                from semester_registrations sr join semesters s on s.id = sr.semester_id join academic_years y on y.id = s.academic_year_id
                  join curricula c on c.id = sr.curriculum_id join programmes p on p.id = c.programme_id
                  left join result_sheets rs on rs.semester_id = s.id and rs.programme_id = p.id
                where sr.status <> 'REJECTED'
                group by s.id, s.name, y.code, s.start_date, p.id, p.name, p.code
                order by s.start_date desc, p.name""",
                (rs, i) -> new TermOption(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getInt(6),
                        rs.getBoolean(7)));
    }

    @Transactional(readOnly = true)
    public ClassReport classReport(Long semesterId, Long classId) {
        requireSchool();
        Map<String, Object> term = jdbc.queryForList("""
                select s.name, y.code, s.end_date from semesters s join academic_years y on y.id = s.academic_year_id where s.id = ?""", semesterId)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Term", semesterId));
        String className = jdbc.query("select name from programmes where id = ?", rs -> rs.next() ? rs.getString(1) : null, classId);
        if (className == null) throw new NotFoundException("Class", classId);
        Boolean published = jdbc.queryForObject("""
                select coalesce(bool_or(status = 'PUBLISHED'), false) from result_sheets where semester_id = ? and programme_id = ? and round = 'MAIN'""",
                Boolean.class, semesterId, classId);
        LocalDate end = ((java.sql.Date) term.get("end_date")).toLocalDate();
        LocalDate next = jdbc.query("select min(start_date) from semesters where start_date > ?", rs -> rs.next() && rs.getDate(1) != null
                ? rs.getDate(1).toLocalDate() : null, end);
        // the pupils registered in the class for the term
        List<Map<String, Object>> pupils = jdbc.queryForList("""
                select distinct st.id, st.registration_no, st.first_name || ' ' || coalesce(st.middle_name || ' ', '') || st.surname as name, st.sex,
                  st.surname, st.first_name
                from semester_registrations sr join curricula c on c.id = sr.curriculum_id join students st on st.id = sr.student_id
                where sr.semester_id = ? and c.programme_id = ? and sr.status <> 'REJECTED'
                order by st.surname, st.first_name""", semesterId, classId);
        Map<Long, List<Subject>> subjects = new HashMap<>();
        Map<Long, Long> regulation = new HashMap<>();
        jdbc.query("""
                select mr.student_id, m.code, m.title, mr.ca_total, mr.se_total, mr.total, mr.grade, mr.remark, mr.regulation_set_id
                from module_results mr join module_offerings o on o.id = mr.offering_id join modules m on m.id = o.module_id
                  join semester_registrations sr on sr.student_id = mr.student_id and sr.semester_id = o.semester_id
                  join curricula c on c.id = sr.curriculum_id
                where o.semester_id = ? and c.programme_id = ? and sr.status <> 'REJECTED'
                order by m.title""", rs -> {
            subjects.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new Subject(rs.getString(2), rs.getString(3), rs.getBigDecimal(4),
                    rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getString(7), rs.getString(8)));
            regulation.putIfAbsent(rs.getLong(1), rs.getLong(9));
        }, semesterId, classId);
        // the subjects registered but not yet with a result, so every subject shows
        jdbc.query("""
                select sr.student_id, m.code, m.title
                from semester_registrations sr join curricula c on c.id = sr.curriculum_id
                  join module_registrations r on r.semester_registration_id = sr.id join modules m on m.id = r.module_id
                where sr.semester_id = ? and c.programme_id = ? and sr.status <> 'REJECTED'""", rs -> {
            List<Subject> list = subjects.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>());
            String code = rs.getString(2);
            if (list.stream().noneMatch(x -> x.code().equals(code))) {
                list.add(new Subject(rs.getString(2), rs.getString(3), null, null, null, null, null));
            }
        }, semesterId, classId);
        Map<Long, BigDecimal> attendance = new HashMap<>();
        jdbc.query("""
                select a.student_id, 100.0 * count(*) filter (where a.status in ('PRESENT', 'LATE')) / nullif(count(*) filter (where a.status <> 'EXCUSED'), 0)
                from attendance_records a join class_sessions cs on cs.id = a.session_id join module_offerings o on o.id = cs.offering_id
                where o.semester_id = ? group by a.student_id""", rs -> {
            if (rs.getBigDecimal(2) != null) attendance.put(rs.getLong(1), rs.getBigDecimal(2).setScale(0, RoundingMode.HALF_UP));
        }, semesterId);
        // b477: a school's daily class register, where it was kept, over the term's days
        Map<String, Object> termDays = jdbc.queryForMap("select start_date, end_date from semesters where id = ?", semesterId);
        if (termDays.get("start_date") != null && termDays.get("end_date") != null) {
            attendance.putAll(registers.attendance(classId, ((java.sql.Date) termDays.get("start_date")).toLocalDate(),
                    ((java.sql.Date) termDays.get("end_date")).toLocalDate()));
        }
        Map<Long, Map<String, Object>> remarks = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("select * from school_report_remarks where semester_id = ?", semesterId)) {
            remarks.put(((Number) r.get("student_id")).longValue(), r);
        }
        // averages and positions
        Map<Long, BigDecimal> avg = new LinkedHashMap<>();
        for (Map<String, Object> p : pupils) {
            long id = ((Number) p.get("id")).longValue();
            List<BigDecimal> totals = subjects.getOrDefault(id, List.of()).stream().map(Subject::total).filter(x -> x != null).toList();
            if (!totals.isEmpty()) {
                avg.put(id, totals.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(totals.size()), 1, RoundingMode.HALF_UP));
            }
        }
        List<BigDecimal> ranked = avg.values().stream().sorted((a, b) -> b.compareTo(a)).toList();
        List<PupilReport> out = new ArrayList<>();
        for (Map<String, Object> p : pupils) {
            long id = ((Number) p.get("id")).longValue();
            BigDecimal a = avg.get(id);
            Integer position = a == null ? null : ranked.indexOf(a) + 1;   // equal averages share a place (1, 2, 2, 4)
            String grade = a == null ? null : gradeFor(regulation.get(id), a);
            Map<String, Object> r = remarks.getOrDefault(id, Map.of());
            List<Subject> subs = new ArrayList<>(subjects.getOrDefault(id, List.of()));
            subs.sort((x, y) -> x.title().compareToIgnoreCase(y.title()));
            out.add(new PupilReport(id, (String) p.get("registration_no"), (String) p.get("name"), (String) p.get("sex"), subs, a, grade, position,
                    ranked.size(), attendance.get(id), (String) r.get("conduct"), (String) r.get("class_teacher_remark"), (String) r.get("head_remark")));
        }
        return new ClassReport(semesterId, (String) term.get("name"), (String) term.get("code"), classId, className, Boolean.TRUE.equals(published),
                next, out);
    }

    private String gradeFor(Long regulationSetId, BigDecimal mark) {
        if (regulationSetId == null) return null;
        int m = mark.setScale(0, RoundingMode.HALF_UP).intValue();
        return jdbc.query("select grade from grade_bands where regulation_set_id = ? and ? between min_mark and max_mark order by min_mark desc limit 1",
                rs -> rs.next() ? rs.getString(1) : null, regulationSetId, m);
    }

    /** Saves the class teacher's and the Head Teacher's remarks and the conduct of the pupils of a term. */
    @Transactional
    public ClassReport saveRemarks(Long semesterId, Long classId, List<RemarkInput> in, boolean head) {
        requireSchool();
        ClassReport current = classReport(semesterId, classId);
        Set<Long> inClass = new java.util.HashSet<>(current.pupils().stream().map(PupilReport::studentId).toList());
        for (RemarkInput r : in == null ? List.<RemarkInput>of() : in) {
            if (!inClass.contains(r.studentId())) throw new BusinessRuleException("NOT_IN_CLASS", "That pupil is not in " + current.className() + " this term.");
            String conduct = r.conduct() == null || r.conduct().isBlank() ? null : r.conduct().trim().toUpperCase(Locale.ROOT);
            if (conduct != null && !CONDUCT.contains(conduct)) throw new BusinessRuleException("CONDUCT_INVALID", "Conduct is Excellent, Very good, Good, Fair or Poor.");
            String teacher = clean(r.classTeacherRemark());
            String headRemark = clean(r.headRemark());
            jdbc.update("""
                    insert into school_report_remarks (tenant_id, semester_id, student_id, conduct, class_teacher_remark, head_remark, updated_by_name)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?)
                    on conflict (tenant_id, semester_id, student_id) do update set conduct = excluded.conduct,
                      class_teacher_remark = excluded.class_teacher_remark,
                      head_remark = case when ? then excluded.head_remark else school_report_remarks.head_remark end,
                      updated_by_name = excluded.updated_by_name, updated_at = now()""",
                    semesterId, r.studentId(), conduct, teacher, head ? headRemark : null, CurrentUser.name(), head);
        }
        audit.record("SCHOOL_REPORT_REMARKS_SAVED", "Programme", classId, Map.of("term", semesterId, "pupils", in == null ? 0 : in.size()));
        return classReport(semesterId, classId);
    }

    private static String clean(String s) {
        if (s == null) return null;
        String t = s.strip().replaceAll("\\s+", " ");
        if (t.isEmpty()) return null;
        return t.length() > 400 ? t.substring(0, 400) : t;
    }

    public record Download(String filename, byte[] content) {
    }

    /** The reports of the class (one page each), or of one pupil. */
    @Transactional
    public Download pdf(Long semesterId, Long classId, Long studentId) {
        ClassReport c = classReport(semesterId, classId);
        List<PupilReport> pupils = studentId == null ? c.pupils() : c.pupils().stream().filter(p -> p.studentId().equals(studentId)).toList();
        if (pupils.isEmpty()) throw new NotFoundException("No pupil with a report in " + c.className() + " for " + c.term());
        audit.record("SCHOOL_REPORTS_PRINTED", "Programme", classId, Map.of("term", semesterId, "pupils", pupils.size()));
        String name = (studentId == null ? c.className() : pupils.get(0).registrationNo()) + " " + c.term() + " " + c.year();
        return new Download("term-report-" + name.replaceAll("[^A-Za-z0-9]+", "-") + ".pdf",
                PdfRenderer.render(html(c, pupils, principal.marks()), "term report " + name));
    }

    String html(ClassReport c, List<PupilReport> pupils, OfficialMarks marks) {
        Map<String, Object> t = jdbc.queryForMap("select name, short_name, contact_phone, contact_email, branding from tenants where id = ?",
                TenantContext.requireTenantId());
        String inst = (String) t.get("name");
        String shortName = t.get("short_name") == null ? inst.substring(0, Math.min(5, inst.length())) : (String) t.get("short_name");
        String colour = "#1F4E8C";
        Object branding = t.get("branding");
        if (branding != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"primaryColor\"\\s*:\\s*\"(#[0-9a-fA-F]{6})\"").matcher(branding.toString());
            if (m.find()) colour = m.group(1);
        }
        String register = jdbc.query("select centre_number, registration_no from schools where tenant_id = ? limit 1", rs -> rs.next()
                ? java.util.stream.Stream.of(rs.getString(1) == null ? null : "NECTA centre " + rs.getString(1),
                        rs.getString(2) == null ? null : "Registration " + rs.getString(2)).filter(x -> x != null).reduce((a, b) -> a + " · " + b).orElse("")
                : "", TenantContext.requireTenantId());
        String contact = java.util.stream.Stream.of((String) t.get("contact_phone"), (String) t.get("contact_email")).filter(x -> x != null && !x.isBlank())
                .reduce((a, b) -> a + " · " + b).orElse("");
        StringBuilder pages = new StringBuilder();
        boolean first = true;
        for (PupilReport p : pupils) {
            pages.append("<div class=\"page\"").append(first ? "" : " style=\"page-break-before: always;\"").append(">");
            first = false;
            pages.append("<table class=\"head\"><tr><td style=\"width: 56pt;\">").append(marks.badge(shortName, 48)).append("</td><td><div class=\"inst\">")
                    .append(e(inst)).append("</div><div class=\"muted small\">").append(e(register)).append("</div><div class=\"muted small\">")
                    .append(e(contact)).append("</div></td></tr></table>");
            pages.append("<h1>Term report</h1>");
            if (!c.published()) pages.append("<div class=\"provisional\">PROVISIONAL: the term's results are not yet published</div>");
            pages.append("<table class=\"who\"><tr><th>Pupil</th><td>").append(e(p.name())).append("</td><th>Number</th><td>").append(e(p.registrationNo()))
                    .append("</td></tr><tr><th>Class</th><td>").append(e(c.className())).append("</td><th>Term</th><td>").append(e(c.term() + " " + c.year()))
                    .append("</td></tr></table>");
            pages.append("<table class=\"marks\"><tr><th>Subject</th><th class=\"r\" style=\"width: 13%;\">Coursework</th><th class=\"r\" style=\"width: 13%;\">")
                    .append("Examination</th><th class=\"r\" style=\"width: 10%;\">Total</th><th class=\"c\" style=\"width: 9%;\">Grade</th>")
                    .append("<th style=\"width: 14%;\">Remark</th></tr>");
            for (Subject s : p.subjects()) {
                boolean fail = "FAIL".equals(s.remark());
                pages.append("<tr><td>").append(e(s.title())).append("</td><td class=\"r\">").append(n(s.ca())).append("</td><td class=\"r\">")
                        .append(n(s.exam())).append("</td><td class=\"r\"><b>").append(n(s.total())).append("</b></td><td class=\"c").append(fail ? " fail" : "")
                        .append("\"><b>").append(e(s.grade() == null ? "—" : s.grade())).append("</b></td><td").append(fail ? " class=\"fail\"" : "").append(">")
                        .append(e(remark(s.remark()))).append("</td></tr>");
            }
            pages.append("</table>");
            pages.append("<table class=\"summary\"><tr><td><div class=\"muted small\">Average</div><div class=\"big\">").append(n(p.average()))
                    .append(p.averageGrade() == null ? "" : " (" + e(p.averageGrade()) + ")").append("</div></td><td><div class=\"muted small\">Position in class</div><div class=\"big\">")
                    .append(p.position() == null ? "—" : p.position() + " of " + p.outOf()).append("</div></td><td><div class=\"muted small\">Attendance</div><div class=\"big\">")
                    .append(p.attendance() == null ? "—" : p.attendance().toPlainString() + "%").append("</div></td><td><div class=\"muted small\">Conduct</div><div class=\"big\">")
                    .append(e(conduct(p.conduct()))).append("</div></td></tr></table>");
            pages.append("<table class=\"remarks\"><tr><th>Class teacher's remarks</th><td>").append(e(p.classTeacherRemark() == null ? "" : p.classTeacherRemark()))
                    .append("</td></tr><tr><th>Head Teacher's remarks</th><td>").append(e(p.headRemark() == null ? "" : p.headRemark())).append("</td></tr></table>");
            pages.append("<table class=\"closing\"><tr><td class=\"sign\">").append(marks.signatureBlock(null, 0.9, 170)).append("</td><td class=\"next\">")
                    .append(c.nextTermOpens() == null ? "" : "<div class=\"muted small\">Next term opens</div><div class=\"big\">" + e(DATE.format(c.nextTermOpens())) + "</div>")
                    .append("<div class=\"tiny muted\" style=\"margin-top: 6pt;\">Printed ").append(e(DATE.format(LocalDate.now()))).append("</div></td></tr></table>");
            pages.append("</div>");
        }
        Map<String, String> v = new HashMap<>();
        v.put("primaryColor", colour);
        v.put("title", "Term reports " + c.className() + " " + c.term() + " " + c.year());
        return TEMPLATE.render(v, Map.of("pages", pages.toString()));
    }

    /** b461: the terms of a pupil whose class results are published: what a parent may download on the family portal. */
    @Transactional(readOnly = true)
    public List<TermOption> publishedFor(Long studentId) {
        return jdbc.query("""
                select distinct s.id, s.name, y.code, p.id, p.name, s.start_date
                from semester_registrations sr join semesters s on s.id = sr.semester_id join academic_years y on y.id = s.academic_year_id
                  join curricula c on c.id = sr.curriculum_id join programmes p on p.id = c.programme_id
                  join result_sheets rs on rs.semester_id = s.id and rs.programme_id = p.id and rs.round = 'MAIN' and rs.status = 'PUBLISHED'
                where sr.student_id = ? and sr.status <> 'REJECTED' order by s.start_date desc""",
                (rs, i) -> new TermOption(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), 1, true), studentId);
    }

    /** A parent's copy: only a published term. */
    @Transactional
    public Download pdfForFamily(Long studentId, Long semesterId) {
        requireSchool();
        TermOption t = publishedFor(studentId).stream().filter(x -> x.semesterId().equals(semesterId)).findFirst()
                .orElseThrow(() -> new NotFoundException("No published report for that term"));
        return pdf(semesterId, t.classId(), studentId);
    }

    static String remark(String r) {
        if (r == null) return "";
        return switch (r) {
            case "PASS" -> "Pass";
            case "FAIL" -> "Below the pass mark";
            case "ABSENT" -> "Absent";
            default -> "Incomplete";
        };
    }

    static String conduct(String c) {
        if (c == null) return "—";
        return switch (c) {
            case "EXCELLENT" -> "Excellent";
            case "VERY_GOOD" -> "Very good";
            case "GOOD" -> "Good";
            case "FAIR" -> "Fair";
            default -> "Poor";
        };
    }

    private static String n(BigDecimal b) {
        return b == null ? "—" : b.stripTrailingZeros().toPlainString();
    }

    private static String e(String s) {
        return HtmlTemplate.escape(s == null ? "" : s);
    }
}
