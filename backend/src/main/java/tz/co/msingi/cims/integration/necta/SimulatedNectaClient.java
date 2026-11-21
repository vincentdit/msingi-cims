package tz.co.msingi.cims.integration.necta;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Development NECTA client returning deterministic results derived from the index number,
 * so the same index always gives the same grades. Index numbers ending in "/0000" are "not found".
 *
 * Handy test values (CSEE):  S0101/0001 → strong results (Division I);
 *                            S0101/0002 → weak results (fewer than four passes);
 *                            S0101/0000 → no such candidate.
 *                   teacher exams (GATCE, GATSCEE, DSEE, DTE), b120: E0545/0001 → Distinction 4.6; E0545/0002 → Fail 1.2;
 *                   others Credit or Pass with grades from the index number, the college as the centre.
 * Names and sex are made up from the candidate number without its last digit (one person's results in every examination carry the
 * same names; a number ending 99 is someone else), the school and PREM number from the index number.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.necta", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedNectaClient implements NectaClient {

    private static final String[][] CSEE_SUBJECTS = {
            {"011", "CIVICS"}, {"012", "HISTORY"}, {"013", "GEOGRAPHY"}, {"021", "KISWAHILI"}, {"022", "ENGLISH LANGUAGE"},
            {"031", "PHYSICS"}, {"032", "CHEMISTRY"}, {"033", "BIOLOGY"}, {"041", "BASIC MATHEMATICS"}};
    private static final String[][] ACSEE_SUBJECTS = {
            {"111", "GENERAL STUDIES"}, {"131", "PHYSICS"}, {"132", "CHEMISTRY"}, {"142", "ADVANCED MATHEMATICS"}};
    private static final String[] CSEE_GRADES = {"A", "B", "C", "D", "F"};
    private static final String[] ACSEE_GRADES = {"A", "B", "C", "D", "E", "S", "F"};

    @Override
    public Optional<NectaResult> fetchResults(ExamType exam, String indexNumber, int year) {
        String idx = indexNumber.trim().toUpperCase();
        if (idx.endsWith("/0000")) {
            return Optional.empty();
        }
        // b129, for typing mistakes: a number ending 0083 is only a DTE candidate; one ending 0085 sat only in even years
        if (idx.endsWith("/0083") && exam != ExamType.DTE) return Optional.empty();
        if (idx.endsWith("/0085") && year % 2 != 0) return Optional.empty();
        List<SubjectGrade> subjects = new ArrayList<>();
        if (exam.teacher()) return teacher(exam, idx, year);
        if (idx.endsWith("/0001")) {
            for (String[] s : exam == ExamType.CSEE ? CSEE_SUBJECTS : ACSEE_SUBJECTS) {
                subjects.add(new SubjectGrade(s[0], s[1], s[1].contains("MATHEMATICS") ? "B" : "A"));
            }
            return Optional.of(result(exam, idx, year, "I", 9, subjects));
        }
        if (idx.endsWith("/0002")) {
            String[] grades = {"D", "F", "F", "C", "D", "F", "F", "F", "F"};
            String[][] list = exam == ExamType.CSEE ? CSEE_SUBJECTS : ACSEE_SUBJECTS;
            for (int i = 0; i < list.length; i++) {
                subjects.add(new SubjectGrade(list[i][0], list[i][1], exam == ExamType.CSEE ? grades[i] : "F"));
            }
            return Optional.of(result(exam, idx, year, "0", 33, subjects));
        }
        Random rnd = new Random((idx + year + exam).hashCode());
        String[][] list = exam == ExamType.CSEE ? CSEE_SUBJECTS : ACSEE_SUBJECTS;
        String[] scale = exam == ExamType.CSEE ? CSEE_GRADES : ACSEE_GRADES;
        for (String[] s : list) {
            subjects.add(new SubjectGrade(s[0], s[1], scale[Math.min(scale.length - 1, Math.abs(rnd.nextInt()) % 4 + (rnd.nextBoolean() ? 0 : 1))]));
        }
        String[] divisions = {"I", "II", "III", "IV"};
        return Optional.of(result(exam, idx, year, divisions[Math.abs(rnd.nextInt()) % 4], 7 + Math.abs(rnd.nextInt()) % 25, subjects));
    }

    private static final String[][] TEACHER_SUBJECTS = {
            {"610", "UALIMU"}, {"612", "URAIA"}, {"621", "KISWAHILI"}, {"622", "ENGLISH LANGUAGE"}, {"632", "SAYANSI"}, {"640", "HISABATI"}};
    private static final String[] COLLEGES = {"MTWARA TECHNICAL TEACHERS' COLLEGE", "TABORA TEACHERS' COLLEGE", "MOROGORO TEACHERS' COLLEGE"};

    /** A teacher qualification as NECTA gives it: division Distinction, Credit, Pass or Fail with decimal points, the college as centre. */
    private static Optional<NectaResult> teacher(ExamType exam, String idx, int year) {
        Random rnd = new Random((idx + year + exam).hashCode());
        boolean best = idx.endsWith("/0001"), fail = idx.endsWith("/0002");
        String[] grades = {"A", "B", "C", "D"};
        List<SubjectGrade> subjects = new ArrayList<>();
        for (String[] s : TEACHER_SUBJECTS) {
            subjects.add(new SubjectGrade(s[0], s[1], best ? "A" : fail ? "F" : grades[Math.abs(rnd.nextInt()) % 4]));
        }
        String division = best ? "Distinction" : fail ? "Fail" : rnd.nextBoolean() ? "Credit" : "Pass";
        java.math.BigDecimal points = new java.math.BigDecimal(best ? "4.6" : fail ? "1.2" : division.equals("Credit") ? "3.8" : "2.7");
        NectaResult r = result(exam, idx, year, division, points.intValue(), subjects);
        return Optional.of(new NectaResult(exam, idx, year, r.firstName(), r.middleName(), r.surname(), r.sex(),
                COLLEGES[Math.floorMod(idx.hashCode(), COLLEGES.length)], division, (int) Math.round(points.doubleValue()), subjects, null, points));
    }

    private static final String[] FEMALE = {"Neema", "Asha", "Rehema", "Zawadi", "Halima", "Grace", "Mwanaidi", "Upendo", "Faraja", "Salma"};
    private static final String[] MALE = {"Baraka", "Juma", "Hassan", "Emmanuel", "Daudi", "Omari", "Joseph", "Said", "Frank", "Ally"};
    private static final String[] SURNAMES = {"Mushi", "Mwakyusa", "Kweka", "Massawe", "Lyimo", "Ngowi", "Mrema", "Kimaro", "Swai", "Mollel",
            "Mbwambo", "Temba", "Shirima", "Urassa", "Minja"};
    private static final String[] SCHOOLS = {"AZANIA SECONDARY SCHOOL", "MZUMBE SECONDARY SCHOOL", "KIBAHA SECONDARY SCHOOL",
            "TABORA GIRLS SECONDARY SCHOOL", "ILBORU SECONDARY SCHOOL", "MSALATO GIRLS SECONDARY SCHOOL"};

    /** Names, sex and school derived from the index number, so the same candidate always has the same particulars. */
    private static NectaResult result(ExamType exam, String idx, int year, String division, int points, List<SubjectGrade> subjects) {
        log.debug("[NECTA simulated] {} {} {}", exam, idx, year);
        // the person comes from the candidate number without its last digit (b122), so one person's Form Four sittings, Form Six and
        // teacher results carry the same names: S0101/0001, S0101/0002 and E0545/0004 are one person; a number ending 99 is someone else
        boolean other = idx.endsWith("99");
        int person = Integer.parseInt(idx.substring(idx.length() - 4, idx.length() - 1));
        Random r = new Random(person * 7919L + 17);
        boolean female = r.nextBoolean();
        String[] first = female ? FEMALE : MALE;
        String firstName = other ? "Zuhura" : first[r.nextInt(first.length)];
        String middle = MALE[r.nextInt(MALE.length)];
        String surname = other ? "Kitwana" : SURNAMES[r.nextInt(SURNAMES.length)];
        Random school = new Random(idx.hashCode());
        return new NectaResult(exam, idx, year, firstName, middle, surname, female ? "F" : "M", SCHOOLS[school.nextInt(SCHOOLS.length)], division, points, subjects,
                prem(idx, exam == ExamType.CSEE ? year : year - 2));
    }

    /** A made-up PREM number in NECTA's shape (11 digits, e.g. 20140255164): a year and seven digits, always the same for one candidate. */
    static String prem(String idx, int cseeYear) {
        return String.format("%d%07d", cseeYear - 10, Math.floorMod(idx.toUpperCase().hashCode(), 10_000_000));
    }
}
