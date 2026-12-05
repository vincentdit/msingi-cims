package tz.co.msingi.cims.exams;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Assessment schemes (b203). The Examinations Office sets, for a semester, the assessment items every module follows: the coursework
 * items (CAT 1, CAT 2, Assignment 1, ...) and the examination papers, each with its weight, what it is marked out of, its pass mark and
 * the Almanac entry that opens and closes its marks entry. A scheme is for the whole college or for one department; a department's own
 * scheme comes first. Modules not yet marked take it as their assessment plan (OfferingService); the CA items add up to the CA weight
 * of the module's regulations, the SE items to the SE weight.
 */
@Service
@RequiredArgsConstructor
public class AssessmentSchemeService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record Item(@NotBlank @Size(max = 80) String name, @NotNull AssessmentComponent.Category category,
                       @NotNull @DecimalMin("0.5") @DecimalMax("100") BigDecimal weight,
                       @NotNull @DecimalMin("1") @DecimalMax("1000") BigDecimal maxScore,
                       @DecimalMin("0") BigDecimal passMark, Long calendarEventId) {
    }

    public record ItemView(String name, String category, BigDecimal weight, BigDecimal maxScore, BigDecimal passMark, Long calendarEventId,
                           String calendarEventTitle, LocalDate opens, LocalDate closes) {
    }

    public record SchemeView(Long id, Long departmentId, String departmentName, BigDecimal caTotal, BigDecimal seTotal, List<ItemView> items,
                             String updatedByName, OffsetDateTime updatedAt) {
    }

    public record SchemeRequest(Long departmentId, @NotEmpty @Size(max = 20) List<@Valid Item> items) {
    }

    public record AlmanacEntry(Long id, String title, String kind, LocalDate startDate, LocalDate endDate, String semesterName) {
    }

    @Transactional(readOnly = true)
    public List<SchemeView> list(Long semesterId) {
        return jdbc.query("""
                select s.id, s.department_id, d.name, s.updated_by_name, s.updated_at from assessment_schemes s
                left join departments d on d.id = s.department_id where s.semester_id = ? order by s.department_id nulls first, d.name""",
                (rs, i) -> {
                    long id = rs.getLong(1);
                    List<ItemView> items = items(id);
                    return new SchemeView(id, (Long) rs.getObject(2), rs.getString(3), total(items, "CA"), total(items, "SE"), items,
                            rs.getString(4), rs.getObject(5, OffsetDateTime.class));
                }, semesterId);
    }

    /** The scheme modules of a department follow in the semester: the department's own, else the whole college's. */
    @Transactional(readOnly = true)
    public Optional<List<ItemView>> itemsFor(Long semesterId, Long departmentId) {
        List<Long> ids = jdbc.queryForList("""
                select id from assessment_schemes where semester_id = ? and (department_id = ? or department_id is null)
                order by department_id nulls last limit 1""", Long.class, semesterId, departmentId == null ? -1L : departmentId);
        return ids.isEmpty() ? Optional.empty() : Optional.of(items(ids.get(0)));
    }

    @Transactional
    public List<SchemeView> save(Long semesterId, SchemeRequest req) {
        Map<String, Object> sem = semester(semesterId);
        String deptName = null;
        if (req.departmentId() != null) {
            deptName = jdbc.queryForList("select name from departments where id = ?", String.class, req.departmentId()).stream().findFirst()
                    .orElseThrow(() -> new NotFoundException("Department", req.departmentId()));
        }
        check(req.items(), ((Number) sem.get("academic_year_id")).longValue());
        Long id = jdbc.queryForList("select id from assessment_schemes where semester_id = ? and coalesce(department_id, 0) = ?", Long.class,
                semesterId, req.departmentId() == null ? 0L : req.departmentId()).stream().findFirst().orElse(null);
        if (id == null) {
            id = jdbc.queryForObject("""
                    insert into assessment_schemes (tenant_id, semester_id, department_id, updated_by_name)
                    values (cims_current_tenant(), ?, ?, ?) returning id""", Long.class, semesterId, req.departmentId(), CurrentUser.name());
        } else {
            jdbc.update("update assessment_schemes set updated_by_name = ?, updated_at = now() where id = ?", CurrentUser.name(), id);
            jdbc.update("delete from assessment_scheme_items where scheme_id = ?", id);
        }
        short order = 0;
        for (Item it : sorted(req.items())) {
            jdbc.update("""
                    insert into assessment_scheme_items (tenant_id, scheme_id, name, category, weight, max_score, pass_mark, calendar_event_id, sort_order)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)""", id, it.name().trim().replaceAll("\\s+", " "), it.category().name(),
                    it.weight(), it.maxScore(), it.passMark(), it.calendarEventId(), order++);
        }
        audit.record("ASSESSMENT_SCHEME_SAVED", "Semester", semesterId, Map.of("department", deptName == null ? "whole college" : deptName,
                "items", req.items().stream().map(i -> i.name().trim() + " " + i.category() + " " + i.weight().stripTrailingZeros().toPlainString()).toList()));
        return list(semesterId);
    }

    @Transactional
    public List<SchemeView> delete(Long semesterId, Long departmentId) {
        int n = jdbc.update("delete from assessment_schemes where semester_id = ? and coalesce(department_id, 0) = ?", semesterId,
                departmentId == null ? 0L : departmentId);
        if (n > 0) audit.record("ASSESSMENT_SCHEME_DELETED", "Semester", semesterId, Map.of("department", String.valueOf(departmentId)));
        return list(semesterId);
    }

    /** Almanac entries of the semester's academic year an item's marks entry can follow (not holidays). */
    @Transactional(readOnly = true)
    public List<AlmanacEntry> almanacEntries(Long semesterId) {
        Map<String, Object> sem = semester(semesterId);
        return jdbc.query("""
                select e.id, e.title, e.kind, e.start_date, e.end_date, s.name from calendar_events e left join semesters s on s.id = e.semester_id
                where e.academic_year_id = ? and e.kind <> 'HOLIDAY' and (e.semester_id is null or e.semester_id = ?)
                order by (e.kind = 'MARKS_ENTRY') desc, e.start_date, e.title""",
                (rs, i) -> new AlmanacEntry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class),
                        rs.getObject(5, LocalDate.class), rs.getString(6)), sem.get("academic_year_id"), semesterId);
    }

    /** The Almanac entry's dates, checked to be of the given academic year. */
    public Optional<LocalDate[]> eventDates(Long eventId, long academicYearId) {
        if (eventId == null) return Optional.empty();
        return Optional.of(jdbc.query("select start_date, end_date, academic_year_id from calendar_events where id = ?", rs -> {
            if (!rs.next()) throw new BusinessRuleException("UNKNOWN_ALMANAC_ENTRY", "That Almanac entry no longer exists");
            if (rs.getLong(3) != academicYearId) throw new BusinessRuleException("ALMANAC_OTHER_YEAR", "That Almanac entry is for another academic year");
            return new LocalDate[]{rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class)};
        }, eventId));
    }

    static void checkItems(List<String> names, List<AssessmentComponent.Category> cats) {
        Set<String> seen = new HashSet<>();
        for (String n : names) {
            String k = n.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            if (k.isEmpty() || !k.matches(".*\\p{L}.*")) throw new BusinessRuleException("ITEM_NAME", "Give each item a name, e.g. CAT 1");
            if (!seen.add(k)) throw new BusinessRuleException("ITEM_TWICE", n.trim() + " is listed twice");
        }
        if (!cats.contains(AssessmentComponent.Category.CA)) throw new BusinessRuleException("NO_CA_ITEM", "Add at least one coursework (CA) item");
        if (!cats.contains(AssessmentComponent.Category.SE)) throw new BusinessRuleException("NO_SE_ITEM", "Add at least one examination (SE) item");
    }

    private void check(List<Item> items, long yearId) {
        checkItems(items.stream().map(Item::name).toList(), items.stream().map(Item::category).toList());
        BigDecimal total = BigDecimal.ZERO;
        for (Item it : items) {
            if (it.passMark() != null && it.passMark().compareTo(it.maxScore()) > 0) {
                throw new BusinessRuleException("PASS_MARK", it.name().trim() + ": the pass mark cannot be more than it is marked out of (" + it.maxScore().stripTrailingZeros().toPlainString() + ")");
            }
            eventDates(it.calendarEventId(), yearId);
            total = total.add(it.weight());
        }
        if (total.compareTo(new BigDecimal("100")) != 0) {
            throw new BusinessRuleException("SCHEME_WEIGHTS", "The weights of all items must add up to 100 (now " + total.stripTrailingZeros().toPlainString() + ")");
        }
    }

    private List<ItemView> items(long schemeId) {
        return jdbc.query("""
                select i.name, i.category, i.weight, i.max_score, i.pass_mark, i.calendar_event_id, e.title, e.start_date, e.end_date
                from assessment_scheme_items i left join calendar_events e on e.id = i.calendar_event_id where i.scheme_id = ? order by i.sort_order, i.id""",
                (rs, i) -> new ItemView(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        (Long) rs.getObject(6), rs.getString(7), rs.getObject(8, LocalDate.class), rs.getObject(9, LocalDate.class)), schemeId);
    }

    private static List<Item> sorted(List<Item> items) {
        List<Item> l = new ArrayList<>(items);
        l.sort(java.util.Comparator.comparing(Item::category));   // coursework first (stable)
        return l;
    }

    private static BigDecimal total(List<ItemView> items, String cat) {
        return items.stream().filter(i -> cat.equals(i.category())).map(ItemView::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Map<String, Object> semester(Long semesterId) {
        return jdbc.queryForList("select id, academic_year_id from semesters where id = ?", semesterId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Semester", semesterId));
    }
}
