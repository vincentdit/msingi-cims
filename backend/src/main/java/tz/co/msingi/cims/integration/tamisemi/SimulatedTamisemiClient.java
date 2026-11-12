package tz.co.msingi.cims.integration.tamisemi;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Made-up TAMISEMI selections for development and tests: none unless {@link #add} puts some in for a year; like NACTVET, it answers
 * with every institution's selected students, page by page. Integration health says when it is simulated.
 */
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.tamisemi", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedTamisemiClient implements TamisemiClient {

    private final Map<Integer, List<Selected>> byYear = new ConcurrentHashMap<>();

    public void add(int year, Selected s) {
        byYear.computeIfAbsent(year, k -> new CopyOnWriteArrayList<>()).add(s);
    }

    public void clear() {
        byYear.clear();
    }

    @Override
    public Page received(int year, int pageNumber, int pageSize) {
        List<Selected> all = byYear.getOrDefault(year, List.of());
        int pages = Math.max(1, (all.size() + pageSize - 1) / pageSize);
        int from = Math.min(all.size(), (pageNumber - 1) * pageSize);
        return new Page(pageNumber, pages, all.size(), List.copyOf(all.subList(from, Math.min(all.size(), from + pageSize))),
                all.isEmpty() ? "No records found" : null);
    }
}
