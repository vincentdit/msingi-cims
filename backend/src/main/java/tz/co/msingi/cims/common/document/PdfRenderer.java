package tz.co.msingi.cims.common.document;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Renders well-formed XHTML (with CSS for print) to PDF using openhtmltopdf. */
public final class PdfRenderer {

    /**
     * b419 (rest of review R-5): the maintained openhtmltopdf (PDFBox 3) lays out two things differently from 1.0.10: its normal
     * line height is tighter, and an inline image (a college's logo in a table cell) gets the font's descent below it. These two
     * defaults put the documents back where they were; they come first in the head, so any template that sets its own wins.
     * Checked on the 82 documents the tests produce (letters, receipts, invoices, statements, ID cards, certificates, posters,
     * manuals, reports): text unchanged, layout within 3 pt for most, the rest checked by eye.
     */
    static final String COMPATIBLE_DEFAULTS = "<style>html { line-height: 1.175; } img { vertical-align: middle; }</style>";

    private PdfRenderer() {
    }

    public static byte[] render(String xhtml, String title) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = new PdfRendererBuilder();
            b.useFastMode();
            b.withHtmlContent(withDefaults(tz.co.msingi.cims.common.ProgrammeCodes.scrub(xhtml)), null);
            b.toStream(out);
            b.withProducer("CIMS - Msingi Technologies Ltd");
            b.run();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not render " + title, e);
        }
    }

    static String withDefaults(String xhtml) {
        int head = xhtml.indexOf("<head>");
        return head < 0 ? xhtml : xhtml.substring(0, head + 6) + COMPATIBLE_DEFAULTS + xhtml.substring(head + 6);
    }
}
