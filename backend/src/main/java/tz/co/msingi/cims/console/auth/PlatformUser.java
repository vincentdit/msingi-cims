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
    // b483: the person's other roles, comma-separated (platformRole is the widest)
    @Column(nullable = false)
    private String extraRoles = "";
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

    /** b483: every role the person holds, widest first. */
    public java.util.List<PlatformRole> roles() {
        java.util.EnumSet<PlatformRole> set = java.util.EnumSet.of(platformRole);
        if (extraRoles != null && !extraRoles.isBlank()) {
            for (String r : extraRoles.split(",")) set.add(PlatformRole.valueOf(r.trim()));
        }
        return java.util.List.copyOf(set);
    }

    /** b483: sets the roles: an administrator holds that role alone, and Viewer is dropped when another role covers it. */
    public void setRoles(java.util.Collection<PlatformRole> wanted) {
        java.util.EnumSet<PlatformRole> set = wanted == null || wanted.isEmpty() ? java.util.EnumSet.of(PlatformRole.VIEWER) : java.util.EnumSet.copyOf(wanted);
        if (set.contains(PlatformRole.ADMINISTRATOR)) set = java.util.EnumSet.of(PlatformRole.ADMINISTRATOR);
        if (set.size() > 1) set.remove(PlatformRole.VIEWER);
        java.util.List<PlatformRole> list = java.util.List.copyOf(set);
        platformRole = list.get(0);
        extraRoles = String.join(",", list.subList(1, list.size()).stream().map(Enum::name).toList());
    }

    /** b483: the authorities of all the person's roles, for the token. */
    public java.util.List<String> authorities() {
        return roles().stream().flatMap(r -> r.authorities().stream()).distinct().toList();
    }

    /** b483: the roles as words, for example "Support + Finance". */
    public String rolesLabel() {
        return String.join(" + ", roles().stream().map(PlatformRole::label).toList());
    }
}
