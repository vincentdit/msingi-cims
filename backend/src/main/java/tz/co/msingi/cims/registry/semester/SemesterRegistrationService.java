package tz.co.msingi.cims.registry.semester;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.curriculum.Curriculum;
import tz.co.msingi.cims.academic.curriculum.CurriculumModule;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.CurriculumModuleRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.ElectiveRuleRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.SemesterRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumService;
import tz.co.msingi.cims.academic.curriculum.ElectiveRule;
import tz.co.msingi.cims.academic.curriculum.Semester;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.accounts.AccountDtos.Clearance;
import tz.co.msingi.cims.finance.accounts.AccountService;
import tz.co.msingi.cims.finance.fees.ClearanceGate;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.ApproveAllResult;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.LateFee;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.ModuleOption;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.RegisteredModule;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.RegistrationView;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.SemesterInfo;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.SemesterSummary;
import tz.co.msingi.cims.registry.semester.SemesterRegistrationDtos.StudentRegistration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Semester registration (FR-REG-03, BP-05): the student confirms their details and modules (core from the curriculum,
 * electives within its rules) while registration is open, fee clearance is checked, and Registry approves.
 */
@Service
@RequiredArgsConstructor
public class SemesterRegistrationService {

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final SemesterRegistrationRepository registrations;
    private final tz.co.msingi.cims.platform.security.DataScope scope;
    private final SemesterRepository semesters;
    private final CurriculumService curricula;
    private final CurriculumModuleRepository curriculumModules;
    private final ElectiveRuleRepository electiveRules;
    private final StudentRepository students;
    private final AccountService accounts;
    private final Messaging messaging;
    private final AuditService audit;
    private final tz.co.msingi.cims.finance.service.BillingService billing;
    private final tz.co.msingi.cims.health.HealthCoverService health;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    private final tz.co.msingi.cims.registry.progression.ProgressionService progression;
    private final tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.ModuleRepository modules;

    /** Invoice purpose of the late-registration fee (BP-05). */
    public static final String LATE_FEE_PURPOSE = "LATE_REGISTRATION";

    // ------------------------------------------------------------------ student

    /** The signed-in student's registration page. */
    @Transactional(readOnly = true)
    public StudentRegistration mine() {
        Student s = me();
        StudentRegistration r = mine(s);
        boolean open = "OPEN".equals(r.state()) || "LATE".equals(r.state());
        if (!open || r.semester() == null) return r;
        Long yearId = semesters.findById(r.semester().id()).orElseThrow().getAcademicYear().getId();
        return health.coveredForRegistration(s.getId(), yearId) ? r : r.withHealthCoverMissing(true);
    }

    private StudentRegistration mine(Student s) {
        LocalDate today = LocalDate.now(ZONE);
        Semester sem = currentSemester(today);
        List<RegistrationView> history = registrations.findByStudentIdOrderBySubmittedAtDesc(s.getId()).stream().map(this::view).toList();
        if (sem == null) {
            return new StudentRegistration(null, "NO_SEMESTER", "No semester has been set up for registration yet.", s.getYearOfStudy(), null,
                    List.of(), List.of(), 0, 0, null, null, history);
        }
        SemesterInfo info = info(sem, today);
        SemesterRegistration existing = registrations.findByStudentIdAndSemesterId(s.getId(), sem.getId()).orElse(null);
        RegistrationView reg = existing == null ? null : view(existing);
        Clearance clearance = accounts.evaluate(s, ClearanceGate.Gate.REGISTRATION, sem.getAcademicYear());
        if (s.getStatus() != Student.Status.ACTIVE) {
            return new StudentRegistration(info, "NOT_ACTIVE", s.getStatus() == Student.Status.ADMITTED
                    ? "Complete your first registration at Registry (report with your original documents) before registering for a semester."
                    : "Your status (" + s.getStatus().name().toLowerCase() + ") does not allow semester registration. Contact Registry.",
                    s.getYearOfStudy(), null, List.of(), List.of(), 0, 0, clearance, reg, history);
        }
        Curriculum c = curricula.curriculumFor(s).orElse(null);
        if (c == null) {
            return new StudentRegistration(info, "NO_CURRICULUM", "Your programme's curriculum has not been approved yet. Registry will tell you when you can register.",
                    s.getYearOfStudy(), null, List.of(), List.of(), 0, 0, clearance, reg, history);
        }
        // b322: a new academic year: the year of study the student moves to with their confirmed results (applied when they submit)
        var due = existing == null ? progression.due(s, sem) : null;
        if (due != null && due.kind().equals("HELD")) {
            return new StudentRegistration(info, "PROGRESSION_HELD", "Your move to the next year of study is waiting: " + due.reason()
                    + ". Ask the Examinations Office or Registry.", s.getYearOfStudy(), label(c), List.of(), List.of(), 0, 0, clearance, reg, history);
        }
        short year = due != null && due.applies() ? due.toYear() : s.getYearOfStudy();
        List<CurriculumModule> slot = curriculumModules.findByCurriculumIdAndYearOfStudyAndSemesterNo(c.getId(), year, sem.getSemesterNo());
        ElectiveRule rule = electiveRules.findByCurriculumIdAndYearOfStudyAndSemesterNo(c.getId(), year, sem.getSemesterNo()).orElse(null);
        List<ModuleOption> carried = carriedOptions(s, sem, slot);
        Set<Long> chosen = new HashSet<>();
        if (existing != null) existing.getModules().forEach(m -> chosen.add(m.getModule().getId()));
        List<ModuleOption> core = slot.stream().filter(cm -> cm.getCategory().compulsory()).map(cm -> option(cm, true)).toList();
        List<ModuleOption> electives = slot.stream().filter(cm -> cm.getCategory() == CurriculumModule.Category.ELECTIVE)
                .map(cm -> option(cm, chosen.contains(cm.getModule().getId()))).toList();
        Semester.Window w = sem.window(today);
        String state = switch (w) {
            case NOT_OPEN -> "NOT_OPEN";
            case CLOSED -> "CLOSED";
            default -> slot.isEmpty() && carried.isEmpty() ? "NOTHING_TO_REGISTER" : w.name();
        };
        String message = switch (state) {
            case "NOT_OPEN" -> "Registration for " + sem.getName() + " opens on " + sem.getRegistrationOpens() + ".";
            case "CLOSED" -> "Registration for " + sem.getName() + " has closed. Contact Registry if you have not registered.";
            case "LATE" -> "The registration deadline has passed: you can still register until " + sem.getLateRegistrationCloses()
                    + ", and the registration will be marked late" + (sem.getLateRegistrationFee().signum() > 0
                    ? ". A late registration fee of TZS " + tzs(sem.getLateRegistrationFee()) + " will be billed when you submit." : ".");
            case "NOTHING_TO_REGISTER" -> "Your curriculum has no modules for year " + year + " semester " + sem.getSemesterNo() + ".";
            default -> "Registration is open until " + sem.getRegistrationCloses() + "."
                    + (due != null && due.kind().equals("MOVES") ? " You move to year " + due.toYear() + " with this registration." : "")
                    + (due != null && due.kind().equals("REPEATS") ? " You repeat year " + year + "." : "");
        };
        return new StudentRegistration(info, state, message, year, label(c), core, electives, rule == null ? 0 : rule.getMinElectives(),
                rule == null ? 0 : rule.getMaxElectives(), clearance, reg, history).withCarried(carried);
    }

    @Transactional
    public StudentRegistration submit(Long semesterId, List<Long> electiveIds, boolean detailsConfirmed) {
        Student s = me();
        Semester sem = semesters.findById(semesterId).orElseThrow(() -> new NotFoundException("Semester", semesterId));
        LocalDate today = LocalDate.now(ZONE);
        Semester.Window w = sem.window(today);
        if (w == Semester.Window.NOT_OPEN) throw new BusinessRuleException("REGISTRATION_NOT_OPEN", "Registration opens on " + sem.getRegistrationOpens());
        if (w == Semester.Window.CLOSED) throw new BusinessRuleException("REGISTRATION_CLOSED", "Registration for " + sem.getName() + " has closed");
        if (s.getStatus() != Student.Status.ACTIVE) {
            throw new BusinessRuleException("FIRST_REGISTRATION_REQUIRED", "Complete your first registration at Registry before registering for a semester");
        }
        if (!detailsConfirmed) throw new BusinessRuleException("DETAILS_NOT_CONFIRMED", "Confirm that your personal details are correct (or request a correction first)");
        register(s, sem, w, electiveIds, true);
        return mine();
    }

    /** b231: the registration itself, for the student in the portal and for Registry registering students in bulk. */
    private SemesterRegistration register(Student s, Semester sem, Semester.Window w, List<Long> electiveIds, boolean byStudent) {
        Curriculum c = curricula.curriculumFor(s).orElseThrow(() -> new BusinessRuleException("NO_CURRICULUM",
                byStudent ? "Your programme's curriculum has not been approved yet" : "The programme's curriculum has not been approved yet"));
        // b322: in a new academic year the student first moves on with their confirmed results (unless Registry already did it)
        if (registrations.findByStudentIdAndSemesterId(s.getId(), sem.getId()).isEmpty()) {
            var o = progression.applyIfDue(s, sem);
            if (o.kind().equals("HELD")) throw new BusinessRuleException("PROGRESSION_HELD", "The move to the next year of study is waiting: " + o.reason());
        }
        List<CurriculumModule> slot = curriculumModules.findByCurriculumIdAndYearOfStudyAndSemesterNo(c.getId(), s.getYearOfStudy(), sem.getSemesterNo());
        List<ModuleOption> carriedNow = carriedOptions(s, sem, slot);
        if (slot.isEmpty() && carriedNow.isEmpty()) throw new BusinessRuleException("NOTHING_TO_REGISTER", "Your curriculum has no modules for this semester");
        ElectiveRule rule = electiveRules.findByCurriculumIdAndYearOfStudyAndSemesterNo(c.getId(), s.getYearOfStudy(), sem.getSemesterNo()).orElse(null);
        List<CurriculumModule> electives = slot.stream().filter(cm -> cm.getCategory() == CurriculumModule.Category.ELECTIVE).toList();
        if (electiveIds == null) {
            // b231: Registry in bulk: no electives when none are required, all of them when the rule takes them all; otherwise the student chooses
            int need = rule == null ? 0 : rule.getMinElectives();
            if (need == 0) electiveIds = List.of();
            else if (electives.size() == need) electiveIds = electives.stream().map(cm -> cm.getModule().getId()).toList();
            else throw new BusinessRuleException("ELECTIVES_TO_CHOOSE", "Has electives to choose: the student chooses them in the portal");
        }
        Set<Long> picked = new HashSet<>(electiveIds);
        Set<Long> offered = new HashSet<>();
        electives.forEach(cm -> offered.add(cm.getModule().getId()));
        if (!offered.containsAll(picked)) throw new BusinessRuleException("NOT_AN_ELECTIVE", "Choose electives only from those offered for this semester");
        int min = rule == null ? 0 : rule.getMinElectives(), max = rule == null ? 0 : rule.getMaxElectives();
        if (picked.size() < min || picked.size() > max) {
            throw new BusinessRuleException("ELECTIVE_COUNT", min == max ? "Choose exactly " + min + " elective(s)" : "Choose between " + min + " and " + max + " electives");
        }
        Clearance clearance = accounts.evaluate(s, ClearanceGate.Gate.REGISTRATION, sem.getAcademicYear());
        if (clearance.enabled() && !clearance.cleared()) throw new BusinessRuleException("FINANCIAL_CLEARANCE_REQUIRED", clearance.reason());
        if (!health.coveredForRegistration(s.getId(), sem.getAcademicYear().getId())) {
            throw new BusinessRuleException("HEALTH_COVER_REQUIRED", "Health insurance is needed before semester registration: give your NHIF card number, "
                    + "or ask to be registered with NHIF through the institution and pay the contribution (Health insurance in the student portal).");
        }

        SemesterRegistration r = registrations.findByStudentIdAndSemesterId(s.getId(), sem.getId()).orElse(null);
        if (r != null && r.getStatus() == SemesterRegistration.Status.APPROVED) {
            throw new BusinessRuleException("ALREADY_APPROVED", byStudent ? "Your registration for " + sem.getName() + " is already approved. Ask Registry to change modules."
                    : "Already approved");
        }
        if (r == null) {
            r = new SemesterRegistration();
            r.setStudent(s);
            r.setSemester(sem);
        }
        if (s.getCurriculumId() == null) s.setCurriculumId(c.getId()); // the student keeps this curriculum version
        r.setCurriculum(c);
        r.setYearOfStudy(s.getYearOfStudy());
        r.setStatus(SemesterRegistration.Status.SUBMITTED);
        r.setLate(w == Semester.Window.LATE);
        r.setClearance(snapshot(clearance));
        r.setDetailsConfirmed(byStudent);   // b231: Registry registering does not confirm the student's details for them
        r.setSubmittedAt(OffsetDateTime.now());
        r.setSubmittedByName(CurrentUser.name());
        r.setDecidedAt(null);
        r.setDecidedByName(null);
        r.setDecisionNote(null);
        r.getModules().clear();
        if (r.getId() != null) registrations.flush(); // delete before re-inserting the same modules
        BigDecimal total = BigDecimal.ZERO;
        for (CurriculumModule cm : slot) {
            if (cm.getCategory() == CurriculumModule.Category.ELECTIVE && !picked.contains(cm.getModule().getId())) continue;
            ModuleRegistration m = new ModuleRegistration();
            m.setRegistration(r);
            m.setStudentId(s.getId());
            m.setModule(cm.getModule());
            m.setCategory(cm.getCategory());
            m.setCredits(cm.effectiveCredits());
            r.getModules().add(m);
            total = total.add(m.getCredits());
        }
        // b322: modules carried over from an earlier year, taken again in this semester
        for (ModuleOption co : carriedNow) {
            ModuleRegistration m = new ModuleRegistration();
            m.setRegistration(r);
            m.setStudentId(s.getId());
            m.setModule(modules.findById(co.moduleId()).orElseThrow());
            m.setCategory(CurriculumModule.Category.valueOf(co.category()));
            m.setAttempt(ModuleRegistration.Attempt.CARRY_OVER);
            m.setCredits(co.credits());
            r.getModules().add(m);
            total = total.add(m.getCredits());
        }
        r.setTotalCredits(total);
        registrations.save(r);
        if (r.isLate() && sem.getLateRegistrationFee().signum() > 0 && r.getLateFeeInvoiceId() == null) billLateFee(r, s, sem);
        audit.record(byStudent ? "SEMESTER_REGISTRATION_SUBMITTED" : "SEMESTER_REGISTRATION_BY_REGISTRY", "SemesterRegistration", r.getId(),
                Map.of("semester", sem.getName(), "modules", r.getModules().size(), "late", r.isLate()));
        return r;
    }

    // ------------------------------------------------------------------ b231: Registry registers students in bulk

    public record BulkRequest(@jakarta.validation.constraints.NotNull Long semesterId, Long programmeId, Integer yearOfStudy, boolean approve) {
    }

    public record Skipped(String registrationNo, String name, String reason) {
    }

    public record BulkResult(int students, int registered, int approved, int skipped, Map<String, Integer> reasons, List<Skipped> skippedStudents) {
    }

    /**
     * Registers the current students (of a programme and year, or all) for the semester with the core modules of their curriculum, as
     * the portal does and with the same checks (curriculum, fees, health insurance); electives only where nothing is left to choose.
     * Each student on their own, so one who cannot be registered does not stop the others; with {@code approve}, each registration is
     * approved at once (fees cleared). Those already approved are left as they are.
     */
    public BulkResult registerAll(BulkRequest req) {
        Semester sem = semesters.findById(req.semesterId()).orElseThrow(() -> new NotFoundException("Semester", req.semesterId()));
        Semester.Window w = sem.window(LocalDate.now(ZONE));
        if (w == Semester.Window.NOT_OPEN) throw new BusinessRuleException("REGISTRATION_NOT_OPEN", "Registration for " + sem.getName() + " opens on " + sem.getRegistrationOpens());
        if (w == Semester.Window.CLOSED) throw new BusinessRuleException("REGISTRATION_CLOSED", "Registration for " + sem.getName() + " has closed");
        if (req.programmeId() != null) scope.requireProgramme(req.programmeId());
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // read in a transaction, so the college's rows are seen (row-level security)
        List<Long> ids = tx.execute(st -> jdbc.queryForList("""
                select s.id from students s join programmes p on p.id = s.programme_id
                where s.status = 'ACTIVE' and (?::bigint is null or s.programme_id = ?) and (?::int is null or s.year_of_study = ?)
                  and not exists (select 1 from semester_registrations r where r.student_id = s.id and r.semester_id = ? and r.status = 'APPROVED')
                order by p.code, s.year_of_study, s.registration_no""", Long.class,
                req.programmeId(), req.programmeId(), req.yearOfStudy(), req.yearOfStudy(), sem.getId()));
        var job = tz.co.msingi.cims.platform.jobs.Job.current();
        int registered = 0, approved = 0, n = 0;
        Map<String, Integer> reasons = new java.util.TreeMap<>();
        List<Skipped> skipped = new ArrayList<>();
        job.at(0, ids.size(), null);
        for (Long id : ids) {
            String[] who = {"", ""};
            try {
                boolean ok = Boolean.TRUE.equals(tx.execute(st -> {
                    Student s = students.findById(id).orElseThrow();
                    Semester se = semesters.findById(req.semesterId()).orElseThrow();   // within this student's transaction
                    who[0] = s.getRegistrationNo();
                    who[1] = s.fullName();
                    try {
                        scope.requireProgramme(s.getProgramme().getId());
                    } catch (org.springframework.security.access.AccessDeniedException e) {
                        throw new BusinessRuleException("OUT_OF_SCOPE", "Not one of your programmes");
                    }
                    Clearance clearance = accounts.evaluate(s, ClearanceGate.Gate.REGISTRATION, se.getAcademicYear());
                    if (clearance.enabled() && !clearance.cleared()) throw new BusinessRuleException("FINANCIAL_CLEARANCE_REQUIRED", clearance.reason());
                    if (!health.coveredForRegistration(s.getId(), se.getAcademicYear().getId())) {
                        throw new BusinessRuleException("HEALTH_COVER_REQUIRED", "No health insurance for the year");
                    }
                    SemesterRegistration r = register(s, se, w, null, false);
                    if (req.approve()) approveOne(r);
                    return req.approve();
                }));
                registered++;
                if (ok) approved++;
            } catch (BusinessRuleException e) {
                String reason = e.getMessage();
                String group = switch (e.getCode()) {
                    case "FINANCIAL_CLEARANCE_REQUIRED" -> "Fees not cleared";
                    case "HEALTH_COVER_REQUIRED" -> "No health insurance";
                    case "NO_CURRICULUM" -> "No approved curriculum";
                    case "NOTHING_TO_REGISTER" -> "No modules in the curriculum for this semester";
                    case "ELECTIVES_TO_CHOOSE" -> "Electives to choose (in the portal)";
                    default -> reason;
                };
                reasons.merge(group, 1, Integer::sum);
                skipped.add(new Skipped(who[0], who[1], reason));
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(SemesterRegistrationService.class).warn("Registering student {} for semester {} failed", id, sem.getId(), e);
                reasons.merge("Could not be registered (an error; Msingi support can see it)", 1, Integer::sum);
                skipped.add(new Skipped(who[0], who[1], "Could not be registered: " + e.getClass().getSimpleName()));
            }
            job.at(++n, ids.size(), who[0] + " " + who[1]);
        }
        audit.record("SEMESTER_REGISTRATIONS_BY_REGISTRY", "Semester", sem.getId(), Map.of("students", ids.size(), "registered", registered,
                "approved", approved, "skipped", ids.size() - registered));
        return new BulkResult(ids.size(), registered, approved, ids.size() - registered, reasons, skipped);
    }

    @Transactional
    public StudentRegistration cancel(Long registrationId) {
        Student s = me();
        SemesterRegistration r = registrations.findById(registrationId).filter(x -> x.getStudent().getId().equals(s.getId()))
                .orElseThrow(() -> new NotFoundException("Registration", registrationId));
        if (r.getStatus() == SemesterRegistration.Status.APPROVED) throw new BusinessRuleException("ALREADY_APPROVED", "An approved registration can only be changed by Registry");
        r.setStatus(SemesterRegistration.Status.CANCELLED);
        // a late fee not yet paid goes with the registration; one paid (even in part) stays, and a waiver or refund is the bursary's decision
        if (r.getLateFeeInvoiceId() != null && billing.cancelIfUnpaid(r.getLateFeeInvoiceId(), "Semester registration cancelled by the student")) {
            r.setLateFeeInvoiceId(null);
        }
        audit.record("SEMESTER_REGISTRATION_CANCELLED", "SemesterRegistration", r.getId(), Map.of());
        return mine();
    }

    /** Bills the late-registration fee once per registration and asks for its control number (sent to the student by SMS). */
    private void billLateFee(SemesterRegistration r, Student s, Semester sem) {
        var inv = billing.createInvoice(new tz.co.msingi.cims.finance.service.BillingService.NewInvoice(
                tz.co.msingi.cims.finance.domain.Invoice.PayerType.STUDENT, s.getId(), s.fullName(), s.getPhone(), s.getEmail(), LATE_FEE_PURPOSE,
                r.getId(), "Late registration fee, " + semesterLabel(sem),
                List.of(new tz.co.msingi.cims.finance.service.BillingService.NewInvoice.Line("LATE_REG", "Late registration, " + semesterLabel(sem),
                        sem.getLateRegistrationFee())), sem.getAcademicYear().getId(), null));
        r.setLateFeeInvoiceId(inv.getId());
        billing.ensureControlNumber(inv.getId());
        audit.record("LATE_REGISTRATION_FEE_BILLED", "SemesterRegistration", r.getId(), Map.of("invoiceNo", inv.getInvoiceNo(),
                "amount", sem.getLateRegistrationFee()));
    }

    private LateFee lateFee(SemesterRegistration r) {
        if (r.getLateFeeInvoiceId() == null) return null;
        var inv = billing.get(r.getLateFeeInvoiceId());
        var cn = inv.isPaid() ? null : billing.currentControlNumber(inv.getId());
        return new LateFee(inv.getId(), inv.getInvoiceNo(), inv.getTotalAmount(), inv.balance(), inv.getStatus().name(),
                cn == null ? null : cn.getControlNo());
    }

    private static String tzs(BigDecimal v) {
        return new java.text.DecimalFormat("#,##0").format(v);
    }

    // ------------------------------------------------------------------ Registry

    @Transactional(readOnly = true)
    public SemesterSummary summary(Long semesterId) {
        Semester sem = semesters.findById(semesterId).orElseThrow(() -> new NotFoundException("Semester", semesterId));
        Map<String, Long> by = new TreeMap<>();
        var mine = scope.current();
        if (mine.all()) {
            for (Object[] row : registrations.countByStatus(semesterId)) by.put(((SemesterRegistration.Status) row[0]).name(), (Long) row[1]);
        } else {
            registrations.findBySemesterIdOrderBySubmittedAtAsc(semesterId).stream().filter(r -> mine.student(r.getStudent().getProgramme(), r.getStudent().getCampusId()))
                    .forEach(r -> by.merge(r.getStatus().name(), 1L, Long::sum));
        }
        long active = students.findByStatusIn(EnumSet.of(Student.Status.ACTIVE)).stream().filter(st -> mine.student(st.getProgramme(), st.getCampusId())).count();
        long registered = by.getOrDefault("SUBMITTED", 0L) + by.getOrDefault("APPROVED", 0L);
        return new SemesterSummary(sem.getId(), sem.getName(), sem.window(LocalDate.now(ZONE)).name(), active, Math.max(0, active - registered), by);
    }

    @Transactional(readOnly = true)
    public List<RegistrationView> list(Long semesterId, String status) {
        var mine = scope.current();
        return registrations.findBySemesterIdOrderBySubmittedAtAsc(semesterId).stream()
                .filter(r -> mine.student(r.getStudent().getProgramme(), r.getStudent().getCampusId()))
                .filter(r -> status == null || status.isBlank() || r.getStatus().name().equals(status))
                .sorted(Comparator.comparing((SemesterRegistration r) -> r.getStatus() == SemesterRegistration.Status.SUBMITTED ? 0 : 1)
                        .thenComparing(SemesterRegistration::getSubmittedAt))
                .map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public RegistrationView get(Long id) {
        SemesterRegistration r = require(id);
        scope.requireStudent(r.getStudent().getProgramme().getId(), r.getStudent().getCampusId());
        return view(r);
    }

    /** Approval re-checks fee clearance as it is now. */
    @Transactional
    public RegistrationView approve(Long id) {
        SemesterRegistration r = require(id);
        approveOne(r);
        return view(r);
    }

    /** Approves every submitted registration whose student is cleared; the others are listed with the reason. */
    @Transactional
    public ApproveAllResult approveAll(Long semesterId) {
        int approved = 0;
        List<String> skipped = new ArrayList<>();
        for (SemesterRegistration r : registrations.findBySemesterIdOrderBySubmittedAtAsc(semesterId)) {
            if (r.getStatus() != SemesterRegistration.Status.SUBMITTED) continue;
            try {
                approveOne(r);
                approved++;
            } catch (BusinessRuleException e) {
                skipped.add(r.getStudent().getRegistrationNo() + ": " + e.getMessage());
            }
        }
        audit.record("SEMESTER_REGISTRATIONS_APPROVED", "Semester", semesterId, Map.of("approved", approved, "skipped", skipped.size()));
        return new ApproveAllResult(approved, skipped);
    }

    private void approveOne(SemesterRegistration r) {
        if (r.getStatus() != SemesterRegistration.Status.SUBMITTED) throw new BusinessRuleException("NOT_SUBMITTED", "Only a submitted registration can be approved");
        Clearance c = accounts.evaluate(r.getStudent(), ClearanceGate.Gate.REGISTRATION, r.getSemester().getAcademicYear());
        if (c.enabled() && !c.cleared()) throw new BusinessRuleException("FINANCIAL_CLEARANCE_REQUIRED", c.reason());
        r.setClearance(snapshot(c));
        r.setStatus(SemesterRegistration.Status.APPROVED);
        r.setDecidedAt(OffsetDateTime.now());
        r.setDecidedByName(CurrentUser.name());
        audit.record("SEMESTER_REGISTRATION_APPROVED", "SemesterRegistration", r.getId(), Map.of("student", r.getStudent().getRegistrationNo(),
                "semester", r.getSemester().getName()));
        messaging.event("SEMESTER_REGISTRATION_APPROVED", r.getStudent().getPhone(), Map.of("semester", semesterLabel(r.getSemester()),
                "modules", r.getModules().size()));
    }

    @Transactional
    public RegistrationView reject(Long id, String note) {
        SemesterRegistration r = require(id);
        if (r.getStatus() != SemesterRegistration.Status.SUBMITTED) throw new BusinessRuleException("NOT_SUBMITTED", "Only a submitted registration can be returned");
        r.setStatus(SemesterRegistration.Status.REJECTED);
        r.setDecidedAt(OffsetDateTime.now());
        r.setDecidedByName(CurrentUser.name());
        r.setDecisionNote(note.trim());
        audit.record("SEMESTER_REGISTRATION_REJECTED", "SemesterRegistration", r.getId(), Map.of("note", note.trim()));
        messaging.event("SEMESTER_REGISTRATION_REJECTED", r.getStudent().getPhone(), Map.of("semester", semesterLabel(r.getSemester()), "reason", note.trim()));
        return view(r);
    }

    // ------------------------------------------------------------------ helpers

    /** The semester to register for: one whose registration is open (or late), else the next to open, else the latest. */
    private Semester currentSemester(LocalDate today) {
        List<Semester> all = semesters.findAllByOrderByStartDateDesc();
        return all.stream().filter(s -> s.window(today) == Semester.Window.OPEN || s.window(today) == Semester.Window.LATE)
                .min(Comparator.comparing(Semester::getRegistrationOpens))
                .or(() -> all.stream().filter(s -> s.window(today) == Semester.Window.NOT_OPEN).min(Comparator.comparing(Semester::getRegistrationOpens)))
                .orElse(all.isEmpty() ? null : all.get(0));
    }

    private static Map<String, Object> snapshot(Clearance c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("gate", c.gate());
        m.put("enabled", c.enabled());
        m.put("cleared", c.cleared());
        m.put("academicYear", c.academicYear());
        if (c.amountNeeded() != null) m.put("amountNeeded", c.amountNeeded());
        if (c.reason() != null) m.put("reason", c.reason());
        m.put("checkedAt", OffsetDateTime.now().toString());
        return m;
    }

    private static SemesterInfo info(Semester s, LocalDate today) {
        return new SemesterInfo(s.getId(), s.getName(), s.getAcademicYear().getCode(), s.getSemesterNo(), s.getStartDate(), s.getEndDate(),
                s.getRegistrationOpens(), s.getRegistrationCloses(), s.getLateRegistrationCloses(), s.window(today).name(), s.getLateRegistrationFee());
    }

    private static String semesterLabel(Semester s) {
        return s.getName() + " " + s.getAcademicYear().getCode();
    }

    /** b322: the modules the student carries over that are taken in this semester (same semester number), not already in its curriculum slot. */
    private List<ModuleOption> carriedOptions(Student s, Semester sem, List<CurriculumModule> slot) {
        Set<Long> inSlot = new HashSet<>();
        slot.forEach(cm -> inSlot.add(cm.getModule().getId()));
        return progression.carried(s.getId()).stream()
                .filter(c -> c.semesterNo() == sem.getSemesterNo() && !inSlot.contains(c.module().moduleId()))
                .map(c -> {
                    var m = modules.findById(c.module().moduleId()).orElseThrow();
                    return new ModuleOption(m.getId(), m.getCode(), m.getTitle(), c.module().credits(), c.module().category(), m.getAssessmentType().name(), true);
                }).toList();
    }

    private static ModuleOption option(CurriculumModule cm, boolean selected) {
        return new ModuleOption(cm.getModule().getId(), cm.getModule().getCode(), cm.getModule().getTitle(), cm.effectiveCredits(),
                cm.getCategory().name(), cm.getModule().getAssessmentType().name(), selected);
    }

    private static String label(Curriculum c) {
        return c.getProgramme().label() + " curriculum, version " + c.getCurriculumVersion() + " (from " + c.getEffectiveYear().getCode() + ")";
    }

    private RegistrationView view(SemesterRegistration r) {
        Student s = r.getStudent();
        return new RegistrationView(r.getId(), s.getId(), s.getRegistrationNo(), s.fullName(), s.getProgramme().getCode(), s.getProgramme().getName(),
                r.getSemester().getId(), semesterLabel(r.getSemester()), r.getYearOfStudy(), r.getStatus().name(), r.isLate(), r.getTotalCredits(),
                r.getClearance(), r.isDetailsConfirmed(), r.getSubmittedAt(), r.getSubmittedByName(), r.getDecidedAt(), r.getDecidedByName(),
                r.getDecisionNote(), label(r.getCurriculum()),
                r.getModules().stream().sorted(Comparator.comparing((ModuleRegistration m) -> m.getCategory()).thenComparing(m -> m.getModule().getCode()))
                        .map(m -> new RegisteredModule(m.getModule().getId(), m.getModule().getCode(), m.getModule().getTitle(), m.getCredits(),
                                m.getCategory().name(), m.getAttempt().name())).toList(), lateFee(r));
    }

    private SemesterRegistration require(Long id) {
        return registrations.findById(id).orElseThrow(() -> new NotFoundException("Registration", id));
    }

    private Student me() {
        return students.findByUserId(CurrentUser.requireId()).orElseThrow(() -> new NotFoundException("No student record is linked to this account"));
    }
}
