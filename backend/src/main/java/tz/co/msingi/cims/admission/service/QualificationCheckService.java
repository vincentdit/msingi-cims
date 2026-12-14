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
    private final tz.co.msingi.cims.reference.AwardInstitutionDirectory institutions;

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
        // b363: a teacher certificate NECTA does not have is recorded from its certificate (which carries the results) and signed off,
        // as another award is; it is not verified with one click
        boolean teacher = q.getType().nectaTeacher();
        boolean recorded = req.verified() && (q.getType() == ApplicantQualification.Type.OTHER || teacher);
        if (recorded) {
            // b343: one officer records another award; another signs it off before it counts
            if (teacher) recordTeacher(q, req);
            else record(q, req);
            q.setCheckStatus(ApplicantQualification.CheckStatus.RECORDED);
            q.setRecordedById(CurrentUser.requireId());
            q.setRecordedByName(CurrentUser.name());
            q.setRecordedAt(OffsetDateTime.now());
            q.setSignedOffByName(null);
            q.setSignedOffAt(null);
            q.setCheckNote(null);
            Map<String, Object> d = new HashMap<>();
            d.put("number", q.getIndexNumber());
            d.put("nameConfirmed", true);
            if (teacher) {
                d.put("type", q.getType().name());
                d.put("division", String.valueOf(q.getDivision()));
            } else {
                d.put("country", String.valueOf(q.getCountry()));
                d.put("equivalent", q.getEquivalentFamily() + " " + q.getEquivalentLevel());
            }
            if (q.getGpa() != null) d.put("gpa", q.getGpa().toPlainString());
            if (q.getAwardCode() != null) d.put("awardCode", q.getAwardCode());
            audit.record(teacher ? "TEACHER_AWARD_RECORDED" : "OTHER_AWARD_RECORDED", "Applicant", q.getApplicant().getId(), d);
            qualifications.saveAndFlush(q);
            return view(q, windowOf(q));
        }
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
        return view(q, windowOf(q));
    }

    /**
     * b343: another officer signs off an award recorded from its certificate and transcript: approved, it is verified, the applicant's
     * choices are checked against it and the applicant is told; returned, it waits to be recorded again (the applicant is not told).
     */
    @Transactional
    public QualificationCheckView signOff(Long id, AdmissionDtos.SignOffRequest req) {
        ApplicantQualification q = qualifications.findById(id).orElseThrow(() -> new NotFoundException("Qualification", id));
        if (q.getCheckStatus() != ApplicantQualification.CheckStatus.RECORDED) {
            throw new BusinessRuleException("NOT_RECORDED", "This award is not waiting for a sign-off");
        }
        if (CurrentUser.requireId().equals(q.getRecordedById())) {
            throw new BusinessRuleException("SAME_PERSON", "You recorded this award: another officer signs it off");
        }
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        // b345: approved only after the name on the certificate, then every recorded detail, is ticked as checked
        if (req.approve() && (!Boolean.TRUE.equals(req.nameConfirmed()) || !Boolean.TRUE.equals(req.detailsConfirmed()))) {
            throw new BusinessRuleException("DETAILS_NOT_CONFIRMED", "Tick the applicant's name on the certificate and every detail recorded before approving");
        }
        Map<String, Object> details = new HashMap<>();
        details.put("number", q.getIndexNumber());
        details.put("recordedBy", q.getRecordedByName());
        details.put("nameConfirmed", Boolean.TRUE.equals(req.nameConfirmed()));
        if (!req.approve()) {
            if (note == null) throw new BusinessRuleException("REASON_REQUIRED", "Say what is to be corrected, for the officer who recorded it");
            q.setCheckStatus(ApplicantQualification.CheckStatus.PENDING);
            q.setCheckNote(note);
            details.put("note", note);
            audit.record("OTHER_AWARD_RETURNED", "Applicant", q.getApplicant().getId(), details);
            qualifications.saveAndFlush(q);
            return view(q, windowOf(q));
        }
        q.setCheckStatus(ApplicantQualification.CheckStatus.VERIFIED);
        q.setVerified(true);
        q.setVerifiedAt(OffsetDateTime.now());
        q.setCheckNote(note);
        q.setCheckedByName(q.getRecordedByName());
        q.setSignedOffByName(CurrentUser.name());
        q.setSignedOffAt(OffsetDateTime.now());
        if (q.getGpa() != null) details.put("gpa", q.getGpa().toPlainString());
        if (q.getType().nectaTeacher()) details.put("division", String.valueOf(q.getDivision()));
        else details.put("equivalent", q.getEquivalentFamily() + " " + q.getEquivalentLevel());
        audit.record("QUALIFICATION_VERIFIED", "Applicant", q.getApplicant().getId(), details);
        qualifications.saveAndFlush(q);
        recheck(q);
        return view(q, windowOf(q));
    }

    private Long windowOf(ApplicantQualification q) {
        return applications.findByApplicantIdOrderByCreatedAtDesc(q.getApplicant().getId()).stream()
                .findFirst().map(a -> a.getWindow().getId()).orElse(null);
    }

    /**
     * b335: another award as the office reads it from the certificate and transcript: the level it stands for, NACTVET's award code, the
     * modules with their grades, and the GPA (worked out from the grade points, weighted by credits when every module has them, unless the
     * transcript's own GPA is given).
     */
    private void record(ApplicantQualification q, QualificationCheckRequest req) {
        // b345: the officer has matched the certificate to the applicant's name first, then the award and the country
        if (!Boolean.TRUE.equals(req.nameConfirmed())) {
            throw new BusinessRuleException("NAME_NOT_CONFIRMED", "First confirm that the name on the certificate is the applicant's; if it is not, do not accept the award");
        }
        if (!Boolean.TRUE.equals(req.awardConfirmed()) || !Boolean.TRUE.equals(req.countryConfirmed())) {
            throw new BusinessRuleException("DETAILS_NOT_CONFIRMED", "Confirm the award and the country against the certificate (correct them first if they differ)");
        }
        if (req.country() != null && !req.country().isBlank()) {
            q.setCountry(tz.co.msingi.cims.reference.Countries.match(req.country())
                    .orElseThrow(() -> new BusinessRuleException("INVALID_COUNTRY", "Choose the country from the list")));
        }
        if (req.institution() != null && !req.institution().isBlank()) {
            // b346: the institution as on the certificate; a listed one in the list's spelling
            String typed = req.institution().trim().replaceAll("\\s+", " ");
            q.setInstitution(institutions.find(typed).map(tz.co.msingi.cims.reference.AwardInstitutionDirectory.Institution::name).orElse(typed));
        }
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
        // b343: the award's grading scale: as given, else 4 points up to NTA Level 5 and 5 points from Level 6
        q.setGradingScale(req.gradingScale() != null && (req.gradingScale() == 4 || req.gradingScale() == 5) ? req.gradingScale()
                : (short) (nta && req.equivalentLevel() <= 5 ? 4 : 5));
        q.getSubjects().clear();
        for (AdmissionDtos.AwardModule m : req.modules()) {
            String grade = m.grade().trim().toUpperCase(java.util.Locale.ROOT);
            if (m.points() == null && !scale(q.getGradingScale()).containsKey(grade)) {
                throw new BusinessRuleException("GRADE", "The grade of " + m.name().trim() + " is one of "
                        + (q.getGradingScale() != null && q.getGradingScale() == 4 ? "A, B, C, D, F" : "A, B+, B, C, D, F"));
            }
            // b342: a module without credits counts as 1 credit
            q.addSubject(m.code() == null ? "" : m.code().trim().toUpperCase(java.util.Locale.ROOT), m.name().trim(), grade,
                    m.credits() == null || m.credits() < 1 ? (short) 1 : m.credits());
            q.getSubjects().get(q.getSubjects().size() - 1).setPoints(m.points() != null ? m.points() : points(grade, q.getGradingScale()));
        }
        q.setGpa(req.gpa() != null ? req.gpa() : gpa(q));
    }

    /**
     * b363: a teacher certificate or diploma as the office reads it from the certificate, which carries its results: the name on it is
     * the applicant's, the examination, number and year are those declared, the division (Distinction, Credit or Pass, which is what
     * entry asks of it), the college, and the subjects with their grades when the certificate lists them.
     */
    private void recordTeacher(ApplicantQualification q, QualificationCheckRequest req) {
        if (!q.isHasCertificate()) {
            throw new BusinessRuleException("CERTIFICATE_REQUIRED", "Upload the certificate first (Check at NECTA again did not find it), then record it from the certificate");
        }
        if (!Boolean.TRUE.equals(req.nameConfirmed())) {
            throw new BusinessRuleException("NAME_NOT_CONFIRMED", "First confirm that the name on the certificate is the applicant's; if it is not, do not accept the award");
        }
        if (!Boolean.TRUE.equals(req.awardConfirmed())) {
            throw new BusinessRuleException("DETAILS_NOT_CONFIRMED", "Confirm the examination, the number and the year against the certificate");
        }
        if (req.division() == null) {
            throw new BusinessRuleException("DIVISION_REQUIRED", "Give the division on the certificate: Distinction, Credit or Pass");
        }
        q.setDivision(req.division());
        q.setClassAward(req.division());
        if (req.institution() != null && !req.institution().isBlank()) {
            String college = req.institution().trim().replaceAll("\\s+", " ");
            q.setInstitution(college);
            q.setCentreName(college);
        }
        q.setGpa(req.gpa());
        q.getSubjects().clear();
        if (req.modules() != null) {
            for (AdmissionDtos.AwardModule m : req.modules()) {
                q.addSubject(m.code() == null ? "" : m.code().trim().toUpperCase(java.util.Locale.ROOT), m.name().trim(),
                        m.grade().trim().toUpperCase(java.util.Locale.ROOT));
            }
        }
    }

    /**
     * b343: the grade points of another award's modules by its grading scale: 5 points (A 5, B+ 4, B 3, C 2, D 1, F 0) or 4 points (A 4,
     * B 3, C 2, D 1, F 0). Null for a grade not on the scale.
     */
    static final Map<String, Integer> FIVE = Map.of("A", 5, "B+", 4, "B", 3, "C", 2, "D", 1, "F", 0);
    static final Map<String, Integer> FOUR = Map.of("A", 4, "B", 3, "C", 2, "D", 1, "F", 0);

    static Map<String, Integer> scale(Short gradingScale) {
        return gradingScale != null && gradingScale == 4 ? FOUR : FIVE;
    }

    static java.math.BigDecimal points(String grade, Short gradingScale) {
        Integer p = scale(gradingScale).get(grade);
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
        Long me = CurrentUser.id().orElse(null);
        return new QualificationCheckView(QualificationView.of(q), q.getApplicant().getId(), q.getApplicant().fullName(), q.getApplicant().getPhone(),
                app == null ? null : app.getId(), app == null ? null : app.getReferenceNo(), app == null ? null : app.getStatus().name(),
                q.getGradingScale(), q.getRecordedByName(), q.getRecordedAt(), me != null && me.equals(q.getRecordedById()),
                q.getSignedOffByName(), q.getSignedOffAt());
    }
}
