package tz.co.msingi.cims.academic.school;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.DepartmentRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Department;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.academic.service.AcademicDtos.DepartmentRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.ProgrammeRequest;
import tz.co.msingi.cims.academic.service.AcademicService;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * b450: a school's classes. A class is a programme underneath (the pupils, fees, timetable, marks and reports all hang on it), but a
 * school gives only its name, a short code and how many pupils it takes: no department, NACTVET award or level, semesters or entry
 * level. The classes sit in one department, "The school", made when the first class is; each class is a year of two terms. The usual
 * Tanzanian classes can be added in one go.
 */
@Service
@RequiredArgsConstructor
public class SchoolClassService {

    static final String DEPARTMENT = "SCHOOL";
    private static final String AWARD = "School class";

    /** The usual classes of a Tanzanian school, in their order: pre-primary, primary (Standard I to VII), secondary (Form I to VI). */
    public static final List<Standard> STANDARDS = List.of(
            new Standard("BABY", "Baby class", "PRE_PRIMARY"), new Standard("MIDDLE", "Middle class", "PRE_PRIMARY"),
            new Standard("PREUNIT", "Pre-unit (Awali)", "PRE_PRIMARY"),
            new Standard("STD1", "Standard I", "PRIMARY"), new Standard("STD2", "Standard II", "PRIMARY"), new Standard("STD3", "Standard III", "PRIMARY"),
            new Standard("STD4", "Standard IV", "PRIMARY"), new Standard("STD5", "Standard V", "PRIMARY"), new Standard("STD6", "Standard VI", "PRIMARY"),
            new Standard("STD7", "Standard VII", "PRIMARY"),
            new Standard("FORM1", "Form I", "SECONDARY"), new Standard("FORM2", "Form II", "SECONDARY"), new Standard("FORM3", "Form III", "SECONDARY"),
            new Standard("FORM4", "Form IV", "SECONDARY"), new Standard("FORM5", "Form V", "ADVANCED"), new Standard("FORM6", "Form VI", "ADVANCED"));

    private final JdbcTemplate jdbc;
    private final AcademicService academic;
    private final DepartmentRepository departments;
    private final ProgrammeRepository programmes;

    public record Standard(String code, String name, String level) {
    }

    public record ClassView(Long id, String code, String name, Integer capacity, boolean active, long pupils) {
    }

    public record ClassInput(String code, String name, Integer capacity, Boolean active) {
    }

    public record StandardsInput(List<String> codes, Integer capacity) {
    }

    private void requireSchool() {
        String kind = jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null, TenantContext.requireTenantId());
        if (!"SCHOOL".equals(kind)) throw new BusinessRuleException("NOT_A_SCHOOL", "Classes are for schools; a college sets up its NACTVET programmes.");
    }

    /** The school's classes in their order: those without a number first (pre-primary), then Standard I, II … and Form I, II … */
    @Transactional(readOnly = true)
    public List<ClassView> list() {
        return jdbc.query("""
                select p.id, p.code, p.name, p.accredited_capacity, p.active,
                  (select count(*) from students s where s.programme_id = p.id and s.status in ('ADMITTED', 'ACTIVE')) as pupils
                from programmes p order by """ + ORDER, (rs, i) -> new ClassView(rs.getLong(1), rs.getString(2), rs.getString(3),
                (Integer) rs.getObject(4), rs.getBoolean(5), rs.getLong(6)));
    }

    /** The order of a school's classes, for any list of programmes {@code p}. */
    public static final String ORDER = "(case when p.code ~ '^STD' then 1 when p.code ~ '^FORM' then 2 else 0 end), "
            + "(case p.code when 'BABY' then 0 when 'MIDDLE' then 1 when 'PREUNIT' then 2 else 3 end), p.code";

    @Transactional
    public ClassView save(Long id, ClassInput in) {
        requireSchool();
        String name = in.name() == null ? "" : in.name().strip().replaceAll("\\s+", " ");
        if (name.length() < 2) throw new BusinessRuleException("NAME_REQUIRED", "Give the class a name, e.g. Standard I.");
        String code;
        if (id == null) {
            code = in.code() == null ? "" : in.code().strip().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
            if (!code.matches("[A-Z0-9_\\-]{2,30}")) throw new BusinessRuleException("CODE_INVALID", "Give the class a short code of letters and digits, e.g. STD1.");
            if (programmes.findByCode(code).isPresent()) throw new BusinessRuleException("CODE_TAKEN", "The school already has a class " + code + ".");
        } else {
            Programme p = programmes.findById(id).orElseThrow(() -> new NotFoundException("Class", id));
            code = p.getCode();
        }
        if (in.capacity() != null && in.capacity() < 1) throw new BusinessRuleException("CAPACITY_INVALID", "The number of places is at least 1.");
        Department dept = department();
        var view = academic.saveProgramme(id, new ProgrammeRequest(dept.getId(), code, null, name, Programme.AwardFamily.NVA, (short) 1, AWARD,
                (short) 2, in.capacity(), null, in.active() == null || in.active(), null, null));
        return list().stream().filter(c -> c.id().equals(view.id())).findFirst().orElseThrow();
    }

    /** Adds the chosen usual classes the school does not have yet; those it has are left as they are. */
    @Transactional
    public List<ClassView> addStandards(StandardsInput in) {
        requireSchool();
        if (in.codes() == null || in.codes().isEmpty()) throw new BusinessRuleException("CLASSES_REQUIRED", "Tick the classes the school runs.");
        List<String> unknown = new ArrayList<>();
        for (String c : in.codes()) {
            Standard s = STANDARDS.stream().filter(x -> x.code().equals(c)).findFirst().orElse(null);
            if (s == null) { unknown.add(c); continue; }
            if (programmes.findByCode(s.code()).isPresent()) continue;
            save(null, new ClassInput(s.code(), s.name(), in.capacity(), true));
        }
        if (!unknown.isEmpty()) throw new BusinessRuleException("CLASS_UNKNOWN", "Not one of the usual classes: " + String.join(", ", unknown));
        return list();
    }

    /** The department the classes sit in: the school itself. */
    private Department department() {
        return departments.findByCode(DEPARTMENT).orElseGet(() -> {
            var d = academic.saveDepartment(null, new DepartmentRequest(DEPARTMENT, "The school", true));
            return departments.findById(d.id()).orElseThrow();
        });
    }
}
