package tz.co.msingi.cims.finance.instalments;

import tz.co.msingi.cims.platform.jobs.JobLock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

/** Every morning: credit used on open invoices (b196), then instalment reminders and late-payment penalties for every active institution (FR-FIN-07). */
@Slf4j
@Component
@RequiredArgsConstructor
public class FeeReminderJob {

    private final JobLock jobLock;

    private final TenantRepository tenants;
    private final InstalmentService service;
    private final tz.co.msingi.cims.finance.billing.CreditService credit;

    @Scheduled(cron = "${cims.finance.reminder-cron:0 30 7 * * *}", zone = "Africa/Dar_es_Salaam")
    public void run() {
        jobLock.runOnce("fee-reminders", Duration.ofHours(1), Duration.ofMinutes(5), this::runNow);
    }

    /** One run of the job; the schedule above runs it through the job lock, so only one instance runs it at a time. */
    public void runNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                // b196: credit pays what it can first, so nobody is reminded of (or penalised for) what their credit covers
                TenantContext.runAs(t.toInfo(), () -> {
                    int used = 0;
                    for (var r : credit.payersToSweep()) {
                        try {
                            var type = tz.co.msingi.cims.finance.domain.Invoice.PayerType.valueOf((String) r.get("payer_type"));
                            if (credit.applyInNewTransaction(type, ((Number) r.get("payer_id")).longValue()).signum() > 0) used++;
                        } catch (RuntimeException e) {
                            log.warn("Credit of {} {} at {} not used: {}", r.get("payer_type"), r.get("payer_id"), t.getCode(), e.getMessage());
                        }
                    }
                    if (used > 0) log.info("Credit used for {} payer(s) of {}", used, t.getCode());
                });
                TenantContext.runAs(t.toInfo(), () -> service.run(InstalmentService.today()));
            } catch (RuntimeException e) {
                log.error("Fee reminders failed for institution {}", t.getCode(), e);
            }
        }
    }
}
