package tz.co.msingi.cims.registry.nactvet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Keeping NACTVET up to date about students, and comparing GPAs with NACTVET's (FR-REG-07, FR-EXM-11). */
@Tag(name = "Registry")
@RestController
@RequestMapping("/api/nactvet-students")
@RequiredArgsConstructor
public class NactvetStudentController {

    private static final String REGISTRY = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')";
    private static final String GPA = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','EXAMINATIONS_OFFICER')";

    private final NactvetStudentService students;
    private final NactvetGpaService gpas;

    public record Account(String userAccount) {
    }

    public record YearRequest(Long academicYearId) {
    }

    @GetMapping("/user-account")
    @PreAuthorize(REGISTRY)
    public Account account() {
        return new Account(students.readUserAccount());
    }

    @Operation(summary = "The college's user account at NACTVET, sent with registrations, status changes and next levels")
    @PutMapping("/user-account")
    @PreAuthorize(REGISTRY)
    public Account setAccount(@RequestBody Account a) {
        return new Account(students.setUserAccount(a.userAccount()));
    }

    @Operation(summary = "Updates for NACTVET: status changes, next NTA levels and particulars, waiting, failed or sent")
    @GetMapping("/updates")
    @PreAuthorize(REGISTRY)
    public NactvetStudentService.Overview updates(@RequestParam(required = false) String state) {
        return students.overview(state);
    }

    @Operation(summary = "Queue the students starting a new NTA level in the academic year, to be moved up at NACTVET")
    @PostMapping("/updates/next-level")
    @PreAuthorize(REGISTRY)
    public Map<String, Integer> nextLevel(@RequestBody YearRequest r) {
        return Map.of("added", students.prepareNextLevel(r.academicYearId()));
    }

    @Operation(summary = "Queue the particulars of the students who entered in the academic year")
    @PostMapping("/updates/biodata")
    @PreAuthorize(REGISTRY)
    public Map<String, Integer> biodata(@RequestBody YearRequest r) {
        return Map.of("added", students.prepareBiodata(r.academicYearId()));
    }

    @Operation(summary = "Send the waiting and failed updates to NACTVET")
    @PostMapping("/updates/send")
    @PreAuthorize(REGISTRY)
    public NactvetStudentService.Sent send() {
        return students.send();
    }

    @PostMapping("/updates/{id}/cancel")
    @PreAuthorize(REGISTRY)
    public void cancel(@PathVariable Long id) {
        students.cancel(id);
    }

    @Operation(summary = "Start comparing students' GPAs for an academic year with NACTVET's (in the background)")
    @PostMapping("/gpa-checks")
    @PreAuthorize(GPA)
    public NactvetGpaService.Check startGpa(@RequestBody YearRequest r) {
        return gpas.start(r.academicYearId());
    }

    @GetMapping("/gpa-checks/latest")
    @PreAuthorize(GPA)
    public ResponseEntity<NactvetGpaService.Check> latestGpa() {
        var c = gpas.latest();
        return c == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(c);
    }

    @GetMapping("/gpa-checks/{id}/lines")
    @PreAuthorize(GPA)
    public List<NactvetGpaService.Line> gpaLines(@PathVariable Long id) {
        return gpas.lines(id);
    }

    @PostMapping("/gpa-checks/{id}/stop")
    @PreAuthorize(GPA)
    public NactvetGpaService.Check stopGpa(@PathVariable Long id) {
        return gpas.stop(id);
    }
}
