package tz.co.msingi.cims.academic.school;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** b452: a school's year-end promotion: what would happen, and doing it. */
@RestController
@RequestMapping("/api/school/promotion")
@RequiredArgsConstructor
@Tag(name = "School classes")
public class SchoolPromotionController {

    private static final String WHO = "hasAnyRole('INSTITUTION_ADMIN','PRINCIPAL','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR')";
    private final SchoolPromotionService service;

    @GetMapping
    @PreAuthorize(WHO)
    public SchoolPromotionService.Preview preview(@RequestParam(required = false) Long fromYearId) {
        return service.preview(fromYearId);
    }

    @PostMapping
    @PreAuthorize(WHO)
    public SchoolPromotionService.Applied apply(@RequestBody SchoolPromotionService.ApplyInput in) {
        return service.apply(in);
    }
}
