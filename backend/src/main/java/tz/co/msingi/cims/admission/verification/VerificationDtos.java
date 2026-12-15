package tz.co.msingi.cims.admission.verification;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class VerificationDtos {

    private VerificationDtos() {
    }

    /**
     * @param paymentReference API only: the payment reference of the verification fee paid to NACTVET,
     *                         sent in the heading of every programme upload
     * @param applicationIds   b150: only these applicants (one, or those ticked); empty sends every applicant who is ready
     */
    public record SubmitRequest(@NotNull NactvetSubmission.Channel channel, @Size(max = 60) String paymentReference,
                                @Size(max = 2000) java.util.List<Long> applicationIds) {
    }

    /** Why a batch is withdrawn, e.g. "To send by API instead of the file". */
    public record WithdrawRequest(@NotBlank @Size(max = 300) String reason) {
    }

    public record ResolveQueryRequest(@NotBlank @Size(max = 300) String remarks) {
    }

    /** Outcome file from NACTVET, sent as text (CSV). */
    public record ImportRequest(@NotBlank @Size(max = 2_000_000) String csv) {
    }

    /** A selected applicant awaiting submission, with anything that would make NACTVET query or reject the record. */
    public record ReadyRow(Long applicationId, String referenceNo, String applicantName, String programmeName,
                           String indexNumber, String remarks, List<String> issues, Integer examYear, OffsetDateTime provisionallyAcceptedAt) {
    }

    public record SubmissionView(Long id, int batchNo, String channel, String status, String externalRef,
                                 OffsetDateTime submittedAt, String submittedByName, OffsetDateTime lastOutcomeAt,
                                 OffsetDateTime completedAt, long total, long pending, long verified, long queried, long rejected,
                                 String paymentReference, List<String> notSent, OffsetDateTime withdrawnAt, String withdrawnByName,
                                 String withdrawReason) {
    }

    public record ApplicantRow(Long applicationId, String referenceNo, String applicantName, String phone, String sex,
                               String programmeName, String status, String indexNumber, String verificationNo,
                               boolean multipleAdmission, String reason, String remarks, OffsetDateTime verifiedAt,
                               OffsetDateTime offerExpiresAt, OffsetDateTime offerRespondedAt, String declineReason,
                               boolean offerExpired, String letterNo, Integer letterEdition, OffsetDateTime letterIssuedAt,
                               OffsetDateTime provisionallyAcceptedAt,
                               /* b385: the office recorded the answer for the applicant: who, how (PHONE, VISIT, LETTER, EMAIL, OTHER), the note */
                               String answeredByName, String answeredHow, String answeredNote) {
    }

    public record Overview(Long windowId, short offerAcceptanceDays, String institutionNactvetNo,
                           Map<String, Long> counts, Double acceptanceRate, boolean joiningInstructionsSet, long lettersPending,
                           List<ReadyRow> ready, List<SubmissionView> submissions, List<ApplicantRow> applicants) {
    }

    /** stillPending: applicants NACTVET has not decided yet (fetch again later). */
    public record OutcomeResult(int applied, int verified, int queried, int rejected, int stillPending, SubmissionView submission) {
    }
}
