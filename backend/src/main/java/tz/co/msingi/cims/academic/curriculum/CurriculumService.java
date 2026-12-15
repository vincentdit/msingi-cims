package tz.co.msingi.cims.academic.curriculum;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumModuleRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumModuleView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumSummary;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.ElectiveRuleRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.ModuleRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.ModuleView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.SlotView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.YearCredits;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.CurriculumModuleRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.CurriculumRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.ModuleRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.DepartmentRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The module catalogue and versioned programme curricula (FR-ACA-02/03). A draft is prepared, checked against the
 * programme's duration and elective rules, and approved by someone other than its author; approved versions never change.
 */
@Service
@RequiredArgsConstructor
public class CurriculumService {

    private final ModuleRepository modules;
    private final tz.co.msingi.cims.platform.security.DataScope scope;
    private final CurriculumRepository curricula;
    private final CurriculumModuleRepository curriculumModules;
    private final ProgrammeRepository programmes;
    private final AcademicYearRepository years;
    private final DepartmentRepository departments;
    private final StudentRepository students;
    private final AuditService audit;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    // ------------------------------------------------------------------ modules

    @Transactional(readOnly = true)
    public List<ModuleView> modules() {
        return modules.findAllByOrderByCodeAsc().stream().map(this::view).toList();
    }

    @Transactional
    public ModuleView createModule(ModuleRequest req) {
        String code = req.code().trim().toUpperCase();
        requireOwnDepartment(req.departmentId());
        if (modules.findByCodeIgnoreCase(code).isPresent()) throw new BusinessRuleException("DUPLICATE_CODE", "Module " + code + " already exists");
        Module m = new Module();
        m.setCode(code);
        apply(m, req);
        modules.save(m);
        audit.record("MODULE_CREATED", "Module", m.getId(), Map.of("code", code));
        return view(m);
    }

    @Transactional
    public ModuleView updateModule(Long id, ModuleRequest req) {
        Module m = modules.findById(id).orElseThrow(() -> new NotFoundException("Module", id));
        requireOwnDepartment(m.getDepartment() == null ? null : m.getDepartment().getId());
        requireOwnDepartment(req.departmentId());
        String code = req.code().trim().toUpperCase();
        boolean inApproved = curricula.findAll().stream().filter(c -> c.getStatus() != Curriculum.Status.DRAFT)
                .anyMatch(c -> c.getModules().stream().anyMatch(cm -> cm.getModule().getId().equals(id)));
        if (inApproved && (!code.equals(m.getCode()) || m.getCredits().compareTo(req.credits()) != 0 || m.getAssessmentType() != req.assessmentType())) {
            throw new BusinessRuleException("MODULE_IN_USE",
                    "This module is in an approved curriculum: its code, credits and assessment type cannot change. Create a new module for a revised curriculum.");
        }
        if (!code.equals(m.getCode()) && modules.findByCodeIgnoreCase(code).isPresent()) {
            throw new BusinessRuleException("DUPLICATE_CODE", "Module " + code + " already exists");
        }
        m.setCode(code);
        apply(m, req);
        audit.record("MODULE_UPDATED", "Module", m.getId(), Map.of("code", code));
        return view(m);
    }

    /** A Head of Department or Programme Coordinator limited to part of the institution keeps to their departments' modules. */
    private void requireOwnDepartment(Long departmentId) {
        var mine = scope.current();
        if (mine.all()) return;
        java.util.Set<Long> depts = new java.util.HashSet<>(mine.departmentIds());
        programmes.findAllById(mine.programmeIds()).forEach(p -> { if (p.getDepartment() != null) depts.add(p.getDepartment().getId()); });
        if (departmentId == null || !depts.contains(departmentId)) {
            throw new org.springframework.security.access.AccessDeniedException("Modules can be added or changed only for " + mine.describe() + "'s department");
        }
    }

    private void apply(Module m, ModuleRequest req) {
        m.setTitle(req.title().trim());
        m.setCredits(req.credits());
        m.setNtaLevel(req.ntaLevel());
        m.setAssessmentType(req.assessmentType());
        m.setDepartment(req.departmentId() == null ? null
                : departments.findById(req.departmentId()).orElseThrow(() -> new NotFoundException("Department", req.departmentId())));
        m.setDescription(req.description() == null || req.description().isBlank() ? null : req.description().trim());
        m.setActive(req.active());
        m.setTheoryHours(req.theoryHours());
        m.setPracticalHours(req.practicalHours());
        m.setSoftSkills(Boolean.TRUE.equals(req.softSkills()));
    }

    private ModuleView view(Module m) {
        return new ModuleView(m.getId(), m.getCode(), m.getTitle(), m.getCredits(), m.getNtaLevel(), m.getAssessmentType().name(),
                m.getDepartment() == null ? null : m.getDepartment().getId(), m.getDepartment() == null ? null : m.getDepartment().getName(),
                m.getDescription(), m.isActive(), m.getId() == null ? 0 : curriculumModules.countByModuleId(m.getId()),
                m.hasOwnWeights() ? new CurriculumDtos.ModuleAssessment(m.getCaWeight(), m.getSeWeight(), m.getCaPassMark(), m.getSePassMark(),
                        m.getSeWrittenWeight(), m.getSePracticalWeight()) : null, m.getTheoryHours(), m.getPracticalHours(), m.isSoftSkills());
    }

    // ------------------------------------------------------------------ curricula

    @Transactional(readOnly = true)
    public List<CurriculumSummary> curricula(Long programmeId) {
        var mine = scope.current();
        if (programmeId != null) scope.requireProgramme(programmeId);
        List<Curriculum> list = programmeId == null ? curricula.findAllByOrderByProgrammeIdAscCurriculumVersionDesc()
                : curricula.findByProgrammeIdOrderByCurriculumVersionDesc(programmeId);
        return list.stream().filter(c -> mine.programme(c.getProgramme())).map(c -> new CurriculumSummary(c.getId(), c.getProgramme().getId(), c.getProgramme().getCode(), c.getProgramme().getName(),
                c.getCurriculumVersion(), c.getEffectiveYear().getCode(), c.getStatus().name(), c.getModules().size(),
                c.getModules().stream().map(CurriculumModule::effectiveCredits).reduce(BigDecimal.ZERO, BigDecimal::add), c.getApprovedAt(),
                flags(c))).toList();
    }

    /** The list's flags: what stops approval, then (b306) the years with more credits than the standard, to verify. */
    private List<String> flags(Curriculum c) {
        List<String> out = new ArrayList<>(c.getStatus() == Curriculum.Status.DRAFT ? problems(c) : enforceStandard ? standardProblems(c) : List.of());
        if (c.getStatus() == Curriculum.Status.DRAFT) out.addAll(creditsToVerify(c));
        return out;
    }

    @Transactional(readOnly = true)
    public CurriculumView get(Long id) {
        Curriculum c = require(id);
        scope.requireProgramme(c.getProgramme().getId());
        return view(c);
    }

    @Transactional
    public CurriculumView create(CurriculumRequest req) {
        scope.requireProgramme(req.programmeId());
        Programme p = programmes.findById(req.programmeId()).orElseThrow(() -> new NotFoundException("Programme", req.programmeId()));
        if (curricula.existsByProgrammeIdAndStatus(p.getId(), Curriculum.Status.DRAFT)) {
            throw new BusinessRuleException("DRAFT_EXISTS", "There is already a draft curriculum for " + p.label() + ": continue that one");
        }
        Curriculum c = new Curriculum();
        c.setProgramme(p);
        c.setCurriculumVersion((short) (curricula.findByProgrammeIdOrderByCurriculumVersionDesc(p.getId()).stream()
                .mapToInt(Curriculum::getCurriculumVersion).max().orElse(0) + 1));
        c.setCreatedBy(CurrentUser.id().orElse(null));
        c.setCreatedByName(CurrentUser.name());
        apply(c, req, changeCredits(c, req, false));
        curricula.save(c);
        audit.record("CURRICULUM_CREATED", "Curriculum", c.getId(), Map.of("programme", p.getCode(), "version", c.getCurriculumVersion()));
        return view(c);
    }

    @Transactional
    public CurriculumView update(Long id, CurriculumRequest req) {
        Curriculum c = require(id);
        scope.requireProgramme(c.getProgramme().getId());
        if (c.getStatus() != Curriculum.Status.DRAFT) throw new BusinessRuleException("NOT_A_DRAFT", "Only a draft curriculum can be changed: revise it instead");
        if (!c.getProgramme().getId().equals(req.programmeId())) throw new BusinessRuleException("WRONG_PROGRAMME", "A curriculum cannot move to another programme");
        requireLockedSlotsUnchanged(c, req);
        apply(c, req, changeCredits(c, req, true));
        audit.record("CURRICULUM_UPDATED", "Curriculum", c.getId(), Map.of("modules", c.getModules().size()));
        return view(c);
    }

    /** Approval by the Deputy Principal (Academic) or administrator who did not prepare the draft, once it has no problems. */
    @Transactional
    public CurriculumView approve(Long id) {
        return approve(id, false);
    }

    /** b306: {@code creditsVerified} confirms a year with more credits than the standard was checked against the approved curriculum document. */
    @Transactional
    public CurriculumView approve(Long id, boolean creditsVerified) {
        Curriculum c = require(id);
        if (c.getStatus() != Curriculum.Status.DRAFT) throw new BusinessRuleException("NOT_A_DRAFT", "Only a draft curriculum can be approved");
        if (c.getCreatedBy() != null && c.getCreatedBy().equals(CurrentUser.id().orElse(null))) {
            throw new BusinessRuleException("SEGREGATION_OF_DUTIES", "The person who prepared a curriculum cannot approve it");
        }
        List<String> problems = problems(c);
        if (!problems.isEmpty()) throw new BusinessRuleException("CURRICULUM_INCOMPLETE", String.join("; ", problems));
        List<String> toVerify = creditsToVerify(c);
        if (!toVerify.isEmpty() && !creditsVerified) {
            throw new BusinessRuleException("CREDITS_TO_VERIFY", String.join("; ", toVerify)
                    + ". Check the credits against the NACTVET-approved curriculum document and confirm that you have, then approve.");
        }
        c.setStatus(Curriculum.Status.APPROVED);
        c.setApprovedAt(OffsetDateTime.now());
        c.setApprovedByName(CurrentUser.name());
        Map<String, Object> details = new java.util.LinkedHashMap<>(Map.of("programme", c.getProgramme().getCode(), "version", c.getCurriculumVersion()));
        if (!toVerify.isEmpty()) details.put("creditsVerified", toVerify);
        audit.record("CURRICULUM_APPROVED", "Curriculum", c.getId(), details);
        return view(c);
    }

    /** A new draft version starting from this one; students keep the version they started on. */
    @Transactional
    public CurriculumView revise(Long id) {
        Curriculum src = require(id);
        scope.requireProgramme(src.getProgramme().getId());
        if (src.getStatus() == Curriculum.Status.DRAFT) throw new BusinessRuleException("IS_A_DRAFT", "This is already a draft");
        if (curricula.existsByProgrammeIdAndStatus(src.getProgramme().getId(), Curriculum.Status.DRAFT)) {
            throw new BusinessRuleException("DRAFT_EXISTS", "There is already a draft curriculum for " + src.getProgramme().label());
        }
        CurriculumRequest req = new CurriculumRequest(src.getProgramme().getId(), src.getEffectiveYear().getId(), src.getNotes(),
                src.getModules().stream().map(cm -> new CurriculumModuleRequest(cm.getModule().getId(), cm.getYearOfStudy(), cm.getSemesterNo(),
                        cm.getCategory())).toList(),
                src.getElectiveRules().stream().map(r -> new ElectiveRuleRequest(r.getYearOfStudy(), r.getSemesterNo(), r.getMinElectives(),
                        r.getMaxElectives())).toList());
        return create(req);
    }

    /** b387: a draft that is not wanted (a revision started by mistake, a reading from NACTVET to start again) is discarded. */
    @Transactional
    public void discard(Long id) {
        Curriculum c = require(id);
        scope.requireProgramme(c.getProgramme().getId());
        if (c.getStatus() != Curriculum.Status.DRAFT) {
            throw new BusinessRuleException("NOT_A_DRAFT", "Only a draft can be discarded: an approved curriculum is retired instead");
        }
        discardDraft(c);
    }

    /** b387: every draft the user may prepare (of one programme, or of all), discarded at once. */
    @Transactional
    public int discardDrafts(Long programmeId) {
        var mine = scope.current();
        if (programmeId != null) scope.requireProgramme(programmeId);
        List<Curriculum> drafts = (programmeId == null ? curricula.findAllByOrderByProgrammeIdAscCurriculumVersionDesc()
                : curricula.findByProgrammeIdOrderByCurriculumVersionDesc(programmeId)).stream()
                .filter(c -> c.getStatus() == Curriculum.Status.DRAFT && mine.programme(c.getProgramme())).toList();
        drafts.forEach(this::discardDraft);
        return drafts.size();
    }

    private void discardDraft(Curriculum c) {
        Integer used = jdbc.queryForObject("""
                select (select count(*) from students where curriculum_id = ?) + (select count(*) from semester_registrations where curriculum_id = ?)""",
                Integer.class, c.getId(), c.getId());
        if (used != null && used > 0) {
            throw new BusinessRuleException("CURRICULUM_IN_USE", c.getProgramme().label() + " v" + c.getCurriculumVersion() + " is already in use by students");
        }
        audit.record("CURRICULUM_DISCARDED", "Curriculum", c.getId(), Map.of("programme", c.getProgramme().getCode(), "version", c.getCurriculumVersion(),
                "modules", c.getModules().size()));
        curricula.delete(c);
        curricula.flush();
    }

    @Transactional
    public CurriculumView retire(Long id) {
        Curriculum c = require(id);
        if (c.getStatus() != Curriculum.Status.APPROVED) throw new BusinessRuleException("NOT_APPROVED", "Only an approved curriculum can be retired");
        c.setStatus(Curriculum.Status.RETIRED);
        c.setRetiredAt(OffsetDateTime.now());
        audit.record("CURRICULUM_RETIRED", "Curriculum", c.getId(), Map.of("programme", c.getProgramme().getCode(), "version", c.getCurriculumVersion()));
        return view(c);
    }

    /**
     * The curriculum a student follows: the one they started on or, the first time, the newest approved version that applies to
     * students entering in their entry year.
     */
    @Transactional(readOnly = true)
    public Optional<Curriculum> curriculumFor(Student s) {
        if (s.getCurriculumId() != null) return curricula.findById(s.getCurriculumId());
        AcademicYear entry = s.getEntryAcademicYear();
        return curricula.findByProgrammeIdAndStatus(s.getProgramme().getId(), Curriculum.Status.APPROVED).stream()
                .filter(c -> !c.getEffectiveYear().getStartDate().isAfter(entry.getStartDate()))
                .max(Comparator.comparing((Curriculum c) -> c.getEffectiveYear().getStartDate()).thenComparing(Curriculum::getCurriculumVersion));
    }

    // ------------------------------------------------------------------ editing and checks

    private void apply(Curriculum c, CurriculumRequest req, Map<Long, BigDecimal> ownCredits) {
        AcademicYear y = years.findById(req.effectiveYearId()).orElseThrow(() -> new NotFoundException("Academic year", req.effectiveYearId()));
        int semesters = Math.max(1, c.getProgramme().getDurationSemesters());
        Set<Long> seen = new HashSet<>();
        List<CurriculumModule> placed = new ArrayList<>();
        for (CurriculumModuleRequest r : req.modules()) {
            if (!seen.add(r.moduleId())) throw new BusinessRuleException("DUPLICATE_MODULE", "A module can appear only once in a curriculum");
            if (!slotExists(r.yearOfStudy(), r.semesterNo(), semesters)) {
                throw new BusinessRuleException("OUTSIDE_PROGRAMME", "Year " + r.yearOfStudy() + " semester " + r.semesterNo() + " is beyond the programme's "
                        + semesters + " semesters");
            }
            CurriculumModule cm = new CurriculumModule();
            cm.setCurriculum(c);
            cm.setModule(modules.findById(r.moduleId()).orElseThrow(() -> new NotFoundException("Module", r.moduleId())));
            cm.setYearOfStudy(r.yearOfStudy());
            cm.setSemesterNo(r.semesterNo());
            cm.setCategory(r.category());
            cm.setCredits(ownCredits.get(r.moduleId()));
            placed.add(cm);
        }
        Set<String> ruleSlots = new HashSet<>();
        List<ElectiveRule> rules = new ArrayList<>();
        for (ElectiveRuleRequest r : req.electiveRules()) {
            if (!ruleSlots.add(r.yearOfStudy() + "/" + r.semesterNo())) throw new BusinessRuleException("DUPLICATE_RULE", "One elective rule per semester");
            if (r.maxElectives() < r.minElectives()) throw new BusinessRuleException("INVALID_RULE", "The most electives cannot be fewer than the fewest");
            ElectiveRule e = new ElectiveRule();
            e.setCurriculum(c);
            e.setYearOfStudy(r.yearOfStudy());
            e.setSemesterNo(r.semesterNo());
            e.setMinElectives(r.minElectives());
            e.setMaxElectives(r.maxElectives());
            rules.add(e);
        }
        c.setEffectiveYear(y);
        c.setNotes(req.notes() == null || req.notes().isBlank() ? null : req.notes().trim());
        c.getModules().clear();
        c.getElectiveRules().clear();
        // delete the old rows before inserting the new ones: Hibernate inserts first, which trips the unique keys
        if (c.getId() != null) curricula.flush();
        c.getModules().addAll(placed);
        c.getElectiveRules().addAll(rules);
    }

    private static boolean slotExists(int year, int semester, int programmeSemesters) {
        return semester <= 2 && (year - 1) * 2 + semester <= programmeSemesters;
    }

    /**
     * What stops approval: empty semesters, electives without a rule, rules that cannot be met, inactive modules, and (b193) anything
     * against NACTVET's standard: a year of study with more or fewer credits than required, modules without CA/SE weights.
     */
    /**
     * b193: whether NACTVET's credit standard stops approval (on in every deployment; integration tests that build tiny curricula turn it
     * off, and the standard's own test turns it on).
     */
    @org.springframework.beans.factory.annotation.Value("${cims.curriculum.enforce-standard:true}")
    boolean enforceStandard = true;

    List<String> problems(Curriculum c) {
        List<String> out = slots(c).stream().flatMap(s -> s.problems().stream().map(p -> "Year " + s.yearOfStudy() + " semester " + s.semesterNo() + ": " + p))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (enforceStandard) out.addAll(standardProblems(c));
        // b241: a draft (a NACTVET fetch too) keeps every module whose results students already have locked in that semester
        if (c.getId() != null && c.getStatus() == Curriculum.Status.DRAFT) {
            for (CurriculumDtos.SlotLock l : locks(c)) {
                java.util.Set<String> here = c.getModules().stream().filter(cm -> cm.getYearOfStudy() == l.yearOfStudy() && cm.getSemesterNo() == l.semesterNo())
                        .map(cm -> cm.getModule().getCode()).collect(java.util.stream.Collectors.toSet());
                List<String> gone = l.modules().stream().filter(code -> !here.contains(code)).toList();
                if (!gone.isEmpty()) {
                    out.add("Year " + l.yearOfStudy() + " semester " + l.semesterNo() + ": " + l.students() + " student(s) already have locked results in "
                            + String.join(", ", gone) + ": keep " + (gone.size() == 1 ? "it" : "them") + " in this semester");
                }
            }
        }
        return out;
    }

    /** NACTVET's standard for NTA programmes: 120 credits for each year of study (60 a semester), as set by the NACTVET TVET Qualifications Framework. */
    public static final BigDecimal CREDITS_PER_YEAR = BigDecimal.valueOf(120);
    static final BigDecimal CREDITS_PER_SEMESTER = BigDecimal.valueOf(60);

    /**
     * b306: years with more credits than NACTVET's standard. They do not stop approval, but the approver confirms first that the credits were
     * checked against the NACTVET-approved curriculum document. Fewer credits than the standard still stop approval.
     */
    List<String> creditsToVerify(Curriculum c) {
        if (!enforceStandard) return List.of();
        List<String> out = new ArrayList<>();
        for (YearCredits y : yearCredits(c)) {
            if (y.required() == null || y.meetsStandard() || y.most().compareTo(y.required()) < 0 || y.least().compareTo(y.required()) <= 0) continue;
            String has = y.least().compareTo(y.most()) == 0 ? plain(y.least()) : plain(y.least()) + " to " + plain(y.most());
            out.add("Year " + y.yearOfStudy() + ": " + has + " credits, " + plain(y.least().subtract(y.required())) + " more than the "
                    + plain(y.required()) + " NACTVET sets for a year of study");
        }
        return out;
    }

    /** b193: the curriculum against the standard; these stop approval (b306: fewer credits than the standard, not more). */
    static List<String> standardProblems(Curriculum c) {
        List<String> out = new ArrayList<>();
        for (YearCredits y : yearCredits(c)) {
            if (y.required() == null || y.meetsStandard()) continue;
            if (y.least().compareTo(y.required()) > 0) continue; // more than the standard: verified at approval (b306)
            String has = y.least().compareTo(y.most()) == 0 ? plain(y.least()) : plain(y.least()) + " to " + plain(y.most());
            boolean over = y.least().compareTo(y.required()) > 0;
            out.add("Year " + y.yearOfStudy() + ": " + has + " credits, " + (over ? "more" : "fewer") + " than the " + plain(y.required())
                    + " NACTVET requires for a year of study" + (over ? " (" + plain(y.least().subtract(y.required())) + " too many)"
                    : " (" + plain(y.required().subtract(y.most())) + " short)"));
        }
        c.getModules().stream().map(CurriculumModule::getModule).filter(m -> m.getCaWeight() == null || m.getSeWeight() == null).map(Module::getCode)
                .distinct().sorted().forEach(code -> out.add(code + " has no CA/SE weights: set them in the module catalogue"));
        return out;
    }

    /** b193: worth checking, but not stopping approval: an uneven semester, a module at another NTA level, a title twice. */
    static List<String> warnings(Curriculum c) {
        List<String> out = new ArrayList<>();
        if (!nta(c)) return out;
        List<String> lv = NactvetCurriculumImporter.levels(c.getProgramme());
        for (SlotView s : slots(c)) {
            BigDecimal least = s.coreCredits().add(leastElectiveCredits(c, s.yearOfStudy(), s.semesterNo(), s.minElectives()));
            boolean wholeYear = (s.yearOfStudy() - 1) * 2 + 2 <= c.getProgramme().getDurationSemesters();
            if (wholeYear && s.core() + s.electives() > 0 && least.compareTo(CREDITS_PER_SEMESTER) != 0) {
                out.add("Year " + s.yearOfStudy() + " semester " + s.semesterNo() + ": " + plain(least) + " credits (NACTVET semesters are usually "
                        + plain(CREDITS_PER_SEMESTER) + ")");
            }
        }
        for (CurriculumModule cm : c.getModules()) {
            Short level = cm.getModule().getNtaLevel();
            String expected = lv.get(Math.min(cm.getYearOfStudy(), lv.size()) - 1).replaceAll("\\D", "");
            if (level != null && !String.valueOf(level).equals(expected)) {
                out.add(cm.getModule().getCode() + " is an NTA " + level + " module in year " + cm.getYearOfStudy() + " (NTA " + expected + ")");
            }
        }
        Map<String, Long> titles = c.getModules().stream().collect(java.util.stream.Collectors.groupingBy(
                cm -> cm.getModule().getTitle().trim().toLowerCase(java.util.Locale.ROOT), java.util.stream.Collectors.counting()));
        titles.forEach((t, n) -> {
            if (n > 1) out.add("\"" + t + "\" appears " + n + " times");
        });
        return out;
    }

    /** Each year's credits: core, plus the fewest and the most elective credits the elective rules allow. */
    static List<YearCredits> yearCredits(Curriculum c) {
        List<YearCredits> out = new ArrayList<>();
        int semesters = Math.max(1, c.getProgramme().getDurationSemesters());
        int years = (semesters + 1) / 2;
        Map<String, ElectiveRule> rules = new HashMap<>();
        c.getElectiveRules().forEach(r -> rules.put(r.getYearOfStudy() + "/" + r.getSemesterNo(), r));
        for (int y = 1; y <= years; y++) {
            BigDecimal least = BigDecimal.ZERO, most = BigDecimal.ZERO;
            int semsThisYear = Math.min(2, semesters - (y - 1) * 2);
            for (int sem = 1; sem <= semsThisYear; sem++) {
                int yy = y, ss = sem;
                List<CurriculumModule> here = c.getModules().stream().filter(cm -> cm.getYearOfStudy() == yy && cm.getSemesterNo() == ss).toList();
                BigDecimal core = here.stream().filter(cm -> cm.getCategory().compulsory()).map(CurriculumModule::effectiveCredits)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                ElectiveRule rule = rules.get(y + "/" + sem);
                List<BigDecimal> el = here.stream().filter(cm -> cm.getCategory() == CurriculumModule.Category.ELECTIVE).map(CurriculumModule::effectiveCredits)
                        .sorted().toList();
                int min = rule == null ? 0 : Math.min(rule.getMinElectives(), el.size()), max = rule == null ? 0 : Math.min(rule.getMaxElectives(), el.size());
                least = least.add(core).add(el.subList(0, min).stream().reduce(BigDecimal.ZERO, BigDecimal::add));
                most = most.add(core).add(el.subList(el.size() - max, el.size()).stream().reduce(BigDecimal.ZERO, BigDecimal::add));
            }
            BigDecimal required = nta(c) ? CREDITS_PER_YEAR.multiply(BigDecimal.valueOf(semsThisYear)).divide(BigDecimal.valueOf(2)) : null;
            boolean meets = required == null || (least.compareTo(required) <= 0 && most.compareTo(required) >= 0);
            out.add(new YearCredits(y, least, most, required, meets));
        }
        return out;
    }

    private static BigDecimal leastElectiveCredits(Curriculum c, int year, int sem, Short minElectives) {
        if (minElectives == null || minElectives <= 0) return BigDecimal.ZERO;
        return c.getModules().stream().filter(cm -> cm.getYearOfStudy() == year && cm.getSemesterNo() == sem && cm.getCategory() == CurriculumModule.Category.ELECTIVE)
                .map(CurriculumModule::effectiveCredits).sorted().limit(minElectives).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean nta(Curriculum c) {
        return c.getProgramme().getAwardFamily() == tz.co.msingi.cims.academic.domain.Programme.AwardFamily.NTA;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    static List<SlotView> slots(Curriculum c) {
        int semesters = Math.max(1, c.getProgramme().getDurationSemesters());
        Map<String, ElectiveRule> rules = new HashMap<>();
        c.getElectiveRules().forEach(r -> rules.put(r.getYearOfStudy() + "/" + r.getSemesterNo(), r));
        List<SlotView> out = new ArrayList<>();
        for (int i = 1; i <= semesters; i++) {
            short year = (short) ((i + 1) / 2), sem = (short) (i % 2 == 1 ? 1 : 2);
            List<CurriculumModule> here = c.getModules().stream().filter(cm -> cm.getYearOfStudy() == year && cm.getSemesterNo() == sem).toList();
            List<CurriculumModule> core = here.stream().filter(cm -> cm.getCategory().compulsory()).toList();
            long electives = here.size() - core.size();
            ElectiveRule rule = rules.get(year + "/" + sem);
            List<String> problems = new ArrayList<>();
            if (here.isEmpty()) problems.add("no modules");
            if (electives > 0 && rule == null) problems.add("say how many of the " + electives + " electives a student takes");
            if (rule != null && rule.getMaxElectives() > electives) problems.add("up to " + rule.getMaxElectives() + " electives allowed but only " + electives + " offered");
            here.stream().filter(cm -> !cm.getModule().isActive()).forEach(cm -> problems.add(cm.getModule().getCode() + " is inactive"));
            out.add(new SlotView(year, sem, core.stream().map(CurriculumModule::effectiveCredits).reduce(BigDecimal.ZERO, BigDecimal::add),
                    core.size(), (int) electives, rule == null ? null : rule.getMinElectives(), rule == null ? null : rule.getMaxElectives(), problems));
        }
        return out;
    }

    private CurriculumView view(Curriculum c) {
        Long me = CurrentUser.id().orElse(null);
        List<CurriculumModuleView> mods = c.getModules().stream()
                .sorted(Comparator.comparing((CurriculumModule cm) -> cm.getYearOfStudy()).thenComparing(CurriculumModule::getSemesterNo)
                        .thenComparing(CurriculumModule::getCategory).thenComparing(cm -> cm.getModule().getCode()))
                .map(cm -> new CurriculumModuleView(cm.getId(), cm.getModule().getId(), cm.getModule().getCode(), cm.getModule().getTitle(),
                        cm.effectiveCredits(), cm.getModule().getNtaLevel(), cm.getModule().getAssessmentType().name(), cm.getYearOfStudy(),
                        cm.getSemesterNo(), cm.getCategory().name(), cm.getCredits() == null ? null : cm.getModule().getCredits())).toList();
        long onIt = c.getId() == null ? 0 : students.countByCurriculumId(c.getId());
        return new CurriculumView(c.getId(), c.getProgramme().getId(), c.getProgramme().getCode(), c.getProgramme().getName(),
                c.getProgramme().getDurationSemesters(), c.getCurriculumVersion(), c.getEffectiveYear().getId(), c.getEffectiveYear().getCode(),
                c.getStatus().name(), c.getNotes(), c.getCreatedByName(), c.getApprovedAt(), c.getApprovedByName(), c.getRetiredAt(),
                c.getStatus() == Curriculum.Status.DRAFT && !Objects.equals(c.getCreatedBy(), me), onIt, mods,
                c.getElectiveRules().stream().map(r -> new ElectiveRuleRequest(r.getYearOfStudy(), r.getSemesterNo(), r.getMinElectives(),
                        r.getMaxElectives())).toList(), slots(c), c.getStatus() == Curriculum.Status.DRAFT ? problems(c) : enforceStandard ? standardProblems(c) : List.of(),
                warnings(c), yearCredits(c), c.getModules().stream().map(CurriculumModule::effectiveCredits).reduce(BigDecimal.ZERO, BigDecimal::add),
                locks(c), creditsToVerify(c));
    }

    /**
     * b234: the semesters of this curriculum whose modules students already take with results locked: students on this curriculum, or
     * (for a draft) students of the programme who entered from its first intake, registered for that year and semester, with a module
     * whose results have gone beyond the lecturer (submitted, approved by the Head of Department or the Board).
     */
    List<CurriculumDtos.SlotLock> locks(Curriculum c) {
        if (c.getId() == null) return List.of();
        List<CurriculumDtos.SlotLock> out = new ArrayList<>();
        jdbc.query("""
                select sr.year_of_study, se.semester_no, count(distinct sr.student_id), string_agg(distinct m.code, ', ' order by m.code)
                from semester_registrations sr
                join semesters se on se.id = sr.semester_id
                join students s on s.id = sr.student_id
                join academic_years ey on ey.id = s.entry_academic_year_id
                join module_registrations mr on mr.semester_registration_id = sr.id
                join module_offerings o on o.semester_id = sr.semester_id and o.module_id = mr.module_id
                join modules m on m.id = mr.module_id
                where s.programme_id = ? and sr.status in ('SUBMITTED', 'APPROVED') and o.status <> 'DRAFT'
                  and (sr.curriculum_id = ? or ey.start_date >= (select start_date from academic_years where id = ?))
                group by sr.year_of_study, se.semester_no order by 1, 2""", rs -> {
            String mods = rs.getString(4);
            int n = rs.getInt(3);
            out.add(new CurriculumDtos.SlotLock(rs.getShort(1), rs.getShort(2), n, mods == null ? List.of() : List.of(mods.split(", ")),
                    n + " student" + (n == 1 ? "" : "s") + " already take this semester's modules and the results of " + mods
                            + " are locked, so its modules cannot be added, removed or changed"));
        }, c.getProgramme().getId(), c.getId(), c.getEffectiveYear().getId());
        return out;
    }

    /**
     * b299: a draft curriculum is corrected with the credits of its modules (e.g. a NACTVET curriculum that comes short of 120 a year).
     * A module no approved curriculum uses changes in the catalogue, so every draft using it follows. b320: a module an approved (or
     * retired) curriculum uses keeps its catalogue credits, and this curriculum carries its own credits for it instead: NACTVET can give
     * a cross-cutting module (e.g. GST05101) different credits in different programmes. Nothing changes in a semester that is locked.
     * Returns this curriculum's own credits by module (the modules whose credits differ from the catalogue).
     */
    private Map<Long, BigDecimal> changeCredits(Curriculum c, CurriculumRequest req, boolean checkLocks) {
        Map<Long, BigDecimal> before = new HashMap<>();
        c.getModules().stream().filter(cm -> cm.getCredits() != null).forEach(cm -> before.put(cm.getModule().getId(), cm.getCredits()));
        Map<Long, BigDecimal> own = new HashMap<>(before);
        List<CurriculumDtos.SlotLock> locks = checkLocks ? locks(c) : List.of();
        for (CurriculumModuleRequest r : req.modules()) {
            if (r.credits() == null) continue;
            Module m = modules.findById(r.moduleId()).orElseThrow(() -> new NotFoundException("Module", r.moduleId()));
            BigDecimal now = before.getOrDefault(m.getId(), m.getCredits());
            if (now.compareTo(r.credits()) == 0) continue;
            for (CurriculumDtos.SlotLock l : locks) {
                if (l.yearOfStudy() == r.yearOfStudy() && l.semesterNo() == r.semesterNo()) {
                    throw new BusinessRuleException("SEMESTER_LOCKED", m.getCode() + ": year " + l.yearOfStudy() + " semester " + l.semesterNo() + ": " + l.reason());
                }
            }
            boolean inApproved = curricula.findAll().stream().filter(o -> o.getStatus() != Curriculum.Status.DRAFT)
                    .anyMatch(o -> o.getModules().stream().anyMatch(cm -> cm.getModule().getId().equals(m.getId())));
            if (inApproved) {
                if (r.credits().compareTo(m.getCredits()) == 0) own.remove(m.getId());
                else own.put(m.getId(), r.credits());
                if (c.getId() != null) {
                    audit.record("CURRICULUM_MODULE_CREDITS", "Curriculum", c.getId(), Map.of("code", m.getCode(), "from", plain(now),
                            "to", plain(r.credits()), "catalogue", plain(m.getCredits())));
                }
                continue;
            }
            requireOwnDepartment(m.getDepartment() == null ? null : m.getDepartment().getId());
            BigDecimal was = m.getCredits();
            m.setCredits(r.credits());
            own.remove(m.getId());
            audit.record("MODULE_CREDITS_CHANGED", "Module", m.getId(), Map.of("code", m.getCode(), "from", plain(was),
                    "to", plain(r.credits()), "curriculum", c.getId() == null ? "new" : c.getId()));
        }
        return own;
    }

    /** b234: a draft may not change the modules of a locked semester. */
    private void requireLockedSlotsUnchanged(Curriculum c, CurriculumRequest req) {
        List<CurriculumDtos.SlotLock> locks = locks(c);
        if (locks.isEmpty()) return;
        for (CurriculumDtos.SlotLock l : locks) {
            Map<Long, CurriculumModule.Category> before = new HashMap<>(), after = new HashMap<>();
            c.getModules().stream().filter(cm -> cm.getYearOfStudy() == l.yearOfStudy() && cm.getSemesterNo() == l.semesterNo())
                    .forEach(cm -> before.put(cm.getModule().getId(), cm.getCategory()));
            req.modules().stream().filter(r -> r.yearOfStudy() == l.yearOfStudy() && r.semesterNo() == l.semesterNo())
                    .forEach(r -> after.put(r.moduleId(), r.category()));
            String ruleBefore = c.getElectiveRules().stream().filter(r -> r.getYearOfStudy() == l.yearOfStudy() && r.getSemesterNo() == l.semesterNo())
                    .map(r -> r.getMinElectives() + "-" + r.getMaxElectives()).findFirst().orElse("");
            String ruleAfter = req.electiveRules().stream().filter(r -> r.yearOfStudy() == l.yearOfStudy() && r.semesterNo() == l.semesterNo())
                    .map(r -> r.minElectives() + "-" + r.maxElectives()).findFirst().orElse("");
            if (!before.equals(after) || !ruleBefore.equals(ruleAfter)) {
                throw new BusinessRuleException("SEMESTER_LOCKED", "Year " + l.yearOfStudy() + " semester " + l.semesterNo() + ": " + l.reason());
            }
        }
    }

    private Curriculum require(Long id) {
        return curricula.findById(id).orElseThrow(() -> new NotFoundException("Curriculum", id));
    }
}
