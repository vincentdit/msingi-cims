package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The annual returns NACTVET asks every institution for (Standards for TVET 2025, section 1.2.7), b133: one workbook from CIMS's
 * records for an academic year, a sheet per item: admissions, staff, programmes, industry links, graduation and employment,
 * infrastructure, examination results, and quality assurance. A cover sheet says where each figure comes from and what to add by
 * hand.
 */
@Service
@RequiredArgsConstructor
public class AnnualReturnsService {

    private final JdbcTemplate jdbc;
    private final StandardsService standards;
    private final StandardsAssessmentService assessments;
    private final AuditService audit;

    public record ReturnsFile(String fileName, byte[] data) {
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> years() {
        return jdbc.queryForList("select id, code, is_current as current from academic_years order by start_date desc");
    }

    @Transactional
    public ReturnsFile workbook(Long academicYearId) {
        List<Map<String, Object>> y = academicYearId != null
                ? jdbc.queryForList("select id, code, start_date, end_date from academic_years where id = ?", academicYearId)
                : jdbc.queryForList("select id, code, start_date, end_date from academic_years order by is_current desc, start_date desc limit 1");
        if (y.isEmpty()) throw new BusinessRuleException("NO_ACADEMIC_YEAR", "Set up the academic year first");
        long yid = ((Number) y.get(0).get("id")).longValue();
        String code = (String) y.get(0).get("code");
        LocalDate from = ((java.sql.Date) y.get(0).get("start_date")).toLocalDate(), to = ((java.sql.Date) y.get(0).get("end_date")).toLocalDate();
        String institution = jdbc.queryForList("select name from tenants where id = ?", String.class, TenantContext.require().id()).stream().findFirst().orElse("");
        String pcode = StandardsService.PCODE;

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);

            Sheet cover = wb.createSheet("Cover");
            int r = 0;
            r = title(cover, st, r, "Annual returns to NACTVET, " + code);
            row(cover, st.plain, r++, institution);
            row(cover, st.plain, r++, "Prepared from CIMS on " + LocalDate.now() + " (Standards for TVET in Tanzania 2025, section 1.2.7).");
            r++;
            row(cover, st.head, r++, "Sheet", "Section 1.2.7 item", "From");
            String[][] map = {
                    {"1 Admissions", "Trainees' admission data", "Admission windows of the year; new students admitted; NACTVET verification"},
                    {"2 Staff", "Staff data", "HR staff records, trainer licences"},
                    {"3 Programmes", "Programmes offered and enrolment (timetable: attach separately)", "Programmes, approved semester registrations"},
                    {"4 Industry links", "Links with industries", "Placement organisations, MoUs, placements"},
                    {"5 Graduation", "Graduation and employment rates", "Graduations of the year, alumni employment"},
                    {"6 Infrastructure", "Infrastructure developments", "Assets acquired in the year; capacity figures"},
                    {"7 Examinations", "Examination results", "Result sheets of the year and their submission to NACTVET"},
                    {"8 Quality", "Other reports", "The latest self-assessment, the QA fee, Board meetings, internal audits, approved documents"}};
            for (String[] m : map) row(cover, st.plain, r++, m);
            widths(cover, 22, 48, 70);

            // 1 admissions
            Sheet s1 = wb.createSheet("1 Admissions");
            r = title(s1, st, 0, "Trainees' admission data, " + code);
            row(s1, st.head, r++, "Programme code", "Programme", "Applications (first choice)", "Admitted: female", "Admitted: male", "Admitted: total",
                    "Verified by NACTVET");
            int[] tot = new int[5];
            for (Map<String, Object> m : jdbc.queryForList("""
                    select %s as code, p.name,
                      (select count(*) from application_choices ac join window_programmes wp on wp.id = ac.window_programme_id
                         join admission_windows w on w.id = wp.window_id join applications a on a.id = ac.application_id
                       where wp.programme_id = p.id and ac.choice_order = 1 and w.academic_year_id = ? and a.status <> 'DRAFT') as applications,
                      count(s.id) filter (where s.sex = 'F') as f, count(s.id) filter (where s.sex = 'M') as m, count(s.id) as total,
                      count(s.id) filter (where coalesce(s.nactvet_verification_no, '') <> '') as verified
                    from programmes p left join students s on s.programme_id = p.id and s.entry_academic_year_id = ?
                    group by p.id having count(s.id) > 0 or p.active order by 1""".formatted(pcode), yid, yid)) {
                int[] v = {n(m, "applications"), n(m, "f"), n(m, "m"), n(m, "total"), n(m, "verified")};
                for (int i = 0; i < 5; i++) tot[i] += v[i];
                row(s1, st.plain, r++, m.get("code"), m.get("name"), v[0], v[1], v[2], v[3], v[4]);
            }
            row(s1, st.head, r, "Total", "", tot[0], tot[1], tot[2], tot[3], tot[4]);
            widths(s1, 16, 48, 16, 14, 14, 14, 16);

            // 2 staff
            Sheet s2 = wb.createSheet("2 Staff");
            r = title(s2, st, 0, "Staff data, " + code);
            row(s2, st.head, r++, "Staff number", "Name", "Sex", "Category", "Employment", "Department", "Highest qualification", "Trainer licence",
                    "Licence expires", "Industry experience (months)");
            for (Map<String, Object> m : jdbc.queryForList("""
                    select sm.staff_no, trim(coalesce(sm.title || ' ', '') || sm.full_name) as name, sm.gender, sm.category, sm.employment, d.name as dept,
                           sm.highest_qualification, sm.nactvet_licence_no, sm.licence_expires_on, sm.industry_experience_months
                    from staff_members sm left join departments d on d.id = sm.department_id where sm.status = 'ACTIVE'
                    order by sm.category, sm.full_name""")) {
                row(s2, st.plain, r++, m.get("staff_no"), m.get("name"), m.get("gender"), words(m.get("category")), words(m.get("employment")), m.get("dept"),
                        words(m.get("highest_qualification")), m.get("nactvet_licence_no"), m.get("licence_expires_on"), m.get("industry_experience_months"));
            }
            r++;
            for (Map<String, Object> m : jdbc.queryForList("""
                    select category, count(*) filter (where gender = 'F') as f, count(*) filter (where gender = 'M') as m, count(*) as total
                    from staff_members where status = 'ACTIVE' group by category order by category""")) {
                row(s2, st.head, r++, words(m.get("category")), "female " + m.get("f") + ", male " + m.get("m"), m.get("total"));
            }
            widths(s2, 14, 32, 6, 16, 14, 26, 22, 20, 14, 14);

            // 3 programmes
            Sheet s3 = wb.createSheet("3 Programmes");
            r = title(s3, st, 0, "Programmes offered and enrolment, " + code);
            row(s3, st.head, r++, "Programme code", "Programme", "Department", "Award", "NTA levels", "Year 1", "Year 2", "Year 3", "Year 4+", "Total enrolled");
            for (Map<String, Object> m : jdbc.queryForList("""
                    select %s as code, p.name, d.name as dept, p.award_family, p.award_level,
                      count(distinct sr.student_id) filter (where sr.year_of_study = 1) as y1, count(distinct sr.student_id) filter (where sr.year_of_study = 2) as y2,
                      count(distinct sr.student_id) filter (where sr.year_of_study = 3) as y3, count(distinct sr.student_id) filter (where sr.year_of_study >= 4) as y4,
                      count(distinct sr.student_id) as total
                    from programmes p join departments d on d.id = p.department_id
                    left join curricula c on c.programme_id = p.id
                    left join semester_registrations sr on sr.curriculum_id = c.id and sr.status = 'APPROVED'
                      and sr.semester_id in (select id from semesters where academic_year_id = ?)
                    where p.active group by p.id, d.name order by d.name, p.name""".formatted(pcode), yid)) {
                row(s3, st.plain, r++, m.get("code"), m.get("name"), m.get("dept"), words(m.get("award_family")), m.get("award_level"),
                        n(m, "y1"), n(m, "y2"), n(m, "y3"), n(m, "y4"), n(m, "total"));
            }
            r++;
            row(s3, st.note, r, "Attach the approved timetable of the year separately (Timetable › Print).");
            widths(s3, 16, 44, 24, 10, 10, 9, 9, 9, 9, 14);

            // 4 industry links
            Sheet s4 = wb.createSheet("4 Industry links");
            r = title(s4, st, 0, "Links with industries, " + code);
            row(s4, st.head, r++, "Organisation", "Region", "Places a year", "MoU signed", "MoU expires", "Students placed this year");
            for (Map<String, Object> m : jdbc.queryForList("""
                    select o.name, o.region, o.capacity, o.mou_signed_on, o.mou_expires_on,
                      (select count(*) from ipt_placements pl join ipt_periods pe on pe.id = pl.period_id
                        where pl.organisation_id = o.id and pl.status not in ('CANCELLED', 'DECLINED') and pe.starts_on between ? and ?) as placed
                    from placement_organisations o where o.active order by o.name""", from, to)) {
                row(s4, st.plain, r++, m.get("name"), m.get("region"), m.get("capacity"), m.get("mou_signed_on"), m.get("mou_expires_on"), n(m, "placed"));
            }
            widths(s4, 40, 18, 14, 14, 14, 22);

            // 5 graduation and employment
            Sheet s5 = wb.createSheet("5 Graduation");
            r = title(s5, st, 0, "Graduation and employment, " + code);
            row(s5, st.head, r++, "Programme code", "Programme", "Graduates", "Employment known", "Employed or self-employed", "Further studies",
                    "Employment rate (of known)");
            for (Map<String, Object> m : jdbc.queryForList("""
                    select %s as code, p.name, count(distinct g.student_id) as graduates,
                      count(distinct g.student_id) filter (where ap.employment_status is not null) as known,
                      count(distinct g.student_id) filter (where ap.employment_status in ('EMPLOYED', 'SELF_EMPLOYED')) as employed,
                      count(distinct g.student_id) filter (where ap.employment_status = 'FURTHER_STUDIES') as further
                    from graduands g join graduations gr on gr.id = g.graduation_id join programmes p on p.id = g.programme_id
                    left join alumni_profiles ap on ap.student_id = g.student_id
                    where gr.status = 'APPROVED' and coalesce(gr.ceremony_date, gr.approved_at::date) between ? and ?
                    group by p.id order by 1""".formatted(pcode), from, to)) {
                int known = n(m, "known"), emp = n(m, "employed");
                row(s5, st.plain, r++, m.get("code"), m.get("name"), n(m, "graduates"), known, emp, n(m, "further"),
                        known == 0 ? "" : Math.round(100f * emp / known) + "%");
            }
            widths(s5, 16, 44, 12, 16, 22, 14, 22);

            // 6 infrastructure
            Sheet s6 = wb.createSheet("6 Infrastructure");
            r = title(s6, st, 0, "Infrastructure developments, " + code);
            row(s6, st.head, r++, "Asset category", "Acquired this year", "In use now", "In poor condition or unserviceable");
            for (Map<String, Object> m : jdbc.queryForList("""
                    select category, count(*) filter (where acquired_on between ? and ?) as acquired, count(*) filter (where status = 'IN_USE') as in_use,
                           count(*) filter (where condition in ('POOR', 'UNSERVICEABLE') and status not in ('DISPOSED', 'LOST')) as poor
                    from assets group by category order by category""", from, to)) {
                row(s6, st.plain, r++, words(m.get("category")), n(m, "acquired"), n(m, "in_use"), n(m, "poor"));
            }
            r++;
            row(s6, st.head, r++, "Programme", "Admission capacity (Appendix 3)", "Limited by");
            for (var c : standards.capacity(null)) row(s6, st.plain, r++, (c.code().isBlank() ? "" : c.code() + " · ") + c.name(), c.capacity(), c.limitedBy());
            widths(s6, 44, 20, 14, 30);

            // 7 examinations
            Sheet s7 = wb.createSheet("7 Examinations");
            r = title(s7, st, 0, "Examination results, " + code);
            row(s7, st.head, r++, "Programme code", "Programme", "Semester", "Year of study", "Sitting", "Status", "Students", "Sent to NACTVET");
            for (Map<String, Object> m : jdbc.queryForList("""
                    select %s as code, p.name, se.name as semester, rs.year_of_study, rs.round, rs.status,
                      (select count(*) from semester_results x where x.result_sheet_id = rs.id) as students,
                      (select n.status from nactvet_result_submissions n where n.result_sheet_id = rs.id order by n.id desc limit 1) as nactvet
                    from result_sheets rs join programmes p on p.id = rs.programme_id join semesters se on se.id = rs.semester_id
                    where se.academic_year_id = ? order by se.start_date, 1, rs.year_of_study, rs.round""".formatted(pcode), yid)) {
                row(s7, st.plain, r++, m.get("code"), m.get("name"), m.get("semester"), m.get("year_of_study"),
                        "RESIT".equals(m.get("round")) ? "Supplementary and special" : "Semester", words(m.get("status")), n(m, "students"),
                        m.get("nactvet") == null ? "Not yet" : words(m.get("nactvet")));
            }
            widths(s7, 16, 40, 18, 12, 24, 14, 10, 16);

            // 8 quality
            Sheet s8 = wb.createSheet("8 Quality");
            r = title(s8, st, 0, "Quality assurance, " + code);
            var rounds = assessments.rounds();
            if (rounds.isEmpty()) {
                row(s8, st.note, r++, "No self-assessment yet: start one under NACTVET standards › Self-assessment.");
            } else {
                var a = assessments.get(rounds.get(0).id());
                row(s8, st.plain, r++, "Self-assessment: " + a.title() + (a.closedAt() == null ? " (open)" : " (closed " + a.closedAt().toLocalDate() + ")"));
                row(s8, st.head, r++, "Audit criterion", "Score", "Below 75%", "Actions");
                for (var c : a.criteria()) {
                    row(s8, st.plain, r++, c.no() + ". " + c.name(), c.percent() == null ? "" : c.percent() + "%", c.below() ? "Yes" : "No", c.actions());
                }
                row(s8, st.head, r++, "Overall", a.overall() == null ? "" : a.overall() + "%");
            }
            r++;
            var fee = standards.qaFee(yid);
            row(s8, st.plain, r, "NACTVET quality assurance fee", fee.trainees() + " trainee(s)",
                    fee.perTrainee() == null ? "rate not set" : fee.perTrainee().toPlainString() + " each", fee.total() == null ? "" : fee.total().toPlainString());
            // b134: governance and the QA committee's work in the year
            r += 2;
            row(s8, st.head, r++, "Governance and quality assurance in the year", "Count", "", "");
            row(s8, st.plain, r++, "Board meetings", n(jdbc.queryForMap("select count(*) as n from governance_meetings where committee_id is null and held_on between ? and ?",
                    from, to), "n"));
            row(s8, st.plain, r++, "Committee meetings", n(jdbc.queryForMap("select count(*) as n from governance_meetings where committee_id is not null and held_on between ? and ?",
                    from, to), "n"));
            row(s8, st.plain, r++, "Internal quality audits", n(jdbc.queryForMap("select count(*) as n from qa_audits where audited_on between ? and ?", from, to), "n"));
            row(s8, st.plain, r++, "Corrective and preventive actions done", n(jdbc.queryForMap(
                    "select count(*) as n from qa_audit_actions where status = 'DONE' and done_on between ? and ?", from, to), "n"));
            row(s8, st.plain, r++, "Employer feedback received", n(jdbc.queryForMap("select count(*) as n from employer_feedback where received_on between ? and ?",
                    from, to), "n"));
            r++;
            row(s8, st.head, r++, "Approved document", "Approved on", "Review due", "");
            for (Map<String, Object> d : jdbc.queryForList("""
                    select distinct on (kind) kind, title, approved_on, review_due_on from governance_documents order by kind, approved_on desc""")) {
                row(s8, st.plain, r++, d.get("title"), String.valueOf(d.get("approved_on")), d.get("review_due_on") == null ? "" : String.valueOf(d.get("review_due_on")), "");
            }
            widths(s8, 44, 18, 16, 16);

            wb.write(out);
            audit.record("NACTVET_ANNUAL_RETURNS", "AcademicYear", yid, Map.of("year", code));
            return new ReturnsFile("nactvet-annual-returns-" + code.replace('/', '-') + ".xlsx", out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static final class Styles {
        final CellStyle head, plain, note, title;

        Styles(Workbook wb) {
            Font bold = wb.createFont();
            bold.setBold(true);
            head = wb.createCellStyle();
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setWrapText(true);
            plain = wb.createCellStyle();
            note = wb.createCellStyle();
            Font i = wb.createFont();
            i.setItalic(true);
            note.setFont(i);
            title = wb.createCellStyle();
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 14);
            title.setFont(big);
        }
    }

    private static int title(Sheet s, Styles st, int r, String text) {
        Row x = s.createRow(r);
        Cell c = x.createCell(0);
        c.setCellValue(text);
        c.setCellStyle(st.title);
        return r + 2;
    }

    private static void row(Sheet s, CellStyle style, int r, Object... values) {
        Row x = s.createRow(r);
        for (int i = 0; i < values.length; i++) {
            Cell c = x.createCell(i);
            Object v = values[i];
            if (v instanceof Number num) c.setCellValue(num.doubleValue());
            else if (v != null) c.setCellValue(v.toString());
            c.setCellStyle(style);
        }
    }

    private static void widths(Sheet s, int... w) {
        for (int i = 0; i < w.length; i++) s.setColumnWidth(i, w[i] * 256);
    }

    private static int n(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? 0 : ((Number) v).intValue();
    }

    /** ACADEMIC → Academic, PART_TIME → Part time. */
    static String words(Object v) {
        if (v == null) return "";
        String s = v.toString().replace('_', ' ').toLowerCase();
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
