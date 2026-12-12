package tz.co.msingi.cims.timetable;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b298: the examination periods of a semester, drawn from the Academic calendar's key dates of kind Examinations, and the holidays
 * that fall in them. A key date linked to the semester belongs to it. One linked to no semester belongs to the semester it starts in
 * (from the semester's start to the next semester's start, or the end of the year), unless its title names another semester
 * ("Semester II", "Semester 2"): exams often run after the semester's teaching ends (Semester I: classes to 5 March, examinations from
 * 23 March).
 */
@Component
@RequiredArgsConstructor
class ExamPeriods {

    record Period(Long id, String title, LocalDate startDate, LocalDate endDate) {
        boolean contains(LocalDate d) {
            return !d.isBefore(startDate) && !d.isAfter(endDate);
        }
    }

    record Periods(List<Period> exams, List<Period> holidays) {
        boolean allows(LocalDate d) {
            return exams.stream().anyMatch(p -> p.contains(d));
        }

        Period holiday(LocalDate d) {
            return holidays.stream().filter(p -> p.contains(d)).findFirst().orElse(null);
        }
    }

    private static final Pattern NAMED = Pattern.compile("semester\\s+(i{1,3}|iv|[1-4])\\b", Pattern.CASE_INSENSITIVE);

    private final JdbcTemplate jdbc;

    Periods of(Long semesterId) {
        var s = jdbc.queryForMap("""
                select s.id, s.academic_year_id, s.start_date, s.semester_no, y.end_date as year_end,
                       (select min(n.start_date) from semesters n where n.academic_year_id = s.academic_year_id and n.start_date > s.start_date) as next_start
                from semesters s join academic_years y on y.id = s.academic_year_id where s.id = ?""", semesterId);
        LocalDate start = ((java.sql.Date) s.get("start_date")).toLocalDate();
        LocalDate until = s.get("next_start") != null ? ((java.sql.Date) s.get("next_start")).toLocalDate().minusDays(1)
                : ((java.sql.Date) s.get("year_end")).toLocalDate();
        int no = ((Number) s.get("semester_no")).intValue();
        Long yearId = ((Number) s.get("academic_year_id")).longValue();
        List<Period> exams = new ArrayList<>();
        jdbc.query("""
                select id, title, start_date, end_date, semester_id from calendar_events
                where academic_year_id = ? and kind = 'EXAMINATIONS' order by start_date, id""", rs -> {
            Long linked = (Long) rs.getObject(5);
            LocalDate a = rs.getObject(3, LocalDate.class), b = rs.getObject(4, LocalDate.class);
            boolean mine = linked != null ? linked.equals(semesterId)
                    : !a.isBefore(start) && !a.isAfter(until) && names(rs.getString(2), no);
            if (mine) exams.add(new Period(rs.getLong(1), rs.getString(2), a, b));
        }, yearId);
        List<Period> holidays = new ArrayList<>();
        if (!exams.isEmpty()) {
            LocalDate from = exams.stream().map(Period::startDate).min(LocalDate::compareTo).get();
            LocalDate to = exams.stream().map(Period::endDate).max(LocalDate::compareTo).get();
            jdbc.query("""
                    select id, title, start_date, end_date from calendar_events
                    where academic_year_id = ? and kind = 'HOLIDAY' and end_date >= ? and start_date <= ? order by start_date""",
                    rs -> { holidays.add(new Period(rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class))); },
                    yearId, from, to);
        }
        return new Periods(exams, holidays);
    }

    /** True when the title names no semester, or names this one ("Semester I and II" names both). */
    static boolean names(String title, int semesterNo) {
        Matcher m = NAMED.matcher(title == null ? "" : title);
        List<Integer> named = new ArrayList<>();
        while (m.find()) named.add(number(m.group(1)));
        // "Semester I and II": the second number follows "and"
        Matcher and = Pattern.compile("semester\\s+(?:i{1,3}|iv|[1-4])\\s+(?:and|&|na)\\s+(i{1,3}|iv|[1-4])\\b", Pattern.CASE_INSENSITIVE)
                .matcher(title == null ? "" : title);
        while (and.find()) named.add(number(and.group(1)));
        return named.isEmpty() || named.contains(semesterNo);
    }

    private static int number(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "i", "1" -> 1;
            case "ii", "2" -> 2;
            case "iii", "3" -> 3;
            default -> 4;
        };
    }
}
