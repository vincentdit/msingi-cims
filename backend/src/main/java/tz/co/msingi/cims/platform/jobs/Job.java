package tz.co.msingi.cims.platform.jobs;

/**
 * b225: the progress of work running in the background, for the progress bar with its percentage: the work reports through
 * {@link #current()} (done of total, and what it is doing), so services report without anything passed along. When the same work
 * runs in a request (not in the background) the reports go nowhere.
 */
public final class Job {

    private static final ThreadLocal<Job> CURRENT = new ThreadLocal<>();
    private static final Job NONE = new Job(null);

    private final JobService.Tracker tracker;
    private long last;

    Job(JobService.Tracker tracker) {
        this.tracker = tracker;
    }

    /** The job of this thread, or one that reports nowhere. */
    public static Job current() {
        Job j = CURRENT.get();
        return j == null ? NONE : j;
    }

    static void set(Job j) {
        CURRENT.set(j);
    }

    static void clear() {
        CURRENT.remove();
    }

    /** At {@code done} of {@code total}, doing {@code detail}. Written at most a few times a second (and always at the start and the end). */
    public void at(int done, int total, String detail) {
        if (tracker == null) return;
        long now = System.currentTimeMillis();
        if (done != 0 && done != total && now - last < 300) return;
        last = now;
        tracker.running(done, total, detail);
    }

    /** A new stage, e.g. "Billing the accepted applicants", taking the bar from {@code from} to {@code to} per cent; the count starts again within it. */
    public void stage(String label, int from, int to) {
        if (tracker == null) return;
        tracker.stage(label, from, to);
        last = 0;
    }
}
