package tz.co.msingi.cims.integration.nactvet;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Port to NACTVET admission verification (BP-04, FR-ADM-12, FR-INT-02), shaped as NOAS uses NACTVET's API.
 * <ul>
 *   <li>The institution <b>uploads</b> its selected applicants one programme at a time: a heading (intake, NACTVET programme id,
 *       application year, NTA level, the payment reference of the verification fee) and each applicant's particulars.</li>
 *   <li>NACTVET verifies them and publishes <b>verification feedback</b> per application year and intake, which the institution
 *       pulls and matches to the applicants still awaiting an outcome.</li>
 *   <li>Applicants admitted by more than one institution confirm one of them with a code NACTVET sends them by SMS.</li>
 * </ul>
 */
public interface NactvetGateway {

    /**
     * b163: what is left of the verification fee paid under a payment reference, as NACTVET's
     * {@code api/payment/{reference}/{key}} answers: what was paid, what was used, the balance, and NACTVET's other fields as they come.
     *
     * @param uploadKey the institution's own NACTVET upload key; null: the shared key
     */
    PaymentBalance paymentBalance(String reference, String uploadKey);

    /**
     * NACTVET's answer about a payment reference. {@code found} false when NACTVET does not know it (its message says why). The amounts
     * are read from NACTVET's fields by their names; {@code details} keeps every plain field it gave, for the office to read.
     */
    record PaymentBalance(String reference, boolean found, String message, java.math.BigDecimal paid, java.math.BigDecimal used,
                          java.math.BigDecimal balance, Integer applicants, java.util.Map<String, String> details) {
    }

    /** Uploads one programme's applicants under one heading. Returns NACTVET's answer, kept with the batch. */
    String upload(Heading heading, List<Candidate> candidates);

    /**
     * b267: sends corrected particulars of applicants NACTVET did not verify or found not eligible (api-out-service/error-correction),
     * in the upload's form. Returns NACTVET's answer.
     */
    String correct(Heading heading, List<Candidate> candidates);

    /**
     * Outcomes NACTVET has published so far for an application year and intake, for the candidates still awaiting one.
     * Candidates NACTVET has not decided yet are omitted, so the admissions office fetches again later. NACTVET's feedback
     * covers every institution: as NOAS does, only rows whose institution_id is one of the college's own NACTVET ids are read
     * (all rows when none is known).
     */
    List<Outcome> fetchOutcomes(String applicationYear, String intake, Collection<Candidate> submitted, java.util.Set<String> institutionIds);

    /** As above, without checking which institution a feedback row belongs to. */
    default List<Outcome> fetchOutcomes(String applicationYear, String intake, Collection<Candidate> submitted) {
        return fetchOutcomes(applicationYear, intake, submitted, java.util.Set.of());
    }

    /**
     * Confirms with NACTVET that a multiple-admission applicant chooses this institution,
     * using the confirmation code NACTVET sent them. Returns false if the code is wrong.
     */
    boolean confirmAdmission(String institutionCode, String indexNumber, String confirmationCode);

    /** The confirmation code, only in simulated mode, so it can be shown on screen during development. */
    default Optional<String> developmentConfirmationCode(String indexNumber) {
        return Optional.empty();
    }

    /**
     * The heading of an upload: one programme in one intake.
     *
     * @param intake           SEPTEMBER or MARCH
     * @param programmeId      NACTVET's programme id in full (programmes.nactvet_programme_id, as NOAS sends its external id)
     * @param applicationYear  the calendar year the intake starts, e.g. 2026
     * @param level            NTA level digits, e.g. 6
     * @param paymentReference the payment reference of the verification fee paid to NACTVET
     * @param institutionId    (b138) the college's institution id at NACTVET, when it has exactly one (b145: no longer sent)
     * @param uploadKey        (b145) the institution's own NACTVET upload key, sent as {@code authorization}; null: the shared key
     */
    record Heading(String intake, String programmeId, String applicationYear, String level, String paymentReference, String institutionId,
                   String uploadKey) {

        public Heading(String intake, String programmeId, String applicationYear, String level, String paymentReference) {
            this(intake, programmeId, applicationYear, level, paymentReference, null, null);
        }

        public Heading(String intake, String programmeId, String applicationYear, String level, String paymentReference, String institutionId) {
            this(intake, programmeId, applicationYear, level, paymentReference, institutionId, null);
        }

        /** Never the key in a log line. */
        @Override
        public String toString() {
            return "Heading[" + intake + ", " + programmeId + ", " + applicationYear + ", level " + level + ", "
                    + (uploadKey == null || uploadKey.isBlank() ? "shared key" : "institution's key") + "]";
        }
    }

    /** (b138) One sitting or award: its index or registration number and its year. */
    record Sitting(String indexNumber, Integer year) {
    }

    /** One selected applicant: what CIMS needs to match the outcome, and NACTVET's particulars. */
    record Candidate(String applicationRef, String indexNumber, Integer examYear, String firstName, String middleName,
                     String surname, String sex, LocalDate dateOfBirth, String nationality, String phone,
                     String programmeCode, String programmeName, int awardLevel, String remarks, Background background) {
    }

    /** The rest of NACTVET's particulars: impairment, A-level and NTA 4/5 awards, contacts and next of kin. */
    record Background(String disability, String formSixIndex, Integer formSixYear, String nta4Reg, Integer nta4Year,
                      String nta5Reg, Integer nta5Year, String email, String address, String region, String district,
                      String nextOfKinName, String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone,
                      String nextOfKinRegion, String nextOfKinRelation,
                      List<Sitting> otherFormFour, List<Sitting> otherFormSix, Map<String, Sitting> teaching) {

        public static final Background NONE = new Background(null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);

        /** (b138) The other CSEE and ACSEE sittings and the teaching qualifications (DSEE, GATCE, DPPEE, SDPEESM, GATSCCE) by NACTVET's name. */
        public Background {
            otherFormFour = otherFormFour == null ? List.of() : List.copyOf(otherFormFour);
            otherFormSix = otherFormSix == null ? List.of() : List.copyOf(otherFormSix);
            teaching = teaching == null ? Map.of() : Map.copyOf(teaching);
        }

        public Background(String disability, String formSixIndex, Integer formSixYear, String nta4Reg, Integer nta4Year,
                          String nta5Reg, Integer nta5Year, String email, String address, String region, String district,
                          String nextOfKinName, String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone,
                          String nextOfKinRegion, String nextOfKinRelation) {
            this(disability, formSixIndex, formSixYear, nta4Reg, nta4Year, nta5Reg, nta5Year, email, address, region, district,
                    nextOfKinName, nextOfKinAddress, nextOfKinEmail, nextOfKinPhone, nextOfKinRegion, nextOfKinRelation, null, null, null);
        }
    }

    /**
     * One page of NACTVET's verification feedback for an application year and intake, as it comes ({@code verifiedresultsall}): the
     * whole country's rows, which the college keeps its own of. {@code year} is the calendar year the intake starts in (2025);
     * {@code intake} SEPT or MARCH, as NOAS asks.
     */
    default FeedbackPage feedbackPage(String year, String intake, int pageNumber, int pageSize) {
        throw new UnsupportedOperationException("This NACTVET adapter does not read the verification feedback page by page");
    }

    /**
     * b137: the same page asked for one institution's applicants ({@code institution_id} in the request); {@code null} asks for the
     * whole country's pages.
     */
    default FeedbackPage feedbackPage(String year, String intake, int pageNumber, int pageSize, String institutionId) {
        return feedbackPage(year, intake, pageNumber, pageSize);
    }

    /** One applicant's row in NACTVET's verification feedback; fields NACTVET leaves out are null. */
    record FeedbackRow(String userId, String verificationId, String firstName, String middleName, String surname, String sex,
                       LocalDate dateOfBirth, String disability, String programmeId, String institutionId, String status, String eligibility,
                       String multipleSelection, String academicYear, String intake, String remarks) {
    }

    record FeedbackPage(int pageNumber, int totalPages, long totalRecords, List<FeedbackRow> rows) {
    }

    /**
     * NACTVET's verification status and eligibility, as NOAS reads them but stricter: "approved" with eligibility "Eligible" is
     * verified; "not approved", "rejected" or "Not Eligible" is not verified; "queried", "returned" or "incomplete" goes back to
     * the institution; anything else (pending, processing, blank) is not decided yet (null).
     */
    static Result classify(String status, String eligibility) {
        String s = status == null ? "" : status.trim().toLowerCase(java.util.Locale.ROOT);
        String e = eligibility == null ? "" : eligibility.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.contains("not ") || s.startsWith("not") || s.contains("reject") || s.contains("disapprov") || s.contains("unverif")
                || s.contains("denied") || s.contains("fail")) return Result.REJECTED;
        if (s.contains("quer") || s.contains("return") || s.contains("incomplete") || s.contains("correct")) return Result.QUERIED;
        if (s.contains("approved") || s.contains("verified")) {
            return e.startsWith("not") || e.contains("ineligible") ? Result.REJECTED : Result.VERIFIED;
        }
        return null;
    }

    enum Result { VERIFIED, QUERIED, REJECTED }

    record Outcome(String applicationRef, Result result, String reason, String verificationNo, boolean multipleAdmission) {
    }
}
