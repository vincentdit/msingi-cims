package tz.co.msingi.cims.executive;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.math.BigDecimal;
import java.util.*;

/**
 * b156: groups of colleges with one owner. Msingi puts colleges in a group (platform console); the Group executive of any of them
 * sees every college of the group side by side: the key figures against each college's targets for its current year, and what
 * needs attention there. Each college's figures are worked out under that college (its own row-level security), read only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GroupService {

    /** Figures that add up across colleges; rates and percentages do not, so the group's total leaves them out. */
    static final Set<String> ADDITIVE = Set.of("APPLICANTS", "NEW_STUDENTS", "STUDENTS", "OUTSTANDING", "OTHER_INCOME");

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final TenantWork tenantWork;
    private final ExecutiveService executive;
    private final PlatformAuditService platformAudit;

    public record College(Long tenantId, String code, String name, boolean current, String year, List<ExecutiveService.KpiView> kpis,
                          List<ExecutiveService.Attention> attention, long targetsSet, long targetsMet, String error) {
    }

    public record GroupView(String name, List<College> colleges, Map<String, BigDecimal> totals, List<ExecutiveService.Kpi> kpis) {
    }

    public record Member(Long tenantId, String code, String name) {
    }

    public record Group(Long id, String name, List<Member> members, String createdByName) {
    }

    // ------------------------------------------------------------------ the Group executive

    public GroupView view() {
        Long me = TenantContext.requireTenantId();
        Group g = groups().stream().filter(x -> x.members().stream().anyMatch(m -> m.tenantId().equals(me))).findFirst()
                .orElseThrow(() -> new BusinessRuleException("NO_GROUP", "This college is not in a group of colleges. Ask Msingi Technologies to set up your group."));
        List<College> colleges = new ArrayList<>();
        for (Member m : g.members()) {
            Tenant t = tenants.findById(m.tenantId()).orElse(null);
            if (t == null) continue;
            try {
                ExecutiveService.Dashboard d = tenantWork.read(t, executive::forGroup);
                long met = d.kpis().stream().filter(k -> "GREEN".equals(k.status())).count();
                colleges.add(new College(t.getId(), t.getCode(), t.getShortName() != null && !t.getShortName().isBlank() ? t.getShortName() : t.getName(),
                        t.getId().equals(me), d.year() == null ? null : d.year().code(), d.kpis(), d.attention(), d.targetsSet(), met, null));
            } catch (RuntimeException e) {
                log.error("Group view: figures of {} could not be worked out", t.getCode(), e);
                colleges.add(new College(t.getId(), t.getCode(), t.getName(), t.getId().equals(me), null, List.of(), List.of(), 0, 0,
                        "The figures could not be worked out just now"));
            }
        }
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        for (String k : ADDITIVE) {
            BigDecimal sum = null;
            for (College c : colleges) {
                for (ExecutiveService.KpiView v : c.kpis()) {
                    if (v.key().equals(k) && v.actual() != null) sum = sum == null ? v.actual() : sum.add(v.actual());
                }
            }
            totals.put(k, sum);
        }
        return new GroupView(g.name(), colleges, totals, ExecutiveService.KPIS);
    }

    // ------------------------------------------------------------------ Msingi (platform console)

    @Transactional(readOnly = true)
    public List<Group> groups() {
        Map<Long, Group> out = new LinkedHashMap<>();
        jdbc.query("select id, name, created_by_name from institution_groups order by name",
                rs -> { out.put(rs.getLong(1), new Group(rs.getLong(1), rs.getString(2), new ArrayList<>(), rs.getString(3))); });
        jdbc.query("""
                select m.group_id, t.id, t.code, t.name from institution_group_members m join tenants t on t.id = m.tenant_id order by t.name""",
                rs -> {
                    Group g = out.get(rs.getLong(1));
                    if (g != null) g.members().add(new Member(rs.getLong(2), rs.getString(3), rs.getString(4)));
                });
        return List.copyOf(out.values());
    }

    @Transactional
    public Group save(Long id, String name, List<Long> tenantIds) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.length() < 2 || n.length() > 150) throw new BusinessRuleException("NAME_REQUIRED", "Give the group a name (2 to 150 characters).");
        Set<Long> members = new LinkedHashSet<>(tenantIds == null ? List.of() : tenantIds);
        if (members.size() < 2) throw new BusinessRuleException("TWO_COLLEGES", "A group has at least two colleges.");
        for (Long t : members) if (tenants.findById(t).isEmpty()) throw new NotFoundException("Institution", t);
        Long gid = id;
        Long same = jdbc.queryForList("select id from institution_groups where lower(name) = lower(?)", Long.class, n).stream().findFirst().orElse(null);
        if (same != null && !same.equals(id)) throw new BusinessRuleException("NAME_TAKEN", "Another group has this name.");
        if (gid == null) {
            gid = jdbc.queryForObject("insert into institution_groups (name, created_by_name) values (?, ?) returning id", Long.class, n, CurrentUser.platformName());
        } else {
            if (jdbc.update("update institution_groups set name = ? where id = ?", n, gid) == 0) throw new NotFoundException("Group", gid);
        }
        for (Long t : members) {
            Long other = jdbc.queryForList("select group_id from institution_group_members where tenant_id = ?", Long.class, t).stream().findFirst().orElse(null);
            if (other != null && !other.equals(gid)) {
                String code = tenants.findById(t).map(Tenant::getCode).orElse(String.valueOf(t));
                throw new BusinessRuleException("IN_ANOTHER_GROUP", code + " is already in another group. Take it out of that group first.");
            }
        }
        jdbc.update("delete from institution_group_members where group_id = ?", gid);
        for (Long t : members) jdbc.update("insert into institution_group_members (group_id, tenant_id) values (?, ?)", gid, t);
        platformAudit.record("INSTITUTION_GROUP_SAVED", null, "InstitutionGroup", gid, Map.of("name", n, "members", members.toString()));
        Long found = gid;
        return groups().stream().filter(g -> g.id().equals(found)).findFirst().orElseThrow();
    }

    @Transactional
    public void delete(Long id) {
        if (jdbc.update("delete from institution_groups where id = ?", id) == 0) throw new NotFoundException("Group", id);
        platformAudit.record("INSTITUTION_GROUP_DELETED", null, "InstitutionGroup", id, Map.of());
    }
}
