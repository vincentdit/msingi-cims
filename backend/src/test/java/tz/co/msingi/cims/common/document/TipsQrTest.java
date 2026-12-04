package tz.co.msingi.cims.common.document;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** b189: Lipa kwa Simu (TIPS) merchant QR codes: read from a picture, checked and parsed. */
public class TipsQrTest {

    /** A TIPS merchant QR text with a correct CRC (EMVCo merchant-presented format). */
    public static String sample(String lipaNamba, String name) {
        String acc = "0014tz.go.bot.tips" + "010502501" + "02" + String.format("%02d", lipaNamba.length()) + lipaNamba;
        String s = "000201" + "010211" + "26" + String.format("%02d", acc.length()) + acc + "52044131" + "5303834" + "5802TZ"
                + "59" + String.format("%02d", name.length()) + name + "6006DODOMA" + "6304";
        return s + String.format("%04X", TipsQr.crc16(s));
    }

    @Test
    void parsesAMerchantAndRefusesABrokenCode() {
        String qr = sample("123456789", "MSINGI TECHNOLOGIES");
        TipsQr.Merchant m = TipsQr.parse(qr).orElseThrow();
        assertThat(m.lipaNamba()).isEqualTo("123456789");
        assertThat(m.name()).isEqualTo("MSINGI TECHNOLOGIES");
        assertThat(m.city()).isEqualTo("DODOMA");
        assertThat(TipsQr.parse(qr.replace("123456789", "123456780"))).isEmpty();          // the CRC no longer matches
        assertThat(TipsQr.parse("https://example.com")).isEmpty();
        // a real TIPS code from a Mixx by Yas merchant (its CRC is checked as printed)
        assertThat(TipsQr.crcOk("00020101021226400014tz.go.bot.tips01050250102091598319465204413153038345802TZ5918VINCENT JACOB MARO"
                + "6006UBUNGO610516103622203092271598300705110026304BD98")).isTrue();
    }

    @Test
    void readsTheCodeFromAPictureEvenWhenSmallInAPhoto() throws Exception {
        String qr = sample("123456789", "MSINGI TECHNOLOGIES");
        BufferedImage code = ImageIO.read(new ByteArrayInputStream(QrCodes.png(qr, 150)));
        BufferedImage photo = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = photo.createGraphics();
        g.setColor(new Color(30, 60, 150));
        g.fillRect(0, 0, 600, 800);
        g.drawImage(code, 220, 300, null);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(photo, "jpg", out);
        assertThat(TipsQr.read(out.toByteArray())).contains(qr);
        assertThat(TipsQr.read("not an image".getBytes())).isEmpty();
    }
}
