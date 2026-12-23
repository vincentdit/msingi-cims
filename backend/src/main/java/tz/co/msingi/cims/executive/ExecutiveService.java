package tz.co.msingi.cims.executive;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.approvals.ApprovalsService;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.hr.StaffAttendanceService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.reporting.OverviewService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * b147, the executives module: the Principal's page. The institution's key figures for an academic year, each against the
 * target the Principal set from the strategic plan (green when it is met, amber within a tenth of it, red otherwise), and what
 * needs the executive's attention now. The figures come from the same places as the management overview and the standards.
 */
@Service
@RequiredArgsConstructor
public class ExecutiveService {

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final JdbcTemplate jdbc;
    private final OverviewService overview;
    private final ApprovalsService approvals;
    private final StaffAttendanceService staffAttendance;
    private final AuditService audit;

    /** A key figure: higher is better unless {@code lowerIsBetter}. Unit: NUMBER, PERCENT or TZS. */
    public record Kpi(String key, String label, String unit, boolean lowerIsBetter, String hint) {
    }

    public static final List<Kpi> KPIS = List.of(
            new Kpi("APPLICANTS", "Applicants", "NUMBER", false, "Submitted applications in the year's latest admission window"),
            new Kpi("NEW_STUDENTS", "New students", "NUMBER", false, "Students who joined in the year"),
            new Kpi("STUDENTS", "Students studying", "NUMBER", false, "Admitted and active students"),
            new Kpi("INTAKE_RATE", "Places filled", "PERCENT", false, "New students against the programmes' accredited places"),
            new Kpi("FEMALE_SHARE", "Female students", "PERCENT", false, "Share of students studying who are female"),
            new Kpi("COLLECTION_RATE", "Fees collected", "PERCENT", false, "Paid against billed for the year's annual fees"),
            new Kpi("OUTSTANDING", "Fees outstanding", "TZS", true, "Billed and not yet paid for the year"),
            new Kpi("OTHER_INCOME", "Income beyond fees", "TZS", false, "Consultancy, production, short courses, grants (Standards › Income)"),
            new Kpi("PASS_RATE", "Pass rate", "PERCENT", false, "Passes in the year's published main results"),
            new Kpi("STANDARDS_MET", "NACTVET standards met", "PERCENT", false, "Items met in the latest self-assessment"),
            new Kpi("STAFF_ATTENDANCE", "Staff attendance", "PERCENT", false, "Working days present this month (biometric devices)"));

    /**
     * b444: a school's key figures. It has no accredited places or NACTVET standards, and its learners are pupils; the other figures are
     * worked out the same way.
     */
    static final Map<String, Kpi> SCHOOL_KPI = Map.of(
            "APPLICANTS", new Kpi("APPLICANTS", "Requests for places", "NUMBER", false, "Parents' requests for a place for the year"),
            "NEW_STUDENTS", new Kpi("NEW_STUDENTS", "New pupils", "NUMBER", false, "Pupils who joined in the year"),
            "STUDENTS", new Kpi("STUDENTS", "Pupils", "NUMBER", false, "Enrolled and active pupils"),
            "FEMALE_SHARE", new Kpi("FEMALE_SHARE", "Girls", "PERCENT", false, "Share of pupils who are girls"),
            "OTHER_INCOME", new Kpi("OTHER_INCOME", "Income beyond fees", "TZS", false, "Donations, grants and other income"),
            "PASS_RATE", new Kpi("PASS_RATE", "Pass rate", "PERCENT", false, "Passes in the year's published results"));
    static final Set<String> COLLEGE_ONLY_KPI = Set.of("INTAKE_RATE", "STANDARDS_MET");

    /** The key figures this institution tracks: a school's own (b444), else the college ones. */
    public List<Kpi> kpis() {
        if (!school()) return KPIS;
        return KPIS.stream().filter(k -> !COLLEGE_ONLY_KPI.contains(k.key())).map(k -> SCHOOL_KPI.getOrDefault(k.key(), k)).toList();
    }

    private boolean school() {
        return "SCHOOL".equals(jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null,
                TenantContext.require().id()));
    }

    public record KpiView(String key, String label, String unit, boolean lowerIsBetter, String hint, BigDecimal actual, BigDecimal target,
                          String note, String status) {
    }

    public record Attention(String key, String title, long count, String detail, String link, String severity) {
    }

    public record Plan(String title, LocalDate approvedOn, LocalDate reviewDueOn) {
    }

    public record Dashboard(OverviewService.Year year, List<OverviewService.Year> years, List<KpiView> kpis, List<Attention> attention,
                            Plan strategicPlan, long targetsSet, boolean canSetTargets) {
    }

    @Transactional(readOnly = true)
    public Dashboard dashboard(Long academicYearId) {
        return dashboard(academicYearId, true);
    }

    /** b156: one college's figures for its group's view - the current year, without the viewer's own approvals. */
    @Transactional(readOnly = true)
    public Dashboard forGroup() {
        return dashboard(null, false);
    }

    private Dashboard dashboard(Long academicYearId, boolean withApprovals) {
        OverviewService.Overview o = overview.overview(academicYearId);
        OverviewService.Year year = o.year();
        Map<String, BigDecimal> actual = new HashMap<>();
        if (year != null) {
            var t = o.totals();
            // b459: a school has no admission windows: its applicants are the parents' requests for places for the year
            actual.put("APPLICANTS", BigDecimal.valueOf(school()
                    ? jdbc.queryForObject("select count(*) from enrolment_requests where academic_year_id = ? and status <> 'WITHDRAWN'", Long.class, year.id())
                    : t.applicants()));
            actual.put("NEW_STUDENTS", BigDecimal.valueOf(t.newStudents()));
            actual.put("STUDENTS", BigDecimal.valueOf(t.students()));
            actual.put("INTAKE_RATE", pct(t.intakeRate()));
            actual.put("FEMALE_SHARE", t.students() == 0 ? null : BigDecimal.valueOf(100.0 * t.female() / t.students()).setScale(1, RoundingMode.HALF_UP));
            actual.put("COLLECTION_RATE", pct(t.collectionRate()));
            actual.put("OUTSTANDING", t.billed() == null || t.billed().signum() == 0 ? null : t.outstanding());
            actual.put("PASS_RATE", pct(t.passRate()));
            actual.put("OTHER_INCOME", jdbc.queryForObject("""
                    select coalesce(sum(i.amount), 0) from other_income i join academic_years y on y.id = ?
                    where i.received_on between y.start_date and y.end_date""", BigDecimal.class, year.id()));
        }
        actual.put("STANDARDS_MET", standardsMet());
        actual.put("STAFF_ATTENDANCE", staffAttendance());

        Map<String, Object[]> targets = new HashMap<>();
        if (year != null) {
            jdbc.query("select kpi, target, note from executive_targets where academic_year_id = ?",
                    rs -> { targets.put(rs.getString(1), new Object[]{rs.getBigDecimal(2), rs.getString(3)}); }, year.id());
        }
        List<KpiView> kpis = kpis().stream().map(k -> {
            Object[] t = targets.get(k.key());
            BigDecimal target = t == null ? null : (BigDecimal) t[0];
            BigDecimal a = actual.get(k.key());
            return new KpiView(k.key(), k.label(), k.unit(), k.lowerIsBetter(), k.hint(), a, target, t == null ? null : (String) t[1],
                    status(a, target, k.lowerIsBetter()));
        }).toList();
        return new Dashboard(year, o.years(), kpis, attention(o, withApprovals), plan(), targets.size(), withApprovals && canSetTargets());
    }

    /** GREEN when the target is met, AMBER within a tenth of it, RED otherwise; NONE without a target or a figure. */
    static String status(BigDecimal actual, BigDecimal target, boolean lowerIsBetter) {
        if (actual == null || target == null) return "NONE";
        int cmp = actual.compareTo(target);
        if (lowerIsBetter ? cmp <= 0 : cmp >= 0) return "GREEN";
        BigDecimal margin = target.abs().multiply(new BigDecimal("0.1"));
        boolean near = lowerIsBetter ? actual.compareTo(target.add(margin)) <= 0 : actual.compareTo(target.subtract(margin)) >= 0;
        return near ? "AMBER" : "RED";
    }

    /** The overview's rates are fractions (0.62); the executive figures are percentages (62.0). */
    private static BigDecimal pct(Double d) {
        return d == null ? null : BigDecimal.valueOf(d * 100).setScale(1, RoundingMode.HALF_UP);
    }

    private BigDecimal standardsMet() {
        List<Map<String, Object>> r = jdbc.queryForList("""
                select count(*) filter (where i.state = 'MET') as met, count(*) filter (where i.state is not null and i.state <> 'NA') as judged
                from standards_assessment_items i
                where i.assessment_id = (select id from standards_assessments order by (status = 'OPEN') desc, created_at desc limit 1)""");
        if (r.isEmpty()) return null;
        long judged = ((Number) r.get(0).get("judged")).longValue();
        return judged == 0 ? null : BigDecimal.valueOf(100.0 * ((Number) r.get(0).get("met")).longValue() / judged).setScale(1, RoundingMode.HALF_UP);
    }

    private BigDecimal staffAttendance() {
        LocalDate today = LocalDate.now(ZONE);
        Integer days = jdbc.queryForObject("select count(*) from staff_attendance_days where day >= ?", Integer.class, today.withDayOfMonth(1));
        if (days == null || days == 0) return null;   // no biometric attendance this month
        var s = staffAttendance.summary(today.withDayOfMonth(1), today);
        long present = s.lines().stream().mapToLong(StaffAttendanceService.SummaryLine::present).sum();
        long absent = s.lines().stream().mapToLong(StaffAttendanceService.SummaryLine::absent).sum();
        return present + absent == 0 ? null : BigDecimal.valueOf(100.0 * present / (present + absent)).setScale(1, RoundingMode.HALF_UP);
    }

    private List<Attention> attention(OverviewService.Overview o, boolean withApprovals) {
        List<Attention> out = new ArrayList<>();
        var inbox = withApprovals ? approvals.inbox() : null;
        if (inbox != null && inbox.actionable() > 0) out.add(new Attention("APPROVALS", "Waiting for your approval", inbox.actionable(),
                "Results, budgets, procurement, leave and letters sent to you", "/staff/approvals", "warning"));
        long debtors90 = o.debts().ageing().stream().filter(p -> "Over 90 days".equals(p.key()) && p.value() != null && p.value().signum() > 0)
                .count();
        if (o.debts().debtors() > 0) out.add(new Attention("DEBTORS", "Students owing fees", o.debts().debtors(),
                "TZS " + money(o.totals().outstanding()) + " outstanding for the year" + (debtors90 > 0 ? "; some over 90 days" : ""), "/staff/finance-overview", "info"));
        long verification = count("select count(*) from applications where status = 'PENDING_VERIFICATION'");
        if (verification > 0) out.add(new Attention("NACTVET", "Applicants awaiting NACTVET verification", verification,
                "Submitted to NACTVET; offers go out once NACTVET verifies them", "/staff/windows", "info"));
        long qa = count("select count(*) from qa_audit_actions where status = 'OPEN' and due_on < current_date");
        if (qa > 0) out.add(new Attention("QA_ACTIONS", "Quality assurance actions overdue", qa, "Actions from internal audits past their date",
                "/staff/standards", "error"));
        long waitingSms = count("select count(*) from messages where status = 'QUEUED' and error like 'Waiting for an SMS bundle%'");
        if (waitingSms > 0) out.add(new Attention("SMS", "SMS waiting for a bundle", waitingSms,
                "Automatic messages wait until an SMS bundle is bought", "/staff/messages", "error"));
        long docsDue = count("select count(*) from governance_documents where review_due_on is not null and review_due_on < current_date");
        if (docsDue > 0) out.add(new Attention("REVIEWS", "Governance documents past their review date", docsDue,
                "Strategic plan, policies and frameworks due for review", "/staff/standards", "warning"));
        // b155: suggestions from staff, students and families waiting for an answer
        long suggestions = count("select count(*) from suggestions where audience = 'MANAGEMENT' and status in ('NEW', 'IN_REVIEW')");
        if (suggestions > 0) out.add(new Attention("SUGGESTIONS", "Suggestions waiting for an answer", suggestions,
                "From staff, students and families: answer them under Suggestions", "/staff/executive?tab=suggestions", "info"));
        return out;
    }

    private Plan plan() {
        return jdbc.query("""
                select title, approved_on, review_due_on from governance_documents where kind = 'STRATEGIC_PLAN'
                order by approved_on desc limit 1""", (rs, i) -> new Plan(rs.getString(1), rs.getObject(2, LocalDate.class),
                rs.getObject(3, LocalDate.class))).stream().findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ targets

    public record TargetInput(String kpi, BigDecimal target, String note) {
    }

    @Transactional
    public Dashboard saveTargets(Long academicYearId, List<TargetInput> in) {
        if (!canSetTargets()) throw new org.springframework.security.access.AccessDeniedException("Only the Principal or the administrator sets targets");
        if (academicYearId == null || count("select count(*) from academic_years where id = " + academicYearId) == 0) {
            throw new BusinessRuleException("INVALID_YEAR", "Choose the academic year");
        }
        Set<String> known = new HashSet<>();
        KPIS.forEach(k -> known.add(k.key()));
        for (TargetInput t : in == null ? List.<TargetInput>of() : in) {
            if (t == null || !known.contains(t.kpi())) throw new BusinessRuleException("INVALID_TARGET", "Unknown figure: " + (t == null ? null : t.kpi()));
            if (t.target() == null) {
                jdbc.update("delete from executive_targets where academic_year_id = ? and kpi = ?", academicYearId, t.kpi());
                continue;
            }
            Kpi k = KPIS.stream().filter(x -> x.key().equals(t.kpi())).findFirst().orElseThrow();
            if (t.target().signum() < 0 || ("PERCENT".equals(k.unit()) && t.target().compareTo(BigDecimal.valueOf(100)) > 0)) {
                throw new BusinessRuleException("INVALID_TARGET", k.label() + ": " + ("PERCENT".equals(k.unit()) ? "0 to 100 %" : "0 or more"));
            }
            String note = t.note() == null || t.note().isBlank() ? null : t.note().trim().length() > 300 ? t.note().trim().substring(0, 300) : t.note().trim();
            jdbc.update("""
                    insert into executive_targets (tenant_id, academic_year_id, kpi, target, note, set_by_name) values (?, ?, ?, ?, ?, ?)
                    on conflict (tenant_id, academic_year_id, kpi) do update set target = excluded.target, note = excluded.note,
                      set_by_name = excluded.set_by_name, updated_at = now()""",
                    TenantContext.require().id(), academicYearId, t.kpi(), t.target(), note, CurrentUser.name());
        }
        audit.record("EXECUTIVE_TARGETS_SAVED", "AcademicYear", academicYearId, Map.of("figures", in == null ? 0 : in.size()));
        return dashboard(academicYearId);
    }

    static boolean canSetTargets() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_PRINCIPAL") || a.getAuthority().equals("ROLE_INSTITUTION_ADMIN"));
    }

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    private static String money(BigDecimal a) {
        return a == null ? "0" : java.text.NumberFormat.getIntegerInstance(Locale.ENGLISH).format(a.setScale(0, RoundingMode.HALF_UP));
    }
}
