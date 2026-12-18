package tz.co.msingi.cims.platform.imports;

import tz.co.msingi.cims.platform.infra.SharedCache;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Where the signing-off of a file has got to (b126), for the progress bar: the stage, the percentage, the row and what is being done.
 * Kept in the shared cache for an hour so any backend instance can answer; the work reports through {@link #current()}, so the checks
 * and the applying report without passing anything along. Reports at most a few times a second.
 */
@lombok.extern.slf4j.Slf4j
public final class ImportProgress {

    /** The stages of signing off, and the share of the bar each takes. */
    public enum Stage {
        STARTING("Starting", 0, 2), CHECKING("Checking every row again", 2, 15), NECTA("Asking NECTA for the results", 15, 50),
        APPLYING("Adding the applicants and applications", 50, 96), FINISHING("Starting the eligibility check and finishing", 96, 100),
        RECORDS("Applying the rows", 15, 96);

        final String label;
        final int from, to;

        Stage(String label, int from, int to) {
            this.label = label;
            this.from = from;
            this.to = to;
        }
    }

    private static final tools.jackson.databind.ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();
    private static final ThreadLocal<ImportProgress> CURRENT = new ThreadLocal<>();
    private static final ImportProgress NONE = new ImportProgress(null, null);

    private final SharedCache cache;
    private final String key;
    private long last;

    private ImportProgress(SharedCache cache, String key) {
        this.cache = cache;
        this.key = key;
    }

    static String key(Long tenantId, Long batchId) {
        return "import-progress:" + tenantId + ":" + batchId;
    }

    static ImportProgress start(SharedCache cache, Long tenantId, Long batchId) {
        ImportProgress p = new ImportProgress(cache, key(tenantId, batchId));
        CURRENT.set(p);
        return p;
    }

    static void clear() {
        CURRENT.remove();
    }

    /** The progress of the work on this thread; one that reports nowhere when nothing is being signed off in the background. */
    public static ImportProgress current() {
        ImportProgress p = CURRENT.get();
        return p == null ? NONE : p;
    }

    /** At {@code done} of {@code total} in a stage, doing {@code what}. */
    public void at(Stage stage, int done, int total, String what) {
        if (cache == null) return;
        long now = System.currentTimeMillis();
        if (done != 0 && done != total && now - last < 300) return;
        last = now;
        int pct = total <= 0 ? stage.from : stage.from + (int) Math.floor((stage.to - stage.from) * (double) Math.min(done, total) / total);
        write("RUNNING", pct, stage.label, done, total, what, null);
    }

    void done(String summary) {
        write("DONE", 100, "Applied", 0, 0, summary, null);
    }

    void failed(String message) {
        write("FAILED", 0, "Not applied", 0, 0, null, message);
    }

    private void write(String state, int pct, String stage, int done, int total, String what, String message) {
        if (cache == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("state", state);
        m.put("percent", pct);
        m.put("stage", stage);
        m.put("done", done);
        m.put("total", total);
        m.put("detail", what);
        m.put("message", message);
        m.put("at", java.time.Instant.now().toString());
        try {
            cache.put(key, JSON.writeValueAsBytes(m), Duration.ofHours(1));
        } catch (Exception ignored) {
            log.debug("Import progress bar not updated: {}", ignored.toString());   // b408 (R-13)
            // the bar is a convenience: the work goes on without it
        }
    }

    static Map<String, Object> read(SharedCache cache, Long tenantId, Long batchId) {
        return cache.get(key(tenantId, batchId)).map(b -> {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = JSON.readValue(new String(b, StandardCharsets.UTF_8), Map.class);
                return m;
            } catch (Exception e) {
                log.debug("Import progress could not be read: {}", e.toString());   // b408 (R-13)
                return Map.<String, Object>of("state", "NONE");
            }
        }).orElse(Map.of("state", "NONE"));
    }
}
