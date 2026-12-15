package tz.co.msingi.cims.common.web;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionLaunch;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** b378 (security assessment L-4): files that run something when opened are refused; ordinary ones pass. */
class UploadSafetyTest {

    private static final String PDF = "application/pdf";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @Test
    void ordinaryPdfsPassAndThoseThatRunSomethingAreRefused() throws Exception {
        assertThatCode(() -> UploadSafety.check(pdf(d -> { }), PDF, "scan.pdf")).doesNotThrowAnyException();
        // a link to a web page the reader clicks is fine (certificates carry verification links)
        assertThatCode(() -> UploadSafety.check(pdf(d -> link(d, uri())), PDF, "link.pdf")).doesNotThrowAnyException();

        assertUnsafe(pdf(d -> d.getDocumentCatalog().setOpenAction(js())), "runs an action when it is opened");
        assertUnsafe(pdf(d -> link(d, launch())), "has a link or button that runs something");
        assertUnsafe(pdf(UploadSafetyTest::embed), "has other files hidden inside it");
        PDActionURI chained = uri();
        chained.getCOSObject().setItem(COSName.getPDFName("Next"), js().getCOSObject());
        assertUnsafe(pdf(d -> link(d, chained)), "has a link or button that runs something");
    }

    @Test
    void aPdfTheReaderCannotParseIsCheckedByItsText() {
        assertThatCode(() -> UploadSafety.check("%PDF-1.4\n% scan\n%%EOF".getBytes(StandardCharsets.ISO_8859_1), PDF, "old.pdf")).doesNotThrowAnyException();
        assertUnsafe("%PDF-1.4\n1 0 obj << /S /Launch /F (cmd.exe) >> endobj broken".getBytes(StandardCharsets.ISO_8859_1), "Launch");
        // a name spelt with #xx escapes is read as what it says
        assertUnsafe("%PDF-1.4\n1 0 obj << /S /J#61vaScript /JS (app.alert(1)) >> broken".getBytes(StandardCharsets.ISO_8859_1), "JavaScript");
    }

    @Test
    void officeFilesWithMacrosAreRefused() throws Exception {
        assertThatCode(() -> UploadSafety.check(zip(Map.of("word/document.xml", "<w:document/>")), DOCX, "notes.docx")).doesNotThrowAnyException();
        assertUnsafe(zip(Map.of("word/document.xml", "<w:document/>", "word/vbaProject.bin", "x")), DOCX, "contains macros");
        assertUnsafe(zip(Map.of("xl/activeX/activeX1.xml", "<ax/>")), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "ActiveX");

        assertThatCode(() -> UploadSafety.check(ole(List.of("WordDocument")), "application/msword", "old.doc")).doesNotThrowAnyException();
        assertUnsafe(ole(List.of("WordDocument", "Macros")), "application/msword", "contains macros");
        assertUnsafe(ole(List.of("Workbook", "_VBA_PROJECT_CUR")), "application/vnd.ms-excel", "contains macros");
    }

    @Test
    void picturesAndTextAreNotOpened() {
        assertThatCode(() -> UploadSafety.check(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}, "image/jpeg", "p.jpg")).doesNotThrowAnyException();
        assertThatCode(() -> UploadSafety.check("/JavaScript".getBytes(), "text/plain", "a.txt")).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------ helpers

    private static void assertUnsafe(byte[] data, String why) {
        assertUnsafe(data, PDF, why);
    }

    private static void assertUnsafe(byte[] data, String type, String why) {
        assertThatThrownBy(() -> UploadSafety.check(data, type, "file"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining(why).hasMessageContaining("not accepted");
    }

    private static byte[] pdf(Consumer<PDDocument> change) throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.addPage(new PDPage());
            change.accept(d);
            d.save(out);
            return out.toByteArray();
        }
    }

    private static PDActionJavaScript js() {
        return new PDActionJavaScript("app.alert('hi')");
    }

    private static PDActionLaunch launch() {
        PDActionLaunch l = new PDActionLaunch();
        l.getCOSObject().setString(COSName.F, "cmd.exe");
        return l;
    }

    private static PDActionURI uri() {
        PDActionURI u = new PDActionURI();
        u.setURI("https://example.com/verify");
        return u;
    }

    private static void link(PDDocument d, org.apache.pdfbox.pdmodel.interactive.action.PDAction a) {
        try {
            PDAnnotationLink l = new PDAnnotationLink();
            l.setRectangle(new PDRectangle(10, 10, 100, 20));
            l.setAction(a);
            d.getPage(0).getAnnotations().add(l);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void embed(PDDocument d) {
        try {
            PDComplexFileSpecification fs = new PDComplexFileSpecification();
            fs.setFile("run.exe");
            fs.setEmbeddedFile(new PDEmbeddedFile(d, new ByteArrayInputStream("MZ".getBytes())));
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(Map.of("run.exe", fs));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(d.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            d.getDocumentCatalog().setNames(names);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] ole(List<String> entries) throws Exception {
        try (POIFSFileSystem fs = new POIFSFileSystem(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String e : entries) {
                if (e.startsWith("_VBA") || e.equals("Macros")) fs.getRoot().createDirectory(e);
                else fs.getRoot().createDocument(e, new ByteArrayInputStream(new byte[600]));
            }
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }
}
