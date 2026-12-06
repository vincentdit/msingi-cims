package tz.co.msingi.cims.registry;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * b222: students who came in from NACTVET carried NACTVET's registration number as their college registration number. Every student has
 * both: the college number in the CIMS format (Registry › Numbering) and NACTVET's number, kept as the NACTVET number. This gives those
 * students a college number; NACTVET's number stays where it is, and the portal sign-in moves to the new number (the NACTVET number
 * still signs in).
 */
@Service
@RequiredArgsConstructor
public class CollegeNumbersService {

    private final JdbcTemplate jdbc;
    private final RegistrationNumbers numbers;
    private final AuditService audit;

    /** Students whose registration number is their NACTVET number. */
    private static final String WHO = """
            from students s where s.nactvet_reg_no is not null and upper(s.registration_no) = upper(s.nactvet_reg_no)""";

    public record Example(String name, String nactvetRegNo, String programme) {
    }

    public record Preview(int students, int withIdCard, List<Example> examples) {
    }

    public record Change(String name, String nactvetRegNo, String registrationNo) {
    }

    public record Result(int students, List<Change> first) {
    }

    @Transactional(readOnly = true)
    public Preview preview() {
        int n = jdbc.queryForObject("select count(*) " + WHO, Integer.class);
        int cards = jdbc.queryForObject("select count(*) " + WHO + " and exists (select 1 from student_id_cards c where c.student_id = s.id and c.status = 'VALID')",
                Integer.class);
        List<Example> ex = jdbc.query("""
                select concat_ws(' ', s.first_name, s.middle_name, s.surname), s.nactvet_reg_no, p.code || ' · ' || p.name
                from students s join programmes p on p.id = s.programme_id
                where s.nactvet_reg_no is not null and upper(s.registration_no) = upper(s.nactvet_reg_no)
                order by p.code, s.surname limit 5""", (rs, i) -> new Example(rs.getString(1), rs.getString(2), rs.getString(3)));
        return new Preview(n, cards, ex);
    }

    /** Gives each of them the next college number of their programme, entry year and intake, in programme and name order. */
    @Transactional
    public Result give() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select s.id, s.user_id, s.registration_no, s.nactvet_reg_no, s.programme_id, s.entry_academic_year_id, s.intake_id,
                       concat_ws(' ', s.first_name, s.middle_name, s.surname) as name
                from students s join programmes p on p.id = s.programme_id
                where s.nactvet_reg_no is not null and upper(s.registration_no) = upper(s.nactvet_reg_no)
                order by p.code, s.entry_academic_year_id, s.surname, s.first_name, s.id""");
        if (rows.isEmpty()) throw new BusinessRuleException("NOTHING_TO_NUMBER", "Every student already has a college registration number");
        jdbc.queryForObject("select set_config('cims.college_numbers', 'on', true)", String.class);   // the one exception to BRU-06, for this transaction
        List<Change> changes = new ArrayList<>();
        tz.co.msingi.cims.platform.jobs.Job.current().at(0, rows.size(), null);
        for (Map<String, Object> r : rows) {
            Long id = ((Number) r.get("id")).longValue();
            String old = (String) r.get("registration_no");
            String fresh = numbers.next(((Number) r.get("programme_id")).longValue(), ((Number) r.get("entry_academic_year_id")).longValue(),
                    r.get("intake_id") == null ? null : ((Number) r.get("intake_id")).longValue());
            jdbc.update("update students set registration_no = ?, updated_at = now() where id = ?", fresh, id);
            // the portal sign-in follows the registration number, unless another account already uses it
            if (r.get("user_id") != null) {
                jdbc.update("""
                        update user_accounts set username = ?, updated_at = now() where id = ? and lower(username) = lower(?)
                          and not exists (select 1 from user_accounts o where lower(o.username) = lower(?))""",
                        fresh, ((Number) r.get("user_id")).longValue(), old, fresh);
            }
            changes.add(new Change((String) r.get("name"), (String) r.get("nactvet_reg_no"), fresh));
            tz.co.msingi.cims.platform.jobs.Job.current().at(changes.size(), rows.size(), r.get("name") + ": " + fresh);   // b225
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("students", changes.size());
        d.put("first", changes.get(0).nactvetRegNo() + " -> " + changes.get(0).registrationNo());
        d.put("last", changes.get(changes.size() - 1).nactvetRegNo() + " -> " + changes.get(changes.size() - 1).registrationNo());
        audit.record("COLLEGE_NUMBERS_GIVEN", "Student", null, d);
        return new Result(changes.size(), changes.stream().limit(20).toList());
    }
}
