package tz.co.msingi.cims.console.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.IssuedPassword;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.PlatformUserRequest;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.PlatformUserUpdate;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.PlatformUserView;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.ProfileUpdate;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.RoleView;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.SessionGuard;
import tz.co.msingi.cims.platform.users.StaffUserService;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Msingi platform staff accounts: added with a temporary password, reset, disabled and enabled by a platform administrator.
 * b430: each has a role (Administrator, Support, Finance, Viewer); an administrator edits their details, role and mails,
 * unlocks them and ends their sessions; each person edits their own details and mails. There is always at least one active
 * administrator, and nobody changes their own role.
 */
@Service
@RequiredArgsConstructor
public class PlatformUserService {

    private final PlatformUserRepository users;
    private final PasswordEncoder encoder;
    private final PlatformAuditService audit;
    private final SessionGuard guard;

    @Transactional(readOnly = true)
    public List<PlatformUserView> list() {
        return users.findAllByOrderByFullNameAsc().stream().map(PlatformUserService::view).toList();
    }

    public List<RoleView> roles() {
        return Arrays.stream(PlatformRole.values()).map(r -> new RoleView(r.name(), r.label(), r.description())).toList();
    }

    @Transactional
    public IssuedPassword create(PlatformUserRequest req) {
        String username = req.username().trim().toLowerCase(Locale.ROOT);
        if (users.existsByUsernameIgnoreCase(username)) {
            throw new BusinessRuleException("USERNAME_TAKEN", "The username " + username + " is already in use.");
        }
        PlatformUser u = new PlatformUser();
        u.setUsername(username);
        u.setFullName(req.fullName().strip());
        u.setEmail(blank(req.email()));
        u.setPhone(blank(req.phone()));
        // b430: a new account gets the least it needs unless the administrator chooses otherwise
        u.setRoles(wanted(req.roles(), req.role()));
        u.setReceivesBriefing(req.receivesBriefing() == null || req.receivesBriefing());
        u.setReceivesAlerts(req.receivesAlerts() == null || req.receivesAlerts());
        u.setCreatedByName(CurrentUser.platformName());
        String temporary = StaffUserService.temporaryPassword();
        u.setPasswordHash(encoder.encode(temporary));
        u.setMustChangePassword(true);
        users.saveAndFlush(u);
        audit.record("PLATFORM_USER_CREATED", null, "PlatformUser", u.getId(), Map.of("username", username, "role", String.join(",", u.roles().stream().map(Enum::name).toList())));
        return new IssuedPassword(view(u), temporary);
    }

    /** b430: an administrator changes a person's details, role and mails. A new role ends their sessions. */
    @Transactional
    public PlatformUserView update(Long id, PlatformUserUpdate req) {
        PlatformUser u = user(id);
        List<PlatformRole> before = u.roles();
        List<PlatformRole> asked = wanted(req.roles(), req.role());
        PlatformUser probe = new PlatformUser();
        probe.setRoles(asked.isEmpty() ? before : asked);     // no role sent: the roles stay as they are
        List<PlatformRole> next = probe.roles();
        Map<String, Object> changed = new LinkedHashMap<>();
        if (!next.equals(before)) {
            if (isSelf(u)) throw new BusinessRuleException("OWN_ROLE", "Another platform administrator must change your roles.");
            if (before.contains(PlatformRole.ADMINISTRATOR) && !next.contains(PlatformRole.ADMINISTRATOR)
                    && u.getStatus() == PlatformUser.Status.ACTIVE && otherAdministrators(u) == 0) {
                throw new BusinessRuleException("LAST_ADMIN", "This is the only active platform administrator. Make someone else an administrator first.");
            }
            changed.put("role", names(before) + " → " + names(next));
            u.setRoles(next);
        }
        details(u, req.fullName(), req.email(), req.phone(), req.receivesBriefing(), req.receivesAlerts(), changed);
        if (changed.isEmpty()) return view(u);
        users.saveAndFlush(u);
        if (changed.containsKey("role")) endSessions(u);
        else guard.evictPlatform(u.getId());
        changed.put("username", u.getUsername());
        audit.record("PLATFORM_USER_UPDATED", null, "PlatformUser", u.getId(), changed);
        return view(u);
    }

    @Transactional(readOnly = true)
    public PlatformUserView profile() {
        return view(current());
    }

    /** b430: a person's own name, e-mail, phone and mails. Their role is not theirs to change. */
    @Transactional
    public PlatformUserView updateProfile(ProfileUpdate req) {
        PlatformUser u = current();
        Map<String, Object> changed = new LinkedHashMap<>();
        details(u, req.fullName(), req.email(), req.phone(), req.receivesBriefing(), req.receivesAlerts(), changed);
        if (changed.isEmpty()) return view(u);
        users.saveAndFlush(u);
        audit.record("PLATFORM_PROFILE_UPDATED", null, "PlatformUser", u.getId(), changed);
        return view(u);
    }

    @Transactional
    public IssuedPassword resetPassword(Long id) {
        PlatformUser u = user(id);
        if (isSelf(u)) throw new BusinessRuleException("OWN_PASSWORD", "Change your own password from your account, not here.");
        String temporary = StaffUserService.temporaryPassword();
        u.setPasswordHash(encoder.encode(temporary));
        u.setMustChangePassword(true);
        u.setFailedLogins(0);
        if (u.getStatus() == PlatformUser.Status.LOCKED) u.setStatus(PlatformUser.Status.ACTIVE);
        endSessions(u);
        audit.record("PLATFORM_USER_PASSWORD_RESET", null, "PlatformUser", u.getId(), Map.of("username", u.getUsername()));
        return new IssuedPassword(view(u), temporary);
    }

    /** b430: a locked account (too many wrong passwords or codes) signs in again with its own password. */
    @Transactional
    public PlatformUserView unlock(Long id) {
        PlatformUser u = user(id);
        if (u.getStatus() != PlatformUser.Status.LOCKED) {
            throw new BusinessRuleException("NOT_LOCKED", "This account is not locked.");
        }
        u.setStatus(PlatformUser.Status.ACTIVE);
        u.setFailedLogins(0);
        users.saveAndFlush(u);
        guard.evictPlatform(u.getId());
        audit.record("PLATFORM_USER_UNLOCKED", null, "PlatformUser", u.getId(), Map.of("username", u.getUsername()));
        return view(u);
    }

    /** b430: ends every session of the person now (a lost laptop, a shared computer); they sign in again. */
    @Transactional
    public PlatformUserView signOut(Long id) {
        PlatformUser u = user(id);
        if (isSelf(u)) throw new BusinessRuleException("OWN_ACCOUNT", "Sign out from the menu instead.");
        endSessions(u);
        audit.record("PLATFORM_USER_SIGNED_OUT", null, "PlatformUser", u.getId(), Map.of("username", u.getUsername()));
        return view(u);
    }

    @Transactional
    public PlatformUserView disable(Long id) {
        PlatformUser u = user(id);
        if (isSelf(u)) throw new BusinessRuleException("OWN_ACCOUNT", "You cannot disable your own account.");
        if (u.getPlatformRole() == PlatformRole.ADMINISTRATOR && otherAdministrators(u) == 0) {
            throw new BusinessRuleException("LAST_ADMIN", "This is the only active platform administrator.");
        }
        u.setStatus(PlatformUser.Status.DISABLED);
        endSessions(u);
        audit.record("PLATFORM_USER_DISABLED", null, "PlatformUser", u.getId(), Map.of("username", u.getUsername()));
        return view(u);
    }

    @Transactional
    public PlatformUserView enable(Long id) {
        PlatformUser u = user(id);
        u.setStatus(PlatformUser.Status.ACTIVE);
        u.setFailedLogins(0);
        guard.evictPlatform(u.getId());
        audit.record("PLATFORM_USER_ENABLED", null, "PlatformUser", u.getId(), Map.of("username", u.getUsername()));
        return view(u);
    }

    /**
     * b376 (H-2): another platform administrator clears a colleague's authenticator (a lost phone). They set a new one up at
     * their next sign-in, and their sessions end now.
     */
    @Transactional
    public PlatformUserView resetMfa(Long id) {
        PlatformUser u = user(id);
        if (isSelf(u)) throw new BusinessRuleException("OWN_ACCOUNT", "Another platform administrator must reset your authenticator.");
        PlatformMfaService.clear(u);
        endSessions(u);
        audit.record("PLATFORM_USER_MFA_RESET", null, "PlatformUser", u.getId(), Map.of("username", u.getUsername()));
        return view(u);
    }

    /** b430: what the person did in the console, newest first, with an optional word to look for. */
    @Transactional(readOnly = true)
    public PlatformAuditService.EntryPage activity(Long id, String q, int page, int size) {
        PlatformUser u = user(id);
        return audit.page(null, null, u.getId(), q, page, size);
    }

    @Transactional(readOnly = true)
    public PlatformAuditService.EntryPage ownActivity(String q, int page, int size) {
        return audit.page(null, null, current().getId(), q, page, size);
    }

    private void details(PlatformUser u, String fullName, String email, String phone, boolean briefing, boolean alerts, Map<String, Object> changed) {
        String name = fullName.strip(), mail = blank(email), tel = blank(phone);
        if (!name.equals(u.getFullName())) { changed.put("fullName", name); u.setFullName(name); }
        if (!Objects.equals(mail, u.getEmail())) { changed.put("email", mail == null ? "(removed)" : mail); u.setEmail(mail); }
        if (!Objects.equals(tel, u.getPhone())) { changed.put("phone", tel == null ? "(removed)" : tel); u.setPhone(tel); }
        if (briefing != u.isReceivesBriefing()) { changed.put("receivesBriefing", briefing); u.setReceivesBriefing(briefing); }
        if (alerts != u.isReceivesAlerts()) { changed.put("receivesAlerts", alerts); u.setReceivesAlerts(alerts); }
    }

    private long otherAdministrators(PlatformUser u) {
        return users.findAll().stream().filter(o -> !o.getId().equals(u.getId()) && o.getStatus() == PlatformUser.Status.ACTIVE
                && o.getPlatformRole() == PlatformRole.ADMINISTRATOR).count();
    }

    private void endSessions(PlatformUser u) {
        u.setSessionsValidAfter(OffsetDateTime.now().truncatedTo(ChronoUnit.MILLIS));
        users.saveAndFlush(u);
        guard.evictPlatform(u.getId());
    }

    private PlatformUser user(Long id) {
        return users.findById(id).orElseThrow(() -> new NotFoundException("Platform account not found"));
    }

    private PlatformUser current() {
        return user(CurrentUser.platformId().orElseThrow(() -> new NotFoundException("Platform account not found")));
    }

    /** b483: the roles asked for: the list when given, else the single role (older callers), else Viewer. */
    private static List<PlatformRole> wanted(List<String> roles, String role) {
        List<String> codes = roles != null && !roles.isEmpty() ? roles : role == null || role.isBlank() ? List.of() : List.of(role);
        return codes.stream().map(PlatformUserService::role).distinct().toList();
    }

    private static String names(List<PlatformRole> roles) {
        return String.join(",", roles.stream().map(Enum::name).toList());
    }

    private static PlatformRole role(String code) {
        try {
            return PlatformRole.valueOf(code.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new BusinessRuleException("UNKNOWN_ROLE", "Choose Administrator, Support, Finance or Viewer.");
        }
    }

    private static boolean isSelf(PlatformUser u) {
        return Objects.equals(CurrentUser.platformId().orElse(null), u.getId());
    }

    static PlatformUserView view(PlatformUser u) {
        return new PlatformUserView(u.getId(), u.getUsername(), u.getFullName(), u.getEmail(), u.getPhone(), u.getStatus().name(),
                u.isMustChangePassword(), u.getLastLoginAt(), u.getCreatedByName(), u.getCreatedAt(), isSelf(u),
                u.getMfaEnabledAt() != null && u.getMfaSecret() != null, u.getPlatformRole().name(), u.rolesLabel(),
                u.isReceivesBriefing(), u.isReceivesAlerts(), u.getFailedLogins(), u.getUpdatedAt(), u.roles().stream().map(Enum::name).toList());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
