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
    private static final Pattern MODULE = Pattern.compile(
            "^\\s*(?:\\d{1,2}[.)]?\\s+)?(?:([A-Z]{2,5}\\s?-?\\d{3,4}[A-Z]?)\\s+)?([A-Za-z][A-Za-z ,&()'/.-]{2,80}?)\\s+(?:(\\d{1,2}(?:\\.\\d)?)\\s+)?(A|B\\+|B|C|D|E|F)\\s*$");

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
        for (String line : all.split("\\R")) {
            Matcher m = AWARD.matcher(line);
            while (m.find()) {
                String s = m.group(1).replaceAll("\\s+", " ").trim();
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
        // modules on the transcript: lines ending with a grade
        List<ModuleRow> modules = new ArrayList<>();
        for (String line : (tran.isBlank() ? cert : tran).split("\\R")) {
            Matcher mm = MODULE.matcher(line.replaceAll("\\s{2,}", "  ").trim());
            if (!mm.matches()) continue;
            String nm = mm.group(2).trim();
            if (nm.split("\\s+").length > 8 || nm.toLowerCase(Locale.ROOT).matches(".*\\b(gpa|grade|total|average|key|class)\\b.*")) continue;
            Integer credits = mm.group(3) == null ? null : (int) Math.round(Double.parseDouble(mm.group(3)));
            modules.add(new ModuleRow(mm.group(1) == null ? null : mm.group(1).replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT), title(nm), credits,
                    mm.group(4).toUpperCase(Locale.ROOT)));
            if (modules.size() >= 40) break;
        }
        return new Reading(true, null, name, found, missing, award, country, institution, numberFound, modules, cert.length(), tran.length());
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
        List<String> small = List.of("in", "of", "and", "the", "for");
        StringBuilder b = new StringBuilder();
        for (String w : s.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (w.isEmpty()) continue;
            if (!b.isEmpty()) b.append(' ');
            b.append(!b.isEmpty() && small.contains(w) ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return b.toString();
    }
}
