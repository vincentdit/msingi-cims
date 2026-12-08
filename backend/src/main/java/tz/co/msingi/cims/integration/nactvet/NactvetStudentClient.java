package tz.co.msingi.cims.integration.nactvet;

import java.util.List;

/**
 * NACTVET's student services as NOAS uses them: registering verified students ({@code api/registerstudent}), their particulars
 * ({@code api/updatebiodata}), a change of enrolment status ({@code api-out-service/changestatus}), the move to the next NTA level
 * ({@code api-out-service/nextlevel}) and a student's GPA for an academic year ({@code api-out-service/resultdetails}).
 */
public interface NactvetStudentClient {

    /** One verified student to register: NACTVET's verification id, the programme's NACTVET id, intake (SEPTEMBER/MARCH) and year. */
    record Registration(String verificationId, String programmeId, String intake, String year) {
    }

    /** One student's particulars for updatebiodata, sent per programme, application year and intake. */
    record Particulars(String verificationId, String dateOfBirth, String impairment, String gender, String email, String mobile, String nationality,
                       String nextOfKinName, String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone, String nextOfKinRelationship,
                       String nextOfKinRegion, String address, String region, String district) {
        /** Without the student's own address, region and district (b255: NACTVET takes them; empty when CIMS has none). */
        public Particulars(String verificationId, String dateOfBirth, String impairment, String gender, String email, String mobile, String nationality,
                           String nextOfKinName, String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone, String nextOfKinRelationship,
                           String nextOfKinRegion) {
            this(verificationId, dateOfBirth, impairment, gender, email, mobile, nationality, nextOfKinName, nextOfKinAddress, nextOfKinEmail, nextOfKinPhone,
                    nextOfKinRelationship, nextOfKinRegion, null, null, null);
        }
    }

    /** uploadUser (b255): the college's user account at NACTVET, which updatebiodata takes in its heading. */
    record BiodataBatch(String programmeId, String applicationYear, String intake, List<Particulars> students, String uploadUser) {
        public BiodataBatch(String programmeId, String applicationYear, String intake, List<Particulars> students) {
            this(programmeId, applicationYear, intake, students, null);
        }
    }

    /** NACTVET's answer: its code (200 when it took the request) and message. */
    record Answer(int code, String message) {
        public boolean ok() {
            return code >= 200 && code <= 202;
        }
    }

    /** A student's results summary at NACTVET for an academic year; empty strings where NACTVET has nothing yet. */
    record Gpa(String registrationNumber, String level, String semesterOneGpa, String semesterOneClass, String semesterTwoGpa, String semesterTwoClass,
               String overallGpa, String overallClass, String studentStatus, boolean found, String message) {
    }

    /** NACTVET's enrolment statuses (changestatus). */
    int PENDING = 0, CONFIRMED = 1, GRADUATED = 2, DISCONTINUED = 3, TERMINATED = 4, ABSCONDED = 5, POSTPONED = 6, DECEASED = 7, SUSPENDED = 8,
            REREGISTER = 9;

    static String statusName(int code) {
        return switch (code) {
            case 0 -> "Pending";
            case 1 -> "Confirmed";
            case 2 -> "Graduated";
            case 3 -> "Discontinued";
            case 4 -> "Terminated";
            case 5 -> "Absconded";
            case 6 -> "Postponed";
            case 7 -> "Deceased";
            case 8 -> "Suspended";
            case 9 -> "Reregister";
            default -> "Status " + code;
        };
    }

    Answer register(String userAccount, List<Registration> students);

    Answer updateBiodata(List<BiodataBatch> batches);

    /**
     * b250: the layouts tried for updatebiodata. ARRAY_* send [ {heading, students} ], OBJECT_* send {heading, students}; *_WRAPPED put each
     * student's fields under "particulars", *_FLAT give them directly. Every one of them sends gender as F/M, nationality as "Tanzanian"
     * for Tanzania and empty text instead of nothing. {@code null}: the first layout (b239), values as recorded.
     */
    enum BiodataFormat { ARRAY_WRAPPED, ARRAY_FLAT, OBJECT_WRAPPED, OBJECT_FLAT }

    /** As {@link #updateBiodata(List)} in a given layout (null: the original one). */
    default Answer updateBiodata(List<BiodataBatch> batches, BiodataFormat format) {
        return updateBiodata(batches);
    }

    Answer changeStatus(String registrationNumber, int status, String userAccount);

    Answer nextLevel(String registrationNumber, String userAccount);

    /**
     * b264: with the college's NACTVET institution id. The server's key is shared (as NOAS's), so NACTVET learns which college asks
     * from institution_id, as in its enrolment and verification lists; without it NACTVET answered 604 "Currently enrolled in another
     * institution" for a student it lists at the college.
     */
    default Answer changeStatus(String registrationNumber, int status, String userAccount, String institutionId) {
        return changeStatus(registrationNumber, status, userAccount);
    }

    default Answer nextLevel(String registrationNumber, String userAccount, String institutionId) {
        return nextLevel(registrationNumber, userAccount);
    }

    Gpa resultDetails(String registrationNumber, String academicYear);
}
