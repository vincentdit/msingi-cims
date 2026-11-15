package tz.co.msingi.cims.integration.nactvet;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Made-up marks for development and tests, shaped like NACTVET's answers. Without {@link #give} it answers no modules; tests and
 * demonstrations put a student's modules in with {@link #give}. Integration health says when it is simulated.
 */
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.marks", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedNactvetMarksClient implements NactvetMarksClient {

    private final Map<String, List<Row>> byStudent = new ConcurrentHashMap<>();
    private final Map<String, List<Row>> bySemester = new ConcurrentHashMap<>();
    private final Set<String> seConfirmed = ConcurrentHashMap.newKeySet();

    /**
     * A student's module marks as NACTVET would give them: CA out of 40 (as two written tests and an assignment), SE out of 60 from
     * written and practical papers in per cent (practical null: a written paper only).
     */
    public void give(String registrationNumber, String moduleCode, BigDecimal ca, BigDecimal written, BigDecimal practical, BigDecimal se,
                     boolean confirmed) {
        Map<String, BigDecimal> items = new LinkedHashMap<>();
        BigDecimal third = ca.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP);
        items.put("WRI", third);
        items.put("WRII", third);
        items.put("AssgmI", ca.subtract(third).subtract(third));
        List<Row> rows = byStudent.computeIfAbsent(registrationNumber.toUpperCase(), k -> new ArrayList<>());
        rows.removeIf(r -> r.moduleCode().equals(moduleCode));
        rows.add(new Row(moduleCode, "Module " + moduleCode, ca, items, BigDecimal.valueOf(95), written, practical, se, confirmed ? "CONFIRMED" : "PENDING"));
        if (confirmed) seConfirmed.add(registrationNumber.toUpperCase() + "|" + moduleCode);
    }

    /** As {@link #give}, for one academic year and semester only (ONE or TWO): other years and semesters answer as before. */
    public void giveFor(String academicYear, String semester, String registrationNumber, String moduleCode, BigDecimal ca, BigDecimal written,
                        BigDecimal practical, BigDecimal se, boolean confirmed) {
        String key = registrationNumber.toUpperCase() + "|" + academicYear + "|" + semester;
        List<Row> rows = bySemester.computeIfAbsent(key, k -> new ArrayList<>());
        rows.removeIf(r -> r.moduleCode().equals(moduleCode));
        rows.add(new Row(moduleCode, "Module " + moduleCode, ca, Map.of("WRI", ca), BigDecimal.valueOf(95), written, practical, se,
                confirmed ? "CONFIRMED" : "PENDING"));
    }

    private List<Row> rows(String registrationNumber, String academicYear, String semester) {
        List<Row> one = bySemester.get(registrationNumber.toUpperCase() + "|" + academicYear + "|" + semester);
        return one != null ? one : byStudent.getOrDefault(registrationNumber.toUpperCase(), List.of());
    }

    public void clear() {
        bySemester.clear();
        byStudent.clear();
        seConfirmed.clear();
    }

    @Override
    public Answer caComponents(String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake) {
        List<Row> rows = rows(registrationNumber, academicYear, semester).stream()
                .map(r -> new Row(r.moduleCode(), r.moduleName(), r.ca(), r.caItems(), r.attendance(), null, null, null, "PENDING")).toList();
        return new Answer(registrationNumber, null, rows, rows.isEmpty() ? "No records found" : null);
    }

    @Override
    public Answer seResults(String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake) {
        List<Row> rows = rows(registrationNumber, academicYear, semester).stream().filter(r -> r.se() != null)
                .map(r -> new Row(r.moduleCode(), r.moduleName(), r.ca(), Map.of(), null, r.written(), r.practical(), r.se(), r.status())).toList();
        return new Answer(registrationNumber, null, rows, rows.isEmpty() ? "No records found" : null);
    }
}
