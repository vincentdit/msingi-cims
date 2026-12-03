package tz.co.msingi.cims.executive;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import tz.co.msingi.cims.reporting.ReportService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Executives")
@RestController
@RequestMapping("/api/executive")
@RequiredArgsConstructor
public class ExecutiveController {

    static final String READ = "hasAnyRole('PRINCIPAL','MANAGEMENT_VIEWER','INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC')";
    static final String WRITE = "hasAnyRole('PRINCIPAL','INSTITUTION_ADMIN')";

    private final ExecutiveService service;
    private final ExecutiveBriefingService briefing;

    @Operation(summary = "b147: the executive dashboard - key figures against targets, and what needs attention")
    @GetMapping
    @PreAuthorize(READ)
    public ExecutiveService.Dashboard dashboard(@RequestParam(required = false) Long academicYearId) {
        return service.dashboard(academicYearId);
    }

    @Operation(summary = "b147: the key figures the executive dashboard tracks")
    @GetMapping("/kpis")
    @PreAuthorize(READ)
    public List<ExecutiveService.Kpi> kpis() {
        return ExecutiveService.KPIS;
    }

    @Operation(summary = "b147: set the year's targets (an empty target removes it)")
    @PutMapping("/targets")
    @PreAuthorize(WRITE)
    public ExecutiveService.Dashboard saveTargets(@RequestParam Long academicYearId, @RequestBody List<ExecutiveService.TargetInput> targets) {
        return service.saveTargets(academicYearId, targets);
    }

    @Operation(summary = "b148: the executive report as a PDF (the board report with targets and what needs attention)")
    @GetMapping("/report.pdf")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> reportPdf(@RequestParam(required = false) Long academicYearId) {
        return file(briefing.pdf(academicYearId));
    }

    @Operation(summary = "b148: the executive report as Excel")
    @GetMapping("/report.xlsx")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> reportXlsx(@RequestParam(required = false) Long academicYearId) {
        return file(briefing.xlsx(academicYearId));
    }

    @Operation(summary = "b148: the weekly briefing - when it goes and to whom")
    @GetMapping("/briefing")
    @PreAuthorize(READ)
    public ExecutiveBriefingService.Settings briefing() {
        return briefing.settings();
    }

    @Operation(summary = "b148: change the weekly briefing")
    @PutMapping("/briefing")
    @PreAuthorize(WRITE)
    public ExecutiveBriefingService.Settings saveBriefing(@RequestBody ExecutiveBriefingService.Settings s) {
        return briefing.save(s);
    }

    @Operation(summary = "b148: send the briefing now")
    @PostMapping("/briefing/send")
    @PreAuthorize(WRITE)
    public ExecutiveBriefingService.Settings sendBriefing() {
        return briefing.sendNow();
    }

    private static ResponseEntity<byte[]> file(ReportService.Export e) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(e.fileName()).build().toString())
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .contentType(MediaType.parseMediaType(e.contentType())).body(e.content());
    }
}
