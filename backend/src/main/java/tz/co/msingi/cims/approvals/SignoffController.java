package tz.co.msingi.cims.approvals;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** b160: who is waiting for whom - the steps to becoming a student, registrations, and the college's sign-offs. */
@Tag(name = "Approvals")
@RestController
@RequiredArgsConstructor
public class SignoffController {

    static final String READ = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','ADMISSIONS_OFFICER','HEAD_OF_DEPARTMENT',"
            + "'EXAMINATIONS_OFFICER','MANAGEMENT_VIEWER')";

    private final SignoffService service;

    @Operation(summary = "b160: applicants on their way to becoming students, by step: how many wait, for what, and who gives it")
    @GetMapping("/api/signoffs/admissions")
    @PreAuthorize(READ)
    public SignoffService.Pipeline admissions(@RequestParam(required = false) Long windowId) {
        return service.admissions(windowId);
    }

    @Operation(summary = "b160: semester registrations waiting for Registry, and who approves them")
    @GetMapping("/api/signoffs/registrations")
    @PreAuthorize(READ)
    public SignoffService.Stage registrations() {
        return service.registrations();
    }

    @Operation(summary = "b161: data-import files waiting for a second person to sign them off, by kind, with the roles that do it")
    @GetMapping("/api/signoffs/imports")
    @PreAuthorize(READ)
    public java.util.List<SignoffService.Stage> imports() {
        return service.imports();
    }

    @Operation(summary = "b160: everything in the college waiting for a sign-off, grouped, with the people who give it")
    @GetMapping("/api/executive/signoffs")
    @PreAuthorize("hasAnyRole('PRINCIPAL','MANAGEMENT_VIEWER','INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC')")
    public SignoffService.College college() {
        return service.college();
    }
}
