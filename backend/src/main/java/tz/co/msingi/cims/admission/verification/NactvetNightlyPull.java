package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.Duration;

/**
 * b274: every night (02:15 by default), each active college linked to NACTVET has its NACTVET lists refreshed: the verification
 * results for the years and intakes CIMS is working on, and NACTVET's registrations of those waiting for their numbers. Nothing is
 * recorded or sent to applicants from it: the offices find the lists fresh in the morning.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NactvetNightlyPull {

    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final NactvetVerifiedService service;

    @Scheduled(cron = "${cims.nactvet.verification.nightly-cron:0 15 2 * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("nactvet-nightly-pull", Duration.ofMinutes(10), Duration.ofSeconds(30), this::runNow);
    }

    public void runNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                int n = TenantContext.callAs(new TenantContext.TenantInfo(t.getId(), t.getCode()), service::nightly);
                if (n > 0) log.info("NACTVET nightly refresh of {}: {} job(s) queued", t.getCode(), n);
            } catch (RuntimeException e) {
                log.warn("NACTVET nightly refresh of {} not started: {}", t.getCode(), e.getMessage());
            }
        }
    }
}
