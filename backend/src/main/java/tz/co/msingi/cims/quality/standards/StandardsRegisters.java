package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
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
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The registers behind NACTVET's Std 1 and the quality assurance committee (b134): the Governing Board, the committees and their
 * members, meetings, approved documents, the internal QA work plan, internal audits with their corrective and preventive actions,
 * and employers' feedback. Each register is a whitelisted table with typed fields; rows come back as maps keyed by field, with
 * {@code problems} for what is out of line with the standards.
 */
@Service
@RequiredArgsConstructor
public class StandardsRegisters {

    enum Type { TEXT, DATE, INT, BOOL, ENUM, ID, AMOUNT }

    record Field(String key, String column, Type type, boolean required, int max, Set<String> values) {
        static Field text(String key, String column, int max, boolean required) {
            return new Field(key, column, Type.TEXT, required, max, Set.of());
        }

        static Field date(String key, String column, boolean required) {
            return new Field(key, column, Type.DATE, required, 0, Set.of());
        }

        static Field num(String key, String column, int max, boolean required) {
            return new Field(key, column, Type.INT, required, max, Set.of());
        }

        static Field bool(String key, String column) {
            return new Field(key, column, Type.BOOL, false, 0, Set.of());
        }

        static Field oneOf(String key, String column, boolean required, String... values) {
            return new Field(key, column, Type.ENUM, required, 0, new LinkedHashSet<>(List.of(values)));
        }

        static Field amount(String key, String column, boolean required) {
            return new Field(key, column, Type.AMOUNT, required, 0, Set.of());
        }

        static Field id(String key, String column, boolean required) {
            return new Field(key, column, Type.ID, required, 0, Set.of());
        }
    }

    /** {@code parent}: the field that ties rows to a parent row (committee members to a committee); {@code label}: for the audit trail. */
    record Register(String name, String table, Set<String> roles, List<Field> fields, String parent, String order, boolean file, String label,
                    String extraColumns) {
    }

    static final Set<String> QA = Set.of("INSTITUTION_ADMIN", "QUALITY_ASSURANCE_OFFICER");
    static final Set<String> FEEDBACK = Set.of("INSTITUTION_ADMIN", "QUALITY_ASSURANCE_OFFICER", "IPT_COORDINATOR");
    // b139
    static final Set<String> HR = Set.of("INSTITUTION_ADMIN", "HR_OFFICER");
    static final Set<String> ACADEMIC = Set.of("INSTITUTION_ADMIN", "QUALITY_ASSURANCE_OFFICER", "DEPUTY_PRINCIPAL_ACADEMIC");
    static final Set<String> FINANCE = Set.of("INSTITUTION_ADMIN", "BURSAR", "ACCOUNTANT");

    /** Registers only some may read (appraisals are personal); the others are read by everyone who sees the Standards page. */
    static final Map<String, Set<String>> READERS = Map.of("staff-appraisals", Set.of("INSTITUTION_ADMIN", "HR_OFFICER", "AUDITOR"));

    static final Map<String, Register> REGISTERS = new LinkedHashMap<>();

    static {
        add(new Register("board-members", "board_members", QA, List.of(
                Field.text("fullName", "full_name", 150, true),
                Field.oneOf("role", "role", true, "CHAIR", "MEMBER", "SECRETARY"),
                Field.oneOf("representing", "representing", false, "OWNER", "GOVERNMENT", "PARENTS", "OCCUPATIONS", "INDUSTRY", "STAFF", "STUDENTS", "OTHER"),
                Field.oneOf("expertise", "expertise", false, "PROGRAMMES", "MANAGEMENT", "FINANCE", "LEGAL", "OTHER"),
                Field.text("phone", "phone", 20, false),
                Field.text("email", "email", 150, false),
                Field.date("appointedOn", "appointed_on", true),
                Field.num("termNo", "term_no", 9, true),
                Field.date("termEndsOn", "term_ends_on", false),
                Field.bool("active", "active"),
                Field.text("note", "note", 500, false)), null, "active desc, case role when 'CHAIR' then 0 when 'SECRETARY' then 2 else 1 end, full_name",
                false, "Board member", null));
        add(new Register("committees", "governance_committees", QA, List.of(
                Field.oneOf("kind", "kind", true, "ACADEMIC", "QUALITY_ASSURANCE", "FINANCE_PLANNING", "AUDIT", "HUMAN_RESOURCES", "STUDENT_WELFARE",
                        "INDUSTRIAL_ATTACHMENT", "OTHER"),
                Field.text("name", "name", 150, false),
                Field.text("purpose", "purpose", 500, false),
                Field.date("establishedOn", "established_on", false),
                Field.bool("active", "active")), null, "active desc, kind, name", true, "Committee",
                "(select count(*) from committee_members m where m.committee_id = t.id and m.active) as members,"
                        + " (select max(held_on) from governance_meetings g where g.committee_id = t.id) as last_meeting"));
        add(new Register("committee-members", "committee_members", QA, List.of(
                Field.id("committeeId", "committee_id", true),
                Field.text("fullName", "full_name", 150, true),
                Field.oneOf("role", "role", true, "CHAIR", "MEMBER", "SECRETARY"),
                Field.bool("principal", "principal"),
                Field.text("position", "position", 150, false),
                Field.date("fromOn", "from_on", false),
                Field.date("toOn", "to_on", false),
                Field.bool("active", "active")), "committeeId", "active desc, case role when 'CHAIR' then 0 when 'SECRETARY' then 2 else 1 end, full_name",
                false, "Committee member", null));
        add(new Register("meetings", "governance_meetings", QA, List.of(
                Field.id("committeeId", "committee_id", false),
                Field.date("heldOn", "held_on", true),
                Field.oneOf("kind", "kind", true, "ORDINARY", "EXTRAORDINARY"),
                Field.text("agenda", "agenda", 1000, false),
                Field.text("resolutions", "resolutions", 2000, false),
                Field.text("minuteRef", "minute_ref", 60, false)), "committeeId", "held_on desc", true, "Meeting", null));
        add(new Register("documents", "governance_documents", QA, List.of(
                Field.oneOf("kind", "kind", true, "STRATEGIC_PLAN", "ORGANOGRAM", "ME_FRAMEWORK", "QA_POLICY", "HR_POLICY", "SCHEME_OF_SERVICE", "BUDGET",
                        "AUDITED_ACCOUNTS", "OTHER"),
                Field.text("title", "title", 200, true),
                Field.date("approvedOn", "approved_on", true),
                Field.text("approvedBy", "approved_by", 150, false),
                Field.date("reviewDueOn", "review_due_on", false)), null, "kind, approved_on desc", true, "Governance document", null));
        add(new Register("work-plan", "qa_work_plan_items", QA, List.of(
                Field.num("planYear", "plan_year", 2100, true),
                Field.text("activity", "activity", 300, true),
                Field.text("responsible", "responsible", 150, false),
                Field.date("dueOn", "due_on", false),
                Field.oneOf("status", "status", true, "PLANNED", "DONE", "DROPPED"),
                Field.date("doneOn", "done_on", false),
                Field.text("note", "note", 500, false)), "planYear", "plan_year desc, due_on nulls last, id", false, "QA work plan item", null));
        add(new Register("audits", "qa_audits", QA, List.of(
                Field.date("auditedOn", "audited_on", true),
                Field.text("scope", "scope", 300, true),
                Field.text("leadAuditor", "lead_auditor", 150, false),
                Field.text("findings", "findings", 3000, false),
                Field.oneOf("status", "status", true, "OPEN", "CLOSED")), null, "audited_on desc", true, "Internal audit",
                "(select count(*) from qa_audit_actions a where a.audit_id = t.id and a.status = 'OPEN') as open_actions,"
                        + " (select count(*) from qa_audit_actions a where a.audit_id = t.id) as actions"));
        add(new Register("audit-actions", "qa_audit_actions", QA, List.of(
                Field.id("auditId", "audit_id", true),
                Field.text("finding", "finding", 500, true),
                Field.oneOf("kind", "kind", true, "CORRECTIVE", "PREVENTIVE"),
                Field.text("action", "action", 500, true),
                Field.text("responsible", "responsible", 150, false),
                Field.date("dueOn", "due_on", false),
                Field.oneOf("status", "status", true, "OPEN", "DONE"),
                Field.date("doneOn", "done_on", false)), "auditId", "status desc, due_on nulls last, id", false, "Audit action", null));
        add(new Register("employer-feedback", "employer_feedback", FEEDBACK, List.of(
                Field.id("organisationId", "organisation_id", false),
                Field.text("employerName", "employer_name", 200, false),
                Field.id("programmeId", "programme_id", false),
                Field.date("receivedOn", "received_on", true),
                Field.oneOf("channel", "channel", true, "MEETING", "SURVEY", "LETTER", "IPT_VISIT", "OTHER"),
                Field.num("rating", "rating", 5, false),
                Field.text("comments", "comments", 3000, false),
                Field.text("actionTaken", "action_taken", 1000, false)), null, "received_on desc", true, "Employer feedback",
                "(select name from placement_organisations o where o.id = t.organisation_id) as organisation,"
                        + " (select coalesce(nullif(p.nactvet_code, ''), p.code) || ' ' || p.name from programmes p where p.id = t.programme_id) as programme"));
        // ------------------------------------------------------------------ b139
        add(new Register("staff-appraisals", "staff_appraisals", HR, List.of(
                Field.id("staffMemberId", "staff_member_id", true),
                Field.num("appraisalYear", "appraisal_year", 2100, true),
                Field.oneOf("status", "status", true, "PLANNED", "IN_PROGRESS", "DONE"),
                Field.text("appraiser", "appraiser", 150, false),
                Field.date("appraisedOn", "appraised_on", false),
                Field.oneOf("rating", "rating", false, "OUTSTANDING", "VERY_GOOD", "GOOD", "FAIR", "POOR"),
                Field.text("objectives", "objectives", 3000, false),
                Field.text("achievements", "achievements", 3000, false),
                Field.text("trainingNeeds", "training_needs", 1000, false)), "appraisalYear", "staff_name", true, "Staff appraisal",
                "(select trim(coalesce(m.title || ' ', '') || m.full_name) from staff_members m where m.id = t.staff_member_id) as staff_name,"
                        + " (select m.staff_no from staff_members m where m.id = t.staff_member_id) as staff_no,"
                        + " (select d.name from staff_members m join departments d on d.id = m.department_id where m.id = t.staff_member_id) as department"));
        add(new Register("research-projects", "research_projects", ACADEMIC, List.of(
                Field.text("title", "title", 300, true),
                Field.oneOf("kind", "kind", true, "APPLIED_RESEARCH", "INNOVATION", "CONSULTANCY", "COMMUNITY_SERVICE"),
                Field.text("lead", "lead", 150, false),
                Field.text("partners", "partners", 500, false),
                Field.date("startedOn", "started_on", true),
                Field.date("endsOn", "ends_on", false),
                Field.oneOf("status", "status", true, "ONGOING", "PLANNED", "COMPLETED", "DROPPED"),
                Field.text("fundingSource", "funding_source", 200, false),
                Field.amount("budget", "budget", false),
                Field.text("outputs", "outputs", 3000, false)), null, "case status when 'ONGOING' then 0 when 'PLANNED' then 1 when 'COMPLETED' then 2 else 3 end, started_on desc",
                true, "Research or innovation project", null));
        add(new Register("industry-links", "industry_links", ACADEMIC, List.of(
                Field.text("partner", "partner", 200, true),
                Field.oneOf("sector", "sector", true, "INDUSTRY", "COMMUNITY", "GOVERNMENT", "ACADEMIA", "NGO", "OTHER"),
                Field.oneOf("kind", "kind", true, "MOU", "COLLABORATION", "ADVISORY", "SPONSORSHIP", "EXCHANGE", "OTHER"),
                Field.text("purpose", "purpose", 1000, false),
                Field.date("signedOn", "signed_on", true),
                Field.date("endsOn", "ends_on", false),
                Field.text("contact", "contact", 200, false),
                Field.bool("active", "active")), null, "active desc, signed_on desc", true, "Industry or community link", null));
        add(new Register("other-income", "other_income", FINANCE, List.of(
                Field.date("receivedOn", "received_on", true),
                Field.oneOf("source", "source", true, "CONSULTANCY", "PRODUCTION_UNIT", "SHORT_COURSES", "GRANT", "DONATION", "RENTAL", "GOVERNMENT", "OTHER"),
                Field.text("description", "description", 300, true),
                Field.amount("amount", "amount", true),
                Field.text("reference", "reference", 60, false)), null, "received_on desc, id desc", true, "Other income", null));
        add(new Register("qa-fee-payments", "qa_fee_payments", FINANCE, List.of(
                Field.id("academicYearId", "academic_year_id", true),
                Field.date("paidOn", "paid_on", true),
                Field.amount("amount", "amount", true),
                Field.num("trainees", "trainees", 32000, false),
                Field.text("reference", "reference", 60, false)), null, "paid_on desc, id desc", true, "QA fee payment",
                "(select y.code from academic_years y where y.id = t.academic_year_id) as academic_year"));
        add(new Register("facility-details", "facility_details", ACADEMIC, List.of(
                Field.id("venueId", "venue_id", true),
                Field.amount("areaSqm", "area_sqm", false),
                Field.oneOf("equipped", "equipped", true, "FULLY", "PARTLY", "NOT"),
                Field.text("equipment", "equipment", 2000, false),
                Field.oneOf("condition", "condition", true, "GOOD", "FAIR", "POOR"),
                Field.bool("accessible", "accessible"),
                Field.date("inspectedOn", "inspected_on", false)), null, "venue", false, "Teaching facility",
                "(select v.code || ' ' || v.name from teaching_venues v where v.id = t.venue_id) as venue,"
                        + " (select v.kind from teaching_venues v where v.id = t.venue_id) as venue_kind,"
                        + " (select v.capacity from teaching_venues v where v.id = t.venue_id) as capacity"));
        add(new Register("facility-checks", "facility_checks", ACADEMIC, List.of(
                Field.oneOf("kind", "kind", true, "FIRE_SAFETY", "FIRST_AID", "ACCESSIBILITY", "ICT_INTERNET", "ELECTRICAL", "SANITATION", "OTHER"),
                Field.date("checkedOn", "checked_on", true),
                Field.text("checkedBy", "checked_by", 150, false),
                Field.oneOf("outcome", "outcome", true, "PASSED", "ISSUES", "FAILED"),
                Field.text("findings", "findings", 2000, false),
                Field.date("nextDueOn", "next_due_on", false)), null, "checked_on desc, id desc", true, "Facility check", null));
        add(new Register("trainee-documents", "trainee_documents", ACADEMIC, List.of(
                Field.oneOf("kind", "kind", true, "PROSPECTUS", "HANDBOOK", "BYLAWS", "EXAM_REGULATIONS", "FEES_GUIDE", "POLICY", "OTHER"),
                Field.text("title", "title", 200, true),
                Field.date("issuedOn", "issued_on", false),
                Field.bool("published", "published")), null, "published desc, kind, title", true, "Document for trainees", null));
    }

    private static void add(Register r) {
        REGISTERS.put(r.name(), r);
    }

    private final JdbcTemplate jdbc;
    private final StandardsService standards;
    private final AuditService audit;

    // ------------------------------------------------------------------ reading

    static Register register(String name) {
        Register r = REGISTERS.get(name);
        if (r == null) throw new NotFoundException("Register", name);
        return r;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String name, String parent) {
        Register r = register(name);
        requireReader(r);
        StringBuilder sql = new StringBuilder(select(r));
        List<Object> args = new ArrayList<>();
        if ("meetings".equals(name) && "BOARD".equalsIgnoreCase(parent)) {
            sql.append(" where t.committee_id is null");
        } else if (r.parent() != null && parent != null && !parent.isBlank()) {
            Field p = field(r, r.parent());
            sql.append(" where t.").append(p.column()).append(" = ?");
            args.add(parse(p, parent));
        }
        sql.append(" order by ").append(r.order());
        LocalDate today = LocalDate.now();
        var st = standards.settings();
        var th = standards.thresholds();
        return jdbc.queryForList(sql.toString(), args.toArray()).stream().map(row -> view(r, row, today, st, th)).toList();
    }

    private static String select(Register r) {
        String cols = r.fields().stream().map(f -> "t." + f.column()).collect(Collectors.joining(", "));
        return "select t.id, " + cols + (r.file() ? ", t.file_name" : "") + (r.extraColumns() == null ? "" : ", " + r.extraColumns())
                + ", t.created_by_name, t.updated_at from " + r.table() + " t";
    }

    private Map<String, Object> view(Register r, Map<String, Object> row, LocalDate today, StandardsService.Settings st, StandardsService.Thresholds th) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", row.get("id"));
        for (Field f : r.fields()) {
            Object o = row.get(f.column());
            v.put(f.key(), o instanceof java.sql.Date d ? d.toLocalDate() : o);
        }
        if (r.file()) v.put("fileName", row.get("file_name"));
        if (r.extraColumns() != null) {
            for (String c : List.of("members", "last_meeting", "open_actions", "actions", "organisation", "programme", "staff_name", "staff_no", "department",
                    "academic_year", "venue", "venue_kind", "capacity")) {
                if (row.containsKey(c)) {
                    Object o = row.get(c);
                    v.put(camel(c), o instanceof java.sql.Date d ? d.toLocalDate() : o);
                }
            }
        }
        v.put("updatedAt", row.get("updated_at"));
        v.put("problems", problems(r.name(), v, today, th));
        return v;
    }

    /** What is out of line with the standards, in words. */
    static List<String> problems(String register, Map<String, Object> v, LocalDate today, StandardsService.Thresholds th) {
        List<String> p = new ArrayList<>();
        boolean active = !Boolean.FALSE.equals(v.get("active"));
        switch (register) {
            case "board-members" -> {
                LocalDate ends = (LocalDate) v.get("termEndsOn");
                if (active && ends != null && ends.isBefore(today)) p.add("Term ended on " + ends);
                Object term = v.get("termNo");
                if (active && term != null && ((Number) term).intValue() > th.boardMaxTerms()) {
                    p.add("Term " + term + ": the standards allow " + th.boardMaxTerms());
                }
            }
            case "committees" -> {
                if (active && v.get("members") != null && ((Number) v.get("members")).intValue() == 0) p.add("No members recorded");
                if (active && v.get("fileName") == null) p.add("No terms of reference attached");
            }
            case "documents" -> {
                LocalDate review = (LocalDate) v.get("reviewDueOn");
                if (review != null && review.isBefore(today)) p.add("Review was due on " + review);
                if (v.get("fileName") == null) p.add("No copy attached");
            }
            case "work-plan", "audit-actions" -> {
                LocalDate due = (LocalDate) v.get("dueOn");
                boolean open = "PLANNED".equals(v.get("status")) || "OPEN".equals(v.get("status"));
                if (open && due != null && due.isBefore(today)) p.add("Overdue since " + due);
            }
            case "audits" -> {
                if ("OPEN".equals(v.get("status")) && v.get("actions") != null && ((Number) v.get("actions")).intValue() == 0) {
                    p.add("No corrective or preventive action recorded");
                }
            }
            // b139
            case "staff-appraisals" -> {
                Object y = v.get("appraisalYear");
                if (!"DONE".equals(v.get("status")) && y != null && ((Number) y).intValue() < today.getYear()) p.add("Not finished");
                if ("DONE".equals(v.get("status")) && v.get("rating") == null) p.add("No overall rating");
            }
            case "research-projects" -> {
                LocalDate ends = (LocalDate) v.get("endsOn");
                if ("ONGOING".equals(v.get("status")) && ends != null && ends.isBefore(today)) p.add("Past its end date (" + ends + "): mark it completed or extend it");
                if ("COMPLETED".equals(v.get("status")) && v.get("outputs") == null) p.add("No outputs recorded");
            }
            case "industry-links" -> {
                LocalDate ends = (LocalDate) v.get("endsOn");
                if (active && ends != null && ends.isBefore(today)) p.add("Ended on " + ends);
                if (active && "MOU".equals(v.get("kind")) && v.get("fileName") == null) p.add("No copy of the MoU attached");
            }
            case "other-income", "qa-fee-payments" -> {
                if (v.get("fileName") == null) p.add("No receipt or record attached");
            }
            case "facility-details" -> {
                if ("PARTLY".equals(v.get("equipped"))) p.add("Partly equipped");
                if ("NOT".equals(v.get("equipped"))) p.add("Not equipped");
                if ("POOR".equals(v.get("condition"))) p.add("In poor condition");
                Object area = v.get("areaSqm"), cap = v.get("capacity");
                if (area == null) p.add("No floor area recorded");
                else if (th.minAreaPerTrainee() != null && cap != null && ((Number) cap).intValue() > 0) {
                    double each = ((Number) area).doubleValue() / ((Number) cap).intValue();
                    if (each < th.minAreaPerTrainee().doubleValue()) {
                        p.add(String.format(Locale.ENGLISH, "%.2f m² a trainee for %s seats: the minimum is %s m²", each, cap, th.minAreaPerTrainee().stripTrailingZeros().toPlainString()));
                    }
                }
            }
            case "facility-checks" -> {
                LocalDate due = (LocalDate) v.get("nextDueOn");
                if (due != null && due.isBefore(today)) p.add("Next check was due on " + due);
                if (!"PASSED".equals(v.get("outcome"))) p.add("Issues to fix");
            }
            case "trainee-documents" -> {
                if (Boolean.TRUE.equals(v.get("published")) && v.get("fileName") == null) p.add("Published without a file: attach it");
                if (!Boolean.TRUE.equals(v.get("published"))) p.add("Not published");
            }
            default -> {
            }
        }
        return p;
    }

    // ------------------------------------------------------------------ writing

    @Transactional
    public List<Map<String, Object>> create(String name, Map<String, Object> body) {
        Register r = register(name);
        requireRole(r);
        Map<String, Object> values = values(r, body, true);
        List<String> cols = new ArrayList<>(values.keySet());
        String sql = "insert into " + r.table() + " (tenant_id, " + String.join(", ", cols) + ", created_by_name) values (?"
                + ", ?".repeat(cols.size()) + ", ?) returning id";
        List<Object> args = new ArrayList<>();
        args.add(TenantContext.require().id());
        args.addAll(values.values());
        args.add(CurrentUser.name());
        Long id = insert(r, sql, args);
        audit.record("STANDARDS_REGISTER_ADDED", r.label(), id, Map.of("register", name));
        return list(name, parentOf(r, values));
    }

    @Transactional
    public List<Map<String, Object>> update(String name, Long id, Map<String, Object> body) {
        Register r = register(name);
        requireRole(r);
        row(r, id);
        Map<String, Object> values = values(r, body, false);
        if (r.parent() != null) values.remove(field(r, r.parent()).column());   // a row stays with its parent
        if (values.isEmpty()) return list(name, parentValue(r, id));
        String sql = "update " + r.table() + " set " + values.keySet().stream().map(c -> c + " = ?").collect(Collectors.joining(", "))
                + ", updated_at = now() where id = ?";
        List<Object> args = new ArrayList<>(values.values());
        args.add(id);
        try {
            jdbc.update(sql, args.toArray());
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw conflict(r);
        }
        audit.record("STANDARDS_REGISTER_CHANGED", r.label(), id, Map.of("register", name));
        return list(name, parentValue(r, id));
    }

    @Transactional
    public List<Map<String, Object>> delete(String name, Long id) {
        Register r = register(name);
        requireRole(r);
        row(r, id);
        String parent = parentValue(r, id);
        jdbc.update("delete from " + r.table() + " where id = ?", id);
        audit.record("STANDARDS_REGISTER_REMOVED", r.label(), id, Map.of("register", name));
        return list(name, parent);
    }

    @Transactional
    public List<Map<String, Object>> attach(String name, Long id, MultipartFile file) {
        Register r = register(name);
        requireRole(r);
        if (!r.file()) throw new BusinessRuleException("NO_FILES", "This register takes no files");
        row(r, id);
        if (file == null || file.isEmpty()) throw new BusinessRuleException("FILE_MISSING", "Choose the file");
        if (file.getSize() > 10 * 1024 * 1024) throw new BusinessRuleException("FILE_TOO_LARGE", "A file is at most 10 MB");
        try {
            jdbc.update("update " + r.table() + " set file_name = ?, content_type = ?, data = ?, updated_at = now() where id = ?",
                    cut(file.getOriginalFilename(), 200), file.getContentType(), file.getBytes(), id);
        } catch (IOException e) {
            throw new BusinessRuleException("FILE_UNREADABLE", "The file could not be read");
        }
        audit.record("STANDARDS_REGISTER_FILE", r.label(), id, Map.of("register", name, "file", String.valueOf(file.getOriginalFilename())));
        return list(name, parentValue(r, id));
    }

    @Transactional(readOnly = true)
    public StandardsService.ReportFile file(String name, Long id) {
        Register r = register(name);
        requireReader(r);
        if (!r.file()) throw new NotFoundException("File", id);
        return jdbc.query("select file_name, content_type, data from " + r.table() + " where id = ? and data is not null",
                        (rs, i) -> new StandardsService.ReportFile(rs.getString(1), rs.getString(2), rs.getBytes(3)), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("File", id));
    }

    private Long insert(Register r, String sql, List<Object> args) {
        try {
            return jdbc.queryForObject(sql, Long.class, args.toArray());
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw conflict(r);
        }
    }

    private static BusinessRuleException conflict(Register r) {
        if (r != null && "staff-appraisals".equals(r.name())) {
            return new BusinessRuleException("REGISTER_CONFLICT", "That member of staff already has an appraisal for the year");
        }
        if (r != null && "facility-details".equals(r.name())) {
            return new BusinessRuleException("REGISTER_CONFLICT", "That venue already has its details recorded: change them instead");
        }
        return new BusinessRuleException("REGISTER_CONFLICT", r != null && "committees".equals(r.name()) || r == null
                ? "That would clash with a record already there (each required committee is recorded once; dates must follow each other)"
                : "That would clash with a record already there");
    }

    private void row(Register r, Long id) {
        Integer n = jdbc.queryForObject("select count(*) from " + r.table() + " where id = ?", Integer.class, id);
        if (n == null || n == 0) throw new NotFoundException(r.label(), id);
    }

    private String parentValue(Register r, Long id) {
        if (r.parent() == null) return null;
        Object o = jdbc.queryForObject("select " + field(r, r.parent()).column() + " from " + r.table() + " where id = ?", Object.class, id);
        return o == null ? ("meetings".equals(r.name()) ? "BOARD" : null) : o.toString();
    }

    private static String parentOf(Register r, Map<String, Object> values) {
        if (r.parent() == null) return null;
        Object o = values.get(field(r, r.parent()).column());
        return o == null ? ("meetings".equals(r.name()) ? "BOARD" : null) : o.toString();
    }

    /** Checks and converts what was sent: column → value. On a change, only the fields sent are touched. */
    Map<String, Object> values(Register r, Map<String, Object> body, boolean create) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> b = body == null ? Map.of() : body;
        for (Field f : r.fields()) {
            if (!create && !b.containsKey(f.key())) continue;
            Object raw = b.get(f.key());
            Object v = raw == null || raw instanceof String s && s.isBlank() ? null : parse(f, raw.toString().trim());
            if (v == null && f.type() == Type.BOOL) v = create && "active".equals(f.key());
            if (v == null && create && f.type() == Type.ENUM && f.required()) v = f.values().iterator().next();
            if (v == null && create && f.type() == Type.INT && "termNo".equals(f.key())) v = 1;
            if (v == null && f.required() && f.type() != Type.BOOL) throw new BusinessRuleException("FIELD_MISSING", "Give the " + words(f.key()));
            out.put(f.column(), v);
        }
        derive(r, out, create);
        return out;
    }

    /** Defaults that follow from other fields: a board member's term ends three years after appointment; a committee's name its kind. */
    private void derive(Register r, Map<String, Object> out, boolean create) {
        switch (r.name()) {
            case "board-members" -> {
                if (out.containsKey("appointed_on") && out.get("term_ends_on") == null && out.get("appointed_on") != null) {
                    out.put("term_ends_on", ((LocalDate) out.get("appointed_on")).plusYears(standards.thresholds().boardTermYears()).minusDays(1));
                }
            }
            case "committees" -> {
                if (create && out.get("name") == null) out.put("name", COMMITTEE_NAMES.getOrDefault((String) out.get("kind"), "Committee"));
            }
            case "employer-feedback" -> {
                if (out.containsKey("employer_name") && out.get("employer_name") == null) {
                    Object org = out.get("organisation_id");
                    String n = org == null ? null : jdbc.queryForList("select name from placement_organisations where id = ?", String.class, org)
                            .stream().findFirst().orElse(null);
                    if (n == null) throw new BusinessRuleException("FIELD_MISSING", "Give the employer, or pick the placement organisation");
                    out.put("employer_name", n);
                }
            }
            case "committee-members", "audit-actions", "meetings" -> {
                String parentTable = "committee-members".equals(r.name()) || "meetings".equals(r.name()) ? "governance_committees" : "qa_audits";
                String col = "audit-actions".equals(r.name()) ? "audit_id" : "committee_id";
                Object parent = out.get(col);
                if (create && parent != null) {
                    Integer n = jdbc.queryForObject("select count(*) from " + parentTable + " where id = ?", Integer.class, parent);
                    if (n == null || n == 0) throw new NotFoundException("audit-actions".equals(r.name()) ? "Internal audit" : "Committee", (Long) parent);
                }
            }
            case "work-plan" -> {
                if ("DONE".equals(out.get("status")) && out.containsKey("done_on") && out.get("done_on") == null) out.put("done_on", LocalDate.now());
            }
            case "staff-appraisals" -> {
                if ("DONE".equals(out.get("status")) && out.containsKey("appraised_on") && out.get("appraised_on") == null) out.put("appraised_on", LocalDate.now());
                if (create && out.get("staff_member_id") != null && count("select count(*) from staff_members where id = ?", out.get("staff_member_id")) == 0) {
                    throw new NotFoundException("Member of staff", (Long) out.get("staff_member_id"));
                }
            }
            case "qa-fee-payments" -> {
                if (create && count("select count(*) from academic_years where id = ?", out.get("academic_year_id")) == 0) {
                    throw new NotFoundException("Academic year", (Long) out.get("academic_year_id"));
                }
            }
            case "facility-details" -> {
                if (create && count("select count(*) from teaching_venues where id = ?", out.get("venue_id")) == 0) {
                    throw new NotFoundException("Teaching venue", (Long) out.get("venue_id"));
                }
            }
            case "research-projects", "industry-links" -> {
                LocalDate from = (LocalDate) out.get("research-projects".equals(r.name()) ? "started_on" : "signed_on");
                LocalDate to = (LocalDate) out.get("ends_on");
                if (from != null && to != null && to.isBefore(from)) throw new BusinessRuleException("FIELD_INVALID", "The end date is after the start");
            }
            default -> {
            }
        }
        if ("audit-actions".equals(r.name()) && "DONE".equals(out.get("status")) && out.containsKey("done_on") && out.get("done_on") == null) {
            out.put("done_on", LocalDate.now());
        }
    }

    private int count(String sql, Object arg) {
        Integer n = jdbc.queryForObject(sql, Integer.class, arg);
        return n == null ? 0 : n;
    }

    static final Map<String, String> COMMITTEE_NAMES = Map.of(
            "ACADEMIC", "Academic Committee",
            "QUALITY_ASSURANCE", "Quality Assurance Committee",
            "FINANCE_PLANNING", "Finance and Planning Committee",
            "AUDIT", "Audit Committee",
            "HUMAN_RESOURCES", "Human Resource Management Committee",
            "STUDENT_WELFARE", "Students' Welfare Committee",
            "INDUSTRIAL_ATTACHMENT", "Industrial Attachment Committee",
            "OTHER", "Committee");

    static Object parse(Field f, String s) {
        try {
            return switch (f.type()) {
                case TEXT -> {
                    if (s.length() > f.max()) throw new BusinessRuleException("FIELD_TOO_LONG", "The " + words(f.key()) + " is at most " + f.max() + " characters");
                    yield s;
                }
                case DATE -> LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
                case INT -> {
                    int n = Integer.parseInt(s);
                    if (n < 0 || n > f.max()) throw new BusinessRuleException("FIELD_INVALID", "The " + words(f.key()) + " is between 0 and " + f.max());
                    if ("rating".equals(f.key()) && n < 1) throw new BusinessRuleException("FIELD_INVALID", "The rating is from 1 to 5");
                    if (("planYear".equals(f.key()) || "appraisalYear".equals(f.key())) && n < 2000) throw new BusinessRuleException("FIELD_INVALID", "Give the year of the plan, e.g. 2026");
                    if ("termNo".equals(f.key()) && n < 1) throw new BusinessRuleException("FIELD_INVALID", "The term is 1 or more");
                    yield (short) n;
                }
                case BOOL -> Boolean.parseBoolean(s);
                case ENUM -> {
                    String u = s.toUpperCase(Locale.ROOT);
                    if (!f.values().contains(u)) throw new BusinessRuleException("FIELD_INVALID", "The " + words(f.key()) + " is one of " + String.join(", ", f.values()));
                    yield u;
                }
                case ID -> Long.parseLong(s);
                case AMOUNT -> {
                    java.math.BigDecimal a = new java.math.BigDecimal(s.replace(",", ""));
                    if (a.signum() < 0 || a.compareTo(new java.math.BigDecimal("999999999999")) > 0 || a.scale() > 2 && a.stripTrailingZeros().scale() > 2) {
                        throw new BusinessRuleException("FIELD_INVALID", "Check the " + words(f.key()));
                    }
                    if (a.signum() == 0 && f.required()) throw new BusinessRuleException("FIELD_INVALID", "The " + words(f.key()) + " is more than 0");
                    yield a;
                }
            };
        } catch (NumberFormatException | DateTimeParseException e) {
            throw new BusinessRuleException("FIELD_INVALID", "Check the " + words(f.key()));
        }
    }

    private static Field field(Register r, String key) {
        return r.fields().stream().filter(f -> f.key().equals(key)).findFirst().orElseThrow();
    }

    private static void requireRole(Register r) {
        if (Collections.disjoint(roles(), r.roles())) throw new AccessDeniedException("Not allowed to change this register");
    }

    private static void requireReader(Register r) {
        Set<String> readers = READERS.get(r.name());
        if (readers != null && Collections.disjoint(roles(), readers)) throw new AccessDeniedException("Not allowed to see this register");
    }

    private static Set<String> roles() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth == null ? Set.of() : auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .map(a -> a.startsWith("ROLE_") ? a.substring(5) : a).collect(Collectors.toSet());
    }

    static String words(String key) {
        return key.replaceAll("([A-Z])", " $1").toLowerCase(Locale.ROOT);
    }

    private static String camel(String column) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char c : column.toCharArray()) {
            if (c == '_') up = true;
            else {
                b.append(up ? Character.toUpperCase(c) : c);
                up = false;
            }
        }
        return b.toString();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(s.length() - max) : s;
    }
}
