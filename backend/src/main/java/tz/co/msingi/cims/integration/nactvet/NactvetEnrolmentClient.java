package tz.co.msingi.cims.integration.nactvet;

import java.time.LocalDate;
import java.util.List;

/**
 * An institution's students enrolled at NACTVET for an academic year and intake, page by page
 * ({@code api-out-service/enrollement-by-institution}): each with NACTVET's registration number, names, date of birth and programme,
 * so CIMS can find the numbers of its own students. NACTVET gives no Form Four index number here.
 */
public interface NactvetEnrolmentClient {

    /** One enrolled student as NACTVET lists them; fields NACTVET leaves out are empty. */
    /** b286: {@code academicYear} is the year NACTVET registered the student under (e.g. 2026/2027), when its list gives it. */
    record Enrolled(String registrationNumber, String indexNumber, String firstName, String middleName, String surname, String sex,
                    LocalDate dateOfBirth, String programmeId, String programmeName, String level, String institutionId, String status,
                    String academicYear) {
        public Enrolled(String registrationNumber, String indexNumber, String firstName, String middleName, String surname, String sex,
                        LocalDate dateOfBirth, String programmeId, String programmeName, String level, String institutionId, String status) {
            this(registrationNumber, indexNumber, firstName, middleName, surname, sex, dateOfBirth, programmeId, programmeName, level,
                    institutionId, status, null);
        }
    }

    record Page(int pageNumber, int totalPages, long totalRecords, List<Enrolled> students, String message) {
    }

    /**
     * @param academicYear for example 2025/2026
     * @param intake SEPT or MARCH
     * @param pageNumber from 1
     * @param institutionId NACTVET's id of the institution (40 characters, as in NACTVET's catalogue)
     */
    Page enrolled(String institutionId, String academicYear, String intake, int pageNumber, int pageSize);
}
