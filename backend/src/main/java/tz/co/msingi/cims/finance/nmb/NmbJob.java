package tz.co.msingi.cims.finance.nmb;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** b253: every five minutes, each college with NMB switched on has its account's new credits read; NMB's call starts the same at once. */
@Slf4j
@Component
@RequiredArgsConstructor
public class NmbJob {

    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final NmbService nmb;
    private final ExecutorService nudged = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nmb-nudge");
        t.setDaemon(true);
        return t;
    });

    @Scheduled(fixedDelayString = "${CIMS_NMB_FETCH_MS:300000}", initialDelay = 90000)
    public void run() {
        jobLock.runOnce("nmb-fetch", Duration.ofMinutes(10), Duration.ofSeconds(30), this::runNow);
    }

    public void runNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                TenantContext.runAs(t.toInfo(), () -> {
                    if (nmb.active()) nmb.fetch();
                });
            } catch (RuntimeException e) {
                log.warn("NMB fetch failed for institution {}: {}", t.getCode(), e.getMessage());
            }
        }
    }

    /** NMB called the college's address: its credits are read now, in the background (NMB gets its answer at once). */
    public void nudge(TenantContext.TenantInfo tenant) {
        nudged.submit(() -> {
            try {
                TenantContext.runAs(tenant, () -> {
                    if (nmb.active()) nmb.fetch();
                });
            } catch (RuntimeException e) {
                log.warn("NMB fetch after NMB's call failed for institution {}: {}", tenant.code(), e.getMessage());
            }
        });
    }
}
