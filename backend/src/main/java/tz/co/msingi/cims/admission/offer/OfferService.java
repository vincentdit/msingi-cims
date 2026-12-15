package tz.co.msingi.cims.admission.offer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.Application.Status;
import tz.co.msingi.cims.admission.service.ApplicantProfileService;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Admission offers (BP-04 steps 4–5, FR-ADM-14): issued when NACTVET verifies an applicant; accepted or
 * declined by the applicant before the deadline. Applicants admitted by more than one institution confirm
 * this one with the code NACTVET sent them. Offers not answered in time lapse, releasing the place.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfferService {

    /** Wrong confirmation codes allowed before the offer must be confirmed through the admissions office. */
    public static final int MAX_CONFIRMATION_ATTEMPTS = 5;

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy");

    private final ApplicationRepository applications;
    private final ApplicantQualificationRepository qualifications;
    private final ApplicantProfileService profiles;
    private final TenantRepository tenants;
    private final NactvetGateway nactvet;
    private final Messaging messaging;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    /** b271: the applicant already has a student record here (brought in from the old system, or handed over before). */
    public boolean alreadyStudent(Application app) {
        Integer n = jdbc.queryForObject("select count(*) from students where applicant_id = ?", Integer.class, app.getApplicant().getId());
        return n != null && n > 0;
    }

    /** Issues the offer to a verified applicant; called within the verification transaction. */
    public void issue(Application app, String verificationNo, boolean multipleAdmission, String institutionName) {
        OffsetDateTime now = OffsetDateTime.now();
        app.setStatus(Status.OFFERED);
        app.setNactvetVerificationNo(verificationNo);
        app.setVerifiedAt(now);
        app.setMultipleAdmission(multipleAdmission);
        app.setVerificationReason(null);
        app.setOfferIssuedAt(now);
        app.setOfferExpiresAt(deadline(now, app.getWindow().getOfferAcceptanceDays()));
        app.setConfirmationAttempts((short) 0);
        if (!multipleAdmission && app.getProvisionallyAcceptedAt() == null && alreadyStudent(app)) {
            // b271: NACTVET verified someone who is already a student here (brought in from the old system): the place counts as taken,
            // with no offer message and no second hand-over to Registry. Admitted elsewhere too, they still confirm with NACTVET's code.
            app.setStatus(Status.ACCEPTED);
            app.setOfferRespondedAt(now);
            audit.recordAs(null, "System", "OFFER_ALREADY_STUDENT", "Application", app.getId(), Map.of("verificationNo", String.valueOf(verificationNo)));
            return;
        }
        if (app.getProvisionallyAcceptedAt() != null && !multipleAdmission) {
            // b178: the applicant accepted while NACTVET verified: the offer counts as accepted now, and the admission letter follows
            app.setStatus(Status.ACCEPTED);
            app.setOfferRespondedAt(now);
            audit.recordAs(null, "System", "OFFER_ACCEPTED", "Application", app.getId(), Map.of("provisionallyAcceptedAt", app.getProvisionallyAcceptedAt().toString()));
            // b179: no message: the applicant already has the letter (and may be a student); NACTVET's verification is the offices' matter
            events.publishEvent(new OfferAcceptedEvent(app.getTenantId(), app.getId(), app.getApplicant().getId(), app.getSelectedWindowProgramme().getId()));
            return;
        }
        messaging.event(multipleAdmission ? "OFFER_MADE_MULTIPLE" : "OFFER_MADE", app.getApplicant().getPhone(), Map.of("programme", programme(app),
                "institution", institutionName, "deadline", app.getOfferExpiresAt()));
    }

    /**
     * b178: the applicant accepts the place while NACTVET verifies the selection, so that the first-year fees can be paid. The
     * admission letter and the hand-over to Registry still wait for NACTVET; when NACTVET verifies, the offer counts as accepted
     * (an applicant admitted by more than one institution still confirms with NACTVET's code).
     */
    @Transactional
    public void acceptProvisionally(Long applicationId) {
        Applicant me = profiles.currentApplicant();
        Application app = applications.findById(applicationId).filter(a -> a.getApplicant().getId().equals(me.getId()))
                .orElseThrow(() -> new NotFoundException("Application", applicationId));
        if (!Status.AWAITING_NACTVET.contains(app.getStatus()) || app.getSelectedWindowProgramme() == null) {
            throw new BusinessRuleException("NOT_AWAITING_NACTVET", "Only a selection waiting for NACTVET's verification can be accepted now");
        }
        if (app.getProvisionallyAcceptedAt() != null) return;
        app.setProvisionallyAcceptedAt(OffsetDateTime.now());
        audit.record("PROVISIONAL_ACCEPTANCE", "Application", app.getId(), Map.of("status", app.getStatus().name()));
        // b179: the admission letter too, as for an accepted offer (the hand-over to Registry follows)
        events.publishEvent(new OfferAcceptedEvent(app.getTenantId(), app.getId(), app.getApplicant().getId(), app.getSelectedWindowProgramme().getId()));
    }

    /** The offer runs until the end of the day, East Africa Time, {@code days} days from now. */
    static OffsetDateTime deadline(OffsetDateTime now, int days) {
        return now.atZoneSameInstant(ZONE).toLocalDate().plusDays(days).atTime(23, 59, 59).atZone(ZONE).toOffsetDateTime();
    }

    // ------------------------------------------------------------------ applicant actions

    /**
     * Accepts the offer. Wrong confirmation codes are counted even though the request fails, so the
     * transaction is not rolled back for business rule violations (nothing else is changed before they are thrown).
     */
    @Transactional(noRollbackFor = BusinessRuleException.class)
    public void accept(Long applicationId, String confirmationCode) {
        accept(ownOffer(applicationId), confirmationCode, false);
    }

    /**
     * The acceptance itself, by the applicant in the portal or (b385) by the admissions office for them. The office checks NACTVET's
     * code as the applicant would (NACTVET needs it whoever types it) but is not held by the applicant's five-attempt lock, which is
     * what the applicant is sent to the office for.
     */
    private void accept(Application app, String confirmationCode, boolean byOffice) {
        OffsetDateTime now = OffsetDateTime.now();
        if (!app.isOfferOpen(now)) {
            throw new BusinessRuleException("OFFER_EXPIRED", byOffice
                    ? "The deadline to accept this offer has passed. Extend the offer first (with the reason), then record the acceptance."
                    : "The deadline to accept this offer has passed. Please contact the admissions office.");
        }
        if (app.isMultipleAdmission()) {
            if (!byOffice && app.getConfirmationAttempts() >= MAX_CONFIRMATION_ATTEMPTS) {
                throw new BusinessRuleException("CONFIRMATION_LOCKED",
                        "Too many wrong confirmation codes. Please visit or call the admissions office to confirm your admission.");
            }
            if (confirmationCode == null || confirmationCode.isBlank()) {
                throw new BusinessRuleException("CONFIRMATION_CODE_REQUIRED", byOffice
                        ? "This applicant was admitted by more than one institution: enter the confirmation code NACTVET sent them by SMS (ask them to read it out)."
                        : "You were admitted by more than one institution. Enter the confirmation code NACTVET sent you by SMS.");
            }
            Tenant tenant = currentTenant();
            String index = cseeIndex(app.getApplicant()).orElse("");
            if (!nactvet.confirmAdmission(tenant.getNactvetRegNo(), index, confirmationCode.trim())) {
                if (byOffice) {
                    audit.record("OFFER_CONFIRMATION_FAILED", "Application", app.getId(), Map.of("byOffice", true));
                    throw new BusinessRuleException("INVALID_CONFIRMATION_CODE",
                            "NACTVET does not accept that confirmation code for this applicant. Check it with them (it came from NACTVET by SMS) and try again.");
                }
                app.setConfirmationAttempts((short) (app.getConfirmationAttempts() + 1));
                int left = MAX_CONFIRMATION_ATTEMPTS - app.getConfirmationAttempts();
                audit.record("OFFER_CONFIRMATION_FAILED", "Application", app.getId(), Map.of("attempt", app.getConfirmationAttempts()));
                throw new BusinessRuleException("INVALID_CONFIRMATION_CODE", left > 0
                        ? "That confirmation code is not correct. " + left + " attempt(s) left."
                        : "That confirmation code is not correct. Please contact the admissions office to confirm your admission.");
            }
        }
        app.setStatus(Status.ACCEPTED);
        app.setOfferRespondedAt(now);
        if (!byOffice) {
            audit.record("OFFER_ACCEPTED", "Application", app.getId(), Map.of("multipleAdmission", app.isMultipleAdmission()));
            messaging.event("OFFER_ACCEPTED", app.getApplicant().getPhone(), Map.of("programme", programme(app), "institution", currentTenant().getName()));
        }
        events.publishEvent(new OfferAcceptedEvent(app.getTenantId(), app.getId(), app.getApplicant().getId(),
                app.getSelectedWindowProgramme().getId()));
    }

    // ------------------------------------------------------------------ b385: the admissions office, on the applicant's behalf

    /** How the applicant gave the office their answer. */
    public enum AnsweredHow {
        PHONE("by phone"), VISIT("in person at the office"), LETTER("by letter"), EMAIL("by email"), OTHER("another way");

        public final String words;

        AnsweredHow(String words) {
            this.words = words;
        }
    }

    /**
     * b385: the admissions office records the applicant's acceptance, given by phone, in person, by letter or email: the same as an
     * acceptance in the portal (admission letter, first-year fees, hand-over to Registry), with who recorded it, how and the note kept
     * on the application and in the audit trail, and the applicant told by SMS that the office recorded it.
     */
    @Transactional
    public void acceptForApplicant(Long applicationId, AnsweredHow how, String note, String confirmationCode) {
        Application app = officeOffer(applicationId);
        String who = recorder();
        accept(app, confirmationCode, true);
        answered(app, who, how, note);
        audit.record("OFFER_ACCEPTED_BY_OFFICE", "Application", app.getId(), Map.of("how", how.name(), "note", clean(note),
                "multipleAdmission", app.isMultipleAdmission()));
        messaging.event("OFFER_ACCEPTED_BY_OFFICE", app.getApplicant().getPhone(), Map.of("programme", programme(app),
                "institution", currentTenant().getName()));
    }

    /** b385: the office records that the applicant declines the place (told by phone, in person, by letter or email). */
    @Transactional
    public void declineForApplicant(Long applicationId, AnsweredHow how, String note, String reason) {
        Application app = officeOffer(applicationId);
        String who = recorder();
        app.setStatus(Status.DECLINED);
        app.setOfferRespondedAt(OffsetDateTime.now());
        app.setOfferDeclineReason(reason == null || reason.isBlank() ? null : reason.trim());
        answered(app, who, how, note);
        audit.record("OFFER_DECLINED_BY_OFFICE", "Application", app.getId(), Map.of("how", how.name(), "note", clean(note),
                "reason", app.getOfferDeclineReason() == null ? "" : app.getOfferDeclineReason()));
        messaging.event("OFFER_DECLINED_BY_OFFICE", app.getApplicant().getPhone(), Map.of("programme", programme(app),
                "institution", currentTenant().getName()));
    }

    /**
     * b385: the office gives an applicant more days to answer, with the reason: an open offer runs longer; a lapsed one is open again
     * (its place had been released, so the office checks it is still free). Either way the applicant is told the new deadline.
     */
    @Transactional
    public void extend(Long applicationId, int days, String reason) {
        if (days < 1 || days > 60) throw new BusinessRuleException("EXTENSION_DAYS", "Extend by 1 to 60 days.");
        if (reason == null || reason.isBlank()) throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for the extension.");
        Application app = applications.findById(applicationId).orElseThrow(() -> new NotFoundException("Application", applicationId));
        if (app.getStatus() != Status.OFFERED && app.getStatus() != Status.OFFER_LAPSED) {
            throw new BusinessRuleException("NO_OFFER_TO_EXTEND", "Only an open or lapsed offer can be extended.");
        }
        OffsetDateTime before = app.getOfferExpiresAt();
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime from = before != null && before.isAfter(now) ? before : now;
        app.setOfferExpiresAt(from.atZoneSameInstant(ZONE).toLocalDate().plusDays(days).atTime(23, 59, 59).atZone(ZONE).toOffsetDateTime());
        boolean reopened = app.getStatus() == Status.OFFER_LAPSED;
        if (reopened) app.setStatus(Status.OFFERED);
        audit.record(reopened ? "OFFER_REOPENED" : "OFFER_EXTENDED", "Application", app.getId(), Map.of("days", days, "reason", reason.trim(),
                "before", before == null ? "" : before.toString(), "until", app.getOfferExpiresAt().toString()));
        messaging.event("OFFER_EXTENDED", app.getApplicant().getPhone(), Map.of("programme", programme(app),
                "institution", currentTenant().getName(), "deadline", app.getOfferExpiresAt()));
    }

    private Application officeOffer(Long applicationId) {
        Application app = applications.findById(applicationId).orElseThrow(() -> new NotFoundException("Application", applicationId));
        if (app.getStatus() != Status.OFFERED) {
            throw new BusinessRuleException("NO_OPEN_OFFER", app.getStatus() == Status.OFFER_LAPSED
                    ? "This offer has lapsed. Extend it first (with the reason), then record the applicant's answer."
                    : "There is no open admission offer on this application.");
        }
        return app;
    }

    private static String recorder() {
        String n = tz.co.msingi.cims.platform.security.CurrentUser.name();
        return n == null || n.isBlank() ? "Admissions office" : n;
    }

    private static void answered(Application app, String who, AnsweredHow how, String note) {
        app.setOfferAnsweredByName(who);
        app.setOfferAnsweredHow(how.name());
        app.setOfferAnsweredNote(clean(note).isEmpty() ? null : clean(note));
    }

    private static String clean(String note) {
        if (note == null) return "";
        String n = note.trim();
        return n.length() > 500 ? n.substring(0, 500) : n;
    }

    @Transactional
    public void decline(Long applicationId, String reason) {
        Application app = ownOffer(applicationId);
        app.setStatus(Status.DECLINED);
        app.setOfferRespondedAt(OffsetDateTime.now());
        app.setOfferDeclineReason(reason == null || reason.isBlank() ? null : reason.trim());
        audit.record("OFFER_DECLINED", "Application", app.getId(),
                Map.of("reason", app.getOfferDeclineReason() == null ? "" : app.getOfferDeclineReason()));
        messaging.event("OFFER_DECLINED", app.getApplicant().getPhone(), Map.of("programme", programme(app)));
    }

    /** Closes offers whose deadline has passed in the current institution; returns how many lapsed. */
    @Transactional
    public int lapseExpired() {
        // b179: an applicant who accepted while NACTVET verified keeps the place (only NACTVET's confirmation code is awaited)
        List<Application> expired = applications.findByStatusAndOfferExpiresAtBefore(Status.OFFERED, OffsetDateTime.now()).stream()
                .filter(a -> a.getProvisionallyAcceptedAt() == null).toList();
        for (Application app : expired) {
            app.setStatus(Status.OFFER_LAPSED);
            audit.recordAs(null, "System", "OFFER_LAPSED", "Application", app.getId(), Map.of("expiredAt", app.getOfferExpiresAt().toString()));
            messaging.event("OFFER_LAPSED", app.getApplicant().getPhone(), Map.of("programme", programme(app)));
        }
        if (!expired.isEmpty()) {
            log.info("Closed {} expired admission offer(s)", expired.size());
        }
        return expired.size();
    }

    /** Confirmation code shown on screen in development (simulated NACTVET only). */
    @Transactional(readOnly = true)
    public Optional<String> developmentConfirmationCode(Application app) {
        if (!app.isMultipleAdmission() || app.getStatus() != Status.OFFERED) return Optional.empty();
        return cseeIndex(app.getApplicant()).flatMap(nactvet::developmentConfirmationCode);
    }

    // ------------------------------------------------------------------ helpers

    private Application ownOffer(Long applicationId) {
        Applicant me = profiles.currentApplicant();
        Application app = applications.findById(applicationId)
                .filter(a -> a.getApplicant().getId().equals(me.getId()))
                .orElseThrow(() -> new NotFoundException("Application", applicationId));
        if (app.getStatus() != Status.OFFERED) {
            throw new BusinessRuleException("NO_OPEN_OFFER", "There is no open admission offer on this application");
        }
        return app;
    }

    private Optional<String> cseeIndex(Applicant applicant) {
        return qualifications.findByApplicantIdIn(List.of(applicant.getId())).stream()
                .filter(q -> q.getType() == ApplicantQualification.Type.CSEE && q.isVerified() && q.getIndexNumber() != null)
                .max(Comparator.comparing((ApplicantQualification q) -> q.getExamYear() == null ? 0 : q.getExamYear()))
                .map(ApplicantQualification::getIndexNumber);
    }

    private Tenant currentTenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private static String programme(Application app) {
        return app.getSelectedWindowProgramme().getProgramme().getName();
    }
}
