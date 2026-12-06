package tz.co.msingi.cims.teaching;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.academic.curriculum.Semester;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * b232: examination numbers, given when the semester's eligibility lists are generated, to every student eligible for at least one
 * module. The format is the college's code, SE, the year and semester, and a running number (e.g. TEAPCT/SE/26S1/0001), in order of
 * programme and registration number. A number once given is kept: a later run gives numbers only to students who have none yet.
 */
@Component
@RequiredArgsConstructor
public class ExamNumbers {

    private final JdbcTemplate jdbc;

    /** Gives numbers to the students who have none yet for the semester; returns how many were given. */
    public int give(Semester sem, Collection<Long> studentIds) {
        if (studentIds.isEmpty()) return 0;
        Map<Long, String> have = of(sem.getId());
        List<Long> need = studentIds.stream().distinct().filter(id -> !have.containsKey(id)).toList();
        if (need.isEmpty()) return 0;
        String in = String.join(",", need.stream().map(String::valueOf).toList());
        List<Long> ordered = jdbc.queryForList("""
                select s.id from students s left join programmes p on p.id = s.programme_id
                where s.id in (%s) order by p.code, s.year_of_study, s.registration_no, s.id""".formatted(in), Long.class);
        String code = jdbc.queryForObject("select code from tenants where id = ?", String.class, TenantContext.requireTenantId());
        String yy = sem.getAcademicYear().getStartDate() == null ? "00" : String.format("%02d", sem.getAcademicYear().getStartDate().getYear() % 100);
        String prefix = code + "/SE/" + yy + "S" + sem.getSemesterNo() + "/";
        Integer last = jdbc.queryForObject("select coalesce(max(seq), 0) from exam_numbers where semester_id = ?", Integer.class, sem.getId());
        int seq = last == null ? 0 : last;
        for (Long id : ordered) {
            seq++;
            jdbc.update("insert into exam_numbers (tenant_id, semester_id, student_id, seq, exam_no) values (?, ?, ?, ?, ?)",
                    TenantContext.requireTenantId(), sem.getId(), id, seq, prefix + String.format("%04d", seq));
        }
        return ordered.size();
    }

    /** Student id → examination number for the semester. */
    public Map<Long, String> of(Long semesterId) {
        Map<Long, String> out = new HashMap<>();
        jdbc.query("select student_id, exam_no from exam_numbers where semester_id = ?", rs -> {
            out.put(rs.getLong(1), rs.getString(2));
        }, semesterId);
        return out;
    }
}
