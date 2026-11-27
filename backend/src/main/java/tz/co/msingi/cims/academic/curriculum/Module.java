package tz.co.msingi.cims.academic.curriculum;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import tz.co.msingi.cims.academic.domain.Department;
import tz.co.msingi.cims.common.BaseEntity;

import java.math.BigDecimal;

/** A module (unit) in the catalogue; it can appear in several programmes' curricula (FR-ACA-02/03). */
@Getter
@Setter
@Entity
@Table(name = "modules")
public class Module extends BaseEntity {

    public enum AssessmentType { GRADED, COMPETENCE }

    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String title;
    @Column(nullable = false)
    private BigDecimal credits;
    private Short ntaLevel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AssessmentType assessmentType = AssessmentType.GRADED;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id")
    private Department department;

    private String description;
    private boolean active = true;

    // The module's own assessment rules, as NACTVET's curriculum gives them (all empty: the examination regulations apply).
    /** Share of the total for coursework (CA), e.g. 40, and for the semester examination (SE), e.g. 60. */
    private BigDecimal caWeight;
    private BigDecimal seWeight;
    /** Least CA and SE marks to pass, out of the total (e.g. 20 of the 40 CA marks, 30 of the 60 SE marks). */
    private BigDecimal caPassMark;
    private BigDecimal sePassMark;
    /** When the examination has a written and a practical paper: their shares of the total (e.g. 20 and 40, adding to the SE weight). */
    private BigDecimal seWrittenWeight;
    private BigDecimal sePracticalWeight;

    /** b134, Std 3 Part I: hours of theory and of hands-on practice, and whether the module teaches soft skills. */
    private Short theoryHours;
    private Short practicalHours;
    private boolean softSkills;

    public boolean hasOwnWeights() {
        return caWeight != null && seWeight != null;
    }

    public boolean examSplit() {
        return hasOwnWeights() && seWrittenWeight != null && sePracticalWeight != null && seWrittenWeight.signum() > 0 && sePracticalWeight.signum() > 0;
    }
}
