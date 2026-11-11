package tz.co.msingi.cims.integration.nactvet;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Made-up NACTVET enrolment for development and tests: no students unless {@link #give} puts some in for an academic year and intake.
 * Integration health says when it is simulated.
 */
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.enrolment", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedNactvetEnrolmentClient implements NactvetEnrolmentClient {

    private final Map<String, List<Enrolled>> byYear = new ConcurrentHashMap<>();
    /** Whether the made-up NACTVET answers with the asked institution's students only (the real one may not). */
    private volatile boolean filtersByInstitution;

    public void filtersByInstitution(boolean yes) {
        filtersByInstitution = yes;
    }

    public void give(String academicYear, String intake, Enrolled student) {
        byYear.computeIfAbsent(academicYear + "|" + intake, k -> new ArrayList<>()).add(student);
    }

    public void clear() {
        byYear.clear();
        filtersByInstitution = false;
    }

    @Override
    public Page enrolled(String academicYear, String intake, int pageNumber, int pageSize, String institutionId, String institutionCode) {
        List<Enrolled> all = byYear.getOrDefault(academicYear + "|" + intake, List.of());
        if (filtersByInstitution && institutionId != null) all = all.stream().filter(e -> institutionId.equals(e.institutionId())).toList();
        int pages = Math.max(1, (all.size() + pageSize - 1) / pageSize);
        int from = Math.min(all.size(), (pageNumber - 1) * pageSize);
        return new Page(pageNumber, pages, all.size(), List.copyOf(all.subList(from, Math.min(all.size(), from + pageSize))),
                all.isEmpty() ? "No records found" : null);
    }
}
