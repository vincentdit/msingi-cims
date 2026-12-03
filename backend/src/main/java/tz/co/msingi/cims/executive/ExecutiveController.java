package tz.co.msingi.cims.executive;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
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
}
