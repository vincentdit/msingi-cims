package tz.co.msingi.cims.registry.progression;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** b322: year-end progression, run by Registry for a programme and an academic year. */
@RestController
@RequiredArgsConstructor
public class ProgressionController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','MANAGEMENT_VIEWER')";
    private static final String REGISTRY = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')";

    private final ProgressionService service;

    public record ApplyRequest(@NotNull Long academicYearId, Long programmeId) {
    }

    @GetMapping("/api/registry/progression")
    @PreAuthorize(READ)
    public ProgressionService.Preview preview(@RequestParam Long academicYearId, @RequestParam(required = false) Long programmeId) {
        return service.preview(academicYearId, programmeId);
    }

    @PostMapping("/api/registry/progression/apply")
    @PreAuthorize(REGISTRY)
    public ProgressionService.Applied apply(@Valid @RequestBody ApplyRequest req) {
        return service.applyAll(req.academicYearId(), req.programmeId());
    }
}
