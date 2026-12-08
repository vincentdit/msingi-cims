package tz.co.msingi.cims.admission.verification;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** SQL shared by the verification results' views and jobs: who is registered, and the particulars NACTVET needs (b104). */
final class NactvetVerifiedSql {

    private NactvetVerifiedSql() {
    }

    /** The joins every query of verification rows {@code v} uses: student, applicant and the particulars given for the row. */
    static final String JOINS = """
             left join students s on s.id = v.student_id
             left join applicants a on a.id = v.applicant_id
             left join nactvet_verified_biodata b on b.verified_id = v.id
             left join lateral (select
               coalesce(b.date_of_birth, s.date_of_birth, a.date_of_birth, v.date_of_birth) as dob,
               coalesce(nullif(b.impairment, ''), nullif(s.disability, ''), nullif(a.disability, ''), nullif(v.disability, ''), 'None') as impairment,
               coalesce(nullif(b.gender, ''), case coalesce(s.sex, a.sex, upper(left(v.sex, 1))) when 'M' then 'Male' when 'F' then 'Female' end) as gender,
               coalesce(nullif(b.email, ''), nullif(s.email, ''), nullif(a.email, '')) as email,
               coalesce(nullif(b.mobile, ''), nullif(s.phone, ''), nullif(a.phone, '')) as mobile,
               coalesce(nullif(b.nationality, ''), nullif(s.nationality, ''), nullif(a.nationality, ''), 'Tanzanian') as nationality,
               coalesce(nullif(b.next_of_kin_name, ''), nullif(s.next_of_kin_name, ''), nullif(a.next_of_kin_name, '')) as nok_name,
               coalesce(nullif(b.next_of_kin_address, ''), nullif(s.next_of_kin_address, ''), nullif(a.next_of_kin_address, ''),
                        nullif(s.postal_address, ''), nullif(a.postal_address, '')) as nok_address,
               coalesce(nullif(b.next_of_kin_email, ''), nullif(s.next_of_kin_email, ''), nullif(a.next_of_kin_email, '')) as nok_email,
               coalesce(nullif(b.next_of_kin_phone, ''), nullif(s.next_of_kin_phone, ''), nullif(a.next_of_kin_phone, '')) as nok_phone,
               coalesce(nullif(b.next_of_kin_relationship, ''), nullif(s.next_of_kin_relation, ''), nullif(a.next_of_kin_relation, '')) as nok_relationship,
               coalesce(nullif(b.next_of_kin_region, ''), nullif(s.next_of_kin_region, ''), nullif(a.next_of_kin_region, ''),
                        nullif(s.region, ''), nullif(a.region, '')) as nok_region,
               coalesce(nullif(s.postal_address, ''), nullif(a.postal_address, ''), nullif(s.region, ''), nullif(a.region, '')) as address,
               coalesce(nullif(s.region, ''), nullif(a.region, '')) as region,
               coalesce(nullif(s.district, ''), nullif(a.district, '')) as district) bio on true
            """;

    /**
     * Registered at NACTVET: NACTVET's enrolment list gave the row a registration number, or the linked student has NACTVET's number
     * or NACTVET registered them.
     */
    static final String REGISTERED = " (v.nactvet_reg_no is not null or v.reg_state = 'REGISTERED'"
            + " or coalesce(s.nactvet_reg_no is not null or s.nactvet_reg_status = 'REGISTERED', false))";

    /** Everything NACTVET needs to register the row (as NOAS checks it). */
    static final String COMPLETE = " (v.verification_id is not null and v.nactvet_programme_id <> '' and bio.dob is not null and bio.gender is not null"
            + " and bio.email is not null and bio.mobile is not null and bio.nok_name is not null and bio.nok_phone is not null"
            + " and bio.nok_relationship is not null and bio.nok_region is not null)";

    /** Approved and eligible, not registered at NACTVET, not waiting for NACTVET's answer to a registration. */
    static final String WAITING = " v.outcome = 'VERIFIED' and not" + REGISTERED + " and v.reg_state in ('NOT_SENT', 'FAILED')";

    /** The particulars columns of {@code bio}, for selects. */
    static final String BIO_COLUMNS = " bio.dob as bio_dob, bio.impairment as bio_impairment, bio.gender as bio_gender, bio.email as bio_email,"
            + " bio.mobile as bio_mobile, bio.nationality as bio_nationality, bio.nok_name as bio_nok_name, bio.nok_address as bio_nok_address,"
            + " bio.nok_email as bio_nok_email, bio.nok_phone as bio_nok_phone, bio.nok_relationship as bio_nok_relationship,"
            + " bio.nok_region as bio_nok_region, bio.address as bio_address, bio.region as bio_region, bio.district as bio_district";

    /** One applicant's particulars for NACTVET. */
    record Particulars(LocalDate dateOfBirth, String impairment, String gender, String email, String mobile, String nationality,
                       String nextOfKinName, String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone, String nextOfKinRelationship,
                       String nextOfKinRegion, String address, String region, String district) {

        static Particulars from(java.sql.ResultSet rs) throws java.sql.SQLException {
            return new Particulars(rs.getObject("bio_dob", LocalDate.class), rs.getString("bio_impairment"), rs.getString("bio_gender"),
                    rs.getString("bio_email"), rs.getString("bio_mobile"), rs.getString("bio_nationality"), rs.getString("bio_nok_name"),
                    rs.getString("bio_nok_address"), rs.getString("bio_nok_email"), rs.getString("bio_nok_phone"), rs.getString("bio_nok_relationship"),
                    rs.getString("bio_nok_region"), rs.getString("bio_address"), rs.getString("bio_region"), rs.getString("bio_district"));
        }

        /** What NACTVET needs and is missing, in the words of the form. */
        List<String> missing(String verificationId, String programmeId) {
            List<String> m = new ArrayList<>();
            if (blank(verificationId)) m.add("SVID");
            if (blank(programmeId)) m.add("NACTVET programme");
            if (dateOfBirth == null) m.add("Date of birth");
            if (blank(gender)) m.add("Sex");
            if (blank(email)) m.add("Email");
            if (blank(mobile)) m.add("Mobile number");
            if (blank(nextOfKinName)) m.add("Next of kin's name");
            if (blank(nextOfKinPhone)) m.add("Next of kin's phone");
            if (blank(nextOfKinRelationship)) m.add("Next of kin's relationship");
            if (blank(nextOfKinRegion)) m.add("Next of kin's region");
            return m;
        }
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
