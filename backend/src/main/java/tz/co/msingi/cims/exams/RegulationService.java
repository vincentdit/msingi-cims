package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ExamDtos.ClassificationDto;
import tz.co.msingi.cims.exams.ExamDtos.GradeBandDto;
import tz.co.msingi.cims.exams.ExamDtos.RegulationRequest;
import tz.co.msingi.cims.exams.ExamDtos.RegulationView;
import tz.co.msingi.cims.exams.ExamDtos.SettingsView;
import tz.co.msingi.cims.exams.ExamRepositories.ExamSettingsRepository;
import tz.co.msingi.cims.exams.ExamRepositories.ModuleOfferingRepository;
import tz.co.msingi.cims.exams.ExamRepositories.ModuleResultRepository;
import tz.co.msingi.cims.exams.ExamRepositories.RegulationSetRepository;
import tz.co.msingi.cims.exams.ExamRepositories.ResultSheetRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Examination regulations per award level (FR-ACA-05), versioned by the academic year they apply from. A set that has been used
 * to compute results cannot change: a new version is made for a later year, so earlier results stay reproducible.
 */
@Service
@RequiredArgsConstructor
public class RegulationService {

    private final RegulationSetRepository sets;
    private final ExamSettingsRepository settings;
    private final ModuleOfferingRepository offerings;
    private final ModuleResultRepository results;
    private final ResultSheetRepository sheets;
    private final AcademicYearRepository years;
    private final AuditService audit;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<RegulationView> list() {
        return sets.findAllByOrderByAwardFamilyAscLevelFromAscIdDesc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public RegulationView get(Long id) {
        return view(require(id));
    }

    @Transactional
    public RegulationView create(RegulationRequest req) {
        RegulationSet rs = new RegulationSet();
        rs.setCreatedByName(CurrentUser.name());
        apply(rs, req);
        sets.save(rs);
        audit.record("REGULATIONS_CREATED", "RegulationSet", rs.getId(), Map.of("name", rs.getName(), "from", rs.getEffectiveYear().getCode()));
        return view(rs);
    }

    @Transactional
    public RegulationView update(Long id, RegulationRequest req) {
        RegulationSet rs = require(id);
        if (inUse(rs)) {
            throw new BusinessRuleException("REGULATIONS_IN_USE",
                    "Marks or results have been recorded under these regulations, so they cannot change. Make a new version for a later academic year.");
        }
        apply(rs, req);
        sets.flush();
        audit.record("REGULATIONS_UPDATED", "RegulationSet", rs.getId(), Map.of("name", rs.getName()));
        return view(rs);
    }

    /**
     * The regulations in force for a programme in an academic year: the latest version covering its level, effective by then. b197: a
     * missing set does not spoil the caller's transaction (setting up offerings skips such modules and carries on).
     */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public RegulationSet forLevel(Programme.AwardFamily family, int level, AcademicYear year) {
        return pick(family, level, year, null).orElseThrow(() -> new BusinessRuleException("NO_REGULATIONS", "No examination regulations cover "
                + family + " level " + level + " for " + year.getCode() + ". Set them up under Examinations › Regulations."));
    }

    /**
     * b200: the regulations a programme's students are graded by in a year: its department's own, when the department has a set covering
     * the level, otherwise the college's.
     */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public RegulationSet forProgramme(Programme p, AcademicYear year) {
        Long dept = p.getDepartment() == null ? null : p.getDepartment().getId();
        return (dept == null ? java.util.Optional.<RegulationSet>empty() : pick(p.getAwardFamily(), p.getAwardLevel(), year, dept))
                .or(() -> pick(p.getAwardFamily(), p.getAwardLevel(), year, null))
                .orElseThrow(() -> new BusinessRuleException("NO_REGULATIONS", "No examination regulations cover " + p.getAwardFamily() + " level "
                        + p.getAwardLevel() + " for " + year.getCode() + (p.getDepartment() == null ? "" : " (" + p.getDepartment().getName() + ")")
                        + ". Set them up under Examinations › Regulations."));
    }

    private java.util.Optional<RegulationSet> pick(Programme.AwardFamily family, int level, AcademicYear year, Long department) {
        return sets.findAllByOrderByAwardFamilyAscLevelFromAscIdDesc().stream()
                .filter(r -> java.util.Objects.equals(r.getDepartmentId(), department))
                .filter(r -> r.covers(family, level) && !r.getEffectiveYear().getStartDate().isAfter(year.getStartDate()))
                .max(Comparator.comparing((RegulationSet r) -> r.getEffectiveYear().getStartDate()));
    }

    @Transactional(readOnly = true)
    public ExamSettings settings() {
        return settings.findFirstByOrderByIdAsc().orElseGet(ExamSettings::new);
    }

    @Transactional
    public SettingsView updateSettings(SettingsView req) {
        ExamSettings s = settings.findFirstByOrderByIdAsc().orElseGet(ExamSettings::new);
        if (req.useDepartmentBoard() != null) s.setUseDepartmentBoard(req.useDepartmentBoard());
        if (req.minAttendancePercent() != null) {
            if (req.minAttendancePercent().signum() < 0 || req.minAttendancePercent().compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new BusinessRuleException("INVALID_THRESHOLD", "The attendance threshold must be between 0 and 100%");
            }
            s.setMinAttendancePercent(req.minAttendancePercent().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        if (req.eligibilityRequiresCa() != null) s.setEligibilityRequiresCa(req.eligibilityRequiresCa());
        if (req.eligibilityRequiresClearance() != null) s.setEligibilityRequiresClearance(req.eligibilityRequiresClearance());
        if (req.attendanceAlertAfterSessions() != null) {
            if (req.attendanceAlertAfterSessions() < 1 || req.attendanceAlertAfterSessions() > 50) {
                throw new BusinessRuleException("INVALID_SETTING", "Warn students after between 1 and 50 sessions");
            }
            s.setAttendanceAlertAfterSessions(req.attendanceAlertAfterSessions().shortValue());
        }
        if (req.appealWindowDays() != null) {
            if (req.appealWindowDays() < 0 || req.appealWindowDays() > 120) {
                throw new BusinessRuleException("INVALID_SETTING", "The appeal period must be between 0 and 120 days");
            }
            s.setAppealWindowDays(req.appealWindowDays().shortValue());
        }
        if (req.appealFee() != null) {
            if (req.appealFee().signum() < 0) throw new BusinessRuleException("INVALID_SETTING", "The appeal fee cannot be negative");
            s.setAppealFee(req.appealFee().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        if (req.caMinPercent() != null) {
            if (req.caMinPercent().signum() < 0 || req.caMinPercent().compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new BusinessRuleException("INVALID_THRESHOLD", "The coursework average must be between 0 and 100%");
            }
            s.setCaMinPercent(req.caMinPercent().signum() == 0 ? null : req.caMinPercent().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        if (req.nvaMaxAttempts() != null) {
            if (req.nvaMaxAttempts() < 1 || req.nvaMaxAttempts() > 6) {
                throw new BusinessRuleException("INVALID_SETTING", "NVA tasks may be assessed between 1 and 6 times");
            }
            s.setNvaMaxAttempts(req.nvaMaxAttempts().shortValue());
        }
        settings.save(s);
        SettingsView out = settingsView(s);
        audit.record("EXAM_SETTINGS_UPDATED", "ExamSettings", s.getId(), Map.of("useDepartmentBoard", out.useDepartmentBoard(),
                "minAttendancePercent", out.minAttendancePercent(), "eligibilityRequiresCa", out.eligibilityRequiresCa(),
                "eligibilityRequiresClearance", out.eligibilityRequiresClearance(), "attendanceAlertAfterSessions", out.attendanceAlertAfterSessions(),
                "appealWindowDays", out.appealWindowDays(), "appealFee", out.appealFee(), "nvaMaxAttempts", out.nvaMaxAttempts(),
                "caMinPercent", out.caMinPercent() == null ? "off" : out.caMinPercent()));
        return out;
    }

    // ------------------------------------------------------------------ eligibility by department (b199)

    /**
     * The college's eligibility rules and those departments set for themselves. b232: every coursework item marked and passed, and the
     * examination fees paid, are always required; only the attendance minimum and the coursework average are set by the college.
     */
    @Transactional(readOnly = true)
    public EligibilityRuleBook ruleBook() {
        ExamSettings s = settings();
        EligibilityRuleBook.Rule college = new EligibilityRuleBook.Rule(null, null, s.getMinAttendancePercent(), s.getAttendanceAlertAfterSessions(),
                true, true, s.getCaMinPercent());
        Map<Long, EligibilityRuleBook.Rule> byDept = new java.util.HashMap<>();
        jdbc.query("""
                select r.department_id, d.name, r.min_attendance_percent, r.attendance_alert_after_sessions, r.requires_ca, r.requires_clearance,
                       r.ca_min_percent
                from exam_eligibility_rules r join departments d on d.id = r.department_id""", rs -> {
            // b208: no value of its own follows the college's; 0 switches it off for the department
            BigDecimal own = rs.getBigDecimal(7);
            BigDecimal caMin = own == null ? college.caMinPercent() : own.signum() == 0 ? null : own;
            byDept.put(rs.getLong(1), new EligibilityRuleBook.Rule(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getInt(4), true, true, caMin));
        });
        return new EligibilityRuleBook(college, byDept);
    }

    public record DepartmentRuleView(Long departmentId, String departmentName, String departmentCode, boolean own, BigDecimal minAttendancePercent,
                                     int attendanceAlertAfterSessions, boolean requiresCa, boolean requiresClearance, String updatedByName,
                                     java.time.OffsetDateTime updatedAt, BigDecimal caMinPercent, boolean caMinFromCollege) {
    }

    /** caMinPercent (b207): the least CA average in the theory component, and the practical one where there is one; null for none. */
    public record DepartmentRuleRequest(BigDecimal minAttendancePercent, Integer attendanceAlertAfterSessions, Boolean requiresCa, Boolean requiresClearance,
                                        BigDecimal caMinPercent) {
        public DepartmentRuleRequest(BigDecimal minAttendancePercent, Integer attendanceAlertAfterSessions, Boolean requiresCa, Boolean requiresClearance) {
            this(minAttendancePercent, attendanceAlertAfterSessions, requiresCa, requiresClearance, null);
        }
    }

    /** Every active department with the rules its students follow: its own, or the college's. */
    @Transactional(readOnly = true)
    public List<DepartmentRuleView> departmentRules() {
        EligibilityRuleBook book = ruleBook();
        return jdbc.query("""
                select d.id, d.name, d.code, r.updated_by_name, r.updated_at, r.ca_min_percent from departments d left join exam_eligibility_rules r on r.department_id = d.id
                where d.active or r.id is not null order by d.name""", (rs, i) -> {
            long id = rs.getLong(1);
            EligibilityRuleBook.Rule r = book.byDepartment().getOrDefault(id, book.college());
            boolean own = book.byDepartment().containsKey(id);
            return new DepartmentRuleView(id, rs.getString(2), rs.getString(3), own, r.minAttendancePercent(), r.attendanceAlertAfterSessions(),
                    r.requiresCa(), r.requiresClearance(), own ? rs.getString(4) : null, own ? rs.getObject(5, java.time.OffsetDateTime.class) : null,
                    r.caMinPercent(), !own || rs.getBigDecimal(6) == null);
        });
    }

    @Transactional
    public List<DepartmentRuleView> saveDepartmentRule(Long departmentId, DepartmentRuleRequest req) {
        String name = jdbc.queryForList("select name from departments where id = ?", String.class, departmentId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Department", departmentId));
        if (req.minAttendancePercent() == null || req.minAttendancePercent().signum() < 0 || req.minAttendancePercent().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new BusinessRuleException("INVALID_THRESHOLD", "The attendance threshold must be between 0 and 100%");
        }
        if (req.attendanceAlertAfterSessions() == null || req.attendanceAlertAfterSessions() < 1 || req.attendanceAlertAfterSessions() > 50) {
            throw new BusinessRuleException("INVALID_SETTING", "Warn students after between 1 and 50 sessions");
        }
        if (req.requiresCa() == null || req.requiresClearance() == null) throw new BusinessRuleException("INVALID_SETTING", "Say whether coursework and fees clearance are needed");
        if (req.caMinPercent() != null && (req.caMinPercent().signum() < 0 || req.caMinPercent().compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new BusinessRuleException("INVALID_THRESHOLD", "The coursework average must be between 0 and 100%");
        }
        BigDecimal pct = req.minAttendancePercent().setScale(2, java.math.RoundingMode.HALF_UP);
        jdbc.update("""
                insert into exam_eligibility_rules (tenant_id, department_id, min_attendance_percent, attendance_alert_after_sessions, requires_ca,
                                                    requires_clearance, ca_min_percent, updated_by_name, updated_at)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (tenant_id, department_id) do update set min_attendance_percent = excluded.min_attendance_percent,
                    attendance_alert_after_sessions = excluded.attendance_alert_after_sessions, requires_ca = excluded.requires_ca,
                    requires_clearance = excluded.requires_clearance, ca_min_percent = excluded.ca_min_percent,
                    updated_by_name = excluded.updated_by_name, updated_at = now()""",
                departmentId, pct, req.attendanceAlertAfterSessions(), req.requiresCa(), req.requiresClearance(), req.caMinPercent(), CurrentUser.name());
        audit.record("ELIGIBILITY_RULES_DEPARTMENT", "Department", departmentId, Map.of("department", name, "minAttendancePercent", pct,
                "attendanceAlertAfterSessions", req.attendanceAlertAfterSessions(), "requiresCa", req.requiresCa(), "requiresClearance", req.requiresClearance(),
                "caMinPercent", req.caMinPercent() == null ? "none" : req.caMinPercent()));
        return departmentRules();
    }

    /** The department follows the college's rules again. */
    @Transactional
    public List<DepartmentRuleView> clearDepartmentRule(Long departmentId) {
        if (jdbc.update("delete from exam_eligibility_rules where department_id = ?", departmentId) > 0) {
            audit.record("ELIGIBILITY_RULES_DEPARTMENT_CLEARED", "Department", departmentId, Map.of());
        }
        return departmentRules();
    }

    public static SettingsView settingsView(ExamSettings s) {
        return new SettingsView(s.isUseDepartmentBoard(), s.getMinAttendancePercent(), true, true,
                (int) s.getAttendanceAlertAfterSessions(), (int) s.getAppealWindowDays(), s.getAppealFee(), (int) s.getNvaMaxAttempts(), s.getCaMinPercent());
    }

    /**
     * Locked once anything has been graded or marked under it: results, result sheets, or marks on a module that follows it (b200: a module
     * offering with no marks no longer locks it; changing the set re-plans such modules).
     */
    boolean inUse(RegulationSet rs) {
        if (rs.getId() == null) return false;
        if (results.countByRegulationSetId(rs.getId()) > 0 || sheets.countByRegulationSetId(rs.getId()) > 0) return true;
        Integer marks = jdbc.queryForObject("""
                select count(*) from assessment_scores s join assessment_components c on c.id = s.component_id
                join module_offerings o on o.id = c.offering_id where o.regulation_set_id = ?""", Integer.class, rs.getId());
        return marks != null && marks > 0;
    }

    private void apply(RegulationSet rs, RegulationRequest req) {
        if (req.levelTo() < req.levelFrom()) throw new BusinessRuleException("INVALID_LEVELS", "The highest level must not be below the lowest");
        if (req.caWeight().add(req.seWeight()).compareTo(new BigDecimal("100")) != 0) {
            throw new BusinessRuleException("INVALID_WEIGHTS", "CA and SE weights must add up to 100");
        }
        checkBands(req.gradeBands());
        for (ClassificationDto c : req.classifications()) {
            if (c.maxGpa().compareTo(c.minGpa()) < 0) throw new BusinessRuleException("INVALID_CLASSIFICATION", c.name() + ": the range is reversed");
        }
        AcademicYear y = years.findById(req.effectiveYearId()).orElseThrow(() -> new NotFoundException("Academic year", req.effectiveYearId()));
        String deptName = req.departmentId() == null ? null : jdbc.queryForList("select name from departments where id = ?", String.class, req.departmentId())
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Department", req.departmentId()));
        boolean clash = sets.findAll().stream().anyMatch(o -> !o.getId().equals(rs.getId()) && o.getAwardFamily() == req.awardFamily()
                && java.util.Objects.equals(o.getDepartmentId(), req.departmentId())
                && o.getEffectiveYear().getId().equals(y.getId()) && o.getLevelFrom() <= req.levelTo() && req.levelFrom() <= o.getLevelTo());
        if (clash) {
            throw new BusinessRuleException("OVERLAPPING_REGULATIONS", "Another set " + (deptName == null ? "for the whole college" : "of " + deptName)
                    + " already covers some of " + req.awardFamily() + " levels " + req.levelFrom() + "–" + req.levelTo() + " from " + y.getCode());
        }
        if (req.suppMaxGrade() != null && !req.suppMaxGrade().isBlank()
                && req.gradeBands().stream().noneMatch(b -> b.grade().equalsIgnoreCase(req.suppMaxGrade().trim()))) {
            throw new BusinessRuleException("UNKNOWN_GRADE", "The supplementary cap " + req.suppMaxGrade() + " is not a grade on the scale");
        }
        rs.setName(req.name().trim());
        rs.setDepartmentId(req.departmentId());
        rs.setAwardFamily(req.awardFamily());
        rs.setLevelFrom(req.levelFrom());
        rs.setLevelTo(req.levelTo());
        rs.setEffectiveYear(y);
        rs.setCaWeight(req.caWeight());
        rs.setSeWeight(req.seWeight());
        rs.setCaPassPercent(req.caPassPercent());
        rs.setSePassPercent(req.sePassPercent());
        rs.setGpaDecimals(req.gpaDecimals());
        rs.setGpaRounding(req.gpaRounding());
        rs.setSuppMaxFailedPercent(req.suppMaxFailedPercent());
        rs.setSuppMaxGrade(req.suppMaxGrade() == null || req.suppMaxGrade().isBlank() ? null : req.suppMaxGrade().trim().toUpperCase());
        rs.setDiscontinueGpaBelow(req.discontinueGpaBelow());
        rs.setNotes(req.notes() == null || req.notes().isBlank() ? null : req.notes().trim());
        rs.getGradeBands().clear();
        rs.getClassifications().clear();
        if (rs.getId() != null) sets.flush(); // remove the old lines before inserting their replacements (unique grade per set)
        for (GradeBandDto b : req.gradeBands()) {
            GradeBand g = new GradeBand();
            g.setRegulationSet(rs);
            g.setGrade(b.grade().trim().toUpperCase());
            g.setMinMark(b.minMark());
            g.setMaxMark(b.maxMark());
            g.setPoints(b.points());
            g.setRemark(b.remark() == null || b.remark().isBlank() ? null : b.remark().trim());
            g.setPassing(b.passing());
            rs.getGradeBands().add(g);
        }
        for (ClassificationDto c : req.classifications()) {
            ClassificationBand k = new ClassificationBand();
            k.setRegulationSet(rs);
            k.setName(c.name().trim());
            k.setMinGpa(c.minGpa());
            k.setMaxGpa(c.maxGpa());
            rs.getClassifications().add(k);
        }
        rs.getGradeBands().sort(Comparator.comparing(GradeBand::getMinMark).reversed());
    }

    /** The scale must cover every whole mark from 0 to 100 exactly once, with unique grades and at least one pass. */
    static void checkBands(List<GradeBandDto> bands) {
        List<GradeBandDto> sorted = new ArrayList<>(bands);
        sorted.sort(Comparator.comparing(GradeBandDto::minMark));
        Set<String> grades = new HashSet<>();
        int expected = 0;
        for (GradeBandDto b : sorted) {
            if (!grades.add(b.grade().trim().toUpperCase())) throw new BusinessRuleException("INVALID_SCALE", "Grade " + b.grade() + " appears twice");
            if (b.maxMark() < b.minMark()) throw new BusinessRuleException("INVALID_SCALE", "Grade " + b.grade() + ": the range is reversed");
            if (b.minMark() != expected) {
                throw new BusinessRuleException("INVALID_SCALE", b.minMark() > expected
                        ? "No grade covers marks " + expected + "–" + (b.minMark() - 1)
                        : "Grade " + b.grade() + " overlaps the grade below it at " + b.minMark());
            }
            expected = b.maxMark() + 1;
        }
        if (expected != 101) throw new BusinessRuleException("INVALID_SCALE", "No grade covers marks " + expected + "–100");
        if (bands.stream().noneMatch(GradeBandDto::passing)) throw new BusinessRuleException("INVALID_SCALE", "At least one grade must be a pass");
    }

    RegulationSet require(Long id) {
        return sets.findById(id).orElseThrow(() -> new NotFoundException("Regulations", id));
    }

    RegulationView view(RegulationSet rs) {
        return new RegulationView(rs.getId(), rs.getName(), rs.getAwardFamily().name(), rs.getLevelFrom(), rs.getLevelTo(),
                rs.getEffectiveYear().getId(), rs.getEffectiveYear().getCode(), rs.getCaWeight(), rs.getSeWeight(), rs.getCaPassPercent(),
                rs.getSePassPercent(), Grading.caPassMark(rs), Grading.sePassMark(rs), rs.getGpaDecimals(), rs.getGpaRounding().name(),
                rs.getSuppMaxFailedPercent(), rs.getSuppMaxGrade(), rs.getDiscontinueGpaBelow(), rs.getNotes(), rs.getCreatedByName(), inUse(rs),
                bands(rs), rs.getClassifications().stream().map(c -> new ClassificationDto(c.getName(), c.getMinGpa(), c.getMaxGpa())).toList(),
                rs.getDepartmentId(), rs.getDepartmentId() == null ? null
                        : jdbc.queryForList("select name from departments where id = ?", String.class, rs.getDepartmentId()).stream().findFirst().orElse(null),
                rs.getId() == null ? 0 : (int) offerings.countByRegulationSetId(rs.getId()));
    }

    static List<GradeBandDto> bands(RegulationSet rs) {
        return rs.getGradeBands().stream().map(b -> new GradeBandDto(b.getGrade(), b.getMinMark(), b.getMaxMark(), b.getPoints(), b.getRemark(),
                b.isPassing())).toList();
    }
}
