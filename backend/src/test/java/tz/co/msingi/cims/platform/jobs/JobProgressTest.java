package tz.co.msingi.cims.platform.jobs;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tz.co.msingi.cims.platform.infra.SharedCache;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * b380: while another system is answering (NACTVET), the bar's percentage keeps moving but stays within its stage; work left
 * RUNNING by a server that stopped is reported as stopped, so a page no longer waits on it for ever.
 */
class JobProgressTest {

    static final class MemoryCache implements SharedCache {
        final Map<String, byte[]> m = new ConcurrentHashMap<>();
        @Override public Optional<byte[]> get(String key) { return Optional.ofNullable(m.get(key)); }
        @Override public void put(String key, byte[] value, Duration ttl) { m.put(key, value); }
        @Override public Optional<String> lock(String key, Duration ttl) { return Optional.of("t"); }
        @Override public void unlock(String key, String token) { }
        @Override public String mode() { return "memory"; }
    }

    final MemoryCache cache = new MemoryCache();
    final JobService jobs = new JobService(cache, JsonMapper.builder().build());

    @Test
    void thePercentageMovesWhileWaitingAndStaysWithinTheStage() throws Exception {
        String id = jobs.start("Fetching", () -> Job.current().waiting("Asking NACTVET", 0, 40, 2, () -> {
            try { Thread.sleep(3500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return "answered";
        })).id();
        Thread.sleep(2600);
        JobService.JobView mid = jobs.get(id);
        assertThat(mid.state()).isEqualTo("RUNNING");
        assertThat(mid.stage()).isEqualTo("Asking NACTVET");
        assertThat(mid.percent()).isBetween(1, 39);
        assertThat(mid.detail()).startsWith("Waiting");
        long until = System.currentTimeMillis() + 5000;
        while (!"DONE".equals(jobs.get(id).state()) && System.currentTimeMillis() < until) Thread.sleep(100);
        assertThat(jobs.get(id).state()).isEqualTo("DONE");
        assertThat(jobs.get(id).percent()).isEqualTo(100);
        assertThat(jobs.get(id).result()).isEqualTo("answered");
    }

    @Test
    void workWhoseServerStoppedIsReportedAsStopped() {
        cache.put("job:0:old", "{\"title\":\"Fetching\",\"state\":\"RUNNING\",\"percent\":30,\"stage\":\"Asking NACTVET\"}".getBytes(StandardCharsets.UTF_8), Duration.ofDays(1));
        JobService.JobView v = jobs.get("old");
        assertThat(v.state()).isEqualTo("FAILED");
        assertThat(v.message()).contains("restarted");

        long stale = System.currentTimeMillis() - JobService.STALE_MS - 1000;
        cache.put("job:0:quiet", ("{\"title\":\"T\",\"state\":\"RUNNING\",\"percent\":5,\"beat\":" + stale + "}").getBytes(StandardCharsets.UTF_8), Duration.ofDays(1));
        assertThat(jobs.get("quiet").state()).isEqualTo("FAILED");

        cache.put("job:0:alive", ("{\"title\":\"T\",\"state\":\"RUNNING\",\"percent\":5,\"beat\":" + System.currentTimeMillis() + "}").getBytes(StandardCharsets.UTF_8), Duration.ofDays(1));
        assertThat(jobs.get("alive").state()).isEqualTo("RUNNING");
    }
}
