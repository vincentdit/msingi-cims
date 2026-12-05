package tz.co.msingi.cims.integration.nactvet;

/** Opens the live curriculum client's answer reader to tests in other packages. */
public final class LiveNactvetCurriculumClientTestAccess {
    private LiveNactvetCurriculumClientTestAccess() {
    }

    public static String said(String body) {
        return LiveNactvetCurriculumClient.said(body);
    }
}
