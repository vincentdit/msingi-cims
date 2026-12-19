package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.reference.AwardInstitutionDirectory;
import tz.co.msingi.cims.reference.Countries;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b345: CIMS reads the scans of another award (the text of a PDF, or the words in a scanned page or photo, with Tesseract) and suggests
 * what the officers check: whether the applicant's name is on the certificate, the award, the country and institution, whether the
 * certificate number is there, and the modules with their grades on the transcript. A suggestion only: the officers decide.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OtherAwardReading {

    /**
     * {@code gradePoint} (b365): when the grade itself could not be read on a faint scan, the grade point the transcript's "grade points"
     * column gives (credits × grade point, e.g. 20 for 10 credits of a C on 4 points), for the officer's grading scale to name the grade.
     */
    public record ModuleRow(String code, String name, Integer credits, String grade, Integer gradePoint) {
        public ModuleRow(String code, String name, Integer credits, String grade) {
            this(code, name, credits, grade, null);
        }
    }

    /**
     * What the scans show. {@code name}: MATCH (the applicant's first name and surname are there), PARTIAL (some of the names) or
     * NOT_FOUND; {@code available} false when the scans could not be read (no text and no Tesseract).
     */
    public record Reading(boolean available, String note, String name, List<String> namesFound, List<String> namesMissing,
                          String award, String country, String institution, boolean numberFound, List<ModuleRow> modules,
                          int certificateCharacters, int transcriptCharacters, String division) {
    }

    private static final int MAX_PAGES = 3;
    private static final Pattern AWARD = Pattern.compile(
            "\\b((?:basic\\s+|advanced\\s+|higher\\s+|national\\s+|ordinary\\s+)?(?:technician\\s+)?(?:certificate|diploma|degree|bachelor(?:'s)?(?:\\s+degree)?)"
                    + "\\s+(?:(?:course\\s+|programme\\s+)?(?:in|of):?\\s+[a-z][a-z ,&()'-]{2,80}|(?:course\\s+|programme\\s+)?in:?\\s*$))", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

    private final AwardInstitutionDirectory institutions;

    public Reading read(ApplicantQualification q, byte[] certificate, String certificateType, byte[] transcript, String transcriptType) {
        Scan certScan = certificate == null ? Scan.NONE : scan(certificate, certificateType);
        Scan tranScan = transcript == null ? Scan.NONE : scan(transcript, transcriptType);
        String cert = certScan.text(), tran = tranScan.text();
        String all = (cert + "\n" + tran).trim();
        if (all.length() < 20) {
            return new Reading(false, tesseract() ? "The scans have no text CIMS can read: check them by eye."
                    : "CIMS cannot read scanned pages on this server (Tesseract is not installed): check them by eye.",
                    "NOT_FOUND", List.of(), List.of(), null, null, null, false, List.of(), cert.length(), tran.length(), null);
        }
        String upper = norm(all);
        // the applicant's names on the certificate (or the transcript)
        Applicant a = q.getApplicant();
        List<String> found = new ArrayList<>(), missing = new ArrayList<>();
        // b360: as written by hand too: OCR misreads a letter or two, splits a name ("M KILEMBE") or adds a mark ("HAMID!")
        List<String> words = words(all);
        for (String n : names(a)) (upper.contains(" " + n + " ") || nameIn(n, words) ? found : missing).add(n);
        boolean first = a.getFirstName() != null && found.contains(norm(a.getFirstName()).trim());
        boolean last = a.getSurname() != null && found.contains(norm(a.getSurname()).trim());
        String name = first && last ? "MATCH" : found.isEmpty() ? "NOT_FOUND" : "PARTIAL";
        // the award as written
        String award = null;
        int best = 0;
        // b355: a word broken at the end of a line ("Records Man-" / "agement") is joined again first
        String[] awardLines = all.replaceAll("(?<=[A-Za-z])-\\s*\\R\\s*(?=[a-z])", "").split("\\R");
        for (int li = 0; li < awardLines.length; li++) {
            String line = awardLines[li];
            Matcher m = AWARD.matcher(line);
            while (m.find()) {
                String s = m.group(1).replaceAll("\\s+", " ").trim();
                // the award runs on to the next line: a word cut short, or a few more words of its name
                if (m.end() >= line.stripTrailing().length() && li + 1 < awardLines.length) s = s + continuation(awardLines[li + 1], s);
                s = s.replaceAll("(?i)\\s+(awarded|conferred|to|has|having|with|on|at|from|by)\\b.*$", "").trim();
                // b360: "a two year Certificate course in: General Agriculture" is the Certificate in General Agriculture
                s = s.replaceAll("(?i)\\s+(course|programme)\\s+in\\b", " in").replace(":", "").replaceAll("\\s+", " ").trim();
                if (s.matches("(?i).*\\bin$")) continue;
                // b360: words OCR broke or misread in handwriting ("Gener Agr Culture") put right from the words awards are named with
                String fixed = fixAward(s);
                int score = known(fixed) * 1000 + fixed.length();
                if (score > best) {
                    best = score;
                    award = title(fixed);
                }
            }
        }
        // the country: named in the text, or a city or body of it
        String country = Countries.inName(all).orElse(null);
        // a listed institution named in the text (the longest)
        String institution = institutions.named(all).orElse(null);
        // the certificate number
        String number = q.getIndexNumber() == null ? "" : q.getIndexNumber().replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        boolean numberFound = number.length() >= 3 && numberIn(number, all);
        // modules on the transcript (b354: as transcripts lay them out, with or without codes, credits and points)
        // b361: each reading of the transcript on its own (a faded scan reads best one way, a clean one another): the one with most modules
        List<ModuleRow> modules = bestModules(tran.isBlank() ? certScan : tranScan);
        // b363: a teacher certificate's division (Distinction, Credit or Pass), printed or written in
        Matcher dv = Pattern.compile("\\b(DISTINCTION|CREDIT|PASS)\\b").matcher(all.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " "));
        String division = dv.find() ? dv.group(1) : null;
        return new Reading(true, null, name, found, missing, award, country, institution, numberFound, modules, cert.length(), tran.length(), division);
    }

    private static final Pattern GRADE = Pattern.compile("A|A-|B\\+|B|B-|C\\+|C|C-|D\\+|D|E|F");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,3}(?:[.,]\\d{1,2})?");
    private static final Pattern CODE = Pattern.compile("[A-Z]{2,6}-?\\d{2,6}[A-Z]?");
    private static final Pattern LETTERS = Pattern.compile("[A-Z]{2,6}");
    private static final Pattern DIGITS = Pattern.compile("\\d{3,6}[A-Z]?");
    private static final Set<String> AFTER = Set.of("PASS", "PASSED", "FAIL", "FAILED", "P", "CREDIT", "DISTINCTION", "MERIT", "SUPP", "REF");
    private static final Pattern NOT_A_MODULE = Pattern.compile(".*\\b(gpa|grade point|total|average|key to|classification|candidate|registration|"
            + "reg\\.? ?no|date of birth|signature|registrar|page)\\b.*", Pattern.CASE_INSENSITIVE);

    /**
     * b354: the modules on a transcript: each line with a module's name and a grade (A, B+, B ... F), and before the grade, if any, the
     * credits; the module code at the start (AGT 04101, ACC101, CMT-102), a serial number before it, and points or a remark after
     * the grade are allowed. Table borders and the column marks OCR leaves (| : ;) are ignored. Heading and total lines are skipped.
     */
    public static List<ModuleRow> modules(String text) {
        List<ModuleRow> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : text.split("\\R")) {
            String line = raw.replaceAll("[|¦:;_\\t\\[\\]]", " ").replace('\u2013', '-').replaceAll("\\s+", " ").trim();
            if (line.length() < 5 || NOT_A_MODULE.matcher(line).matches()) continue;
            List<String> t = new ArrayList<>(List.of(line.split(" ")));
            // the grade: the last grade token, with only numbers or a remark after it
            int g = -1;
            for (int i = t.size() - 1; i >= 1 && i >= t.size() - 5; i--) {
                if (GRADE.matcher(t.get(i)).matches()) {
                    boolean tail = true;
                    for (int k = i + 1; k < t.size(); k++) tail &= NUMBER.matcher(t.get(k)).matches() || AFTER.contains(t.get(k).toUpperCase(Locale.ROOT));
                    if (tail) {
                        g = i;
                        break;
                    }
                }
            }
            if (g < 1) {
                // b361: a row a faded or blurred scan reads badly: a module code, a name, and the grade if it can be made out
                ModuleRow lr = loose(t);
                if (lr != null && seen.add((lr.code() == null ? "" : lr.code()) + "|" + lr.name().toLowerCase(Locale.ROOT))) out.add(lr);
                if (out.size() >= 40) break;
                continue;
            }
            int start = 0, end = g;
            // the credits just before the grade (a decimal number such as 7.5 too)
            Integer credits = null;
            if (end - 1 > start && NUMBER.matcher(t.get(end - 1)).matches()) {
                double c = Double.parseDouble(t.get(end - 1).replace(',', '.'));
                if (c > 0 && c <= 60) credits = (int) Math.round(c);
                end--;
                // a second number (hours, or credits then hours): keep the first
                if (end - 1 > start && NUMBER.matcher(t.get(end - 1)).matches()) {
                    double c2 = Double.parseDouble(t.get(end - 1).replace(',', '.'));
                    if (c2 > 0 && c2 <= 60) credits = (int) Math.round(c2);
                    end--;
                }
            }
            // a serial number, then the code (one word, or letters and digits apart)
            if (start < end && t.get(start).matches("\\d{1,2}[.)]?")) start++;
            String code = null;
            if (start < end && CODE.matcher(t.get(start)).matches()) {
                code = t.get(start++);
            } else if (start + 1 < end && LETTERS.matcher(t.get(start)).matches() && DIGITS.matcher(t.get(start + 1)).matches()) {
                code = t.get(start) + t.get(start + 1);
                start += 2;
            }
            if (start >= end) continue;
            String name = String.join(" ", t.subList(start, end)).replaceAll("^[^A-Za-z]+|[^A-Za-z)]+$", "").trim();
            long words = java.util.Arrays.stream(name.split(" ")).filter(w -> w.replaceAll("[^A-Za-z]", "").length() >= 2).count();
            if (words < 1 || name.length() < 4 || name.split(" ").length > 10 || name.replaceAll("[^A-Za-z]", "").length() < name.replace(" ", "").length() * 0.6) continue;
            String key = (code == null ? "" : code) + "|" + name.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) continue;
            out.add(new ModuleRow(code == null ? null : code.replace("-", "").toUpperCase(Locale.ROOT), title(name), credits, t.get(g).toUpperCase(Locale.ROOT)));
            if (out.size() >= 40) break;
        }
        return out;
    }

    /** b361: the letters of a module code, then its digits as a blurred scan reads them (O for 0, l or t for 1, S for 5...). */
    private static final Pattern LOOSE_LETTERS = Pattern.compile("[A-Z]{2,4}");
    private static final Pattern LOOSE_DIGITS = Pattern.compile("[0-9OoQDIilt|SsBZzGT]{4,6}");
    private static final Pattern GRADE_LOOSE = Pattern.compile("(A|B\\+|B|C\\+|C|D|E|F)(?:[.,]|[a-z])?");

    /**
     * b361: a transcript row OCR read badly: it starts (after a serial number and table marks) with a module code (letters, then at
     * least five characters that read as digits) followed by at least two words, of which one is a word modules are named with. The
     * name's misread words are put right where they are close to those words; the credits and the grade are kept when they can be
     * read (a number, then a grade, after the name); else the officer fills them in.
     */
    static ModuleRow loose(List<String> tokens) {
        List<String> t = tokens.stream().map(x -> x.replaceAll("^[^A-Za-z0-9+]+|[^A-Za-z0-9+]+$", "")).filter(x -> !x.isEmpty()).toList();
        int i = 0;
        while (i < t.size() && i < 4 && !(LOOSE_LETTERS.matcher(t.get(i)).matches() && i + 1 < t.size() && looksLikeDigits(t.get(i + 1)))) i++;
        String code;
        if (i >= 4 || i + 1 >= t.size()) {
            // b365: the code's number not read (GAT OSrut): the row still counts when its name is plainly a module's (two module words)
            i = 0;
            while (i < t.size() && i < 4 && !(LOOSE_LETTERS.matcher(t.get(i)).matches() && t.get(i).length() == 3 && i + 1 < t.size()
                    && t.get(i + 1).matches("[A-Za-z0-9]{3,6}"))) i++;
            if (i >= 4 || i + 1 >= t.size()) return null;
            code = null;
        } else {
            code = t.get(i) + digits(t.get(i + 1));
        }
        int j = i + 2;
        List<String> name = new ArrayList<>();
        while (j < t.size() && !t.get(j).matches(".*\\d.*") && name.size() < 12) name.add(t.get(j++));
        // trailing marks OCR leaves after the name (a, i, ee)
        while (!name.isEmpty() && name.get(name.size() - 1).length() <= 2 && !List.of("of", "in", "to", "II", "IT").contains(name.get(name.size() - 1))) name.remove(name.size() - 1);
        List<String> fixed = new ArrayList<>();
        List<Boolean> isKnown = new ArrayList<>();
        int known = 0, words = 0;
        for (int k = 0; k < name.size(); k++) {
            String w = name.get(k);
            // a word OCR broke in two ("Tech Ology")
            if (k + 1 < name.size() && moduleWord(w) == null && moduleWord(name.get(k + 1)) == null && moduleWord(w + name.get(k + 1)) != null) {
                w = w + name.get(++k);
            }
            String c = w.length() <= 3 ? connector(w) : null;
            if (c == null) c = moduleWord(w);
            if (c != null) known++;
            if (w.length() >= 3) words++;
            fixed.add(c != null ? c : w);
            isKnown.add(c != null);
        }
        // what is left after the name that is not a word of it (marks of the table read as letters)
        while (!fixed.isEmpty() && !isKnown.get(fixed.size() - 1)) {
            if (fixed.get(fixed.size() - 1).length() >= 3) words--;
            isKnown.remove(fixed.size() - 1);
            fixed.remove(fixed.size() - 1);
        }
        while (!fixed.isEmpty() && List.of("AND", "OF", "IN", "TO", "FOR", "THE", "WITH").contains(fixed.get(fixed.size() - 1))) fixed.remove(fixed.size() - 1);
        if (words < 2 || known < 1 || known * 3 < words || (code == null && known < 2)) return null;
        // after the name: credits, then the grade; b365: else the grade points (credits × grade point), which faded scans keep more often
        Integer credits = null, gradePoint = null;
        String grade = null;
        for (int k = j; k < t.size() && k < j + 7; k++) {
            String x = t.get(k);
            if (credits == null) {
                if (x.matches("\\d{1,2}")) {
                    int c = Integer.parseInt(x);
                    if (c > 0 && c <= 60) credits = c;
                }
                continue;
            }
            if (grade == null && GRADE_LOOSE.matcher(x).matches()) {
                java.util.regex.Matcher gm = GRADE_LOOSE.matcher(x);
                gm.matches();
                // TVET grades have no E: on a faint scan an E is a C or an F misread, so it is left for the officer
                grade = "E".equals(gm.group(1)) ? null : gm.group(1);
                continue;
            }
            if (gradePoint == null && x.matches("\\d{1,3}")) {
                int p = Integer.parseInt(x);
                if (p % credits == 0 && p / credits <= 5) gradePoint = p / credits;
            }
        }
        return new ModuleRow(code == null ? null : code.toUpperCase(Locale.ROOT), title(String.join(" ", fixed)), credits, grade, grade == null ? gradePoint : null);
    }

    private static boolean looksLikeDigits(String raw) {
        String s = raw.replaceAll("[:.,'`]", "");
        int d = 0;
        for (char c : s.toCharArray()) if (Character.isDigit(c)) d++;
        // all of it reads as digits (with one at least), or two digits at least in a word of the length of a code's number
        return LOOSE_DIGITS.matcher(s).matches() ? d >= 1 && d * 3 >= s.length() : d >= 2 && s.matches("[A-Za-z0-9]{4,6}");
    }

    private static String digits(String raw) {
        String s = raw.replaceAll("[:.,'`]", "");
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            b.append(switch (c) {
                case 'O', 'o', 'Q', 'D' -> '0';
                case 'I', 'i', 'l', 't', '|' -> '1';
                case 'S', 's' -> '5';
                case 'B' -> '8';
                case 'Z', 'z' -> '2';
                case 'G' -> '6';
                case 'T' -> '7';
                default -> Character.toUpperCase(c);
            });
        }
        return b.toString();
    }

    /** b361: the words module names are made of, to put right a misread one. */
    private static final List<String> MODULE_WORDS = List.of("INTRODUCTION", "PRINCIPLES", "BASIC", "BASICS", "FUNDAMENTALS", "ELEMENTARY",
            "APPLIED", "ADVANCED", "GENERAL", "PRACTICAL", "PRACTICE", "PRACTICES", "THEORY", "MANAGEMENT", "PRODUCTION", "PROTECTION", "HEALTH",
            "ANIMAL", "ANIMALS", "LIVESTOCK", "POULTRY", "DAIRY", "FEEDS", "FEEDING", "NUTRITION", "BREEDING", "CROP", "CROPS", "PLANT", "PLANTS",
            "SOIL", "SOILS", "WATER", "IRRIGATION", "FARM", "FARMING", "STRUCTURES", "MACHINERY", "MECHANIZATION", "POWER", "TOOLS", "EQUIPMENT",
            "HORTICULTURE", "HORTICULTURAL", "AGRONOMY", "AGRICULTURE", "AGRICULTURAL", "AGRIBUSINESS", "ENTREPRENEURSHIP", "BUSINESS", "MARKETING",
            "ECONOMICS", "EXTENSION", "TECHNOLOGY", "DISSEMINATION", "COMMUNICATION", "SKILLS", "RECORDS", "RECORD", "KEEPING", "COMPUTER",
            "COMPUTING", "APPLICATIONS", "INFORMATION", "SYSTEMS", "HARVESTING", "POST", "TECHNIQUES", "STORAGE", "PROCESSING", "PRESERVATION",
            "DISEASE", "DISEASES", "PESTS", "PEST", "WEEDS", "TREATMENT", "CONTROL", "PREVENTION", "ANATOMY", "PHYSIOLOGY", "BIOLOGY", "CHEMISTRY",
            "PHYSICS", "MATHEMATICS", "STATISTICS", "ENGLISH", "LAND", "RESOURCE", "RESOURCES", "PLANNING", "ENVIRONMENTAL", "ENVIRONMENT",
            "CONSERVATION", "FORESTRY", "AGROFORESTRY", "FISHERIES", "AQUACULTURE", "BEEKEEPING", "VETERINARY", "PHARMACOLOGY", "MICROBIOLOGY",
            "PARASITOLOGY", "PATHOLOGY", "REPRODUCTION", "SURVEYING", "ENGINEERING", "DRAWING", "WORKSHOP", "SAFETY", "OCCUPATIONAL", "ETHICS",
            "LAW", "LAWS", "POLICY", "GOVERNANCE", "LEADERSHIP", "DEVELOPMENT", "COMMUNITY", "SOCIAL", "STUDIES", "RESEARCH", "METHODS",
            "PROJECT", "PROJECTS", "FIELD", "ATTACHMENT", "INDUSTRIAL", "TRAINING", "ACCOUNTING", "ACCOUNTS", "BOOKKEEPING", "FINANCIAL",
            "FINANCE", "COSTING", "AUDITING", "TAXATION", "PROCUREMENT", "SUPPLY", "LOGISTICS", "STORES", "OFFICE", "ADMINISTRATION", "HUMAN",
            "CUSTOMER", "CARE", "SERVICE", "SERVICES", "QUALITY", "ASSURANCE", "FOOD", "SECURITY", "SAFETY", "HYGIENE", "NURSING", "MIDWIFERY",
            "CLINICAL", "MEDICINE", "COMMUNICABLE", "DISEASES", "PRIMARY", "CARE", "LABORATORY", "PHARMACY", "ELECTRICAL", "ELECTRONICS",
            "INSTALLATION", "MAINTENANCE", "REPAIR", "MOTOR", "VEHICLE", "WELDING", "FABRICATION", "CARPENTRY", "MASONRY", "PLUMBING",
            "TOURISM", "HOSPITALITY", "HOTEL", "FRONT", "HOUSEKEEPING", "COOKERY", "PROGRAMMING", "DATABASE", "NETWORKING", "NETWORKS", "WEB",
            "DESIGN", "GRAPHICS", "MULTIMEDIA", "SECRETARIAL", "TYPING", "SHORTHAND", "ARCHIVES", "LIBRARY", "VALUE", "CHAIN", "CHAINS",
            "PSYCHOLOGY", "SOCIOLOGY", "SOCIOLOGICAL", "WORKERS", "VALUES", "ETHICS", "WELFARE", "RIGHTS", "GENDER", "EMPOWERMENT", "INSTRUCTIONS",
            "BLOCK", "PRACTICE", "HEALTH", "FUNDAMENTALS", "BASICS", "COUNSELLING", "GUIDANCE", "CHILD", "CHILDREN", "YOUTH", "FAMILY",
            "AND", "OF", "IN", "TO", "FOR", "THE", "WITH");

    /** b366: a word of a module's name read a letter off (Socioloay), put right when it is that close to a word modules are named with. */
    static String fixWord(String word) {
        String w = word.toUpperCase(Locale.ROOT);
        if (w.length() < 5 || !w.matches("[A-Z]+") || MODULE_WORDS.contains(w)) return word;
        for (String v : MODULE_WORDS) {
            if (v.length() >= 5 && Math.abs(v.length() - w.length()) <= 1 && distance(w, v) <= Math.max(1, w.length() / 6)) {
                return Character.isUpperCase(word.charAt(0)) ? v.charAt(0) + v.substring(1).toLowerCase(Locale.ROOT) : v.toLowerCase(Locale.ROOT);
            }
        }
        return word;
    }

    /** b361: a short word misread ("Te", "Af", "ard") that stands for to, of, in, and or the. */
    static String connector(String word) {
        String w = word.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        if (w.isEmpty()) return null;
        for (String c : List.of("OF", "TO", "IN", "AND", "THE", "FOR")) if (w.equals(c)) return c;
        if (w.length() == 2) for (String c : List.of("OF", "TO", "IN")) if (distance(w, c) == 1 && (w.charAt(1) == c.charAt(1) || w.charAt(0) == c.charAt(0))) return c;
        if (w.length() == 3) for (String c : List.of("AND", "THE", "FOR")) if (distance(w, c) == 1) return c;
        return null;
    }

    /** b361: the module word a misread word stands for (a third of its letters off at most), or null. */
    static String moduleWord(String word) {
        String w = word.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        if (w.length() < 2) return null;
        if (MODULE_WORDS.contains(w)) return w;
        if (w.length() < 4) return null;
        int allowed = Math.max(1, w.length() / 3);
        String best = null;
        int bd = Integer.MAX_VALUE;
        for (String v : MODULE_WORDS) {
            if (v.length() < 4 || Math.abs(v.length() - w.length()) > allowed) continue;
            int d = distance(w, v);
            if (d <= allowed && d < bd) {
                bd = d;
                best = v;
            }
        }
        return best;
    }

    private static final Pattern NOT_NAME = Pattern.compile(".*\\b(awarded|conferred|this|is|was|has|having|to|certify|that|on|date|given|signed|registrar|"
            + "principal|no|number|serial|gpa|class|with|the)\\b.*", Pattern.CASE_INSENSITIVE);

    /** b355: what of the next line still belongs to an award's name: the rest of a word cut short, or up to four words of a name. */
    public static String continuation(String next, String award) {
        String n = next.strip();
        if (n.isEmpty() || n.matches(".*\\d.*")) return "";
        java.util.regex.Matcher frag = Pattern.compile("^([a-z]{2,15})\\b(.*)$").matcher(n);
        if (frag.matches() && award.matches(".*[A-Za-z]$")) {
            String rest = frag.group(2).strip();
            return frag.group(1) + (rest.isEmpty() || NOT_NAME.matcher(rest).matches() || rest.split("\\s+").length > 4 ? "" : " " + rest);
        }
        if (n.split("\\s+").length <= 4 && n.matches("[A-Z][A-Za-z,&()' -]*") && !NOT_NAME.matcher(n).matches()) return " " + n;
        return "";
    }

    /** b360: the words awards are named with, to put right what OCR misreads in a handwritten award. */
    private static final List<String> AWARD_WORDS = List.of("CERTIFICATE", "DIPLOMA", "DEGREE", "BACHELOR", "TECHNICIAN", "BASIC", "ORDINARY",
            "ADVANCED", "HIGHER", "NATIONAL", "GENERAL", "AGRICULTURE", "AGRICULTURAL", "PRODUCTION", "CROP", "LIVESTOCK", "ANIMAL", "HEALTH",
            "VETERINARY", "HORTICULTURE", "IRRIGATION", "FORESTRY", "FISHERIES", "WILDLIFE", "BEEKEEPING", "EXTENSION", "NUTRITION", "FOOD",
            "SCIENCE", "SCIENCES", "TECHNOLOGY", "BUSINESS", "ADMINISTRATION", "MANAGEMENT", "ACCOUNTANCY", "ACCOUNTING", "FINANCE", "BANKING",
            "PROCUREMENT", "SUPPLY", "SUPPLIES", "LOGISTICS", "MARKETING", "HUMAN", "RESOURCE", "RESOURCES", "COMMUNITY", "DEVELOPMENT", "SOCIAL",
            "WORK", "RECORDS", "ARCHIVES", "INFORMATION", "LIBRARY", "COMPUTING", "COMPUTER", "COMMUNICATION", "SECRETARIAL", "OFFICE", "STUDIES",
            "CLINICAL", "MEDICINE", "NURSING", "MIDWIFERY", "LABORATORY", "PHARMACEUTICAL", "PHARMACY", "ENVIRONMENTAL", "DENTAL", "OPTOMETRY",
            "PHYSIOTHERAPY", "RADIOGRAPHY", "ENGINEERING", "ELECTRICAL", "MECHANICAL", "CIVIL", "AUTOMOTIVE", "ELECTRONICS", "TELECOMMUNICATION",
            "EDUCATION", "TEACHER", "PRIMARY", "SECONDARY", "EARLY", "CHILDHOOD", "TOURISM", "HOSPITALITY", "HOTEL", "TRAVEL", "LAW", "LEGAL",
            "JOURNALISM", "MASS", "LOCAL", "GOVERNMENT", "PLANNING", "LAND", "SURVEYING", "WATER", "COOPERATIVE", "AND", "IN", "OF");

    /** b360: an award as OCR read it, with its broken and misread words put right where they are close to the words awards are named with. */
    static String fixAward(String award) {
        List<String> w = new ArrayList<>(List.of(award.trim().split("\\s+")));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < w.size(); i++) {
            String a = w.get(i).toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
            if (i + 1 < w.size()) {
                String joined = a + w.get(i + 1).toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
                String j = closest(joined);
                if (j != null && closest(a) == null) {
                    out.add(j);
                    i++;
                    continue;
                }
            }
            String c = closest(a);
            out.add(c != null ? c : w.get(i));
        }
        return String.join(" ", out);
    }

    private static String closest(String word) {
        if (word.length() < 2) return null;
        if (AWARD_WORDS.contains(word)) return word;
        if (word.length() < 4) return null;
        int allowed = word.length() >= 8 ? 2 : 1;
        String best = null;
        int bd = Integer.MAX_VALUE;
        for (String v : AWARD_WORDS) {
            if (v.length() < 4) continue;
            int d = v.startsWith(word) && word.length() >= 5 ? v.length() - word.length() <= 2 ? 1 : 9 : distance(word, v);
            if (d <= allowed && d < bd) {
                bd = d;
                best = v;
            }
        }
        return best;
    }

    private static int known(String award) {
        int n = 0;
        for (String w : award.toUpperCase(Locale.ROOT).split("\\s+")) if (AWARD_WORDS.contains(w) && w.length() > 3) n++;
        return n;
    }

    /** b360: the words of the scans in capitals, each also joined to the next (OCR splits handwritten names: "M KILEMBE", "ABUBA KARI"). */
    static List<String> words(String text) {
        String[] w = text.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ").trim().split(" ");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < w.length; i++) {
            if (w[i].isEmpty()) continue;
            out.add(w[i]);
            if (i + 1 < w.length && w[i].length() + w[i + 1].length() >= 4) out.add(w[i] + w[i + 1]);
        }
        return out;
    }

    /**
     * b360: whether a name is among the words, allowing what OCR does to handwriting (a wrong letter in five, two in eight) and the
     * spellings of one name (Hamid and Hamidi, Abdallah and Abdalla: a final vowel added or dropped).
     */
    static boolean nameIn(String name, List<String> words) {
        int n = name.length();
        if (n < 3) return false;
        int allowed = n >= 8 ? 2 : n >= 5 ? 1 : 0;
        for (String w : words) {
            if (w.equals(name)) return true;
            if (Math.abs(w.length() - n) > allowed + 1) continue;
            String a = w.replaceAll("[AEIOU]$", ""), b = name.replaceAll("[AEIOU]$", "");
            if (a.length() >= 3 && a.equals(b)) return true;
            // a first letter misread too only in a long name
            if (allowed > 0 && (w.charAt(0) == name.charAt(0) || allowed >= 2) && distance(w, name) <= allowed) return true;
        }
        return false;
    }

    /**
     * b360: whether the certificate number is on the scans, written by hand too: the slashes read as | or I, O for 0, S for 5 and the
     * like are taken as the same, and one character misread in a long number is allowed.
     */
    static boolean numberIn(String number, String text) {
        String raw = text.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        // as read, and with the strokes OCR makes of slashes (I, L) taken out of both
        return near(confusable(number), confusable(raw)) || near(confusable(number.replaceAll("[IL]", "")), confusable(raw.replaceAll("[IL]", "")));
    }

    private static boolean near(String n, String t) {
        if (t.contains(n)) return true;
        if (n.length() < 8) return false;
        for (int i = 0; i + n.length() <= t.length(); i++) {
            int diff = 0;
            for (int k = 0; k < n.length() && diff <= 1; k++) if (t.charAt(i + k) != n.charAt(k)) diff++;
            if (diff <= 1) return true;
        }
        return false;
    }

    private static String confusable(String s) {
        return s.replace('O', '0').replace('Q', '0').replace('D', '0').replace('I', '1').replace('L', '1').replace('S', '5').replace('B', '8')
                .replace('Z', '2').replace('G', '6');
    }

    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] x = prev;
            prev = cur;
            cur = x;
        }
        return prev[b.length()];
    }

    /** The applicant's names as single words, in capitals. */
    private static Set<String> names(Applicant a) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : new String[]{a.getFirstName(), a.getMiddleName(), a.getSurname()}) {
            if (s == null) continue;
            for (String w : norm(s).trim().split(" ")) if (w.length() >= 2) out.add(w);
        }
        return out;
    }

    private static String norm(String s) {
        return " " + s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ").trim() + " ";
    }

    /** A scan's text, and each of the readings it was put together from (one for a PDF's own text). */
    record Scan(String text, List<String> passes, List<ModuleRow> table) {
        static final Scan NONE = new Scan("", List.of(), List.of());

        Scan(String text, List<String> passes) {
            this(text, passes, List.of());
        }
    }

    /** The text of a scan: a PDF's own text, else the words Tesseract reads in its pages (or in the image). */
    String text(byte[] data, String type) {
        return scan(data, type).text();
    }

    Scan scan(byte[] data, String type) {
        try {
            List<BufferedImage> pages = new ArrayList<>();
            if ("application/pdf".equals(type)) {
                try (PDDocument doc = Loader.loadPDF(data)) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    stripper.setEndPage(MAX_PAGES);
                    String t = stripper.getText(doc);
                    if (t != null && t.replaceAll("\\s", "").length() >= 40) return new Scan(t, List.of(t));
                    PDFRenderer r = new PDFRenderer(doc);
                    for (int i = 0; i < Math.min(doc.getNumberOfPages(), MAX_PAGES); i++) pages.add(r.renderImageWithDPI(i, 300, ImageType.RGB));
                }
            } else {
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(data));
                if (img != null) pages.add(img);
            }
            if (pages.isEmpty() || !tesseract()) return Scan.NONE;
            // each way of reading, over all the pages
            List<StringBuilder> passes = new ArrayList<>();
            List<ModuleRow> table = new ArrayList<>();
            for (BufferedImage page : pages) {
                // b366: a ruled table read cell by cell
                try {
                    table.addAll(TranscriptTable.read(page, (img, psm) -> {
                        try {
                            return ocr(img, psm, true);
                        } catch (Exception e) {
                            log.debug("Scan reading (OCR) of a transcript table failed: {}", e.toString());   // b408 (R-13)
                            return "";
                        }
                    }));
                } catch (RuntimeException e) {
                    log.debug("The ruled table could not be read: {}", e.getMessage());
                }
                List<String> read = ocrAll(page);
                for (int k = 0; k < read.size(); k++) {
                    if (passes.size() <= k) passes.add(new StringBuilder());
                    passes.get(k).append(read.get(k)).append('\n');
                }
            }
            Set<String> lines = new LinkedHashSet<>();
            for (StringBuilder p : passes) {
                for (String l : p.toString().split("\\R")) if (l.replaceAll("[^A-Za-z0-9]", "").length() >= 2) lines.add(l.strip());
            }
            return new Scan(String.join("\n", lines), passes.stream().map(StringBuilder::toString).toList(), table);
        } catch (Exception e) {
            log.warn("A scan could not be read: {}", e.getMessage());
            return Scan.NONE;
        }
    }

    /**
     * b361: the modules the readings of a transcript make out. b365: put together row by row: the rows of every reading that are the
     * same module (a code one or two characters apart, or a name close enough) are one, with the name that has most module words, and the
     * code, credits, grade and grade point most readings agree on; in the order they come on the transcript. When most rows have a code,
     * a row without one and with fewer than two module words (a heading read as a row) is left out.
     */
    static List<ModuleRow> bestModules(Scan scan) {
        List<ModuleRow> fromLines = fromLines(scan);
        // b366: a ruled table read cell by cell is the surest; what it misses (a grade, credits) the other readings may have
        if (scan.table().size() >= 3) {
            List<ModuleRow> out = new ArrayList<>();
            for (ModuleRow t : scan.table()) {
                ModuleRow o = fromLines.stream().filter(x -> same(x, t)).findFirst().orElse(null);
                out.add(o == null ? t : new ModuleRow(t.code() != null ? t.code() : o.code(), t.name(), t.credits() != null ? t.credits() : o.credits(),
                        t.grade() != null ? t.grade() : o.grade(), t.grade() != null ? null : t.gradePoint() != null ? t.gradePoint() : o.gradePoint()));
            }
            return out;
        }
        return fromLines;
    }

    private static List<ModuleRow> fromLines(Scan scan) {
        List<String> passes = scan.passes().isEmpty() ? List.of(scan.text()) : scan.passes();
        record Seen(ModuleRow row, double at, int pass) {
        }
        List<List<Seen>> clusters = new ArrayList<>();
        for (int p = 0; p < passes.size(); p++) {
            List<ModuleRow> rows = modules(passes.get(p));
            for (int i = 0; i < rows.size(); i++) {
                ModuleRow r = rows.get(i);
                Seen seen = new Seen(r, rows.size() == 1 ? 0 : i / (double) (rows.size() - 1), p);
                final int pass = p;
                List<Seen> home = null;
                for (List<Seen> c : clusters) {
                    // two rows of one reading are two modules
                    if (c.stream().noneMatch(o -> o.pass() == pass) && c.stream().anyMatch(o -> same(o.row(), r))) {
                        home = c;
                        break;
                    }
                }
                if (home == null) clusters.add(home = new ArrayList<>());
                home.add(seen);
            }
        }
        long coded = clusters.stream().filter(c -> c.stream().anyMatch(x -> x.row().code() != null)).count();
        List<ModuleRow> out = new ArrayList<>();
        clusters.stream()
                .filter(c -> coded < 3 || coded * 2 < clusters.size() || c.stream().anyMatch(x -> x.row().code() != null || knownWords(x.row().name()) >= 2))
                .sorted(java.util.Comparator.comparingDouble(c -> c.stream().mapToDouble(Seen::at).average().orElse(0)))
                .limit(40)
                .forEach(c -> {
                    List<ModuleRow> rows = c.stream().map(Seen::row).toList();
                    // the name with most module words, then fewest others (a stray letter read at its end)
                    ModuleRow named = rows.stream().max(java.util.Comparator.<ModuleRow>comparingInt(x -> knownWords(x.name()))
                            .thenComparingInt(x -> knownWords(x.name()) - x.name().split(" ").length)).orElseThrow();
                    String grade = vote(rows.stream().map(ModuleRow::grade).toList());
                    out.add(new ModuleRow(vote(rows.stream().map(ModuleRow::code).toList()), named.name(),
                            vote(rows.stream().map(ModuleRow::credits).toList()), grade,
                            grade == null ? vote(rows.stream().map(ModuleRow::gradePoint).toList()) : null));
                });
        return out;
    }

    /** The value most readings give (null when none gives one); on a tie, the first read. */
    private static <T> T vote(List<T> values) {
        Map<T, Integer> n = new java.util.LinkedHashMap<>();
        for (T v : values) if (v != null) n.merge(v, 1, Integer::sum);
        return n.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    /**
     * Two readings of one transcript row: names close enough, or the same code (one character apart, as modules' codes often are only
     * when the names are not far apart either: AGR101 and AGR102 are two modules).
     */
    private static boolean same(ModuleRow a, ModuleRow b) {
        String x = a.name().toUpperCase(Locale.ROOT), y = b.name().toUpperCase(Locale.ROOT);
        int d = distance(x, y), shorter = Math.min(x.length(), y.length());
        if (d <= Math.max(3, shorter / 4)) return true;
        if (a.code() == null || b.code() == null || a.code().length() < 5) return false;
        return a.code().equals(b.code()) ? d <= shorter * 2 / 3 : distance(a.code(), b.code()) <= 1 && d <= shorter / 2;
    }

    private static int knownWords(String name) {
        int n = 0;
        for (String w : name.split(" ")) if (w.length() >= 4 && MODULE_WORDS.contains(w.toUpperCase(Locale.ROOT))) n++;
        return n;
    }

    private static int score(List<ModuleRow> m) {
        int sc = 0;
        for (ModuleRow r : m) sc += 1 + (r.code() != null ? 1 : 0) + (r.grade() != null ? 1 : 0) + (r.credits() != null ? 1 : 0);
        return sc;
    }

    /**
     * b360: a scanned page read three ways: as it is (printed text), and cleaned for handwriting (the paper's colour, seals and borders
     * taken away, the ink made black) read as a page and as words scattered on it. b361: and a fourth for faint or blurred print (a
     * faded transcript photographed in poor light): the page's light evened out and its contrast stretched, grey kept, made larger.
     */
    private List<String> ocrAll(BufferedImage img) throws Exception {
        BufferedImage gray = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = gray.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.dispose();
        BufferedImage ink = ink(img), faint = faint(img);
        // the four readings at once (Tesseract runs as a separate process each)
        // b365: and the faint page made larger: small faded print in a table reads better bigger
        List<java.util.concurrent.CompletableFuture<String>> reads = List.of(read(gray, "6"), read(ink, "4"), read(ink, "11"), read(faint, "6"),
                read(larger(faint, 1.5), "6"));
        List<String> out = new ArrayList<>();
        for (var r : reads) out.add(r.get(90, TimeUnit.SECONDS));
        return out;
    }

    private java.util.concurrent.CompletableFuture<String> read(BufferedImage img, String psm) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return ocr(img, psm);
            } catch (Exception e) {
                log.debug("Scan reading (OCR) of a page failed: {}", e.toString());   // b408 (R-13)
                return "";
            }
        });
    }

    /** A page made larger, smoothly (bicubic). */
    static BufferedImage larger(BufferedImage img, double scale) {
        int w = (int) Math.round(img.getWidth() * scale), h = (int) Math.round(img.getHeight() * scale);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    /**
     * b361: faint print made readable: the grey of each pixel divided by the page's local brightness (uneven light and the paper's
     * tone go), then the darkest part of what is left stretched to the full range; kept in grey, which reads better than black and white
     * when letters are thin or blurred.
     */
    static BufferedImage faint(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] m = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = img.getRGB(x, y);
                m[y * w + x] = (((p >> 16) & 0xff) + ((p >> 8) & 0xff) + (p & 0xff)) / 3;
            }
        }
        double[] n = evened(m, w, h);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        int[] line = new int[w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = (int) Math.max(0, Math.min(255, Math.round((n[y * w + x] * 255 - 140) * 255 / 105.0)));
                line[x] = (v << 16) | (v << 8) | v;
            }
            out.setRGB(0, y, w, 1, line, 0, w);
        }
        return out;
    }

    /** Each value divided by the mean around it (a box about 1/60 of the page wide): 1 is the paper, less is ink. */
    private static double[] evened(int[] m, int w, int h) {
        int r = Math.max(8, Math.max(w, h) / 60);
        long[] sum = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long row = 0;
            for (int x = 0; x < w; x++) {
                row += m[y * w + x];
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row;
            }
        }
        double[] out = new double[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                long s = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0];
                double bg = Math.max(1, s / (double) ((x1 - x0) * (y1 - y0)));
                out[y * w + x] = Math.min(1, m[y * w + x] / bg);
            }
        }
        return out;
    }

    /**
     * The ink of a page in black on white: each pixel's brightest channel (coloured paper, red seals and green borders turn white,
     * black or blue ink stays dark), divided by the page's local brightness (shadows and creases of a photo even out), then a threshold.
     */
    static BufferedImage ink(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] m = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = img.getRGB(x, y);
                m[y * w + x] = Math.max((p >> 16) & 0xff, Math.max((p >> 8) & 0xff, p & 0xff));
            }
        }
        double[] n = evened(m, w, h);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        int[] line = new int[w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int px = n[y * w + x] * 255 < 175 ? 0 : 255;
                line[x] = (px << 16) | (px << 8) | px;
            }
            out.setRGB(0, y, w, 1, line, 0, w);
        }
        return out;
    }

    private String ocr(BufferedImage img, String psm) throws Exception {
        return ocr(img, psm, false);
    }

    private String ocr(BufferedImage img, String psm, boolean tsv) throws Exception {
        Path in = Files.createTempFile("cims-scan", ".png");
        try {
            ImageIO.write(img, "png", in.toFile());
            List<String> cmd = new ArrayList<>(List.of("tesseract", in.toString(), "stdout", "-l", "eng", "--psm", psm));
            if (tsv) cmd.add("tsv");
            ProcessBuilder pb = new ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.environment().put("OMP_THREAD_LIMIT", "1");   // b361: the readings of a page run side by side, one thread each
            Process p = pb.start();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "";
            }
            return new String(out, StandardCharsets.UTF_8);
        } finally {
            Files.deleteIfExists(in);
        }
    }

    private static volatile Boolean tesseract;

    static boolean tesseract() {
        if (tesseract == null) {
            try {
                Process p = new ProcessBuilder("tesseract", "--version").redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                tesseract = p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
            } catch (Exception e) {
                log.warn("Tesseract (scan reading) is not available: {}", e.toString());   // b408 (R-13)
                tesseract = false;
            }
        }
        return tesseract;
    }

    /** A name in title case (small words in lower case). */
    static String titleOf(String s) {
        return title(s);
    }

    private static String title(String s) {
        List<String> small = List.of("in", "of", "and", "the", "for", "to", "on", "with", "at", "by");
        StringBuilder b = new StringBuilder();
        for (String w : s.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (w.isEmpty()) continue;
            if (!b.isEmpty()) b.append(' ');
            b.append(!b.isEmpty() && small.contains(w) ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return b.toString();
    }
}
