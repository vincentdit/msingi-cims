package tz.co.msingi.cims.platform.pages;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.util.List;
import java.util.Map;

/**
 * Parts of CIMS turned on and off per institution (FR-ADM-S10): Msingi switches them in the console; the institution's staff see which
 * are off (the menu leaves them out and their pages say why).
 */
@Tag(name = "Platform console")
@RestController
@RequiredArgsConstructor
public class PageSwitchController {

    private final PageSwitches switches;
    private final MenuPlanService plans;
    private final TenantRepository tenants;
    private final TenantWork work;
    private final PlatformAuditService platformAudit;
    private final PlatformTransactionManager txm;

    /** A part of CIMS as the console shows it: on, or off with the reason. */
    public record PageState(String key, String group, String label, boolean alwaysOn, boolean on, String reason, String reasonText, String note,
                            String turnedOffBy, java.time.OffsetDateTime turnedOffAt, boolean byPlan) {
    }

    public record Reason(String code, String text) {
    }

    /** The parts, the reasons a part can be off, and the menu plan of the institution's subscription (null without one). */
    public record Pages(List<PageState> pages, List<Reason> reasons, MenuPlanService.PlanRef plan) {
    }

    public record SwitchRequest(boolean on, String reason, String note) {
    }

    @Operation(summary = "The parts of CIMS (staff menu items) and which are off for the institution")
    @GetMapping("/api/platform/institutions/{id}/pages")
    @PreAuthorize(PlatformAccess.STAFF)
    public Pages pages(@PathVariable Long id) {
        Tenant t = tenant(id);
        Map<String, PageSwitches.Off> off = work.read(t, () -> switches.offNow(t.getId()));
        List<PageState> pages = InstitutionPages.ALL.stream().map(p -> {
            PageSwitches.Off o = off.get(p.key());
            return new PageState(p.key(), p.group(), p.label(), p.alwaysOn(), o == null, o == null ? null : o.reason(), o == null ? null : o.reasonText(),
                    o == null ? null : o.note(), o == null ? null : o.turnedOffBy(), o == null ? null : o.turnedOffAt(), o != null && o.planCode() != null);
        }).toList();
        List<Reason> reasons = List.of("NOT_SUBSCRIBED", "NOT_PAID", "NOT_READY", "NOT_USED", "COLLEGE_ASKED", "OTHER").stream()
                .map(c -> new Reason(c, InstitutionPages.REASONS.get(c))).toList();
        return new Pages(pages, reasons, plans.planOf(id));
    }

    @Operation(summary = "Turn a part of CIMS on or off for the institution (off needs a reason)")
    @PutMapping("/api/platform/institutions/{id}/pages/{page}")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public Pages set(@PathVariable Long id, @PathVariable String page, @RequestBody SwitchRequest req) {
        Tenant t = tenant(id);
        String by = CurrentUser.platformName();
        work.run(t, () -> switches.set(t.getId(), page, req.on(), req.reason(), req.note(), by));
        new TransactionTemplate(txm).executeWithoutResult(s -> platformAudit.record(req.on() ? "PAGE_TURNED_ON" : "PAGE_TURNED_OFF", t.getId(), "Tenant",
                t.getId(), req.on() ? Map.of("page", page) : Map.of("page", page, "reason", String.valueOf(req.reason()),
                        "note", req.note() == null ? "" : req.note())));
        return pages(id);
    }

    @Operation(summary = "The parts of CIMS Msingi has turned off for this institution, with the reasons")
    @GetMapping("/api/auth/pages-off")
    @PreAuthorize("isAuthenticated()")
    public List<PageSwitches.Off> off() {
        return TenantContext.current().map(t -> switches.list(t.id())).orElse(List.of());
    }

    private Tenant tenant(Long id) {
        return new TransactionTemplate(txm).execute(s -> tenants.findById(id).orElseThrow(() -> new NotFoundException("Institution", id)));
    }
}
