package tz.co.msingi.cims.academic.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.academic.service.AcademicDtos.YearIntakeView;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The intakes each academic year takes (b90), read and written with the tenant's row-level security. */
@Component
@RequiredArgsConstructor
public class YearIntakes {

    private final JdbcTemplate jdbc;

    /** Every year's intakes, by year id, earliest first. */
    public Map<Long, List<YearIntakeView>> all() {
        Map<Long, List<YearIntakeView>> out = new LinkedHashMap<>();
        jdbc.query("""
                select a.academic_year_id, i.id, i.code, i.name, a.start_date
                from academic_year_intakes a join intakes i on i.id = a.intake_id
                order by a.start_date, i.name""", rs -> {
            out.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>())
                    .add(new YearIntakeView(rs.getLong(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate()));
        });
        return out;
    }

    public List<YearIntakeView> of(long yearId) {
        return all().getOrDefault(yearId, List.of());
    }

    /** Makes the year take exactly these intakes, each from its date. */
    void set(long yearId, Map<Long, LocalDate> intakes) {
        for (YearIntakeView kept : of(yearId)) {
            if (!intakes.containsKey(kept.intakeId())) {
                Integer used = jdbc.queryForObject("""
                        select (select count(*) from admission_windows where academic_year_id = ? and intake_id = ?)
                             + (select count(*) from students where entry_academic_year_id = ? and intake_id = ?)""",
                        Integer.class, yearId, kept.intakeId(), yearId, kept.intakeId());
                if (used != null && used > 0) {
                    throw new BusinessRuleException("INTAKE_IN_USE", "The " + kept.name()
                            + " intake cannot be taken off this year: it already has admission windows or students");
                }
                jdbc.update("delete from academic_year_intakes where academic_year_id = ? and intake_id = ?", yearId, kept.intakeId());
            }
        }
        intakes.forEach((intakeId, start) -> jdbc.update("""
                insert into academic_year_intakes (tenant_id, academic_year_id, intake_id, start_date)
                values (cims_current_tenant(), ?, ?, ?)
                on conflict (academic_year_id, intake_id) do update set start_date = excluded.start_date""",
                yearId, intakeId, Date.valueOf(start)));
    }

    /**
     * An admission window of a year has to use one of the year's intakes. A year without any listed (from before b90) takes any,
     * and a window keeps the intake it already had.
     */
    public void requireInYear(long yearId, long intakeId, Long previousYearId, Long previousIntakeId) {
        if (previousYearId != null && previousYearId == yearId && previousIntakeId != null && previousIntakeId == intakeId) {
            return;
        }
        List<YearIntakeView> listed = of(yearId);
        if (!listed.isEmpty() && listed.stream().noneMatch(i -> i.intakeId() == intakeId)) {
            throw new BusinessRuleException("INTAKE_NOT_IN_YEAR", "This academic year does not take that intake. It takes "
                    + String.join(" and ", listed.stream().map(YearIntakeView::name).toList())
                    + "; add the intake to the year under Academic calendar first.");
        }
    }
}
