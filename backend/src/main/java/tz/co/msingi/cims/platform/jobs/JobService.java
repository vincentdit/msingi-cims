package tz.co.msingi.cims.platform.jobs;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.infra.SharedCache;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * b225: long work (numbering students, handing over a window, a billing run...) run in the background so the page shows a progress bar
 * with its percentage instead of a button that waits. The state is kept in the shared cache for a day, under the college and an id
 * nobody can guess, and only the person who started it reads it. The work runs as that person in that college, in its own transaction
 * (all or nothing, as when run in the request); what it returns is given back as the job's result.
 */
@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class JobService {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "cims-job");
        t.setDaemon(true);
        return t;
    });

    /** b380: each running job says it is alive every 15 s; one left RUNNING by a restarted server is reported as stopped. */
    private static final java.util.concurrent.ScheduledExecutorService HEART = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "cims-job-heartbeat");
        t.setDaemon(true);
        return t;
    });
    static final long STALE_MS = 90_000;

    private final SharedCache cache;
    private final tools.jackson.databind.ObjectMapper json;   // the application's, so a result reads as the request would have answered

    /** What the progress bar shows. */
    public record JobView(String id, String title, String state, int percent, String stage, int done, int total, String detail, String message,
                          Object result) {
    }

    /** Starts the work in the background and answers at once with the job (RUNNING, 0%). */
    public JobView start(String title, Supplier<Object> work) {
        Long tenant = TenantContext.current().map(TenantContext.TenantInfo::id).orElse(0L);
        TenantContext.TenantInfo info = TenantContext.current().orElse(null);
        Long owner = CurrentUser.id().orElse(null);
        String id = UUID.randomUUID().toString();
        Tracker t = new Tracker(key(tenant, id), id, title, owner);
        t.write("RUNNING", 0, "Starting", 0, 0, null, null, null);
        var heartbeat = HEART.scheduleAtFixedRate(t::beat, 15, 15, java.util.concurrent.TimeUnit.SECONDS);
        Runnable body = () -> {
            Job.set(new Job(t));
            try {
                Object result = work.get();
                t.write("DONE", 100, "Done", t.total, t.total, null, null, result);
            } catch (BusinessRuleException e) {
                t.write("FAILED", t.percent, t.stage, t.done, t.total, null, e.getMessage(), null);
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(JobService.class).warn("Job {} ({}) failed", id, title, e);
                t.write("FAILED", t.percent, t.stage, t.done, t.total, null,
                        "Not done: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), null);
            } finally {
                heartbeat.cancel(false);
                Job.clear();
            }
        };
        Runnable inTenant = info == null ? body : () -> TenantContext.runAs(info, body);
        POOL.submit(new org.springframework.security.concurrent.DelegatingSecurityContextRunnable(inTenant));
        return get(id);
    }

    /**
     * b367: the answer of an endpoint that can run in the background: with {@code background} the job at once (202, for the progress bar
     * with its percentage), without it the work done in the request as before.
     */
    public org.springframework.http.ResponseEntity<Object> respond(boolean background, String title, Supplier<Object> work) {
        if (background) return org.springframework.http.ResponseEntity.accepted().body(start(title, work));
        return org.springframework.http.ResponseEntity.ok(work.get());
    }

    /** The job's state, for the person who started it. */
    public JobView get(String id) {
        Long tenant = TenantContext.current().map(TenantContext.TenantInfo::id).orElse(0L);
        Map<String, Object> m = cache.get(key(tenant, id)).map(this::read).orElseThrow(() -> new NotFoundException("Job", id));
        Object owner = m.get("owner");
        Long me = CurrentUser.id().orElse(null);
        if (owner != null && (me == null || !String.valueOf(owner).equals(String.valueOf(me)))) {
            throw new AccessDeniedException("This work was started by someone else");
        }
        // b380: work whose server stopped (a restart, a new release) never finishes: say so instead of a bar that never moves
        if ("RUNNING".equals(m.get("state")) && (!(m.get("beat") instanceof Number beat) || System.currentTimeMillis() - beat.longValue() > STALE_MS)) {
            return new JobView(id, (String) m.get("title"), "FAILED", ((Number) m.getOrDefault("percent", 0)).intValue(), (String) m.get("stage"),
                    ((Number) m.getOrDefault("done", 0)).intValue(), ((Number) m.getOrDefault("total", 0)).intValue(), null,
                    "Stopped: the server was restarted while this was running, so it did not finish. Start it again.", null);
        }
        return new JobView(id, (String) m.get("title"), (String) m.get("state"), ((Number) m.getOrDefault("percent", 0)).intValue(), (String) m.get("stage"),
                ((Number) m.getOrDefault("done", 0)).intValue(), ((Number) m.getOrDefault("total", 0)).intValue(), (String) m.get("detail"),
                (String) m.get("message"), m.get("result"));
    }

    private static String key(Long tenant, String id) {
        return "job:" + tenant + ":" + id;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> read(byte[] b) {
        try {
            return json.readValue(new String(b, StandardCharsets.UTF_8), Map.class);
        } catch (Exception e) {
            log.debug("Job progress could not be read: {}", e.toString());   // b408 (R-13)
            return Map.of("state", "NONE");
        }
    }

    /** Writes the job's state to the shared cache; a stage takes the part of the bar from {@code from} to {@code to} per cent. */
    final class Tracker {
        private final String key, id, title;
        private final Long owner;
        String stage = "Starting";
        int done, total, percent;
        private int from = 0, to = 99;

        Tracker(String key, String id, String title, Long owner) {
            this.key = key;
            this.id = id;
            this.title = title;
            this.owner = owner;
        }

        void stage(String label, int from, int to) {
            this.from = Math.max(percent, Math.min(99, from));
            this.to = Math.max(this.from, Math.min(99, to));
            stage = label;
            done = 0;
            total = 0;
            write("RUNNING", this.from, label, 0, 0, null, null, null);
        }

        void running(int done, int total, String detail) {
            this.done = done;
            this.total = total;
            int pct = total <= 0 ? from : from + (int) Math.floor((to - from) * (double) Math.min(done, total) / total);
            write("RUNNING", Math.max(percent, pct), stage, done, total, detail, null, null);
        }

        private String lastState = "RUNNING", lastDetail;

        /** b380: the same state again with a fresh "beat", so a reader can tell running work from work whose server stopped. */
        synchronized void beat() {
            if ("RUNNING".equals(lastState)) write(lastState, percent, stage, done, total, lastDetail, null, null);
        }

        synchronized void write(String state, int pct, String stage, int done, int total, String detail, String message, Object result) {
            this.percent = pct;
            this.lastState = state;
            this.lastDetail = detail;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("title", title);
            m.put("owner", owner);
            m.put("state", state);
            m.put("percent", pct);
            m.put("stage", stage);
            m.put("done", done);
            m.put("total", total);
            m.put("detail", detail);
            m.put("message", message);
            m.put("result", result);
            m.put("beat", System.currentTimeMillis());
            try {
                cache.put(key, json.writeValueAsBytes(m), Duration.ofDays(1));
            } catch (Exception e) {
                log.debug("Job progress bar not updated: {}", e.toString());   // b408 (R-13)
                // the bar is a convenience: the work goes on without it
            }
        }
    }
}
