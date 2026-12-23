package tz.co.msingi.cims.admission.school;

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
 * b467 (security assessment of 23 December, N-2): each night, the documents of requests for places that came to nothing are removed
 * once they are {@value EnrolmentRequestService#KEEP_DAYS} days old (Personal Data Protection Act 2022: kept no longer than needed).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EnrolmentDocumentsRetentionJob {

    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final EnrolmentRequestService requests;

    @Scheduled(cron = "${cims.school.enrolment-retention-cron:0 40 2 * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("enrolment-documents-retention", Duration.ofMinutes(30), Duration.ofMinutes(1), this::runNow);
    }

    public void runNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                TenantContext.runAs(new TenantContext.TenantInfo(t.getId(), t.getCode()), () -> {
                    int n = requests.removeLapsedDocuments();
                    if (n > 0) log.info("Removed the documents of {} request(s) for places at {} after {} days", n, t.getCode(), EnrolmentRequestService.KEEP_DAYS);
                });
            } catch (RuntimeException e) {
                log.error("Removing old documents of requests for places failed for institution {}", t.getCode(), e);
            }
        }
    }
}
