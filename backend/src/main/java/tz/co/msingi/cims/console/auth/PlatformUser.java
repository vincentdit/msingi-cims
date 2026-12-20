package tz.co.msingi.cims.console.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/** A Msingi Technologies staff member who runs the platform. Belongs to no institution. */
@Getter
@Setter
@Entity
@Table(name = "platform_users")
public class PlatformUser {

    public enum Status { ACTIVE, LOCKED, DISABLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private String username;

    @Column(nullable = false)
    private String fullName;

    private String email;
    private String phone;

    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    private int failedLogins;
    private boolean mustChangePassword = true;
    private OffsetDateTime sessionsValidAfter;
    private OffsetDateTime lastLoginAt;
    // b376 (H-2): authenticator app, encrypted with cims.security.data-key; recovery codes as a JSON list of hashes
    private String mfaSecret;
    private String mfaPendingSecret;
    private OffsetDateTime mfaEnabledAt;
    private String mfaRecoveryCodes;
    private String createdByName;
    // b430: what they may do in the console, and which of Msingi's mails they receive
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PlatformRole platformRole = PlatformRole.ADMINISTRATOR;
    private boolean receivesBriefing = true;
    private boolean receivesAlerts = true;

    @Column(nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(nullable = false)
    private OffsetDateTime updatedAt;

    @Version
    private Long version;

    @PrePersist
    void onCreate() {
        createdAt = updatedAt = OffsetDateTime.now();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
