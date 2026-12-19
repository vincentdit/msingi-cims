package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.Application.Status;
import tz.co.msingi.cims.admission.verification.VerificationRepositories.NactvetSubmissionItemRepository;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Candidate;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static tz.co.msingi.cims.admission.verification.VerificationService.CORRECTABLE;
import static tz.co.msingi.cims.admission.verification.VerificationService.applicationYear;
import static tz.co.msingi.cims.admission.verification.VerificationService.blank;
import static tz.co.msingi.cims.admission.verification.VerificationService.candidate;
import static tz.co.msingi.cims.admission.verification.VerificationService.csee;
import static tz.co.msingi.cims.admission.verification.VerificationService.nactvetIntake;

/**
 * Corrections sent to NACTVET after its feedback (b267, b268, b273) and the verification fee's balance (b163): taken out of
 * {@link VerificationService} in b410 (review R-10); the applicant's particulars and NACTVET's rules stay there.
 */
@Service
@RequiredArgsConstructor
public class NactvetCorrectionService {

    private final VerificationService verification;
    private final NactvetSubmissionItemRepository items;
    private final NactvetGateway nactvet;
    private final NactvetUploadKeyService uploadKeys;
    private final AuditService audit;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    // ------------------------------------------------------------------ b267: corrections after NACTVET's feedback

    /** A correction sent to NACTVET for an applicant it did not verify or found not eligible, with NACTVET's answer. */
    public record CorrectionRow(Long id, String paymentReference, String reasonBefore, String note, boolean ok, String answer, String sentByName,
                                OffsetDateTime sentAt) {
    }

    /** What a correction would go with, and what was sent before: for the office to check before sending. */
    public record CorrectionDraft(Long applicationId, String referenceNo, String applicantName, String status, String reason, String programme,
                                  String programmeId, String paymentReference, List<String> issues, List<CorrectionRow> sent) {
    }

    /** b267: what a correction of this applicant would go with (their particulars as CIMS has them now) and the corrections sent before. */
    @Transactional(readOnly = true)
    public CorrectionDraft correctionDraft(Long applicationId) {
        Application a = verification.requireApplication(applicationId);
        return draft(a);
    }

    private CorrectionDraft draft(Application a) {
        Map<Long, List<ApplicantQualification>> quals = verification.qualificationsOf(List.of(a));
        Map<Long, String> index = new HashMap<>();
        csee(quals).forEach((k, q) -> index.put(k, q.getIndexNumber()));
        List<String> issues = new ArrayList<>(verification.issues(a, index, verification.currentTenant(), Map.of()));
        if (!CORRECTABLE.contains(a.getStatus())) issues.add(0, "The application is " + a.getStatus().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')
                + ": only applicants waiting for NACTVET, queried or not verified are corrected");
        var wp = a.getSelectedWindowProgramme();
        String reason = a.getVerificationReason();
        if (blank(reason)) {
            reason = jdbc.queryForList("""
                    select nullif(concat_ws(' · ', nullif(v.eligibility, ''), nullif(v.remarks, '')), '') from nactvet_verified_applicants v
                    where v.applicant_id = ? and v.outcome <> 'VERIFIED' order by v.changed_at desc limit 1""", String.class,
                    a.getApplicant().getId()).stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        }
        return new CorrectionDraft(a.getId(), a.getReferenceNo(), a.getApplicant().fullName(), a.getStatus().name(), reason,
                wp == null ? null : wp.getProgramme().getName(), wp == null ? null : verification.nactvetId(wp.getProgramme()), lastPaymentReference(a.getId()),
                issues, corrections(a.getId()));
    }

    private String lastPaymentReference(Long applicationId) {
        return items.findByApplicationIdOrderByIdDesc(applicationId).stream().map(i -> i.getSubmission().getPaymentReference())
                .filter(x -> !blank(x)).findFirst().orElse(null);
    }

    private List<CorrectionRow> corrections(Long applicationId) {
        return jdbc.query("""
                select id, payment_reference, reason_before, note, ok, answer, sent_by_name, sent_at from nactvet_corrections
                where application_id = ? order by sent_at desc""", (rs, i) -> new CorrectionRow(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getBoolean(5), rs.getString(6), rs.getString(7), rs.getObject(8, OffsetDateTime.class)), applicationId);
    }

    /**
     * b273: the request a correction of this applicant sends to NACTVET's error correction, as CIMS has the record now, with the
     * college's upload key left out: for checking it, or trying it in Postman.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> correctionPayload(Long applicationId, String paymentReference) {
        Application a = verification.requireApplication(applicationId);
        var wp = a.getSelectedWindowProgramme();
        if (wp == null) throw new BusinessRuleException("NO_PROGRAMME", "The applicant has no selected programme");
        AdmissionWindow window = a.getWindow();
        var programme = wp.getProgramme();
        String programmeId = verification.nactvetId(programme);
        String payment = !blank(paymentReference) ? paymentReference.trim() : lastPaymentReference(a.getId());
        Map<Long, List<ApplicantQualification>> quals = verification.qualificationsOf(List.of(a));
        Map<Long, ApplicantQualification> csee = csee(quals);
        Long applicantId = a.getApplicant().getId();
        NactvetGateway.Heading heading = new NactvetGateway.Heading(nactvetIntake(window), programmeId, applicationYear(window),
                String.valueOf(programme.getAwardLevel()), payment == null ? "" : payment);
        Candidate c = candidate(a, csee.get(applicantId), csee.get(applicantId) == null ? null : csee.get(applicantId).getIndexNumber(),
                a.getVerificationRemarks(), quals.get(applicantId), programmeId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", "https://www.nacte.go.tz/nacteapi/index.php/api-out-service/error-correction");
        out.put("body", List.of(tz.co.msingi.cims.integration.nactvet.NactvetTemplate.correctionBatch(heading, List.of(c), "PASTE THE COLLEGE'S UPLOAD KEY")));
        return out;
    }

    /** b268: one applicant the office may send a correction for, with what still stops it. */
    public record CorrectionCandidate(Long applicationId, String referenceNo, String applicantName, String reason, String paymentReference,
                                      List<String> issues) {
    }

    /**
     * b268: everyone of a year and intake whom NACTVET did not verify or found not eligible, linked to an application CIMS can correct,
     * with no correction taken since NACTVET's latest decision: for sending all corrections at once.
     */
    @Transactional(readOnly = true)
    public List<CorrectionCandidate> correctionCandidates(String year, String intake) {
        List<Long> ids = jdbc.queryForList("""
                select distinct a.id from nactvet_verified_applicants v
                join applications a on a.applicant_id = v.applicant_id and a.tenant_id = v.tenant_id
                where v.outcome <> 'VERIFIED' and (cast(? as text) is null or v.academic_year = ?) and (cast(? as text) is null or v.intake = ?)
                  and a.status in ('SELECTED', 'PENDING_VERIFICATION', 'QUERIED', 'NACTVET_REJECTED')
                  and not exists (select 1 from nactvet_corrections c where c.application_id = a.id and c.ok and c.sent_at > v.changed_at)
                order by a.id limit 500""", Long.class, blankToNull(year), blankToNull(year), blankToNull(intake), blankToNull(intake));
        return ids.stream().map(id -> {
            CorrectionDraft d = draft(verification.requireApplication(id));
            List<String> issues = new ArrayList<>(d.issues());
            if (blank(d.paymentReference())) issues.add("No payment reference on record: send this one by itself and enter it");
            return new CorrectionCandidate(d.applicationId(), d.referenceNo(), d.applicantName(), d.reason(), d.paymentReference(), issues);
        }).toList();
    }

    private static String blankToNull(String x) {
        return x == null || x.isBlank() ? null : x.trim();
    }

    /**
     * b267: sends the applicant's particulars, corrected in CIMS, to NACTVET's error correction (api-out-service/error-correction) in the
     * upload's form, under the payment reference they were first paid with. NACTVET's answer is kept; once it takes the correction the
     * applicant waits for NACTVET's outcome again.
     */
    @Transactional
    public CorrectionDraft sendCorrection(Long applicationId, String paymentReference, String note) {
        Application a = verification.requireApplication(applicationId);
        CorrectionDraft d = draft(a);
        if (!d.issues().isEmpty()) {
            throw new BusinessRuleException("NOT_READY_FOR_CORRECTION", "Correct these first: " + String.join("; ", d.issues()));
        }
        String payment = !blank(paymentReference) ? paymentReference.trim() : d.paymentReference();
        if (blank(payment)) {
            throw new BusinessRuleException("PAYMENT_REFERENCE_REQUIRED", "Enter the payment reference the applicant was verified under");
        }
        AdmissionWindow window = a.getWindow();
        var programme = a.getSelectedWindowProgramme().getProgramme();
        String programmeId = verification.nactvetId(programme);
        Map<Long, List<ApplicantQualification>> quals = verification.qualificationsOf(List.of(a));
        Map<Long, ApplicantQualification> csee = csee(quals);
        Long applicantId = a.getApplicant().getId();
        String cleanNote = blank(note) ? null : note.trim().length() > 500 ? note.trim().substring(0, 500) : note.trim();
        NactvetGateway.Heading heading = new NactvetGateway.Heading(nactvetIntake(window), programmeId, applicationYear(window),
                String.valueOf(programme.getAwardLevel()), payment, verification.nactvetInstitutionId(), uploadKeys.current());
        Candidate c = candidate(a, csee.get(applicantId), csee.get(applicantId) == null ? null : csee.get(applicantId).getIndexNumber(),
                cleanNote, quals.get(applicantId), programmeId);
        String answer;
        boolean ok;
        try {
            answer = nactvet.correct(heading, List.of(c));
            ok = true;
        } catch (NactvetUnavailableException e) {
            answer = e.getMessage();
            ok = false;
        }
        String cut = answer == null ? null : answer.length() > 1000 ? answer.substring(0, 1000) : answer;
        jdbc.update("""
                insert into nactvet_corrections (tenant_id, application_id, programme_id, payment_reference, reason_before, note, ok, answer, sent_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)""", a.getId(), programmeId, payment,
                d.reason() == null ? null : d.reason().length() > 1000 ? d.reason().substring(0, 1000) : d.reason(), cleanNote, ok, cut, CurrentUser.name());
        if (ok) {
            // NACTVET looks at the applicant again: the outcome of their last submission is open once more
            if (a.getStatus() == Status.QUERIED || a.getStatus() == Status.NACTVET_REJECTED) a.setStatus(Status.PENDING_VERIFICATION);
            items.findByApplicationIdOrderByIdDesc(a.getId()).stream().findFirst().ifPresent(i -> {
                i.setOutcome(NactvetSubmissionItem.Outcome.PENDING);
                i.setOutcomeAt(null);
            });
            if (cleanNote != null) a.setVerificationRemarks(cleanNote);
        }
        audit.record(ok ? "NACTVET_CORRECTION_SENT" : "NACTVET_CORRECTION_FAILED", "Application", a.getId(),
                Map.of("paymentReference", payment, "programmeId", String.valueOf(programmeId), "answer", String.valueOf(cut)));
        return draft(a);
    }

    // ------------------------------------------------------------------ b163: the verification fee's balance

    /** What is left of the verification fee paid under a payment reference, as NACTVET says, asked with the college's upload key. */
    public NactvetGateway.PaymentBalance paymentBalance(String reference) {
        if (reference == null || reference.isBlank()) throw new BusinessRuleException("PAYMENT_REF_REQUIRED", "Enter the payment reference.");
        // b165: the college's payment key; without it, its upload key
        String key = uploadKeys.current(NactvetUploadKeyService.Purpose.PAYMENT);
        NactvetGateway.PaymentBalance b = nactvet.paymentBalance(reference.trim(), key != null ? key : uploadKeys.current());
        audit.record("NACTVET_PAYMENT_BALANCE_CHECKED", "NactvetPayment", null,
                Map.of("reference", reference.trim(), "found", b.found(), "balance", b.balance() == null ? "" : b.balance().toPlainString()));
        return b;
    }
}
