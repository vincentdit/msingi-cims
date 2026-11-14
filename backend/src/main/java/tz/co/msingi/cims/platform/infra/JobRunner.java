package tz.co.msingi.cims.platform.infra;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

/** Finds the handler of a job and runs it as the job's college; shared by both job buses. */
@Slf4j
@Component
public class JobRunner {

    private final ObjectProvider<JobHandler> handlers;

    public JobRunner(ObjectProvider<JobHandler> handlers) {
        this.handlers = handlers;
    }

    public void run(String kind, TenantContext.TenantInfo tenant, String payload) {
        JobHandler h = handlers.stream().filter(x -> x.kind().equals(kind)).findFirst().orElse(null);
        if (h == null) {
            log.warn("No handler for background job {}", kind);
            return;
        }
        try {
            TenantContext.runAs(tenant, () -> h.handle(payload));
        } catch (RuntimeException e) {
            log.warn("Background job {} for {} failed: {}", kind, tenant.code(), e.getMessage(), e);
        }
    }
}
