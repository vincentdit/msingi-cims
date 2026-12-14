package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

    public record ModuleRow(String code, String name, Integer credits, String grade) {
    }

    /**
     * What the scans show. {@code name}: MATCH (the applicant's first name and surname are there), PARTIAL (some of the names) or
     * NOT_FOUND; {@code available} false when the scans could not be read (no text and no Tesseract).
     */
    public record Reading(boolean available, String note, String name, List<String> namesFound, List<String> namesMissing,
                          String award, String country, String institution, boolean numberFound, List<ModuleRow> modules,
                          int certificateCharacters, int transcriptCharacters) {
    }

    private static final int MAX_PAGES = 3;
    private static final Pattern AWARD = Pattern.compile(
            "\\b((?:basic\\s+|advanced\\s+|higher\\s+|national\\s+|ordinary\\s+)?(?:technician\\s+)?(?:certificate|diploma|degree|bachelor(?:'s)?(?:\\s+degree)?)"
                    + "\\s+(?:in|of)\\s+[a-z][a-z ,&()'-]{2,80})", Pattern.CASE_INSENSITIVE);

    private final AwardInstitutionDirectory institutions;

    public Reading read(ApplicantQualification q, byte[] certificate, String certificateType, byte[] transcript, String transcriptType) {
        String cert = certificate == null ? "" : text(certificate, certificateType);
        String tran = transcript == null ? "" : text(transcript, transcriptType);
        String all = (cert + "\n" + tran).trim();
        if (all.length() < 20) {
            return new Reading(false, tesseract() ? "The scans have no text CIMS can read: check them by eye."
                    : "CIMS cannot read scanned pages on this server (Tesseract is not installed): check them by eye.",
                    "NOT_FOUND", List.of(), List.of(), null, null, null, false, List.of(), cert.length(), tran.length());
        }
        String upper = norm(all);
        // the applicant's names on the certificate (or the transcript)
        Applicant a = q.getApplicant();
        List<String> found = new ArrayList<>(), missing = new ArrayList<>();
        for (String n : names(a)) (upper.contains(" " + n + " ") ? found : missing).add(n);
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
                if (s.length() > best) {
                    best = s.length();
                    award = title(s);
                }
            }
        }
        // the country: named in the text, or a city or body of it
        String country = Countries.inName(all).orElse(null);
        // a listed institution named in the text (the longest)
        String institution = institutions.named(all).orElse(null);
        // the certificate number
        String number = q.getIndexNumber() == null ? "" : q.getIndexNumber().replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        boolean numberFound = number.length() >= 3 && all.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT).contains(number);
        // modules on the transcript (b354: as transcripts lay them out, with or without codes, credits and points)
        List<ModuleRow> modules = modules(tran.isBlank() ? cert : tran);
        return new Reading(true, null, name, found, missing, award, country, institution, numberFound, modules, cert.length(), tran.length());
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
            if (g < 1) continue;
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

    /** The text of a scan: a PDF's own text, else the words Tesseract reads in its pages (or in the image). */
    String text(byte[] data, String type) {
        try {
            if ("application/pdf".equals(type)) {
                try (PDDocument doc = PDDocument.load(data)) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    stripper.setEndPage(MAX_PAGES);
                    String t = stripper.getText(doc);
                    if (t != null && t.replaceAll("\\s", "").length() >= 40) return t;
                    StringBuilder b = new StringBuilder();
                    PDFRenderer r = new PDFRenderer(doc);
                    for (int i = 0; i < Math.min(doc.getNumberOfPages(), MAX_PAGES); i++) {
                        b.append(ocr(r.renderImageWithDPI(i, 250, ImageType.GRAY))).append('\n');
                    }
                    return b.toString();
                }
            }
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(data));
            return img == null ? "" : ocr(img);
        } catch (Exception e) {
            log.warn("A scan could not be read: {}", e.getMessage());
            return "";
        }
    }

    private String ocr(BufferedImage img) throws Exception {
        if (!tesseract()) return "";
        Path in = Files.createTempFile("cims-scan", ".png");
        try {
            ImageIO.write(img, "png", in.toFile());
            Process p = new ProcessBuilder("tesseract", in.toString(), "stdout", "-l", "eng", "--psm", "6")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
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
                tesseract = false;
            }
        }
        return tesseract;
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
