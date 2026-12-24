package tz.co.msingi.cims.academic.school;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** b477: a school's class teachers and daily class register. */
@RestController
@RequiredArgsConstructor
@Tag(name = "School class register")
public class ClassRegisterController {

    /** Anyone on the teaching side may open the register; saving is checked against the class teacher in the service. */
    static final String TAKE = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','HEAD_OF_DEPARTMENT',"
            + "'PROGRAMME_COORDINATOR','LECTURER','EXAMINATIONS_OFFICER','MANAGEMENT_VIEWER')";
    static final String HEADS = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC')";
    private static final Set<String> HEAD_ROLES = Set.of("ROLE_INSTITUTION_ADMIN", "ROLE_PRINCIPAL", "ROLE_DEPUTY_PRINCIPAL_ACADEMIC");

    private final ClassRegisterService register;

    @GetMapping("/api/school/register/classes")
    @PreAuthorize(TAKE)
    public List<ClassRegisterService.ClassRow> classes() {
        return register.classes();
    }

    @GetMapping("/api/school/register")
    @PreAuthorize(TAKE)
    public ClassRegisterService.Register day(@RequestParam Long classId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        return register.register(classId, day);
    }

    @PutMapping("/api/school/register")
    @PreAuthorize(TAKE)
    public ClassRegisterService.Register save(@RequestParam Long classId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                                               @RequestBody List<ClassRegisterService.MarkInput> marks) {
        boolean head = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(a -> HEAD_ROLES.contains(a.getAuthority()));
        return register.save(classId, day, marks, head);
    }

    @GetMapping("/api/school/class-teachers")
    @PreAuthorize(HEADS)
    public ClassRegisterService.Teachers teachers() {
        return register.teachers();
    }

    public record TeacherInput(Long userId) {
    }

    @PutMapping("/api/school/class-teachers/{classId}")
    @PreAuthorize(HEADS)
    public ClassRegisterService.Teachers setTeacher(@PathVariable Long classId, @RequestBody TeacherInput in) {
        return register.setTeacher(classId, in.userId());
    }
}
