package tz.co.msingi.cims.hr;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Staff attendance from the biometric devices (b136): each member of staff's day (first punch in, last punch out, late after the
 * start of the working day and its margin), the day's register for HR (present, late, on approved leave, absent) and a period's
 * summary per member of staff, with lecturers' timetabled hours a week beside the hours they were in. Public holidays are not working days.
 */
@Service
@RequiredArgsConstructor
public class StaffAttendanceService {

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record Settings(LocalTime dayStarts, LocalTime dayEnds, int lateAfterMinutes, String workDays, String updatedByName) {
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        return jdbc.query("select day_starts, day_ends, late_after_minutes, work_days, updated_by_name from staff_attendance_settings",
                        (rs, i) -> new Settings(rs.getObject(1, LocalTime.class), rs.getObject(2, LocalTime.class), rs.getInt(3), rs.getString(4), rs.getString(5)))
                .stream().findFirst().orElse(new Settings(LocalTime.of(7, 30), LocalTime.of(15, 30), 15, "12345", null));
    }

    @Transactional
    public Settings save(Settings s) {
        if (s.dayStarts() == null || s.dayEnds() == null || !s.dayEnds().isAfter(s.dayStarts())) {
            throw new BusinessRuleException("INVALID_HOURS", "The working day ends after it starts");
        }
        if (s.lateAfterMinutes() < 0 || s.lateAfterMinutes() > 240) throw new BusinessRuleException("INVALID_HOURS", "The late margin is 0 to 240 minutes");
        String days = s.workDays() == null ? "" : s.workDays().replaceAll("[^1-7]", "");
        days = String.join("", new TreeSet<>(Arrays.asList(days.split(""))));
        if (days.isEmpty()) throw new BusinessRuleException("INVALID_HOURS", "Choose the working days");
        jdbc.update("""
                insert into staff_attendance_settings (tenant_id, day_starts, day_ends, late_after_minutes, work_days, updated_by_name) values (?, ?, ?, ?, ?, ?)
                on conflict (tenant_id) do update set day_starts = excluded.day_starts, day_ends = excluded.day_ends,
                  late_after_minutes = excluded.late_after_minutes, work_days = excluded.work_days, updated_by_name = excluded.updated_by_name, updated_at = now()""",
                TenantContext.require().id(), s.dayStarts(), s.dayEnds(), s.lateAfterMinutes(), days, CurrentUser.name());
        audit.record("STAFF_ATTENDANCE_SETTINGS_SAVED", "StaffAttendanceSettings", TenantContext.require().id(), Map.of("workDays", days));
        return settings();
    }

    // ------------------------------------------------------------------ a day

    public record DayLine(Long staffId, String staffNo, String name, String department, String state, OffsetDateTime firstIn, OffsetDateTime lastOut,
                          Double hours, boolean late) {
    }

    public record Day(LocalDate date, boolean workDay, int staff, int present, int late, int onLeave, int absent, List<DayLine> lines) {
    }

    @Transactional(readOnly = true)
    public Day day(LocalDate date) {
        LocalDate d = date == null ? LocalDate.now(ZONE) : date;
        Settings st = settings();
        boolean work = st.workDays().contains(String.valueOf(d.getDayOfWeek().getValue()))
                && count("select count(*) from public_holidays where day = ?", d) == 0;
        List<DayLine> lines = jdbc.query("""
                select m.id, m.staff_no, trim(coalesce(m.title || ' ', '') || m.full_name) as name, dp.name as department,
                       a.first_in, a.last_out, a.punches, coalesce(a.late, false) as late,
                       exists (select 1 from leave_requests l where l.staff_id = m.id and l.status = 'APPROVED' and ? between l.start_on and l.end_on) as on_leave
                from staff_members m left join departments dp on dp.id = m.department_id
                left join staff_attendance_days a on a.staff_member_id = m.id and a.day = ?
                where m.status = 'ACTIVE' order by dp.name nulls last, m.full_name""", (rs, i) -> {
            OffsetDateTime in = rs.getObject("first_in", OffsetDateTime.class), out = rs.getObject("last_out", OffsetDateTime.class);
            String state = in != null ? (rs.getBoolean("late") ? "LATE" : "PRESENT") : rs.getBoolean("on_leave") ? "ON_LEAVE" : work ? "ABSENT" : "OFF";
            return new DayLine(rs.getLong("id"), rs.getString("staff_no"), rs.getString("name"), rs.getString("department"), state, in, out, hours(in, out),
                    rs.getBoolean("late"));
        }, d, d);
        // a day not over yet: nobody is absent before the working day starts
        boolean before = d.equals(LocalDate.now(ZONE)) && LocalTime.now(ZONE).isBefore(st.dayStarts().plusMinutes(st.lateAfterMinutes()));
        if (before) lines = lines.stream().map(l -> "ABSENT".equals(l.state()) ? new DayLine(l.staffId(), l.staffNo(), l.name(), l.department(), "NOT_YET",
                l.firstIn(), l.lastOut(), l.hours(), false) : l).toList();
        return new Day(d, work, lines.size(), count(lines, "PRESENT") + count(lines, "LATE"), count(lines, "LATE"), count(lines, "ON_LEAVE"),
                count(lines, "ABSENT"), lines);
    }

    // ------------------------------------------------------------------ a period

    public record SummaryLine(Long staffId, String staffNo, String name, String department, int workDays, int present, int late, int onLeave, int absent,
                              Double averageHours, Double timetabledHoursAWeek) {
    }

    public record Summary(LocalDate from, LocalDate to, int workDays, List<SummaryLine> lines) {
    }

    @Transactional(readOnly = true)
    public Summary summary(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate t = to == null || to.isAfter(today) ? today : to;
        LocalDate f = from == null ? t.withDayOfMonth(1) : from;
        if (f.isAfter(t)) throw new BusinessRuleException("INVALID_PERIOD", "The period starts after it ends");
        if (Duration.between(f.atStartOfDay(), t.atStartOfDay()).toDays() > 366) throw new BusinessRuleException("INVALID_PERIOD", "A period is at most a year");
        Settings st = settings();
        Set<LocalDate> holidays = new HashSet<>(jdbc.queryForList("select day from public_holidays where day between ? and ?", LocalDate.class, f, t));
        List<LocalDate> workDays = new ArrayList<>();
        for (LocalDate d = f; !d.isAfter(t); d = d.plusDays(1)) {
            if (st.workDays().contains(String.valueOf(d.getDayOfWeek().getValue())) && !holidays.contains(d)) workDays.add(d);
        }
        Map<Long, Double> timetabled = new HashMap<>();
        jdbc.query("""
                select m.id, sum(extract(epoch from (ts.end_time - ts.start_time)) / 3600.0)
                from staff_members m join timetable_slots ts on ts.lecturer_user_id = m.user_id
                join module_offerings o on o.id = ts.offering_id
                join semesters s on s.id = o.semester_id and current_date between s.start_date and s.end_date
                group by m.id""", rs -> {
            timetabled.put(rs.getLong(1), Math.round(rs.getDouble(2) * 10) / 10.0);
        });
        List<SummaryLine> lines = jdbc.query("""
                select m.id, m.staff_no, trim(coalesce(m.title || ' ', '') || m.full_name) as name, dp.name as department,
                       array(select a.day from staff_attendance_days a where a.staff_member_id = m.id and a.day between ? and ?) as days,
                       (select count(*) from staff_attendance_days a where a.staff_member_id = m.id and a.day between ? and ? and a.late) as late,
                       (select avg(extract(epoch from (a.last_out - a.first_in)) / 3600.0) from staff_attendance_days a
                        where a.staff_member_id = m.id and a.day between ? and ? and a.last_out is not null) as avg_hours,
                       array(select l.start_on || ':' || l.end_on from leave_requests l where l.staff_id = m.id and l.status = 'APPROVED'
                             and l.start_on <= ? and l.end_on >= ?) as leave
                from staff_members m left join departments dp on dp.id = m.department_id
                where m.status = 'ACTIVE' order by dp.name nulls last, m.full_name""", (rs, i) -> {
            Set<LocalDate> present = new HashSet<>();
            for (Object o : (Object[]) rs.getArray("days").getArray()) present.add(o instanceof java.sql.Date x ? x.toLocalDate() : LocalDate.parse(o.toString()));
            List<LocalDate[]> leave = new ArrayList<>();
            for (Object o : (Object[]) rs.getArray("leave").getArray()) {
                String[] p = o.toString().split(":");
                leave.add(new LocalDate[]{LocalDate.parse(p[0]), LocalDate.parse(p[1])});
            }
            int onLeave = 0, absent = 0, presentWork = 0;
            for (LocalDate d : workDays) {
                if (present.contains(d)) presentWork++;
                else if (leave.stream().anyMatch(l -> !d.isBefore(l[0]) && !d.isAfter(l[1]))) onLeave++;
                else if (d.isBefore(today)) absent++;
            }
            double avg = rs.getDouble("avg_hours");
            return new SummaryLine(rs.getLong("id"), rs.getString("staff_no"), rs.getString("name"), rs.getString("department"), workDays.size(), presentWork,
                    rs.getInt("late"), onLeave, absent, rs.wasNull() ? null : Math.round(avg * 10) / 10.0, timetabled.get(rs.getLong("id")));
        }, f, t, f, t, f, t, t, f);
        return new Summary(f, t, workDays.size(), lines);
    }

    private static Double hours(OffsetDateTime in, OffsetDateTime out) {
        if (in == null || out == null) return null;
        return Math.round(Duration.between(in, out).toMinutes() / 6.0) / 10.0;
    }

    private static int count(List<DayLine> l, String state) {
        return (int) l.stream().filter(x -> state.equals(x.state())).count();
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }
}
