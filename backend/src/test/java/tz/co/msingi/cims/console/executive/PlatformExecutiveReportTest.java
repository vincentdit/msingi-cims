package tz.co.msingi.cims.console.executive;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** b172: Msingi's executive report as a PDF, and the briefing in words and as an SMS. */
class PlatformExecutiveReportTest {

    static PlatformExecutiveService.Dashboard sample() {
        var kpis = PlatformExecutiveService.KPIS.stream().map(k -> new PlatformExecutiveService.KpiView(k.key(), k.label(), k.unit(), k.lowerIsBetter(),
                k.hint(), BigDecimal.valueOf("PERCENT".equals(k.unit()) ? 92.5 : 1431), "COLLEGES_LIVE".equals(k.key()) ? BigDecimal.TEN : null,
                "COLLEGES_LIVE".equals(k.key()) ? "Business plan 2026 <draft> & more" : null, "COLLEGES_LIVE".equals(k.key()) ? "RED" : "NONE")).toList();
        var colleges = List.of(new PlatformExecutiveService.College(1L, "TEAPCT", "Tabora East Africa Polytechnic College", "ACTIVE", 1395, 351, 4,
                OffsetDateTime.now(), 106, 196, new BigDecimal("2950"), BigDecimal.ZERO, "ACTIVE", LocalDate.of(2027, 6, 30), 0));
        var attention = List.of(new PlatformExecutiveService.Attention("SMS", "Colleges with SMS waiting for a bundle", 1,
                "106 messages queued: TEAPCT. Offer them a bundle.", "/platform/sms", "warning"));
        return new PlatformExecutiveService.Dashboard(2026, List.of(2026, 2025), kpis, colleges, attention, 1);
    }

    @Test
    void theReportRendersWithEveryFigureAndCollege() throws Exception {
        byte[] pdf = PlatformExecutiveReport.pdf(sample(), "Msingi <Ops>");
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        String out = System.getProperty("cims.report.out");
        if (out != null) java.nio.file.Files.write(java.nio.file.Path.of(out), pdf);
        try (var doc = org.apache.pdfbox.pdmodel.PDDocument.load(pdf)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertThat(text).contains("Colleges live", "Below target", "Tabora East Africa", "Colleges with SMS waiting for a bundle",
                    "Business plan 2026 <draft> & more");
        }
    }

    @Test
    void theBriefingSaysTheFiguresAndWhatNeedsAttention() {
        var d = sample();
        String body = PlatformBriefingService.body("Managing Director", d);
        assertThat(body).startsWith("Dear Managing Director,").contains("- Colleges live: 1,431 (target 10, below target)")
                .contains("- Colleges with SMS waiting for a bundle: 1.");
        String sms = PlatformBriefingService.smsText(d);
        assertThat(sms).startsWith("CIMS weekly: 0/1 targets met, colleges live 1,431").endsWith("1 to attend to. Report in your email.");
        assertThat(PlatformBriefingService.extra(" a@b.tz;c@d.tz ")).isEqualTo("a@b.tz, c@d.tz");
    }
}
