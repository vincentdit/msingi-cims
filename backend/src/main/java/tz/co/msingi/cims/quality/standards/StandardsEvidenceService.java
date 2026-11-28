package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.quality.standards.StandardsAssessmentService.Measured;

import java.time.LocalDate;
import java.util.*;
import java.util.Locale;

/**
 * What the governance records, the QA committee's workspace, module hours and the vocational centre category show against
 * NACTVET's standards (b134), for the Standards page and for the self-assessment's automatic items.
 */
@Service
@RequiredArgsConstructor
public class StandardsEvidenceService {

    private final JdbcTemplate jdbc;
    private final StandardsService standards;
    private final AuditService audit;

    static final List<String> REQUIRED_COMMITTEES = List.of("ACADEMIC", "QUALITY_ASSURANCE", "FINANCE_PLANNING", "AUDIT", "HUMAN_RESOURCES",
            "STUDENT_WELFARE", "INDUSTRIAL_ATTACHMENT");

    static final Map<String, String> DOCUMENT_NAMES = new LinkedHashMap<>();

    static {
        DOCUMENT_NAMES.put("STRATEGIC_PLAN", "Strategic plan");
        DOCUMENT_NAMES.put("ORGANOGRAM", "Organisational structure");
        DOCUMENT_NAMES.put("ME_FRAMEWORK", "Monitoring and evaluation framework");
        DOCUMENT_NAMES.put("QA_POLICY", "Quality assurance policy");
        DOCUMENT_NAMES.put("HR_POLICY", "HR policy");
        DOCUMENT_NAMES.put("SCHEME_OF_SERVICE", "Scheme of service");
        DOCUMENT_NAMES.put("BUDGET", "Approved budget");
        DOCUMENT_NAMES.put("AUDITED_ACCOUNTS", "Audited financial statements");
    }

    // ------------------------------------------------------------------ governance

    public record DocumentState(String kind, String name, Long id, String title, LocalDate approvedOn, LocalDate reviewDueOn, String state, String detail) {
    }

    public record CommitteeState(String kind, String name, Long id, int members, LocalDate lastMeeting, boolean termsOfReference, String state) {
    }

    public record Governance(int boardMembers, int boardMeetings, int minMeetings, LocalDate lastBoardMeeting, int membersOutOfTerm,
                             List<CommitteeState> committees, List<DocumentState> documents) {
    }

    @Transactional(readOnly = true)
    public Governance governance() {
        var th = standards.thresholds();
        LocalDate today = LocalDate.now();
        int members = count("select count(*) from board_members where active");
        int meetings = count("select count(*) from governance_meetings where committee_id is null and held_on > current_date - interval '12 months'");
        LocalDate last = jdbc.queryForObject("select max(held_on) from governance_meetings where committee_id is null", LocalDate.class);
        int out = jdbc.queryForObject("select count(*) from board_members where active and (term_ends_on < current_date or term_no > ?)", Integer.class,
                th.boardMaxTerms());
        List<CommitteeState> cs = new ArrayList<>();
        for (String k : REQUIRED_COMMITTEES) {
            var rows = jdbc.queryForList("""
                    select c.id, c.name, c.data is not null as tor,
                           (select count(*) from committee_members m where m.committee_id = c.id and m.active) as members,
                           (select max(held_on) from governance_meetings g where g.committee_id = c.id) as last
                    from governance_committees c where c.kind = ? and c.active""", k);
            if (rows.isEmpty()) {
                cs.add(new CommitteeState(k, StandardsRegisters.COMMITTEE_NAMES.get(k), null, 0, null, false, "MISSING"));
            } else {
                var r = rows.get(0);
                int m = ((Number) r.get("members")).intValue();
                boolean tor = Boolean.TRUE.equals(r.get("tor"));
                cs.add(new CommitteeState(k, (String) r.get("name"), ((Number) r.get("id")).longValue(), m, date(r.get("last")), tor,
                        m > 0 && tor ? "OK" : "WARNING"));
            }
        }
        List<DocumentState> ds = DOCUMENT_NAMES.keySet().stream().map(k -> document(k, today, th)).toList();
        return new Governance(members, meetings, th.boardMinMeetings(), last, out, cs, ds);
    }

    /** The latest approved document of a kind, and whether it is in force. */
    DocumentState document(String kind, LocalDate today, StandardsService.Thresholds th) {
        var rows = jdbc.queryForList("""
                select id, title, approved_on, review_due_on from governance_documents where kind = ? order by approved_on desc, id desc limit 1""", kind);
        String name = DOCUMENT_NAMES.getOrDefault(kind, kind);
        if (rows.isEmpty()) return new DocumentState(kind, name, null, null, null, null, "MISSING", "None recorded");
        var r = rows.get(0);
        LocalDate approved = date(r.get("approved_on"));
        LocalDate review = date(r.get("review_due_on"));
        // a document is in force until its review date; failing that, for the years the standards give
        LocalDate until = review != null ? review : switch (kind) {
            case "STRATEGIC_PLAN" -> approved.plusYears(th.strategicPlanYears());
            case "ME_FRAMEWORK" -> approved.plusYears(th.meFrameworkYears());
            case "BUDGET" -> approved.plusYears(1);
            case "AUDITED_ACCOUNTS" -> approved.plusMonths(18);
            default -> null;
        };
        boolean ok = until == null || !until.isBefore(today);
        String detail = "Approved on " + approved + (until == null ? "" : ok ? "; in force until " + until : "; review was due on " + until);
        return new DocumentState(kind, name, ((Number) r.get("id")).longValue(), (String) r.get("title"), approved, review, ok ? "OK" : "WARNING", detail);
    }

    // ------------------------------------------------------------------ the QA committee's workspace

    public record Qa(Long committeeId, int members, String chair, boolean chairIsPrincipal, int planYear, int planItems, int planDone, int planOverdue,
                     int auditsThisYear, int openActions, int overdueActions, DocumentState policy) {
    }

    @Transactional(readOnly = true)
    public Qa qa() {
        LocalDate today = LocalDate.now();
        int year = today.getYear();
        var c = jdbc.queryForList("select id from governance_committees where kind = 'QUALITY_ASSURANCE' and active", Long.class);
        Long id = c.isEmpty() ? null : c.get(0);
        int members = id == null ? 0 : count("select count(*) from committee_members where active and committee_id = " + id);
        var chair = id == null ? List.<Map<String, Object>>of() : jdbc.queryForList(
                "select full_name, principal from committee_members where active and role = 'CHAIR' and committee_id = ? limit 1", id);
        return new Qa(id, members, chair.isEmpty() ? null : (String) chair.get(0).get("full_name"),
                !chair.isEmpty() && Boolean.TRUE.equals(chair.get(0).get("principal")), year,
                count("select count(*) from qa_work_plan_items where status <> 'DROPPED' and plan_year = " + year),
                count("select count(*) from qa_work_plan_items where status = 'DONE' and plan_year = " + year),
                count("select count(*) from qa_work_plan_items where status = 'PLANNED' and due_on < current_date"),
                count("select count(*) from qa_audits where extract(year from audited_on) = " + year),
                count("select count(*) from qa_audit_actions where status = 'OPEN'"),
                count("select count(*) from qa_audit_actions where status = 'OPEN' and due_on < current_date"),
                document("QA_POLICY", today, standards.thresholds()));
    }

    // ------------------------------------------------------------------ Std 3 Part I: hours by type

    public record CurriculumHours(Long programmeId, String code, String name, Long curriculumId, Integer curriculumVersion, int modules,
                                  int modulesWithoutHours, int theoryHours, int practicalHours, int softSkillsHours, Integer practicalPct,
                                  Integer softSkillsPct, boolean hospitality, int practicalTarget, int softSkillsTarget, String state, List<String> problems) {
    }

    @Transactional(readOnly = true)
    public List<CurriculumHours> curriculumHours() {
        var th = standards.thresholds();
        return jdbc.query("""
                select p.id, %s as code, p.name, c.id as cid, c.curriculum_version,
                       count(cm.id) as modules,
                       count(cm.id) filter (where m.theory_hours is null and m.practical_hours is null) as without_hours,
                       coalesce(sum(m.theory_hours), 0) as theory, coalesce(sum(m.practical_hours), 0) as practical,
                       coalesce(sum(coalesce(m.theory_hours, 0) + coalesce(m.practical_hours, 0)) filter (where m.soft_skills), 0) as soft,
                       coalesce((select pc.hospitality from programme_capacity pc where pc.programme_id = p.id), false) as hospitality
                from programmes p
                left join lateral (select c.id, c.curriculum_version from curricula c where c.programme_id = p.id and c.status = 'APPROVED'
                                   order by c.curriculum_version desc limit 1) c on true
                left join curriculum_modules cm on cm.curriculum_id = c.id
                left join modules m on m.id = cm.module_id
                where p.active
                group by p.id, p.code, p.nactvet_programme_id, p.nactvet_category_code, p.name, c.id, c.curriculum_version
                order by 2""".formatted(StandardsService.PCODE), (rs, i) -> {
            int modules = rs.getInt("modules"), without = rs.getInt("without_hours"), theory = rs.getInt("theory"), practical = rs.getInt("practical"),
                    soft = rs.getInt("soft");
            boolean hosp = rs.getBoolean("hospitality");
            int total = theory + practical;
            Integer pp = total == 0 ? null : Math.round(practical * 100f / total);
            Integer sp = total == 0 ? null : Math.round(soft * 100f / total);
            int softTarget = hosp ? th.hospitalitySoftSkillsPct() : th.softSkillsMinPct();
            List<String> problems = new ArrayList<>();
            Long cid = rs.getObject("cid") == null ? null : rs.getLong("cid");
            if (cid == null) problems.add("No approved curriculum");
            else if (modules == 0) problems.add("The curriculum has no modules");
            else {
                if (without > 0) problems.add(without + " module(s) without hours");
                if (pp != null && pp < th.practicalMinPct()) problems.add("Practical " + pp + "%, below " + th.practicalMinPct() + "%");
                if (sp != null && sp < softTarget) problems.add("Soft skills " + sp + "%, below " + softTarget + "%");
                if (total == 0) problems.add("No hours recorded");
            }
            String state = cid == null || total == 0 ? "MISSING" : problems.isEmpty() ? "OK" : "WARNING";
            return new CurriculumHours(rs.getLong("id"), rs.getString("code"), rs.getString("name"), cid,
                    rs.getObject("curriculum_version") == null ? null : rs.getInt("curriculum_version"), modules, without, theory, practical, soft, pp, sp,
                    hosp, th.practicalMinPct(), softTarget, state, problems);
        });
    }

    @Transactional
    public List<CurriculumHours> saveHospitality(Long programmeId, boolean hospitality) {
        Integer n = jdbc.queryForObject("select count(*) from programmes where id = ?", Integer.class, programmeId);
        if (n == null || n == 0) throw new NotFoundException("Programme", programmeId);
        jdbc.update("""
                insert into programme_capacity (tenant_id, programme_id, hospitality, updated_by_name) values (?, ?, ?, ?)
                on conflict (tenant_id, programme_id) do update set hospitality = excluded.hospitality, updated_by_name = excluded.updated_by_name,
                  updated_at = now()""", TenantContext.require().id(), programmeId, hospitality, CurrentUser.name());
        audit.record("STANDARDS_HOSPITALITY_SET", "Programme", programmeId, Map.of("hospitality", hospitality));
        return curriculumHours();
    }

    // ------------------------------------------------------------------ Std 6: the vocational centre category

    public record CategoryCheck(String category, boolean met, List<String> reasons) {
    }

    public record Vtc(boolean applies, String held, boolean sectorSpecific, String meets, int occupations, int occupationsAboveLevelTwo, int highestLevel,
                      int boardMembers, List<CategoryCheck> categories) {
    }

    /**
     * Std 6 Parts I and II as CIMS reads them: occupations offered (active NVA programmes), how many go above NVA level II, and the
     * size of the Board. A: 8 occupations (4 for a sector-specific centre), 4 of them above level II, a Board of 7; B: 5 (2), 2 above
     * level II, a Board of 7; C: up to level II, a Board of 3; D: at least one occupation, a Board of 3.
     */
    @Transactional(readOnly = true)
    public Vtc vtc() {
        var th = standards.thresholds();
        int occupations = count("select count(*) from programmes where active and award_family = 'NVA'");
        int above = count("select count(*) from programmes where active and award_family = 'NVA' and coalesce(award_level, 0) > 2");
        int highest = count("select coalesce(max(award_level), 0) from programmes where active and award_family = 'NVA'");
        int board = count("select count(*) from board_members where active and term_ends_on >= current_date");
        List<CategoryCheck> checks = categories(occupations, above, highest, board, th.vtcSectorSpecific());
        String meets = checks.stream().filter(CategoryCheck::met).map(CategoryCheck::category).findFirst().orElse(null);
        return new Vtc(occupations > 0, th.vtcCategory(), th.vtcSectorSpecific(), meets, occupations, above, highest, board, checks);
    }

    static List<CategoryCheck> categories(int occupations, int above, int highest, int board, boolean sector) {
        List<CategoryCheck> out = new ArrayList<>();
        out.add(check("A", occupations, sector ? 4 : 8, above, 4, highest, 0, board, 7));
        out.add(check("B", occupations, sector ? 2 : 5, above, 2, highest, 0, board, 7));
        out.add(check("C", occupations, 1, above, 0, highest, 2, board, 3));
        out.add(check("D", occupations, 1, above, 0, highest, 1, board, 3));
        return out;
    }

    private static CategoryCheck check(String cat, int occ, int needOcc, int above, int needAbove, int highest, int needLevel, int board, int needBoard) {
        List<String> r = new ArrayList<>();
        if (occ < needOcc) r.add(needOcc + " occupation(s) needed, " + occ + " offered");
        if (above < needAbove) r.add(needAbove + " occupation(s) above level II needed, " + above + " offered");
        if (highest < needLevel) r.add("Training up to level " + needLevel + " needed");
        if (board < needBoard) r.add("A Board of at least " + needBoard + " needed, " + board + " serving");
        return new CategoryCheck(cat, r.isEmpty(), r);
    }

    // ------------------------------------------------------------------ for the self-assessment

    Map<String, Measured> measure() {
        Map<String, Measured> m = new HashMap<>();
        LocalDate today = LocalDate.now();
        var th = standards.thresholds();
        m.put("STRATEGIC_PLAN", doc(document("STRATEGIC_PLAN", today, th)));
        m.put("ME_FRAMEWORK", doc(document("ME_FRAMEWORK", today, th)));
        // the Board: meetings in the last 12 months, and members within their terms
        var g = governance();
        if (g.boardMembers() == 0) m.put("BOARD", new Measured("NOT_MET", "No Board members recorded"));
        else {
            boolean meetings = g.boardMeetings() >= g.minMeetings();
            boolean terms = g.membersOutOfTerm() == 0;
            String d = g.boardMeetings() + " Board meeting(s) in the last 12 months (at least " + g.minMeetings() + "); "
                    + (terms ? "every member within term" : g.membersOutOfTerm() + " member(s) past their term");
            m.put("BOARD", new Measured(meetings && terms ? "MET" : meetings || terms ? "PARTLY" : "NOT_MET", d));
        }
        // committees, and the organisational structure
        long present = g.committees().stream().filter(c -> !"MISSING".equals(c.state())).count();
        List<String> missing = g.committees().stream().filter(c -> "MISSING".equals(c.state())).map(CommitteeState::name).toList();
        DocumentState organogram = g.documents().stream().filter(d -> "ORGANOGRAM".equals(d.kind())).findFirst().orElseThrow();
        String cd = present + " of " + REQUIRED_COMMITTEES.size() + " required committees" + (missing.isEmpty() ? "" : " (missing: " + String.join(", ", missing) + ")")
                + "; organisational structure " + ("MISSING".equals(organogram.state()) ? "not recorded" : "approved on " + organogram.approvedOn());
        boolean allCommittees = missing.isEmpty();
        m.put("COMMITTEES", new Measured(allCommittees && !"MISSING".equals(organogram.state()) ? "MET" : present * 2 >= REQUIRED_COMMITTEES.size() ? "PARTLY" : "NOT_MET", cut(cd)));
        // the QA system: committee chaired by the Principal, policy in force, this year's work plan
        Qa qa = qa();
        List<String> gaps = new ArrayList<>();
        if (qa.committeeId() == null) gaps.add("no QA committee");
        else if (!qa.chairIsPrincipal()) gaps.add("the QA committee's chair is not marked as the Principal");
        if (!"OK".equals(qa.policy().state())) gaps.add("MISSING".equals(qa.policy().state()) ? "no QA policy" : "the QA policy is due for review");
        if (qa.planItems() == 0) gaps.add("no work plan for " + qa.planYear());
        m.put("QA_SYSTEM", new Measured(gaps.isEmpty() ? "MET" : gaps.size() < 3 ? "PARTLY" : "NOT_MET",
                gaps.isEmpty() ? "QA committee chaired by the Principal; policy in force; " + qa.planItems() + " work plan item(s) for " + qa.planYear()
                        : "To do: " + String.join("; ", gaps)));
        m.put("HR_POLICY", docs(List.of(document("HR_POLICY", today, th), document("SCHEME_OF_SERVICE", today, th))));
        m.put("FINANCE_DOCS", docs(List.of(document("BUDGET", today, th), document("AUDITED_ACCOUNTS", today, th))));
        // Std 3 Part I: practical and soft-skills shares
        var hours = curriculumHours();
        var measured = hours.stream().filter(h -> !"MISSING".equals(h.state())).toList();
        if (measured.isEmpty()) m.put("CURRICULUM_HOURS", new Measured("NOT_MET", "No module hours recorded: give each module its theory and practical hours"));
        else {
            int ok = (int) measured.stream().filter(h -> "OK".equals(h.state())).count();
            Measured s = StandardsAssessmentService.share(ok, hours.size(), "programme(s) at " + th.practicalMinPct() + "% practical and the soft-skills share");
            m.put("CURRICULUM_HOURS", s);
        }
        // Std 3 Part I: curricula reviewed after two cycles, with employers
        var review = jdbc.queryForList("""
                select p.id, greatest(1, ceil(coalesce(p.duration_semesters, 2) / 2.0))::int as cycle_years,
                       (select max(coalesce(c.approved_at::date, c.created_at::date)) from curricula c where c.programme_id = p.id and c.status = 'APPROVED') as approved
                from programmes p where p.active""");
        int reviewed = (int) review.stream().filter(r -> {
            LocalDate a = date(r.get("approved"));
            return a != null && !a.plusYears(2L * ((Number) r.get("cycle_years")).intValue()).isBefore(today);
        }).count();
        int feedback = count("select count(*) from employer_feedback where received_on > current_date - interval '12 months'");
        Measured rv = StandardsAssessmentService.share(reviewed, review.size(), "programme(s) with a curriculum approved within two cycles");
        String rd = rv.detail() + "; " + feedback + " employer feedback record(s) in the last 12 months";
        m.put("CURRICULUM_REVIEW", new Measured("MET".equals(rv.state()) && feedback == 0 ? "PARTLY" : rv.state(), cut(rd)));
        m.put("EMPLOYER_FEEDBACK", feedback > 0 ? new Measured("MET", feedback + " employer feedback record(s) in the last 12 months")
                : new Measured("NOT_MET", "No employer feedback in the last 12 months"));
        // b135, Std 3 Part I: modules of the semester with their materials online
        Long sem = standards.currentSemester(null);
        int offerings = sem == null ? 0 : count("select count(*) from module_offerings where semester_id = " + sem);
        int online = sem == null ? 0 : count("""
                select count(*) from module_offerings o where o.semester_id = %d
                  and exists (select 1 from course_materials c where c.offering_id = o.id and c.published)""".formatted(sem));
        if (offerings == 0) m.put("DIGITAL_DELIVERY", new Measured("NA", "No modules offered this semester"));
        else {
            int pct = Math.round(online * 100f / offerings);
            m.put("DIGITAL_DELIVERY", new Measured(pct >= th.digitalDeliveryPct() ? "MET" : online > 0 ? "PARTLY" : "NOT_MET",
                    online + " of " + offerings + " module(s) this semester with materials online (" + pct + "%; at least " + th.digitalDeliveryPct() + "%)"));
        }
        // Std 2 Part I: trainers' timetabled hours a week
        var load = workload(sem);
        if (load.isEmpty()) m.put("TRAINER_WORKLOAD", new Measured("NA", "No timetable for the semester"));
        else {
            List<String> over = load.stream().filter(w -> w.hours() > th.trainerMaxHours()).map(w -> w.name() + " " + fmt(w.hours()) + " h").toList();
            Measured w = StandardsAssessmentService.share(load.size() - over.size(), load.size(), "trainer(s) timetabled within " + th.trainerMaxHours() + " hours a week");
            m.put("TRAINER_WORKLOAD", new Measured(w.state(), cut(w.detail() + (over.isEmpty() ? "" : "; over: " + String.join(", ", over.stream().limit(5).toList())))));
        }
        // Std 4 Part III: at most so many trainees a mentor (counsellor) sees in a day, and the gender desk
        List<Map<String, Object>> busy = jdbc.queryForList("""
                select n.by_name, (n.at at time zone 'Africa/Dar_es_Salaam')::date as day, count(distinct c.student_id) as trainees
                from counselling_notes n join counselling_cases c on c.id = n.case_id
                where n.at > now() - interval '6 months' and n.by_name is not null
                group by 1, 2 having count(distinct c.student_id) > ? order by 3 desc""", th.mentorMaxPerDay());
        int days = count("""
                select count(*) from (select distinct n.by_name, (n.at at time zone 'Africa/Dar_es_Salaam')::date from counselling_notes n
                where n.at > now() - interval '6 months' and n.by_name is not null) d""");
        boolean gender = count("select count(*) from helpdesk_categories where active and gender_related") > 0;
        String md = (days == 0 ? "No counselling sessions recorded in the last six months"
                : busy.isEmpty() ? "No mentor saw more than " + th.mentorMaxPerDay() + " trainees in a day in the last six months"
                : busy.size() + " day(s) a mentor saw more than " + th.mentorMaxPerDay() + " trainees (most: " + busy.get(0).get("trainees") + ")")
                + "; " + (gender ? "a gender desk is open" : "no help desk category is marked as the gender desk");
        int good = (busy.isEmpty() && days > 0 ? 1 : 0) + (gender ? 1 : 0);
        m.put("MENTORING", new Measured(good == 2 ? "MET" : good == 1 || busy.isEmpty() ? "PARTLY" : "NOT_MET", cut(md)));
        // Std 6: the category held against what CIMS sees
        Vtc v = vtc();
        if (!v.applies()) m.put("VTC_CATEGORY", new Measured("NA", "No NVA programmes"));
        else if (v.held() == null) m.put("VTC_CATEGORY", new Measured("NOT_MET", "Record the centre's category (A to D) in the settings"
                + (v.meets() == null ? "" : "; the records meet category " + v.meets())));
        else if (v.meets() != null && v.meets().compareTo(v.held()) <= 0) {
            m.put("VTC_CATEGORY", new Measured("MET", "Category " + v.held() + "; the records meet category " + v.meets()));
        } else {
            CategoryCheck held = v.categories().stream().filter(c -> c.category().equals(v.held())).findFirst().orElseThrow();
            m.put("VTC_CATEGORY", new Measured(v.meets() == null ? "NOT_MET" : "PARTLY", cut("Category " + v.held() + ": " + String.join("; ", held.reasons())
                    + (v.meets() == null ? "" : "; the records meet category " + v.meets()))));
        }
        m.putAll(more());
        return m;
    }

    // ------------------------------------------------------------------ b139: the last items measured

    public record OnlineItem(String key, String name, boolean available, String detail) {
    }

    public record OnlineInfo(int available, int total, int pct, int target, List<OnlineItem> items) {
    }

    /** Std 4 Part II: the information trainees need, and whether they find it online (the public site or the student portal). */
    @Transactional(readOnly = true)
    public OnlineInfo onlineInfo() {
        List<OnlineItem> items = new ArrayList<>();
        items.add(doc("PROSPECTUS", "Prospectus", List.of("PROSPECTUS")));
        items.add(doc("HANDBOOK", "Trainees' handbook or by-laws", List.of("HANDBOOK", "BYLAWS")));
        items.add(doc("EXAM_REGULATIONS", "Examination regulations", List.of("EXAM_REGULATIONS")));
        var year = jdbc.queryForList("select code, almanac_published_at is not null as published from academic_years order by is_current desc, code desc limit 1");
        boolean almanac = !year.isEmpty() && Boolean.TRUE.equals(year.get(0).get("published"));
        items.add(new OnlineItem("ALMANAC", "Almanac of the year", almanac, year.isEmpty() ? "No academic year"
                : almanac ? "The " + year.get(0).get("code") + " almanac is published on the public site"
                : "The " + year.get(0).get("code") + " almanac is not published (Institution › Almanac)"));
        int programmes = count("select count(*) from programmes where active");
        items.add(new OnlineItem("PROGRAMMES", "Programmes and entry requirements", programmes > 0,
                programmes > 0 ? programmes + " programme(s) on the public site" : "No active programmes"));
        int fees = count("""
                select count(*) from fee_structures f join academic_years y on y.id = f.academic_year_id
                where f.status = 'APPROVED' and y.id = (select id from academic_years order by is_current desc, code desc limit 1)""");
        int feesGuide = count("select count(*) from trainee_documents where kind = 'FEES_GUIDE' and published and data is not null");
        items.add(new OnlineItem("FEES", "Fees and how to pay", fees > 0 || feesGuide > 0, fees > 0
                ? fees + " approved fee structure(s) for the year: trainees see their fees and control numbers in the student portal"
                : feesGuide > 0 ? "A fees guide is published" : "No approved fee structure for the year and no fees guide published"));
        Long sem = standards.currentSemester(null);
        boolean timetable = sem != null && count("select count(*) from semesters where id = " + sem + " and class_timetable_published_at is not null") > 0;
        items.add(new OnlineItem("TIMETABLE", "Class timetable", timetable, sem == null ? "No current semester"
                : timetable ? "Published in the student portal" : "This semester's class timetable is not published"));
        int materials = sem == null ? 0 : count("""
                select count(*) from course_materials c join module_offerings o on o.id = c.offering_id where o.semester_id = %d and c.published""".formatted(sem));
        items.add(new OnlineItem("MATERIALS", "Course materials", materials > 0, materials > 0 ? materials + " item(s) published this semester"
                : "No course materials published this semester"));
        int available = (int) items.stream().filter(OnlineItem::available).count();
        int pct = Math.round(available * 100f / items.size());
        Integer target = standards.thresholds().onlineInfoPct();
        return new OnlineInfo(available, items.size(), pct, target == null ? 95 : target, items);
    }

    private OnlineItem doc(String key, String name, List<String> kinds) {
        String in = String.join(", ", kinds.stream().map(k -> "'" + k + "'").toList());
        int published = count("select count(*) from trainee_documents where kind in (" + in + ") and published and data is not null");
        int any = count("select count(*) from trainee_documents where kind in (" + in + ")");
        return new OnlineItem(key, name, published > 0, published > 0 ? published + " published on the public site and in the student portal"
                : any > 0 ? "Recorded but not published, or without its file" : "None recorded");
    }

    static final List<String> SAFETY_CHECKS = List.of("FIRE_SAFETY", "FIRST_AID", "ACCESSIBILITY", "ICT_INTERNET");
    static final Map<String, String> CHECK_NAMES = Map.of("FIRE_SAFETY", "Fire safety", "FIRST_AID", "First aid", "ACCESSIBILITY",
            "Access for people with disabilities", "ICT_INTERNET", "ICT and internet for trainees");

    /** The items b139 measures: 2.3, 2.5, 3.9, 6.5, 7.4, 8.2 and 8.3. */
    @Transactional(readOnly = true)
    public Map<String, Measured> more() {
        Map<String, Measured> m = new LinkedHashMap<>();
        var th = standards.thresholds();
        // 2.3: teaching venues with their floor area, equipment and condition
        List<Map<String, Object>> venues = jdbc.queryForList("""
                select v.id, v.kind, v.capacity, d.id as detail, d.area_sqm, d.equipped, d.condition
                from teaching_venues v left join facility_details d on d.venue_id = v.id where v.active""");
        if (venues.isEmpty()) m.put("FACILITIES", new Measured("NOT_MET", "No teaching venues recorded (Teaching › Timetable › Venues)"));
        else {
            int ok = 0, noDetail = 0, small = 0;
            boolean practical = false;
            for (var v : venues) {
                if (List.of("LABORATORY", "COMPUTER_LAB", "WORKSHOP").contains(v.get("kind"))) practical = true;
                if (v.get("detail") == null) { noDetail++; continue; }
                boolean fits = true;
                if (v.get("area_sqm") == null) fits = false;
                else if (th.minAreaPerTrainee() != null && ((Number) v.get("capacity")).intValue() > 0
                        && ((Number) v.get("area_sqm")).doubleValue() / ((Number) v.get("capacity")).intValue() < th.minAreaPerTrainee().doubleValue()) {
                    fits = false;
                    small++;
                }
                if (fits && "FULLY".equals(v.get("equipped")) && !"POOR".equals(v.get("condition"))) ok++;
            }
            Measured f = StandardsAssessmentService.share(ok, venues.size(), "teaching venue(s) fully equipped, not in poor condition, with the floor area recorded"
                    + (th.minAreaPerTrainee() == null ? "" : " (at least " + th.minAreaPerTrainee().stripTrailingZeros().toPlainString() + " m² a trainee)"));
            String detail = f.detail() + (noDetail > 0 ? "; " + noDetail + " without their details" : "") + (small > 0 ? "; " + small + " too small for their seats" : "")
                    + (practical ? "" : "; no workshop or laboratory recorded");
            m.put("FACILITIES", new Measured(!practical && "MET".equals(f.state()) ? "PARTLY" : f.state(), cut(detail)));
        }
        // 2.5: the yearly fire, first aid, accessibility and ICT checks
        List<String> parts = new ArrayList<>();
        int passed = 0, seen = 0;
        for (String k : SAFETY_CHECKS) {
            var last = jdbc.queryForList("""
                    select checked_on, outcome from facility_checks where kind = ? and checked_on > current_date - interval '12 months'
                    order by checked_on desc, id desc limit 1""", k);
            if (last.isEmpty()) parts.add(CHECK_NAMES.get(k) + ": no check in the last 12 months");
            else {
                seen++;
                String outcome = (String) last.get(0).get("outcome");
                if ("PASSED".equals(outcome)) passed++;
                parts.add(CHECK_NAMES.get(k) + ": " + ("PASSED".equals(outcome) ? "passed" : "ISSUES".equals(outcome) ? "issues found" : "failed")
                        + " on " + date(last.get(0).get("checked_on")));
            }
        }
        int accessible = count("select count(*) from facility_details d join teaching_venues v on v.id = d.venue_id where v.active and d.accessible");
        parts.add(accessible + " teaching venue(s) accessible to people with disabilities");
        m.put("SAFETY_ICT", new Measured(passed == SAFETY_CHECKS.size() ? "MET" : seen > 0 ? "PARTLY" : "NOT_MET", cut(String.join("; ", parts))));
        // 3.9: staff appraised in the year (or the year before, early in a year)
        int year = LocalDate.now().getYear();
        int staff = count("select count(*) from staff_members where status = 'ACTIVE'");
        int appraised = count("""
                select count(distinct m.id) from staff_members m join staff_appraisals a on a.staff_member_id = m.id
                where m.status = 'ACTIVE' and a.status = 'DONE' and a.appraisal_year >= %d""".formatted(year - 1));
        m.put("APPRAISAL", StandardsAssessmentService.share(appraised, staff, "active member(s) of staff appraised for " + (year - 1) + " or " + year));
        // 6.5: the information trainees find online
        OnlineInfo oi = onlineInfo();
        List<String> missing = oi.items().stream().filter(i -> !i.available()).map(OnlineItem::name).toList();
        m.put("ONLINE_INFO", new Measured(oi.pct() >= oi.target() ? "MET" : oi.pct() >= 50 ? "PARTLY" : "NOT_MET",
                cut(oi.available() + " of " + oi.total() + " kinds of information online (" + oi.pct() + "%; at least " + oi.target() + "%)"
                        + (missing.isEmpty() ? "" : "; missing: " + String.join(", ", missing)))));
        // 7.4: research, innovation, consultancy and community service, and links with industry and the community
        String recent = "status in ('ONGOING', 'COMPLETED') and coalesce(ends_on, current_date) >= current_date - interval '3 years'";
        int research = count("select count(*) from research_projects where kind in ('APPLIED_RESEARCH', 'INNOVATION') and " + recent);
        int service = count("select count(*) from research_projects where kind in ('CONSULTANCY', 'COMMUNITY_SERVICE') and " + recent);
        int links = count("select count(*) from industry_links where active and (ends_on is null or ends_on >= current_date)");
        String rd = research + " research or innovation project(s) and " + service + " consultancy or community service project(s) in the last three years; "
                + links + " link(s) with industry and the community in force";
        m.put("RESEARCH_LINKS", new Measured(research > 0 && links > 0 ? "MET" : research + service + links > 0 ? "PARTLY" : "NOT_MET", rd));
        // 8.2: income beyond trainees' fees
        java.math.BigDecimal other = jdbc.queryForObject("select coalesce(sum(amount), 0) from other_income where received_on > current_date - interval '12 months'",
                java.math.BigDecimal.class);
        int sources = count("select count(distinct source) from other_income where received_on > current_date - interval '12 months'");
        java.math.BigDecimal fees = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from payments where status in ('RECEIVED', 'ALLOCATED') and paid_at > now() - interval '12 months'""",
                java.math.BigDecimal.class);
        if (other.signum() == 0) m.put("OTHER_INCOME", new Measured("NOT_MET", "No income other than trainees' fees recorded in the last 12 months"));
        else {
            java.math.BigDecimal all = other.add(fees);
            int share = all.signum() == 0 ? 0 : other.multiply(java.math.BigDecimal.valueOf(100)).divide(all, 0, java.math.RoundingMode.HALF_UP).intValue();
            m.put("OTHER_INCOME", new Measured("MET", "TZS " + money(other) + " from " + sources + " kind(s) of source in the last 12 months ("
                    + share + "% of the income recorded, beside TZS " + money(fees) + " of fees)"));
        }
        // 8.3: the NACTVET quality assurance fee paid for the year
        Long yearId = jdbc.queryForList("select id from academic_years order by is_current desc, code desc limit 1", Long.class).stream().findFirst().orElse(null);
        if (yearId == null) m.put("QA_FEE_PAID", new Measured("NA", "No academic year"));
        else {
            var due = standards.qaFee(yearId);
            java.math.BigDecimal paid = jdbc.queryForObject("select coalesce(sum(amount), 0) from qa_fee_payments where academic_year_id = ?",
                    java.math.BigDecimal.class, yearId);
            String what = "the " + due.academicYear() + " QA fee";
            if (paid.signum() == 0) {
                m.put("QA_FEE_PAID", new Measured("NOT_MET", "No payment of " + what + " recorded" + (due.total() == null ? "" : " (TZS " + money(due.total()) + " for "
                        + due.trainees() + " trainee(s))")));
            } else if (due.total() == null || paid.compareTo(due.total()) >= 0) {
                m.put("QA_FEE_PAID", new Measured("MET", "TZS " + money(paid) + " paid for " + what + (due.total() == null ? "; the fee per trainee is not set"
                        : " (TZS " + money(due.total()) + " for " + due.trainees() + " trainee(s))")));
            } else {
                m.put("QA_FEE_PAID", new Measured("PARTLY", "TZS " + money(paid) + " of TZS " + money(due.total()) + " paid for " + what + " ("
                        + due.trainees() + " trainee(s))"));
            }
        }
        return m;
    }

    private static String money(java.math.BigDecimal a) {
        return java.text.NumberFormat.getIntegerInstance(Locale.ENGLISH).format(a.setScale(0, java.math.RoundingMode.HALF_UP));
    }

    public record Workload(Long userId, String name, double hours, int slots) {
    }

    /** Std 2 Part I: each trainer's timetabled hours a week in the semester. */
    @Transactional(readOnly = true)
    public List<Workload> workload(Long semester) {
        Long sem = semester != null ? semester : standards.currentSemester(null);
        if (sem == null) return List.of();
        return jdbc.query("""
                select t.lecturer_user_id, coalesce(u.full_name, 'Trainer ' || t.lecturer_user_id) as name,
                       sum(extract(epoch from (t.end_time - t.start_time)) / 3600.0) as hours, count(*) as slots
                from timetable_slots t join module_offerings o on o.id = t.offering_id
                left join user_accounts u on u.id = t.lecturer_user_id
                where o.semester_id = ? and t.lecturer_user_id is not null
                group by t.lecturer_user_id, u.full_name order by hours desc""",
                (rs, i) -> new Workload(rs.getLong(1), rs.getString(2), rs.getDouble(3), rs.getInt(4)), sem);
    }

    private static String fmt(double h) {
        return h == Math.floor(h) ? String.valueOf((long) h) : String.format(java.util.Locale.ENGLISH, "%.1f", h);
    }

    private static Measured doc(DocumentState d) {
        return switch (d.state()) {
            case "OK" -> new Measured("MET", d.name() + ": " + d.detail());
            case "WARNING" -> new Measured("PARTLY", d.name() + ": " + d.detail());
            default -> new Measured("NOT_MET", d.name() + ": none recorded");
        };
    }

    private static Measured docs(List<DocumentState> ds) {
        long ok = ds.stream().filter(d -> "OK".equals(d.state())).count();
        long any = ds.stream().filter(d -> !"MISSING".equals(d.state())).count();
        String detail = String.join("; ", ds.stream().map(d -> d.name() + ": " + ("MISSING".equals(d.state()) ? "none recorded" : d.detail())).toList());
        return new Measured(ok == ds.size() ? "MET" : any > 0 ? "PARTLY" : "NOT_MET", cut(detail));
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    static LocalDate date(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }

    private static String cut(String s) {
        return s.length() > 500 ? s.substring(0, 497) + "..." : s;
    }
}
