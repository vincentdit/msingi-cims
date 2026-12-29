package tz.co.msingi.cims.console.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tz.co.msingi.cims.admission.service.AdmissionDtos;

import java.time.OffsetDateTime;

public final class PlatformAuthDtos {

    private PlatformAuthDtos() {
    }

    public record LoginRequest(@NotBlank @Size(max = 60) String username, @NotBlank @Size(max = 200) String password) {
    }

    /** A sign-in: a token, or (b376, H-2) only the second-step challenge when the account has an authenticator app. */
    public record TokenResponse(String accessToken, String tokenType, long expiresIn, Me user, MfaChallenge mfa) {
        public TokenResponse(String accessToken, String tokenType, long expiresIn, Me user) {
            this(accessToken, tokenType, expiresIn, user, null);
        }
    }

    /** Signed, five-minute challenge to send back with the authenticator code. It opens nothing by itself. */
    public record MfaChallenge(String challenge) {
    }

    /** mfaSetupRequired: the account has no authenticator app yet and may only set one up (b376, H-2). */
    /** b430: role and the authorities it gives, so the console shows only what the person may use. */
    public record Me(Long id, String username, String fullName, boolean mustChangePassword, boolean mfaSetupRequired,
                     String role, java.util.List<String> authorities) {
    }

    public record MfaCodeRequest(@NotBlank @Size(max = 200) String challenge, @NotBlank @Size(max = 20) String code) {
    }

    public record OwnCodeRequest(@NotBlank @Size(max = 20) String code) {
    }

    public record PasswordRequest(@NotBlank @Size(max = 200) String password) {
    }

    public record MfaStatus(boolean enabled, OffsetDateTime enabledAt, boolean required, int recoveryCodesLeft) {
    }

    public record MfaSetup(String secret, String otpauthUri, String qrPng) {
    }

    public record MfaEnabled(java.util.List<String> recoveryCodes, TokenResponse token) {
    }

    public record ChangePasswordRequest(@NotBlank String currentPassword,
                                        @NotBlank @Pattern(regexp = AdmissionDtos.PASSWORD_RULE, message = AdmissionDtos.PASSWORD_MESSAGE) @tz.co.msingi.cims.platform.security.NotBreached String newPassword) {
    }

    /** role: ADMINISTRATOR, SUPPORT, FINANCE or VIEWER (b430); an empty role means VIEWER for a new account. */
    public record PlatformUserRequest(@NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "^[A-Za-z0-9._-]+$",
            message = "Use letters, digits, dot, dash or underscore") String username,
                                      @NotBlank @Size(max = 150) String fullName,
                                      @Email @Size(max = 120) String email,
                                      @Size(max = 20) String phone,
                                      String role, Boolean receivesBriefing, Boolean receivesAlerts, java.util.List<String> roles) {
        public PlatformUserRequest(String username, String fullName, String email, String phone) {
            this(username, fullName, email, phone, null, null, null, null);
        }
    }

    /** b430: an administrator changes another person's details, role and mails. */
    public record PlatformUserUpdate(@NotBlank @Size(max = 150) String fullName,
                                     @Email @Size(max = 120) String email,
                                     @Size(max = 20) String phone,
                                     String role, boolean receivesBriefing, boolean receivesAlerts, java.util.List<String> roles) {
    }

    /** b430: a person's own details and mails (not their role). */
    public record ProfileUpdate(@NotBlank @Size(max = 150) String fullName,
                                @Email @Size(max = 120) String email,
                                @Size(max = 20) String phone,
                                boolean receivesBriefing, boolean receivesAlerts) {
    }

    public record RoleView(String code, String label, String description) {
    }

    public record PlatformUserView(Long id, String username, String fullName, String email, String phone, String status,
                                   boolean mustChangePassword, OffsetDateTime lastLoginAt, String createdByName, OffsetDateTime createdAt,
                                   boolean self, boolean mfaEnabled, String role, String roleLabel, boolean receivesBriefing,
                                   boolean receivesAlerts, int failedLogins, OffsetDateTime updatedAt, java.util.List<String> roles) {
    }

    public record IssuedPassword(PlatformUserView user, String temporaryPassword) {
    }
}
