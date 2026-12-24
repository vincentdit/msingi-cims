package tz.co.msingi.cims.common.web;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * b378 (security assessment L-4): what people upload is opened later by staff (applicants' certificates, help desk attachments,
 * assignments), so a file that can run something when it is opened is refused, with a plain reason: a PDF with JavaScript, an
 * action that launches a program or opens a web page by itself, or files hidden inside it; an Office file with macros (also one
 * renamed from .docm or .xlsm). Ordinary scans, Word, Excel and PowerPoint files pass. It reads the file's structure only, with no
 * outside service and no extra memory to speak of; a PDF that cannot be read at all is refused, since staff could not open it
 * either.
 */
public final class UploadSafety {

    /** PDF actions that run or open something by themselves. */
    private static final Set<String> ACTIVE = Set.of("JavaScript", "Launch", "ImportData", "SubmitForm", "Rendition", "RichMediaExecute", "GoToE");
    private static final int MAX_PDF_PAGES_CHECKED = 500;

    private UploadSafety() {
    }

    /** Refuses a file that carries active content; does nothing for pictures and plain text. */
    public static void check(byte[] data, String contentType, String name) {
        if (data == null) return;
        String shown = name == null || name.isBlank() ? "The file" : name;
        if (contentType == null) { VirusScan.check(data, shown); return; }
        if ("application/pdf".equals(contentType)) checkPdf(data, shown);
        else if (contentType.startsWith("application/vnd.openxmlformats-officedocument")) checkOoxml(data, shown);
        else if (contentType.startsWith("application/msword") || contentType.startsWith("application/vnd.ms-")) checkOle(data, shown);
        VirusScan.check(data, shown);   // b475 (L-4): and ClamAV, pictures and text too
    }

    // ------------------------------------------------------------------ PDF

    static void checkPdf(byte[] data, String name) {
        try (PDDocument doc = Loader.loadPDF(data, "", null, null, MemoryUsageSetting.setupMainMemoryOnly(32L * 1024 * 1024).streamCache)) {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSDictionary names = dict(catalog.getDictionaryObject(COSName.NAMES));
            if (names != null && names.getDictionaryObject(COSName.JAVA_SCRIPT) != null) refuse(name, "contains JavaScript");
            if (names != null && names.getDictionaryObject(COSName.EMBEDDED_FILES) != null) refuse(name, "has other files hidden inside it");
            if (activeAction(catalog.getDictionaryObject(COSName.OPEN_ACTION), 0)) refuse(name, "runs an action when it is opened");
            if (actionsIn(catalog.getDictionaryObject(COSName.AA))) refuse(name, "runs actions by itself");
            COSDictionary form = dict(catalog.getDictionaryObject(COSName.ACRO_FORM));
            if (form != null && form.getDictionaryObject(COSName.getPDFName("XFA")) != null) refuse(name, "is a dynamic (XFA) form");
            int n = 0;
            for (PDPage page : doc.getPages()) {
                if (++n > MAX_PDF_PAGES_CHECKED) break;
                if (actionsIn(page.getCOSObject().getDictionaryObject(COSName.AA))) refuse(name, "runs actions by itself");
                for (PDAnnotation a : page.getAnnotations()) {
                    COSDictionary ad = a.getCOSObject();
                    if (activeAction(ad.getDictionaryObject(COSName.A), 0) || actionsIn(ad.getDictionaryObject(COSName.AA))) {
                        refuse(name, "has a link or button that runs something");
                    }
                    if ("FileAttachment".equals(ad.getNameAsString(COSName.SUBTYPE))) refuse(name, "has other files attached inside it");
                }
            }
        } catch (InvalidPasswordException e) {
            throw new BusinessRuleException("FILE_PROTECTED", name + " is protected with a password. Upload it without the password.");
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessRuleException b) throw b;
            // a PDF the reader cannot make sense of: its raw text must not name anything active either
            rawPdfCheck(data, name);
        }
    }

    /** The PDF's bytes as text, names with #xx escapes decoded (/J#61vaScript is /JavaScript). */
    static void rawPdfCheck(byte[] data, String name) {
        String raw = new String(data, java.nio.charset.StandardCharsets.ISO_8859_1);
        StringBuilder t = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '#' && i + 2 < raw.length() && Character.digit(raw.charAt(i + 1), 16) >= 0 && Character.digit(raw.charAt(i + 2), 16) >= 0) {
                t.append((char) Integer.parseInt(raw.substring(i + 1, i + 3), 16));
                i += 2;
            } else {
                t.append(c);
            }
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/(JavaScript|JS|Launch|EmbeddedFiles?|RichMedia|XFA|ImportData)(?![A-Za-z0-9])").matcher(t);
        if (m.find()) refuse(name, "contains active content (" + m.group(1) + ")");
    }

    private static boolean actionsIn(COSBase aa) {
        COSDictionary d = dict(aa);
        if (d == null) return false;
        for (COSName k : d.keySet()) if (activeAction(d.getDictionaryObject(k), 0)) return true;
        return false;
    }

    /** An action, and the ones chained after it (Next), that runs or opens something. */
    private static boolean activeAction(COSBase a, int depth) {
        if (depth > 20) return true;   // an endless chain is not something a scan or a Word export makes
        COSDictionary d = dict(a);
        if (d == null) return false;
        String s = d.getNameAsString(COSName.S);
        if (s != null && ACTIVE.contains(s)) return true;
        COSBase next = d.getDictionaryObject(COSName.getPDFName("Next"));
        if (next instanceof org.apache.pdfbox.cos.COSArray arr) {
            for (COSBase b : arr) if (activeAction(b instanceof org.apache.pdfbox.cos.COSObject o ? o.getObject() : b, depth + 1)) return true;
            return false;
        }
        return next != null && activeAction(next, depth + 1);
    }

    private static COSDictionary dict(COSBase b) {
        if (b instanceof org.apache.pdfbox.cos.COSObject o) b = o.getObject();
        return b instanceof COSDictionary d ? d : null;
    }

    // ------------------------------------------------------------------ Office

    /** docx, xlsx, pptx: a ZIP; macros live in vbaProject.bin (a .docm renamed .docx still has it), ActiveX in activeX/. */
    static void checkOoxml(byte[] data, String name) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            int entries = 0;
            while ((e = zip.getNextEntry()) != null) {
                if (++entries > 10_000) refuse(name, "is not an ordinary Office file");
                String n = e.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith("vbaproject.bin") || n.endsWith("vbadata.xml")) refuse(name, "contains macros");
                if (n.contains("/activex/")) refuse(name, "contains ActiveX controls");
                if (n.contains("/embeddings/") && (n.endsWith(".bin") || n.endsWith(".exe") || n.endsWith(".docm") || n.endsWith(".xlsm"))) {
                    refuse(name, "has a program or a file with macros embedded in it");
                }
            }
        } catch (IOException ex) {
            throw new BusinessRuleException("FILE_DAMAGED", name + " could not be read. Save it again and upload the new file.");
        }
    }

    /** doc, xls, ppt: an OLE file; macros are a "Macros" or "_VBA_PROJECT_CUR" storage. */
    static void checkOle(byte[] data, String name) {
        try (org.apache.poi.poifs.filesystem.POIFSFileSystem fs = new org.apache.poi.poifs.filesystem.POIFSFileSystem(new ByteArrayInputStream(data))) {
            var root = fs.getRoot();
            if (root.hasEntry("Macros") || root.hasEntry("_VBA_PROJECT_CUR") || root.hasEntry("_VBA_PROJECT") || root.hasEntry("VBA")) {
                refuse(name, "contains macros");
            }
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof BusinessRuleException b) throw b;
            throw new BusinessRuleException("FILE_DAMAGED", name + " could not be read. Save it again and upload the new file.");
        }
    }

    private static void refuse(String name, String why) {
        throw new BusinessRuleException("FILE_UNSAFE", name + " " + why + ", so it is not accepted: files uploaded here are opened by "
                + "other people. Save it again without that (for a PDF: print it to a new PDF; for Office: save as .docx, .xlsx or .pptx "
                + "without macros) and upload the new file.");
    }
}
