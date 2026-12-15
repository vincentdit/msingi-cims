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

    /**
     * b380: a call to another system whose length is not known (NACTVET answering, say): the stage {@code label} takes the bar from
     * {@code from} towards {@code to} per cent while it waits, quickly at first and slower as it nears {@code to} (about two thirds
     * of the way after {@code expectedSeconds}), with the seconds waited so far, so the percentage keeps moving and never claims more
     * than it knows. The answer is returned as the call gives it.
     */
    public <T> T waiting(String label, int from, int to, int expectedSeconds, java.util.function.Supplier<T> call) {
        if (tracker == null) return call.get();
        tracker.stage(label, from, to);
        last = 0;
        long started = System.currentTimeMillis();
        int lo = tracker.percent;
        int hi = Math.max(lo, Math.min(99, to) - 1);
        var ticker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "cims-job-wait");
            t.setDaemon(true);
            return t;
        });
        ticker.scheduleAtFixedRate(() -> {
            double secs = (System.currentTimeMillis() - started) / 1000.0;
            int pct = lo + (int) Math.floor((hi - lo) * (1 - Math.exp(-secs / Math.max(1, expectedSeconds))));
            tracker.write("RUNNING", Math.max(tracker.percent, pct), label, 0, 0, "Waiting " + Math.round(secs) + " s", null, null);
        }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);
        try {
            return call.get();
        } finally {
            ticker.shutdownNow();
            try {
                ticker.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS);   // no late "waiting" over the next stage
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
