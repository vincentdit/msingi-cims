package tz.co.msingi.cims.console.executive;

import io.swagger.v3.oas.annotations.Operation;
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
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@RequestMapping("/api/platform/executive")
public class PlatformExecutiveController {

    private final PlatformExecutiveService service;

    @Operation(summary = "Msingi's key figures for a calendar year against its targets, every college side by side, and what needs attention")
    @GetMapping
    public PlatformExecutiveService.Dashboard dashboard(@RequestParam(required = false) Integer year) {
        return service.dashboard(year);
    }

    @Operation(summary = "Set Msingi's targets for a year (a figure without a target is cleared)")
    @PutMapping("/targets")
    public PlatformExecutiveService.Dashboard targets(@RequestParam Integer year, @RequestBody List<PlatformExecutiveService.TargetInput> in) {
        return service.saveTargets(year, in);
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
