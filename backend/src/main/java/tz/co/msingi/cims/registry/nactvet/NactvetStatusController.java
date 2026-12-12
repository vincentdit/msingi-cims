package tz.co.msingi.cims.registry.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** b292: a student as NACTVET has them (enrolment, last status sent, results confirmed or not). */
@Tag(name = "NACTVET")
@RestController
@RequiredArgsConstructor
public class NactvetStatusController {

    private final NactvetStatusService service;

    @Operation(summary = "The student at NACTVET: enrolment from NACTVET's list, the last status sent, and each semester's results status")
    @GetMapping("/api/registry/students/{id}/nactvet-status")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','ADMISSIONS_OFFICER','HEAD_OF_DEPARTMENT','EXAMINATIONS_OFFICER','MANAGEMENT_VIEWER')")
    public NactvetStatusService.View status(@PathVariable Long id) {
        return service.view(id);
    }
}
