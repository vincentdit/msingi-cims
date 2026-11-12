package tz.co.msingi.cims.platform.pages;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.sql.Array;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Menu plans (b83): groups of CIMS parts Msingi sells (Basic, Standard, Full …). A plan is chosen on the institution's Msingi contract;
 * the parts outside it are then off for the institution as not subscribed, and come back on when the plan changes to one that has them.
 * Changing a plan's parts applies at once to every institution whose contract in force has it. Parts Msingi turns off by hand are left
 * alone by plans.
 */
@Service
public class MenuPlanService {

    private final JdbcTemplate jdbc;
    private final TenantWork work;
    private final TenantRepository tenants;
    private final PageSwitches switches;
    private final PlatformAuditService platformAudit;
    private final TransactionTemplate tx;

    public MenuPlanService(JdbcTemplate jdbc, TenantWork work, TenantRepository tenants, PageSwitches switches, PlatformAuditService platformAudit,
                           PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.work = work;
        this.tenants = tenants;
        this.switches = switches;
        this.platformAudit = platformAudit;
        this.tx = new TransactionTemplate(txm);
    }

    public record Plan(Long id, String code, String name, String description, boolean allPages, List<String> pages, boolean active, int sortOrder,
                       long institutions, String updatedByName, OffsetDateTime updatedAt) {
    }

    public record PlanInput(String code, String name, String description, Boolean allPages, List<String> pages, Boolean active, Integer sortOrder) {
    }

    public record PageRef(String key, String group, String label, boolean alwaysOn) {
    }

    public record Plans(List<Plan> plans, List<PageRef> pages) {
    }

    public record PlanRef(Long id, String code, String name) {
    }

    public record Applied(int institutions) {
    }

    public Plans list() {
        List<Plan> plans = tx.execute(x -> jdbc.query("""
                select m.*, (select count(*) from billing_contracts c where c.menu_plan_id = m.id and c.status = 'ACTIVE') as institutions
                from menu_plans m order by m.sort_order, m.name""", (rs, i) -> new Plan(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getString("description"), rs.getBoolean("all_pages"), pages(rs.getArray("pages")), rs.getBoolean("active"), rs.getInt("sort_order"),
                rs.getLong("institutions"), rs.getString("updated_by_name"), rs.getObject("updated_at", OffsetDateTime.class))));
        List<PageRef> refs = InstitutionPages.ALL.stream().map(p -> new PageRef(p.key(), p.group(), p.label(), p.alwaysOn())).toList();
        return new Plans(plans, refs);
    }

    /** Creates a plan (id null) or changes one; a change applies to every institution on it. */
    public Plan save(Long id, PlanInput in) {
        String code = in.code() == null ? "" : in.code().trim().toUpperCase().replaceAll("\\s+", "_");
        String name = in.name() == null ? "" : in.name().trim();
        if (!code.matches("[A-Z0-9_]{2,30}")) throw new BusinessRuleException("INVALID_CODE", "Give the plan a code of 2 to 30 letters, digits or _");
        if (name.isEmpty() || name.length() > 80) throw new BusinessRuleException("NAME_REQUIRED", "Give the plan a name (up to 80 characters)");
        boolean all = Boolean.TRUE.equals(in.allPages());
        Set<String> pages = new LinkedHashSet<>();
        if (!all) {
            for (String p : in.pages() == null ? List.<String>of() : in.pages()) {
                InstitutionPages.Page page = InstitutionPages.BY_KEY.get(p);
                if (page == null) throw new BusinessRuleException("UNKNOWN_PAGE", "CIMS has no part called " + p);
                if (!page.alwaysOn()) pages.add(p);
            }
            if (pages.isEmpty()) throw new BusinessRuleException("NO_PAGES", "Choose the parts of CIMS in the plan");
        }
        String description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        if (description != null && description.length() > 500) throw new BusinessRuleException("TOO_LONG", "Keep the description under 500 characters");
        boolean active = !Boolean.FALSE.equals(in.active());
        int sort = in.sortOrder() == null ? 0 : in.sortOrder();
        String by = CurrentUser.platformName();
        String[] arr = all ? new String[0] : pages.toArray(String[]::new);
        Long saved = tx.execute(x -> {
            if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from menu_plans where code = ? and id <> coalesce(?, -1))", Boolean.class, code, id))) {
                throw new BusinessRuleException("CODE_TAKEN", "Another plan has the code " + code);
            }
            if (id == null) {
                Long n = jdbc.queryForObject("""
                        insert into menu_plans (code, name, description, all_pages, pages, active, sort_order, updated_by_name) values (?, ?, ?, ?, ?, ?, ?, ?)
                        returning id""", Long.class, code, name, description, all, arr, active, sort, by);
                platformAudit.record("MENU_PLAN_CREATED", null, "MenuPlan", n, Map.of("code", code, "parts", all ? "all" : String.valueOf(pages.size())));
                return n;
            }
            int u = jdbc.update("""
                    update menu_plans set code = ?, name = ?, description = ?, all_pages = ?, pages = ?, active = ?, sort_order = ?, updated_by_name = ?,
                      updated_at = now() where id = ?""", code, name, description, all, arr, active, sort, by, id);
            if (u == 0) throw new NotFoundException("Menu plan", id);
            platformAudit.record("MENU_PLAN_CHANGED", null, "MenuPlan", id, Map.of("code", code, "parts", all ? "all" : String.valueOf(pages.size())));
            return id;
        });
        if (id != null) {
            List<Long> on = tx.execute(x -> jdbc.queryForList("select tenant_id from billing_contracts where status = 'ACTIVE' and menu_plan_id = ?", Long.class, id));
            for (Long t : on) applyFor(t);
        }
        return list().plans().stream().filter(p -> p.id().equals(saved)).findFirst().orElseThrow();
    }

    /** The plan of the institution's contract in force (null without a contract or a plan). */
    public PlanRef planOf(Long tenantId) {
        return tx.execute(x -> jdbc.query("""
                select m.id, m.code, m.name from billing_contracts c join menu_plans m on m.id = c.menu_plan_id where c.tenant_id = ? and c.status = 'ACTIVE'""",
                (rs, i) -> new PlanRef(rs.getLong(1), rs.getString(2), rs.getString(3)), tenantId)).stream().findFirst().orElse(null);
    }

    /** Applies the plan of the institution's contract in force to its parts of CIMS. */
    public void applyFor(Long tenantId) {
        Map<String, Object> plan = tx.execute(x -> jdbc.queryForList("""
                select m.code, m.name, m.all_pages, m.pages from billing_contracts c join menu_plans m on m.id = c.menu_plan_id
                where c.tenant_id = ? and c.status = 'ACTIVE'""", tenantId)).stream().findFirst().orElse(null);
        Tenant t = tx.execute(x -> tenants.findById(tenantId).orElseThrow(() -> new NotFoundException("Institution", tenantId)));
        String by = CurrentUser.platformName() + " (menu plan)";
        if (plan == null) {
            work.run(t, () -> switches.applyPlan(tenantId, null, null, null, by));
            return;
        }
        Set<String> included = Boolean.TRUE.equals(plan.get("all_pages")) ? null : Set.copyOf(pages(plan.get("pages")));
        work.run(t, () -> switches.applyPlan(tenantId, (String) plan.get("code"), (String) plan.get("name"), included, by));
    }

    private static List<String> pages(Object a) {
        try {
            if (a == null) return List.of();
            Object v = a instanceof Array arr ? arr.getArray() : a;
            return Arrays.asList((String[]) v);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
