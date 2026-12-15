package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.AdmissionWindowRepository;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * b314: the requirements of the NACTVET programmes in open and coming admission windows are read again from NACTVET's published text
 * when CIMS starts (so a better reading reaches every college at the next update) and each night, after NACTVET's catalogue is read
 * afresh (b390); Admission window > Check NACTVET for updates does the same at once.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NactvetRulesRefreshJob {

    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final TenantWork work;
    private final AdmissionWindowRepository windows;
    private final AdmissionWindowService service;
    private final tz.co.msingi.cims.console.nactvet.CatalogueService catalogue;

    @Value("${cims.nactvet.rules-refresh:true}")
    private boolean enabled;

    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        if (enabled) jobLock.runOnce("nactvet-rules-refresh", Duration.ofMinutes(30), Duration.ofMinutes(1), this::runNow);
    }

    /** b390: each night NACTVET's programme catalogue is read afresh first, so a change NACTVET makes reaches the windows by morning. */
    @Scheduled(cron = "${cims.nactvet.rules-refresh-cron:0 40 2 * * *}", zone = "Africa/Dar_es_Salaam")
    public void nightly() {
        if (!enabled) return;
        jobLock.runOnce("nactvet-rules-refresh", Duration.ofMinutes(30), Duration.ofMinutes(1), () -> {
            try {
                catalogue.freshen(Duration.ofHours(6), "CIMS (nightly)");
            } catch (RuntimeException e) {
                log.warn("NACTVET's catalogue was not read tonight: {}", e.getMessage());
            }
            runNow();
        });
    }

    public int runNow() {
        int changed = 0;
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                changed += work.call(t, () -> {
                    OffsetDateTime now = OffsetDateTime.now();
                    List<AdmissionWindow> ws = new ArrayList<>(windows.findOpen(now));
                    ws.addAll(windows.findUpcoming(now));
                    int n = 0;
                    for (AdmissionWindow w : ws) n += service.refreshNactvetRules(w.getId(), true);
                    return n;
                });
            } catch (RuntimeException e) {
                log.error("Re-reading NACTVET requirements failed for institution {}", t.getCode(), e);
            }
        }
        if (changed > 0) log.info("NACTVET requirements re-read: {} programme(s) updated", changed);
        return changed;
    }
}
