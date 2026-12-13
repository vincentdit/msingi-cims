package tz.co.msingi.cims.reference;

import java.util.List;

/** Fixed choices on applicant and student profiles (as in NOAS). */
public final class ProfileOptions {

    private ProfileOptions() {
    }

    /** b335: "None" first: the question is always answered, never left empty. */
    public static final List<String> DISABILITIES = List.of(
            "None", "Visual impairment", "Hearing impairment", "Physical / mobility impairment", "Speech impairment", "Albinism",
            "Deaf-blind", "Autism", "Intellectual impairment", "Multiple impairments", "Other");

    public static final List<String> RELATIONSHIPS = List.of(
            "Father", "Mother", "Guardian", "Spouse", "Brother", "Sister", "Uncle", "Aunt", "Grandfather", "Grandmother",
            "Son", "Daughter", "Relative", "Other");
}
