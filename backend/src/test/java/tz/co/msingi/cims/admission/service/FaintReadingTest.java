package tz.co.msingi.cims.admission.service;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** b361: a faded or blurred transcript, as OCR reads it: rows made out from what can be read. */
class FaintReadingTest {

    @Test
    void aBadlyReadRowStillGivesItsCodeNameAndCredits() {
        // as Tesseract read a faded transcript photographed in poor light
        List<OtherAwardReading.ModuleRow> m = OtherAwardReading.modules("""
                13 GAT D610 , Basic Crop Protection _. eee abe q 10 4 _f. 20; 4
                ig" "GAT 14202 : Basic Livestork Manayemant ae se desheplatilcs xe 20, | i bh j os : | 4
                r Mh GAT O4209 | Infroducnon te Sad and Water Management. nl a ee ee
                a Li. GST 08108 | Principtes af Agricultural Tech ology O-asemination i ere 17
                q Py" | GAT gs103 | Pranwples ot Anumal Dsease Treatment and Control 12 j Bs |
                ee eee ae ree ee rererere ee
                """);
        assertThat(m).extracting(OtherAwardReading.ModuleRow::name).contains("Basic Crop Protection", "Basic Livestock Management",
                "Introduction to Sad and Water Management", "Principles of Agricultural Technology Dissemination",
                "Principles of Animal Disease Treatment and Control");
        assertThat(m).extracting(OtherAwardReading.ModuleRow::code).contains("GAT04209", "GST08108");
        assertThat(m.get(0).credits()).isEqualTo(10);
        // b365: its grade faded away, its grade points (20 for 10 credits) give the grade point: 2, a C on 4 points
        assertThat(m.get(0).grade()).isNull();
        assertThat(m.get(0).gradePoint()).isEqualTo(2);
        // a grade read beside the credits is kept
        assertThat(m.get(4).grade()).isEqualTo("B");
        assertThat(m).hasSize(5);
    }

    @Test
    void readingsOfOneTranscriptArePutTogetherRowByRow() {
        // two readings of one faded transcript: each misses or misreads what the other has
        var scan = new OtherAwardReading.Scan("", List.of(
                "1 GAT 04105 | Principles of Crop Production 18 B 54\n2 GAT 04106 | Basic Crop Pretection 10 . 20\n",
                "2 GAT 04106 | Basic Crop Protection a 10 C 20\n3 GAT 04107 | Animal Power 5 B 15\nHeading row with A\n"));
        List<OtherAwardReading.ModuleRow> m = OtherAwardReading.bestModules(scan);
        assertThat(m).extracting(OtherAwardReading.ModuleRow::name).containsExactly("Principles of Crop Production", "Basic Crop Protection", "Animal Power");
        assertThat(m.get(1).grade()).isEqualTo("C");
        assertThat(m.get(1).credits()).isEqualTo(10);
    }

    @Test
    void wordsAndShortWordsArePutRight() {
        assertThat(OtherAwardReading.moduleWord("Manayemant")).isEqualTo("MANAGEMENT");
        assertThat(OtherAwardReading.moduleWord("Livestork")).isEqualTo("LIVESTOCK");
        assertThat(OtherAwardReading.moduleWord("Zebra")).isNull();
        assertThat(OtherAwardReading.connector("te")).isEqualTo("TO");
        assertThat(OtherAwardReading.connector("af")).isEqualTo("OF");
        assertThat(OtherAwardReading.connector("ard")).isEqualTo("AND");
    }

    @Test
    void faintGreyPrintIsMadeDark() {
        BufferedImage img = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(170, 172, 168));   // grey paper in poor light
        g.fillRect(0, 0, 200, 100);
        g.setColor(new Color(120, 122, 120));   // faded print
        g.fillRect(20, 40, 60, 4);
        g.dispose();
        BufferedImage f = OtherAwardReading.faint(img);
        assertThat(f.getRGB(50, 41) & 0xff).isLessThan(150);   // 121 on 170 before; now on white paper, twice the contrast
        assertThat(f.getRGB(10, 10) & 0xff).isEqualTo(255);
    }
}
