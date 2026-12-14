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
import tz.co.msingi.cims.admission.eligibility.EligibilityEngine;
import tz.co.msingi.cims.common.BaseEntity;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A CSEE/ACSEE result (from NECTA), a teacher qualification from NECTA (GATCE, GATSCEE, DSEE, DTE - b120: division Distinction, Credit or
 * Pass, points in {@code gpa}) or a prior NTA/NVA award held by an applicant.
 */
@Getter
@Setter
@Entity
@Table(name = "applicant_qualifications")
public class ApplicantQualification extends BaseEntity {

    public enum Type {
        CSEE, ACSEE, NTA, NVA, OTHER, GATCE, GATSCEE, DSEE, DTE;

        /** A teacher qualification NECTA examines (b120). */
        public boolean nectaTeacher() {
            return this == GATCE || this == GATSCEE || this == DSEE || this == DTE;
        }

        /** Read from NECTA: Form Four, Form Six or a teacher qualification. */
        public boolean fromNecta() {
            return this == CSEE || this == ACSEE || nectaTeacher();
        }
    }

    /** Level of an award that is not NTA or NVA (declared by the applicant). */
    /** b353: CERTIFICATE is a one-year certificate (NTA Level 4), CERTIFICATE_2_YEARS a two-year one (NTA Level 5). */
    public enum OtherLevel { CERTIFICATE, CERTIFICATE_2_YEARS, DIPLOMA, ADVANCED_DIPLOMA, DEGREE, MASTERS, OTHER }

    public enum Source { NECTA, NACTVET, MANUAL }

    /** The Admissions Office's check of a declared qualification; results from NECTA / NACTVET are VERIFIED at source. */
    /** b343: RECORDED: another award recorded by one officer, waiting for another officer's sign-off. */
    public enum CheckStatus { PENDING, RECORDED, VERIFIED, REJECTED }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "applicant_id")
    private Applicant applicant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(nullable = false)
    private String indexNumber;

    private Short examYear;
    private Short awardLevel;
    private String centreName;
    private String division;
    private Short points;
    private String candidateName;
    /** NECTA's PREM number for the candidate, as sent with these results. */
    private String premNumber;
    private String awardName;
    private String institution;
    private java.math.BigDecimal gpa;
    private String classAward;

    @Enumerated(EnumType.STRING)
    private OtherLevel otherLevel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Source source;

    @Column(nullable = false)
    private boolean verified;

    private OffsetDateTime verifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CheckStatus checkStatus = CheckStatus.PENDING;

    /**
     * b335: another award as the Admissions Office records it from the certificate and transcript: the NTA (or NVA) level it stands for
     * and NACTVET's award code (e.g. TC0017). Once verified it counts for eligibility as that award.
     */
    private String equivalentFamily;
    /** b341: when the Admissions Office started checking another award of a submitted application; the applicant's changes stop. */
    private OffsetDateTime checkStartedAt;

    /** b341: another award the applicant can no longer change: verified, or being checked. */
    public boolean lockedForApplicant() {
        return type == Type.OTHER && (checkStatus == CheckStatus.VERIFIED || checkStatus == CheckStatus.RECORDED
                || (checkStatus == CheckStatus.PENDING && checkStartedAt != null));
    }

    /** b343: the award's grading scale (5: A 5, B+ 4, B 3, C 2, D 1, F 0; 4: A 4 … F 0), who recorded it and who signed it off. */
    private Short gradingScale;
    private Long recordedById;
    private String recordedByName;
    private OffsetDateTime recordedAt;
    private String signedOffByName;
    private OffsetDateTime signedOffAt;

    /** b336: the country that awarded another award. */
    private String country;
    private Short equivalentLevel;
    private String awardCode;

    /** b335: the scans of another award's certificate and transcript are uploaded (both are required). */
    private boolean hasCertificate;
    private boolean hasTranscript;
    private String checkNote;
    private String checkedByName;

    /** Verified at source (NECTA / NACTVET): no check by the office needed. */
    public void verifiedAtSource() {
        verified = true;
        verifiedAt = OffsetDateTime.now();
        checkStatus = CheckStatus.VERIFIED;
    }

    @OneToMany(mappedBy = "qualification", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<QualificationSubject> subjects = new ArrayList<>();

    public void addSubject(String code, String name, String grade, Short credits) {
        addSubject(code, name, grade);
        subjects.get(subjects.size() - 1).setCredits(credits);
    }

    public void addSubject(String code, String name, String grade) {
        QualificationSubject s = new QualificationSubject();
        s.setQualification(this);
        s.setSubjectCode(code);
        s.setSubjectName(name);
        s.setGrade(grade);
        subjects.add(s);
    }

    /** b335: another award waiting for the Admissions Office, with its certificate and transcript: the applicant chooses provisionally. */
    public boolean provisional() {
        return type == Type.OTHER && (checkStatus == CheckStatus.PENDING || checkStatus == CheckStatus.RECORDED) && hasCertificate && hasTranscript;
    }

    public EligibilityEngine.Qualification toEngine() {
        List<EligibilityEngine.Qualification.Subject> subs = subjects.stream()
                .map(s -> new EligibilityEngine.Qualification.Subject(s.getSubjectCode(), s.getSubjectName(), s.getGrade())).toList();
        if (provisional()) {
            return new EligibilityEngine.Qualification(EligibilityEngine.PENDING_AWARD, null, false, subs, null, awardName, null, null);
        }
        // b335: another award the office verified counts as the NTA (or NVA) award it stands for
        if (type == Type.OTHER && verified && equivalentFamily != null && equivalentLevel != null) {
            return new EligibilityEngine.Qualification(equivalentFamily, equivalentLevel.intValue(), true, subs, null, awardName, gpa, awardCode);
        }
        return new EligibilityEngine.Qualification(type.name(), awardLevel == null ? null : awardLevel.intValue(), verified, subs,
                division, awardName, gpa, null);
    }
}
