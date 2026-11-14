package tz.co.msingi.cims.platform.infra;

import tz.co.msingi.cims.platform.tenancy.TenantContext;

/**
 * Background work handed to whichever backend instance is free (b104): on Kafka when {@code cims.kafka.enabled=true}, else on
 * this server's own workers. A job names its kind and the college it is for; the {@link JobHandler} of that kind runs it as the
 * college. Jobs keep their own state in the database, so a job delivered twice or after a restart finds what is left to do.
 */
public interface JobBus {

    void publish(String kind, TenantContext.TenantInfo tenant, String payload);

    /** KAFKA or LOCAL. */
    String mode();
}
