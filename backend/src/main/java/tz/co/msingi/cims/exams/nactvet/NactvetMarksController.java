package tz.co.msingi.cims.exams.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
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

    private final tz.co.msingi.cims.platform.jobs.JobService jobs;
    private final NactvetMarksService service;
    private final NactvetMarksCheckService checks;

    public record CheckRequest(Long semesterId, Long programmeId, String intake) {
    }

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
    public org.springframework.http.ResponseEntity<Object> fetch(@RequestBody FetchRequest r, @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean background) {
        // b367: ?background=true runs it with a progress bar and its percentage
        return jobs.respond(background, "Asking NACTVET for the marks", () -> service.fetch(r.semesterId(), r.programmeId(), r.intake(), r.studentIds()));
    }

    @Operation(summary = "Put the fetched marks into the semester's mark sheets not yet submitted (SE only when NACTVET confirmed it)")
    @PostMapping("/apply")
    @PreAuthorize(OFFICE)
    public NactvetMarksService.ApplyResult apply(@RequestBody ApplyRequest r) {
        return service.apply(r.semesterId(), r.programmeId(), r.replace());
    }

    // ---------------------------------------------------------------- the whole class checked at NACTVET (b108)

    @Operation(summary = "Ask NACTVET in the background about every student of the programme in the semester (intake SEPT or MARCH)")
    @PostMapping("/checks")
    @PreAuthorize(OFFICE)
    public NactvetMarksCheckService.Check startCheck(@RequestBody CheckRequest r) {
        return checks.start(r.semesterId(), r.programmeId(), r.intake());
    }

    @Operation(summary = "A check's progress")
    @GetMapping("/checks/{id}")
    @PreAuthorize(OFFICE)
    public NactvetMarksCheckService.Check check(@PathVariable Long id) {
        return checks.check(id);
    }

    @Operation(summary = "Stop a check; it can carry on later from the last student it finished")
    @PostMapping("/checks/{id}/stop")
    @PreAuthorize(OFFICE)
    public NactvetMarksCheckService.Check stop(@PathVariable Long id) {
        return checks.stop(id);
    }

    @Operation(summary = "Carry on a stopped or failed check from the last student it finished")
    @PostMapping("/checks/{id}/resume")
    @PreAuthorize(OFFICE)
    public NactvetMarksCheckService.Check resume(@PathVariable Long id) {
        return checks.resume(id);
    }

    @Operation(summary = "CIMS's module CA and SE compared with NACTVET's for the class; outcome SAME, DIFFERENT, NOT_AT_NACTVET, NOT_IN_CIMS, NOT_CHECKED or TO_FIX")
    @GetMapping("/comparison")
    @PreAuthorize(OFFICE)
    public NactvetMarksCheckService.Comparison comparison(@RequestParam Long semesterId, @RequestParam Long programmeId,
                                                          @RequestParam(required = false) String outcome) {
        return checks.comparison(semesterId, programmeId, outcome);
    }

    @Operation(summary = "The class's marks in NACTVET's terms (CA and SE sheets), all of them or only those NACTVET does not have right")
    @GetMapping("/workbook")
    @PreAuthorize(OFFICE)
    public ResponseEntity<byte[]> workbook(@RequestParam Long semesterId, @RequestParam Long programmeId,
                                           @RequestParam(defaultValue = "false") boolean onlyToFix) {
        NactvetMarksCheckService.File f = checks.workbook(semesterId, programmeId, onlyToFix);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.filename()).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(f.content());
    }
}
