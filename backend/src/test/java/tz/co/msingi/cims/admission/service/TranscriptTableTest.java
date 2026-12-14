package tz.co.msingi.cims.admission.service;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** b366: a transcript printed as a ruled table (Code | Course Title | Unit | Grade | Points) is read cell by cell. */
class TranscriptTableTest {

    private static final String[][] ROWS = {
            {"Code", "Course Title", "Unit", "Grade", "Points"},
            {"SWT04101", "Basics of Social Work", "1", "B", "3.0"},
            {"SWT04102", "Social Work Values and Ethics", "1", "A", "4.0"},
            {"SWT04106", "Fundamentals of Sociology", "1", "B", "3.0"},
            {"SWT04212", "Block Field Work", "2", "C", "4.0"},
            {"", "Total", "5", "", "14.0"},
    };

    @Test
    void aRuledTableIsReadRowByRow() throws Exception {
        assumeTrue(tesseract(), "tesseract is not installed");
        int[] x = {60, 360, 1260, 1420, 1580, 1780};
        int rowH = 70, top = 200;
        BufferedImage page = new BufferedImage(1900, top + rowH * ROWS.length + 300, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = page.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, page.getWidth(), page.getHeight());
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 34));
        g.drawString("ACADEMIC TRANSCRIPT", 600, 120);
        g.setStroke(new BasicStroke(3));
        for (int r = 0; r <= ROWS.length; r++) g.drawLine(x[0], top + r * rowH, x[x.length - 1], top + r * rowH);
        for (int c : x) g.drawLine(c, top, c, top + ROWS.length * rowH);
        for (int r = 0; r < ROWS.length; r++) {
            for (int c = 0; c < ROWS[r].length; c++) g.drawString(ROWS[r][c], x[c] + 16, top + r * rowH + 48);
        }
        g.dispose();
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(page, "png", png);

        OtherAwardReading.Scan scan = new OtherAwardReading(null).scan(png.toByteArray(), "image/png");
        List<OtherAwardReading.ModuleRow> m = OtherAwardReading.bestModules(scan);
        assertThat(m).extracting(OtherAwardReading.ModuleRow::code).containsExactly("SWT04101", "SWT04102", "SWT04106", "SWT04212");
        assertThat(m).extracting(OtherAwardReading.ModuleRow::name)
                .containsExactly("Basics of Social Work", "Social Work Values and Ethics", "Fundamentals of Sociology", "Block Field Work");
        assertThat(m).extracting(OtherAwardReading.ModuleRow::credits).containsExactly(1, 1, 1, 2);
        assertThat(m).extracting(OtherAwardReading.ModuleRow::grade).containsExactly("B", "A", "B", "C");
    }

    @Test
    void wordsRunTogetherAreSplitAndMisreadOnesPutRight() {
        assertThat(TranscriptTable.words("BasicsofSocialWork")).isEqualTo("Basics of Social Work");
        assertThat(OtherAwardReading.fixWord("Socioloay")).isEqualTo("Sociology");
        assertThat(OtherAwardReading.fixWord("Psycholoay")).isEqualTo("Psychology");
        assertThat(OtherAwardReading.fixWord("Zebra")).isEqualTo("Zebra");
    }

    private static boolean tesseract() {
        try {
            return new ProcessBuilder("tesseract", "--version").redirectErrorStream(true).start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
