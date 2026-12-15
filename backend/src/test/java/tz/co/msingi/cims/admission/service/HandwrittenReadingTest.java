package tz.co.msingi.cims.admission.service;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;

import static org.assertj.core.api.Assertions.assertThat;

/** b360: what OCR makes of handwriting on a certificate, read for what it is. */
class HandwrittenReadingTest {

    @Test
    void namesAreFoundThoughOcrMisreadsOrSplitsThem() {
        var words = OtherAwardReading.words("Mr. / Mrs. HAMID! PBUBA KAR M KILEMBE");
        assertThat(OtherAwardReading.nameIn("HAMID", words)).isTrue();
        assertThat(OtherAwardReading.nameIn("HAMIDI", words)).isTrue();           // Hamidi and Hamid: one name
        assertThat(OtherAwardReading.nameIn("MKILEMBE", words)).isTrue();         // split in two by OCR
        assertThat(OtherAwardReading.nameIn("ABUBAKARI", words)).isTrue();        // PBUBA KAR: two letters off in nine
        assertThat(OtherAwardReading.nameIn("JUMANNE", words)).isFalse();
        assertThat(OtherAwardReading.nameIn("HAMISI", OtherAwardReading.words("HAMIS JUMA"))).isTrue();
        assertThat(OtherAwardReading.nameIn("SAID", OtherAwardReading.words("HAMID"))).isFalse();
    }

    @Test
    void aHandwrittenCertificateNumberIsFound() {
        assertThat(OtherAwardReading.numberIn("CGA9999092 41".replace(" ", ""), "Certificate No. CGA|9999|09|241")).isTrue();
        assertThat(OtherAwardReading.numberIn("CGA999909241", "No CGAI9999IO9I241")).isTrue();
        assertThat(OtherAwardReading.numberIn("CGA999909241", "No CGA9999O9Z41")).isTrue();   // one character misread
        assertThat(OtherAwardReading.numberIn("CGA999909241", "No CGA9997O8741")).isFalse();
    }

    @Test
    void aHandwrittenAwardIsPutRight() {
        assertThat(OtherAwardReading.fixAward("Certificate in Gener Agr Culture")).isEqualTo("CERTIFICATE IN GENERAL AGRICULTURE");
        assertThat(OtherAwardReading.fixAward("Certificate in GENERAL AGRiCuLTURS")).isEqualTo("CERTIFICATE IN GENERAL AGRICULTURE");
        assertThat(OtherAwardReading.fixAward("Diploma in Mining")).isEqualTo("DIPLOMA IN Mining");
    }

    @Test
    void theInkIsKeptAndTheColouredPaperGoes() {
        BufferedImage img = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(240, 200, 215));   // pink paper
        g.fillRect(0, 0, 200, 100);
        g.setColor(new Color(200, 30, 40));     // a red seal
        g.fillOval(130, 20, 50, 50);
        g.setColor(new Color(20, 20, 60));      // blue-black ink
        g.fillRect(20, 40, 60, 6);
        g.dispose();
        BufferedImage ink = OtherAwardReading.ink(img);
        assertThat(ink.getRGB(50, 43) & 0xff).isZero();
        assertThat(ink.getRGB(10, 10) & 0xff).isEqualTo(255);
        assertThat(ink.getRGB(155, 45) & 0xff).isEqualTo(255);
    }
}
