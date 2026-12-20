package tz.co.msingi.cims.console.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.ChangePasswordRequest;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.IssuedPassword;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.LoginRequest;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.Me;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.PlatformUserRequest;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.PlatformUserView;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.TokenResponse;

import java.util.List;

/** Sign-in and accounts of Msingi platform staff. */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
public class PlatformAuthController {

    static final String PLATFORM = PlatformAccess.ADMIN;

    private final PlatformAuthService auth;
    private final PlatformUserService users;

    @Operation(summary = "Sign in to the platform console (Msingi staff)")
    @PostMapping("/api/platform/auth/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest req) {
        return auth.login(req.username(), req.password());
    }

    @Operation(summary = "Second step of a platform sign-in: the authenticator or a recovery code (b376)")
    @PostMapping("/api/platform/auth/mfa/verify")
    public TokenResponse verify(@Valid @RequestBody PlatformAuthDtos.MfaCodeRequest req) {
        return auth.completeSignIn(req.challenge(), req.code());
    }

    @GetMapping("/api/platform/auth/mfa")
    @PreAuthorize(PlatformAccess.ANY)
    public PlatformAuthDtos.MfaStatus mfa() {
        return auth.mfaStatus();
    }

    @PostMapping("/api/platform/auth/mfa/setup")
    @PreAuthorize(PlatformAccess.ANY)
    public PlatformAuthDtos.MfaSetup mfaSetup() {
        return auth.mfaSetup();
    }

    @PostMapping("/api/platform/auth/mfa/enable")
    @PreAuthorize(PlatformAccess.ANY)
    public PlatformAuthDtos.MfaEnabled mfaEnable(@Valid @RequestBody PlatformAuthDtos.OwnCodeRequest req) {
        return auth.mfaEnable(req.code());
    }

    @PostMapping("/api/platform/auth/mfa/recovery-codes")
    @PreAuthorize(PlatformAccess.ANY)
    public List<String> mfaRecoveryCodes(@Valid @RequestBody PlatformAuthDtos.PasswordRequest req) {
        return auth.mfaRecoveryCodes(req.password());
    }

    @PostMapping("/api/platform/users/{id}/mfa/reset")
    @PreAuthorize(PLATFORM)
    public PlatformUserView resetMfa(@PathVariable Long id) {
        return users.resetMfa(id);
    }

    @GetMapping("/api/platform/auth/me")
    @PreAuthorize(PlatformAccess.ANY)
    public Me me() {
        return auth.me();
    }

    @PostMapping("/api/platform/auth/password")
    @PreAuthorize(PlatformAccess.ANY)
    public TokenResponse changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        return auth.changePassword(req.currentPassword(), req.newPassword());
    }

    @GetMapping("/api/platform/users")
    @PreAuthorize(PLATFORM)
    public List<PlatformUserView> list() {
        return users.list();
    }

    @PostMapping("/api/platform/users")
    @PreAuthorize(PLATFORM)
    public IssuedPassword create(@Valid @RequestBody PlatformUserRequest req) {
        return users.create(req);
    }

    @PostMapping("/api/platform/users/{id}/reset-password")
    @PreAuthorize(PLATFORM)
    public IssuedPassword reset(@PathVariable Long id) {
        return users.resetPassword(id);
    }

    @PostMapping("/api/platform/users/{id}/disable")
    @PreAuthorize(PLATFORM)
    public PlatformUserView disable(@PathVariable Long id) {
        return users.disable(id);
    }

    @PostMapping("/api/platform/users/{id}/enable")
    @PreAuthorize(PLATFORM)
    public PlatformUserView enable(@PathVariable Long id) {
        return users.enable(id);
    }

    // ---- b430: roles, editing, unlocking, ending sessions, activity, own profile

    @GetMapping("/api/platform/users/roles")
    @PreAuthorize(PlatformAccess.ANY)
    public List<PlatformAuthDtos.RoleView> roles() {
        return users.roles();
    }

    @PutMapping("/api/platform/users/{id}")
    @PreAuthorize(PLATFORM)
    public PlatformUserView update(@PathVariable Long id, @Valid @RequestBody PlatformAuthDtos.PlatformUserUpdate req) {
        return users.update(id, req);
    }

    @PostMapping("/api/platform/users/{id}/unlock")
    @PreAuthorize(PLATFORM)
    public PlatformUserView unlock(@PathVariable Long id) {
        return users.unlock(id);
    }

    @PostMapping("/api/platform/users/{id}/sign-out")
    @PreAuthorize(PLATFORM)
    public PlatformUserView signOut(@PathVariable Long id) {
        return users.signOut(id);
    }

    @GetMapping("/api/platform/users/{id}/activity")
    @PreAuthorize(PLATFORM)
    public PlatformAuditService.EntryPage activity(@PathVariable Long id, @RequestParam(required = false) String q,
                                                   @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return users.activity(id, q, page, size);
    }

    @GetMapping("/api/platform/auth/profile")
    @PreAuthorize(PlatformAccess.ANY)
    public PlatformUserView profile() {
        return users.profile();
    }

    @PutMapping("/api/platform/auth/profile")
    @PreAuthorize(PlatformAccess.ANY)
    public PlatformUserView updateProfile(@Valid @RequestBody PlatformAuthDtos.ProfileUpdate req) {
        return users.updateProfile(req);
    }

    @GetMapping("/api/platform/auth/activity")
    @PreAuthorize(PlatformAccess.ANY)
    public PlatformAuditService.EntryPage ownActivity(@RequestParam(required = false) String q,
                                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return users.ownActivity(q, page, size);
    }
}
