package tz.co.msingi.cims.admission.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import tz.co.msingi.cims.common.BaseEntity;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** One applicant's application in one admission window (BP-02). */
@Getter
@Setter
@Entity
@Table(name = "applications")
public class Application extends BaseEntity {

    public enum Status {
        DRAFT, PAYMENT_PENDING, SUBMITTED, UNDER_REVIEW, SELECTED, NOT_SELECTED, WITHDRAWN,
        PENDING_VERIFICATION, QUERIED, NACTVET_REJECTED, OFFERED, ACCEPTED, DECLINED, OFFER_LAPSED;

        /** Statuses in which the applicant holds a place in the selected programme (BP-04: other outcomes release it). */
        public static final Set<Status> HOLDS_PLACE = EnumSet.of(SELECTED, PENDING_VERIFICATION, QUERIED, OFFERED, ACCEPTED);

        /** b178: selected and still with NACTVET (or the office): the applicant may accept provisionally and pay. */
        public static final Set<Status> AWAITING_NACTVET = EnumSet.of(SELECTED, PENDING_VERIFICATION, QUERIED);
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "applicant_id")
    private Applicant applicant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "window_id")
    private AdmissionWindow window;

    private String referenceNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    private Long feeInvoiceId;

    @Column(nullable = false)
    private boolean feePaid;

    private OffsetDateTime submittedAt;

    /** Last change by the applicant after submitting (while the window was open). */
    private OffsetDateTime amendedAt;

    /** Programme the applicant was selected for, set when the Admissions Committee approves a round. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "selected_window_programme_id")
    private WindowProgramme selectedWindowProgramme;

    private Long selectionRoundId;

    // ---- NACTVET verification and offer (BP-04)
    private String verificationRemarks;
    private String verificationReason;
    private String nactvetVerificationNo;
    private OffsetDateTime verifiedAt;

    /**
     * b107: for applicants selected by another body whose import asked for it, the eligibility check before NACTVET verification:
     * PENDING (being checked), ELIGIBLE or NOT_ELIGIBLE (with the reasons). Null when not checked this way; such an application
     * goes to NACTVET only when ELIGIBLE.
     */
    private String eligibilityCheck;
    private String eligibilityReasons;
    private OffsetDateTime eligibilityCheckedAt;
    private String eligibilityCheckedBy;

    @Column(nullable = false)
    private boolean multipleAdmission;

    private OffsetDateTime offerIssuedAt;
    private OffsetDateTime offerExpiresAt;
    private OffsetDateTime offerRespondedAt;
    /** b178: accepted by the applicant while NACTVET verifies (fees can be paid); the offer counts as accepted once verified. */
    private OffsetDateTime provisionallyAcceptedAt;
    private String offerDeclineReason;
    /** b385: recorded by the admissions office on the applicant's behalf (who, how the applicant answered, the note); null in the portal */
    private String offerAnsweredByName;
    private String offerAnsweredHow;
    private String offerAnsweredNote;

    @Column(nullable = false)
    private short confirmationAttempts;

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("choiceOrder")
    private List<ApplicationChoice> choices = new ArrayList<>();

    public boolean isOfferOpen(OffsetDateTime now) {
        return status == Status.OFFERED && offerExpiresAt != null && now.isBefore(offerExpiresAt);
    }

    public boolean isEditable() {
        return status == Status.DRAFT || status == Status.PAYMENT_PENDING;
    }

    /**
     * b179: the applicant has taken up the place: accepted the offer, or accepted it while NACTVET verifies. Either way the
     * admission letter is issued and Registry can hand the applicant over; NACTVET's verification stays with the offices.
     */
    public boolean isPlaceAccepted() {
        return status == Status.ACCEPTED || (provisionallyAcceptedAt != null && Status.AWAITING_NACTVET.contains(status));
    }

    /** When the place was accepted: the offer's answer, else the acceptance while NACTVET verified. */
    public OffsetDateTime placeAcceptedAt() {
        return offerRespondedAt != null ? offerRespondedAt : provisionallyAcceptedAt;
    }
}
