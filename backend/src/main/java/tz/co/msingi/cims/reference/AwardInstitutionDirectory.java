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
 * institution" (reference/award_institutions.tsv: institution TAB country, one per line). Choosing one fills the country; for a name not on
 * the list the country is worked out from the name where it can be.
 */
@Slf4j
@Service
public class AwardInstitutionDirectory {

    public record Institution(String name, String country) {
    }

    private static final int MAX_RESULTS = 20;
    private List<Institution> list = List.of();

    @PostConstruct
    void load() {
        List<Institution> out = new ArrayList<>();
        var res = new ClassPathResource("reference/award_institutions.tsv");
        if (!res.exists()) return;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(res.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] f = line.split("\t", -1);
                if (f.length < 2 || f[0].isBlank() || f[0].trim().equalsIgnoreCase("institution")) continue;
                String country = Countries.match(f[1]).orElse(f[1].trim());
                out.add(new Institution(f[0].trim(), country));
            }
            out.sort(Comparator.comparing(Institution::name, String.CASE_INSENSITIVE_ORDER));
            list = List.copyOf(out);
            log.info("Awarding institutions loaded: {}", list.size());
        } catch (Exception e) {
            log.warn("Awarding institutions could not be loaded: {}", e.getMessage());
        }
    }

    /** Institutions whose name starts with the search first, then those containing it (or in a country of that name). */
    public List<Institution> search(String q) {
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (query.length() < 2) return List.of();
        List<Institution> starts = new ArrayList<>();
        List<Institution> contains = new ArrayList<>();
        for (Institution i : list) {
            String n = i.name().toLowerCase(Locale.ROOT);
            if (n.startsWith(query)) starts.add(i);
            else if (n.contains(query) || i.country().toLowerCase(Locale.ROOT).startsWith(query)) contains.add(i);
        }
        starts.addAll(contains);
        return starts.size() > MAX_RESULTS ? starts.subList(0, MAX_RESULTS) : starts;
    }

    /** The country of an institution: from the list by its name, else from words in the name. */
    public Optional<String> countryOf(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        String n = name.trim();
        return list.stream().filter(i -> i.name().equalsIgnoreCase(n)).map(Institution::country).findFirst().or(() -> Countries.inName(n));
    }
}
