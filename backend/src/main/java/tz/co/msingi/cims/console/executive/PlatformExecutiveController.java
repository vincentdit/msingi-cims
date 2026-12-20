package tz.co.msingi.cims.console.executive;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** b171: the platform's executive module - Msingi's key figures across every college. */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/platform/executive")
@PreAuthorize(PlatformAccess.ANY)
public class PlatformExecutiveController {

    private final PlatformExecutiveService service;
    private final PlatformBriefingService briefing;

    @Operation(summary = "Msingi's key figures for a calendar year against its targets, every college side by side, and what needs attention")
    @GetMapping
    public PlatformExecutiveService.Dashboard dashboard(@RequestParam(required = false) Integer year) {
        return service.dashboard(year);
    }

    @Operation(summary = "Set Msingi's targets for a year (a figure without a target is cleared)")
    @PutMapping("/targets")
    @PreAuthorize(PlatformAccess.ADMIN)
    public PlatformExecutiveService.Dashboard targets(@RequestParam Integer year, @RequestBody List<PlatformExecutiveService.TargetInput> in) {
        return service.saveTargets(year, in);
    }

    @Operation(summary = "The executive report as a PDF (A4 landscape): key figures, needs attention, colleges (b172)")
    @GetMapping("/report.pdf")
    public ResponseEntity<byte[]> pdf(@RequestParam(required = false) Integer year) {
        byte[] pdf = briefing.pdf(year);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"msingi-cims-executive.pdf\"")
                .contentType(MediaType.APPLICATION_PDF).body(pdf);
    }

    @Operation(summary = "The weekly briefing to Msingi's management: when, SMS or not, extra addresses, and who gets it (b172)")
    @GetMapping("/briefing")
    public PlatformBriefingService.Settings briefing() {
        return briefing.settings();
    }

    @PutMapping("/briefing")
    @PreAuthorize(PlatformAccess.ADMIN)
    public PlatformBriefingService.Settings saveBriefing(@RequestBody PlatformBriefingService.Settings s) {
        return briefing.save(s);
    }

    @Operation(summary = "Send the briefing now")
    @PostMapping("/briefing/send")
    @PreAuthorize(PlatformAccess.ADMIN)
    public PlatformBriefingService.Settings sendBriefing() {
        return briefing.sendNow();
    }

    @Operation(summary = "The executive report as Excel: key figures, colleges, needs attention")
    @GetMapping("/report.xlsx")
    public ResponseEntity<byte[]> report(@RequestParam(required = false) Integer year) {
        var d = service.dashboard(year);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"msingi-cims-executive-" + d.year() + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(PlatformExecutiveWorkbook.xlsx(d));
    }
}
