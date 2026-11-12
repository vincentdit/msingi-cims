package tz.co.msingi.cims.integration.tamisemi;

import java.util.List;

/**
 * Port to the students TAMISEMI selected (ORM-TAMISEMI), as NACTVET passes them on (FR-INT-08) and NOAS reads them: NACTVET's
 * {@code api-tamisemi-service/received} answers, page by page, every selected student in the country for a year, each with the
 * institution and programme (NACTVET ids) they were selected to. CIMS keeps the college's own.
 */
public interface TamisemiClient {

    /** One selected student as NACTVET gives them; username is the Form Four index number (e.g. S0101/0023/2024). */
    record Selected(String username, String fullName, Integer applicationYear, String programmeName, String programmeId, String institutionName,
                    String institutionId, String sex, String dateOfBirth, String phone, String email, String address, String district, String region,
                    String nextOfKinName, String nextOfKinPhone, String relationship) {
    }

    /** One page of the national list; message is NACTVET's when it answered without students (e.g. "No records found"). */
    record Page(int pageNumber, int totalPages, long totalRecords, List<Selected> students, String message) {
    }

    Page received(int year, int pageNumber, int pageSize);
}
