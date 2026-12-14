package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.curriculum.Module;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.SemesterRepository;
import tz.co.msingi.cims.academic.curriculum.Semester;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ExamDtos.ComponentDto;
import tz.co.msingi.cims.exams.ExamDtos.OfferingSummary;
import tz.co.msingi.cims.exams.ExamDtos.OfferingView;
import tz.co.msingi.cims.exams.ExamDtos.PlanState;
import tz.co.msingi.cims.exams.ExamDtos.PlanSuggestion;
import tz.co.msingi.cims.exams.ExamDtos.Permissions;
import tz.co.msingi.cims.exams.ExamDtos.Person;
import tz.co.msingi.cims.exams.ExamDtos.ScoreCell;
import tz.co.msingi.cims.exams.ExamDtos.ScoreEntry;
import tz.co.msingi.cims.exams.ExamDtos.SetupResult;
import tz.co.msingi.cims.exams.ExamDtos.StaffOption;
import tz.co.msingi.cims.exams.ExamDtos.Stats;
import tz.co.msingi.cims.exams.ExamDtos.StudentRow;
import tz.co.msingi.cims.exams.ExamDtos.UploadError;
import tz.co.msingi.cims.exams.ExamDtos.UploadResult;
import tz.co.msingi.cims.exams.ExamRepositories.AssessmentScoreRepository;
import tz.co.msingi.cims.exams.ExamRepositories.ModuleOfferingRepository;
import tz.co.msingi.cims.exams.ExamRepositories.ModuleResultRepository;
import tz.co.msingi.cims.exams.ModuleResult.Remark;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.security.UserAccount;
import tz.co.msingi.cims.platform.security.UserAccountRepository;
import tz.co.msingi.cims.registry.Student;
import tz.co.msingi.cims.registry.semester.ModuleRegistration;
import tz.co.msingi.cims.registry.semester.SemesterRegistration;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Module offerings and their results up to department approval (FR-TCH-01, FR-EXM-01/02/03/05, BP-08 steps 1-5): set up from
 * approved semester registrations, lecturers allocated, assessment plan, marks on screen or by Excel, live grading, submission,
 * moderation by the Head of Department (with grade distribution and anomaly flags) and the Department Board.
 */
@Service
@RequiredArgsConstructor
public class OfferingService {

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    static final String TEMPLATE_SHEET = "_cims";
    private static final SemesterRegistration.Status APPROVED = SemesterRegistration.Status.APPROVED;

    private final ModuleOfferingRepository offerings;
    private final ApprovalStageService stages;
    private final AssessmentScoreRepository scores;
    private final ModuleResultRepository results;
    private final ExamRegistrationQueries registrations;
    private final SemesterRepository semesters;
    private final RegulationService regulations;
    private final UserAccountRepository users;
    private final ExamAccess access;
    private final AuditService audit;
    private final tz.co.msingi.cims.teaching.TeachingRepositories.ExamEligibilityRepository eligibility;
    private final tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.ModuleRepository modules;
    private final tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository programmes;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    /** b371: a group the college named on a plan, with its type and code stem, offered on other plans. */
    public record NamedGroup(AssessmentComponent.Category category, AssessmentComponent.Kind kind, String name, String stem, long uses) {
    }

    /** b371: the groups the college named on its plans (Seminar presentation, Quiz), most used first. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<NamedGroup> namedGroups() {
        return jdbc.query("""
                select category, kind, min(group_name) as name,
                       mode() within group (order by regexp_replace(trim(code), '\\s+([IVXivx]+|[0-9]+)$', '')) as stem, count(*) as uses
                from assessment_components where group_name is not null and kind is not null
                group by category, kind, lower(group_name) order by uses desc, name limit 40""",
                (rs, i) -> new NamedGroup(AssessmentComponent.Category.valueOf(rs.getString("category")), AssessmentComponent.Kind.valueOf(rs.getString("kind")),
                        rs.getString("name"), rs.getString("stem"), rs.getLong("uses")));
    }

    // ------------------------------------------------------------------ set-up and allocation

    /** A new or redrawn plan (b213): the curriculum's starting plan, waiting for the Head of Department's approval again. */
    void plan(ModuleOffering o, RegulationSet rs) {
        defaultPlan(o, rs);
        o.setPlanStatus(ModuleOffering.PlanStatus.DRAFT);
        o.setPlanDecidedByName(null);
        o.setPlanDecidedAt(null);
    }

    /**
     * The starting plan: one written CA item (WR I) at the CA weight and the semester examination at the SE weight, both the module's
     * own when NACTVET's curriculum gave them. A module whose examination has a written and a practical paper gets one paper for each.
     * The lecturer then sets the real plan (Load from curriculum gives NACTVET's CA items) for the Head of Department to approve.
     */
    static void defaultPlan(ModuleOffering o, RegulationSet rs) {
        for (ComponentDto d : starting(o.getModule(), Grading.rules(rs, o.getModule()), List.of())) {
            AssessmentComponent c = component(o, d.name(), d.category(), d.weight(), o.getComponents().size());
            c.setKind(d.kind());
            c.setCode(d.code());
            o.getComponents().add(c);
        }
    }

    /**
     * b213: the plan the curriculum suggests. CA: NACTVET's CA item codes for the module when it holds marks for them (WR I, WR II,
     * Assgm I ...), sharing the CA weight equally; otherwise one written test. SE: the written and the practical paper when the
     * curriculum splits the examination, else one theory paper. Weights are shares of the total mark.
     */
    static List<ComponentDto> starting(Module m, Grading.Rules rules, List<String> nactvetCaCodes) {
        List<ComponentDto> out = new ArrayList<>();
        if (rules.caWeight().signum() > 0) {
            List<String> codes = nactvetCaCodes.isEmpty() ? List.of("WR I") : nactvetCaCodes;
            List<BigDecimal> shares = split(rules.caWeight(), codes.size());
            for (int i = 0; i < codes.size(); i++) {
                AssessmentComponent.Kind k = kindOf(codes.get(i));
                out.add(new ComponentDto(null, label(k, AssessmentComponent.Category.CA) + " " + roman(numberOf(codes.get(i))), AssessmentComponent.Category.CA,
                        shares.get(i), HUNDRED, null, null, null, HALF_OF_HUNDRED, false, k, codes.get(i), null, null, null));
            }
        }
        if (m != null && rules.own() && m.examSplit()) {
            out.add(new ComponentDto(null, "Written examination", AssessmentComponent.Category.SE, m.getSeWrittenWeight(), HUNDRED, null, null, null,
                    HALF_OF_HUNDRED, false, AssessmentComponent.Kind.THEORY, "WR", null, null, null));
            out.add(new ComponentDto(null, "Practical examination", AssessmentComponent.Category.SE, m.getSePracticalWeight(), HUNDRED, null, null, null,
                    HALF_OF_HUNDRED, false, AssessmentComponent.Kind.PRACTICAL, "PR", null, null, null));
        } else if (rules.seWeight().signum() > 0) {
            out.add(new ComponentDto(null, "Semester examination", AssessmentComponent.Category.SE, rules.seWeight(), HUNDRED, null, null, null,
                    HALF_OF_HUNDRED, false, AssessmentComponent.Kind.THEORY, "WR", null, null, null));
        }
        return out;
    }

    private static final BigDecimal HALF_OF_HUNDRED = new BigDecimal("50");

    /** A total split into n shares of two decimals, the last taking what is left (40 in 3: 13.33, 13.33, 13.34). */
    static List<BigDecimal> split(BigDecimal total, int n) {
        List<BigDecimal> out = new ArrayList<>();
        BigDecimal each = total.divide(BigDecimal.valueOf(n), 2, java.math.RoundingMode.DOWN), used = BigDecimal.ZERO;
        for (int i = 0; i < n; i++) {
            BigDecimal v = i == n - 1 ? total.subtract(used) : each;
            out.add(v);
            used = used.add(v);
        }
        return out;
    }

    private static final java.util.regex.Pattern NUMERAL = java.util.regex.Pattern.compile("^(.*?)\\s*([IVX]+|\\d+)$");

    /** The type of a NACTVET item code: WR I is written, Assgm II an assignment, PR I practical ... (unknown stems count as written). */
    static AssessmentComponent.Kind kindOf(String code) {
        String c = code == null ? "" : code.trim();
        java.util.regex.Matcher mt = NUMERAL.matcher(c);
        String stem = (mt.matches() ? mt.group(1) : c).trim().toUpperCase(java.util.Locale.ROOT);
        for (AssessmentComponent.Kind k : AssessmentComponent.Kind.values()) {
            if (k.codeStem().toUpperCase(java.util.Locale.ROOT).equals(stem)) return k;
        }
        if (stem.startsWith("ASS")) return AssessmentComponent.Kind.ASSIGNMENT;
        return AssessmentComponent.Kind.THEORY;
    }

    /** "WRII" or "WR II" → 2; no numeral → 1. */
    static int numberOf(String code) {
        java.util.regex.Matcher mt = NUMERAL.matcher(code == null ? "" : code.trim());
        if (!mt.matches()) return 1;
        String r = mt.group(2);
        if (r.chars().allMatch(Character::isDigit)) return Integer.parseInt(r);
        int total = 0, prev = 0;
        for (int i = r.length() - 1; i >= 0; i--) {
            int v = switch (r.charAt(i)) { case 'I' -> 1; case 'V' -> 5; default -> 10; };
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI", "XII", "XIII", "XIV", "XV"};
        return n > 0 && n < r.length ? r[n] : String.valueOf(n);
    }

    /** "WRII" → "WR II", "AssgmI" → "Assgm I", as Form 2 prints them. */
    static String formatCode(String code) {
        String c = code == null ? "" : code.trim().replaceAll("\\s+", " ");
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("^([A-Za-z]*?[a-z]|[A-Z]+?)\\s?([IVX]+)$").matcher(c);
        return mt.matches() ? mt.group(1) + " " + mt.group(2) : c;
    }

    /** The same code however it is spaced or cased: "WRI" and "wr i" are one code. */
    static String codeKey(String code) {
        return code == null ? "" : code.replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
    }

    /** b371: a group name that is only the type's own name (Written, Written test, Practical paper (OSPE)): no group of its own. */
    static boolean ownGroupName(AssessmentComponent.Kind k, AssessmentComponent.Category cat, String name) {
        if (k == null) return false;
        String n = name.trim().toLowerCase(java.util.Locale.ROOT);
        boolean ca = cat == AssessmentComponent.Category.CA;
        String page = switch (k) {   // the names the plan page shows
            case THEORY -> ca ? "written" : "theory paper";
            case ASSIGNMENT -> "assignment";
            case PRACTICAL -> ca ? "practical (ospe)" : "practical paper (ospe)";
            case CLINICAL -> ca ? "clinical (osce)" : "clinical paper (osce)";
            case ORAL -> ca ? "oral" : "oral examination";
            case PROJECT -> ca ? "project" : "project / operational research";
            case FIELD_WORK -> "field work";
            case LOGBOOK -> "logbook";
        };
        return n.equals(page) || n.equals(label(k, cat).toLowerCase(java.util.Locale.ROOT));
    }

    static String label(AssessmentComponent.Kind k, AssessmentComponent.Category cat) {
        if (k == null) return cat == AssessmentComponent.Category.CA ? "Coursework" : "Semester examination";
        boolean ca = cat == AssessmentComponent.Category.CA;
        return switch (k) {
            case THEORY -> ca ? "Written test" : "Theory paper";
            case ASSIGNMENT -> "Assignment";
            case PRACTICAL -> ca ? "Practical test" : "Practical examination";
            case CLINICAL -> ca ? "Clinical test" : "Clinical examination";
            case ORAL -> ca ? "Oral test" : "Oral examination";
            case PROJECT -> "Project work";
            case FIELD_WORK -> "Field work";
            case LOGBOOK -> "Logbook";
        };
    }

    /** b213: the plan the module's curriculum and NACTVET's CA items suggest (Load from curriculum). */
    @Transactional(readOnly = true)
    public PlanSuggestion suggestion(Long id) {
        ModuleOffering o = require(id);
        requireRead(o);
        Module m = o.getModule();
        Grading.Rules rules = Grading.rules(o.getRegulationSet(), m);
        List<String> codes = jdbc.queryForList("""
                select distinct jsonb_object_keys(ca_components) from nactvet_student_marks
                where module_code = ? and ca_components is not null and jsonb_typeof(ca_components) = 'object'""", String.class, m.getCode())
                .stream().map(OfferingService::formatCode).filter(c -> !c.isBlank()).distinct()
                .sorted(Comparator.comparing((String c) -> kindOf(c).ordinal()).thenComparing(OfferingService::numberOf)).toList();
        List<String> notes = new ArrayList<>();
        notes.add((rules.own() ? "NACTVET curriculum of " + m.getCode() : o.getRegulationSet().getName()) + ": CA " + Grading.plain(rules.caWeight())
                + "%, SE " + Grading.plain(rules.seWeight()) + "%" + (rules.own() && m.examSplit() ? " (written paper " + Grading.plain(m.getSeWrittenWeight())
                + "%, practical paper " + Grading.plain(m.getSePracticalWeight()) + "%)" : ""));
        notes.add(codes.isEmpty() ? "NACTVET holds no CA items for " + m.getCode() + " yet: one written test to start with; add the curriculum's other items"
                : "CA items as NACTVET records them for " + m.getCode() + ": " + String.join(", ", codes) + " (sharing CA equally: set their weights)");
        return new PlanSuggestion(rules.caWeight(), rules.seWeight(), starting(m, rules, codes), notes);
    }

    // ------------------------------------------------------------------ plan approval by the Head of Department (b213)

    private boolean canDecidePlan(ModuleOffering o) {
        return o.getStatus() == ModuleOffering.Status.DRAFT && (access.moderates(o.getModule())
                || access.has(Role.DEPUTY_PRINCIPAL_ACADEMIC, Role.INSTITUTION_ADMIN));
    }

    @Transactional
    public OfferingView submitPlan(Long id) {
        ModuleOffering o = require(id);
        if (!canEditPlan(o)) throw new AccessDeniedException("Only the module's lecturer submits the assessment plan");
        if (o.getPlanStatus() == ModuleOffering.PlanStatus.SUBMITTED) throw new BusinessRuleException("PLAN_SUBMITTED", "The plan is already with the Head of Department");
        if (o.getPlanStatus() == ModuleOffering.PlanStatus.APPROVED) throw new BusinessRuleException("PLAN_APPROVED", "The plan is already approved");
        if (o.getComponents().isEmpty()) throw new BusinessRuleException("PLAN_EMPTY", "Define the components first");
        o.setPlanStatus(ModuleOffering.PlanStatus.SUBMITTED);
        o.setPlanSubmittedByName(CurrentUser.name());
        o.setPlanSubmittedAt(OffsetDateTime.now());
        offerings.save(o);
        audit.record("ASSESSMENT_PLAN_SUBMITTED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode()));
        return view(o);
    }

    @Transactional
    public OfferingView approvePlan(Long id, String note) {
        ModuleOffering o = require(id);
        if (!canDecidePlan(o)) throw new AccessDeniedException("The module's Head of Department approves its assessment plan");
        if (o.getPlanStatus() == ModuleOffering.PlanStatus.APPROVED) throw new BusinessRuleException("PLAN_APPROVED", "The plan is already approved");
        if (o.getComponents().isEmpty()) throw new BusinessRuleException("PLAN_EMPTY", "The plan has no components");
        o.setPlanStatus(ModuleOffering.PlanStatus.APPROVED);
        o.setPlanDecidedByName(CurrentUser.name());
        o.setPlanDecidedAt(OffsetDateTime.now());
        o.setPlanNote(note == null || note.isBlank() ? null : note.trim());
        offerings.save(o);
        audit.record("ASSESSMENT_PLAN_APPROVED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(),
                "components", o.getComponents().stream().map(c -> c.getCode() + " " + Grading.plain(c.getWeight())).toList()));
        return view(o);
    }

    @Transactional
    public OfferingView returnPlan(Long id, String note) {
        ModuleOffering o = require(id);
        if (!canDecidePlan(o)) throw new AccessDeniedException("The module's Head of Department returns its assessment plan");
        if (o.getPlanStatus() != ModuleOffering.PlanStatus.SUBMITTED) throw new BusinessRuleException("PLAN_NOT_SUBMITTED", "Only a submitted plan can be returned");
        if (note == null || note.isBlank()) throw new BusinessRuleException("NOTE_REQUIRED", "Say what should change in the plan");
        o.setPlanStatus(ModuleOffering.PlanStatus.RETURNED);
        o.setPlanDecidedByName(CurrentUser.name());
        o.setPlanDecidedAt(OffsetDateTime.now());
        o.setPlanNote(note.trim());
        offerings.save(o);
        audit.record("ASSESSMENT_PLAN_RETURNED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "note", note.trim()));
        return view(o);
    }

    private static void requireApprovedPlan(ModuleOffering o) {
        if (o.getPlanStatus() != ModuleOffering.PlanStatus.APPROVED) {
            throw new BusinessRuleException("PLAN_NOT_APPROVED", "The assessment plan of " + o.getModule().getCode()
                    + " must be approved by the Head of Department before marks are entered");
        }
    }

    /** Creates an offering for every module students are registered for in the semester, with the default CA/SE plan. */
    @Transactional
    public SetupResult setup(Long semesterId) {
        access.require("set up module offerings", ExamAccess.ALLOCATORS);
        Semester sem = semesters.findById(semesterId).orElseThrow(() -> new NotFoundException("Semester", semesterId));
        int created = 0;
        List<String> skipped = new ArrayList<>();
        for (Long moduleId : registrations.modulesTaken(semesterId, APPROVED)) {
            if (offerings.findBySemesterIdAndModuleId(semesterId, moduleId).isPresent()) continue;
            List<ModuleRegistration> regs = registrations.students(semesterId, moduleId, APPROVED);
            if (regs.isEmpty()) continue;
            Module m = regs.get(0).getModule();
            // a Head of Department limited to a department sets up only that department's modules
            if (!access.has(Role.INSTITUTION_ADMIN, Role.EXAMINATIONS_OFFICER, Role.DEPUTY_PRINCIPAL_ACADEMIC) && !access.moderates(m)) continue;
            if (m.getAssessmentType() == Module.AssessmentType.COMPETENCE) {
                skipped.add(m.getCode() + ": competence-based (NVA) assessment is recorded separately");
                continue;
            }
            // The plan follows the regulations of the programme most students of the module are on; each student is then graded
            // on their own programme's scale, so a shared module never mixes grading scales within one GPA.
            Programme p = regs.stream().map(r -> r.getRegistration().getStudent().getProgramme())
                    .collect(Collectors.groupingBy(Function.identity(), Collectors.counting())).entrySet().stream()
                    .max(Map.Entry.comparingByValue()).orElseThrow().getKey();
            if (p.getAwardFamily() != Programme.AwardFamily.NTA) {
                skipped.add(m.getCode() + ": NVA programmes are assessed by competence, recorded separately");
                continue;
            }
            RegulationSet rs;
            try {
                rs = regulations.forProgramme(p, sem.getAcademicYear());
            } catch (BusinessRuleException e) {
                skipped.add(m.getCode() + ": " + e.getMessage());
                continue;
            }
            ModuleOffering o = new ModuleOffering();
            o.setSemester(sem);
            o.setModule(m);
            o.setRegulationSet(rs);
            plan(o, rs);
            offerings.save(o);
            created++;
        }
        audit.record("MODULE_OFFERINGS_SET_UP", "Semester", semesterId, Map.of("created", created, "skipped", skipped.size()));
        return new SetupResult(created, grouped(skipped));
    }

    /**
     * Creates an offering for every graded module the approved curricula place in this semester (by semester number), before students
     * register, so lecturers can be allocated and the timetable planned (FR-TCH-01, FR-TCH-05). The regulations are those of the first
     * NTA programme that has the module; modules already offered are left as they are.
     */
    @Transactional
    public SetupResult fromCurricula(Long semesterId) {
        access.require("set up module offerings", ExamAccess.ALLOCATORS);
        Semester sem = semesters.findById(semesterId).orElseThrow(() -> new NotFoundException("Semester", semesterId));
        int created = 0;
        List<String> skipped = new ArrayList<>();
        Map<Long, Long> programmeOf = new java.util.LinkedHashMap<>();
        jdbc.query("""
                select cm.module_id, p.id from curriculum_modules cm join curricula c on c.id = cm.curriculum_id and c.status = 'APPROVED'
                join programmes p on p.id = c.programme_id join modules m on m.id = cm.module_id
                where cm.semester_no = ? and m.active order by m.code, (p.award_family = 'NTA') desc, p.code""",
                r -> {
                    programmeOf.putIfAbsent(r.getLong(1), r.getLong(2));
                }, sem.getSemesterNo());
        for (Map.Entry<Long, Long> e : programmeOf.entrySet()) {
            if (offerings.findBySemesterIdAndModuleId(semesterId, e.getKey()).isPresent()) continue;
            Module m = modules.findById(e.getKey()).orElseThrow();
            if (!access.has(Role.INSTITUTION_ADMIN, Role.EXAMINATIONS_OFFICER, Role.DEPUTY_PRINCIPAL_ACADEMIC) && !access.moderates(m)) continue;
            if (m.getAssessmentType() == Module.AssessmentType.COMPETENCE) {
                skipped.add(m.getCode() + ": competence-based (NVA) assessment is recorded separately");
                continue;
            }
            Programme p = programmes.findById(e.getValue()).orElseThrow();
            if (p.getAwardFamily() != Programme.AwardFamily.NTA) {
                skipped.add(m.getCode() + ": NVA programmes are assessed by competence, recorded separately");
                continue;
            }
            RegulationSet rs;
            try {
                rs = regulations.forProgramme(p, sem.getAcademicYear());
            } catch (BusinessRuleException ex) {
                skipped.add(m.getCode() + ": " + ex.getMessage());
                continue;
            }
            ModuleOffering o = new ModuleOffering();
            o.setSemester(sem);
            o.setModule(m);
            o.setRegulationSet(rs);
            plan(o, rs);
            offerings.save(o);
            created++;
        }
        audit.record("MODULE_OFFERINGS_FROM_CURRICULA", "Semester", semesterId, Map.of("created", created, "skipped", skipped.size()));
        return new SetupResult(created, grouped(skipped));
    }

    /** b197: "CODE: reason" lines with the same reason become one line naming all the modules ("A, B and C: reason"). */
    static List<String> grouped(List<String> skipped) {
        Map<String, List<String>> byReason = new java.util.LinkedHashMap<>();
        for (String x : skipped) {
            int i = x.indexOf(": ");
            byReason.computeIfAbsent(i < 0 ? x : x.substring(i + 2), k -> new ArrayList<>()).add(i < 0 ? "" : x.substring(0, i));
        }
        List<String> out = new ArrayList<>();
        byReason.forEach((reason, codes) -> {
            List<String> c = codes.stream().filter(v -> !v.isEmpty()).toList();
            String who = c.isEmpty() ? "" : c.size() == 1 ? c.get(0) : String.join(", ", c.subList(0, c.size() - 1)) + " and " + c.get(c.size() - 1);
            out.add(who.isEmpty() ? reason : who + ": " + reason);
        });
        return out;
    }

    /**
     * b200: after regulations are added or changed, every module offering with no marks or results yet follows the regulations of its
     * programme again (its department's own, or the college's); its assessment plan is redrawn when the CA/SE split it needs changed.
     * Offerings with marks keep what they have. Returns how many offerings changed.
     */
    @Transactional
    public int realign() {
        return realignAll(null).changed();
    }

    public record RealignResult(int checked, int changed, int plansRedrawn, List<String> changes, List<String> kept) {
    }

    /** b201: the Examinations Office applies the regulations again to a semester's modules (after setting up departments' sets). */
    @Transactional
    public RealignResult realign(Long semesterId) {
        access.require("apply examination regulations", ExamAccess.ALLOCATORS);
        semesters.findById(semesterId).orElseThrow(() -> new NotFoundException("Semester", semesterId));
        RealignResult r = realignAll(semesterId);
        audit.record("MODULE_REGULATIONS_APPLIED", "Semester", semesterId, Map.of("checked", r.checked(), "changed", r.changed(), "plans", r.plansRedrawn()));
        return r;
    }

    /**
     * b200: after regulations are added or changed, every module offering with no marks or results yet follows the regulations of its
     * programme again (its department's own, or the college's); its assessment plan is redrawn when the CA/SE split it needs changed.
     * Offerings with marks keep what they have.
     */
    private RealignResult realignAll(Long semesterId) {
        int checked = 0, changed = 0, redrawn = 0;
        List<String> changes = new ArrayList<>(), kept = new ArrayList<>();
        List<ModuleOffering> list = semesterId == null ? offerings.findAll() : offerings.findBySemesterIdOrderByIdAsc(semesterId);
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        var progressItems = list;
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (ModuleOffering o : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            String code = o.getModule().getCode();
            if (o.getModule().getAssessmentType() == Module.AssessmentType.COMPETENCE) continue;
            checked++;
            if (o.getStatus() != ModuleOffering.Status.DRAFT || marked(o)) {
                kept.add(code + ": marks already entered, kept under " + o.getRegulationSet().getName());
                continue;
            }
            Programme p = programmeOf(o);
            if (p == null || p.getAwardFamily() != Programme.AwardFamily.NTA) continue;
            RegulationSet rs;
            try {
                rs = regulations.forProgramme(p, o.getSemester().getAcademicYear());
            } catch (BusinessRuleException e) {
                kept.add(code + ": " + e.getMessage());
                continue;
            }
            Grading.Rules rules = Grading.rules(rs, o.getModule());
            BigDecimal ca = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.CA).map(AssessmentComponent::getWeight)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal se = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.SE).map(AssessmentComponent::getWeight)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean planOk = ca.compareTo(rules.caWeight()) == 0 && se.compareTo(rules.seWeight()) == 0;
            boolean sameSet = o.getRegulationSet().getId().equals(rs.getId());
            if (sameSet && planOk) continue;
            if (!sameSet) changes.add(code + ": now under " + rs.getName());
            o.setRegulationSet(rs);
            if (!planOk) {
                o.getComponents().clear();
                offerings.flush();
                plan(o, rs);
                redrawn++;
                if (sameSet) changes.add(code + ": assessment plan redrawn to CA " + rules.caWeight().stripTrailingZeros().toPlainString()
                        + " / SE " + rules.seWeight().stripTrailingZeros().toPlainString());
            }
            offerings.save(o);
            changed++;
        }
        if (semesterId == null && changed > 0) audit.record("MODULE_OFFERINGS_REALIGNED", "RegulationSet", null, Map.of("offerings", changed));
        return new RealignResult(checked, changed, redrawn, grouped(changes), grouped(kept));
    }

    /** Marks or results already recorded on the offering. */
    private boolean marked(ModuleOffering o) {
        Integer n = jdbc.queryForObject("""
                select (select count(*) from assessment_scores s join assessment_components c on c.id = s.component_id where c.offering_id = ?)
                     + (select count(*) from module_results r where r.offering_id = ?)""", Integer.class, o.getId(), o.getId());
        return n != null && n > 0;
    }

    /** The programme whose regulations the offering follows: most of its registered students', else the first approved curriculum's. */
    private Programme programmeOf(ModuleOffering o) {
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        if (!regs.isEmpty()) {
            return regs.stream().map(r -> r.getRegistration().getStudent().getProgramme())
                    .collect(Collectors.groupingBy(Function.identity(), Collectors.counting())).entrySet().stream()
                    .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        }
        List<Long> ids = jdbc.queryForList("""
                select p.id from curriculum_modules cm join curricula c on c.id = cm.curriculum_id and c.status = 'APPROVED'
                join programmes p on p.id = c.programme_id where cm.module_id = ? and cm.semester_no = ?
                order by (p.award_family = 'NTA') desc, p.code limit 1""", Long.class, o.getModule().getId(), o.getSemester().getSemesterNo());
        return ids.isEmpty() ? null : programmes.findById(ids.get(0)).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<StaffOption> staffOptions() {
        access.require("list staff", ExamAccess.ALLOCATORS);
        Set<Role> teaching = Set.of(Role.LECTURER, Role.ASSESSOR, Role.HEAD_OF_DEPARTMENT, Role.PROGRAMME_COORDINATOR, Role.EXAMINATIONS_OFFICER,
                Role.DEPUTY_PRINCIPAL_ACADEMIC);
        return users.findAll().stream()
                .filter(u -> u.getUserType() == UserAccount.UserType.STAFF && u.getStatus() == UserAccount.Status.ACTIVE)
                .filter(u -> u.getRoles().stream().anyMatch(r -> teaching.contains(r.getRole())))
                .sorted(Comparator.comparing(UserAccount::getFullName))
                .map(u -> new StaffOption(u.getId(), u.getFullName(), u.getRoles().stream().map(r -> r.getRole().name()).sorted().toList()))
                .toList();
    }

    @Transactional
    public OfferingView assign(Long id, List<Long> userIds) {
        ModuleOffering o = require(id);
        if (!access.has(Role.INSTITUTION_ADMIN, Role.EXAMINATIONS_OFFICER, Role.DEPUTY_PRINCIPAL_ACADEMIC) && !access.moderates(o.getModule())) {
            throw new AccessDeniedException("Only the Examinations Officer or the module's Head of Department allocates lecturers");
        }
        Set<Long> wanted = new HashSet<>(userIds);
        List<UserAccount> found = users.findAllById(wanted);
        if (found.size() != wanted.size() || found.stream().anyMatch(u -> u.getUserType() != UserAccount.UserType.STAFF)) {
            throw new BusinessRuleException("UNKNOWN_STAFF", "Choose staff members of this institution");
        }
        o.getStaff().removeIf(s -> !wanted.contains(s.getUserId()));
        Set<Long> have = o.getStaff().stream().map(OfferingStaff::getUserId).collect(Collectors.toSet());
        for (Long uid : wanted) {
            if (have.contains(uid)) continue;
            OfferingStaff s = new OfferingStaff();
            s.setOffering(o);
            s.setUserId(uid);
            o.getStaff().add(s);
        }
        audit.record("LECTURERS_ALLOCATED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(),
                "staff", found.stream().map(UserAccount::getFullName).sorted().toList()));
        return view(o);
    }

    /** The Examinations Officer opens (and closes) marks entry for a semester (BP-08 step 2). */
    @Transactional
    public void marksWindow(Long semesterId, LocalDate opens, LocalDate closes) {
        access.require("set the marks entry window", ExamAccess.EXAMS_OFFICE);
        Semester s = semesters.findById(semesterId).orElseThrow(() -> new NotFoundException("Semester", semesterId));
        if (opens != null && closes != null && closes.isBefore(opens)) throw new BusinessRuleException("INVALID_DATES", "Marks entry must close after it opens");
        s.setMarksEntryOpens(opens);
        s.setMarksEntryCloses(closes);
        audit.record("MARKS_WINDOW_SET", "Semester", s.getId(), Map.of("opens", String.valueOf(opens), "closes", String.valueOf(closes)));
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public List<OfferingSummary> list(Long semesterId, boolean mineOnly) {
        Long me = access.me();
        List<ModuleOffering> all = offerings.findBySemesterIdOrderByIdAsc(semesterId);
        Map<Long, String> names = staffNames(all.stream().flatMap(o -> o.getStaff().stream().map(OfferingStaff::getUserId)).collect(Collectors.toSet()));
        return all.stream()
                .filter(o -> isMine(o, me) || (!mineOnly && access.follows(o.getModule())))
                .sorted(Comparator.comparing((ModuleOffering o) -> o.getModule().getCode()))
                .map(o -> {
                    List<ModuleRegistration> regs = registrations.students(semesterId, o.getModule().getId(), APPROVED);
                    long complete = results.findByOfferingId(o.getId()).stream().filter(r -> r.getRemark() != Remark.INCOMPLETE).count();
                    return new OfferingSummary(o.getId(), semesterId, o.getSemester().getName(), o.getModule().getId(), o.getModule().getCode(),
                            o.getModule().getTitle(), o.getModule().getCredits(), o.getModule().getDepartment() == null ? null : o.getModule().getDepartment().getName(),
                            o.getStatus().name(), regs.size(), (int) complete, people(o, names), o.getRegulationSet().getName(), o.getReturnedNote(), isMine(o, me),
                            o.getPlanStatus().name());
                }).toList();
    }

    @Transactional(readOnly = true)
    public OfferingView get(Long id) {
        ModuleOffering o = require(id);
        requireRead(o);
        return view(o);
    }

    // ------------------------------------------------------------------ plan and marks

    /**
     * b213: the lecturer's assessment plan. Each component has its NACTVET item code (unique in the module), its type, an optional
     * description, its weight (share of the total mark) and the week it is planned for. Marks are entered out of 100 and the minimum
     * pass is half of that (b211/b212); a component that already has marks keeps the scale they were given on. Saving sends the plan
     * back to draft: the Head of Department approves it again before more marks are entered.
     */
    @Transactional
    public OfferingView savePlan(Long id, List<ComponentDto> plan) {
        ModuleOffering o = require(id);
        if (!canEditPlan(o)) throw new AccessDeniedException("Only the module's lecturer changes the assessment plan, before submission");
        if (o.getPlanStatus() == ModuleOffering.PlanStatus.SUBMITTED && !canDecidePlan(o)) {
            throw new BusinessRuleException("PLAN_SUBMITTED", "The plan is with the Head of Department: it can change once approved or returned");
        }
        RegulationSet rs = o.getRegulationSet();
        Grading.Rules rules = Grading.rules(rs, o.getModule());
        BigDecimal ca = sum(plan, AssessmentComponent.Category.CA), se = sum(plan, AssessmentComponent.Category.SE);
        if (ca.compareTo(rules.caWeight()) != 0 || se.compareTo(rules.seWeight()) != 0) {
            throw new BusinessRuleException("PLAN_WEIGHTS", (rules.own() ? "Under the module's NACTVET curriculum" : "Under " + rs.getName())
                    + " the CA components must add up to " + Grading.plain(rules.caWeight())
                    + " and the SE components to " + Grading.plain(rules.seWeight()) + " (now " + Grading.plain(ca) + " and " + Grading.plain(se) + ")");
        }
        Set<String> codes = new java.util.HashSet<>();
        for (ComponentDto d : plan) {
            if (d.kind() == null) throw new BusinessRuleException("TYPE_REQUIRED", "Give every component its type");
            String code = d.code() == null ? "" : formatCode(d.code());
            if (code.isBlank()) throw new BusinessRuleException("CODE_REQUIRED", "Give every component its NACTVET code, e.g. WR I");
            if (!codes.add(d.category() + ":" + codeKey(code))) throw new BusinessRuleException("CODE_TWICE", code + " is used twice in " + d.category());
            if (d.plannedWeek() != null && (d.plannedWeek() < 1 || d.plannedWeek() > 30)) {
                throw new BusinessRuleException("INVALID_WEEK", code + ": the planned week must be between 1 and 30");
            }
        }
        checkGroupsAndPapers(plan);
        Map<Long, AssessmentComponent> existing = o.getComponents().stream().collect(Collectors.toMap(AssessmentComponent::getId, Function.identity()));
        Set<Long> kept = plan.stream().map(ComponentDto::id).filter(Objects::nonNull).collect(Collectors.toSet());
        for (Long kid : kept) if (!existing.containsKey(kid)) throw new BusinessRuleException("UNKNOWN_COMPONENT", "That assessment component is not part of this module");
        for (AssessmentComponent c : existing.values()) {
            if (!kept.contains(c.getId()) && scores.countByComponentId(c.getId()) > 0) {
                throw new BusinessRuleException("COMPONENT_HAS_MARKS", display(c) + " already has marks. Clear them before removing it.");
            }
        }
        o.getComponents().removeIf(c -> !kept.contains(c.getId()));
        short order = 0;
        List<ComponentDto> ordered = new ArrayList<>(plan);
        ordered.sort(Comparator.comparing(ComponentDto::category)); // coursework first, then the examination (stable)
        for (ComponentDto d : ordered) {
            String code = formatCode(d.code());
            String name = d.name() == null || d.name().isBlank() ? label(d.kind(), d.category()) + " " + roman(numberOf(code)) : d.name().trim();
            AssessmentComponent c = d.id() == null ? component(o, name, d.category(), d.weight(), order) : existing.get(d.id());
            boolean marked = d.id() != null && scores.countByComponentId(c.getId()) > 0;
            if (marked && c.getCategory() != d.category()) {
                throw new BusinessRuleException("COMPONENT_HAS_MARKS", display(c) + " already has marks: it cannot move between CA and SE");
            }
            c.setName(name);
            c.setCategory(d.category());
            c.setWeight(d.weight());
            if (!marked) c.setMaxScore(HUNDRED);   // marks out of 100 (b211); marked components keep their scale
            c.setPassMark(c.getMaxScore().divide(BigDecimal.valueOf(2), 2, java.math.RoundingMode.HALF_UP));   // 50% (b212)
            c.setKind(d.kind());
            c.setCode(code);
            c.setPlannedWeek(d.plannedWeek());
            c.setGroupMin(d.groupMin());
            // b371: a group the college named; the type's own name is no group name
            String group = d.groupName() == null ? null : d.groupName().trim().replaceAll("\\s+", " ");
            c.setGroupName(group == null || group.isEmpty() || ownGroupName(d.kind(), d.category(), group) ? null : group);
            setPaper(c, d.paper());
            c.setSortOrder(order++);
            if (d.id() == null) o.getComponents().add(c);
        }
        o.getComponents().sort(Comparator.comparing(AssessmentComponent::getSortOrder));
        o.setPlanStatus(ModuleOffering.PlanStatus.DRAFT);
        o.setPlanDecidedByName(null);
        o.setPlanDecidedAt(null);
        offerings.saveAndFlush(o);
        recompute(o, null);
        audit.record("ASSESSMENT_PLAN_SAVED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(),
                "components", o.getComponents().stream().map(c -> c.getCode() + " " + Grading.plain(c.getWeight())).toList()));
        return view(o);
    }

    /**
     * b214: a group (its components of one type in CA or SE) has at least the items its minimum asks for, and a paper's sections make
     * 100 marks.
     */
    static void checkGroupsAndPapers(List<ComponentDto> plan) {
        Map<String, List<ComponentDto>> groups = plan.stream().filter(d -> d.kind() != null)
                .collect(Collectors.groupingBy(d -> d.category() + ":" + d.kind() + ":" + (d.groupName() == null ? "" : d.groupName().trim().toLowerCase(java.util.Locale.ROOT)),
                        java.util.LinkedHashMap::new, Collectors.toList()));
        for (List<ComponentDto> g : groups.values()) {
            int min = g.stream().map(ComponentDto::groupMin).filter(Objects::nonNull).mapToInt(Short::intValue).max().orElse(0);
            if (g.size() < min) {
                String gn = g.get(0).groupName() != null && !g.get(0).groupName().isBlank() ? g.get(0).groupName().trim() : label(g.get(0).kind(), g.get(0).category());
                throw new BusinessRuleException("GROUP_MIN", gn + " (" + g.get(0).category()
                        + "): the assessment plan asks for at least " + min + ", the plan has " + g.size());
            }
        }
        for (ComponentDto d : plan) {
            if (d.paper() == null || d.paper().sections() == null || d.paper().sections().isEmpty()) continue;
            BigDecimal total = d.paper().sections().stream().map(x -> x.marks().multiply(BigDecimal.valueOf(x.questions())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.compareTo(HUNDRED) != 0) {
                throw new BusinessRuleException("PAPER_TOTAL", (d.code() == null ? d.name() : formatCode(d.code())) + ": the sections make "
                        + Grading.plain(total) + " marks; a paper is marked out of 100");
            }
        }
    }

    static ExamDtos.Paper paperOf(AssessmentComponent c) {
        if (c.getPaperMinutes() == null && c.getPaperStations() == null && c.getPaperStationMinutes() == null
                && (c.getPaperSections() == null || c.getPaperSections().isEmpty())) return null;
        List<ExamDtos.Section> sections = c.getPaperSections() == null ? List.of() : c.getPaperSections().stream().map(m -> new ExamDtos.Section(
                (String) m.get("label"), (String) m.get("type"), m.get("questions") == null ? null : ((Number) m.get("questions")).intValue(),
                m.get("marks") == null ? null : new BigDecimal(m.get("marks").toString()))).toList();
        return new ExamDtos.Paper(c.getPaperMinutes(), c.getPaperStations(), c.getPaperStationMinutes(), sections);
    }

    static void setPaper(AssessmentComponent c, ExamDtos.Paper p) {
        c.setPaperMinutes(p == null ? null : p.minutes());
        c.setPaperStations(p == null ? null : p.stations());
        c.setPaperStationMinutes(p == null ? null : p.stationMinutes());
        c.setPaperSections(p == null || p.sections() == null || p.sections().isEmpty() ? null : p.sections().stream().map(x -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("label", x.label() == null ? "" : x.label().trim());
            m.put("type", x.type() == null ? "" : x.type().trim());
            m.put("questions", x.questions());
            m.put("marks", x.marks());
            return m;
        }).collect(Collectors.toCollection(ArrayList::new)));
    }

    /** "WR I · Written test 1": how a component is named in messages. */
    static String display(AssessmentComponent c) {
        return c.getCode() == null ? c.getName() : c.getCode() + " (" + c.getName() + ")";
    }

    @Transactional
    public OfferingView saveScores(Long id, List<ScoreEntry> entries) {
        ModuleOffering o = require(id);
        requireLecturer(o);
        requireApprovedPlan(o);
        Map<Long, AssessmentComponent> comps = o.getComponents().stream().collect(Collectors.toMap(AssessmentComponent::getId, Function.identity()));
        Set<Long> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED).stream().map(ModuleRegistration::getId)
                .collect(Collectors.toSet());
        Window w = window(o.getSemester());
        Map<Long, Boolean> eligible = eligibleByRegistration(o);
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(s -> key(s.getComponent().getId(), s.getModuleRegistrationId()), Function.identity()));
        // b215: marks that are already as stored are left alone (an uploaded sheet carries the closed coursework marks too)
        entries = entries.stream().filter(e -> changes(current.get(key(e.componentId(), e.moduleRegistrationId())), e)).toList();
        boolean hasCa = o.getComponents().stream().anyMatch(c -> c.getCategory() == AssessmentComponent.Category.CA);
        Map<Long, List<String>> notCleared = o.getCaClosedAt() == null ? Map.of() : clearance(o);
        for (ScoreEntry e : entries) {
            AssessmentComponent c = comps.get(e.componentId());
            if (c == null) throw new BusinessRuleException("UNKNOWN_COMPONENT", "That assessment item is not part of this module");
            if (!regs.contains(e.moduleRegistrationId())) throw new BusinessRuleException("NOT_IN_CLASS", "That student is not registered for this module");
            checkWindow(w, c);
            checkStage(o, c, hasCa);
            checkScore(c, e.score(), e.absent());
            if (c.getCategory() == AssessmentComponent.Category.SE && (e.score() != null || e.absent())) {
                List<String> why = notCleared.get(e.moduleRegistrationId());
                if (why != null && !why.isEmpty()) {
                    throw new BusinessRuleException("NOT_CLEARED_FOR_SE", "A student on the list is not cleared for the semester examination ("
                            + String.join("; ", why) + "), so has no " + c.getName() + " mark");
                }
            }
            if (c.getCategory() == AssessmentComponent.Category.SE && e.score() != null && Boolean.FALSE.equals(eligible.get(e.moduleRegistrationId()))) {
                throw new BusinessRuleException("NOT_ELIGIBLE_FOR_EXAM", "A student on the list is not eligible to sit this examination, so has no "
                        + c.getName() + " mark. See the eligibility list.");
            }
        }
        Set<Long> touched = new HashSet<>();
        for (ScoreEntry e : entries) {
            AssessmentScore s = current.get(key(e.componentId(), e.moduleRegistrationId()));
            if (e.score() == null && !e.absent()) {
                if (s != null) scores.delete(s);
            } else {
                if (s == null) {
                    s = new AssessmentScore();
                    s.setComponent(comps.get(e.componentId()));
                    s.setModuleRegistrationId(e.moduleRegistrationId());
                }
                s.setScore(e.absent() ? null : e.score());
                s.setAbsent(e.absent());
                s.setEnteredByName(CurrentUser.name());
                s.setEnteredAt(OffsetDateTime.now());
                scores.save(s);
            }
            touched.add(e.moduleRegistrationId());
        }
        scores.flush();
        recompute(o, touched);
        audit.record("MARKS_ENTERED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "entries", entries.size(),
                "students", touched.size()));
        return view(o);
    }

    /**
     * Marks produced outside the marks sheet (e.g. industrial practical training, FR-IPT-03), out of 100 per student: every
     * assessment item gets the same share of its maximum, so the module total equals the mark. The caller checks who may do this;
     * results already submitted cannot change. Returns the number of students given marks.
     */
    @Transactional
    public int transferMarks(Long offeringId, Map<Long, BigDecimal> marks, String source) {
        ModuleOffering o = require(offeringId);
        if (o.getStatus() != ModuleOffering.Status.DRAFT) {
            throw new BusinessRuleException("RESULTS_SUBMITTED", "The results of " + o.getModule().getCode() + " have been submitted and can change only if returned");
        }
        Set<Long> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED).stream().map(ModuleRegistration::getId)
                .collect(Collectors.toSet());
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(sc -> key(sc.getComponent().getId(), sc.getModuleRegistrationId()), Function.identity()));
        Set<Long> touched = new HashSet<>();
        for (Map.Entry<Long, BigDecimal> e : marks.entrySet()) {
            if (!regs.contains(e.getKey())) continue;
            for (AssessmentComponent c : o.getComponents()) {
                AssessmentScore sc = current.get(key(c.getId(), e.getKey()));
                if (sc == null) {
                    sc = new AssessmentScore();
                    sc.setComponent(c);
                    sc.setModuleRegistrationId(e.getKey());
                }
                sc.setScore(e.getValue().multiply(c.getMaxScore()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
                sc.setAbsent(false);
                sc.setEnteredByName(CurrentUser.name() + " (" + source + ")");
                sc.setEnteredAt(OffsetDateTime.now());
                scores.save(sc);
            }
            touched.add(e.getKey());
        }
        scores.flush();
        recompute(o, touched);
        audit.record("MARKS_TRANSFERRED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "students", touched.size(), "source", source));
        return touched.size();
    }

    /**
     * One student's marks from NACTVET for a module: {@code ca} out of the module's CA weight, {@code se} out of its SE weight, and the
     * written and practical papers in per cent. An empty {@code ca} or {@code se} is left as it is.
     */
    public record NactvetEntry(Long moduleRegistrationId, BigDecimal ca, BigDecimal se, BigDecimal written, BigDecimal practical) {
    }

    /** {@code students}: students whose marks changed; {@code kept}: marks already in CIMS left as they were. */
    public record NactvetApplied(int students, int marks, int kept) {
    }

    /**
     * Puts NACTVET's marks into a module's mark sheet before it is submitted (FR-EXM-16). Coursework is spread over the CA items in
     * proportion (26.5 of 40 is 66.25% of every item), so the CA total is NACTVET's. The examination goes to the written and practical
     * items by their percentages when the module has both, otherwise in proportion like coursework. Marks already in CIMS are kept unless
     * {@code replace}. Results are then worked out again; moderation and approval follow as usual.
     */
    @Transactional
    public NactvetApplied applyNactvetMarks(Long offeringId, List<NactvetEntry> entries, boolean replace) {
        access.require("put marks from NACTVET into a mark sheet", ExamAccess.EXAMS_OFFICE);
        ModuleOffering o = require(offeringId);
        if (o.getStatus() != ModuleOffering.Status.DRAFT) {
            throw new BusinessRuleException("RESULTS_SUBMITTED", "The results of " + o.getModule().getCode() + " have been submitted and can change only if returned");
        }
        Grading.Rules rules = Grading.rules(o.getRegulationSet(), o.getModule());
        List<AssessmentComponent> caItems = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.CA).toList();
        List<AssessmentComponent> seItems = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.SE).toList();
        // b213: the written and the practical paper by their type (WR / PR), else by name
        AssessmentComponent writtenItem = seItems.size() == 2 ? seItems.stream().filter(c -> c.getKind() != null ? !c.practical()
                : c.getName().toLowerCase(Locale.ROOT).contains("writ")).findFirst().orElse(null) : null;
        AssessmentComponent practicalItem = seItems.size() == 2 ? seItems.stream().filter(c -> c.getKind() != null ? c.practical()
                : c.getName().toLowerCase(Locale.ROOT).contains("pract")).findFirst().orElse(null) : null;
        Set<Long> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED).stream().map(ModuleRegistration::getId)
                .collect(Collectors.toSet());
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(sc -> key(sc.getComponent().getId(), sc.getModuleRegistrationId()), Function.identity()));
        Set<Long> touched = new HashSet<>();
        int marks = 0, kept = 0;
        for (NactvetEntry e : entries) {
            if (!regs.contains(e.moduleRegistrationId())) continue;
            Map<AssessmentComponent, BigDecimal> put = new LinkedHashMap<>();
            if (e.ca() != null && rules.caWeight().signum() > 0) {
                BigDecimal share = fraction(e.ca(), rules.caWeight());
                for (AssessmentComponent c : caItems) put.put(c, c.getMaxScore().multiply(share));
            }
            if (e.se() != null && rules.seWeight().signum() > 0) {
                if (writtenItem != null && practicalItem != null && writtenItem != practicalItem && e.written() != null && e.practical() != null) {
                    put.put(writtenItem, writtenItem.getMaxScore().multiply(fraction(e.written(), HUNDRED)));
                    put.put(practicalItem, practicalItem.getMaxScore().multiply(fraction(e.practical(), HUNDRED)));
                } else {
                    BigDecimal share = fraction(e.se(), rules.seWeight());
                    for (AssessmentComponent c : seItems) put.put(c, c.getMaxScore().multiply(share));
                }
            }
            for (Map.Entry<AssessmentComponent, BigDecimal> p : put.entrySet()) {
                AssessmentComponent c = p.getKey();
                AssessmentScore sc = current.get(key(c.getId(), e.moduleRegistrationId()));
                BigDecimal value = p.getValue().setScale(2, RoundingMode.HALF_UP);
                if (sc != null && (sc.getScore() != null || sc.isAbsent())) {
                    if (!sc.isAbsent() && sc.getScore().compareTo(value) == 0) continue;
                    if (!replace) {
                        kept++;
                        continue;
                    }
                }
                if (sc == null) {
                    sc = new AssessmentScore();
                    sc.setComponent(c);
                    sc.setModuleRegistrationId(e.moduleRegistrationId());
                }
                sc.setScore(value);
                sc.setAbsent(false);
                sc.setEnteredByName(CurrentUser.name() + " (NACTVET)");
                sc.setEnteredAt(OffsetDateTime.now());
                scores.save(sc);
                marks++;
                touched.add(e.moduleRegistrationId());
            }
        }
        scores.flush();
        if (!touched.isEmpty()) {
            recompute(o, touched);
            audit.record("MARKS_FROM_NACTVET", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "students", touched.size(),
                    "marks", marks, "kept", kept, "replace", replace));
        }
        return new NactvetApplied(touched.size(), marks, kept);
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** part / whole, between 0 and 1. */
    private static BigDecimal fraction(BigDecimal part, BigDecimal whole) {
        BigDecimal f = part.divide(whole, 8, RoundingMode.HALF_UP);
        return f.max(BigDecimal.ZERO).min(BigDecimal.ONE);
    }

    /** An Excel sheet with the class list and one column per assessment item; a hidden sheet identifies the module and items. */
    @Transactional(readOnly = true)
    public byte[] template(Long id) {
        ModuleOffering o = require(id);
        requireRead(o);
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(s -> key(s.getComponent().getId(), s.getModuleRegistrationId()), Function.identity()));
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(safeSheetName(o.getModule().getCode() + " marks"));
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Row h = sh.createRow(0);
            String[] fixed = {"Registration no.", "Name", "Programme"};
            for (int i = 0; i < fixed.length; i++) cell(h, i, fixed[i], head);
            for (int i = 0; i < o.getComponents().size(); i++) {
                AssessmentComponent c = o.getComponents().get(i);
                cell(h, 3 + i, c.getName() + " (" + c.getCategory() + ", out of " + Grading.plain(c.getMaxScore()) + ")", head);
            }
            int r = 1;
            for (ModuleRegistration m : regs) {
                Row row = sh.createRow(r++);
                Student s = m.getRegistration().getStudent();
                row.createCell(0).setCellValue(s.getRegistrationNo());
                row.createCell(1).setCellValue(s.fullName());
                row.createCell(2).setCellValue(s.getProgramme().label());
                for (int i = 0; i < o.getComponents().size(); i++) {
                    AssessmentScore sc = current.get(key(o.getComponents().get(i).getId(), m.getId()));
                    if (sc == null) continue;
                    if (sc.isAbsent()) row.createCell(3 + i).setCellValue("ABS");
                    else row.createCell(3 + i).setCellValue(sc.getScore().doubleValue());
                }
            }
            sh.createFreezePane(3, 1);
            sh.setColumnWidth(0, 24 * 256);
            sh.setColumnWidth(1, 32 * 256);
            sh.setColumnWidth(2, 12 * 256);
            for (int i = 0; i < o.getComponents().size(); i++) sh.setColumnWidth(3 + i, 26 * 256);
            Row note = sh.createRow(r + 1);
            note.createCell(0).setCellValue("Enter marks out of the number shown. Type ABS for absent. Leave a cell empty to keep it unchanged.");
            Sheet meta = wb.createSheet(TEMPLATE_SHEET);
            Row m0 = meta.createRow(0);
            m0.createCell(0).setCellValue("offering");
            m0.createCell(1).setCellValue(o.getId());
            Row m1 = meta.createRow(1);
            m1.createCell(0).setCellValue("components");
            for (int i = 0; i < o.getComponents().size(); i++) m1.createCell(1 + i).setCellValue(o.getComponents().get(i).getId());
            wb.setSheetVisibility(wb.getSheetIndex(meta), SheetVisibility.VERY_HIDDEN);
            tz.co.msingi.cims.common.ProgrammeCodes.scrub(wb);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the marks template", e);
        }
    }

    /** Reads a filled template. All rows are checked first; nothing is saved unless the whole file is valid. */
    @Transactional
    public UploadResult upload(Long id, byte[] file) {
        ModuleOffering o = require(id);
        Map<Long, Boolean> eligibleNow = eligibleByRegistration(o);
        requireLecturer(o);
        requireApprovedPlan(o);
        List<UploadError> errors = new ArrayList<>();
        List<ScoreEntry> entries = new ArrayList<>();
        Map<String, ModuleRegistration> byRegNo = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED).stream()
                .collect(Collectors.toMap(m -> m.getRegistration().getStudent().getRegistrationNo().toUpperCase(), Function.identity()));
        Map<Long, AssessmentComponent> comps = o.getComponents().stream().collect(Collectors.toMap(AssessmentComponent::getId, Function.identity()));
        Window w = window(o.getSemester());
        Map<String, AssessmentScore> stored = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(s -> key(s.getComponent().getId(), s.getModuleRegistrationId()), Function.identity()));
        boolean hasCa = o.getComponents().stream().anyMatch(c -> c.getCategory() == AssessmentComponent.Category.CA);
        Map<Long, List<String>> notCleared = o.getCaClosedAt() == null ? Map.of() : clearance(o);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file))) {
            Sheet meta = wb.getSheet(TEMPLATE_SHEET);
            if (meta == null || meta.getRow(0) == null || (long) meta.getRow(0).getCell(1).getNumericCellValue() != o.getId()) {
                throw new BusinessRuleException("WRONG_TEMPLATE", "This is not the marks template of " + o.getModule().getCode()
                        + " " + o.getSemester().getName() + ". Download the template from this page and fill it in.");
            }
            Row ids = meta.getRow(1);
            List<Long> columns = new ArrayList<>();
            for (int i = 1; i < ids.getLastCellNum(); i++) columns.add((long) ids.getCell(i).getNumericCellValue());
            for (Long cid : columns) {
                if (!comps.containsKey(cid)) throw new BusinessRuleException("PLAN_CHANGED", "The assessment plan changed after this template was downloaded. Download it again.");
            }
            Sheet sh = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            Set<String> seen = new HashSet<>();
            for (int r = 1; r <= sh.getLastRowNum(); r++) {
                Row row = sh.getRow(r);
                if (row == null) continue;
                String regNo = fmt.formatCellValue(row.getCell(0)).trim();
                if (regNo.isEmpty() || regNo.startsWith("Enter marks")) continue;
                ModuleRegistration m = byRegNo.get(regNo.toUpperCase());
                if (m == null) {
                    errors.add(new UploadError(r + 1, regNo + " is not registered for " + o.getModule().getCode()));
                    continue;
                }
                if (!seen.add(regNo.toUpperCase())) {
                    errors.add(new UploadError(r + 1, regNo + " appears more than once"));
                    continue;
                }
                for (int i = 0; i < columns.size(); i++) {
                    AssessmentComponent c = comps.get(columns.get(i));
                    Cell cell = row.getCell(3 + i);
                    if (cell == null || cell.getCellType() == CellType.BLANK) continue;
                    String text = fmt.formatCellValue(cell).trim();
                    if (text.isEmpty()) continue;
                    boolean absent = text.equalsIgnoreCase("ABS") || text.equalsIgnoreCase("AB") || text.equalsIgnoreCase("ABSENT");
                    BigDecimal score = null;
                    if (!absent) {
                        try {
                            score = cell.getCellType() == CellType.NUMERIC ? BigDecimal.valueOf(cell.getNumericCellValue()) : new BigDecimal(text);
                        } catch (NumberFormatException ex) {
                            errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": \"" + text + "\" is not a mark (use a number or ABS)"));
                            continue;
                        }
                        score = score.setScale(2, RoundingMode.HALF_UP);
                    }
                    if (!changes(stored.get(key(c.getId(), m.getId())), new ScoreEntry(m.getId(), c.getId(), score, absent))) continue;
                    try {
                        checkWindow(w, c);
                        checkStage(o, c, hasCa);
                        checkScore(c, score, absent);
                    } catch (BusinessRuleException ex) {
                        errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": " + ex.getMessage()));
                        continue;
                    }
                    List<String> why = notCleared.get(m.getId());
                    if (c.getCategory() == AssessmentComponent.Category.SE && why != null && !why.isEmpty()) {
                        errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": not cleared for the semester examination ("
                                + String.join("; ", why) + "): leave it blank"));
                        continue;
                    }
                    if (c.getCategory() == AssessmentComponent.Category.SE && score != null && Boolean.FALSE.equals(eligibleNow.get(m.getId()))) {
                        errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": not eligible to sit the examination (leave blank or ABS)"));
                        continue;
                    }
                    entries.add(new ScoreEntry(m.getId(), c.getId(), score, absent));
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessRuleException b) throw b;
            throw new BusinessRuleException("UNREADABLE_FILE", "The file could not be read as an Excel workbook (.xlsx).");
        }
        if (!errors.isEmpty()) return new UploadResult(0, errors);
        if (!entries.isEmpty()) saveScores(id, entries);
        audit.record("MARKS_UPLOADED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "entries", entries.size()));
        return new UploadResult(entries.size(), List.of());
    }

    // ------------------------------------------------------------------ approval route (BP-08 steps 3-5)

    @Transactional
    public OfferingView submit(Long id) {
        ModuleOffering o = require(id);
        requireLecturer(o);
        requireApprovedPlan(o);
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        if (regs.isEmpty()) throw new BusinessRuleException("NO_STUDENTS", "No students are registered for this module");
        if (o.getCaClosedAt() == null && o.getComponents().stream().anyMatch(c -> c.getCategory() == AssessmentComponent.Category.CA)) {
            throw new BusinessRuleException("COURSEWORK_NOT_CLOSED", "Close the coursework of " + o.getModule().getCode()
                    + " first, then enter the semester examination marks");
        }
        recompute(o, null);
        long incomplete = results.findByOfferingId(o.getId()).stream().filter(r -> r.getRemark() == Remark.INCOMPLETE).count();
        if (incomplete > 0) {
            throw new BusinessRuleException("MARKS_INCOMPLETE", incomplete + " student" + (incomplete == 1 ? " has" : "s have")
                    + " missing marks. Enter every mark, or ABS for a student who missed the examination.");
        }
        o.setStatus(ModuleOffering.Status.SUBMITTED);
        o.setSubmittedByName(CurrentUser.name());
        o.setSubmittedAt(OffsetDateTime.now());
        audit.record("RESULTS_SUBMITTED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "students", regs.size()));
        return view(o);
    }

    @Transactional
    public OfferingView hodApprove(Long id) {
        ModuleOffering o = require(id);
        if (o.getStatus() != ModuleOffering.Status.SUBMITTED) throw new BusinessRuleException("WRONG_STAGE", "Only submitted results can be moderated");
        if (!access.moderates(o.getModule())) throw new AccessDeniedException("Only the module's Head of Department approves its results");
        o.setStatus(stages.stages(ApprovalStageService.Flow.MODULE_RESULTS).isEmpty() ? ModuleOffering.Status.BOARD_APPROVED : ModuleOffering.Status.HOD_APPROVED);
        o.setStageNo((short) 0);
        o.setHodByName(CurrentUser.name());
        o.setHodAt(OffsetDateTime.now());
        o.setReturnedNote(null);
        audit.record("RESULTS_HOD_APPROVED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode()));
        return view(o);
    }

    /** The next approval stage after the Head of Department (the Department Board by default), as the institution set them. */
    @Transactional
    public OfferingView boardApprove(Long id) {
        return approveStage(id, null);
    }

    @Transactional
    public OfferingView approveStage(Long id, String note) {
        ModuleOffering o = require(id);
        if (o.getStatus() != ModuleOffering.Status.HOD_APPROVED) {
            throw new BusinessRuleException("WRONG_STAGE", "The Head of Department approves the results before the next stage");
        }
        List<ApprovalStageService.Stage> list = stages.stages(ApprovalStageService.Flow.MODULE_RESULTS);
        if (o.getStageNo() >= list.size()) {
            throw new BusinessRuleException("WRONG_STAGE", "These results have passed every stage");
        }
        ApprovalStageService.Stage stage = list.get(o.getStageNo());
        if (!stages.canAct(stage, o.getModule(), null)) throw new AccessDeniedException("Not in charge of the stage \"" + stage.name() + "\"");
        stages.record(ApprovalStageService.Flow.MODULE_RESULTS, o.getId(), stage, note);
        o.setStageNo((short) (o.getStageNo() + 1));
        if (o.getStageNo() >= list.size()) {
            o.setStatus(ModuleOffering.Status.BOARD_APPROVED);
            o.setBoardByName(CurrentUser.name());
            o.setBoardAt(OffsetDateTime.now());
        }
        audit.record("RESULTS_STAGE_APPROVED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "stage", stage.name()));
        if (o.getStatus() == ModuleOffering.Status.BOARD_APPROVED) {
            audit.record("RESULTS_BOARD_APPROVED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode()));
        }
        return view(o);
    }

    @Transactional
    public OfferingView returnToLecturer(Long id, String note) {
        ModuleOffering o = require(id);
        if (!canReturn(o)) throw new AccessDeniedException("Not allowed to return these results");
        if (results.findByOfferingId(o.getId()).stream().anyMatch(ModuleResult::isLocked)) {
            throw new BusinessRuleException("RESULTS_LOCKED", "These results are confirmed by the Governing Board and can only change by amendment");
        }
        o.setStatus(ModuleOffering.Status.DRAFT);
        o.setStageNo((short) 0);
        o.setReturnedNote(note.trim());
        o.setReturnedByName(CurrentUser.name());
        o.setReturnedAt(OffsetDateTime.now());
        audit.record("RESULTS_RETURNED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "note", note.trim()));
        return view(o);
    }

    /** Whether an offering's results have passed every department stage the institution uses. */
    static boolean departmentApproved(ModuleOffering o) {
        return o.getStatus() == ModuleOffering.Status.BOARD_APPROVED;
    }

    // ------------------------------------------------------------------ computation

    /** Re-grades the given module registrations (all when null) from their scores. Locked results are left alone. */
    void recompute(ModuleOffering o, Collection<Long> only) {
        Map<Long, RegulationSet> byProgramme = new HashMap<>();
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        Map<Long, Map<Long, Grading.Score>> byReg = new HashMap<>();
        for (AssessmentScore s : scores.findByOffering(o.getId())) {
            byReg.computeIfAbsent(s.getModuleRegistrationId(), k -> new HashMap<>()).put(s.getComponent().getId(), new Grading.Score(s.getScore(), s.isAbsent()));
        }
        Map<Long, ModuleResult> existing = results.findByOfferingId(o.getId()).stream()
                .collect(Collectors.toMap(ModuleResult::getModuleRegistrationId, Function.identity()));
        Map<Long, List<String>> notCleared = o.getCaClosedAt() == null ? Map.of() : clearance(o, regs, byReg);
        for (ModuleRegistration m : regs) {
            if (only != null && !only.contains(m.getId())) continue;
            ModuleResult r = existing.get(m.getId());
            if (r != null && r.isLocked()) continue;
            Programme prog = m.getRegistration().getStudent().getProgramme();
            RegulationSet rs = byProgramme.computeIfAbsent(prog.getId(), k -> prog.getAwardFamily() == Programme.AwardFamily.NTA
                    ? regulations.forProgramme(prog, o.getSemester().getAcademicYear()) : o.getRegulationSet());
            Grading.ModuleOutcome out = Grading.module(rs, Grading.rules(rs, o.getModule()), o.getComponents(), byReg.getOrDefault(m.getId(), Map.of()));
            List<String> why = notCleared.get(m.getId());
            if (why != null && !why.isEmpty()) out = notClearedOutcome(rs, o, byReg.getOrDefault(m.getId(), Map.of()), why);
            if (r == null) {
                r = new ModuleResult();
                r.setModuleRegistrationId(m.getId());
                r.setOfferingId(o.getId());
                r.setStudentId(m.getStudentId());
            }
            r.setRegulationSetId(rs.getId());
            r.setCredits(m.getCredits());
            r.setCaTotal(out.caTotal());
            r.setSeTotal(out.seTotal());
            r.setTotal(out.total());
            r.setGrade(out.grade());
            r.setGradePoints(out.points());
            r.setRemark(out.remark());
            r.setFailReason(out.failReason());
            r.setComputedAt(OffsetDateTime.now());
            results.save(r);
        }
    }

    // ------------------------------------------------------------------ view

    OfferingView view(ModuleOffering o) {
        RegulationSet rs = o.getRegulationSet();
        Grading.Rules rules = Grading.rules(rs, o.getModule());
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        Map<Long, Map<Long, ScoreCell>> cells = new HashMap<>();
        for (AssessmentScore s : scores.findByOffering(o.getId())) {
            cells.computeIfAbsent(s.getModuleRegistrationId(), k -> new LinkedHashMap<>()).put(s.getComponent().getId(), new ScoreCell(s.getScore(), s.isAbsent()));
        }
        Map<Long, ModuleResult> res = results.findByOfferingId(o.getId()).stream()
                .collect(Collectors.toMap(ModuleResult::getModuleRegistrationId, Function.identity()));
        List<StudentRow> rows = new ArrayList<>();
        List<String> passFlags = new ArrayList<>();
        Map<Long, Boolean> eligible = eligibleByRegistration(o);
        Map<Long, Map<Long, Grading.Score>> byReg = new HashMap<>();
        cells.forEach((reg, m) -> m.forEach((cid, cell) -> byReg.computeIfAbsent(reg, k -> new HashMap<>()).put(cid, new Grading.Score(cell.score(), cell.absent()))));
        boolean hasCa = o.getComponents().stream().anyMatch(c -> c.getCategory() == AssessmentComponent.Category.CA);
        Map<Long, List<String>> caWhy = hasCa ? clearance(o, regs, byReg) : Map.of();
        int caComplete = 0, caCleared = 0;
        for (ModuleRegistration m : regs) {
            Student s = m.getRegistration().getStudent();
            ModuleResult r = res.get(m.getId());
            List<String> why = caWhy.getOrDefault(m.getId(), List.of());
            if (hasCa && why.stream().noneMatch(x -> x.startsWith("Coursework marks missing"))) caComplete++;
            if (hasCa && why.isEmpty()) caCleared++;
            Boolean el = eligible.get(m.getId());
            String reason = r == null ? "Marks missing" : r.getFailReason();
            if (Boolean.FALSE.equals(el) && (r == null || r.getRemark() == Remark.INCOMPLETE)) reason = "Not eligible to sit the examination";
            rows.add(new StudentRow(m.getId(), s.getId(), s.getRegistrationNo(), s.fullName(), s.getProgramme().getCode(), m.getCategory().name(),
                    cells.getOrDefault(m.getId(), Map.of()), r == null ? null : r.getCaTotal(), r == null ? null : r.getSeTotal(),
                    r == null ? null : r.getTotal(), r == null ? null : r.getGrade(), r == null ? null : r.getGradePoints(),
                    r == null ? Remark.INCOMPLETE.name() : r.getRemark().name(), reason, el, hasCa ? why.isEmpty() : null, why));
        }
        Window w = window(o.getSemester());
        // students below a component's minimum pass: they fail the module (b212)
        for (AssessmentComponent c : o.getComponents()) {
            if (c.getPassMark() == null) continue;
            long below = cells.values().stream().map(m -> m.get(c.getId())).filter(x -> x != null && x.score() != null && x.score().compareTo(c.getPassMark()) < 0).count();
            if (below > 0) passFlags.add(below + (below == 1 ? " student is" : " students are") + " below the minimum pass of " + display(c) + " ("
                    + Grading.plain(c.getPassMark()) + " of " + Grading.plain(c.getMaxScore()) + ")");
        }
        List<ApprovalStageService.Stage> stageList = stages.stages(ApprovalStageService.Flow.MODULE_RESULTS);
        boolean lecturer = isMine(o, access.me()) && o.getStatus() == ModuleOffering.Status.DRAFT;
        Map<Long, String> names = staffNames(o.getStaff().stream().map(OfferingStaff::getUserId).collect(Collectors.toSet()));
        boolean approved = o.getPlanStatus() == ModuleOffering.PlanStatus.APPROVED;
        boolean closed = o.getCaClosedAt() != null;
        Permissions can = new Permissions(canEditPlan(o), lecturer && approved && w.caOpen() && !closed, lecturer && approved && w.seOpen() && (closed || !hasCa),
                lecturer && approved && !rows.isEmpty(),
                o.getStatus() == ModuleOffering.Status.SUBMITTED && access.moderates(o.getModule()),
                o.getStatus() == ModuleOffering.Status.HOD_APPROVED && canBoard(o), canReturn(o),
                access.has(Role.INSTITUTION_ADMIN, Role.EXAMINATIONS_OFFICER, Role.DEPUTY_PRINCIPAL_ACADEMIC) || access.moderates(o.getModule()));
        Semester sem = o.getSemester();
        return new OfferingView(o.getId(), sem.getId(), sem.getName(), sem.getAcademicYear().getCode(), o.getModule().getId(), o.getModule().getCode(),
                o.getModule().getTitle(), o.getModule().getCredits(), o.getModule().getDepartment() == null ? null : o.getModule().getDepartment().getName(),
                o.getStatus().name(), people(o, names), rs.getId(), rs.getName(), rules.caWeight(), rules.seWeight(), rules.caPassMark(),
                rules.sePassMark(), RegulationService.bands(rs), sem.getMarksEntryOpens(), sem.getMarksEntryCloses(), w.note(),
                !stageList.isEmpty(),
                o.getComponents().stream().map(c -> new ComponentDto(c.getId(), c.getName(), c.getCategory(), c.getWeight(), c.getMaxScore(),
                        c.getEntryOpens(), c.getEntryCloses(), stageNote(o, w, c, hasCa), c.getPassMark(), approved && isOpen(w, c) && stageOpen(o, c, hasCa), c.getKind(), c.getCode(),
                        c.getPlannedWeek(), c.getGroupMin(), paperOf(c), c.getGroupName())).toList(),
                rows, withFlags(stats(rs, rows), passFlags), o.getSubmittedByName(), o.getSubmittedAt(), o.getHodByName(), o.getHodAt(), o.getBoardByName(), o.getBoardAt(),
                o.getReturnedNote(), o.getReturnedByName(), o.getReturnedAt(), can, stageList,
                o.getStatus() == ModuleOffering.Status.HOD_APPROVED && o.getStageNo() < stageList.size() ? stageList.get(o.getStageNo()).name() : null,
                stages.approvals(ApprovalStageService.Flow.MODULE_RESULTS, o.getId(),
                        o.getStatus() == ModuleOffering.Status.BOARD_APPROVED ? stageList.size() : o.getStatus() == ModuleOffering.Status.HOD_APPROVED ? o.getStageNo() : 0),
                planState(o), new ExamDtos.Coursework(closed, o.getCaClosedByName(), o.getCaClosedAt(), rows.size(), caComplete, caCleared,
                        hasCa && !closed && lecturer && approved && !rows.isEmpty() && caComplete == rows.size(),
                        hasCa && closed && o.getStatus() == ModuleOffering.Status.DRAFT && canReopenCoursework(o), courseworkRules(o)));
    }

    // ------------------------------------------------------------------ coursework stage (b215)

    /**
     * Closes the coursework: every student has every CA mark (or ABS). Coursework marks then stay as they are, and semester examination
     * marks can be entered for the students whose coursework meets the minimum.
     */
    @Transactional
    public OfferingView closeCoursework(Long id) {
        ModuleOffering o = require(id);
        requireLecturer(o);
        requireApprovedPlan(o);
        if (o.getCaClosedAt() != null) throw new BusinessRuleException("COURSEWORK_CLOSED", "The coursework of " + o.getModule().getCode() + " is already closed");
        if (o.getComponents().stream().noneMatch(c -> c.getCategory() == AssessmentComponent.Category.CA)) {
            throw new BusinessRuleException("NO_COURSEWORK", o.getModule().getCode() + " has no coursework to close");
        }
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        if (regs.isEmpty()) throw new BusinessRuleException("NO_STUDENTS", "No students are registered for this module");
        Map<Long, List<String>> why = clearance(o);
        long missing = why.values().stream().filter(l -> l.stream().anyMatch(x -> x.startsWith("Coursework marks missing"))).count();
        if (missing > 0) {
            throw new BusinessRuleException("COURSEWORK_INCOMPLETE", missing + " student" + (missing == 1 ? " has" : "s have")
                    + " coursework marks missing. Enter every coursework mark, or ABS for a student who missed one, then close the coursework.");
        }
        o.setCaClosedAt(OffsetDateTime.now());
        o.setCaClosedByName(CurrentUser.name());
        long cleared = why.values().stream().filter(List::isEmpty).count();
        recompute(o, null);
        audit.record("COURSEWORK_CLOSED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "students", regs.size(),
                "cleared", cleared));
        return view(o);
    }

    /** The Head of Department or the Examinations Office opens the coursework again, while no semester examination mark is in. */
    @Transactional
    public OfferingView reopenCoursework(Long id, String note) {
        ModuleOffering o = require(id);
        if (!canReopenCoursework(o)) throw new AccessDeniedException("Only the Head of Department or the Examinations Office reopens coursework");
        if (o.getStatus() != ModuleOffering.Status.DRAFT) {
            throw new BusinessRuleException("RESULTS_SUBMITTED", "These results have been submitted. They can change only if returned.");
        }
        if (o.getCaClosedAt() == null) throw new BusinessRuleException("COURSEWORK_OPEN", "The coursework of " + o.getModule().getCode() + " is open");
        boolean seMarks = scores.findByOffering(o.getId()).stream()
                .anyMatch(x -> x.getComponent().getCategory() == AssessmentComponent.Category.SE && (x.isAbsent() || x.getScore() != null));
        if (seMarks) {
            throw new BusinessRuleException("SE_MARKS_ENTERED", "Semester examination marks have been entered, so the coursework can no longer be reopened."
                    + " Remove them first.");
        }
        o.setCaClosedAt(null);
        o.setCaClosedByName(null);
        recompute(o, null);
        audit.record("COURSEWORK_REOPENED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(),
                "note", note == null ? "" : note.trim()));
        return view(o);
    }

    private boolean canReopenCoursework(ModuleOffering o) {
        return access.moderates(o.getModule()) || access.has(Role.EXAMINATIONS_OFFICER, Role.INSTITUTION_ADMIN);
    }

    /** CA marks change only while the coursework is open; SE marks go in only after it is closed (when the module has coursework). */
    private static void checkStage(ModuleOffering o, AssessmentComponent c, boolean hasCa) {
        if (c.getCategory() == AssessmentComponent.Category.CA && o.getCaClosedAt() != null) {
            throw new BusinessRuleException("COURSEWORK_CLOSED", "The coursework of " + o.getModule().getCode() + " is closed, so "
                    + display(c) + " marks can no longer change. Ask the Head of Department to reopen it.");
        }
        if (c.getCategory() == AssessmentComponent.Category.SE && hasCa && o.getCaClosedAt() == null) {
            throw new BusinessRuleException("COURSEWORK_NOT_CLOSED", "Close the coursework of " + o.getModule().getCode()
                    + " first: semester examination marks go in after it, for the students it clears");
        }
    }

    private static boolean stageOpen(ModuleOffering o, AssessmentComponent c, boolean hasCa) {
        return c.getCategory() == AssessmentComponent.Category.CA ? o.getCaClosedAt() == null : !hasCa || o.getCaClosedAt() != null;
    }

    private static String stageNote(ModuleOffering o, Window w, AssessmentComponent c, boolean hasCa) {
        if (c.getCategory() == AssessmentComponent.Category.CA && o.getCaClosedAt() != null) return "Coursework closed";
        if (c.getCategory() == AssessmentComponent.Category.SE && hasCa && o.getCaClosedAt() == null) return "Opens when the coursework is closed";
        return componentNote(w, c);
    }

    private static String cap(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    private static boolean changes(AssessmentScore s, ScoreEntry e) {
        if (s == null) return e.absent() || e.score() != null;
        if (s.isAbsent() != e.absent()) return true;
        if (e.absent()) return false;
        if (s.getScore() == null || e.score() == null) return s.getScore() != e.score();
        return s.getScore().compareTo(e.score()) != 0;
    }

    /** Per student: why their coursework does not clear them for the semester examination (empty list when it does). */
    Map<Long, List<String>> clearance(ModuleOffering o) {
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), APPROVED);
        Map<Long, Map<Long, Grading.Score>> byReg = new HashMap<>();
        for (AssessmentScore s : scores.findByOffering(o.getId())) {
            byReg.computeIfAbsent(s.getModuleRegistrationId(), k -> new HashMap<>()).put(s.getComponent().getId(), new Grading.Score(s.getScore(), s.isAbsent()));
        }
        return clearance(o, regs, byReg);
    }

    /**
     * b232: per module registration, why the student has not passed all coursework, without counting exemptions (the eligibility list
     * records those itself). Empty list when passed.
     */
    public Map<Long, List<String>> courseworkNotPassed(ModuleOffering o, List<ModuleRegistration> regs) {
        Map<Long, Map<Long, Grading.Score>> byReg = new HashMap<>();
        for (AssessmentScore s : scores.findByOffering(o.getId())) {
            byReg.computeIfAbsent(s.getModuleRegistrationId(), k -> new HashMap<>()).put(s.getComponent().getId(), new Grading.Score(s.getScore(), s.isAbsent()));
        }
        return clearance(o, regs, byReg, false);
    }

    private Map<Long, List<String>> clearance(ModuleOffering o, List<ModuleRegistration> regs, Map<Long, Map<Long, Grading.Score>> byReg) {
        return clearance(o, regs, byReg, true);
    }

    private Map<Long, List<String>> clearance(ModuleOffering o, List<ModuleRegistration> regs, Map<Long, Map<Long, Grading.Score>> byReg,
                                              boolean honourExemptions) {
        List<AssessmentComponent> ca = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.CA).toList();
        Map<Long, List<String>> out = new HashMap<>();
        if (ca.isEmpty()) return out;
        EligibilityRuleBook book = regulations.ruleBook();
        Set<Long> exempted = !honourExemptions ? Set.of() : eligibility.findByOfferingId(o.getId()).stream().filter(e -> e.isExempted() && e.isEligible())
                .map(e -> e.getModuleRegistrationId()).collect(Collectors.toSet());
        Map<Long, BigDecimal> passMarks = new HashMap<>();
        for (ModuleRegistration m : regs) {
            Programme prog = m.getRegistration().getStudent().getProgramme();
            // the CA pass mark of the student's regulations (as their result is graded), on the module's weights
            BigDecimal caPass = passMarks.computeIfAbsent(prog.getId(), k -> Grading.rules(prog.getAwardFamily() == Programme.AwardFamily.NTA
                    ? regulations.forProgramme(prog, o.getSemester().getAcademicYear()) : o.getRegulationSet(), o.getModule()).caPassMark());
            List<String> why = CourseworkClearance.reasons(ca, byReg.getOrDefault(m.getId(), Map.of()), book.of(m.getRegistration().getStudent()), caPass);
            // an exemption granted on the eligibility list clears the student, once every coursework mark is in
            if (exempted.contains(m.getId()) && why.stream().noneMatch(x -> x.startsWith("Coursework marks missing"))) why = List.of();
            out.put(m.getId(), why);
        }
        return out;
    }

    /** The rules the coursework is cleared by, in words, for the marks page. */
    private List<String> courseworkRules(ModuleOffering o) {
        EligibilityRuleBook book = regulations.ruleBook();
        List<String> out = new ArrayList<>();
        out.add("Every coursework item marked (ABS for a student who missed one)");
        EligibilityRuleBook.Rule r = book.college();
        out.add("A student who missed a coursework item is not cleared");
        Grading.Rules rules = Grading.rules(o.getRegulationSet(), o.getModule());
        out.add("Coursework total of at least the pass mark (" + Grading.plain(rules.caPassMark()) + " of " + Grading.plain(rules.caWeight()) + ")");
        out.add("Every coursework item at least its minimum pass (ABS counts 0)");
        if (r.caMinPercent() != null && r.caMinPercent().signum() > 0) {
            out.add("Coursework average of at least " + Grading.plain(r.caMinPercent()) + "% in theory, and in practical where the module has it");
        }
        if (!book.byDepartment().isEmpty()) out.add("Departments with their own rules follow them");
        return out;
    }

    /**
     * A student whose coursework does not clear them sits no semester examination: the module is failed on the coursework alone
     * (examination counted 0), at the lowest grade when the coursework alone would reach a passing one.
     */
    private static Grading.ModuleOutcome notClearedOutcome(RegulationSet rs, ModuleOffering o, Map<Long, Grading.Score> scores, List<String> why) {
        Map<Long, Grading.Score> withSe = new HashMap<>(scores);
        for (AssessmentComponent c : o.getComponents()) {
            if (c.getCategory() == AssessmentComponent.Category.SE) withSe.put(c.getId(), new Grading.Score(BigDecimal.ZERO, false));
            else withSe.putIfAbsent(c.getId(), new Grading.Score(null, true));
        }
        Grading.ModuleOutcome out = Grading.module(rs, Grading.rules(rs, o.getModule()), o.getComponents(), withSe);
        String grade = out.grade();
        BigDecimal points = out.points();
        GradeBand lowest = rs.getGradeBands().stream().min(Comparator.comparing(GradeBand::getMinMark)).orElse(null);
        boolean passing = rs.getGradeBands().stream().anyMatch(b -> b.getGrade().equals(out.grade()) && b.isPassing());
        if (passing && lowest != null) {
            grade = lowest.getGrade();
            points = lowest.getPoints();
        }
        return new Grading.ModuleOutcome(out.caTotal(), out.seTotal(), out.total(), grade, points, Remark.FAIL,
                cap("Not cleared for the semester examination: " + String.join("; ", why), 500));
    }

    /** b213: the plan's approval, what the signed-in person may do with it, and the dates its weeks are counted against. */
    private PlanState planState(ModuleOffering o) {
        ModuleOffering.PlanStatus st = o.getPlanStatus();
        Semester sem = o.getSemester();
        LocalDate examStart = jdbc.queryForList("""
                select min(start_date) from calendar_events where kind = 'EXAMINATIONS' and academic_year_id = ?
                  and (semester_id = ? or semester_id is null) and start_date >= ?""", LocalDate.class,
                sem.getAcademicYear().getId(), sem.getId(), sem.getStartDate()).stream().filter(Objects::nonNull).findFirst().orElse(null);
        return new PlanState(st.name(), o.getPlanSubmittedByName(), o.getPlanSubmittedAt(), o.getPlanDecidedByName(), o.getPlanDecidedAt(), o.getPlanNote(),
                canEditPlan(o) && (st == ModuleOffering.PlanStatus.DRAFT || st == ModuleOffering.PlanStatus.RETURNED) && !o.getComponents().isEmpty(),
                canDecidePlan(o) && st == ModuleOffering.PlanStatus.SUBMITTED, sem.getStartDate(), examStart, o.getModule().getNtaLevel());
    }

    private static Stats withFlags(Stats s, List<String> more) {
        if (more.isEmpty()) return s;
        List<String> flags = new ArrayList<>(s.flags());
        flags.addAll(more);
        return new Stats(s.students(), s.graded(), s.passed(), s.passRate(), s.mean(), s.distribution(), flags);
    }

    /** b203: whether marks can be entered for this item today (its own window, else the semester's). */
    static boolean isOpen(Window w, AssessmentComponent c) {
        if (c.getEntryOpens() != null || c.getEntryCloses() != null) return componentOpen(c);
        return c.getCategory() == AssessmentComponent.Category.CA ? w.caOpen() : w.seOpen();
    }

    /** Grade distribution and the flags a moderator should look at (BP-08 step 4). */
    static Stats stats(RegulationSet rs, List<StudentRow> rows) {
        Map<String, Integer> dist = new LinkedHashMap<>();
        rs.getGradeBands().stream().sorted(Comparator.comparing(GradeBand::getMinMark).reversed()).forEach(b -> dist.put(b.getGrade(), 0));
        List<StudentRow> graded = rows.stream().filter(r -> r.total() != null).toList();
        graded.forEach(r -> dist.merge(r.grade(), 1, Integer::sum));
        int passed = (int) rows.stream().filter(r -> Remark.PASS.name().equals(r.remark())).count();
        BigDecimal mean = graded.isEmpty() ? null : graded.stream().map(StudentRow::total).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(graded.size()), 1, RoundingMode.HALF_UP);
        BigDecimal passRate = graded.isEmpty() ? null : BigDecimal.valueOf(passed * 100L).divide(BigDecimal.valueOf(graded.size()), 1, RoundingMode.HALF_UP);
        List<String> flags = new ArrayList<>();
        long missing = rows.stream().filter(r -> Remark.INCOMPLETE.name().equals(r.remark())).count();
        long absent = rows.stream().filter(r -> Remark.ABSENT.name().equals(r.remark())).count();
        if (missing > 0) flags.add(missing + " of " + rows.size() + " students still have missing marks");
        if (absent > 0) flags.add(absent + " absent from the semester examination (special examination)");
        if (graded.size() >= 5) {
            if (passRate.compareTo(new BigDecimal("60")) < 0) flags.add("Low pass rate: " + Grading.plain(passRate) + "% passed");
            if (mean.compareTo(new BigDecimal("85")) > 0) flags.add("Unusually high average mark (" + Grading.plain(mean) + ")");
            if (graded.stream().map(StudentRow::total).distinct().count() == 1) flags.add("Every student has the same total");
            int passMin = rs.getGradeBands().stream().filter(GradeBand::isPassing).mapToInt(GradeBand::getMinMark).min().orElse(50);
            long atPass = graded.stream().filter(r -> r.total().intValue() == passMin).count();
            if (atPass >= 3 && atPass * 100 / graded.size() >= 15) flags.add(atPass + " students have exactly the pass mark of " + passMin);
            BigDecimal caAvg = percent(graded.stream().map(StudentRow::caTotal).toList(), rs.getCaWeight());
            BigDecimal seAvg = percent(graded.stream().map(StudentRow::seTotal).toList(), rs.getSeWeight());
            if (caAvg != null && seAvg != null && caAvg.subtract(seAvg).abs().compareTo(new BigDecimal("30")) > 0) {
                flags.add("Coursework and examination differ widely: CA average " + Grading.plain(caAvg) + "%, SE average " + Grading.plain(seAvg) + "%");
            }
        }
        return new Stats(rows.size(), graded.size(), passed, passRate, mean, dist, flags);
    }

    private static BigDecimal percent(List<BigDecimal> values, BigDecimal weight) {
        if (values.isEmpty() || weight.signum() == 0) return null;
        BigDecimal sum = values.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.multiply(new BigDecimal("100")).divide(weight.multiply(BigDecimal.valueOf(values.size())), 1, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ marks entry window (FR-EXM-02)

    record Window(boolean caOpen, boolean seOpen, String note) {
    }

    static Window window(Semester s) {
        LocalDate today = LocalDate.now(ZONE);
        boolean closed = s.getMarksEntryCloses() != null && today.isAfter(s.getMarksEntryCloses());
        boolean seOpen = !closed && s.getMarksEntryOpens() != null && !today.isBefore(s.getMarksEntryOpens());
        String note;
        if (closed) note = "Marks entry closed on " + s.getMarksEntryCloses() + ". Ask the Examinations Officer to extend it.";
        else if (s.getMarksEntryOpens() == null) note = "Coursework marks can be entered. The Examinations Officer has not yet set when examination marks open.";
        else if (!seOpen) note = "Coursework marks can be entered. Examination marks open on " + s.getMarksEntryOpens() + ".";
        else note = "Marks entry is open" + (s.getMarksEntryCloses() == null ? "." : " until " + s.getMarksEntryCloses() + ".");
        return new Window(!closed, seOpen, note);
    }

    private static void checkWindow(Window w, AssessmentComponent c) {
        if (c.getEntryOpens() != null || c.getEntryCloses() != null) {
            // this item has its own window (FR-EXM-02)
            if (!componentOpen(c)) throw new BusinessRuleException("MARKS_ENTRY_CLOSED", componentNote(w, c));
            return;
        }
        if (c.getCategory() == AssessmentComponent.Category.CA && !w.caOpen()) throw new BusinessRuleException("MARKS_ENTRY_CLOSED", w.note());
        if (c.getCategory() == AssessmentComponent.Category.SE && !w.seOpen()) throw new BusinessRuleException("SE_ENTRY_NOT_OPEN", w.note());
    }

    static boolean componentOpen(AssessmentComponent c) {
        LocalDate today = LocalDate.now(ZONE);
        return (c.getEntryOpens() == null || !today.isBefore(c.getEntryOpens())) && (c.getEntryCloses() == null || !today.isAfter(c.getEntryCloses()));
    }

    /** How marks entry stands for one assessment item, in words. */
    static String componentNote(Window w, AssessmentComponent c) {
        if (c.getEntryOpens() == null && c.getEntryCloses() == null) {
            return c.getCategory() == AssessmentComponent.Category.CA ? (w.caOpen() ? "Open" : "Closed") : (w.seOpen() ? "Open" : "Not open yet");
        }
        LocalDate today = LocalDate.now(ZONE);
        if (c.getEntryOpens() != null && today.isBefore(c.getEntryOpens())) return c.getName() + " marks open on " + c.getEntryOpens();
        if (c.getEntryCloses() != null && today.isAfter(c.getEntryCloses())) return c.getName() + " marks closed on " + c.getEntryCloses() + ". Ask the Examinations Officer to extend it.";
        return "Open" + (c.getEntryCloses() == null ? "" : " until " + c.getEntryCloses());
    }

    /** The Examinations Officer sets marks entry for one assessment item, or for every item of that name in the semester (FR-EXM-02). */
    @Transactional
    public int componentWindow(Long semesterId, Long offeringId, Long componentId, String name, LocalDate opens, LocalDate closes) {
        access.require("set marks entry for assessment items", ExamAccess.EXAMS_OFFICE);
        if (opens != null && closes != null && closes.isBefore(opens)) throw new BusinessRuleException("INVALID_DATES", "Marks entry must close after it opens");
        List<AssessmentComponent> targets = new ArrayList<>();
        if (componentId != null) {
            ModuleOffering o = require(offeringId);
            o.getComponents().stream().filter(c -> c.getId().equals(componentId)).findFirst().ifPresent(targets::add);
            if (targets.isEmpty()) throw new NotFoundException("Assessment item", componentId);
        } else {
            if (name == null || name.isBlank()) throw new BusinessRuleException("NAME_REQUIRED", "Name the assessment item, e.g. Test 1");
            offerings.findBySemesterIdOrderByIdAsc(semesterId).forEach(o -> o.getComponents().stream()
                    .filter(c -> c.getName().trim().equalsIgnoreCase(name.trim())).forEach(targets::add));
            if (targets.isEmpty()) throw new BusinessRuleException("NO_SUCH_ITEM", "No module of the semester has an assessment item called " + name.trim());
        }
        targets.forEach(c -> { c.setEntryOpens(opens); c.setEntryCloses(closes); });
        audit.record("COMPONENT_WINDOW_SET", "Semester", semesterId, Map.of("item", componentId != null ? targets.get(0).getName() : name.trim(),
                "modules", targets.size(), "opens", String.valueOf(opens), "closes", String.valueOf(closes)));
        return targets.size();
    }

    private static void checkScore(AssessmentComponent c, BigDecimal score, boolean absent) {
        if (absent && score != null) throw new BusinessRuleException("INVALID_SCORE", "A student marked absent has no score");
        if (score != null && (score.signum() < 0 || score.compareTo(c.getMaxScore()) > 0)) {
            throw new BusinessRuleException("INVALID_SCORE", Grading.plain(score) + " is outside 0–" + Grading.plain(c.getMaxScore()));
        }
    }

    // ------------------------------------------------------------------ access

    /** Eligibility from the latest list (FR-EXM-04); students with no entry have no list yet and may be given marks. */
    private Map<Long, Boolean> eligibleByRegistration(ModuleOffering o) {
        return eligibility.findByOfferingId(o.getId()).stream()
                .collect(Collectors.toMap(e -> e.getModuleRegistrationId(), e -> e.isEligible()));
    }

    private boolean isMine(ModuleOffering o, Long me) {
        return o.getStaff().stream().anyMatch(s -> s.getUserId().equals(me));
    }

    private boolean canEditPlan(ModuleOffering o) {
        return o.getStatus() == ModuleOffering.Status.DRAFT && (isMine(o, access.me()) || access.has(Role.EXAMINATIONS_OFFICER, Role.INSTITUTION_ADMIN)
                || access.moderates(o.getModule()));
    }

    /** Whether the signed-in person can act for the stage these results wait at. */
    private boolean canBoard(ModuleOffering o) {
        if (o.getStatus() != ModuleOffering.Status.HOD_APPROVED) return access.moderates(o.getModule()) || access.has(Role.EXAMINATIONS_OFFICER, Role.INSTITUTION_ADMIN);
        List<ApprovalStageService.Stage> list = stages.stages(ApprovalStageService.Flow.MODULE_RESULTS);
        return o.getStageNo() < list.size() && stages.canAct(list.get(o.getStageNo()), o.getModule(), null);
    }

    private boolean canReturn(ModuleOffering o) {
        return switch (o.getStatus()) {
            case SUBMITTED -> access.moderates(o.getModule());
            case HOD_APPROVED -> canBoard(o);
            case BOARD_APPROVED -> access.has(Role.EXAMINATIONS_OFFICER, Role.INSTITUTION_ADMIN);
            case DRAFT -> false;
        };
    }

    private void requireLecturer(ModuleOffering o) {
        if (!isMine(o, access.me())) throw new AccessDeniedException("Only the module's lecturers enter its marks");
        if (o.getStatus() != ModuleOffering.Status.DRAFT) {
            throw new BusinessRuleException("RESULTS_SUBMITTED", "These results have been submitted. They can change only if returned to you.");
        }
    }

    private void requireRead(ModuleOffering o) {
        if (isMine(o, access.me()) || access.follows(o.getModule())) return;
        throw new AccessDeniedException("Not your module");
    }

    // ------------------------------------------------------------------ helpers

    ModuleOffering require(Long id) {
        return offerings.findById(id).orElseThrow(() -> new NotFoundException("Module offering", id));
    }

    private Map<Long, String> staffNames(Set<Long> ids) {
        return users.findAllById(ids).stream().collect(Collectors.toMap(UserAccount::getId, UserAccount::getFullName));
    }

    private static List<Person> people(ModuleOffering o, Map<Long, String> names) {
        return o.getStaff().stream().map(s -> new Person(s.getUserId(), names.getOrDefault(s.getUserId(), "—")))
                .sorted(Comparator.comparing(Person::fullName)).toList();
    }

    private static AssessmentComponent component(ModuleOffering o, String name, AssessmentComponent.Category cat, BigDecimal weight, int order) {
        AssessmentComponent c = new AssessmentComponent();
        c.setOffering(o);
        c.setName(name);
        c.setCategory(cat);
        c.setWeight(weight);
        c.setMaxScore(HUNDRED);   // b211: every mark is entered out of 100 and weighted (75 x 30% of CA x 40% = 9)
        c.setPassMark(new BigDecimal("50"));   // b211: minimum pass is 50% of the component
        c.setSortOrder((short) order);
        return c;
    }

    private static BigDecimal sum(List<ComponentDto> plan, AssessmentComponent.Category cat) {
        return plan.stream().filter(c -> c.category() == cat).map(ComponentDto::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String key(Long componentId, Long moduleRegistrationId) {
        return componentId + "/" + moduleRegistrationId;
    }

    private static void cell(Row r, int i, String v, CellStyle style) {
        Cell c = r.createCell(i);
        c.setCellValue(v);
        c.setCellStyle(style);
    }

    private static String safeSheetName(String s) {
        String clean = s.replaceAll("[\\\\/*?:\\[\\]]", " ");
        return clean.length() > 31 ? clean.substring(0, 31) : clean;
    }
}
