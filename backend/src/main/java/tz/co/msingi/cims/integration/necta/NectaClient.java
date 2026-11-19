package tz.co.msingi.cims.integration.necta;

import java.util.List;
import java.util.Optional;

/**
 * Port to NECTA results (CSEE / ACSEE) by index number and year. The candidate's names and sex
 * come with the results and are what applicants register under (BR-04).
 */
public interface NectaClient {

    /**
     * The candidate's particulars and results, or empty when NECTA has no candidate with that index number
     * in that year. Throws {@link NectaUnavailableException} when NECTA cannot be reached.
     */
    Optional<NectaResult> fetchResults(ExamType exam, String indexNumber, int year);

    /**
     * NECTA's examinations and their numeric ids (NECTA API document, 4.6.3), all read through the same results call (b120): Form Four
     * and Form Six, and the teacher qualifications - Grade IIIA (GATCE), the Grade A special course (GATSCEE), and the diplomas in
     * secondary education (DSEE) and in teacher education (DTE). Teacher candidates have index numbers of their college, E0545-0045.
     */
    enum ExamType {
        CSEE(1, "Form Four (CSEE)", 0), ACSEE(2, "Form Six (ACSEE)", 0),
        GATCE(10, "Grade IIIA teacher certificate (GATCE)", 4), GATSCEE(12, "Grade A teacher certificate, special course (GATSCEE)", 4),
        DSEE(14, "Diploma in Secondary Education (DSEE)", 6), DTE(17, "Diploma in Teacher Education (DTE)", 6);

        private final int nectaId;
        private final String label;
        private final int ntaEquivalent;

        ExamType(int nectaId, String label, int ntaEquivalent) {
            this.nectaId = nectaId;
            this.label = label;
            this.ntaEquivalent = ntaEquivalent;
        }

        public int nectaId() {
            return nectaId;
        }

        public String label() {
            return label;
        }

        /** A teacher qualification (certificate or diploma), not secondary school. */
        public boolean teacher() {
            return ntaEquivalent > 0;
        }

        /** For entry: the NTA level a teacher qualification stands for (a certificate as NTA 4, a diploma as NTA 6); 0 otherwise. */
        public int ntaEquivalent() {
            return ntaEquivalent;
        }

        public static java.util.List<ExamType> teacherExams() {
            return java.util.Arrays.stream(values()).filter(ExamType::teacher).toList();
        }
    }

    /** One look-up, for {@link #prefetch}. */
    record Ask(ExamType exam, String indexNumber, int year) {
    }

    /**
     * Asks NECTA for many candidates at once, several at a time (b120), so that the look-ups that follow one by one find the answers
     * ready. Nothing is returned and nothing fails: a candidate NECTA does not have, or a look-up that fails, is simply asked again.
     */
    default void prefetch(java.util.Collection<Ask> asks) {
    }

    /**
     * @param premNumber the candidate's PREM number: the unique number NECTA gives a pupil at primary school (the PSLE
     *                   registration) and keeps on later results; null when NECTA does not send it
     * @param exactPoints the points as NECTA gives them: a teacher qualification has a decimal (3.8 with division Credit), which
     *                    {@code points} rounds
     */
    record NectaResult(ExamType exam, String indexNumber, int year, String firstName, String middleName, String surname,
                       String sex, String centreName, String division, Integer points, List<SubjectGrade> subjects, String premNumber,
                       java.math.BigDecimal exactPoints) {

        public NectaResult(ExamType exam, String indexNumber, int year, String firstName, String middleName, String surname,
                           String sex, String centreName, String division, Integer points, List<SubjectGrade> subjects) {
            this(exam, indexNumber, year, firstName, middleName, surname, sex, centreName, division, points, subjects, null, null);
        }

        public NectaResult(ExamType exam, String indexNumber, int year, String firstName, String middleName, String surname,
                           String sex, String centreName, String division, Integer points, List<SubjectGrade> subjects, String premNumber) {
            this(exam, indexNumber, year, firstName, middleName, surname, sex, centreName, division, points, subjects, premNumber, null);
        }

        public String candidateName() {
            return String.join(" ", java.util.stream.Stream.of(firstName, middleName, surname)
                    .filter(s -> s != null && !s.isBlank()).toList());
        }
    }

    record SubjectGrade(String code, String name, String grade) {
    }
}
