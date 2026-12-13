package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.service.AdmissionDtos.QualificationCheckRequest;
import tz.co.msingi.cims.admission.service.AdmissionDtos.QualificationCheckView;
import tz.co.msingi.cims.admission.service.AdmissionDtos.QualificationView;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Admissions Office checks qualifications applicants declare — NVA awards, other awards and NTA awards typed in —
 * against the certificates. A verified qualification counts for eligibility (and so for selection); one not accepted
 * shows the reason to the applicant, who is told by SMS. Results from NECTA and NACTVET are verified at source.
 */
@Service
@RequiredArgsConstructor
public class QualificationCheckService {

    private final ApplicantQualificationRepository qualifications;
    private final ApplicationRepository applications;
    private final Messaging messaging;
    private final AuditService audit;
    private final tz.co.msingi.cims.admission.eligibility.EligibilityEngine engine;

    @Transactional(readOnly = true)
    public List<QualificationCheckView> list(Long windowId, ApplicantQualification.CheckStatus status) {
        return qualifications.findForCheck(windowId, status).stream().map(q -> view(q, windowId)).toList();
    }

    @Transactional
    public QualificationCheckView decide(Long id, QualificationCheckRequest req) {
        ApplicantQualification q = qualifications.findById(id).orElseThrow(() -> new NotFoundException("Qualification", id));
        if (q.getSource() != ApplicantQualification.Source.MANUAL) {
            throw new BusinessRuleException("VERIFIED_AT_SOURCE", "Results from NECTA and NACTVET are verified at source and are not checked here");
        }
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (!req.verified() && note == null) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason the qualification is not accepted; the applicant will see it");
        }
        boolean recorded = req.verified() && q.getType() == ApplicantQualification.Type.OTHER;
        if (recorded) record(q, req);
        q.setCheckStatus(req.verified() ? ApplicantQualification.CheckStatus.VERIFIED : ApplicantQualification.CheckStatus.REJECTED);
        // b341: not accepted: the applicant can correct it again (and it is checked afresh)
        if (!req.verified()) q.setCheckStartedAt(null);
        q.setVerified(req.verified());
        q.setVerifiedAt(OffsetDateTime.now());
        q.setCheckNote(note);
        q.setCheckedByName(CurrentUser.name());
        Map<String, Object> details = new HashMap<>();
        details.put("type", q.getType().name());
        details.put("number", q.getIndexNumber());
        details.put("verified", req.verified());
        if (note != null) details.put("note", note);
        audit.record(req.verified() ? "QUALIFICATION_VERIFIED" : "QUALIFICATION_REJECTED", "Applicant", q.getApplicant().getId(), details);
        if (!req.verified()) {
            messaging.event("QUALIFICATION_NOT_ACCEPTED", q.getApplicant().getPhone(), Map.of("award", label(q), "reason", note));
        }
        if (recorded) {
            if (q.getGpa() != null) details.put("gpa", q.getGpa().toPlainString());
            details.put("equivalent", q.getEquivalentFamily() + " " + q.getEquivalentLevel());
            if (q.getAwardCode() != null) details.put("awardCode", q.getAwardCode());
            qualifications.saveAndFlush(q);
            recheck(q);
        }
        Long windowId = applications.findByApplicantIdOrderByCreatedAtDesc(q.getApplicant().getId()).stream()
                .findFirst().map(a -> a.getWindow().getId()).orElse(null);
        return view(q, windowId);
    }

    /**
     * b335: another award as the office reads it from the certificate and transcript: the level it stands for, NACTVET's award code, the
     * modules with their grades, and the GPA (worked out from the grade points, weighted by credits when every module has them, unless the
     * transcript's own GPA is given).
     */
    private void record(ApplicantQualification q, QualificationCheckRequest req) {
        if (req.equivalentFamily() == null || req.equivalentLevel() == null) {
            throw new BusinessRuleException("EQUIVALENCE_REQUIRED", "Give the NTA (or NVA) level this award stands for, so it can count for eligibility");
        }
        boolean nta = "NTA".equals(req.equivalentFamily());
        if (nta ? req.equivalentLevel() < 4 || req.equivalentLevel() > 8 : req.equivalentLevel() < 1 || req.equivalentLevel() > 3) {
            throw new BusinessRuleException("EQUIVALENCE_LEVEL", nta ? "An NTA level is from 4 to 8" : "An NVA level is from 1 to 3");
        }
        if (req.modules() == null || req.modules().isEmpty()) {
            throw new BusinessRuleException("MODULES_REQUIRED", "Record the modules (subjects, courses) and their grades from the transcript");
        }
        if (req.awardName() != null && !req.awardName().isBlank()) q.setAwardName(req.awardName().trim());
        q.setEquivalentFamily(req.equivalentFamily());
        q.setEquivalentLevel(req.equivalentLevel());
        q.setAwardCode(req.awardCode() == null || req.awardCode().isBlank() ? null : req.awardCode().trim().toUpperCase(java.util.Locale.ROOT));
        q.getSubjects().clear();
        for (AdmissionDtos.AwardModule m : req.modules()) {
            String grade = m.grade().trim().toUpperCase(java.util.Locale.ROOT);
            if (m.points() == null && !POINTS.containsKey(grade)) {
                throw new BusinessRuleException("GRADE", "The grade of " + m.name().trim() + " is one of A, B+, B, C, D, E, F");
            }
            // b342: a module without credits counts as 1 credit
            q.addSubject(m.code() == null ? "" : m.code().trim().toUpperCase(java.util.Locale.ROOT), m.name().trim(), grade,
                    m.credits() == null || m.credits() < 1 ? (short) 1 : m.credits());
            q.getSubjects().get(q.getSubjects().size() - 1).setPoints(m.points() != null ? m.points() : points(grade, req.equivalentLevel(), nta));
        }
        q.setGpa(req.gpa() != null ? req.gpa() : gpa(q));
    }

    /**
     * b342: the grade points of another award's modules, one scale whatever the level: A 5, B+ 4, B 3, C 3, D 2, E 1, F 0 (as the
     * college gives them). Null for a grade not on the scale.
     */
    static final Map<String, Integer> POINTS = Map.of("A", 5, "B+", 4, "B", 3, "C", 3, "D", 2, "E", 1, "F", 0);

    static java.math.BigDecimal points(String grade, int level, boolean nta) {
        Integer p = POINTS.get(grade);
        return p == null ? null : java.math.BigDecimal.valueOf(p);
    }

    /** The GPA of the recorded modules: weighted by credits when every module has them, else their average; one decimal. */
    static java.math.BigDecimal gpa(ApplicantQualification q) {
        var withPoints = q.getSubjects().stream().filter(s -> s.getPoints() != null).toList();
        if (withPoints.isEmpty()) return null;
        boolean credits = withPoints.stream().allMatch(s -> s.getCredits() != null && s.getCredits() > 0);
        java.math.BigDecimal total = java.math.BigDecimal.ZERO, weight = java.math.BigDecimal.ZERO;
        for (var s : withPoints) {
            java.math.BigDecimal w = credits ? java.math.BigDecimal.valueOf(s.getCredits()) : java.math.BigDecimal.ONE;
            total = total.add(s.getPoints().multiply(w));
            weight = weight.add(w);
        }
        return total.divide(weight, 1, java.math.RoundingMode.HALF_UP);
    }

    /**
     * b335: with the award verified, the applicant's choices are checked against it (they may have been chosen provisionally), and the
     * applicant is told how many they qualify for.
     */
    private void recheck(ApplicantQualification q) {
        var quals = qualifications.findByApplicantIdOrderByIdAsc(q.getApplicant().getId()).stream().map(ApplicantQualification::toEngine).toList();
        int choices = 0, eligible = 0;
        for (Application app : applications.findByApplicantIdOrderByCreatedAtDesc(q.getApplicant().getId())) {
            if (app.getStatus() == Application.Status.WITHDRAWN) continue;
            for (var c : app.getChoices()) {
                var wp = c.getWindowProgramme();
                var r = engine.evaluate(wp.getProgramme().getAwardFamily().name(), wp.getProgramme().entryLevel(), wp.getEntryRules(), quals);
                c.setEligible(r.eligible());
                c.setEligibilityDetail(r);
                choices++;
                if (r.eligible()) eligible++;
            }
            applications.save(app);
        }
        if (choices > 0) {
            messaging.event("OTHER_AWARD_VERIFIED", q.getApplicant().getPhone(),
                    Map.of("award", label(q), "eligible", String.valueOf(eligible), "choices", String.valueOf(choices)));
        }
    }

    static String label(ApplicantQualification q) {
        return switch (q.getType()) {
            case NVA -> "NVA Level " + q.getAwardLevel() + " (" + q.getIndexNumber() + ")";
            case NTA -> "NTA Level " + q.getAwardLevel() + " (" + q.getIndexNumber() + ")";
            case OTHER -> q.getAwardName();
            default -> q.getType() + " " + q.getIndexNumber();
        };
    }

    private QualificationCheckView view(ApplicantQualification q, Long windowId) {
        Application app = applications.findByApplicantIdOrderByCreatedAtDesc(q.getApplicant().getId()).stream()
                .filter(a -> windowId == null || a.getWindow().getId().equals(windowId)).findFirst().orElse(null);
        return new QualificationCheckView(QualificationView.of(q), q.getApplicant().getId(), q.getApplicant().fullName(), q.getApplicant().getPhone(),
                app == null ? null : app.getId(), app == null ? null : app.getReferenceNo(), app == null ? null : app.getStatus().name());
    }
}
