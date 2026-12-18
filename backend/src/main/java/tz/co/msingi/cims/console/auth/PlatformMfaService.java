package tz.co.msingi.cims.console.auth;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tz.co.msingi.cims.common.document.QrCodes;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.MfaSetup;
import tz.co.msingi.cims.console.auth.PlatformAuthDtos.MfaStatus;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;
import tz.co.msingi.cims.platform.security.mfa.Totp;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * b376 (security assessment H-2): the authenticator app of Msingi platform accounts. The platform console manages every
 * college and Msingi's billing, so a password alone does not open it: every platform account signs in with a 6-digit code
 * from an authenticator app (or one of its ten single-use recovery codes). An account without an app sets one up at its next
 * sign-in and can do nothing else until it has. It works like the institution staff's MFA (same TOTP, same encryption of the
 * secret with cims.security.data-key), with its own signed challenge so an institution challenge never opens the console.
 */
@lombok.extern.slf4j.Slf4j
@Service
public class PlatformMfaService {

    private static final long CHALLENGE_SECONDS = 300;
    private static final String ISSUER = "Msingi CIMS console";

    private final SecretCipher cipher;
    private final PasswordEncoder encoder;
    private final ObjectMapper mapper;
    private final PlatformUserRepository users;
    private final boolean required;
    private final SecureRandom random = new SecureRandom();

    public PlatformMfaService(SecretCipher cipher, PasswordEncoder encoder, ObjectMapper mapper, PlatformUserRepository users,
                              @Value("${cims.security.platform-mfa-required:true}") boolean required) {
        this.cipher = cipher;
        this.encoder = encoder;
        this.mapper = mapper;
        this.users = users;
        this.required = required;
    }

    /** Whether platform accounts must use an authenticator app (always in production: ProductionGuard refuses it off). */
    public boolean required() {
        return required;
    }

    public static boolean enabled(PlatformUser u) {
        return u.getMfaEnabledAt() != null && u.getMfaSecret() != null;
    }

    /** The account has to set an app up before it may use the console. */
    public boolean setupRequired(PlatformUser u) {
        return required && !enabled(u);
    }

    // ------------------------------------------------------------------ the second step of a sign-in

    public String challenge(PlatformUser u) {
        String v = u.getId() + "." + (Instant.now().getEpochSecond() + CHALLENGE_SECONDS);
        return v + "." + cipher.sign("platform-mfa:" + v);
    }

    PlatformUser fromChallenge(String challenge) {
        String[] p = challenge == null ? new String[0] : challenge.split("\\.");
        boolean valid;
        try {
            valid = p.length == 3 && cipher.sign("platform-mfa:" + p[0] + "." + p[1]).equals(p[2]) && Long.parseLong(p[1]) >= Instant.now().getEpochSecond();
        } catch (NumberFormatException e) {
            valid = false;
        }
        if (!valid) throw new BusinessRuleException("MFA_CHALLENGE_EXPIRED", "The sign-in has expired. Sign in again.");
        PlatformUser u = users.findById(Long.parseLong(p[0])).orElseThrow(() -> new BadCredentialsException("Invalid sign-in"));
        if (u.getStatus() != PlatformUser.Status.ACTIVE) throw new BadCredentialsException("Invalid sign-in");
        return u;
    }

    /** An authenticator code, or a recovery code (used up). Returns how the person proved it, or null when neither is right. */
    String check(PlatformUser u, String code) {
        String c = code == null ? "" : code.trim().replace(" ", "");
        if (enabled(u) && Totp.verify(cipher.decrypt(u.getMfaSecret()), c, Instant.now())) return "authenticator";
        if (enabled(u) && c.matches("[A-Za-z0-9]{4}-?[A-Za-z0-9]{4}") && useRecoveryCode(u, c)) return "recovery code";
        return null;
    }

    // ------------------------------------------------------------------ the signed-in person's own app

    MfaStatus status(PlatformUser u) {
        return new MfaStatus(enabled(u), u.getMfaEnabledAt(), required, recovery(u).size());
    }

    MfaSetup setup(PlatformUser u) {
        String secret = Totp.newSecret();
        u.setMfaPendingSecret(cipher.encrypt(secret));
        String uri = Totp.uri(ISSUER, u.getUsername(), secret);
        return new MfaSetup(secret, uri, "data:image/png;base64," + Base64.getEncoder().encodeToString(QrCodes.png(uri, 240)));
    }

    /** Turns the app on once its first code is right; returns the ten recovery codes, shown once. */
    List<String> enable(PlatformUser u, String code) {
        if (u.getMfaPendingSecret() == null) throw new BusinessRuleException("MFA_NOT_STARTED", "Start the set-up first");
        String secret = cipher.decrypt(u.getMfaPendingSecret());
        if (!Totp.verify(secret, code == null ? "" : code.trim(), Instant.now())) {
            throw new BusinessRuleException("MFA_CODE_WRONG", "The code is not right. Check the time on your phone and try the current code.");
        }
        u.setMfaSecret(u.getMfaPendingSecret());
        u.setMfaPendingSecret(null);
        u.setMfaEnabledAt(OffsetDateTime.now());
        return newRecoveryCodes(u);
    }

    List<String> renewRecoveryCodes(PlatformUser u, String password) {
        if (!encoder.matches(password == null ? "" : password, u.getPasswordHash())) {
            throw new BusinessRuleException("WRONG_PASSWORD", "The password is not right");
        }
        if (!enabled(u)) throw new BusinessRuleException("MFA_NOT_ENABLED", "Set up the authenticator first");
        return newRecoveryCodes(u);
    }

    static void clear(PlatformUser u) {
        u.setMfaSecret(null);
        u.setMfaPendingSecret(null);
        u.setMfaEnabledAt(null);
        u.setMfaRecoveryCodes(null);
    }

    private List<String> newRecoveryCodes(PlatformUser u) {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        List<String> codes = new ArrayList<>(), hashes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < 8; j++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
            codes.add(sb.substring(0, 4) + "-" + sb.substring(4));
            hashes.add(encoder.encode(sb.toString()));
        }
        u.setMfaRecoveryCodes(json(hashes));
        return codes;
    }

    private boolean useRecoveryCode(PlatformUser u, String code) {
        List<String> hashes = recovery(u);
        String c = code.replace("-", "").toUpperCase();
        for (String h : hashes) {
            if (encoder.matches(c, h)) {
                List<String> left = new ArrayList<>(hashes);
                left.remove(h);
                u.setMfaRecoveryCodes(json(left));
                return true;
            }
        }
        return false;
    }

    private List<String> recovery(PlatformUser u) {
        if (u.getMfaRecoveryCodes() == null) return List.of();
        try {
            return mapper.readValue(u.getMfaRecoveryCodes(), new TypeReference<List<String>>() { });
        } catch (Exception e) {
            log.warn("Stored two-step recovery codes of a Msingi user could not be read: {}", e.toString());   // b408 (R-13)
            return List.of();
        }
    }

    private String json(List<String> l) {
        try {
            return mapper.writeValueAsString(l);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
