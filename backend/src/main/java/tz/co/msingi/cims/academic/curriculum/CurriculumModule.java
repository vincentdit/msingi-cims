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
import tz.co.msingi.cims.common.TenantScopedEntity;

/** A module's place in a curriculum: year of study, semester, and fundamental, core or elective. */
@Getter
@Setter
@Entity
@Table(name = "curriculum_modules")
public class CurriculumModule extends TenantScopedEntity {

    /**
     * b302: FUNDAMENTAL (NACTVET's cross-cutting modules such as communication skills or mathematics) is compulsory and assessed exactly
     * like CORE: every student is registered for it, must pass it, and it counts in the credits, GPA and classification.
     */
    public enum Category {
        CORE, FUNDAMENTAL, ELECTIVE;

        /** Every student of the year and semester takes it. */
        public boolean compulsory() {
            return this != ELECTIVE;
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "curriculum_id")
    private Curriculum curriculum;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "module_id")
    private Module module;

    @Column(nullable = false)
    private short yearOfStudy;
    @Column(nullable = false)
    private short semesterNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    /**
     * b320: this curriculum's credits for the module when NACTVET gives the programme different credits from the module catalogue
     * (a cross-cutting module can carry different credits in different programmes); null = the catalogue's credits.
     */
    @Column(precision = 4, scale = 1)
    private java.math.BigDecimal credits;

    /** The credits the module carries in this curriculum: its own, else the catalogue's. */
    public java.math.BigDecimal effectiveCredits() {
        return credits != null ? credits : module.getCredits();
    }
}
