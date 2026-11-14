package tz.co.msingi.cims.platform.infra;

/** Runs one kind of background job; called as the job's college (TenantContext set). */
public interface JobHandler {

    String kind();

    void handle(String payload);
}
