package tz.co.msingi.cims.platform.users;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.security.UserAccountRepository;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * b294: staff usernames follow one rule, firstname.lastname in small letters (Asha Juma Mrisho → asha.mrisho). When that is taken the
 * next free one of the same kind is offered: with the middle initial (asha.j.mrisho), with the middle name (asha.juma.mrisho), then
 * numbered (asha.mrisho2, asha.mrisho3 …). Titles (Mr, Dr …) are left out, accents are dropped, and only letters are kept.
 */
@Component
@RequiredArgsConstructor
public class Usernames {

    /** The rule: small letters and digits in two or more parts joined by dots. */
    public static final Pattern RULE = Pattern.compile("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*)+$");

    private static final Set<String> TITLES = Set.of("mr", "mrs", "ms", "miss", "dr", "prof", "eng", "rev", "fr", "sr", "hon", "mwl", "bi", "bw");

    private final UserAccountRepository users;

    public record Suggestion(String username, boolean followsRule, boolean taken, String suggested) {
    }

    /** The first free username for the name, following the rule; null when the name has no letters. */
    public String suggest(String fullName) {
        for (String c : candidates(fullName)) {
            if (!users.existsByUsernameIgnoreCase(c)) return c;
        }
        return null;
    }

    /** Checks a username typed by hand: whether it follows the rule and is free, and the suggestion for the name. */
    public Suggestion check(String fullName, String username) {
        String u = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String suggested = suggest(fullName);
        if (u.isEmpty()) return new Suggestion(suggested, suggested != null, false, suggested);
        return new Suggestion(u, RULE.matcher(u).matches(), users.existsByUsernameIgnoreCase(u), suggested);
    }

    /** The usernames to try for a name, in order. */
    static List<String> candidates(String fullName) {
        List<String> parts = parts(fullName);
        Set<String> out = new LinkedHashSet<>();
        if (parts.isEmpty()) return List.of();
        if (parts.size() == 1) {
            String only = parts.get(0);
            for (int i = 2; i < 100; i++) out.add(only + "." + i);
            return new ArrayList<>(out);
        }
        String first = parts.get(0), last = parts.get(parts.size() - 1);
        out.add(first + "." + last);
        for (String middle : parts.subList(1, parts.size() - 1)) out.add(first + "." + middle.charAt(0) + "." + last);
        for (String middle : parts.subList(1, parts.size() - 1)) out.add(first + "." + middle + "." + last);
        for (int i = 2; i < 100; i++) out.add(first + "." + last + i);
        return new ArrayList<>(out);
    }

    /** The name's words in small letters without accents, titles or anything but letters. */
    static List<String> parts(String fullName) {
        if (fullName == null) return List.of();
        String plain = Normalizer.normalize(fullName, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        List<String> parts = new ArrayList<>();
        for (String w : plain.split("[\\s,]+")) {
            String letters = w.replaceAll("[^a-z]", "");
            if (letters.isEmpty() || TITLES.contains(letters) && parts.isEmpty()) continue;
            parts.add(letters);
        }
        return parts;
    }
}
