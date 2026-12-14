package tz.co.msingi.cims.admission.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.letter.JoiningInstructions;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.ApplicationChoice;
import tz.co.msingi.cims.admission.domain.WindowProgramme;
import tz.co.msingi.cims.admission.eligibility.EligibilityResult;
import tz.co.msingi.cims.admission.eligibility.EntryRules;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class AdmissionDtos {

    private AdmissionDtos() {
    }

    /** At least 10 characters (NFR-SEC-01) with an upper-case letter, a lower-case letter, a digit and a special character. */
    public static final String PASSWORD_RULE = "^(?=.*[A-Z])(?=.*[a-z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{10,72}$";
    public static final String PASSWORD_MESSAGE = "Use at least 10 characters with an upper-case letter, a lower-case letter, a digit and a special character";

    // ------------------------------------------------------------------ applicant auth
    /**
     * Registration with the Form Four (CSEE) index number and year; names and sex are taken from NECTA, not typed.
     * The year may also be typed with the index number (S0101/0001/2023).
     */
    public record RegisterRequest(
            @NotBlank @Size(max = 25) String indexNumber,
            Integer examYear,
            @NotBlank String phone,
            @Email @Size(max = 120) String email,
            @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) @tz.co.msingi.cims.platform.security.NotBreached String password,
            @AssertTrue(message = "You must accept the privacy notice to apply") boolean acceptPrivacyNotice) {
    }

    public record NectaLookupRequest(@NotBlank @Size(max = 25) String indexNumber, Integer examYear) {
    }

    /** What NECTA holds for an index number, shown to the applicant to confirm before the account is created. */
    public record NectaCandidateView(String indexNumber, int examYear, String firstName, String middleName, String surname, String fullName,
                                     String sex, String centreName, String division, Integer points, List<SubjectView> subjects,
                                     boolean alreadyRegistered, String premNumber) {
    }

    public record RegisterResponse(Long userId, String maskedPhone, String message, String devOtp, String fullName, String maskedEmail) {
    }

    public record VerifyRequest(@NotBlank String phone, @NotBlank @Pattern(regexp = "\\d{4,8}") String code) {
    }

    public record PhoneRequest(@NotBlank String phone) {
    }

    public record LoginRequest(@NotBlank String login, @NotBlank String password) {
    }

    public record ResetPasswordRequest(@NotBlank String phone, @NotBlank String code,
                                       @NotBlank @Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE) @tz.co.msingi.cims.platform.security.NotBreached String newPassword) {
    }

    public record OtpSentResponse(String maskedPhone, String message, String devOtp, String maskedEmail) {
        public OtpSentResponse(String maskedPhone, String message, String devOtp) {
            this(maskedPhone, message, devOtp, null);
        }
    }

    /**
     * A registration not yet confirmed: the phone number or email was mistyped. The password chosen at registration proves it is the
     * same person, so nobody else can move someone's registration to their own phone.
     */
    public record ChangeContactRequest(@NotBlank String phone, @NotBlank @Size(max = 200) String password, @NotBlank String newPhone,
                                       @Email @Size(max = 120) String newEmail) {
    }

    // ------------------------------------------------------------------ applicant profile
    public record ProfileRequest(
            @NotBlank @Size(max = 60) String firstName,
            @Size(max = 60) String middleName,
            @NotBlank @Size(max = 60) String surname,
            @Pattern(regexp = "[MF]", message = "Use M or F") String sex,
            @Past LocalDate dateOfBirth,
            @Size(max = 60) String nationality,
            @Email String email,
            @Size(max = 60) String region,
            @Size(max = 60) String district,
            @Size(max = 200) String postalAddress,
            @Size(max = 120) String disability,
            @Size(max = 150) String nextOfKinName,
            String nextOfKinPhone,
            @Size(max = 40) String nextOfKinRelation,
            @Size(max = 80) String ward,
            @Size(max = 120) String street,
            @Email @Size(max = 120) String nextOfKinEmail,
            @Size(max = 200) String nextOfKinAddress,
            @Size(max = 60) String nextOfKinRegion,
            @Size(max = 60) String nextOfKinDistrict,
            @Size(max = 80) String nextOfKinWard,
            @Size(max = 120) String nextOfKinStreet,
            @Size(max = 150) String primarySchool,
            @Size(max = 20) String primarySchoolCode,
            @Size(max = 150) String olevelSchool,
            @Size(max = 150) String alevelSchool) {
    }

    public record ProfileView(Long id, String firstName, String middleName, String surname, String fullName, String sex,
                              LocalDate dateOfBirth, String nationality, String phone, String email, String region,
                              String district, String postalAddress, String disability, String nextOfKinName,
                              String nextOfKinPhone, String nextOfKinRelation, List<String> missingFields,
                              String nectaIndexNumber, Short nectaExamYear, boolean namesFromNecta, String ward, String street,
                              String nextOfKinEmail, String nextOfKinAddress, String nextOfKinRegion, String nextOfKinDistrict,
                              String nextOfKinWard, String nextOfKinStreet, String primarySchool, String primarySchoolCode,
                              String olevelSchool, boolean olevelFromNecta, String alevelSchool, boolean alevelFromNecta, String premNumber) {
        public static ProfileView of(Applicant a) {
            return new ProfileView(a.getId(), a.getFirstName(), a.getMiddleName(), a.getSurname(), a.fullName(), a.getSex(),
                    a.getDateOfBirth(), a.getNationality(), a.getPhone(), a.getEmail(), a.getRegion(), a.getDistrict(),
                    a.getPostalAddress(), a.getDisability(), a.getNextOfKinName(), a.getNextOfKinPhone(),
                    a.getNextOfKinRelation(), a.missingProfileFields(), a.getNectaIndexNumber(), a.getNectaExamYear(), a.isNamesFromNecta(),
                    a.getWard(), a.getStreet(), a.getNextOfKinEmail(), a.getNextOfKinAddress(), a.getNextOfKinRegion(),
                    a.getNextOfKinDistrict(), a.getNextOfKinWard(), a.getNextOfKinStreet(), a.getPrimarySchool(), a.getPrimarySchoolCode(),
                    a.getOlevelSchool(), a.isOlevelFromNecta(), a.getAlevelSchool(), a.isAlevelFromNecta(), a.getPremNumber());
        }
    }

    // ------------------------------------------------------------------ qualifications
    public record NectaFetchRequest(
            @NotNull ApplicantQualification.Type type,
            @NotBlank @Pattern(regexp = "^[SPE]\\d{4}/\\d{4}$", message = "Use the NECTA format, e.g. S0101/0001 (E0545/0045 for a teachers' college)") String indexNumber,
            @Min(1988) @Max(2100) int year) {
    }

    public record PriorAwardRequest(
            @NotNull ApplicantQualification.Type type,
            @NotBlank @Size(max = 40) @Pattern(regexp = "(?i)^\\s*(?=[A-Z0-9/.\\-]*\\d)[A-Z0-9][A-Z0-9/.\\-]{2,39}\\s*$",
                    message = "A certificate number: letters, digits and / . - (at least three, with digits)") String number,
            @Min(1) @Max(8) short level,
            @Min(1990) @Max(2100) Short year) {
    }

    public record SubjectView(String code, String name, String grade, Short credits, java.math.BigDecimal points) {
        public SubjectView(String code, String name, String grade) {
            this(code, name, grade, null, null);
        }

    }

    /** The Admissions Office's decision on a declared qualification; a reason is needed when it is not accepted. */
    public record QualificationCheckRequest(boolean verified, @Size(max = 500) String note,
                                            @Size(max = 200) String awardName,
                                            @Pattern(regexp = "NTA|NVA", message = "Use NTA or NVA") String equivalentFamily,
                                            @Min(1) @Max(8) Short equivalentLevel,
                                            @Size(max = 20) String awardCode,
                                            @DecimalMin("0") @DecimalMax("5") java.math.BigDecimal gpa,
                                            @Valid List<AwardModule> modules, Short gradingScale,
                                            @Size(max = 80) String country, Boolean nameConfirmed, Boolean awardConfirmed, Boolean countryConfirmed,
                                            /* b346: the awarding institution as on the certificate (corrected by the office) */
                                            @Size(max = 200) String institution,
                                            /* b363: a teacher certificate's or diploma's division as on the certificate */
                                            @Pattern(regexp = "DISTINCTION|CREDIT|PASS", message = "The division is Distinction, Credit or Pass") String division) {
        public QualificationCheckRequest(boolean verified, String note) {
            this(verified, note, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    /** b335: a module (subject, course) of another award as its transcript shows it; points from the grade when not given. */
    public record AwardModule(@Size(max = 20) String code, @NotBlank @Size(max = 100) String name, @Min(0) @Max(99) Short credits,
                              @NotBlank @Size(max = 3) String grade, @DecimalMin("0") @DecimalMax("9") java.math.BigDecimal points) {
    }

    /** A declared qualification waiting for (or given) the office's check, with whose application it is on. */
    public record QualificationCheckView(QualificationView qualification, Long applicantId, String applicantName, String phone,
                                         Long applicationId, String referenceNo, String applicationStatus,
                                         Short gradingScale, String recordedByName, OffsetDateTime recordedAt, boolean recordedByMe,
                                         String signedOffByName, OffsetDateTime signedOffAt) {
    }

    /** b343: another officer's sign-off of a recorded award: approved (it counts), or returned with the reason. */
    public record SignOffRequest(boolean approve, @Size(max = 500) String note, Boolean nameConfirmed, Boolean detailsConfirmed) {
        public SignOffRequest(boolean approve, String note) {
            this(approve, note, null, null);
        }
    }

    /** An NTA award to look up at NACTVET, e.g. NS0816/0129/2015 graduating in 2018. */
    /** b123: a NACTVET registration number (NS0816/0129/2015) or an AVN (15NAT0012ME), as the portal checks it before sending. */
    public record NtaAwardRequest(@NotBlank @Size(max = 40) @Pattern(regexp = "(?i)^\\s*([A-Z]{1,4}\\d{3,5}[/-]\\d{3,5}[/-]\\d{4}|\\d{2}[A-Z]{2,5}\\d{3,6}[A-Z]{0,3})\\s*$",
            message = "Use NACTVET's format, e.g. NS0816/0129/2015") String registrationNumber, @NotNull @Min(1990) @Max(2100) Integer graduationYear) {
    }

    /** Another (non-NTA) award declared by the applicant, checked by the Admissions Office. */
    public record OtherAwardRequest(@NotBlank @Size(max = 200) String awardName, @NotBlank @Size(max = 200) String institution,
                                    @NotNull @Min(1960) @Max(2100) Integer year, @NotBlank(message = "Give the certificate number") @Size(max = 40) String reference,
                                    @NotNull ApplicantQualification.OtherLevel level,
                                    @NotBlank(message = "Choose the country that awarded it") @Size(max = 80) String country) {
    }

    public record QualificationView(Long id, String type, String indexNumber, Short examYear, Short awardLevel,
                                    String centreName, String division, Short points, String source, boolean verified,
                                    List<SubjectView> subjects, String candidateName, boolean registration, String awardName,
                                    String institution, java.math.BigDecimal gpa, String classAward, String otherLevel,
                                    String checkStatus, String checkNote, String checkedByName, OffsetDateTime checkedAt, String premNumber,
                                    String equivalentFamily, Short equivalentLevel, String awardCode, boolean hasCertificate, boolean hasTranscript,
                                    boolean provisional, String country, boolean locked, Short gradingScale) {
        public static QualificationView of(ApplicantQualification q) {
            Applicant a = q.getApplicant();
            boolean registration = q.getType() == ApplicantQualification.Type.CSEE && a != null && q.getIndexNumber().equals(a.getNectaIndexNumber())
                    && q.getExamYear() != null && q.getExamYear().equals(a.getNectaExamYear());
            return new QualificationView(q.getId(), q.getType().name(), q.getIndexNumber(), q.getExamYear(), q.getAwardLevel(),
                    q.getCentreName(), q.getDivision(), q.getPoints(), q.getSource().name(), q.isVerified(),
                    q.getSubjects().stream().map(s -> new SubjectView(s.getSubjectCode(), s.getSubjectName(), s.getGrade(), s.getCredits(), s.getPoints())).toList(),
                    q.getCandidateName(), registration, q.getAwardName(), q.getInstitution(), q.getGpa(), q.getClassAward(),
                    q.getOtherLevel() == null ? null : q.getOtherLevel().name(), q.getCheckStatus().name(), q.getCheckNote(),
                    q.getCheckedByName(), q.getVerifiedAt(), q.getPremNumber(), q.getEquivalentFamily(), q.getEquivalentLevel(), q.getAwardCode(),
                    q.isHasCertificate(), q.isHasTranscript(), q.provisional(), q.getCountry(), q.lockedForApplicant(), q.getGradingScale());
        }
    }

    // ------------------------------------------------------------------ windows
    public record WindowRequest(
            @NotNull Long academicYearId,
            @NotNull Long intakeId,
            @NotBlank @Size(max = 150) String name,
            @NotNull OffsetDateTime opensAt,
            @NotNull OffsetDateTime closesAt,
            @NotNull @PositiveOrZero BigDecimal applicationFee,
            @Min(1) @Max(10) short maxChoices,
            @Min(1) @Max(90) Short offerAcceptanceDays,
            String instructions,
            Boolean feeReminders,
            /* b319 */ String instructionsSw) {
        public WindowRequest(Long academicYearId, Long intakeId, String name, OffsetDateTime opensAt, OffsetDateTime closesAt,
                             BigDecimal applicationFee, short maxChoices, Short offerAcceptanceDays, String instructions) {
            this(academicYearId, intakeId, name, opensAt, closesAt, applicationFee, maxChoices, offerAcceptanceDays, instructions, null, null);
        }

        public WindowRequest(Long academicYearId, Long intakeId, String name, OffsetDateTime opensAt, OffsetDateTime closesAt,
                             BigDecimal applicationFee, short maxChoices, Short offerAcceptanceDays, String instructions, Boolean feeReminders) {
            this(academicYearId, intakeId, name, opensAt, closesAt, applicationFee, maxChoices, offerAcceptanceDays, instructions, feeReminders, null);
        }
    }

    public record WindowProgrammeRequest(@NotNull Long programmeId, @Min(1) int capacity, @NotNull @Valid EntryRules entryRules) {
    }

    public record WindowProgrammeView(Long id, Long programmeId, String programmeCode, String programmeName, String awardFamily,
                                      short awardLevel, String awardName, String department, int capacity,
                                      String requirementSummary, EntryRules entryRules, String highlights, /* b311 */ Short heslbCluster) {
        public static WindowProgrammeView of(WindowProgramme wp) {
            var p = wp.getProgramme();
            return new WindowProgrammeView(wp.getId(), p.getId(), p.getCode(), p.getName(), p.getAwardFamily().name(),
                    p.getAwardLevel(), p.getAwardName(), p.getDepartment().isPlaceholder() ? null : p.getDepartment().getName(), wp.getCapacity(),
                    wp.getEntryRules() == null ? null : wp.getEntryRules().summary(), wp.getEntryRules(), wp.getHighlights(), p.getHeslbCluster());
        }
    }

    public record WindowView(Long id, String name, Long academicYearId, String academicYear, Long intakeId, String intake,
                             OffsetDateTime opensAt, OffsetDateTime closesAt, BigDecimal applicationFee, short maxChoices,
                             short offerAcceptanceDays, String status, boolean open, String instructions,
                             JoiningInstructions joiningInstructions, List<WindowProgrammeView> programmes, String state, boolean feeReminders,
                             /* b319 */ String instructionsSw) {
        public static WindowView of(AdmissionWindow w, List<WindowProgramme> programmes) {
            return new WindowView(w.getId(), w.getName(), w.getAcademicYear().getId(), w.getAcademicYear().getCode(),
                    w.getIntake().getId(), w.getIntake().getName(), w.getOpensAt(), w.getClosesAt(), w.getApplicationFee(),
                    w.getMaxChoices(), w.getOfferAcceptanceDays(), w.getStatus().name(), w.isOpen(OffsetDateTime.now()), w.getInstructions(),
                    w.getJoiningInstructions(),
                    programmes == null ? null : programmes.stream().map(WindowProgrammeView::of).toList(), w.state(OffsetDateTime.now()),
                    w.isFeeReminders(), w.getInstructionsSw());
        }
    }

    /** Open a window now; optionally with a new closing date. */
    public record OpenRequest(OffsetDateTime closesAt) {
    }

    public record CloseRequest(@NotBlank @Size(max = 500) String reason, Boolean notifyApplicants) {
    }

    public record ReopenRequest(@NotNull OffsetDateTime closesAt, @NotBlank @Size(max = 500) String reason, Boolean notifyApplicants) {
    }

    public record WindowEventView(Long id, String action, String reason, OffsetDateTime opensAt, OffsetDateTime closesAt,
                                  OffsetDateTime previousClosesAt, int applicantsNotified, boolean automatic, String byName, OffsetDateTime at) {
    }

    public record WindowStats(Long windowId, long total, long draft, long paymentPending, long submitted) {
    }

    // ------------------------------------------------------------------ applications
    public record StartApplicationRequest(@NotNull Long windowId) {
    }

    public record AcceptOfferRequest(@Size(max = 20) String confirmationCode) {
    }

    public record DeclineOfferRequest(@Size(max = 300) String reason) {
    }

    public record ChoicesRequest(@NotEmpty @Size(max = 10) List<@NotNull Long> windowProgrammeIds) {
    }

    public record ChoiceView(Long id, short order, Long windowProgrammeId, String programmeCode, String programmeName,
                             String awardName, boolean eligible, EligibilityResult eligibility,
                             /* b313: as applicants see it ("Ordinary Diploma in ..."), the level joined and the years to the award */
                             String displayName, Integer joinsAtLevel, Integer years) {
        public static ChoiceView of(ApplicationChoice c) {
            var p = c.getWindowProgramme().getProgramme();
            var cluster = tz.co.msingi.cims.admission.advert.DiplomaPaths.pathOf(c.getWindowProgramme());
            boolean path = tz.co.msingi.cims.admission.advert.DiplomaPaths.clustered(cluster);
            int top = tz.co.msingi.cims.admission.advert.DiplomaPaths.top(cluster.stream().map(x -> x.getProgramme()).toList());
            return new ChoiceView(c.getId(), c.getChoiceOrder(), c.getWindowProgramme().getId(), p.getCode(), p.getName(),
                    p.getAwardName(), c.isEligible(), c.getEligibilityDetail(), path ? tz.co.msingi.cims.admission.advert.DiplomaPaths.displayName(p.getName(), top) : p.getName(),
                    path ? (int) p.getAwardLevel() : null, path ? tz.co.msingi.cims.admission.advert.DiplomaPaths.years(p.getAwardLevel(), top) : null);
        }
    }

    public record FeeView(Long invoiceId, String invoiceNo, BigDecimal amount, BigDecimal paid, String invoiceStatus,
                          String controlNo, OffsetDateTime controlNoExpiresAt, boolean feePaid) {
    }

    public record ApplicationView(Long id, String referenceNo, String status, Long windowId, String windowName,
                                  String academicYear, String intake, OffsetDateTime windowClosesAt, BigDecimal applicationFee,
                                  short maxChoices, boolean feePaid, OffsetDateTime submittedAt, List<ChoiceView> choices,
                                  List<String> blockers, List<Todo> todo, String selectedProgramme, OfferView offer, LetterView letter,
                                  StudentInfo student, boolean amendable, OffsetDateTime amendedAt, OffsetDateTime provisionallyAcceptedAt) {
        public static ApplicationView of(Application a, List<String> blockers, List<Todo> todo, String devConfirmationCode, LetterView letter,
                                         StudentInfo student, boolean amendable) {
            AdmissionWindow w = a.getWindow();
            return new ApplicationView(a.getId(), a.getReferenceNo(), a.getStatus().name(), w.getId(), w.getName(),
                    w.getAcademicYear().getCode(), w.getIntake().getName(), w.getClosesAt(), w.getApplicationFee(),
                    w.getMaxChoices(), a.isFeePaid(), a.getSubmittedAt(),
                    a.getChoices().stream().map(ChoiceView::of).toList(), blockers, todo,
                    a.getSelectedWindowProgramme() == null ? null : a.getSelectedWindowProgramme().getProgramme().getName(),
                    OfferView.of(a, devConfirmationCode), letter, student, amendable, a.getAmendedAt(), a.getProvisionallyAcceptedAt());
        }
    }

    /**
     * A step still missing before submission: WINDOW_CLOSED, PROFILE (items = the missing fields), NECTA, FEE, CHOICE, DOCUMENTS (items =
     * the documents), CHANGE_CHOICE (items = programme, reason). The portal words it in the applicant's language.
     */
    public record Todo(String code, List<String> items) {
    }

    /** Once Registry has handed the applicant over: the registration number and student status (BP-05). */
    public record StudentInfo(String registrationNo, String status) {
    }

    /** The applicant's valid admission letter, once issued (FR-ADM-13). */
    public record LetterView(String letterNo, int edition, String verificationCode, OffsetDateTime issuedAt) {
    }

    /**
     * The applicant's admission offer (BP-04), present once NACTVET has given an outcome.
     * The rejection reason is shown only for NACTVET rejections; queries are handled by the admissions office.
     */
    public record OfferView(String verificationNo, OffsetDateTime verifiedAt, boolean multipleAdmission,
                            OffsetDateTime expiresAt, boolean open, OffsetDateTime respondedAt, String rejectionReason,
                            int confirmationAttemptsLeft, String devConfirmationCode) {
        static OfferView of(Application a, String devConfirmationCode) {
            boolean rejected = a.getStatus() == Application.Status.NACTVET_REJECTED;
            if (a.getOfferIssuedAt() == null && !rejected) return null;
            return new OfferView(a.getNactvetVerificationNo(), a.getVerifiedAt(), a.isMultipleAdmission(), a.getOfferExpiresAt(),
                    a.isOfferOpen(OffsetDateTime.now()), a.getOfferRespondedAt(), rejected ? a.getVerificationReason() : null,
                    Math.max(0, tz.co.msingi.cims.admission.offer.OfferService.MAX_CONFIRMATION_ATTEMPTS - a.getConfirmationAttempts()),
                    devConfirmationCode);
        }
    }

    public record ProgrammeEligibilityView(Long windowProgrammeId, String programmeCode, String programmeName, String awardName,
                                           String department, int capacity, boolean eligible, EligibilityResult eligibility,
                                           String awardFamily, int entryLevel, boolean atEntryLevel,
                                           /* b313: years to the award from the level joined (Ordinary Diploma: 3, 2 or 1); null otherwise */ Integer years,
                                           /* b313: every window programme behind this choice (the diploma's levels) */ List<Long> pathIds) {
        public ProgrammeEligibilityView(Long windowProgrammeId, String programmeCode, String programmeName, String awardName, String department,
                                        int capacity, boolean eligible, EligibilityResult eligibility, String awardFamily, int entryLevel, boolean atEntryLevel) {
            this(windowProgrammeId, programmeCode, programmeName, awardName, department, capacity, eligible, eligibility, awardFamily, entryLevel, atEntryLevel, null,
                    List.of(windowProgrammeId));
        }
    }

    public record ApplicationSummaryView(Long id, String referenceNo, String status, String applicantName, String phone,
                                         Long windowId, String windowName, boolean feePaid, OffsetDateTime submittedAt,
                                         OffsetDateTime createdAt) {
        public static ApplicationSummaryView of(Application a) {
            return new ApplicationSummaryView(a.getId(), a.getReferenceNo(), a.getStatus().name(), a.getApplicant().fullName(),
                    a.getApplicant().getPhone(), a.getWindow().getId(), a.getWindow().getName(), a.isFeePaid(),
                    a.getSubmittedAt(), a.getCreatedAt());
        }
    }

    public record ApplicationDetailView(ApplicationView application, ProfileView applicant, List<QualificationView> qualifications,
                                        FeeView fee, List<HistoryEntry> history) {
    }

    /** One step in an application's history, from the audit trail of the application and its applicant. */
    public record HistoryEntry(OffsetDateTime at, String action, String label, String by, Map<String, Object> details) {
    }

    /** A row of the Admissions Office's applicant search. */
    public record ApplicantRow(Long id, String referenceNo, String status, Long applicantId, String applicantName, String sex, String phone,
                               String indexNumber, String region, Long windowId, String windowName, boolean feePaid, String firstChoice,
                               int choices, long checksPending, OffsetDateTime submittedAt, OffsetDateTime createdAt, OffsetDateTime amendedAt) {
    }
}
