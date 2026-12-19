package tz.co.msingi.cims.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.service.OtherAwardReading;
import tz.co.msingi.cims.reference.AwardInstitutionDirectory;

/** b345: CIMS reads a certificate and transcript and suggests what the officers check. */
class OtherAwardReadingTest {

    private final AwardInstitutionDirectory directory = mock(AwardInstitutionDirectory.class);
    private final OtherAwardReading reading = new OtherAwardReading(directory);

    private static ApplicantQualification award() {
        Applicant a = new Applicant();
        a.setFirstName("Wilson");
        a.setMiddleName("John");
        a.setSurname("Mwangomo");
        ApplicantQualification q = new ApplicantQualification();
        q.setApplicant(a);
        q.setIndexNumber("C9990909");
        return q;
    }

    private static byte[] pdf(String... lines) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
                c.beginText();
                c.setFont(new PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 12);
                c.setLeading(16);
                c.newLineAtOffset(50, 720);
                for (String l : lines) {
                    c.showText(l);
                    c.newLine();
                }
                c.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void aPdfCertificateAndTranscriptAreRead() throws Exception {
        when(directory.named(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.of("Lita Madaba"));
        byte[] cert = pdf("LIVESTOCK TRAINING AGENCY MADABA", "This is to certify that WILSON JOHN MWANGOMO",
                "was awarded the Certificate in General Agriculture", "Certificate No. C9990909", "Songea, Tanzania");
        byte[] tran = pdf("ACADEMIC TRANSCRIPT", "AGR101 Crop Production 10 A", "AGR102 Animal Feeding 10 B+", "COM103 Communication Skills 5 C",
                "GPA 3.9");
        OtherAwardReading.Reading r = reading.read(award(), cert, "application/pdf", tran, "application/pdf");
        assertThat(r.available()).isTrue();
        assertThat(r.name()).isEqualTo("MATCH");
        assertThat(r.award()).isEqualTo("Certificate in General Agriculture");
        assertThat(r.country()).isEqualTo("Tanzania");
        assertThat(r.institution()).isEqualTo("Lita Madaba");
        assertThat(r.numberFound()).isTrue();
        assertThat(r.modules()).extracting(OtherAwardReading.ModuleRow::code).containsExactly("AGR101", "AGR102", "COM103");
        assertThat(r.modules()).extracting(OtherAwardReading.ModuleRow::grade).containsExactly("A", "B+", "C");
        assertThat(r.modules().get(1).credits()).isEqualTo(10);
    }

    @Test
    void anotherPersonsCertificateIsNoticed() throws Exception {
        when(directory.named(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        byte[] cert = pdf("This is to certify that AMINA HASSAN JUMA", "was awarded the Diploma in Business Administration", "Nairobi");
        OtherAwardReading.Reading r = reading.read(award(), cert, "application/pdf", null, null);
        assertThat(r.name()).isEqualTo("NOT_FOUND");
        assertThat(r.country()).isEqualTo("Kenya");
        assertThat(r.numberFound()).isFalse();
    }

    @Test
    void aScannedPhotoIsReadWithTesseract() throws Exception {
        Assumptions.assumeTrue(new ProcessBuilder("tesseract", "--version").start().waitFor() == 0);
        when(directory.named(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        BufferedImage img = new BufferedImage(1400, 420, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1400, 420);
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 40));
        g.drawString("This is to certify that WILSON MWANGOMO", 40, 100);
        g.drawString("was awarded the Certificate in General Agriculture", 40, 180);
        g.drawString("Dodoma Tanzania", 40, 260);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        OtherAwardReading.Reading r = reading.read(award(), out.toByteArray(), "image/png", null, null);
        assertThat(r.available()).isTrue();
        assertThat(r.name()).isEqualTo("MATCH");
        assertThat(r.country()).isEqualTo("Tanzania");
    }

    /** b354: modules as transcripts lay them out: codes apart or joined, serials, credits, points and remarks after the grade, table marks. */
    @Test
    void modulesAreReadInTheLayoutsTranscriptsUse() {
        String text = """
                ACADEMIC TRANSCRIPT
                Name of Candidate: ALLY HASSAN SHIRIMA      Registration No: NS0816/0129/2015
                Code | Module Name | Credits | Grade | Points
                1. AGT 04101 | Introduction to Agriculture | 10 | B+ | 40
                2 AGT04102 Soil Science and Fertility 12 A 60
                CMT-103 Communication Skills 7.5 C PASS
                Crop Protection   B
                | GST 04105 | Development Studies | 9 | F | 0 | FAIL |
                Total credits 38.5
                GPA 3.4
                Key to grades: A 5, B+ 4, B 3
                """;
        var m = OtherAwardReading.modules(text);
        assertThat(m).extracting(OtherAwardReading.ModuleRow::code).containsExactly("AGT04101", "AGT04102", "CMT103", null, "GST04105");
        assertThat(m).extracting(OtherAwardReading.ModuleRow::name)
                .containsExactly("Introduction to Agriculture", "Soil Science and Fertility", "Communication Skills", "Crop Protection", "Development Studies");
        assertThat(m).extracting(OtherAwardReading.ModuleRow::credits).containsExactly(10, 12, 8, null, 9);
        assertThat(m).extracting(OtherAwardReading.ModuleRow::grade).containsExactly("B+", "A", "C", "B", "F");
    }

    /** b355: an award's name broken at the end of a line is read whole. */
    @Test
    void anAwardBrokenAcrossLinesIsReadWhole() {
        assertThat(OtherAwardReading.continuation("agement", "Technician Certificate in Records Man")).isEqualTo("agement");
        assertThat(OtherAwardReading.continuation("Management", "Technician Certificate in Records")).isEqualTo(" Management");
        assertThat(OtherAwardReading.continuation("awarded on 12 May 2013", "Technician Certificate in Records Management")).isEmpty();
        assertThat(OtherAwardReading.continuation("This is to certify that", "Certificate in Records")).isEmpty();
    }
}
