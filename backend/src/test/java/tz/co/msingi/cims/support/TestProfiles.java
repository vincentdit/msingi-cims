package tz.co.msingi.cims.support;

import java.util.Map;
import java.util.UUID;

/**
 * b335: an applicant's profile needs every detail (only the middle name and the next of kin's email may be left out). The rest of a
 * complete profile, as JSON fields to add after the ones a test sets, with a district, ward and street of the given region.
 */
public final class TestProfiles {

    private TestProfiles() {
    }

    private static final Map<String, String[]> PLACES = Map.of(
            "Dodoma", new String[]{"Dodoma CBD", "Hazina", "Itega"},
            "Arusha", new String[]{"Arusha CBD", "Baraa", "Elkirouwa"},
            "Mwanza", new String[]{"Nyamagana", "Buhongwa", "Bugayamba"});

    /** The fields after {@code "region":...}, starting with a comma; the next of kin lives in Dodoma. */
    public static String rest(String region) {
        String[] p = PLACES.getOrDefault(region, PLACES.get("Dodoma"));
        String mail = UUID.randomUUID().toString().substring(0, 8);
        return ("""
                ,"email":"p%s@example.tz","disability":"None","district":"%s","ward":"%s","street":"%s","postalAddress":"P.O. Box 1",
                 "primarySchool":"Test Primary School","olevelSchool":"TEST SECONDARY SCHOOL","nextOfKinRelation":"Father",
                 "nextOfKinAddress":"P.O. Box 1","nextOfKinRegion":"Dodoma","nextOfKinDistrict":"Dodoma CBD","nextOfKinWard":"Hazina",
                 "nextOfKinStreet":"Itega\"""").formatted(mail, p[0], p[1], p[2]);
    }
}
