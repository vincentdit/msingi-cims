package tz.co.msingi.cims.exams.school;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** b461: a school's term reports and leaving certificates. */
@RestController
@RequiredArgsConstructor
@Tag(name = "School reports")
public class SchoolReportController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC','EXAMINATIONS_OFFICER','REGISTRAR',"
            + "'PROGRAMME_COORDINATOR','HEAD_OF_DEPARTMENT','MANAGEMENT_VIEWER')";
    private static final String REMARKS = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC','EXAMINATIONS_OFFICER','PROGRAMME_COORDINATOR')";
    private static final String LEAVING = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','REGISTRAR')";

    private final SchoolReportService reports;
    private final SchoolLeavingService leaving;

    public record Revoke(String reason) {
    }

    @GetMapping("/api/school/reports/terms")
    @PreAuthorize(READ)
    public List<SchoolReportService.TermOption> terms() {
        return reports.terms();
    }

    @GetMapping("/api/school/reports")
    @PreAuthorize(READ)
    public SchoolReportService.ClassReport report(@RequestParam Long semesterId, @RequestParam Long classId) {
        return reports.classReport(semesterId, classId);
    }

    /** The class teacher's remarks and conduct; the Head Teacher's remarks only from the Head Teacher or the School Administrator. */
    @PutMapping("/api/school/reports/remarks")
    @PreAuthorize(REMARKS)
    public SchoolReportService.ClassReport remarks(@RequestParam Long semesterId, @RequestParam Long classId,
                                                   @RequestBody List<SchoolReportService.RemarkInput> in) {
        boolean head = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_PRINCIPAL") || a.getAuthority().equals("ROLE_INSTITUTION_ADMIN"));
        return reports.saveRemarks(semesterId, classId, in, head);
    }

    @GetMapping("/api/school/reports/pdf")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> pdf(@RequestParam Long semesterId, @RequestParam Long classId, @RequestParam(required = false) Long studentId) {
        SchoolReportService.Download d = reports.pdf(semesterId, classId, studentId);
        return pdf(d.filename(), d.content());
    }

    @GetMapping("/api/school/leaving")
    @PreAuthorize(LEAVING)
    public List<SchoolLeavingService.Leaver> leavers() {
        return leaving.leavers();
    }

    @PostMapping("/api/school/leaving/{studentId}")
    @PreAuthorize(LEAVING)
    public SchoolLeavingService.Certificate issue(@PathVariable Long studentId, @RequestBody SchoolLeavingService.IssueInput in) {
        return leaving.issue(studentId, in);
    }

    @GetMapping("/api/school/leaving/certificates/{id}/pdf")
    @PreAuthorize(LEAVING)
    public ResponseEntity<byte[]> certificate(@PathVariable Long id) {
        SchoolLeavingService.Download d = leaving.pdf(id);
        return pdf(d.filename(), d.content());
    }

    @PostMapping("/api/school/leaving/certificates/{id}/revoke")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL')")
    public SchoolLeavingService.Certificate revoke(@PathVariable Long id, @RequestBody Revoke in) {
        return leaving.revoke(id, in.reason());
    }

    static ResponseEntity<byte[]> pdf(String name, byte[] content) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(content);
    }
}
