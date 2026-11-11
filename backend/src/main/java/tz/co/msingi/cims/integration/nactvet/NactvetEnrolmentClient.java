package tz.co.msingi.cims.integration.nactvet;

import java.time.LocalDate;
import java.util.List;

/**
 * Students enrolled at NACTVET for an academic year and intake, page by page ({@code api-out-service/enrolledall}, as NOAS pulls them):
 * each with NACTVET's registration number, so CIMS can find the numbers of its own students.
 */
public interface NactvetEnrolmentClient {

    /** One enrolled student as NACTVET lists them; fields NACTVET leaves out are empty. */
    record Enrolled(String registrationNumber, String indexNumber, String firstName, String middleName, String surname, String sex,
                    LocalDate dateOfBirth, String programmeId, String programmeName, String level, String institutionId, String status) {
    }

    record Page(int pageNumber, int totalPages, long totalRecords, List<Enrolled> students, String message) {
    }

    /**
     * @param academicYear for example 2025/2026
     * @param intake SEPT or MARCH
     * @param pageNumber from 1
     * @param institutionId NACTVET's id of the institution, asking for its students only (empty: NACTVET's whole list)
     * @param institutionCode NACTVET's code of the institution, sent with the id
     */
    Page enrolled(String academicYear, String intake, int pageNumber, int pageSize, String institutionId, String institutionCode);
}
