package tz.co.msingi.cims.academic.school;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.billing.AnnualBillingService;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * b452: a school's year-end promotion. At the end of a school year every pupil moves up a class (Baby class → Middle class → Pre-unit
 * → Standard I … Standard VII; Form I … Form IV; Form V → Form VI), except the pupils the school holds back, who repeat the class; the
 * pupils of a top class (Standard VII, Form IV, Form VI) leave the school, finished. The school can change where any class goes. The
 * pupils who stay are billed the next year's fees of their (new) class. Each pupil is promoted once per school year.
 */
@Service
@RequiredArgsConstructor
public class SchoolPromotionService {

    /** Where each usual class goes; a class not listed goes to none (its pupils leave) unless the school chooses. */
    static final Map<String, String> NEXT = Map.ofEntries(
            Map.entry("BABY", "MIDDLE"), Map.entry("MIDDLE", "PREUNIT"), Map.entry("PREUNIT", "STD1"),
            Map.entry("STD1", "STD2"), Map.entry("STD2", "STD3"), Map.entry("STD3", "STD4"), Map.entry("STD4", "STD5"),
            Map.entry("STD5", "STD6"), Map.entry("STD6", "STD7"),
            Map.entry("FORM1", "FORM2"), Map.entry("FORM2", "FORM3"), Map.entry("FORM3", "FORM4"), Map.entry("FORM5", "FORM6"));

    private final JdbcTemplate jdbc;
    private final AcademicYearRepository years;
    private final ProgrammeRepository programmes;
    private final StudentRepository students;
    private final AnnualBillingService billing;
    private final AuditService audit;

    public record Pupil(Long id, String registrationNo, String name) {
    }

    public record ClassMove(Long classId, String code, String name, Long nextClassId, String nextName, List<Pupil> pupils) {
    }

    public record Preview(Long fromYearId, String fromYear, Long toYearId, String toYear, List<ClassMove> classes, int alreadyDone) {
    }

    public record Move(Long classId, Long nextClassId) {
    }

    public record ApplyInput(Long fromYearId, Long toYearId, List<Move> moves, List<Long> holdBack) {
    }

    public record Applied(int promoted, int repeated, int left, int skipped, int billed) {
    }

    private void requireSchool() {
        String kind = jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null, TenantContext.requireTenantId());
        if (!"SCHOOL".equals(kind)) throw new BusinessRuleException("NOT_A_SCHOOL", "Year-end promotion is for schools; a college moves students on from their results.");
    }

    @Transactional(readOnly = true)
    public Preview preview(Long fromYearId) {
        requireSchool();
        AcademicYear from = fromYearId != null ? years.findById(fromYearId).orElseThrow(() -> new NotFoundException("School year not found"))
                : years.findAll().stream().filter(AcademicYear::isCurrent).findFirst()
                .orElseThrow(() -> new BusinessRuleException("YEAR_REQUIRED", "Set the current school year on the school calendar first."));
        AcademicYear to = years.findAll().stream().filter(y -> y.getStartDate().isAfter(from.getStartDate()))
                .min((a, b) -> a.getStartDate().compareTo(b.getStartDate())).orElse(null);
        List<Map<String, Object>> classes = jdbc.queryForList("select p.id, p.code, p.name, p.active from programmes p order by " + SchoolClassService.ORDER);
        Map<String, Long> byCode = new HashMap<>();
        Map<Long, String> names = new HashMap<>();
        for (var c : classes) {
            byCode.put((String) c.get("code"), ((Number) c.get("id")).longValue());
            names.put(((Number) c.get("id")).longValue(), (String) c.get("name"));
        }
        List<ClassMove> out = new ArrayList<>();
        for (var c : classes) {
            long id = ((Number) c.get("id")).longValue();
            List<Pupil> pupils = jdbc.query("""
                    select s.id, s.registration_no, s.first_name || ' ' || s.surname from students s
                    where s.programme_id = ? and s.status in ('ADMITTED', 'ACTIVE')
                      and not exists (select 1 from school_promotions p where p.student_id = s.id and p.from_year_id = ?)
                    order by s.surname, s.first_name""", (rs, i) -> new Pupil(rs.getLong(1), rs.getString(2), rs.getString(3)), id, from.getId());
            if (pupils.isEmpty() && !Boolean.TRUE.equals(c.get("active"))) continue;
            Long next = byCode.get(NEXT.get((String) c.get("code")));
            out.add(new ClassMove(id, (String) c.get("code"), (String) c.get("name"), next, next == null ? null : names.get(next), pupils));
        }
        Integer done = jdbc.queryForObject("select count(*) from school_promotions where from_year_id = ?", Integer.class, from.getId());
        return new Preview(from.getId(), from.getCode(), to == null ? null : to.getId(), to == null ? null : to.getCode(), out, done == null ? 0 : done);
    }

    @Transactional
    public Applied apply(ApplyInput in) {
        requireSchool();
        AcademicYear from = years.findById(in.fromYearId()).orElseThrow(() -> new NotFoundException("School year not found"));
        AcademicYear to = in.toYearId() == null ? null : years.findById(in.toYearId()).orElseThrow(() -> new NotFoundException("School year not found"));
        if (to != null && !to.getStartDate().isAfter(from.getStartDate())) {
            throw new BusinessRuleException("YEAR_ORDER", "Promote into a later school year than " + from.getCode() + ".");
        }
        if (in.moves() == null || in.moves().isEmpty()) throw new BusinessRuleException("NOTHING_TO_DO", "No class to promote.");
        // b460: one promotion at a time per school, and each class's pupils taken before anyone moves, so that a pupil moved up into
        // the next class is not met again when that class is moved
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtext('school-promotion-' || ?))", Object.class, String.valueOf(TenantContext.requireTenantId()));
        Set<Long> hold = new HashSet<>(in.holdBack() == null ? List.of() : in.holdBack());
        int promoted = 0, repeated = 0, left = 0, skipped = 0, billed = 0;
        Set<Long> seenClasses = new HashSet<>();
        Map<Long, List<Student>> before = new HashMap<>();
        List<Student> current = students.findAll().stream()
                .filter(x -> x.getStatus() == Student.Status.ACTIVE || x.getStatus() == Student.Status.ADMITTED).toList();
        for (Move m : in.moves()) {
            if (!seenClasses.add(m.classId())) throw new BusinessRuleException("CLASS_TWICE", "Each class can be moved only once.");
            before.put(m.classId(), current.stream().filter(x -> x.getProgramme().getId().equals(m.classId())).toList());
        }
        for (Move m : in.moves()) {
            var cls = programmes.findById(m.classId()).orElseThrow(() -> new NotFoundException("Class not found"));
            var next = m.nextClassId() == null ? null : programmes.findById(m.nextClassId()).orElseThrow(() -> new NotFoundException("Class not found"));
            if (next != null && next.getId().equals(cls.getId())) throw new BusinessRuleException("SAME_CLASS", cls.getName() + " cannot move into itself.");
            for (Student s : before.get(m.classId())) {
                Integer seen = jdbc.queryForObject("select count(*) from school_promotions where student_id = ? and from_year_id = ?", Integer.class,
                        s.getId(), from.getId());
                if (seen != null && seen > 0) { skipped++; continue; }
                String outcome;
                Long toProgramme;
                if (hold.contains(s.getId())) {
                    outcome = "REPEATED";
                    toProgramme = cls.getId();
                    repeated++;
                } else if (next == null) {
                    outcome = "LEFT";
                    toProgramme = null;
                    s.setStatus(Student.Status.COMPLETED);
                    left++;
                } else {
                    outcome = "PROMOTED";
                    toProgramme = next.getId();
                    s.setProgramme(next);
                    s.setCurriculumId(null);   // b457: the new class's subjects at the next term registration
                    s.setStatus(Student.Status.ACTIVE);
                    promoted++;
                }
                students.save(s);
                jdbc.update("""
                        insert into school_promotions (tenant_id, from_year_id, to_year_id, student_id, from_programme_id, to_programme_id, outcome, done_by_name)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?)""", from.getId(), to == null ? null : to.getId(), s.getId(), cls.getId(),
                        toProgramme, outcome, CurrentUser.name());
                if (to != null && !"LEFT".equals(outcome) && billing.billStudent(s, to).isPresent()) billed++;
            }
        }
        audit.record("SCHOOL_PROMOTION", "AcademicYear", from.getId(), Map.of("from", from.getCode(), "to", to == null ? "-" : to.getCode(),
                "promoted", promoted, "repeated", repeated, "left", left));
        return new Applied(promoted, repeated, left, skipped, billed);
    }
}
