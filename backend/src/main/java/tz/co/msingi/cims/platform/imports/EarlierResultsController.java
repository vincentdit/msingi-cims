package tz.co.msingi.cims.platform.imports;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Results from before CIMS, brought in by data migration (BR-39), shown with the student's record. */
@Tag(name = "Earlier results")
@RestController
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EarlierResultsController {

    private final JdbcTemplate jdbc;

    /** {@code ca} and {@code se} as NACTVET keeps them (out of their weights) for results read from NACTVET (b112). */
    public record Module(String code, String title, BigDecimal credits, BigDecimal marks, String grade, BigDecimal points, BigDecimal ca, BigDecimal se,
                         Boolean seConfirmed, Map<String, BigDecimal> caItems, BigDecimal written, BigDecimal practical) {
    }

    /** {@code source}: IMPORT (a Data import) or NACTVET. */
    public record Semester(String academicYear, int semester, int yearOfStudy, BigDecimal gpa, BigDecimal cgpa, String decision, String source,
                           String ntaLevel, java.time.OffsetDateTime fetchedAt, List<Module> modules) {
    }

    @GetMapping("/api/registry/students/{id}/earlier-results")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','EXAMINATIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','MANAGEMENT_VIEWER')")
    public List<Semester> forStudent(@PathVariable Long id) {
        return load(id);
    }

    @Operation(summary = "The signed-in student's results from before CIMS")
    @GetMapping("/api/student/earlier-results")
    @PreAuthorize("hasRole('STUDENT')")
    public List<Semester> mine() {
        List<Long> ids = jdbc.queryForList("select id from students where user_id = ?", Long.class, CurrentUser.requireId());
        return ids.isEmpty() ? List.of() : load(ids.get(0));
    }

    private List<Semester> load(Long studentId) {
        List<Map<String, Object>> sems = jdbc.queryForList("""
                select id, academic_year, semester_no, year_of_study, gpa, cgpa, decision, source, nta_level, fetched_at from legacy_semester_results
                where student_id = ? order by academic_year, semester_no""", studentId);
        return sems.stream().map(s -> new Semester((String) s.get("academic_year"), ((Number) s.get("semester_no")).intValue(),
                ((Number) s.get("year_of_study")).intValue(), (BigDecimal) s.get("gpa"), (BigDecimal) s.get("cgpa"), (String) s.get("decision"),
                (String) s.get("source"), (String) s.get("nta_level"), time(s.get("fetched_at")),
                jdbc.query("""
                        select module_code, module_title, credits, marks, grade, points, ca, se, se_confirmed, ca_items::text, written, practical
                        from legacy_module_results
                        where semester_result_id = ? order by module_code""",
                        (rs, i) -> new Module(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getString(5), rs.getBigDecimal(6),
                                rs.getBigDecimal(7), rs.getBigDecimal(8), (Boolean) rs.getObject(9), items(rs.getString(10)), rs.getBigDecimal(11),
                                rs.getBigDecimal(12)),
                        s.get("id")))).toList();
    }

    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();

    private static Map<String, BigDecimal> items(String json) {
        if (json == null || json.isBlank()) return null;
        Map<String, BigDecimal> out = new java.util.LinkedHashMap<>();
        JSON.readTree(json).properties().forEach(e -> {
            if (e.getValue().isNumber()) out.put(e.getKey(), e.getValue().decimalValue());
        });
        return out;
    }

    private static java.time.OffsetDateTime time(Object o) {
        if (o instanceof java.time.OffsetDateTime t) return t;
        if (o instanceof java.sql.Timestamp t) return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        return null;
    }
}
