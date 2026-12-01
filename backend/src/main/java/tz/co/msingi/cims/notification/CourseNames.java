package tz.co.msingi.cims.notification;

import java.util.regex.Pattern;

/**
 * b142: a programme's course name for an SMS, without the award in front of it: "Technician Certificate In Educational Management
 * and Administration" is "Educational Management and Administration". An SMS is 160 characters, and the award's words take a
 * third of them. A name that does not start with an award (or would be left empty) is kept as it is.
 */
public final class CourseNames {

    private CourseNames() {
    }

    private static final Pattern AWARD = Pattern.compile("""
            (?i)^\\s*(?:
              (?:basic\\s+)?technician\\s+certificate
            | (?:ordinary\\s+|higher\\s+|advanced\\s+|postgraduate\\s+)?diploma
            | (?:national\\s+vocational\\s+award|nva)(?:\\s*\\(?\\s*level\\s*[1-3i]+\\s*\\)?)?
            | bachelor(?:'?s)?(?:\\s+degree)?
            | (?:basic\\s+|national\\s+)?certificate
            | nta\\s*(?:level\\s*)?[4-8](?:\\s+(?:basic\\s+)?(?:technician\\s+)?(?:ordinary\\s+)?(?:certificate|diploma))?
            )
            (?:\\s*\\(?\\s*(?:nta\\s*)?level\\s*[1-8]\\s*\\)?)?
            \\s*(?:in|of|on)\\s+
            """, Pattern.COMMENTS);

    public static String course(String programme) {
        if (programme == null) return "";
        String name = programme.trim();
        String rest = AWARD.matcher(name).replaceFirst("").trim();
        return rest.isEmpty() ? name : rest;
    }
}
