package tz.co.msingi.cims.academic.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.DepartmentRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.IntakeRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.academic.domain.Department;
import tz.co.msingi.cims.academic.domain.Intake;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.academic.service.AcademicDtos.AcademicYearRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.AcademicYearView;
import tz.co.msingi.cims.academic.service.AcademicDtos.DepartmentRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.DepartmentView;
import tz.co.msingi.cims.academic.service.AcademicDtos.IntakeRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.IntakeView;
import tz.co.msingi.cims.academic.service.AcademicDtos.YearIntakeRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.ProgrammeRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.ProgrammeView;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AcademicService {

    private final AcademicYearRepository years;
    private final IntakeRepository intakes;
    private final DepartmentRepository departments;
    private final ProgrammeRepository programmes;
    private final AuditService audit;
    private final tz.co.msingi.cims.platform.security.DataScope scope;
    private final YearIntakes yearIntakes;
    private final ProgrammeNactvetLink nactvetLink;
    private final jakarta.persistence.EntityManager em;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    // ---- academic years
    @Transactional(readOnly = true)
    public List<AcademicYearView> listYears() {
        var byYear = yearIntakes.all();
        return years.findAllByOrderByStartDateDesc().stream().map(y -> AcademicYearView.of(y, byYear.getOrDefault(y.getId(), List.of()))).toList();
    }

    /**
     * Saves a year together with the intakes it takes (b90). Without dates, the year runs for twelve months from its first intake.
     * Without an intake list (older callers), the year's intakes stay as they are.
     */
    @Transactional
    public AcademicYearView saveYear(Long id, AcademicYearRequest req) {
        AcademicYear y = id == null ? new AcademicYear() : years.findById(id).orElseThrow(() -> new NotFoundException("Academic year", id));
        years.findByCode(req.code()).filter(o -> !o.getId().equals(id)).ifPresent(o -> {
            throw new BusinessRuleException("YEAR_EXISTS", "The academic year " + req.code() + " already exists. Edit it in the list of academic years.");
        });
        int first = Integer.parseInt(req.code().substring(0, 4));
        // b450: a Tanzanian school's year is the calendar year (2027, January to December); a college's runs over two (2026/2027)
        boolean calendarYear = req.code().length() == 4;
        boolean school = "SCHOOL".equals(jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null,
                tz.co.msingi.cims.platform.tenancy.TenantContext.requireTenantId()));
        if (calendarYear && !school) {
            throw new BusinessRuleException("INVALID_YEAR_CODE", "The academic year runs over two consecutive years, e.g. " + first + "/" + (first + 1));
        }
        if (!calendarYear && Integer.parseInt(req.code().substring(5)) != first + 1) {
            throw new BusinessRuleException("INVALID_YEAR_CODE", "The academic year runs over two consecutive years, e.g. " + first + "/" + (first + 1));
        }
        Map<Long, LocalDate> chosen = null;
        Map<Long, String> names = new LinkedHashMap<>();
        if (req.intakes() != null) {
            if (req.intakes().isEmpty()) {
                throw new BusinessRuleException("INTAKE_REQUIRED", "Choose at least one intake for " + req.code());
            }
            chosen = new LinkedHashMap<>();
            for (YearIntakeRequest yi : req.intakes()) {
                Intake intake = intakeFor(yi);
                if (chosen.put(intake.getId(), yi.startDate()) != null) {
                    throw new BusinessRuleException("INTAKE_TWICE", "The " + intake.getName() + " intake is listed twice");
                }
                names.put(intake.getId(), intake.getName());
            }
        }
        LocalDate start = req.startDate();
        LocalDate end = req.endDate();
        if (calendarYear) {   // a school year: 1 January to 31 December unless the school gives its own dates
            if (start == null) start = LocalDate.of(first, 1, 1);
            if (end == null) end = LocalDate.of(first, 12, 31);
        }
        if (start == null && chosen != null) {
            start = chosen.values().stream().min(LocalDate::compareTo).orElseThrow();
        }
        if (end == null && start != null) {
            end = start.plusYears(1).minusDays(1);
        }
        if (start == null || end == null) {
            throw new BusinessRuleException("INVALID_DATES", "Give the dates the year starts and ends, or its intakes");
        }
        if (!end.isAfter(start)) {
            throw new BusinessRuleException("INVALID_DATES", "End date must be after start date");
        }
        if (chosen != null) {
            for (var e : chosen.entrySet()) {
                if (e.getValue().isBefore(start) || e.getValue().isAfter(end)) {
                    throw new BusinessRuleException("INTAKE_OUTSIDE_YEAR", "The " + names.get(e.getKey()) + " intake starts on " + e.getValue()
                            + ", outside " + req.code() + " (" + start + " to " + end + ")");
                }
            }
        }
        if (req.current()) {
            years.clearCurrent();
        }
        y.setCode(req.code());
        y.setStartDate(start);
        y.setEndDate(end);
        y.setCurrent(req.current());
        y = years.saveAndFlush(y);
        if (chosen != null) {
            yearIntakes.set(y.getId(), chosen);
        }
        audit.record(id == null ? "CREATE" : "UPDATE", "AcademicYear", y.getId(),
                chosen == null ? Map.of("code", y.getCode()) : Map.of("code", y.getCode(), "intakes", String.join(", ", names.values())));
        return AcademicYearView.of(y, yearIntakes.of(y.getId()));
    }

    /** The college's intake for a year's line: by id, else by name, adding it to the college's intakes when new. */
    private Intake intakeFor(YearIntakeRequest yi) {
        if (yi.intakeId() != null) {
            Intake i = intakes.findById(yi.intakeId()).orElseThrow(() -> new NotFoundException("Intake", yi.intakeId()));
            if (!i.isActive()) {
                i.setActive(true);
                intakes.save(i);
            }
            return i;
        }
        String name = Intake.cleanName(yi.name());
        String code = name.toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z]+", "_").replaceAll("^_+|_+$", "");
        if (code.length() > 20) {
            code = code.substring(0, 20);
        }
        if (code.length() < 2) {
            throw new BusinessRuleException("INTAKE_NAME", "Give the new intake a name, e.g. September");
        }
        Intake i = intakes.findByCode(code).orElse(null);
        if (i == null) {
            i = new Intake();
            i.setCode(code);
            i.setName(name);
            i.setStartMonth((short) yi.startDate().getMonthValue());
            i.setActive(true);
            i = intakes.save(i);
            audit.record("CREATE", "Intake", i.getId(), Map.of("code", i.getCode()));
        } else if (!i.isActive()) {
            i.setActive(true);
            i = intakes.save(i);
        }
        return i;
    }

    // ---- intakes
    @Transactional(readOnly = true)
    public List<IntakeView> listIntakes() {
        return intakes.findAllByOrderByStartMonthAsc().stream().map(IntakeView::of).toList();
    }

    @Transactional
    public IntakeView saveIntake(Long id, IntakeRequest req) {
        Intake i = id == null ? new Intake() : intakes.findById(id).orElseThrow(() -> new NotFoundException("Intake", id));
        intakes.findByCode(req.code()).filter(o -> !o.getId().equals(id)).ifPresent(o -> {
            throw new BusinessRuleException("INTAKE_EXISTS", "There is already an intake with the code " + req.code() + " (" + o.getName() + ")");
        });
        i.setCode(req.code());
        i.setName(Intake.cleanName(req.name()));
        i.setStartMonth(req.startMonth());
        i.setActive(req.active());
        i = intakes.save(i);
        audit.record(id == null ? "CREATE" : "UPDATE", "Intake", i.getId(), Map.of("code", i.getCode()));
        return IntakeView.of(i);
    }

    // ---- departments
    /** The placeholder that holds programmes imported from NACTVET until the college puts them in a department (b295). */
    static final String PLACEHOLDER_CODE = "UNASSIGNED";

    @Transactional(readOnly = true)
    public List<DepartmentView> listDepartments() {
        Map<Long, Integer> counts = new java.util.HashMap<>();
        jdbc.query("select department_id, count(*) from programmes group by department_id", rs -> {
            counts.put(rs.getLong(1), rs.getInt(2));
        });
        // the college's own departments first, then the placeholders that still hold programmes
        return departments.findAllByOrderByNameAsc().stream()
                .sorted(java.util.Comparator.comparing(Department::isPlaceholder))
                .map(d -> DepartmentView.of(d, counts.getOrDefault(d.getId(), 0))).toList();
    }

    /**
     * The college's own department (b295): its code, name and faculty, and, when {@code programmeIds} is given, the programmes it runs,
     * moved into it from wherever they were (a NACTVET board placeholder or another department). A placeholder takes no programmes and is
     * switched off once it holds none, unless the college renames it (b301): then it becomes the college's department with its programmes.
     */
    @Transactional
    public DepartmentView saveDepartment(Long id, DepartmentRequest req) {
        Department d = id == null ? new Department() : departments.findById(id).orElseThrow(() -> new NotFoundException("Department", id));
        // b301: a placeholder (a NACTVET board, or "Not yet in a department") given the college's own name and code becomes one of the
        // college's departments, keeping the programmes it holds
        boolean adopted = d.isPlaceholder();
        String boardCode = adopted ? d.getCode() : null;
        String code = req.code().trim().toUpperCase(java.util.Locale.ROOT);
        if (PLACEHOLDER_CODE.equals(code)) {
            throw new BusinessRuleException("DEPARTMENT_CODE_RESERVED", "The code " + PLACEHOLDER_CODE + " is kept for programmes not yet in a department: "
                    + "give the department its own code, e.g. CD, ICT, AGRIC.");
        }
        departments.findAll().stream().filter(o -> !o.getId().equals(d.getId()) && o.getCode().equalsIgnoreCase(code)).findFirst().ifPresent(o -> {
            throw new BusinessRuleException("DEPARTMENT_CODE_TAKEN", "The code " + code + " is already used by " + o.getName() + ".");
        });
        String name = req.name().trim();
        departments.findAll().stream().filter(o -> !o.getId().equals(d.getId()) && o.isActive() && o.getName().trim().equalsIgnoreCase(name)).findFirst().ifPresent(o -> {
            throw new BusinessRuleException("DEPARTMENT_NAME_TAKEN", "The college already has a department named " + o.getName() + ".");
        });
        d.setCode(code);
        d.setName(name);
        d.setActive(req.active());
        d.setFacultyId(req.facultyId());
        d.setPlaceholder(false);
        Department saved = departments.saveAndFlush(d);
        if (adopted) audit.record("DEPARTMENT_ADOPTED", "Department", saved.getId(), Map.of("from", boardCode, "code", saved.getCode(), "name", saved.getName()));
        else audit.record(id == null ? "CREATE" : "UPDATE", "Department", saved.getId(), Map.of("code", saved.getCode()));
        if (req.programmeIds() != null) {
            List<String> moved = new java.util.ArrayList<>();
            for (Long pid : new java.util.LinkedHashSet<>(req.programmeIds())) {
                Programme p = programmes.findById(pid).orElseThrow(() -> new NotFoundException("Programme", pid));
                if (p.getDepartment().getId().equals(saved.getId())) continue;
                moveProgramme(p, saved);
                moved.add(p.getName());
            }
            // a programme unticked here stays where it is: every programme belongs to a department
            if (!moved.isEmpty()) audit.record("PROGRAMMES_MOVED", "Department", saved.getId(), Map.of("programmes", moved));
            retireEmptyPlaceholders();
        }
        int count = jdbc.queryForObject("select count(*) from programmes where department_id = ?", Integer.class, saved.getId());
        return DepartmentView.of(saved, count);
    }

    /**
     * b295: puts a programme in a department, with the modules that only its curricula use and that were filed under its old department
     * (a module shared with a programme that stays behind keeps its department).
     */
    void moveProgramme(Programme p, Department to) {
        Long from = p.getDepartment().getId();
        if (from.equals(to.getId())) return;
        p.setDepartment(to);
        programmes.saveAndFlush(p);
        jdbc.update("""
                update modules m set department_id = ?, updated_at = now()
                where m.department_id = ?
                  and exists (select 1 from curriculum_modules cm join curricula c on c.id = cm.curriculum_id where cm.module_id = m.id and c.programme_id = ?)
                  and not exists (select 1 from curriculum_modules cm join curricula c on c.id = cm.curriculum_id join programmes o on o.id = c.programme_id
                                  where cm.module_id = m.id and o.department_id <> ?)""", to.getId(), from, p.getId(), to.getId());
    }

    /** b311: the programme's place on HESLB's loan list (1 = cluster one, 2 = cluster two, null = not on it), set by the college. */
    @Transactional
    public ProgrammeView setHeslbCluster(Long id, Short cluster) {
        Programme p = programmes.findById(id).orElseThrow(() -> new NotFoundException("Programme", id));
        if (cluster != null && cluster != 1 && cluster != 2) {
            throw new BusinessRuleException("HESLB_CLUSTER", "Choose cluster one, cluster two, or not on HESLB's list.");
        }
        Short before = p.getHeslbCluster();
        p.setHeslbCluster(cluster);
        programmes.saveAndFlush(p);
        audit.record("HESLB_CLUSTER", "Programme", id, java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(
                Map.of("programme", p.getCode(), "from", before == null ? "none" : before.toString(), "to", cluster == null ? "none" : cluster.toString()))));
        return ProgrammeView.of(p);
    }

    /** b305: what still uses a department, as "3 programmes", "12 modules" ...; empty when nothing does. */
    List<String> departmentUses(Long id) {
        String[][] uses = {
                {"programmes", "programme(s)"}, {"modules", "module(s)"}, {"staff_members", "staff record(s)"},
                {"regulation_sets", "examination regulation set(s)"}, {"org_units", "organisation chart unit(s)"},
                {"external_examiners", "external examiner(s)"}, {"exam_eligibility_rules", "examination eligibility rule(s)"},
                {"assessment_plan_templates", "assessment plan template(s)"}, {"assets", "asset(s)"},
                {"store_transactions", "store transaction(s)"}, {"purchase_requisitions", "purchase requisition(s)"}};
        List<String> out = new java.util.ArrayList<>();
        for (String[] u : uses) {
            Integer n = jdbc.queryForObject("select count(*) from " + u[0] + " where department_id = ?", Integer.class, id);
            if (n != null && n > 0) out.add(n + " " + u[1]);
        }
        Integer heads = jdbc.queryForObject("select count(*) from user_roles where scope_type = 'DEPARTMENT' and scope_id = ?", Integer.class, id);
        if (heads != null && heads > 0) out.add(heads + " user role(s) for this department (e.g. Head of Department)");
        return out;
    }

    /**
     * b305: a department nothing uses (no programmes, modules, staff, regulations, roles ...) is deleted, for example one made by mistake
     * or a NACTVET board whose programmes have all been moved. One still in use is refused with what uses it.
     */
    /**
     * b308: the guarded deletion. Only an inactive department (switched off first under Edit), with its code typed again to confirm and a
     * reason, which goes in the audit trail.
     */
    @Transactional
    public void deleteDepartment(Long id, AcademicDtos.DeleteDepartmentRequest req) {
        Department d = departments.findById(id).orElseThrow(() -> new NotFoundException("Department", id));
        if (d.isActive()) {
            throw new BusinessRuleException("DEPARTMENT_ACTIVE", d.getName() + " is active. Make it inactive first (Edit, switch Active off, Save), then delete it.");
        }
        if (req == null || req.confirmCode() == null || !req.confirmCode().trim().equalsIgnoreCase(d.getCode())) {
            throw new BusinessRuleException("CONFIRM_CODE", "Type the department's code, " + d.getCode() + ", to confirm the deletion.");
        }
        String reason = req.reason() == null ? "" : req.reason().trim();
        if (reason.length() < 10) throw new BusinessRuleException("REASON_REQUIRED", "Say why the department is deleted (at least 10 characters).");
        deleteDepartment(id, req.moveTo(), reason);
    }

    /**
     * b307: with {@code moveTo}, the department's programmes (with the modules only their curricula use), its other modules and its staff
     * records first go to that department, so a department still holding programmes (an unwanted NACTVET board, say) can be removed in one go.
     */
    @Transactional
    public void deleteDepartment(Long id, Long moveTo) {
        deleteDepartment(id, moveTo, null);
    }

    @Transactional
    public void deleteDepartment(Long id, Long moveTo, String reason) {
        Department d = departments.findById(id).orElseThrow(() -> new NotFoundException("Department", id));
        if (moveTo != null) {
            if (moveTo.equals(id)) throw new BusinessRuleException("MOVE_TO_ITSELF", "Choose another department to move the programmes to.");
            Department to = departments.findById(moveTo).orElseThrow(() -> new NotFoundException("Department", moveTo));
            if (to.isPlaceholder() || !to.isActive()) {
                throw new BusinessRuleException("MOVE_TO_INVALID", "Move the programmes to an active department of the college, not " + to.getName() + ".");
            }
            List<String> moved = new java.util.ArrayList<>();
            for (Programme p : programmes.findAll()) {
                if (p.getDepartment() != null && p.getDepartment().getId().equals(id)) {
                    moveProgramme(p, to);
                    moved.add(p.getName());
                }
            }
            int mods = jdbc.update("update modules set department_id = ?, updated_at = now() where department_id = ?", moveTo, id);
            int staffMoved = jdbc.update("update staff_members set department_id = ?, updated_at = now() where department_id = ?", moveTo, id);
            if (!moved.isEmpty() || mods > 0 || staffMoved > 0) {
                audit.record("PROGRAMMES_MOVED", "Department", moveTo, Map.of("from", d.getCode(), "programmes", moved, "modules", mods, "staff", staffMoved));
            }
        }
        List<String> uses = departmentUses(id);
        if (!uses.isEmpty()) {
            throw new BusinessRuleException("DEPARTMENT_IN_USE", d.getName() + " is still used by " + String.join(", ", uses)
                    + (moveTo == null && uses.stream().anyMatch(u -> u.contains("programme") || u.contains("module") || u.contains("staff record"))
                    ? ". Choose a department to move its programmes, modules and staff to, then delete." : ". Move them to another department first, or keep it inactive."));
        }
        String name = d.getName(), code = d.getCode();
        departments.delete(d);
        departments.flush();
        Map<String, Object> details = new java.util.LinkedHashMap<>(Map.of("code", code, "name", name));
        if (reason != null) details.put("reason", reason);
        if (moveTo != null) details.put("movedTo", moveTo);
        audit.record("DELETE", "Department", id, details);
    }

    /** b295: a placeholder department (a NACTVET board) that holds no programme any more is switched off. */
    void retireEmptyPlaceholders() {
        int n = jdbc.update("""
                update departments d set active = false, updated_at = now()
                where d.placeholder and d.active and not exists (select 1 from programmes p where p.department_id = d.id)""");
        if (n > 0) audit.record("DEPARTMENT_PLACEHOLDERS_RETIRED", "Department", null, Map.of("count", n));
    }

    // ---- programmes
    @Transactional(readOnly = true)
    public List<ProgrammeView> listProgrammes() {
        var mine = scope.current();
        var linked = nactvetLink.fromNactvet();
        return programmes.findAllByOrderByAwardFamilyAscAwardLevelAscNameAsc().stream().filter(mine::programme)
                .map(p -> ProgrammeView.of(p, linked.contains(p.getId()))).toList();
    }

    @Transactional(readOnly = true)
    public ProgrammeView getProgramme(Long id) {
        scope.requireProgramme(id);
        return ProgrammeView.of(programmes.findById(id).orElseThrow(() -> new NotFoundException("Programme", id)), nactvetLink.fromNactvet().contains(id));
    }

    @Transactional
    public ProgrammeView saveProgramme(Long id, ProgrammeRequest req) {
        validateLevel(req.awardFamily(), req.awardLevel());
        Programme p = id == null ? new Programme() : programmes.findById(id).orElseThrow(() -> new NotFoundException("Programme", id));
        Department dept = departments.findById(req.departmentId()).orElseThrow(() -> new NotFoundException("Department", req.departmentId()));
        // screens show NACTVET's category code in place of CIMS's own (b99): a form sends that back, and CIMS's own code stays
        String reqCode = req.code();
        if (reqCode == null || reqCode.isBlank()) {
            if (id == null) throw new BusinessRuleException("CODE_REQUIRED", "Give the programme a code, e.g. ODIT");
            reqCode = p.getCode();
        }
        if (id != null && (reqCode.equals(p.displayCode()) || "—".equals(reqCode) || reqCode.equals(p.getNactvetCategoryCode()))) {
            reqCode = p.getCode();
        }
        // one programme per name in the college (b97)
        String name = req.name().trim();
        programmes.findAll().stream().filter(o -> !o.getId().equals(id) && o.getName() != null && o.getName().trim().equalsIgnoreCase(name))
                .findFirst().ifPresent(o -> {
                    throw new BusinessRuleException("PROGRAMME_NAME_EXISTS", "The college already has a programme named " + o.getName());
                });
        // what NACTVET gives is not changed in CIMS: NACTVET corrects it, and the next catalogue reading brings it (b97)
        boolean linked = id != null && nactvetLink.fromNactvet().contains(id);
        // b227: a programme linked to the wrong NACTVET programme is unlinked (or linked to the right one) by changing its NACTVET programme ID;
        // the link being corrected, its other details can be corrected in the same save
        boolean relinking = linked && req.nactvetProgrammeId() != null && !req.nactvetProgrammeId().trim().equals(p.getNactvetProgrammeId());
        boolean fromNactvet = linked && !relinking;
        if (relinking) {
            audit.record("PROGRAMME_NACTVET_LINK_CHANGED", "Programme", id, Map.of("from", String.valueOf(p.getNactvetProgrammeId()),
                    "to", req.nactvetProgrammeId().trim().isEmpty() ? "none" : req.nactvetProgrammeId().trim()));
        }
        if (fromNactvet) {
            List<String> changed = new java.util.ArrayList<>();
            if (!p.getName().trim().equals(name)) changed.add("name");
            if (!p.getCode().equals(reqCode)) changed.add("code");
            if (p.getAwardFamily() != req.awardFamily() || p.getAwardLevel() != req.awardLevel()) changed.add("award and level");
            if (p.getDurationSemesters() != req.durationSemesters()) changed.add("duration");
            if (!java.util.Objects.equals(p.getAccreditedCapacity(), req.accreditedCapacity())) changed.add("capacity");
            if (!java.util.Objects.equals(p.getEntryLevelSet(), req.entryLevel())) changed.add("level it admits at");
            if (req.nactvetProgrammeId() != null && !req.nactvetProgrammeId().trim().equals(p.getNactvetProgrammeId())) changed.add("NACTVET programme ID");
            if (!changed.isEmpty()) {
                throw new BusinessRuleException("FROM_NACTVET", "The programme's " + String.join(", ", changed)
                        + " come" + (changed.size() == 1 ? "s" : "") + " from NACTVET and cannot be changed in CIMS. Ask NACTVET to correct it; "
                        + "the next reading of NACTVET's catalogue brings the correction.");
            }
        }
        if (dept.isPlaceholder() && (p.getDepartment() == null || !p.getDepartment().getId().equals(dept.getId()))) {
            throw new BusinessRuleException("DEPARTMENT_PLACEHOLDER", "Choose one of the college's own departments.");
        }
        boolean moving = id != null && p.getDepartment() != null && !p.getDepartment().getId().equals(dept.getId());
        if (moving) moveProgramme(p, dept);
        p.setDepartment(dept);
        p.setCode(reqCode);
        if (req.nactvetCode() != null) {
            p.setNactvetCode(req.nactvetCode().isBlank() ? null : req.nactvetCode().trim());
        }
        p.setName(name);
        p.setAwardFamily(req.awardFamily());
        p.setAwardLevel(req.awardLevel());
        p.setAwardName(req.awardName() == null || req.awardName().isBlank()
                ? Programme.defaultAwardName(req.awardFamily(), req.awardLevel()) : req.awardName());
        p.setDurationSemesters(req.durationSemesters());
        if (req.entryLevel() != null && req.entryLevel() > req.awardLevel()) {
            throw new BusinessRuleException("INVALID_ENTRY_LEVEL", "The entry level cannot be above the award level");
        }
        p.setEntryLevelSet(req.entryLevel());
        p.setAccreditedCapacity(req.accreditedCapacity());
        p.setDescription(req.description());
        p.setActive(req.active());
        p = programmes.saveAndFlush(p);
        // NACTVET's programme ID and category (b94): the ID as given, the category from NACTVET's catalogue
        if (req.nactvetProgrammeId() != null && !fromNactvet) {
            String nid = req.nactvetProgrammeId().trim();
            if (!nid.isEmpty() && !nid.matches("[A-Za-z0-9-]{1,64}")) {
                throw new BusinessRuleException("NACTVET_ID_INVALID", "NACTVET's programme ID is letters and digits, e.g. 1b6c88deba258d0f16439fc782e76a5d62a9d6c0");
            }
            nactvetLink.setId(p.getId(), nid);
        } else {
            nactvetLink.refresh(p.getId());
        }
        em.refresh(p);
        tz.co.msingi.cims.common.ProgrammeCodes.forget();
        audit.record(id == null ? "CREATE" : "UPDATE", "Programme", p.getId(), Map.of("code", p.getCode()));
        retireEmptyPlaceholders();
        return ProgrammeView.of(p, nactvetLink.fromNactvet().contains(p.getId()));
    }

    /**
     * b229: a programme entered by mistake is deleted, while nothing uses it (no applications, students, curricula, offerings, fees...);
     * one in use is made inactive instead. A programme of NACTVET's catalogue is not deleted (the next catalogue reading would bring it
     * back): unlink it first if it was linked by mistake.
     */
    @Transactional
    public void deleteProgramme(Long id) {
        Programme p = programmes.findById(id).orElseThrow(() -> new NotFoundException("Programme", id));
        scope.requireProgramme(id);
        if (nactvetLink.fromNactvet().contains(id)) {
            throw new BusinessRuleException("FROM_NACTVET", "This programme is in NACTVET's catalogue: the next reading would bring it back. "
                    + "If it was linked to NACTVET by mistake, unlink it first; otherwise make it inactive.");
        }
        String name = p.getName();
        String code = p.getCode();
        try {
            em.createNativeQuery("delete from programmes where id = :id").setParameter("id", id).executeUpdate();
            em.flush();
        } catch (RuntimeException e) {
            if (e instanceof BusinessRuleException) throw e;
            throw new BusinessRuleException("PROGRAMME_IN_USE", "This programme is already in use (applications, students, curricula, offerings or fees): "
                    + "it cannot be deleted. Make it inactive instead (untick Active and save).");
        }
        tz.co.msingi.cims.common.ProgrammeCodes.forget();
        audit.record("DELETE", "Programme", id, Map.of("code", code, "name", name));
    }

    static void validateLevel(Programme.AwardFamily family, int level) {
        boolean ok = family == Programme.AwardFamily.NVA ? level >= 1 && level <= 3 : level >= 4 && level <= 8;
        if (!ok) {
            throw new BusinessRuleException("INVALID_AWARD_LEVEL",
                    family == Programme.AwardFamily.NVA ? "NVA levels are I to III (1–3)" : "NTA levels are 4 to 8");
        }
    }
}
