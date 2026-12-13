package tz.co.msingi.cims.academic.curriculum;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumModuleRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CurriculumView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.ElectiveRuleRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.CurriculumRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.ModuleRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.DataScope;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * b191: a programme's curriculum entered by hand, module by module, from its NACTVET-approved curriculum document (when NACTVET has
 * not published it). Each module is added, edited, disabled or deleted through a form whose every field is checked here; the modules go
 * into the module catalogue and the programme's draft curriculum, which the Deputy Principal (Academic) approves as usual.
 */
@Service
@RequiredArgsConstructor
public class CurriculumEntryService {

    /** Letters, then digits, as NACTVET codes modules: CDT 04101, GST04102, BTCIT 05201A. */
    static final Pattern CODE = Pattern.compile("^(?=(?:.*[A-Z]){2})(?=(?:.*\\d){3})[A-Z][A-Z0-9 /-]{2,18}[A-Z0-9]$");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final ProgrammeRepository programmes;
    private final AcademicYearRepository years;
    private final ModuleRepository modules;
    private final CurriculumRepository curricula;
    private final CurriculumService curriculumService;
    private final DataScope scope;
    private final AuditService audit;

    public record ModuleInput(Long effectiveYearId, Integer year, Integer semester, String code, String title, BigDecimal credits, String category,
                              BigDecimal caWeight, BigDecimal seWeight, BigDecimal caPassMark, BigDecimal sePassMark) {
    }

    public record EntryModule(Long id, Long moduleId, int year, int semester, String level, String code, String title, BigDecimal credits,
                              String category, BigDecimal caWeight, BigDecimal seWeight, BigDecimal caPassMark, BigDecimal sePassMark, boolean active,
                              boolean fixed) {
    }

    public record SlotTotal(int year, int semester, String level, int core, int electives, BigDecimal coreCredits) {
    }

    public record Entry(Long programmeId, String programme, int years, int semesters, List<String> levels, Long curriculumId, Integer version,
                        String status, Long effectiveYearId, String effectiveYear, List<EntryModule> modules, List<SlotTotal> slots, List<String> problems) {
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public Entry entry(Long programmeId) {
        Programme p = programme(programmeId);
        Optional<Curriculum> draft = draft(programmeId);
        return draft.isPresent() ? entry(p, curriculumService.get(draft.get().getId())) : entry(p, null);
    }

    private Entry entry(Programme p, CurriculumView v) {
        List<String> lv = levels(p);
        List<EntryModule> rows = new ArrayList<>();
        Map<String, SlotTotal> slots = new LinkedHashMap<>();
        for (int i = 1; i <= p.getDurationSemesters(); i++) {
            int y = (i + 1) / 2, sem = i % 2 == 1 ? 1 : 2;
            slots.put(y + "/" + sem, new SlotTotal(y, sem, level(lv, y), 0, 0, BigDecimal.ZERO));
        }
        if (v != null) {
            for (CurriculumDtos.CurriculumModuleView cm : v.modules()) {
                Module m = modules.findById(cm.moduleId()).orElseThrow();
                rows.add(new EntryModule(cm.id(), m.getId(), cm.yearOfStudy(), cm.semesterNo(), level(lv, cm.yearOfStudy()), m.getCode(), m.getTitle(),
                        cm.credits(), cm.category(), m.getCaWeight(), m.getSeWeight(), m.getCaPassMark(), m.getSePassMark(), m.isActive(), fixed(m.getId())));
                SlotTotal t = slots.get(cm.yearOfStudy() + "/" + cm.semesterNo());
                if (t != null) {
                    boolean core = !"ELECTIVE".equals(cm.category());
                    slots.put(cm.yearOfStudy() + "/" + cm.semesterNo(), new SlotTotal(t.year(), t.semester(), t.level(), t.core() + (core ? 1 : 0),
                            t.electives() + (core ? 0 : 1), core ? t.coreCredits().add(cm.credits()) : t.coreCredits()));
                }
            }
        }
        rows.sort(Comparator.comparingInt(EntryModule::year).thenComparingInt(EntryModule::semester).thenComparing(EntryModule::code));
        String shown = p.label();
        return new Entry(p.getId(), shown, Math.max(1, (p.getDurationSemesters() + 1) / 2), p.getDurationSemesters(), lv,
                v == null ? null : v.id(), v == null ? null : (int) v.curriculumVersion(), v == null ? "NONE" : v.status(),
                v == null ? null : v.effectiveYearId(), v == null ? null : v.effectiveYear(), rows, new ArrayList<>(slots.values()),
                v == null ? List.of() : v.problems());
    }

    // ------------------------------------------------------------------ add, edit, disable, delete

    @Transactional
    public Entry add(Long programmeId, ModuleInput in) {
        Programme p = programme(programmeId);
        Clean c = check(p, in);
        CurriculumView draft = draftOrNew(p, in.effectiveYearId());
        if (draft.modules().stream().anyMatch(x -> x.code().equalsIgnoreCase(c.code()))) {
            throw new BusinessRuleException("MODULE_ALREADY_IN", c.code() + " is already in this curriculum: edit it instead");
        }
        Module m = saveModule(p, c, null);
        List<CurriculumModuleRequest> list = requests(draft);
        list.add(new CurriculumModuleRequest(m.getId(), (short) c.year(), (short) c.semester(), c.category(), c.credits()));
        CurriculumView v = curriculumService.update(draft.id(), new CurriculumRequest(p.getId(), draft.effectiveYearId(), draft.notes(), list, rules(draft, list)));
        audit.record("CURRICULUM_MODULE_ENTERED", "Curriculum", v.id(), Map.of("programme", p.getCode(), "module", c.code()));
        return entry(p, fresh(v));
    }

    @Transactional
    public Entry edit(Long programmeId, Long curriculumModuleId, ModuleInput in) {
        Programme p = programme(programmeId);
        CurriculumView draft = requireDraft(p);
        CurriculumDtos.CurriculumModuleView row = row(draft, curriculumModuleId);
        Clean c = check(p, in);
        if (draft.modules().stream().anyMatch(x -> !x.id().equals(curriculumModuleId) && x.code().equalsIgnoreCase(c.code()))) {
            throw new BusinessRuleException("MODULE_ALREADY_IN", c.code() + " is already in this curriculum");
        }
        Module m = saveModule(p, c, row.code().equalsIgnoreCase(c.code()) ? row.moduleId() : null);
        List<CurriculumModuleRequest> list = new ArrayList<>();
        for (CurriculumDtos.CurriculumModuleView x : draft.modules()) {
            list.add(x.id().equals(curriculumModuleId) ? new CurriculumModuleRequest(m.getId(), (short) c.year(), (short) c.semester(), c.category(), c.credits())
                    : new CurriculumModuleRequest(x.moduleId(), x.yearOfStudy(), x.semesterNo(), CurriculumModule.Category.valueOf(x.category())));
        }
        CurriculumView v = curriculumService.update(draft.id(), new CurriculumRequest(p.getId(), draft.effectiveYearId(), draft.notes(), list, rules(draft, list)));
        audit.record("CURRICULUM_MODULE_EDITED", "Curriculum", v.id(), Map.of("programme", p.getCode(), "module", c.code()));
        return entry(p, fresh(v));
    }

    @Transactional
    public Entry delete(Long programmeId, Long curriculumModuleId) {
        Programme p = programme(programmeId);
        CurriculumView draft = requireDraft(p);
        CurriculumDtos.CurriculumModuleView row = row(draft, curriculumModuleId);
        List<CurriculumModuleRequest> list = new ArrayList<>();
        draft.modules().stream().filter(x -> !x.id().equals(curriculumModuleId)).forEach(x -> list.add(
                new CurriculumModuleRequest(x.moduleId(), x.yearOfStudy(), x.semesterNo(), CurriculumModule.Category.valueOf(x.category()))));
        CurriculumView v = curriculumService.update(draft.id(), new CurriculumRequest(p.getId(), draft.effectiveYearId(), draft.notes(), list, rules(draft, list)));
        audit.record("CURRICULUM_MODULE_REMOVED", "Curriculum", v.id(), Map.of("programme", p.getCode(), "module", row.code()));
        return entry(p, fresh(v));
    }

    /** A disabled module stays listed but stops the draft being approved until it is enabled again or deleted from it. */
    @Transactional
    public Entry setActive(Long programmeId, Long curriculumModuleId, boolean active) {
        Programme p = programme(programmeId);
        CurriculumView draft = requireDraft(p);
        CurriculumDtos.CurriculumModuleView row = row(draft, curriculumModuleId);
        Module m = modules.findById(row.moduleId()).orElseThrow();
        if (!active && fixed(m.getId())) {
            throw new BusinessRuleException("MODULE_FIXED", m.getCode() + " is taught under an approved curriculum and cannot be disabled; delete it from this draft instead");
        }
        if (m.isActive() != active) {
            m.setActive(active);
            modules.saveAndFlush(m);
            audit.record(active ? "MODULE_ENABLED" : "MODULE_DISABLED", "Module", m.getId(), Map.of("module", m.getCode(), "programme", p.getCode()));
        }
        return entry(p, curriculumService.get(draft.id()));
    }

    // ------------------------------------------------------------------ the checks

    record Clean(int year, int semester, String code, String title, BigDecimal credits, CurriculumModule.Category category, BigDecimal caWeight,
                 BigDecimal seWeight, BigDecimal caPassMark, BigDecimal sePassMark) {
    }

    /** Every field checked; the first problem is reported with the field it is about. */
    static Clean check(Programme p, ModuleInput in) {
        if (in == null) throw bad("INPUT_MISSING", "Fill in the module's details");
        int years = Math.max(1, (p.getDurationSemesters() + 1) / 2);
        if (in.year() == null || in.year() < 1 || in.year() > years) throw bad("YEAR_INVALID", "Year of study: 1 to " + years + " for this programme");
        if (in.semester() == null || in.semester() < 1 || in.semester() > 2) throw bad("SEMESTER_INVALID", "Semester: 1 or 2");
        if ((in.year() - 1) * 2 + in.semester() > p.getDurationSemesters()) {
            throw bad("SEMESTER_INVALID", "The programme has " + p.getDurationSemesters() + " semesters: year " + in.year() + " semester " + in.semester() + " is beyond it");
        }
        String code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (code.isEmpty()) throw bad("CODE_REQUIRED", "Module code: required");
        if (!CODE.matcher(code).matches()) {
            throw bad("CODE_INVALID", "Module code: 4 to 20 letters and digits (at least 2 letters and 3 digits), as in the curriculum, e.g. CDT 04101");
        }
        String title = in.title() == null ? "" : in.title().trim().replaceAll("\\s+", " ");
        if (title.length() < 3 || title.length() > 200) throw bad("TITLE_INVALID", "Module title: 3 to 200 characters");
        if (title.replaceAll("[^A-Za-z]", "").length() < 3) throw bad("TITLE_INVALID", "Module title: words, as in the curriculum");
        if (title.equalsIgnoreCase(code)) throw bad("TITLE_INVALID", "Module title: the module's name, not its code");
        BigDecimal credits = in.credits();
        if (credits == null) throw bad("CREDITS_REQUIRED", "Credits: required");
        if (credits.compareTo(BigDecimal.valueOf(0.5)) < 0 || credits.compareTo(BigDecimal.valueOf(60)) > 0
                || credits.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() > 0) {
            throw bad("CREDITS_INVALID", "Credits: 0.5 to 60, in steps of 0.5");
        }
        CurriculumModule.Category category;
        try {
            category = CurriculumModule.Category.valueOf(in.category() == null ? "" : in.category().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw bad("CATEGORY_INVALID", "Core, fundamental or elective: choose one");
        }
        BigDecimal ca = in.caWeight(), se = in.seWeight(), caP = in.caPassMark(), seP = in.sePassMark();
        if (ca == null || se == null) throw bad("WEIGHTS_REQUIRED", "CA and SE weights: both required (e.g. 40 and 60)");
        if (ca.signum() < 0 || se.signum() < 0 || ca.compareTo(HUNDRED) > 0 || se.compareTo(HUNDRED) > 0 || ca.scale() > 2 || se.scale() > 2) {
            throw bad("WEIGHTS_INVALID", "CA and SE weights: 0 to 100");
        }
        if (ca.add(se).compareTo(HUNDRED) != 0) throw bad("WEIGHTS_INVALID", "CA and SE weights must add up to 100 (now " + plain(ca.add(se)) + ")");
        if (caP == null || seP == null) throw bad("PASS_MARKS_REQUIRED", "CA and SE pass marks: both required (e.g. 20 and 30)");
        if (caP.signum() < 0 || seP.signum() < 0 || caP.scale() > 2 || seP.scale() > 2) throw bad("PASS_MARKS_INVALID", "Pass marks: 0 or more");
        if (caP.compareTo(ca) > 0) throw bad("PASS_MARKS_INVALID", "CA pass mark: at most the CA weight (" + plain(ca) + ")");
        if (seP.compareTo(se) > 0) throw bad("PASS_MARKS_INVALID", "SE pass mark: at most the SE weight (" + plain(se) + ")");
        if (ca.signum() > 0 && caP.signum() == 0) throw bad("PASS_MARKS_INVALID", "CA pass mark: above 0 when there is coursework");
        if (se.signum() > 0 && seP.signum() == 0) throw bad("PASS_MARKS_INVALID", "SE pass mark: above 0 when there is an examination");
        return new Clean(in.year(), in.semester(), code, title, credits.setScale(1, RoundingMode.UNNECESSARY).stripTrailingZeros(), category, ca, se, caP, seP);
    }

    private Module saveModule(Programme p, Clean c, Long sameModuleId) {
        Optional<Module> existing = modules.findByCodeIgnoreCase(c.code());
        Module m;
        if (existing.isPresent()) {
            m = existing.get();
            // b320: different credits are fine (this curriculum carries its own); the title and weights stay as taught
            if (fixed(m.getId()) && (!m.getTitle().equalsIgnoreCase(c.title())
                    || !same(m.getCaWeight(), c.caWeight()) || !same(m.getSeWeight(), c.seWeight()) || !same(m.getCaPassMark(), c.caPassMark())
                    || !same(m.getSePassMark(), c.sePassMark()))) {
                throw bad("MODULE_FIXED", c.code() + " is taught under an approved curriculum as \"" + m.getTitle()
                        + "\", CA " + plain(m.getCaWeight()) + " / SE " + plain(m.getSeWeight()) + ": enter the same, or give the new module its own code");
            }
        } else {
            m = new Module();
            m.setCode(c.code());
            m.setAssessmentType(Module.AssessmentType.GRADED);
            m.setDescription("Entered by hand from the NACTVET-approved curriculum.");
        }
        m.setTitle(c.title());
        if (existing.isEmpty() || !fixed(m.getId())) m.setCredits(c.credits());
        m.setCaWeight(c.caWeight());
        m.setSeWeight(c.seWeight());
        m.setCaPassMark(c.caPassMark());
        m.setSePassMark(c.sePassMark());
        if (m.getSeWrittenWeight() != null && m.getSePracticalWeight() != null
                && m.getSeWrittenWeight().add(m.getSePracticalWeight()).compareTo(c.seWeight()) != 0) {
            m.setSeWrittenWeight(null);
            m.setSePracticalWeight(null);
        }
        List<String> lv = levels(p);
        String level = level(lv, c.year());
        if (level != null && m.getNtaLevel() == null) m.setNtaLevel(Short.valueOf(level.replaceAll("\\D", "")));
        if (m.getDepartment() == null) m.setDepartment(p.getDepartment());
        m.setActive(true);
        return modules.saveAndFlush(m);
    }

    private boolean fixed(Long moduleId) {
        return curricula.findAll().stream().filter(c -> c.getStatus() != Curriculum.Status.DRAFT)
                .anyMatch(c -> c.getModules().stream().anyMatch(cm -> cm.getModule().getId().equals(moduleId)));
    }

    // ------------------------------------------------------------------ helpers

    private Programme programme(Long id) {
        scope.requireProgramme(id);
        return programmes.findById(id).orElseThrow(() -> new NotFoundException("Programme", id));
    }

    private Optional<Curriculum> draft(Long programmeId) {
        return curricula.findByProgrammeIdOrderByCurriculumVersionDesc(programmeId).stream().filter(c -> c.getStatus() == Curriculum.Status.DRAFT).findFirst();
    }

    private CurriculumView requireDraft(Programme p) {
        return draft(p.getId()).map(c -> curriculumService.get(c.getId()))
                .orElseThrow(() -> bad("NO_DRAFT", p.label() + " has no draft curriculum: add a module first"));
    }

    /** The programme's draft; else a new version of its approved curriculum; else a new curriculum for the chosen year. */
    private CurriculumView draftOrNew(Programme p, Long effectiveYearId) {
        Optional<Curriculum> d = draft(p.getId());
        if (d.isPresent()) return curriculumService.get(d.get().getId());
        Optional<Curriculum> approved = curricula.findByProgrammeIdOrderByCurriculumVersionDesc(p.getId()).stream()
                .filter(c -> c.getStatus() == Curriculum.Status.APPROVED).findFirst();
        if (approved.isPresent()) return curriculumService.revise(approved.get().getId());
        if (effectiveYearId == null || years.findById(effectiveYearId).isEmpty()) {
            throw bad("YEAR_REQUIRED", "Choose the academic year the curriculum is for");
        }
        return curriculumService.create(new CurriculumRequest(p.getId(), effectiveYearId,
                "Entered by hand from the NACTVET-approved curriculum document.", List.of(), List.of()));
    }

    /** The draft as saved, so new rows carry their ids. */
    private CurriculumView fresh(CurriculumView v) {
        curricula.flush();
        return curriculumService.get(v.id());
    }

    private static CurriculumDtos.CurriculumModuleView row(CurriculumView draft, Long id) {
        return draft.modules().stream().filter(x -> x.id().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException("Module in this curriculum", id));
    }

    private static List<CurriculumModuleRequest> requests(CurriculumView v) {
        List<CurriculumModuleRequest> l = new ArrayList<>();
        v.modules().forEach(x -> l.add(new CurriculumModuleRequest(x.moduleId(), x.yearOfStudy(), x.semesterNo(), CurriculumModule.Category.valueOf(x.category()))));
        return l;
    }

    /** The draft's elective rules for the semesters that still have electives. */
    private static List<ElectiveRuleRequest> rules(CurriculumView v, List<CurriculumModuleRequest> list) {
        Set<String> withElectives = new java.util.HashSet<>();
        list.stream().filter(x -> x.category() == CurriculumModule.Category.ELECTIVE).forEach(x -> withElectives.add(x.yearOfStudy() + "/" + x.semesterNo()));
        return v.electiveRules().stream().filter(r -> withElectives.contains(r.yearOfStudy() + "/" + r.semesterNo())).toList();
    }

    private static List<String> levels(Programme p) {
        return p.getAwardFamily() == Programme.AwardFamily.NTA ? NactvetCurriculumImporter.levels(p) : List.of();
    }

    private static String level(List<String> lv, int year) {
        return lv.isEmpty() ? null : lv.get(Math.min(year, lv.size()) - 1);
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String plain(BigDecimal v) {
        return v == null ? "—" : v.stripTrailingZeros().toPlainString();
    }

    private static BusinessRuleException bad(String code, String message) {
        return new BusinessRuleException(code, message);
    }
}
