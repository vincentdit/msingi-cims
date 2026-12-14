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
        THEORY, ORAL, PRACTICAL, CLINICAL, ASSIGNMENT, PROJECT, FIELD_WORK, LOGBOOK;

        public boolean practical() {
            return this == ORAL || this == PRACTICAL || this == CLINICAL || this == FIELD_WORK || this == LOGBOOK;
        }

        /** NACTVET's item code stem for the type (the number follows in Roman numerals: WR I, WR II). */
        public String codeStem() {
            return switch (this) {
                case THEORY -> "WR";
                case ASSIGNMENT -> "Assgm";
                case PRACTICAL -> "PR";
                case CLINICAL -> "CL";
                case ORAL -> "OR";
                case PROJECT -> "PRJ";
                case FIELD_WORK -> "FR";
                case LOGBOOK -> "LB";
            };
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

    /** The least mark (out of maxScore) a student must get on this component to pass the module: 50% of it (b212). */
    private BigDecimal passMark;

    /** The type of assessment (b207). */
    @Enumerated(EnumType.STRING)
    private Kind kind;

    /** b213: NACTVET's item code, as on Form 2: WR I, WR II, Assgm I, PR I ... */
    private String code;

    /** b213: the teaching week it is planned for (CA), counted from the start of the semester. */
    private Short plannedWeek;

    /** b214: the least number of items the curriculum's assessment plan asks for in this component's group (e.g. two theory tests). */
    private Short groupMin;

    /** b371: the name of the group the college gave it (Seminar presentation), when it is not its type's own group. */
    private String groupName;

    /** b214: the paper's structure: duration, OSPE/OSCE stations, and its sections ([{label, type, questions, marks}]). */
    private Short paperMinutes;
    private Short paperStations;
    private BigDecimal paperStationMinutes;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    private java.util.List<java.util.Map<String, Object>> paperSections;

    /** Whether the component counts in the practical component (else the theory component). */
    public boolean practical() {
        return kind != null && kind.practical();
    }
}
