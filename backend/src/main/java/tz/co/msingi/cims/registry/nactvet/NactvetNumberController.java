package tz.co.msingi.cims.registry.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Students' NACTVET registration numbers from NACTVET's enrolled students (FR-REG-07), read in the background. */
@Tag(name = "Registry")
@RestController
@RequestMapping("/api/registry/nactvet-numbers")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')")
public class NactvetNumberController {

    private final NactvetNumberService service;

    public record StartRequest(Long academicYearId, String intake) {
    }

    @Operation(summary = "Start reading NACTVET's enrolled students for an academic year and intake (in the background)")
    @PostMapping("/scans")
    public NactvetNumberService.Scan start(@RequestBody StartRequest r) {
        return service.start(r.academicYearId(), r.intake());
    }

    @Operation(summary = "The latest scan and how far it has got (204 when there has been none)")
    @GetMapping("/scans/latest")
    public ResponseEntity<NactvetNumberService.Scan> latest() {
        NactvetNumberService.Scan s = service.latest();
        return s == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(s);
    }

    @GetMapping("/scans/{id}")
    public NactvetNumberService.Scan scan(@PathVariable Long id) {
        return service.scan(id);
    }

    @Operation(summary = "What the scan found: numbers filled in, suggestions to accept, differences and students not in CIMS")
    @GetMapping("/scans/{id}/lines")
    public List<NactvetNumberService.Line> lines(@PathVariable Long id) {
        return service.lines(id);
    }

    @Operation(summary = "Put the students NACTVET listed but CIMS does not have into a Students import, to be checked and signed off in Data import")
    @PostMapping("/scans/{id}/bring-in")
    public NactvetNumberService.Brought bringIn(@PathVariable Long id) {
        return service.bringIn(id);
    }

    @PostMapping("/scans/{id}/stop")
    public NactvetNumberService.Scan stop(@PathVariable Long id) {
        return service.stop(id);
    }
}
