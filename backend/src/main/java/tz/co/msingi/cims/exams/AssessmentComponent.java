package tz.co.msingi.cims.exams;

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

import java.math.BigDecimal;

/** A part of the assessment plan: a CA item (test, assignment, practical) or the semester examination, with its weight. */
@Getter
@Setter
@Entity
@Table(name = "assessment_components")
public class AssessmentComponent extends TenantScopedEntity {

    public enum Category { CA, SE }

    /**
     * b207: the type of assessment (Examination Guidelines for Health Training Institutions, 2.3). Theory tests or papers, assignments and
     * project work make up the module's theory component; oral, practical (OSPE), clinical (OSCE) and field work its practical component.
     */
    public enum Kind {
        THEORY, ORAL, PRACTICAL, CLINICAL, ASSIGNMENT, PROJECT, FIELD_WORK;

        public boolean practical() {
            return this == ORAL || this == PRACTICAL || this == CLINICAL || this == FIELD_WORK;
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "offering_id")
    private ModuleOffering offering;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    /** How much of the 100 marks this component carries. */
    @Column(nullable = false)
    private BigDecimal weight;

    /** What the component is marked out of (scaled to the weight). */
    @Column(nullable = false)
    private BigDecimal maxScore = new BigDecimal("100");

    @Column(nullable = false)
    private short sortOrder;

    /** Marks entry for this item only, when set (FR-EXM-02); otherwise the semester's window applies. */
    private java.time.LocalDate entryOpens;

    private java.time.LocalDate entryCloses;

    /** b203: the least mark (out of maxScore) a student should get on this item; below it is flagged. */
    private BigDecimal passMark;

    /** b203: the Almanac entry whose dates are this item's marks entry window (copied into entryOpens/entryCloses). */
    private Long calendarEventId;

    /** b207: the type of assessment; none for plans made before it. */
    @Enumerated(EnumType.STRING)
    private Kind kind;

    /** Whether the component counts in the practical component (else the theory component). */
    public boolean practical() {
        return kind != null && kind.practical();
    }
}
