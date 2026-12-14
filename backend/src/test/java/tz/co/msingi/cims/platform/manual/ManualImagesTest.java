package tz.co.msingi.cims.platform.manual;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** b358: the manual's screenshots drawn for a college: its colour, its initials or logo, its name where the demonstration's was. */
class ManualImagesTest {

    private static final Color MAROON = new Color(0x8B, 0x1E, 0x3F);

    private static byte[] resource(String path) throws Exception {
        try (InputStream in = ManualImagesTest.class.getResourceAsStream(path)) {
            return in.readAllBytes();
        }
    }

    private static int distance(int rgb, Color c) {
        int dr = ((rgb >> 16) & 0xff) - c.getRed(), dg = ((rgb >> 8) & 0xff) - c.getGreen(), db = (rgb & 0xff) - c.getBlue();
        return (int) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    @Test
    void theDemonstrationColourBecomesTheCollegesAndOtherColoursStay() {
        BufferedImage img = new BufferedImage(3, 1, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, ManualImages.DEMO_PRIMARY.getRGB());
        img.setRGB(1, 0, Color.WHITE.getRGB());
        img.setRGB(2, 0, new Color(0x12, 0x71, 0x5B).getRGB());
        ManualImages.recolour(img, ManualImages.DEMO_PRIMARY, MAROON);
        assertThat(distance(img.getRGB(0, 0), MAROON)).isLessThan(12);
        assertThat(img.getRGB(1, 0) & 0xffffff).isEqualTo(0xffffff);
        assertThat(distance(img.getRGB(2, 0), new Color(0x12, 0x71, 0x5B))).isLessThan(3);
    }

    @Test
    void theHeaderShowsTheCollege() throws Exception {
        JsonNode marks = new ObjectMapper().readTree(resource("/manual/marks.json"));
        assertThat(marks.has("image9.jpg")).isTrue();
        assertThat(marks.get("image9.jpg").toString()).contains("BADGE", "SHORT", "NAME");
        byte[] jpeg = resource("/manual/img/image9.jpg");
        ManualImages.Brand brand = new ManualImages.Brand("St. Thomas Institute of Management and Technology - Songea", "STIMAT", "REG/BTP/008",
                "0677088865", "principal@stimat.ac.tz", MAROON, null, null);
        BufferedImage before = ImageIO.read(new ByteArrayInputStream(jpeg));
        BufferedImage after = ImageIO.read(new ByteArrayInputStream(ManualImages.draw(jpeg, marks.get("image9.jpg"), brand)));
        assertThat(after.getWidth()).isEqualTo(before.getWidth());
        // the initials mark is the college's colour, no longer the demonstration's
        assertThat(distance(after.getRGB(24, 27), MAROON)).isLessThan(40);
        assertThat(distance(before.getRGB(24, 27), ManualImages.DEMO_PRIMARY)).isLessThan(40);
        // the short name is drawn where MDTC was (it differs from the screenshot there)
        int changed = 0;
        for (int x = 66; x < 120; x++) for (int y = 13; y < 24; y++) if (distance(after.getRGB(x, y), new Color(before.getRGB(x, y))) > 60) changed++;
        assertThat(changed).isGreaterThan(40);
        assertThat(brand.initials()).isEqualTo("STIMAT".length() <= 4 ? "STIMAT" : "ST");
    }
}
