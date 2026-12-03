package tz.co.msingi.cims.academic.service;

import tools.jackson.databind.JsonNode;
import tz.co.msingi.cims.admission.eligibility.EntryRules;
import tz.co.msingi.cims.admission.eligibility.EntryRules.Condition;
import tz.co.msingi.cims.admission.eligibility.EntryRules.ConditionType;
import tz.co.msingi.cims.admission.eligibility.EntryRules.Pathway;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b162: a programme's minimum entry requirements as NACTVET publishes them in its catalogue, read into CIMS's entry rules. The text
 * NACTVET writes ("CSEE with four passes including Basic Mathematics", "Holders of Basic Technician Certificate (NTA Level 4) in ...",
 * "Grade IIIA teacher certificate", "ACSEE with one principal pass") and its structured NTA routes become routes, any one of which
 * admits; the text itself is the summary applicants read. Empty when the text names nothing CIMS can test.
 */
public final class NactvetEntryRules {

    private NactvetEntryRules() {
    }

    /** CSEE subjects by the names and spellings NACTVET writes, to the names NECTA's results use. */
    static final Map<String, String> CSEE = new LinkedHashMap<>();

    static {
        for (String[] s : new String[][]{
                {"LITERATURE IN ENGLISH", "LITERATURE IN ENGLISH"}, {"BASIC MATHEMATICS", "BASIC MATHEMATICS"}, {"MATHEMATICS", "BASIC MATHEMATICS"}, {"ENGLISH LANGUAGE", "ENGLISH LANGUAGE"},
                {"ENGLISH", "ENGLISH LANGUAGE"}, {"KISWAHILI", "KISWAHILI"}, {"BIOLOGY", "BIOLOGY"}, {"CHEMISTRY", "CHEMISTRY"},
                {"PHYSICS", "PHYSICS"}, {"CIVICS", "CIVICS"}, {"HISTORY", "HISTORY"}, {"GEOGRAPHY", "GEOGRAPHY"},
                {"BOOK-KEEPING", "BOOK KEEPING"}, {"BOOK KEEPING", "BOOK KEEPING"}, {"BOOKKEEPING", "BOOK KEEPING"}, {"COMMERCE", "COMMERCE"},
                {"COMPUTER STUDIES", "COMPUTER STUDIES"}, {"INFORMATION AND COMPUTER STUDIES", "COMPUTER STUDIES"}, {"AGRICULTURE", "AGRICULTURE"},
                {"NUTRITION", "FOOD AND HUMAN NUTRITION"}}) {
            CSEE.put(s[0], s[1]);
        }
    }

    private static final Map<String, Integer> WORDS = Map.of("ONE", 1, "TWO", 2, "THREE", 3, "FOUR", 4, "FIVE", 5, "SIX", 6, "SEVEN", 7);
    private static final String NUM = "(\\d+|ONE|TWO|THREE|FOUR|FIVE|SIX|SEVEN)(?:\\s*\\(\\s*\\d+\\s*\\))?";

    /** The rules NACTVET publishes, or empty when its text names nothing CIMS can test (no route). */
    public static Optional<EntryRules> derive(String entryRequirement, String selectionCriteria, JsonNode ntaRoutes) {
        String text = String.join(" ", java.util.stream.Stream.of(entryRequirement, selectionCriteria)
                .filter(x -> x != null && !x.isBlank()).toList()).trim();
        if (text.isEmpty() && (ntaRoutes == null || ntaRoutes.isEmpty())) return Optional.empty();
        String t = " " + text.toUpperCase(Locale.ROOT).replaceAll("[\\s\\u00a0]+", " ") + " ";
        List<Pathway> routes = new ArrayList<>();

        // Form Four: "CSEE with (at least) four passes", "four (4) passes in CSEE", with any subjects named
        boolean csee = t.matches(".*(CSEE|FORM FOUR|FORM IV|CERTIFICATE OF SECONDARY EDUCATION|O-? ?LEVEL|SECONDARY EDUCATION EXAMINATION).*")
                || t.matches(".*" + NUM + " (?:D )?(?:CREDITS? )?PASSES(?! IN ACSEE).*") && !t.matches(".*" + NUM + " PRINCIPAL PASS.*");
        Matcher passes = Pattern.compile(NUM + " (?:\\(?D\\)? )?(PASSES|PASS|CREDITS|CREDIT PASSES)\\b").matcher(t);
        Integer count = null;
        String grade = "D";
        while (passes.find()) {
            int start = passes.start();
            String before = t.substring(Math.max(0, start - 12), start);
            if (before.contains("PRINCIPAL") || t.substring(passes.end(), Math.min(t.length(), passes.end() + 12)).contains("PRINCIPAL")) continue;
            if (t.substring(passes.start(), passes.end()).contains("PRINCIPAL")) continue;
            count = number(passes.group(1));
            if (passes.group(2).startsWith("CREDIT")) grade = "C";
            break;
        }
        if (csee && count != null) {
            List<Condition> c = new ArrayList<>();
            c.add(new Condition(ConditionType.CSEE_MIN_PASSES, count, grade, null, null, null));
            c.addAll(subjects(t, grade));
            routes.add(new Pathway("Form Four (CSEE)", c));
        }

        // Form Six: "ACSEE with one principal pass"
        Matcher principal = Pattern.compile(NUM + " PRINCIPAL PASS").matcher(t);
        if (principal.find()) {
            routes.add(new Pathway("Form Six (ACSEE)", List.of(new Condition(ConditionType.ACSEE_MIN_PRINCIPAL_PASSES, number(principal.group(1)), "E", null, null, null))));
        } else if (t.matches(".*(ACSEE|FORM SIX|FORM VI|ADVANCED CERTIFICATE OF SECONDARY).*")) {
            routes.add(new Pathway("Form Six (ACSEE)", List.of(new Condition(ConditionType.ACSEE_MIN_PRINCIPAL_PASSES, 1, "E", null, null, null))));
        }

        // NTA and NVA awards: "Basic Technician Certificate (NTA Level 4)", "NVA Level III", and NACTVET's NTA routes
        Set<String> awards = new LinkedHashSet<>();
        Matcher nta = Pattern.compile("NTA ?LEVEL ?(\\d)").matcher(t);
        while (nta.find()) awards.add("NTA" + nta.group(1));
        if (awards.isEmpty()) {
            if (t.contains("BASIC TECHNICIAN CERTIFICATE")) awards.add("NTA4");
            else if (t.matches(".*HOLDERS? OF (A |AN )?TECHNICIAN CERTIFICATE.*")) awards.add("NTA5");
            else if (t.matches(".*HOLDERS? OF (AN )?ORDINARY DIPLOMA.*")) awards.add("NTA6");
        }
        // b163: "NVA Level III", "NVA III", "(NVA III)", "National Vocational Award Level III", "Trade Test Grade I"
        Matcher nva = Pattern.compile("(?:NVA|NATIONAL VOCATIONAL AWARD)\\)? ?\\(?(?:LEVEL )?(III|II|I|3|2|1)\\b|TRADE TEST ?(GRADE)? ?(I|1)\\b").matcher(t);
        while (nva.find()) {
            String l = nva.group(1) != null ? nva.group(1) : "3";
            awards.add("NVA" + switch (l) { case "III", "3" -> 3; case "II", "2" -> 2; default -> 1; });
        }
        if (ntaRoutes != null && ntaRoutes.isArray()) {
            for (JsonNode r : ntaRoutes) {
                String code = r.path("programme_dip_code").asString("").trim().toUpperCase(Locale.ROOT);
                if (code.startsWith("BT")) awards.add("NTA4");
                else if (code.startsWith("TC")) awards.add("NTA5");
                else if (code.startsWith("OD")) awards.add("NTA6");
            }
        }
        for (String a : awards) {
            String family = a.substring(0, 3);
            int level = Integer.parseInt(a.substring(3));
            routes.add(new Pathway(family + " Level " + level + " holders", List.of(new Condition(ConditionType.PRIOR_AWARD, null, null, null, family, level))));
        }

        // teacher qualifications: Grade IIIA, teacher diplomas
        ProgrammeNactvetLink.teacherRoute(text).ifPresent(routes::add);

        if (routes.isEmpty()) return Optional.empty();
        String summary = text.isEmpty() ? "As NACTVET publishes" : text.length() > 1000 ? text.substring(0, 1000) : text;
        return Optional.of(new EntryRules(summary, routes));
    }

    /** CSEE subjects the text requires: "including Basic Mathematics and English" each; "Physics or Chemistry" any one of them. */
    static List<Condition> subjects(String t, String grade) {
        Matcher m = Pattern.compile("(INCLUDING|INCLUDE|WITH|IN) (.{3,160}?)(\\.|;| AND (?:A |AN )?(?:NVA|NTA|ACSEE|HOLDERS?)|$)").matcher(t);
        List<Condition> out = new ArrayList<>();
        while (m.find()) {
            String part = m.group(2);
            List<String> found = new ArrayList<>();
            String rest = part;
            for (String name : CSEE.keySet()) {
                if (Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(rest).find()) {
                    String subject = CSEE.get(name);
                    if (!found.contains(subject)) found.add(subject);
                    rest = rest.replaceAll("\\b" + Pattern.quote(name) + "\\b", " ");
                }
            }
            if (found.isEmpty()) continue;
            boolean anyOf = part.matches(".*\\b(OR|ANY|EITHER)\\b.*");
            if (anyOf) {
                Matcher k = Pattern.compile("ANY " + NUM).matcher(part);
                out.add(new Condition(ConditionType.CSEE_SUBJECT, k.find() ? number(k.group(1)) : 1, grade, found, null, null));
            } else {
                for (String s : found) out.add(new Condition(ConditionType.CSEE_SUBJECT, 1, grade, List.of(s), null, null));
            }
            break;
        }
        return out;
    }

    private static int number(String s) {
        return s.matches("\\d+") ? Integer.parseInt(s) : WORDS.getOrDefault(s, 1);
    }
}
