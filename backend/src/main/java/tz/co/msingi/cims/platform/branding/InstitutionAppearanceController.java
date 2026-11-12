package tz.co.msingi.cims.platform.branding;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The institution's colours and sign-in pages, set by its administrator (b84). */
@Tag(name = "Institution")
@RestController
@RequestMapping("/api/admin/institution/appearance")
@PreAuthorize("hasRole('INSTITUTION_ADMIN')")
@RequiredArgsConstructor
public class InstitutionAppearanceController {

    private final InstitutionAppearanceService service;

    @Operation(summary = "The institution's colours and sign-in page")
    @GetMapping
    public InstitutionAppearanceService.Appearance get() {
        return service.get();
    }

    @Operation(summary = "Change the institution's colours and sign-in page")
    @PutMapping
    public InstitutionAppearanceService.Appearance save(@RequestBody InstitutionAppearanceService.Appearance a) {
        return service.save(a);
    }
}
