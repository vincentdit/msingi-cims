package tz.co.msingi.cims.platform.branding;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantLookupService;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * How CIMS looks for the institution, set by its administrator (b84): its main and accent colours (the menus, buttons, letters, receipts,
 * certificates and the installed app all use them) and its sign-in pages: a title, a message for staff and students (a notice, say),
 * and the background (the institution's colour, the campus photo, or CIMS's dark blue). Kept with the institution's branding, which the
 * public institution endpoint already gives every page.
 */
@Service
@RequiredArgsConstructor
public class InstitutionAppearanceService {

    static final Pattern HEX = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    public static final String DEFAULT_PRIMARY = "#1F4E8C";
    public static final String DEFAULT_ACCENT = "#12715B";

    private final TenantRepository tenants;
    private final TenantLookupService lookup;
    private final AuditService audit;

    /** background: COLOUR (the institution's main colour), PHOTO (the campus photo) or PLAIN (CIMS's dark blue). */
    public record Appearance(String primaryColor, String accentColor, String signInTitle, String signInMessage, String signInBackground) {
    }

    @Transactional(readOnly = true)
    public Appearance get() {
        Map<String, Object> b = tenant().getBranding();
        return new Appearance(colour(b, "primaryColor", DEFAULT_PRIMARY), colour(b, "accentColor", DEFAULT_ACCENT), InstitutionProfileService.str(b, "signInTitle"),
                InstitutionProfileService.str(b, "signInMessage"), b.get("signInBackground") instanceof String s ? s : "PLAIN");
    }

    @Transactional
    public Appearance save(Appearance a) {
        Tenant t = tenant();
        String primary = hex(a.primaryColor(), "main");
        String accent = hex(a.accentColor(), "accent");
        // white writing sits on the main colour (menus, buttons): it must stay readable
        if (contrast(primary, "#FFFFFF") < 4.5) {
            throw new BusinessRuleException("COLOUR_TOO_LIGHT", "White writing on " + primary + " would be hard to read. Choose a darker main colour.");
        }
        if (contrast(accent, "#FFFFFF") < 3.0) {
            throw new BusinessRuleException("ACCENT_TOO_LIGHT", "The accent colour " + accent + " is too light to stand out on white. Choose a darker one.");
        }
        String title = trim(a.signInTitle(), 60, "title");
        String message = trim(a.signInMessage(), 300, "message");
        String background = a.signInBackground() == null ? "PLAIN" : a.signInBackground().trim().toUpperCase(Locale.ROOT);
        if (!background.matches("PLAIN|COLOUR|PHOTO")) throw new BusinessRuleException("INVALID_BACKGROUND", "Choose the sign-in background: plain, colour or campus photo");
        Map<String, Object> b = new HashMap<>(t.getBranding());
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("primaryColor", b.get("primaryColor"));
        before.put("accentColor", b.get("accentColor"));
        b.put("primaryColor", primary);
        b.put("accentColor", accent);
        put(b, "signInTitle", title);
        put(b, "signInMessage", message);
        b.put("signInBackground", background);
        t.setBranding(b);
        tenants.saveAndFlush(t);
        lookup.evictAll();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("primaryColor", primary);
        d.put("accentColor", accent);
        d.put("before", before.toString());
        d.put("signInBackground", background);
        audit.record("INSTITUTION_APPEARANCE_CHANGED", "Tenant", t.getId(), d);
        return get();
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private static String colour(Map<String, Object> b, String k, String fallback) {
        return b.get(k) instanceof String s && HEX.matcher(s).matches() ? s.toUpperCase(Locale.ROOT) : fallback;
    }

    private static String hex(String v, String what) {
        String c = v == null ? "" : v.trim();
        if (!c.startsWith("#")) c = "#" + c;
        if (!HEX.matcher(c).matches()) throw new BusinessRuleException("INVALID_COLOUR", "The " + what + " colour must look like #1F4E8C.");
        return c.toUpperCase(Locale.ROOT);
    }

    private static String trim(String v, int max, String what) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim().replaceAll("[\\r\\n]+", " ");
        if (s.length() > max) throw new BusinessRuleException("TOO_LONG", "Keep the sign-in " + what + " under " + max + " characters.");
        return s;
    }

    private static void put(Map<String, Object> b, String k, String v) {
        if (v == null) b.remove(k); else b.put(k, v);
    }

    /** WCAG contrast ratio between two #RRGGBB colours. */
    static double contrast(String a, String b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(String hex) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c[i] = v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }
}
