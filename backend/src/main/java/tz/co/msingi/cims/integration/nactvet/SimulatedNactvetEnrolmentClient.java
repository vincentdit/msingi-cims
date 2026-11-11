package tz.co.msingi.cims.integration.nactvet;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Made-up NACTVET enrolment for development and tests: no students unless {@link #give} puts some in for an academic year and intake;
 * like NACTVET, it answers with the asked institution's students only.
 * Integration health says when it is simulated.
 */
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.enrolment", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedNactvetEnrolmentClient implements NactvetEnrolmentClient {

    private final Map<String, List<Enrolled>> byYear = new ConcurrentHashMap<>();

    public void give(String academicYear, String intake, Enrolled student) {
        byYear.computeIfAbsent(academicYear + "|" + intake, k -> new ArrayList<>()).add(student);
    }

    public void clear() {
        byYear.clear();
    }

    @Override
    public Page enrolled(String institutionId, String academicYear, String intake, int pageNumber, int pageSize) {
        List<Enrolled> all = byYear.getOrDefault(academicYear + "|" + intake, List.of()).stream()
                .filter(e -> institutionId.equals(e.institutionId())).toList();
        int pages = Math.max(1, (all.size() + pageSize - 1) / pageSize);
        int from = Math.min(all.size(), (pageNumber - 1) * pageSize);
        return new Page(pageNumber, pages, all.size(), List.copyOf(all.subList(from, Math.min(all.size(), from + pageSize))),
                all.isEmpty() ? "No records found" : null);
    }
}
