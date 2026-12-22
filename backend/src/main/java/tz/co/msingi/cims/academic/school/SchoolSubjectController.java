package tz.co.msingi.cims.academic.school;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** b457: a school's subjects, class by class. */
@RestController
@RequestMapping("/api/school/subjects")
@RequiredArgsConstructor
@Tag(name = "School classes")
public class SchoolSubjectController {

    private static final String WRITE = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','PRINCIPAL')";
    private final SchoolSubjectService service;

    public record CopyInput(List<Long> toClassIds) {
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public SchoolSubjectService.Overview overview() {
        return service.overview();
    }

    @PutMapping("/{classId}")
    @PreAuthorize(WRITE)
    public SchoolSubjectService.ClassSubjects save(@PathVariable Long classId, @RequestBody SchoolSubjectService.SaveInput in) {
        return service.save(classId, in);
    }

    @PostMapping("/{classId}/copy")
    @PreAuthorize(WRITE)
    public List<SchoolSubjectService.ClassSubjects> copy(@PathVariable Long classId, @RequestBody CopyInput in) {
        return service.copy(classId, in.toClassIds());
    }
}
