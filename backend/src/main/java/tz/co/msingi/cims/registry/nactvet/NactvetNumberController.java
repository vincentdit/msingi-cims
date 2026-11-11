package tz.co.msingi.cims.registry.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Students' NACTVET registration numbers from NACTVET's enrolled students (FR-REG-07). */
@Tag(name = "Registry")
@RestController
@RequestMapping("/api/registry/nactvet-numbers")
@RequiredArgsConstructor
public class NactvetNumberController {

    private final NactvetNumberService service;

    public record PullRequest(Long academicYearId, String intake, Integer page) {
    }

    @Operation(summary = "Read one page of NACTVET's enrolled students for an academic year and intake and match them to the institution's students")
    @PostMapping("/pull")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')")
    public NactvetNumberService.PageResult pull(@RequestBody PullRequest r) {
        return service.pull(r.academicYearId(), r.intake(), r.page() == null ? 1 : r.page());
    }
}
