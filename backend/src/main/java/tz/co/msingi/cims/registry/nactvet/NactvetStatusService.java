package tz.co.msingi.cims.registry.nactvet;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.registry.RegistryService;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * b292: a student as NACTVET has them, from what CIMS has read and sent: the enrolment (year, intake, NTA level, programme) from
 * NACTVET's enrolment list, the last enrolment status CIMS sent with changestatus (NACTVET has no service to read it back), and for each
 * semester whether NACTVET has the results confirmed, pending or not submitted (from Results from NACTVET).
 */
@Service
@RequiredArgsConstructor
public class NactvetStatusService {

    public record Enrolment(String academicYear, String intake, String level, String programme, OffsetDateTime seenAt) {
    }

    public record SentStatus(Integer code, String name, String state, String answer, String by, OffsetDateTime at) {
    }

    /** status: CONFIRMED (every SE confirmed), PENDING (some SE not yet confirmed), NOT_SUBMITTED (NACTVET had nothing). */
    public record SemesterResult(String academicYear, int semester, String level, String status, int modules, String decision, OffsetDateTime readAt) {
    }

    public record View(String nactvetRegNo, Enrolment enrolment, SentStatus lastStatus, List<SemesterResult> results) {
    }

    private final JdbcTemplate jdbc;
    private final RegistryService registry;

    @Transactional(readOnly = true)
    public View view(Long studentId) {
        var d = registry.detail(studentId);   // the student, within the user's programmes and campuses
        Enrolment enrolment = jdbc.query("""
                select nactvet_enrolled_year, nactvet_enrolled_intake, nactvet_enrolled_level, nactvet_enrolled_programme, nactvet_enrolment_seen_at
                from students where id = ? and nactvet_enrolled_year is not null""",
                (rs, i) -> new Enrolment(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class)), studentId).stream().findFirst().orElse(null);
        SentStatus sent = jdbc.query("""
                select nactvet_status, detail, state, answer, coalesce(sent_by_name, created_by_name), coalesce(sent_at, created_at)
                from nactvet_student_updates where student_id = ? and kind = 'STATUS' and state <> 'CANCELLED'
                order by coalesce(sent_at, created_at) desc, id desc limit 1""",
                (rs, i) -> new SentStatus((Integer) rs.getObject(1, Integer.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, OffsetDateTime.class)), studentId).stream().findFirst().orElse(null);
        List<SemesterResult> results = new ArrayList<>(jdbc.query("""
                select r.academic_year, r.semester_no, r.nta_level, count(m.id) as modules,
                       count(m.id) filter (where m.se is not null and m.se_confirmed is false) as unconfirmed, r.decision, r.fetched_at
                from legacy_semester_results r left join legacy_module_results m on m.semester_result_id = r.id
                where r.student_id = ? and r.source = 'NACTVET'
                group by r.id order by r.academic_year, r.semester_no""",
                (rs, i) -> new SemesterResult(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getInt(5) > 0 ? "PENDING" : "CONFIRMED",
                        rs.getInt(4), rs.getString(6), rs.getObject(7, OffsetDateTime.class)), studentId));
        // semesters the latest reading asked NACTVET about and found nothing for
        Set<String> have = new HashSet<>();
        results.forEach(r -> have.add(r.academicYear() + "#" + r.semester()));
        jdbc.query("""
                select g.academic_year, coalesce(g.semester, s.n), g.nta_level, p.finished_at
                from nactvet_result_gaps g join nactvet_result_pulls p on p.id = g.pull_id
                cross join lateral (select unnest(case when g.semester is null then array[1, 2] else array[g.semester::int] end) as n) s
                where g.student_id = ? and g.reason = 'NO_RECORDS' and g.academic_year is not null
                  and g.pull_id = (select max(g2.pull_id) from nactvet_result_gaps g2 where g2.student_id = g.student_id and g2.academic_year = g.academic_year)
                order by 1, 2""", rs -> {
            String key = rs.getString(1) + "#" + rs.getInt(2);
            if (have.add(key)) {
                results.add(new SemesterResult(rs.getString(1), rs.getInt(2), rs.getString(3), "NOT_SUBMITTED", 0, null,
                        rs.getObject(4, OffsetDateTime.class)));
            }
        }, studentId);
        results.sort(Comparator.comparing(SemesterResult::academicYear).thenComparingInt(SemesterResult::semester));
        return new View(d.nactvetRegNo(), enrolment, sent, results);
    }
}
