package tz.co.msingi.cims.platform.infra;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** {@link JobBus} on this server's own workers (no Kafka): development, tests, or a server without the broker. */
@Component
@ConditionalOnProperty(prefix = "cims.kafka", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LocalJobBus implements JobBus {

    private final ExecutorService pool;
    private final JobRunner runner;

    public LocalJobBus(JobRunner runner, @Value("${cims.jobs.workers:2}") int workers) {
        this.runner = runner;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(Math.max(1, workers), r -> {
            Thread t = new Thread(r, "cims-job-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    @Override
    public void publish(String kind, TenantContext.TenantInfo tenant, String payload) {
        pool.submit(() -> runner.run(kind, tenant, payload));
    }

    @Override
    public String mode() {
        return "LOCAL";
    }
}
