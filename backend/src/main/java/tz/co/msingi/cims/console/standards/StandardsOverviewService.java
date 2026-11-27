package tz.co.msingi.cims.console.standards;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;
import tz.co.msingi.cims.quality.standards.StandardsAssessmentService;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Where each college stands against NACTVET's standards (b135), for Msingi to support colleges before their audits: the latest
 * self-assessment's scores per criterion, what is not assessed, overdue actions, and the expiries coming (licences, MoUs, examiner
 * terms, documents due for review). Scores only: no college's evidence or personal data leaves the college.
 */
@Service
public class StandardsOverviewService {

    private final TenantRepository tenants;
    private final TenantWork work;
    private final StandardsAssessmentService assessments;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public StandardsOverviewService(TenantRepository tenants, TenantWork work, StandardsAssessmentService assessments, JdbcTemplate jdbc,
                                    PlatformTransactionManager txm) {
        this.tenants = tenants;
        this.work = work;
        this.assessments = assessments;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txm);
        this.tx.setReadOnly(true);
    }

    public record Criterion(int no, String name, Integer percent, boolean below) {
    }

    public record College(Long id, String code, String name, String status, Long assessmentId, String title, String assessmentStatus,
                          OffsetDateTime measuredAt, Integer overall, int criteriaBelow, int notAssessed, int overdueActions, int expiringSoon,
                          List<Criterion> criteria, String error) {
    }

    public record Overview(int colleges, int withAssessment, int belowSomewhere, List<College> list) {
    }

    public Overview overview() {
        List<Tenant> all = tx.execute(x -> tenants.findAll());
        List<College> out = new ArrayList<>();
        for (Tenant t : all == null ? List.<Tenant>of() : all) {
            if ("CLOSED".equals(t.getStatus())) continue;
            try {
                out.add(work.read(t, () -> college(t)));
            } catch (RuntimeException e) {
                out.add(new College(t.getId(), t.getCode(), t.getName(), t.getStatus(), null, null, null, null, null, 0, 0, 0, 0, List.of(),
                        "Could not be read"));
            }
        }
        out.sort((a, b) -> {
            int x = Integer.compare(b.criteriaBelow(), a.criteriaBelow());
            return x != 0 ? x : a.code().compareToIgnoreCase(b.code());
        });
        return new Overview(out.size(), (int) out.stream().filter(c -> c.assessmentId() != null).count(),
                (int) out.stream().filter(c -> c.criteriaBelow() > 0).count(), out);
    }

    private College college(Tenant t) {
        LocalDate soon = LocalDate.now().plusDays(60);
        int expiring = n("select count(*) from staff_members where status = 'ACTIVE' and licence_expires_on <= ?", soon)
                + n("select count(*) from placement_organisations where active and mou_expires_on <= ?", soon)
                + n("select count(*) from external_examiners where active and term_ends_on <= ?", soon)
                + n("select count(*) from governance_documents where review_due_on <= ?", soon);
        List<Long> ids = jdbc.queryForList("""
                select id from standards_assessments order by (status = 'OPEN') desc, created_at desc limit 1""", Long.class);
        if (ids.isEmpty()) {
            return new College(t.getId(), t.getCode(), t.getName(), t.getStatus(), null, null, null, null, null, 0, 0, 0, expiring, List.of(), null);
        }
        var a = assessments.get(ids.get(0));
        List<Criterion> cs = a.criteria().stream().map(c -> new Criterion(c.no(), c.name(), c.percent(), c.below())).toList();
        return new College(t.getId(), t.getCode(), t.getName(), t.getStatus(), a.id(), a.title(), a.status(),
                a.refreshedAt() != null ? a.refreshedAt() : a.createdAt(), a.overall(), (int) cs.stream().filter(Criterion::below).count(),
                (int) a.items().stream().filter(i -> i.state() == null).count(),
                (int) a.actions().stream().filter(StandardsAssessmentService.Action::overdue).count(), expiring, cs, null);
    }

    private int n(String sql, Object... args) {
        Integer v = jdbc.queryForObject(sql, Integer.class, args);
        return v == null ? 0 : v;
    }
}
