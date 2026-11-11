package tz.co.msingi.cims.integration.nactvet;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * A student's module marks as NACTVET holds them for one programme, academic year, NTA level, semester and intake:
 * coursework from {@code api-out-service/ca-components} and the semester examination from {@code api-out-service/se-results}.
 */
public interface NactvetMarksClient {

    /**
     * One module's marks. From ca-components: {@code ca} (out of the module's CA weight, e.g. 26.5 of 40), the items that make it up
     * (WRI, AssgmI, PR, FR …; zero items left out) and coursework attendance (CWA, per cent). From se-results: {@code se} (out of the
     * SE weight, e.g. 37.8 of 60) and the written and practical papers in per cent (empty when the module has no such paper).
     */
    record Row(String moduleCode, String moduleName, BigDecimal ca, Map<String, BigDecimal> caItems, BigDecimal attendance, BigDecimal written,
               BigDecimal practical, BigDecimal se, String status) {
    }

    /** NACTVET's answer for one student: no rows when it has nothing for them. */
    record Answer(String registrationNumber, String examNumber, List<Row> rows, String message) {
    }

    /**
     * @param programmeId NACTVET's programme id (40 characters)
     * @param academicYear for example 2023/2024
     * @param registrationNumber the student's registration number
     * @param level NTA4 … NTA8
     * @param semester ONE or TWO
     * @param intake SEPT or MARCH
     */
    Answer caComponents(String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake);

    Answer seResults(String programmeId, String academicYear, String registrationNumber, String level, String semester, String intake);
}
