package tz.co.msingi.cims.platform.pages;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Menu plans in the platform console (b83). */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
@PreAuthorize(PlatformAccess.SUPPORT)
public class MenuPlanController {

    private final MenuPlanService plans;

    @Operation(summary = "The menu plans, with the parts of CIMS they can hold")
    @GetMapping("/api/platform/menu-plans")
    @PreAuthorize(PlatformAccess.STAFF)
    public MenuPlanService.Plans list() {
        return plans.list();
    }

    @Operation(summary = "Create a menu plan")
    @PostMapping("/api/platform/menu-plans")
    public MenuPlanService.Plan create(@RequestBody MenuPlanService.PlanInput in) {
        return plans.save(null, in);
    }

    @Operation(summary = "Change a menu plan; applies at once to the institutions on it")
    @PutMapping("/api/platform/menu-plans/{id}")
    public MenuPlanService.Plan save(@PathVariable Long id, @RequestBody MenuPlanService.PlanInput in) {
        return plans.save(id, in);
    }
}
