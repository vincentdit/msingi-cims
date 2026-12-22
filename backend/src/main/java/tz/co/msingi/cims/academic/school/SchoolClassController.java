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

/** b450: a school's classes: the list, a class by hand, and the usual classes in one go. */
@RestController
@RequestMapping("/api/school/classes")
@RequiredArgsConstructor
@Tag(name = "School classes")
public class SchoolClassController {

    private final SchoolClassService service;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<SchoolClassService.ClassView> list() {
        return service.list();
    }

    @GetMapping("/standards")
    @PreAuthorize("isAuthenticated()")
    public List<SchoolClassService.Standard> standards() {
        return SchoolClassService.STANDARDS;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','PRINCIPAL')")
    public SchoolClassService.ClassView add(@RequestBody SchoolClassService.ClassInput in) {
        return service.save(null, in);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','PRINCIPAL')")
    public SchoolClassService.ClassView change(@PathVariable Long id, @RequestBody SchoolClassService.ClassInput in) {
        return service.save(id, in);
    }

    @PostMapping("/standards")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','DEPUTY_PRINCIPAL_ACADEMIC','PRINCIPAL')")
    public List<SchoolClassService.ClassView> addStandards(@RequestBody SchoolClassService.StandardsInput in) {
        return service.addStandards(in);
    }
}
