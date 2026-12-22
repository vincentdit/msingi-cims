package tz.co.msingi.cims.academic.school;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * b457: a school's subjects, class by class. A school has no NACTVET module plan: the Academic Teacher lists each class's subjects
 * (Kiswahili, English, Mathematics …) and saving the list is approving it. Underneath, a subject is a module (shared by the classes
 * that take it) and a class's list is an approved curriculum of its class, with every subject in every term; a changed list is a new
 * version, the old one retired, and the pupils of the class take the new list from their next term registration. Term registration,
 * marks and school reports then work as they do for a college.
 */
@Service
@RequiredArgsConstructor
public class SchoolSubjectService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record Subject(Long moduleId, String code, String title) {
    }

    public record ClassSubjects(Long classId, String classCode, String className, Integer version, String savedBy, List<Subject> subjects) {
    }

    public record Overview(List<ClassSubjects> classes, List<Subject> catalogue) {
    }

    public record SubjectInput(String code, String title) {
    }

    public record SaveInput(List<SubjectInput> subjects) {
    }

    private void requireSchool() {
        String kind = jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null, TenantContext.requireTenantId());
        if (!"SCHOOL".equals(kind)) throw new BusinessRuleException("NOT_A_SCHOOL", "Subjects by class are for schools; a college keeps curricula of modules.");
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        requireSchool();
        List<ClassSubjects> out = new ArrayList<>();
        for (Map<String, Object> p : jdbc.queryForList("select p.id, p.code, p.name from programmes p where p.active order by " + SchoolClassService.ORDER)) {
            long id = ((Number) p.get("id")).longValue();
            Map<String, Object> c = jdbc.queryForList("""
                    select id, curriculum_version, approved_by_name from curricula where programme_id = ? and status = 'APPROVED'
                    order by curriculum_version desc limit 1""", id).stream().findFirst().orElse(null);
            List<Subject> subjects = c == null ? List.of() : jdbc.query("""
                    select distinct m.id, m.code, m.title, min(cm.id) over (partition by m.id) as o from curriculum_modules cm join modules m on m.id = cm.module_id
                    where cm.curriculum_id = ? order by o""", (rs, i) -> new Subject(rs.getLong(1), rs.getString(2), rs.getString(3)), c.get("id"));
            out.add(new ClassSubjects(id, (String) p.get("code"), (String) p.get("name"), c == null ? null : ((Number) c.get("curriculum_version")).intValue(),
                    c == null ? null : (String) c.get("approved_by_name"), subjects));
        }
        List<Subject> catalogue = jdbc.query("select id, code, title from modules where active order by title",
                (rs, i) -> new Subject(rs.getLong(1), rs.getString(2), rs.getString(3)));
        return new Overview(out, catalogue);
    }

    /** Saves (approves) a class's subjects; the same list as now changes nothing. */
    @Transactional
    public ClassSubjects save(Long classId, SaveInput in) {
        requireSchool();
        Map<String, Object> cls = jdbc.queryForList("select id, code, name from programmes where id = ?", classId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Class", classId));
        List<SubjectInput> given = in == null || in.subjects() == null ? List.of() : in.subjects();
        if (given.isEmpty()) throw new BusinessRuleException("SUBJECTS_REQUIRED", "List at least one subject for " + cls.get("name") + ".");
        // the subjects as modules: found by code, else by title, else added
        Map<String, Long> byCode = new HashMap<>(), byTitle = new HashMap<>();
        for (Map<String, Object> m : jdbc.queryForList("select id, code, title from modules")) {
            byCode.put(((String) m.get("code")).toUpperCase(Locale.ROOT), ((Number) m.get("id")).longValue());
            byTitle.putIfAbsent(norm((String) m.get("title")), ((Number) m.get("id")).longValue());
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (SubjectInput s : given) {
            String title = s.title() == null ? "" : s.title().strip().replaceAll("\\s+", " ");
            String code = s.code() == null ? "" : s.code().strip().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
            if (title.length() < 2 && code.isEmpty()) continue;
            Long id = !code.isEmpty() ? byCode.get(code) : null;
            if (id == null && title.length() >= 2) id = byTitle.get(norm(title));
            if (id == null) {
                if (title.length() < 2) throw new BusinessRuleException("SUBJECT_NAME_REQUIRED", "Give the subject " + code + " a name.");
                if (title.length() > 200) throw new BusinessRuleException("SUBJECT_NAME_TOO_LONG", "A subject's name is at most 200 characters.");
                if (code.isEmpty()) code = freeCode(title, byCode.keySet());
                else if (!code.matches("[A-Z0-9_\\-]{2,20}")) throw new BusinessRuleException("SUBJECT_CODE_INVALID", "A subject's code is 2 to 20 letters and digits, e.g. MATH.");
                id = jdbc.queryForObject("""
                        insert into modules (tenant_id, code, title, credits, assessment_type) values (cims_current_tenant(), ?, ?, 1, 'GRADED') returning id""",
                        Long.class, code, title);
                byCode.put(code, id);
                byTitle.put(norm(title), id);
            }
            ids.add(id);
        }
        if (ids.isEmpty()) throw new BusinessRuleException("SUBJECTS_REQUIRED", "List at least one subject for " + cls.get("name") + ".");
        Map<String, Object> current = jdbc.queryForList("""
                select id, curriculum_version from curricula where programme_id = ? and status = 'APPROVED' order by curriculum_version desc limit 1""", classId)
                .stream().findFirst().orElse(null);
        if (current != null) {
            List<Long> now = jdbc.queryForList("select module_id from curriculum_modules where curriculum_id = ? group by module_id order by min(id)", Long.class, current.get("id"));
            if (now.equals(new ArrayList<>(ids))) return find(classId);
        }
        // the list applies to every pupil of the class, whatever year they joined: it takes effect from the school's first year
        Long firstYear = jdbc.query("select id from academic_years order by start_date limit 1", rs -> rs.next() ? rs.getLong(1) : null);
        if (firstYear == null) throw new BusinessRuleException("YEAR_REQUIRED", "Add the school year on the school calendar first.");
        Integer last = jdbc.queryForObject("select coalesce(max(curriculum_version), 0) from curricula where programme_id = ?", Integer.class, classId);
        jdbc.update("delete from curricula where programme_id = ? and status = 'DRAFT'", classId);
        String by = CurrentUser.name();
        Long cid = jdbc.queryForObject("""
                insert into curricula (tenant_id, programme_id, curriculum_version, effective_year_id, status, notes, created_by_name, approved_at, approved_by_name)
                values (cims_current_tenant(), ?, ?, ?, 'APPROVED', 'Subjects of the class', ?, now(), ?) returning id""",
                Long.class, classId, last + 1, firstYear, by, by);
        for (Long m : ids) {
            for (int term = 1; term <= 3; term++) {   // every subject in every term, whether the school year has two terms or three
                jdbc.update("""
                        insert into curriculum_modules (tenant_id, curriculum_id, module_id, year_of_study, semester_no, category)
                        values (cims_current_tenant(), ?, ?, 1, ?, 'CORE')""", cid, m, term);
            }
        }
        if (current != null) {
            jdbc.update("update curricula set status = 'RETIRED', retired_at = now() where programme_id = ? and status = 'APPROVED' and id <> ?", classId, cid);
            jdbc.update("update students set curriculum_id = null where programme_id = ? and curriculum_id is not null", classId);
        }
        audit.record("SCHOOL_SUBJECTS_SAVED", "Programme", classId, Map.of("class", cls.get("name"), "version", last + 1, "subjects", ids.size()));
        return find(classId);
    }

    private ClassSubjects find(Long classId) {
        return overview().classes().stream().filter(c -> c.classId().equals(classId)).findFirst().orElseThrow();
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** A short code from the subject's name (Mathematics → MATH, Civics and Moral Education → CME), unique in the school. */
    static String freeCode(String title, Set<String> taken) {
        String[] words = title.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").trim().split("\\s+");
        List<String> big = new ArrayList<>();
        for (String w : words) if (!w.isEmpty() && !Set.of("AND", "OF", "THE", "NA", "YA", "WA", "&").contains(w)) big.add(w);
        String base = big.isEmpty() ? "SUBJ" : big.size() == 1 ? big.get(0).substring(0, Math.min(4, big.get(0).length()))
                : String.join("", big.stream().map(w -> w.substring(0, 1)).toList());
        if (base.length() < 2) base = (base + "SUBJ").substring(0, 4);
        String code = base;
        for (int i = 2; taken.contains(code); i++) code = base + i;
        return code;
    }

    /** Copies one class's subjects to other classes. */
    @Transactional
    public List<ClassSubjects> copy(Long fromClassId, List<Long> toClassIds) {
        ClassSubjects from = find(fromClassId);
        if (from.subjects().isEmpty()) throw new BusinessRuleException("SUBJECTS_REQUIRED", from.className() + " has no subjects to copy.");
        Map<Long, ClassSubjects> done = new LinkedHashMap<>();
        for (Long to : toClassIds == null ? List.<Long>of() : toClassIds) {
            if (to.equals(fromClassId)) continue;
            done.put(to, save(to, new SaveInput(from.subjects().stream().map(s -> new SubjectInput(s.code(), s.title())).toList())));
        }
        return new ArrayList<>(done.values());
    }
}
