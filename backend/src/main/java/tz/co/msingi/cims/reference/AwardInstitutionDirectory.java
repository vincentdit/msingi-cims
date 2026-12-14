package tz.co.msingi.cims.reference;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * b336: institutions that award certificates, diplomas and degrees outside NTA, with their country, for the applicant's "Awarding
 * institution" (reference/award_institutions.tsv.gz, b337: the worldwide directory: institution TAB country TAB city TAB region TAB NACTVET registration number). Choosing one fills the country; for a name not on
 * the list the country is worked out from the name where it can be.
 */
@Slf4j
@Service
public class AwardInstitutionDirectory {

    /** b337: with the city (district or locality) and region where the directory has them. */
    public record Institution(String name, String country, String city, String region, String nactvetRegistration) {
    }

    /** The name in lower case, for searching 100 000 names quickly. */
    private record Entry(Institution institution, String lower) {
    }

    private static final int MAX_RESULTS = 25;
    private List<Entry> list = List.of();

    @PostConstruct
    void load() {
        List<Entry> out = new ArrayList<>();
        var res = new ClassPathResource("reference/award_institutions.tsv.gz");
        if (!res.exists()) return;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(res.getInputStream()), StandardCharsets.UTF_8))) {
            in.readLine(); // header
            for (String line; (line = in.readLine()) != null; ) {
                String[] f = line.split("\t", -1);
                if (f.length < 2 || f[0].isBlank()) continue;
                Institution i = new Institution(f[0], Countries.match(f[1]).orElse(f[1]), f.length > 2 && !f[2].isBlank() ? f[2] : null,
                        f.length > 3 && !f[3].isBlank() ? f[3] : null, f.length > 4 && !f[4].isBlank() ? f[4] : null);
                out.add(new Entry(i, i.name().toLowerCase(Locale.ROOT)));
            }
            out.sort(Comparator.comparing(Entry::lower));
            list = List.copyOf(out);
            log.info("Awarding institutions loaded: {}", list.size());
        } catch (Exception e) {
            log.warn("Awarding institutions could not be loaded: {}", e.getMessage());
        }
    }

    /**
     * Institutions whose name has the search: Tanzania's first, then the region's, then the rest; within each, names starting with it, then
     * names having it as a word, then names containing it (b337: the worldwide directory, most applicants' awards are Tanzanian).
     */
    public List<Institution> search(String q) {
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (query.length() < 2) return List.of();
        record Hit(Institution institution, int rank) {
        }
        List<Hit> hits = new ArrayList<>();
        for (Entry e : list) {
            int at = e.lower().indexOf(query);
            if (at < 0) continue;
            int match = at == 0 ? 0 : !Character.isLetterOrDigit(e.lower().charAt(at - 1)) ? 1 : 2;
            int k = Countries.ALL.indexOf(e.institution().country());
            int place = k == 0 ? 0 : k > 0 && k <= 12 ? 1 : 2;
            hits.add(new Hit(e.institution(), place * 3 + match));
        }
        hits.sort(Comparator.comparingInt(Hit::rank)); // stable: alphabetical within a rank
        return hits.stream().limit(MAX_RESULTS).map(Hit::institution).toList();
    }

    /** b345: the longest listed institution named in a text (a scanned certificate), whatever its case and spacing. */
    public Optional<String> named(String text) {
        if (text == null || text.isBlank()) return Optional.empty();
        String t = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        String best = null;
        for (Entry e : list) {
            if (e.lower().length() < 10 || (best != null && e.lower().length() <= best.length())) continue;
            String n = " " + e.lower().replaceAll("[^a-z0-9]+", " ").trim() + " ";
            if (t.contains(n)) best = e.institution().name();
        }
        return Optional.ofNullable(best);
    }

    /** b340: the listed institution of this name, whatever its upper and lower case. */
    public Optional<Institution> find(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        String lower = name.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return list.stream().filter(e -> e.lower().equals(lower)).map(Entry::institution).findFirst();
    }

    /** The country of an institution: from the list by its name, else from words in the name. */
    public Optional<String> countryOf(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        String n = name.trim();
        String lower = n.toLowerCase(Locale.ROOT);
        return list.stream().filter(e -> e.lower().equals(lower)).map(e -> e.institution().country()).findFirst().or(() -> Countries.inName(n));
    }
}
