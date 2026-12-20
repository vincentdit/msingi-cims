package tz.co.msingi.cims.console.auth;

import java.util.List;

/**
 * b430: what a Msingi platform user may do in the console. The token carries the role's authorities; the endpoints check them
 * through {@link PlatformAccess}. A changed role ends the person's sessions, so it applies at their next sign-in.
 */
public enum PlatformRole {
    ADMINISTRATOR("Administrator", "Everything, including platform users, the audit trail and bank and gateway settings"),
    SUPPORT("Support", "Institutions, college groups, NACTVET catalogue and standards, helpdesk, SMS and e-mail, integration health"),
    FINANCE("Finance", "Billing, invoices, payments, collections and usage; sees the institutions"),
    VIEWER("Viewer", "The overview and the executive dashboard, read only");

    public static final String ADMIN_AUTHORITY = "PLATFORM_ADMIN";
    public static final String SUPPORT_AUTHORITY = "PLATFORM_SUPPORT";
    public static final String FINANCE_AUTHORITY = "PLATFORM_FINANCE";
    public static final String VIEWER_AUTHORITY = "PLATFORM_VIEWER";

    private final String label;
    private final String description;

    PlatformRole(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    /** The role names the token carries (without the ROLE_ prefix). Every platform user is at least a viewer. */
    public List<String> authorities() {
        return switch (this) {
            case ADMINISTRATOR -> List.of(ADMIN_AUTHORITY, SUPPORT_AUTHORITY, FINANCE_AUTHORITY, VIEWER_AUTHORITY);
            case SUPPORT -> List.of(SUPPORT_AUTHORITY, VIEWER_AUTHORITY);
            case FINANCE -> List.of(FINANCE_AUTHORITY, VIEWER_AUTHORITY);
            case VIEWER -> List.of(VIEWER_AUTHORITY);
        };
    }
}
