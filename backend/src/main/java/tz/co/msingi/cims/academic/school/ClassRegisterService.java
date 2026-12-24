package tz.co.msingi.cims.academic.school;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * b477: a school's class teachers and its daily class register. Each morning the class teacher marks every pupil of the class
 * present, absent, late or excused; a parent hears by SMS when their child is marked absent on the day (the PUPIL_ABSENT message,
 * which the school can switch off under Message templates). The Head Teacher, the deputy and the school administrator may take any
 * class's register and correct past days; a class teacher takes their own class, today and up to 14 days back.
 */
@Service
@RequiredArgsConstructor
public class ClassRegisterService {

    public static final Set<String> STATUSES = Set.of("PRESENT", "ABSENT", "LATE", "EXCUSED");
    static final int TEACHER_DAYS_BACK = 14;
    private static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final Messaging messaging;
    private final AuditService audit;

    public record ClassRow(Long classId, String className, long pupils, Long teacherId, String teacher, boolean mine, boolean takenToday) {
    }

    public record Pupil(Long studentId, String registrationNo, String name, String status, String note, boolean parentTold, boolean hasPhone) {
    }

    public record Register(Long classId, String className, LocalDate day, boolean taken, String takenBy, OffsetDateTime takenAt,
                           List<Pupil> pupils, long present, long absent, long late, long excused) {
    }

    public record MarkInput(Long studentId, String status, String note) {
    }

    public record StaffOption(Long userId, String name) {
    }

    public record Teachers(List<ClassRow> classes, List<StaffOption> staff) {
    }

    void requireSchool() {
        String kind = jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null, TenantContext.requireTenantId());
        if (!"SCHOOL".equals(kind)) throw new BusinessRuleException("NOT_A_SCHOOL", "The class register is for schools; a college takes attendance per lesson.");
    }

    private Long currentYear() {
        List<Long> y = jdbc.queryForList("select id from academic_years where is_current order by start_date desc limit 1", Long.class);
        if (y.isEmpty()) throw new BusinessRuleException("NO_CURRENT_YEAR", "Mark the current school year first (Academic calendar).");
        return y.get(0);
    }

    /** The classes, their class teachers and pupils; {@code mine} for the classes the signed-in person teaches. */
    @Transactional(readOnly = true)
    public List<ClassRow> classes() {
        requireSchool();
        Long year = currentYear();
        Long me = CurrentUser.id().orElse(-1L);
        LocalDate today = LocalDate.now(TZ);
        return jdbc.query("""
                select p.id, p.name, (select count(*) from students s where s.programme_id = p.id and s.status = 'ACTIVE') as pupils,
                       t.user_id, u.full_name,
                       exists (select 1 from school_register_days d where d.class_id = p.id and d.day = ?) as taken
                from programmes p left join school_class_teachers t on t.class_id = p.id and t.academic_year_id = ?
                left join user_accounts u on u.id = t.user_id
                where p.active order by """ + SchoolClassService.ORDER, (rs, i) -> new ClassRow(rs.getLong(1), rs.getString(2), rs.getLong(3),
                (Long) rs.getObject(4, Long.class), rs.getString(5), me.equals(rs.getObject(4, Long.class)), rs.getBoolean(6)), today, year);
    }

    /** Class teachers of the current year, with the staff who may be chosen. */
    @Transactional(readOnly = true)
    public Teachers teachers() {
        List<ClassRow> c = classes();
        List<StaffOption> staff = jdbc.query("""
                select u.id, u.full_name from user_accounts u where u.user_type = 'STAFF' and u.status = 'ACTIVE' order by u.full_name""",
                (rs, i) -> new StaffOption(rs.getLong(1), rs.getString(2)));
        return new Teachers(c, staff);
    }

    @Transactional
    public Teachers setTeacher(Long classId, Long userId) {
        requireSchool();
        Long year = currentYear();
        requireClass(classId);
        if (userId == null) {
            jdbc.update("delete from school_class_teachers where class_id = ? and academic_year_id = ?", classId, year);
        } else {
            Integer staff = jdbc.queryForObject("select count(*) from user_accounts where id = ? and user_type = 'STAFF' and status = 'ACTIVE'", Integer.class, userId);
            if (staff == null || staff == 0) throw new BusinessRuleException("NOT_STAFF", "Choose a member of staff with an active account.");
            jdbc.update("""
                    insert into school_class_teachers (tenant_id, class_id, academic_year_id, user_id, assigned_by_name)
                    values (cims_current_tenant(), ?, ?, ?, ?)
                    on conflict (tenant_id, class_id, academic_year_id) do update set user_id = excluded.user_id,
                      assigned_by_name = excluded.assigned_by_name, assigned_at = now()""", classId, year, userId, CurrentUser.name());
        }
        audit.record("SCHOOL_CLASS_TEACHER_SET", "Programme", classId, userId == null ? Map.of("teacher", "none") : Map.of("userId", userId));
        return teachers();
    }

    private String requireClass(Long classId) {
        List<String> n = jdbc.queryForList("select name from programmes where id = ?", String.class, classId);
        if (n.isEmpty()) throw new BusinessRuleException("NO_CLASS", "No such class.");
        return n.get(0);
    }

    private void requireMayTake(Long classId, LocalDate day, boolean head) {
        LocalDate today = LocalDate.now(TZ);
        if (day.isAfter(today)) throw new BusinessRuleException("FUTURE_DAY", "The register cannot be taken for a day still to come.");
        if (head) return;
        Long me = CurrentUser.requireId();
        Integer mine = jdbc.queryForObject("""
                select count(*) from school_class_teachers t join academic_years y on y.id = t.academic_year_id
                where t.class_id = ? and t.user_id = ? and y.is_current""", Integer.class, classId, me);
        if (mine == null || mine == 0) throw new BusinessRuleException("NOT_YOUR_CLASS", "Only the class teacher, the Head Teacher or the school administrator takes this class's register.");
        if (day.isBefore(today.minusDays(TEACHER_DAYS_BACK))) {
            throw new BusinessRuleException("TOO_FAR_BACK", "A class teacher corrects the register up to " + TEACHER_DAYS_BACK + " days back; ask the Head Teacher for an older day.");
        }
    }

    /** The class's register for the day: every active pupil of the class, marked Present until saved otherwise. */
    @Transactional(readOnly = true)
    public Register register(Long classId, LocalDate day) {
        requireSchool();
        String className = requireClass(classId);
        List<Map<String, Object>> d = jdbc.queryForList("select id, taken_by_name, taken_at from school_register_days where class_id = ? and day = ?", classId, day);
        Long dayId = d.isEmpty() ? null : ((Number) d.get(0).get("id")).longValue();
        Map<Long, Map<String, Object>> marks = new HashMap<>();
        if (dayId != null) for (Map<String, Object> m : jdbc.queryForList("select student_id, status, note, parent_told from school_register_marks where day_id = ?", dayId)) {
            marks.put(((Number) m.get("student_id")).longValue(), m);
        }
        List<Pupil> pupils = jdbc.query("""
                select s.id, s.registration_no, s.first_name || ' ' || coalesce(s.middle_name || ' ', '') || s.surname, coalesce(s.phone, '') <> ''
                from students s where s.programme_id = ? and (s.status = 'ACTIVE' or s.id in (
                  select m.student_id from school_register_marks m where m.day_id = coalesce(?, -1)))
                order by s.first_name, s.surname""", (rs, i) -> {
            Map<String, Object> m = marks.get(rs.getLong(1));
            return new Pupil(rs.getLong(1), rs.getString(2), rs.getString(3), m == null ? "PRESENT" : (String) m.get("status"),
                    m == null ? null : (String) m.get("note"), m != null && Boolean.TRUE.equals(m.get("parent_told")), rs.getBoolean(4));
        }, classId, dayId);
        return new Register(classId, className, day, dayId != null, d.isEmpty() ? null : (String) d.get(0).get("taken_by_name"),
                d.isEmpty() ? null : ((java.sql.Timestamp) d.get(0).get("taken_at")).toInstant().atOffset(java.time.ZoneOffset.ofHours(3)), pupils,
                pupils.stream().filter(p -> "PRESENT".equals(p.status())).count(), pupils.stream().filter(p -> "ABSENT".equals(p.status())).count(),
                pupils.stream().filter(p -> "LATE".equals(p.status())).count(), pupils.stream().filter(p -> "EXCUSED".equals(p.status())).count());
    }

    /** Saves the day's register; on the day itself, the parent of each pupil newly marked absent is told by SMS. */
    @Transactional
    public Register save(Long classId, LocalDate day, List<MarkInput> in, boolean head) {
        requireSchool();
        String className = requireClass(classId);
        requireMayTake(classId, day, head);
        Set<Long> pupils = new HashSet<>(jdbc.queryForList("select id from students where programme_id = ? and status = 'ACTIVE'", Long.class, classId));
        for (MarkInput m : in) {
            if (m.studentId() == null || !pupils.contains(m.studentId())) throw new BusinessRuleException("NOT_IN_CLASS", "A pupil in the list is not in " + className + ".");
            String s = m.status() == null ? "" : m.status().trim().toUpperCase(Locale.ROOT);
            if (!STATUSES.contains(s)) throw new BusinessRuleException("STATUS_INVALID", "Mark each pupil present, absent, late or excused.");
        }
        Long dayId = jdbc.queryForObject("""
                insert into school_register_days (tenant_id, class_id, day, taken_by_name) values (cims_current_tenant(), ?, ?, ?)
                on conflict (tenant_id, class_id, day) do update set taken_by_name = excluded.taken_by_name, taken_at = now()
                returning id""", Long.class, classId, day, CurrentUser.name());
        boolean today = day.equals(LocalDate.now(TZ));
        int told = 0;
        for (MarkInput m : in) {
            String s = m.status().trim().toUpperCase(Locale.ROOT);
            String note = m.note() == null || m.note().isBlank() ? null : m.note().trim().substring(0, Math.min(200, m.note().trim().length()));
            Boolean wasTold = jdbc.query("""
                    insert into school_register_marks (tenant_id, day_id, student_id, status, note) values (cims_current_tenant(), ?, ?, ?, ?)
                    on conflict (tenant_id, day_id, student_id) do update set status = excluded.status, note = excluded.note
                    returning parent_told""", rs -> rs.next() ? rs.getBoolean(1) : null, dayId, m.studentId(), s, note);
            if (today && "ABSENT".equals(s) && !Boolean.TRUE.equals(wasTold)) {
                Map<String, Object> p = jdbc.queryForMap("select first_name, surname, phone from students where id = ?", m.studentId());
                if (p.get("phone") != null && !((String) p.get("phone")).isBlank()) {
                    messaging.event("PUPIL_ABSENT", (String) p.get("phone"), Map.of("pupil", p.get("first_name") + " " + p.get("surname"),
                            "className", className, "date", DAY.format(day)));
                    jdbc.update("update school_register_marks set parent_told = true where day_id = ? and student_id = ?", dayId, m.studentId());
                    told++;
                }
            }
        }
        audit.record("SCHOOL_REGISTER_TAKEN", "Programme", classId, Map.of("day", day.toString(), "pupils", in.size(), "parentsTold", told));
        return register(classId, day);
    }

    /** b477: attendance per pupil of a class between two days from the register (present and late over days not excused), in %. */
    public Map<Long, java.math.BigDecimal> attendance(Long classId, LocalDate from, LocalDate to) {
        Map<Long, java.math.BigDecimal> out = new HashMap<>();
        jdbc.query("""
                select m.student_id, 100.0 * count(*) filter (where m.status in ('PRESENT', 'LATE')) / nullif(count(*) filter (where m.status <> 'EXCUSED'), 0)
                from school_register_marks m join school_register_days d on d.id = m.day_id
                where d.class_id = ? and d.day between ? and ? group by m.student_id""", rs -> {
            if (rs.getBigDecimal(2) != null) out.put(rs.getLong(1), rs.getBigDecimal(2).setScale(0, java.math.RoundingMode.HALF_UP));
        }, classId, from, to);
        return out;
    }
}
