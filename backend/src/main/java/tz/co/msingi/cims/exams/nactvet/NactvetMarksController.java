package tz.co.msingi.cims.exams.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Students' CA and SE marks from NACTVET's ca-components and se-results services (FR-EXM-16). */
@Tag(name = "Examinations")
@RestController
@RequestMapping("/api/exams/nactvet-marks")
@RequiredArgsConstructor
public class NactvetMarksController {

    private static final String OFFICE = "hasAnyRole('INSTITUTION_ADMIN','EXAMINATIONS_OFFICER')";

    private final NactvetMarksService service;

    public record FetchRequest(Long semesterId, Long programmeId, String intake, List<Long> studentIds) {
    }

    public record ApplyRequest(Long semesterId, Long programmeId, boolean replace) {
    }

    @Operation(summary = "The semester's NTA programmes with their NACTVET programme ID and how many students' marks were fetched and applied")
    @GetMapping
    @PreAuthorize(OFFICE)
    public NactvetMarksService.Overview overview(@RequestParam Long semesterId) {
        return service.overview(semesterId);
    }

    @Operation(summary = "The programme's students in the semester with the marks NACTVET last gave")
    @GetMapping("/students")
    @PreAuthorize(OFFICE)
    public List<NactvetMarksService.StudentRow> students(@RequestParam Long semesterId, @RequestParam Long programmeId) {
        return service.students(semesterId, programmeId);
    }

    @Operation(summary = "Ask NACTVET for the CA components and SE results of up to 20 students (intake SEPT or MARCH)")
    @PostMapping("/fetch")
    @PreAuthorize(OFFICE)
    public List<NactvetMarksService.FetchOutcome> fetch(@RequestBody FetchRequest r) {
        return service.fetch(r.semesterId(), r.programmeId(), r.intake(), r.studentIds());
    }

    @Operation(summary = "Put the fetched marks into the semester's mark sheets not yet submitted (SE only when NACTVET confirmed it)")
    @PostMapping("/apply")
    @PreAuthorize(OFFICE)
    public NactvetMarksService.ApplyResult apply(@RequestBody ApplyRequest r) {
        return service.apply(r.semesterId(), r.programmeId(), r.replace());
    }
}
