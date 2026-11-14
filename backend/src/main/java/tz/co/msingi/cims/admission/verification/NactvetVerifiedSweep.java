package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.Duration;

/**
 * Keeps the NACTVET jobs of the verification page moving without anyone clicking (b105): when the backend starts and every two
 * minutes, a job whose worker stopped (no heartbeat for ten minutes: the server restarted, the worker died) goes back in the queue
 * and carries on from the page it stopped at, and every college with jobs waiting gets a worker.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NactvetVerifiedSweep {

    static final int DEAD_MINUTES = 10;

    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final NactvetVerifiedJobs jobs;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        try {
            runNow();
        } catch (RuntimeException e) {
            log.warn("NACTVET jobs not picked up at start: {}", e.getMessage());
        }
    }

    @Scheduled(cron = "${cims.nactvet.verification.sweep-cron:20 */2 * * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("nactvet-verified-sweep", Duration.ofSeconds(90), Duration.ofSeconds(20), this::runNow);
    }

    public void runNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            TenantContext.TenantInfo tenant = new TenantContext.TenantInfo(t.getId(), t.getCode());
            try {
                Boolean waiting = TenantContext.callAs(tenant, () -> tx.execute(x -> {
                    int back = jdbc.update("""
                            update nactvet_verified_pulls set status = 'QUEUED',
                              message = 'Carrying on from where it stopped (the server restarted or the worker stopped).'
                            where status = 'RUNNING' and coalesce(heartbeat_at, started_at, requested_at) < now() - make_interval(mins => ?)""", DEAD_MINUTES);
                    if (back > 0) log.info("{} NACTVET job(s) of {} carry on after their worker stopped", back, t.getCode());
                    return jdbc.queryForObject("select exists (select 1 from nactvet_verified_pulls where status = 'QUEUED')", Boolean.class);
                }));
                if (Boolean.TRUE.equals(waiting)) jobs.kick(tenant);
            } catch (RuntimeException e) {
                log.warn("NACTVET jobs of {} not checked: {}", t.getCode(), e.getMessage());
            }
        }
    }
}
