package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * The self-assessment against NACTVET's Standards for TVET (2025), phase 3 (b133): a round per assessment, its checklist
 * ({@link StandardsChecklist}) with the items CIMS can measure filled in from its records, a score per audit criterion against
 * NACTVET's 75 % threshold (met 2, partly 1, not met 0; not applicable left out) and action plans, due within one month, for a
 * criterion below it.
 */
@Service
@RequiredArgsConstructor
public class StandardsAssessmentService {

    public static final int THRESHOLD = 75;

    private final JdbcTemplate jdbc;
    private final StandardsService standards;
    private final StandardsEvidenceService evidence;
    private final AuditService audit;

    public record Measured(String state, String detail) {
    }

    public record Item(Long id, int criterion, String code, String statement, String reference, boolean auto, String state, String detail,
                       String responsible, String fileName, String updatedByName, OffsetDateTime updatedAt) {
    }

    public record Action(Long id, int criterion, String itemCode, String action, String owner, LocalDate dueOn, String status, LocalDate doneOn,
                         String note, boolean overdue) {
    }

    public record CriterionScore(int no, String name, Integer percent, int met, int partly, int notMet, int open, boolean below, int actions,
                                 boolean actionNeeded) {
    }

    public record Assessment(Long id, String title, String status, String createdByName, OffsetDateTime createdAt, OffsetDateTime refreshedAt,
                             String closedByName, OffsetDateTime closedAt, Integer overall, List<CriterionScore> criteria, List<Item> items,
                             List<Action> actions) {
    }

    public record Round(Long id, String title, String status, OffsetDateTime createdAt, OffsetDateTime closedAt, Integer overall, int below) {
    }

    public record ItemRequest(String state, String detail, String responsible) {
    }

    public record ActionRequest(Integer criterion, String itemCode, String action, String owner, LocalDate dueOn, String status, String note) {
    }

    // ------------------------------------------------------------------ rounds

    @Transactional(readOnly = true)
    public List<Round> rounds() {
        return jdbc.query("select id, title, status, created_at, closed_at from standards_assessments order by created_at desc", (rs, i) -> {
            Assessment a = load(rs.getLong(1));
            return new Round(a.id(), a.title(), a.status(), a.createdAt(), a.closedAt(), a.overall(),
                    (int) a.criteria().stream().filter(CriterionScore::below).count());
        });
    }

    @Transactional
    public Assessment start(String title) {
        if (jdbc.queryForObject("select count(*) from standards_assessments where status = 'OPEN'", Integer.class) > 0) {
            throw new BusinessRuleException("ASSESSMENT_OPEN", "A self-assessment is open already: close it before starting another");
        }
        String t = title == null || title.isBlank() ? "Self-assessment " + LocalDate.now().getYear() : title.trim();
        Long id = jdbc.queryForObject("insert into standards_assessments (tenant_id, title, created_by_name) values (?, ?, ?) returning id", Long.class,
                TenantContext.require().id(), t, CurrentUser.name());
        // what the last round said for the office's own items carries over, to be confirmed
        Long last = jdbc.queryForList("select id from standards_assessments where id <> ? order by created_at desc limit 1", Long.class, id)
                .stream().findFirst().orElse(null);
        Map<String, Map<String, Object>> before = new HashMap<>();
        if (last != null) {
            jdbc.queryForList("select code, state, detail, responsible from standards_assessment_items where assessment_id = ? and auto_key is null", last)
                    .forEach(r -> before.put((String) r.get("code"), r));
        }
        for (StandardsChecklist.Item it : StandardsChecklist.ITEMS) {
            Map<String, Object> b = it.auto() == null ? before.get(it.code()) : null;
            jdbc.update("""
                    insert into standards_assessment_items (tenant_id, assessment_id, criterion, code, statement, reference, auto_key, state, detail, responsible)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", TenantContext.require().id(), id, it.criterion(), it.code(), it.statement(), it.reference(),
                    it.auto(), b == null ? null : b.get("state"), b == null ? null : b.get("detail"), b == null ? null : b.get("responsible"));
        }
        refreshItems(id);
        audit.record("STANDARDS_ASSESSMENT_STARTED", "StandardsAssessment", id, Map.of("title", t));
        return load(id);
    }

    @Transactional
    public Assessment refresh(Long id) {
        requireOpen(id);
        refreshItems(id);
        return load(id);
    }

    @Transactional
    public Assessment close(Long id) {
        requireOpen(id);
        refreshItems(id);
        Assessment a = load(id);
        long open = a.items().stream().filter(i -> i.state() == null).count();
        if (open > 0) throw new BusinessRuleException("ITEMS_OPEN", open + " item(s) not yet assessed: mark each met, partly met, not met or not applicable");
        List<String> without = a.criteria().stream().filter(CriterionScore::actionNeeded).map(c -> c.no() + ". " + c.name()).toList();
        if (!without.isEmpty()) {
            throw new BusinessRuleException("ACTION_PLAN_MISSING", "Below " + THRESHOLD + "% without an action plan: " + String.join(", ", without));
        }
        jdbc.update("update standards_assessments set status = 'CLOSED', closed_by_name = ?, closed_at = now() where id = ?", CurrentUser.name(), id);
        audit.record("STANDARDS_ASSESSMENT_CLOSED", "StandardsAssessment", id, Map.of("overall", String.valueOf(a.overall())));
        return load(id);
    }

    private void requireOpen(Long id) {
        List<String> s = jdbc.queryForList("select status from standards_assessments where id = ?", String.class, id);
        if (s.isEmpty()) throw new NotFoundException("Self-assessment", id);
        if (!"OPEN".equals(s.get(0))) throw new BusinessRuleException("ASSESSMENT_CLOSED", "This self-assessment is closed");
    }

    // ------------------------------------------------------------------ items

    @Transactional
    public Assessment saveItem(Long itemId, ItemRequest r) {
        Map<String, Object> it = item(itemId);
        requireOpen(((Number) it.get("assessment_id")).longValue());
        if (it.get("auto_key") != null && r.state() != null && !Objects.equals(r.state(), it.get("state"))) {
            throw new BusinessRuleException("MEASURED_BY_CIMS", "CIMS measures this item: correct the records it reads, then refresh");
        }
        if (r.state() != null && !Set.of("MET", "PARTLY", "NOT_MET", "NA").contains(r.state())) {
            throw new BusinessRuleException("INVALID_STATE", "MET, PARTLY, NOT_MET or NA");
        }
        if (it.get("auto_key") == null) {
            jdbc.update("update standards_assessment_items set state = ?, detail = ?, responsible = ?, updated_by_name = ?, updated_at = now() where id = ?",
                    r.state(), blank(r.detail()), blank(r.responsible()), CurrentUser.name(), itemId);
        } else {
            jdbc.update("update standards_assessment_items set responsible = ?, updated_by_name = ?, updated_at = now() where id = ?",
                    blank(r.responsible()), CurrentUser.name(), itemId);
        }
        audit.record("STANDARDS_ITEM_ASSESSED", "StandardsAssessment", ((Number) it.get("assessment_id")).longValue(),
                Map.of("item", it.get("code"), "state", String.valueOf(r.state())));
        return load(((Number) it.get("assessment_id")).longValue());
    }

    @Transactional
    public Assessment attach(Long itemId, MultipartFile file) {
        Map<String, Object> it = item(itemId);
        requireOpen(((Number) it.get("assessment_id")).longValue());
        if (file == null || file.isEmpty()) throw new BusinessRuleException("FILE_MISSING", "Choose the evidence file");
        if (file.getSize() > 10 * 1024 * 1024) throw new BusinessRuleException("FILE_TOO_LARGE", "Evidence is at most 10 MB a file");
        try {
            jdbc.update("update standards_assessment_items set file_name = ?, content_type = ?, data = ?, updated_by_name = ?, updated_at = now() where id = ?",
                    file.getOriginalFilename(), file.getContentType(), file.getBytes(), CurrentUser.name(), itemId);
        } catch (IOException e) {
            throw new BusinessRuleException("FILE_UNREADABLE", "The file could not be read");
        }
        return load(((Number) it.get("assessment_id")).longValue());
    }

    @Transactional(readOnly = true)
    public StandardsService.ReportFile evidence(Long itemId) {
        return jdbc.query("select file_name, content_type, data from standards_assessment_items where id = ? and data is not null",
                        (rs, i) -> new StandardsService.ReportFile(rs.getString(1), rs.getString(2), rs.getBytes(3)), itemId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Evidence", itemId));
    }

    private Map<String, Object> item(Long itemId) {
        List<Map<String, Object>> it = jdbc.queryForList("select assessment_id, code, auto_key, state from standards_assessment_items where id = ?", itemId);
        if (it.isEmpty()) throw new NotFoundException("Checklist item", itemId);
        return it.get(0);
    }

    // ------------------------------------------------------------------ actions

    @Transactional
    public Assessment addAction(Long assessmentId, ActionRequest r) {
        requireOpen(assessmentId);
        if (r.criterion() == null || r.criterion() < 1 || r.criterion() > 8) throw new BusinessRuleException("INVALID_CRITERION", "Criterion 1 to 8");
        if (r.action() == null || r.action().isBlank() || r.owner() == null || r.owner().isBlank()) {
            throw new BusinessRuleException("MISSING_DETAILS", "Give the action and who owns it");
        }
        LocalDate due = r.dueOn() != null ? r.dueOn() : LocalDate.now().plusMonths(1);
        jdbc.update("""
                insert into standards_actions (tenant_id, assessment_id, criterion, item_code, action, owner, due_on, note, created_by_name)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""", TenantContext.require().id(), assessmentId, r.criterion(), blank(r.itemCode()), r.action().trim(),
                r.owner().trim(), due, blank(r.note()), CurrentUser.name());
        audit.record("STANDARDS_ACTION_ADDED", "StandardsAssessment", assessmentId, Map.of("criterion", r.criterion(), "due", due.toString()));
        return load(assessmentId);
    }

    /** An action is followed up after the round is closed too: done, its note, its date. */
    @Transactional
    public Assessment saveAction(Long actionId, ActionRequest r) {
        List<Long> a = jdbc.queryForList("select assessment_id from standards_actions where id = ?", Long.class, actionId);
        if (a.isEmpty()) throw new NotFoundException("Action", actionId);
        boolean done = "DONE".equals(r.status());
        jdbc.update("""
                update standards_actions set action = coalesce(?, action), owner = coalesce(?, owner), due_on = coalesce(?, due_on), status = ?,
                    done_on = case when ? then coalesce(done_on, current_date) else null end, note = ? where id = ?""",
                blank(r.action()), blank(r.owner()), r.dueOn(), done ? "DONE" : "OPEN", done, blank(r.note()), actionId);
        audit.record("STANDARDS_ACTION_UPDATED", "StandardsAssessment", a.get(0), Map.of("action", actionId, "status", done ? "DONE" : "OPEN"));
        return load(a.get(0));
    }

    // ------------------------------------------------------------------ reading a round

    @Transactional(readOnly = true)
    public Assessment get(Long id) {
        return load(id);
    }

    Assessment load(Long id) {
        List<Map<String, Object>> h = jdbc.queryForList("""
                select title, status, created_by_name, created_at, refreshed_at, closed_by_name, closed_at from standards_assessments where id = ?""", id);
        if (h.isEmpty()) throw new NotFoundException("Self-assessment", id);
        Map<String, Object> a = h.get(0);
        List<Item> items = jdbc.query("""
                select id, criterion, code, statement, reference, auto_key, state, detail, responsible, file_name, updated_by_name, updated_at
                from standards_assessment_items where assessment_id = ? order by criterion, string_to_array(code, '.')::int[]""",
                (rs, i) -> new Item(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6) != null,
                        rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11),
                        rs.getObject(12, OffsetDateTime.class)), id);
        LocalDate today = LocalDate.now();
        List<Action> actions = jdbc.query("""
                select id, criterion, item_code, action, owner, due_on, status, done_on, note from standards_actions where assessment_id = ?
                order by status desc, due_on""", (rs, i) -> {
            LocalDate due = rs.getObject(6, LocalDate.class);
            return new Action(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5), due, rs.getString(7),
                    rs.getObject(8, LocalDate.class), rs.getString(9), "OPEN".equals(rs.getString(7)) && due.isBefore(today));
        }, id);
        List<CriterionScore> scores = scores(items, actions);
        int got = 0, max = 0;
        for (Item i : items) {
            if (i.state() == null || "NA".equals(i.state())) continue;
            max += 2;
            got += points(i.state());
        }
        return new Assessment(id, (String) a.get("title"), (String) a.get("status"), (String) a.get("created_by_name"),
                odt(a.get("created_at")), odt(a.get("refreshed_at")), (String) a.get("closed_by_name"), odt(a.get("closed_at")),
                max == 0 ? null : Math.round(100f * got / max), scores, items, actions);
    }

    static int points(String state) {
        return "MET".equals(state) ? 2 : "PARTLY".equals(state) ? 1 : 0;
    }

    /** Each criterion's score: points over the most it could get, its assessed items only; below 75 % needs an action plan. */
    static List<CriterionScore> scores(List<Item> items, List<Action> actions) {
        List<CriterionScore> out = new ArrayList<>();
        for (StandardsChecklist.Criterion c : StandardsChecklist.CRITERIA) {
            List<Item> its = items.stream().filter(i -> i.criterion() == c.no()).toList();
            int met = 0, partly = 0, notMet = 0, open = 0, got = 0, max = 0;
            for (Item i : its) {
                if (i.state() == null) {
                    open++;
                    continue;
                }
                switch (i.state()) {
                    case "MET" -> met++;
                    case "PARTLY" -> partly++;
                    case "NOT_MET" -> notMet++;
                    default -> { }
                }
                if (!"NA".equals(i.state())) {
                    max += 2;
                    got += points(i.state());
                }
            }
            Integer pct = max == 0 ? null : Math.round(100f * got / max);
            boolean below = pct != null && pct < THRESHOLD;
            int acts = (int) actions.stream().filter(a -> a.criterion() == c.no()).count();
            out.add(new CriterionScore(c.no(), c.name(), pct, met, partly, notMet, open, below, acts, below && acts == 0));
        }
        return out;
    }

    private static OffsetDateTime odt(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime x) return x;
        if (o instanceof java.sql.Timestamp t) return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        return OffsetDateTime.parse(o.toString());
    }

    // ------------------------------------------------------------------ what CIMS measures

    void refreshItems(Long id) {
        syncItems(id);
        Map<String, Measured> m = measure();
        jdbc.queryForList("select id, auto_key from standards_assessment_items where assessment_id = ? and auto_key is not null", id).forEach(r -> {
            Measured x = m.getOrDefault((String) r.get("auto_key"), new Measured(null, "Not measured"));
            jdbc.update("update standards_assessment_items set state = ?, detail = ?, updated_by_name = 'CIMS', updated_at = now() where id = ?",
                    x.state(), x.detail(), r.get("id"));
        });
        jdbc.update("update standards_assessments set refreshed_at = now() where id = ?", id);
    }

    /** An open round takes up checklist items added (or newly measured) since it started; the office's answers stay. */
    private void syncItems(Long id) {
        Map<String, Map<String, Object>> have = new HashMap<>();
        jdbc.queryForList("select id, code, auto_key, statement from standards_assessment_items where assessment_id = ?", id)
                .forEach(r -> have.put((String) r.get("code"), r));
        for (StandardsChecklist.Item it : StandardsChecklist.ITEMS) {
            Map<String, Object> h = have.get(it.code());
            if (h == null) {
                jdbc.update("""
                        insert into standards_assessment_items (tenant_id, assessment_id, criterion, code, statement, reference, auto_key)
                        values (?, ?, ?, ?, ?, ?, ?)""", TenantContext.require().id(), id, it.criterion(), it.code(), it.statement(), it.reference(), it.auto());
            } else if (!Objects.equals(h.get("auto_key"), it.auto()) || !Objects.equals(h.get("statement"), it.statement())) {
                jdbc.update("update standards_assessment_items set auto_key = ?, statement = ?, reference = ? where id = ?",
                        it.auto(), it.statement(), it.reference(), h.get("id"));
            }
        }
    }

    /** A share to a state: all → met, at least half → partly met, less → not met; nothing to count → not met (or n/a). */
    static Measured share(int ok, int of, String what) {
        if (of == 0) return new Measured("NOT_MET", "No " + what + " recorded");
        String d = ok + " of " + of + " " + what;
        return new Measured(ok == of ? "MET" : ok * 2 >= of ? "PARTLY" : "NOT_MET", d);
    }

    Map<String, Measured> measure() {
        Map<String, Measured> m = new HashMap<>();
        int assets = count("select count(*) from assets where status <> 'DISPOSED'");
        int scheduled = count("select count(*) from assets where status <> 'DISPOSED' and maintenance_every_months is not null");
        int overdue = count("select count(*) from assets where status <> 'DISPOSED' and next_maintenance_on < current_date");
        if (assets == 0) m.put("ASSETS", new Measured("NOT_MET", "No assets recorded"));
        else {
            Measured a = share(scheduled, assets, "asset(s) in the digital inventory with a maintenance schedule");
            m.put("ASSETS", new Measured(overdue > 0 && "MET".equals(a.state()) ? "PARTLY" : a.state(),
                    a.detail() + (overdue > 0 ? "; " + overdue + " overdue for maintenance" : "")));
        }
        var cap = standards.capacity(null);
        m.put("CAPACITY", share((int) cap.stream().filter(c -> c.limits().stream().allMatch(l -> l.value() != null)).count(), cap.size(),
                "programme(s) with all four capacity figures"));
        int books = count("select count(*) from library_items");
        int digital = count("select count(*) from library_items where digital");
        int target = standards.thresholds().digitalLibraryPct();
        var th = standards.thresholds();
        int trainees = count("select count(*) from students where status = 'ACTIVE'");
        int seatsNeeded = (int) Math.ceil(trainees * th.librarySeatsPct() / 100.0);
        Integer seats = th.librarySeats();
        String seatText = seats == null ? "library seats not recorded in the settings"
                : seats + " seat(s) for " + trainees + " trainee(s) (at least " + seatsNeeded + ")";
        boolean seatsOk = seats != null && seats >= seatsNeeded;
        if (books == 0) m.put("LIBRARY", new Measured("NOT_MET", "No library items recorded; " + seatText));
        else {
            int pct = Math.round(digital * 100f / books);
            String state = pct >= target ? "MET" : digital > 0 ? "PARTLY" : "NOT_MET";
            if (!seatsOk && "MET".equals(state)) state = "PARTLY";
            m.put("LIBRARY", new Measured(state, books + " item(s) in the library system; " + pct + "% digital (at least " + target + "%); " + seatText));
        }
        var ts = standards.trainers(null);
        m.put("LICENCE", share((int) ts.stream().filter(t -> "OK".equals(t.licence().state())).count(), ts.size(), "trainer(s) with a valid licence"));
        m.put("QUALIFICATION", share((int) ts.stream().filter(t -> "OK".equals(t.qualification().state())).count(), ts.size(),
                "trainer(s) qualified above the level taught"));
        m.put("INDUSTRY", share((int) ts.stream().filter(t -> "OK".equals(t.industry().state())).count(), ts.size(), "trainer(s) with industry experience"));
        m.put("TRAINING", share((int) ts.stream().filter(t -> "OK".equals(t.training().state())).count(), ts.size(), "trainer(s) with enough training"));
        m.put("ATTACHMENT", share((int) ts.stream().filter(t -> "OK".equals(t.attachment().state())).count(), ts.size(),
                "trainer(s) with a month's attachment this year"));
        var r = standards.ratios(null);
        m.put("TRAINER_RATIO", share((int) r.programmes().stream().filter(StandardsService.ProgrammeRatio::ok).count(), r.programmes().size(),
                "programme(s) within the trainer ratio"));
        m.put("TECHNICIAN_RATIO", share((int) r.departments().stream().filter(StandardsService.DepartmentRatio::ok).count(), r.departments().size(),
                "department(s) within the technician ratio"));
        m.put("NACTVET_PROGRAMMES", share(count("select count(*) from programmes where active and coalesce(nactvet_programme_id, '') <> ''"),
                count("select count(*) from programmes where active"), "programme(s) with a NACTVET programme ID"));
        Long sem = standards.currentSemester(null);
        int sessions = sem == null ? 0 : count("""
                select count(*) from class_sessions cs join module_offerings mo on mo.id = cs.offering_id where mo.semester_id = """ + sem);
        int biometric = sem == null ? 0 : count("""
                select count(distinct cs.id) from class_sessions cs join module_offerings mo on mo.id = cs.offering_id
                join attendance_records r on r.session_id = cs.id and r.source = 'BIOMETRIC' where mo.semester_id = """ + sem);
        m.put("ATTENDANCE", sessions > 0 ? new Measured("MET", sessions + " class session(s) with attendance this semester"
                + (biometric > 0 ? ", " + biometric + " with biometric check-ins" : "; no biometric register yet"))
                : new Measured("NOT_MET", "No attendance taken this semester"));
        int rounds = count("select count(*) from evaluation_rounds where created_at > now() - interval '12 months'");
        m.put("EVALUATION", rounds > 0 ? new Measured("MET", rounds + " evaluation round(s) in the last 12 months")
                : new Measured("NOT_MET", "No module evaluation in the last 12 months"));
        int finalSheets = count("select count(*) from result_sheets where status in ('CONFIRMED', 'PUBLISHED') and confirmed_at > now() - interval '12 months'");
        int sent = count("""
                select count(*) from result_sheets s where s.status in ('CONFIRMED', 'PUBLISHED') and s.confirmed_at > now() - interval '12 months'
                  and exists (select 1 from nactvet_result_submissions n where n.result_sheet_id = s.id and n.status in ('SUBMITTED', 'ACCEPTED'))""");
        int days = standards.thresholds().resultsUploadDays();
        int onTime = count("""
                select count(*) from result_sheets s where s.status in ('CONFIRMED', 'PUBLISHED') and s.confirmed_at > now() - interval '12 months'
                  and exists (select 1 from nactvet_result_submissions n where n.result_sheet_id = s.id and n.status in ('SUBMITTED', 'ACCEPTED')
                              and n.submitted_at <= s.confirmed_at + make_interval(days => %d))""".formatted(days));
        Double avgDays = jdbc.queryForObject("""
                select avg(extract(epoch from (n.submitted_at - s.confirmed_at)) / 86400) from result_sheets s
                join lateral (select min(submitted_at) as submitted_at from nactvet_result_submissions n where n.result_sheet_id = s.id
                              and n.status in ('SUBMITTED', 'ACCEPTED')) n on n.submitted_at is not null
                where s.status in ('CONFIRMED', 'PUBLISHED') and s.confirmed_at > now() - interval '12 months'""", Double.class);
        if (finalSheets == 0) m.put("RESULTS_SENT", new Measured("NA", "No results confirmed in the last 12 months"));
        else {
            Measured rs = share(onTime, finalSheets, "confirmed result sheet(s) sent to NACTVET within " + days + " days");
            m.put("RESULTS_SENT", new Measured(rs.state(), rs.detail() + "; " + sent + " sent in all"
                    + (avgDays == null ? "" : "; " + Math.round(avgDays) + " day(s) on average from confirmation")));
        }
        var ex = standards.examiners().stream().filter(StandardsService.Examiner::active).toList();
        m.put("EXAMINERS", ex.isEmpty() ? new Measured("NOT_MET", "No external examiner recorded")
                : share((int) ex.stream().filter(e -> e.problems().isEmpty()).count(), ex.size(), "external examiner(s) with nothing outstanding"));
        // tracer follow-ups due for graduations of the last four years: six months, one year and three years after the ceremony
        int due = 0, done = 0;
        List<String> late = new ArrayList<>();
        for (Map<String, Object> g : jdbc.queryForList("""
                select id, name, ceremony_date from graduations where ceremony_date is not null and ceremony_date <= current_date - interval '6 months'
                  and ceremony_date > current_date - interval '4 years' order by ceremony_date""")) {
            LocalDate on = StandardsEvidenceService.date(g.get("ceremony_date"));
            for (String[] f : new String[][]{{"SIX_MONTHS", "6", "six months"}, {"ONE_YEAR", "12", "one year"}, {"THREE_YEARS", "36", "three years"}}) {
                if (on.plusMonths(Integer.parseInt(f[1])).isAfter(LocalDate.now())) continue;
                due++;
                Integer n = jdbc.queryForObject("select count(*) from tracer_surveys where graduation_id = ? and follow_up = ?", Integer.class, g.get("id"), f[0]);
                if (n != null && n > 0) done++;
                else if (late.size() < 3) late.add(g.get("name") + " at " + f[2]);
            }
        }
        if (due > 0) {
            Measured t = share(done, due, "tracer follow-up(s) done");
            m.put("TRACER", new Measured(t.state(), t.detail() + (late.isEmpty() ? "" : "; not yet: " + String.join(", ", late))));
        } else {
            int tracer = count("select count(*) from tracer_surveys where created_at > now() - interval '12 months'");
            m.put("TRACER", tracer > 0 ? new Measured("MET", tracer + " tracer survey(s) in the last 12 months")
                    : new Measured("NA", "No graduation six months old or more"));
        }
        // the Award Verification Number of each graduate of the last three years
        int graduates = count("""
                select count(*) from graduands d join graduations g on g.id = d.graduation_id
                where g.status = 'APPROVED' and coalesce(g.ceremony_date, g.approved_at::date) > current_date - interval '3 years'""");
        int avn = count("""
                select count(*) from graduands d join graduations g on g.id = d.graduation_id
                where g.status = 'APPROVED' and coalesce(g.ceremony_date, g.approved_at::date) > current_date - interval '3 years'
                  and coalesce(d.nactvet_avn, '') <> ''""");
        m.put("AVN", graduates == 0 ? new Measured("NA", "No approved graduation in the last three years")
                : share(avn, graduates, "graduate(s) of the last three years with an Award Verification Number"));
        m.put("VERIFIED", share(count("select count(*) from students where status = 'ACTIVE' and coalesce(nactvet_verification_no, '') <> ''"),
                count("select count(*) from students where status = 'ACTIVE'"), "active student(s) with a NACTVET verification number"));
        int tickets = count("select count(*) from helpdesk_tickets where created_at > now() - interval '12 months'");
        int answered = count("select count(*) from helpdesk_tickets where created_at > now() - interval '12 months' and status in ('RESOLVED', 'CLOSED')");
        Measured hd = tickets == 0 ? new Measured("MET", "Help desk available in CIMS; no requests in the last 12 months")
                : share(answered, tickets, "help desk request(s) resolved in the last 12 months");
        boolean gender = count("select count(*) from helpdesk_categories where active and gender_related") > 0;
        m.put("HELPDESK", gender ? new Measured(hd.state(), hd.detail() + "; a gender desk category is open")
                : new Measured("MET".equals(hd.state()) ? "PARTLY" : hd.state(), hd.detail() + "; no help desk category is marked as the gender desk"));
        int windows = count("select count(*) from hostel_windows");
        m.put("UNDER20", windows == 0 ? new Measured("NA", "No hostel windows")
                : count("select count(*) from hostel_windows where under20_first") > 0 ? new Measured("MET", "Hostel allocation gives students under 20 priority")
                : new Measured("NOT_MET", "No hostel window gives students under 20 priority"));
        var at = standards.attachment();
        var orgs = at.organisations().stream().filter(StandardsService.Organisation::active).toList();
        m.put("MOU", share((int) orgs.stream().filter(o -> "OK".equals(o.mou().state())).count(), orgs.size(), "placement organisation(s) with a valid MoU"));
        m.put("PLACES", at.period() == null ? new Measured("NA", "No attachment period yet")
                : at.guaranteedPlaces() >= at.studentsInPeriod() ? new Measured("MET", at.guaranteedPlaces() + " guaranteed place(s) for " + at.studentsInPeriod() + " student(s)")
                : new Measured("NOT_MET", at.guaranteedPlaces() + " guaranteed place(s) for " + at.studentsInPeriod() + " student(s)"));
        m.put("INSURANCE", at.period() == null ? new Measured("NA", "No attachment period yet")
                : share(at.insured(), at.placements().size(), "placement(s) insured"));
        m.putAll(evidence.measure());
        return m;
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
