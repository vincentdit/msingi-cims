package tz.co.msingi.cims.integration.nactvet;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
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

    /** Uploads one programme's applicants under one heading. Returns NACTVET's answer, kept with the batch. */
    String upload(Heading heading, List<Candidate> candidates);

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
     * @param paymentReference the payment reference (control number) of the verification fee paid to NACTVET
     */
    record Heading(String intake, String programmeId, String applicationYear, String level, String paymentReference) {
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
                      String nextOfKinRegion, String nextOfKinRelation) {

        public static final Background NONE = new Background(null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    /**
     * One page of NACTVET's verification feedback for an application year and intake, as it comes ({@code verifiedresultsall}): the
     * whole country's rows, which the college keeps its own of. {@code year} is the calendar year the intake starts in (2025);
     * {@code intake} SEPT or MARCH, as NOAS asks.
     */
    default FeedbackPage feedbackPage(String year, String intake, int pageNumber, int pageSize) {
        throw new UnsupportedOperationException("This NACTVET adapter does not read the verification feedback page by page");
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
