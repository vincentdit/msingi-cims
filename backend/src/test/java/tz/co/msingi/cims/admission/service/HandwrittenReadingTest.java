package tz.co.msingi.cims.admission.service;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;

import static org.assertj.core.api.Assertions.assertThat;

/** b360: what OCR makes of handwriting on a certificate, read for what it is. */
class HandwrittenReadingTest {

    @Test
    void namesAreFoundThoughOcrMisreadsOrSplitsThem() {
        var words = OtherAwardReading.words("Mr. / Mrs. RASHID! PBUBA KAR M WALEMWE");
        assertThat(OtherAwardReading.nameIn("RASHID", words)).isTrue();
        assertThat(OtherAwardReading.nameIn("RASHIDI", words)).isTrue();          // Rashidi and Rashid: one name
        assertThat(OtherAwardReading.nameIn("MWALEMWE", words)).isTrue();         // split in two by OCR
        assertThat(OtherAwardReading.nameIn("ABUBAKARI", words)).isTrue();        // PBUBA KAR: two letters off in nine
        assertThat(OtherAwardReading.nameIn("JUMANNE", words)).isFalse();
        assertThat(OtherAwardReading.nameIn("HAMISI", OtherAwardReading.words("HAMIS JUMA"))).isTrue();
        assertThat(OtherAwardReading.nameIn("SAID", OtherAwardReading.words("RASHID"))).isFalse();
    }

    @Test
    void aHandwrittenCertificateNumberIsFound() {
        assertThat(OtherAwardReading.numberIn("CGA2013092 41".replace(" ", ""), "Certificate No. CGA|2013|09|241")).isTrue();
        assertThat(OtherAwardReading.numberIn("CGA201309241", "No CGAI2O13IO9I241")).isTrue();
        assertThat(OtherAwardReading.numberIn("CGA201309241", "No CGA2013O9Z41")).isTrue();   // one character misread
        assertThat(OtherAwardReading.numberIn("CGA201309241", "No CGA2017O8741")).isFalse();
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
