package tz.co.msingi.cims.console.auth;

/**
 * b430: the checks the console's endpoints use. Tokens issued before b430 carry PLATFORM_ADMIN only, so every check also
 * accepts it; an administrator's token carries all four.
 */
public final class PlatformAccess {

    private PlatformAccess() {
    }

    /** Platform users, the audit trail, bank and gateway credentials, payment simulation. */
    public static final String ADMIN = "hasRole('PLATFORM_ADMIN')";
    /** Running and supporting the institutions. */
    public static final String SUPPORT = "hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT')";
    /** Msingi's billing. */
    public static final String FINANCE = "hasAnyRole('PLATFORM_ADMIN','PLATFORM_FINANCE')";
    /** Seeing the institutions, their usage and integration health (support and finance both need it). */
    public static final String STAFF = "hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE')";
    /** Any platform user: the overview, the executive dashboard, their own account. */
    public static final String ANY = "hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER')";
    /** Not a platform user (institution endpoints that a platform token must never use). */
    public static final String NOT_PLATFORM = "!hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER')";
}
