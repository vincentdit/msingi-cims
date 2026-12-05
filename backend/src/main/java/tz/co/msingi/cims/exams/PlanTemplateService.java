package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ExamDtos.TemplateItem;
import tz.co.msingi.cims.exams.ExamDtos.TemplateRequest;
import tz.co.msingi.cims.exams.ExamDtos.TemplateView;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Assessment plan templates (b213): an approved plan kept for a department (or the whole college) under a name, e.g. "HAS nursing:
 * WR I, WR II, Assgm I, PR I", to start other modules' plans from. Items hold their share of CA or of SE, so a template fits a module
 * whatever its CA/SE weights.
 */
@Service
@RequiredArgsConstructor
public class PlanTemplateService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ExamAccess access;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<TemplateView> list() {
        return jdbc.query("""
                select t.id, t.name, t.department_id, d.name, t.items::text, t.created_by_name, t.created_at
                from assessment_plan_templates t left join departments d on d.id = t.department_id order by d.name nulls first, t.name""",
                (rs, i) -> new TemplateView(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), rs.getString(4),
                        mapper.readValue(rs.getString(5), new TypeReference<List<TemplateItem>>() {
                        }), rs.getString(6), rs.getObject(7, OffsetDateTime.class)));
    }

    @Transactional
    public List<TemplateView> save(TemplateRequest req) {
        access.require("keep assessment plan templates", ExamAccess.ALLOCATORS);
        for (AssessmentComponent.Category cat : AssessmentComponent.Category.values()) {
            BigDecimal sum = req.items().stream().filter(i -> i.category() == cat).map(TemplateItem::share).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (sum.signum() > 0 && sum.compareTo(BigDecimal.valueOf(100)) != 0) {
                throw new BusinessRuleException("TEMPLATE_SHARES", "The " + cat + " components of a template must add up to 100% of " + cat
                        + " (now " + Grading.plain(sum) + "%)");
            }
        }
        if (req.departmentId() != null && jdbc.queryForList("select 1 from departments where id = ?", Integer.class, req.departmentId()).isEmpty()) {
            throw new NotFoundException("Department", req.departmentId());
        }
        jdbc.update("""
                insert into assessment_plan_templates (tenant_id, department_id, name, items, created_by_name)
                values (cims_current_tenant(), ?, ?, ?::jsonb, ?)
                on conflict (tenant_id, coalesce(department_id, 0), lower(name)) do update set items = excluded.items,
                    created_by_name = excluded.created_by_name, created_at = now()""",
                req.departmentId(), req.name().trim(), mapper.writeValueAsString(req.items()), CurrentUser.name());
        audit.record("PLAN_TEMPLATE_SAVED", "AssessmentPlanTemplate", null, Map.of("name", req.name().trim(), "items", req.items().size()));
        return list();
    }

    @Transactional
    public List<TemplateView> delete(Long id) {
        access.require("remove assessment plan templates", ExamAccess.ALLOCATORS);
        if (jdbc.update("delete from assessment_plan_templates where id = ?", id) > 0) {
            audit.record("PLAN_TEMPLATE_DELETED", "AssessmentPlanTemplate", id, Map.of());
        }
        return list();
    }
}
