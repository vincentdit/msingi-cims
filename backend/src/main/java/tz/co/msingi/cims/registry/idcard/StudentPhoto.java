package tz.co.msingi.cims.registry.idcard;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import tz.co.msingi.cims.common.BaseEntity;

/** A student's passport-style photo, used on their ID card. */
@Getter
@Setter
@Entity
@Table(name = "student_photos")
public class StudentPhoto extends BaseEntity {

    @Column(nullable = false, unique = true)
    private Long studentId;

    @Column(nullable = false)
    private String contentType;

    @Column(nullable = false)
    private byte[] data;

    @Column(nullable = false)
    private int sizeBytes;

    @Column(nullable = false)
    private String uploadedByName;

    /** b188: PENDING until Registry has seen the student in person; a VERIFIED photo is locked; a REJECTED one is replaced by a new one. */
    @Column(nullable = false)
    private String status = "PENDING";

    /** STAFF or STUDENT (uploaded on the student portal). */
    @Column(nullable = false)
    private String uploadedBy = "STAFF";

    private String verifiedByName;

    private java.time.OffsetDateTime verifiedAt;

    /** Why Registry did not accept the photo, or why a verified photo was unlocked. */
    private String reviewNote;

    public boolean isVerified() {
        return "VERIFIED".equals(status);
    }
}
