package tz.co.msingi.cims.platform.security;

/** System roles (Document 03, section 3.1). Data scope is held on the role assignment. */
public enum Role {
    PLATFORM_ADMIN,
    INSTITUTION_ADMIN,
    /** b147: the head of the institution (Principal, Rector, Director): sees all that Management sees, sets targets, answers suggestions. */
    PRINCIPAL,
    /** b156: the owner or director of a group of colleges: sees every college of the group side by side, and all that Management sees. */
    GROUP_EXECUTIVE,
    MANAGEMENT_VIEWER,
    DEPUTY_PRINCIPAL_ACADEMIC,
    ADMISSIONS_OFFICER,
    REGISTRAR,
    HEAD_OF_DEPARTMENT,
    PROGRAMME_COORDINATOR,
    LECTURER,
    ASSESSOR,
    EXAMINATIONS_OFFICER,
    BURSAR,
    ACCOUNTANT,
    HOSTEL_WARDEN,
    IPT_COORDINATOR,
    CLEARANCE_OFFICER,
    SPONSOR_OFFICER,
    AUDITOR,
    LIBRARIAN,
    HR_OFFICER,
    STORES_OFFICER,
    DEAN_OF_STUDENTS,
    QUALITY_ASSURANCE_OFFICER,
    PROCUREMENT_OFFICER,
    APPLICANT,
    STUDENT;

    /** The roles a person acts with: their own, and (b147) Management's sight for the Principal. Sorted, each once. */
    public static java.util.List<String> withImplied(java.util.Collection<String> roles) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>(roles);
        if (out.contains(PRINCIPAL.name()) || out.contains(GROUP_EXECUTIVE.name())) out.add(MANAGEMENT_VIEWER.name());
        return java.util.List.copyOf(out);
    }

    public String authority() {
        return "ROLE_" + name();
    }
}
