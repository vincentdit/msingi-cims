package tz.co.msingi.cims.integration.nactvet;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * NACTVET's examinations service for NTA programmes (NACTE "API - Examination NTA", 2022), b129: semester results are uploaded by
 * POST as a heading (programme, level, semester, year, intake, attendance, who uploads) and the students with each module's
 * coursework (CA) and examination (SE) marks. NACTVET answers at once. The candidates list says who NACTVET expects to have sat.
 */
public interface NactvetExamsClient {

    /** Which upload: the semester results, then supplementary, repeat, incomplete and absent (special) examinations. */
    enum Upload {
        SEMESTER("examsnta", true, "Semester results"),
        SUPPLEMENTARY("addsupp", false, "Supplementary examinations"),
        REPEAT("addrepeat", true, "Repeated modules"),
        INCOMPLETE("addincomplete", false, "Incomplete (examination after coursework)"),
        ABSENT("addabsent", true, "Absent at the first sitting (special examinations)");

        public final String path;
        public final boolean withCa;
        public final String label;

        Upload(String path, boolean withCa, String label) {
            this.path = path;
            this.withCa = withCa;
            this.label = label;
        }
    }

    /**
     * @param programmeId NACTVET's programme ID
     * @param level 4, 5, 6 … (the NTA level without "NTA")
     * @param semester ONE or TWO
     * @param academicYear the year the academic year ends (2020/2021 is 2021)
     * @param intake SEPT or MARCH
     * @param attendance the share of classes attended, 0.75 for 75%
     * @param uploadUser the name of the person uploading
     * @param key b177: the institution's own NACTVET key (its upload key); null for the key the server is configured with
     */
    record Heading(String programmeId, String level, String semester, int academicYear, String intake, String attendance, String uploadUser,
                   String key) {
        public Heading(String programmeId, String level, String semester, int academicYear, String intake, String attendance, String uploadUser) {
            this(programmeId, level, semester, academicYear, intake, attendance, uploadUser, null);
        }

        @Override
        public String toString() {   // never the key
            return "Heading[" + programmeId + " NTA" + level + " " + semester + " " + academicYear + " " + intake + "]";
        }
    }

    /** One module's marks, each out of its weight (CA out of 40, SE out of 60, say); CA is left out of SE-only uploads. */
    record Mark(String moduleCode, BigDecimal ca, BigDecimal se) {
    }

    record Student(String regNumber, List<Mark> results) {
    }

    /** NACTVET's answer: accepted or not, its code and message. */
    record Answer(boolean accepted, int code, String message) {
    }

    Answer upload(Upload kind, Heading heading, List<Student> students);

    /** The registration numbers NACTVET lists as candidates of the class, or empty when NACTVET could not say. */
    Optional<Set<String>> candidates(String programmeId, int academicYear, String semester, String level, String intake);

    /** b177: the candidates asked with the institution's own key (null: the server's). */
    default Optional<Set<String>> candidates(String programmeId, int academicYear, String semester, String level, String intake, String key) {
        return candidates(programmeId, academicYear, semester, level, intake);
    }
}
