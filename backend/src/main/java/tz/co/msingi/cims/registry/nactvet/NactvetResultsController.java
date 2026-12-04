package tz.co.msingi.cims.registry.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Results of students CIMS has no results for, read from NACTVET (b112). */
@Tag(name = "Results from NACTVET")
@RestController
@RequiredArgsConstructor
public class NactvetResultsController {

    static final String BASE = "/api/registry/nactvet-results";
    static final String WHO = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','EXAMINATIONS_OFFICER')";

    private final NactvetResultsPull service;

    public record Start(Long entryYearId, Long intakeId, Long programmeId, Boolean onlyMissing) {
    }

    @Operation(summary = "Students of an entry year and intake (and programme) and how many NACTVET can be asked about")
    @GetMapping(BASE + "/cohort")
    @PreAuthorize(WHO)
    public NactvetResultsPull.Cohort cohort(@RequestParam Long entryYearId, @RequestParam(required = false) Long intakeId, @RequestParam(required = false) Long programmeId) {
        return service.cohort(entryYearId, intakeId, programmeId);
    }

    @GetMapping(BASE + "/pulls")
    @PreAuthorize(WHO)
    public List<NactvetResultsPull.Pull> pulls() {
        return service.pulls();
    }

    @Operation(summary = "Read the students' results from NACTVET in the background, year by year since they joined")
    @PostMapping(BASE + "/pulls")
    @PreAuthorize(WHO)
    public NactvetResultsPull.Pull start(@RequestBody Start req) {
        return service.start(req.entryYearId(), req.intakeId(), req.programmeId(), req.onlyMissing() == null || req.onlyMissing());
    }

    @GetMapping(BASE + "/pulls/{id}")
    @PreAuthorize(WHO)
    public NactvetResultsPull.Pull pull(@PathVariable Long id) {
        return service.pull(id);
    }

    @Operation(summary = "The students a reading left gaps for: semesters NACTVET had nothing for, or students it could not be asked about")
    @GetMapping(BASE + "/pulls/{id}/gaps")
    @PreAuthorize(WHO)
    public List<NactvetResultsPull.Gap> gaps(@PathVariable Long id) {
        return service.gaps(id);
    }

    @Operation(summary = "The students a reading kept results for, with the semesters kept (b175)")
    @GetMapping(BASE + "/pulls/{id}/kept")
    @PreAuthorize(WHO)
    public List<NactvetResultsPull.Kept> kept(@PathVariable Long id) {
        return service.kept(id);
    }

    @PostMapping(BASE + "/pulls/{id}/stop")
    @PreAuthorize(WHO)
    public NactvetResultsPull.Pull stop(@PathVariable Long id) {
        return service.stop(id);
    }

    @PostMapping(BASE + "/pulls/{id}/resume")
    @PreAuthorize(WHO)
    public NactvetResultsPull.Pull resume(@PathVariable Long id) {
        return service.resume(id);
    }
}
