package tz.co.msingi.cims.exams;

import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Examination eligibility rules (b199): the college's, and those of departments that set their own (e.g. Health and Allied Sciences
 * asking for more attendance). A student follows the rules of their programme's department, or the college's.
 */
public record EligibilityRuleBook(Rule college, Map<Long, Rule> byDepartment) {

    /** departmentId and departmentName are null for the college's rules. */
    public record Rule(Long departmentId, String departmentName, BigDecimal minAttendancePercent, int attendanceAlertAfterSessions,
                       boolean requiresCa, boolean requiresClearance, BigDecimal caMinPercent) {
        /** b207: the least aggregate CA average in the theory component, and in the practical component where there is one; null for none. */
        public Rule(Long departmentId, String departmentName, BigDecimal minAttendancePercent, int attendanceAlertAfterSessions,
                    boolean requiresCa, boolean requiresClearance) {
            this(departmentId, departmentName, minAttendancePercent, attendanceAlertAfterSessions, requiresCa, requiresClearance, null);
        }
    }

    public Rule of(Student s) {
        if (s == null || s.getProgramme() == null || s.getProgramme().getDepartment() == null) return college;
        return byDepartment.getOrDefault(s.getProgramme().getDepartment().getId(), college);
    }

    /** True when any department's rule (or the college's) asks for it: the lists then show the column. */
    public boolean anyRequiresCa() {
        return college.requiresCa() || byDepartment.values().stream().anyMatch(Rule::requiresCa);
    }

    public boolean anyCaMinimum() {
        return college.caMinPercent() != null || byDepartment.values().stream().anyMatch(r -> r.caMinPercent() != null);
    }

    public boolean anyRequiresClearance() {
        return college.requiresClearance() || byDepartment.values().stream().anyMatch(Rule::requiresClearance);
    }
}
