package tz.co.msingi.cims.registry;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.academic.domain.Intake;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.BaseEntity;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The student master record (BR-09): created from the accepted application, reused by every office. */
@Getter
@Setter
@Entity
@Table(name = "students")
public class Student extends BaseEntity {

    public enum Status { ADMITTED, ACTIVE, POSTPONED, SUSPENDED, DISCONTINUED, WITHDRAWN, DECEASED, COMPLETED, GRADUATED }

    private Long applicantId;
    private Long applicationId;
    private Long userId;

    /** Never changes once assigned (enforced by a database trigger, BRU-06). */
    @Column(nullable = false, updatable = false)
    private String registrationNo;

    @Column(nullable = false)
    private String firstName;
    private String middleName;
    @Column(nullable = false)
    private String surname;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(1)")
    private String sex;

    @Column(nullable = false)
    private LocalDate dateOfBirth;
    @Column(nullable = false)
    private String nationality;
    /** Optional since V81: a student brought in from NACTVET's list may have none yet. */
    private String phone;
    private String email;
    private String region;
    private String district;
    private String postalAddress;
    private String disability;
    private String nextOfKinName;
    private String nextOfKinPhone;
    private String nextOfKinRelation;
    private String ward;
    private String street;
    private String nextOfKinEmail;
    private String nextOfKinAddress;
    private String nextOfKinRegion;
    private String nextOfKinDistrict;
    private String nextOfKinWard;
    private String nextOfKinStreet;
    private String primarySchool;
    private String primarySchoolCode;
    private String olevelSchool;
    private String alevelSchool;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "programme_id")
    private Programme programme;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "entry_academic_year_id")
    private AcademicYear entryAcademicYear;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "intake_id")
    private Intake intake;

    @Column(nullable = false)
    private short yearOfStudy = 1;

    /** Campus the student studies at (null = the main campus); changed only by an approved transfer (FR-REG-05). */
    private Long campusId;

    /** Fee category (regular, evening, …) when the institution prices categories separately (FR-FIN-01). */
    private Long studentCategoryId;

    /** The curriculum version the student follows (set at the first semester registration, then kept). */
    private Long curriculumId;

    private String nactvetVerificationNo;
    /** The student's registration number at NACTVET (e.g. NS9999/0024/2021); used in every call to NACTVET when known. */
    private String nactvetRegNo;
    /**
     * b472: a person keeps one NACTVET number through every NTA level; CIMS keeps it on the latest record, and an earlier level's record
     * keeps it here (b289). Written only by the import, read for lists, search and calls to NACTVET about that level.
     */
    @Column(name = "earlier_nactvet_reg_no", insertable = false, updatable = false)
    private String earlierNactvetRegNo;

    /** b472: the person's NACTVET number, whether this record holds it now or as an earlier level. */
    public String personNactvetRegNo() {
        return nactvetRegNo != null && !nactvetRegNo.isBlank() ? nactvetRegNo : earlierNactvetRegNo;
    }

    /** b282: whether a NIN is recorded (UNVERIFIED, VALID, …); written only by NinService, read here for lists and filters. */
    @Column(name = "nin_status", insertable = false, updatable = false)
    private String ninStatus;
    /** NECTA's PREM number, from the applicant's CSEE results. */
    private String premNumber;
    private String admissionLetterNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ADMITTED;

    /** The number NACTVET knows the student by: its own registration number when known, else the institution's. */
    public String nactvetNumber() {
        String n = personNactvetRegNo();
        return n != null && !n.isBlank() ? n : registrationNo;
    }

    @Column(nullable = false)
    private OffsetDateTime admittedAt;
    @Column(nullable = false)
    private String admittedByName;

    public String fullName() {
        return Stream.of(firstName, middleName, surname).filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" "));
    }
}
