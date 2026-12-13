package tz.co.msingi.cims.registry.progression;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.academic.curriculum.Semester;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ResultSheetService;
import tz.co.msingi.cims.exams.ResultSheetService.FailedModule;
import tz.co.msingi.cims.exams.ResultSheetService.FinalSemester;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * b322: year-end progression and carried-over modules. When the results of a student's year are confirmed (after supplementary and
 * special examinations where there were any), the student:
 * <ul>
 *   <li>moves to the next year of study when every semester of the year ended in PASS or CARRY OVER, taking the modules still failed
 *       with them (registered again, as carried over, in the same semester of a later year, until passed);</li>
 *   <li>stays in the year to repeat it on REPEAT;</li>
 *   <li>has finished the programme when it was the final year;</li>
 *   <li>is held (nothing changes) while a semester has no confirmed result, or ended in supplementary, special or incomplete
 *       examinations still to sit, or in discontinuation (a status change for Registry).</li>
 * </ul>
 * Registry runs it for a programme and year (preview, then apply); semester registration runs it for a student it was not run for.
 */
@Service
@RequiredArgsConstructor
public class ProgressionService {

    private final ResultSheetService results;
    private final StudentRepository students;
    private final AcademicYearRepository years;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /** MOVES, REPEATS, COMPLETED (applied as MOVED, REPEATS, COMPLETED); HELD and NONE change nothing. */
    public record Outcome(String kind, short fromYear, short toYear, Long academicYearId, String academicYear, String reason,
                          List<FailedModule> carried) {
        public boolean applies() {
            return kind.equals("MOVES") || kind.equals("REPEATS") || kind.equals("COMPLETED");
        }

        static Outcome none(short year, String reason) {
            return new Outcome("NONE", year, year, null, null, reason, List.of());
        }
    }

    public record Line(Long studentId, String registrationNo, String name, Outcome outcome, String done) {
    }

    public record Preview(Long academicYearId, String academicYear, Long programmeId, List<Line> lines, Map<String, Integer> counts) {
    }

    public record Applied(int moved, int repeats, int completed, int held, int alreadyDone) {
    }

    // ------------------------------------------------------------------ one student

    /** The modules a student still carries: failed in a CARRY OVER result and not passed since. */
    @Transactional(readOnly = true)
    public List<Carried> carried(Long studentId) {
        return carried(results.finalSemesters(studentId));
    }

    static List<Carried> carried(List<FinalSemester> fs) {
        Set<Long> passedLater = new HashSet<>();
        List<Carried> out = new ArrayList<>();
        // newest first: a module passed later is no longer carried
        for (int i = fs.size() - 1; i >= 0; i--) {
            FinalSemester f = fs.get(i);
            if ("CARRY_OVER".equals(f.decision())) {
                for (FailedModule m : f.failed()) {
                    if (!passedLater.contains(m.moduleId()) && out.stream().noneMatch(c -> c.module().moduleId().equals(m.moduleId()))) {
                        out.add(new Carried(m, f.semesterNo(), f.yearOfStudy(), f.academicYear()));
                    }
                }
            }
            passedLater.addAll(f.passed());
        }
        out.sort(Comparator.comparing((Carried c) -> c.fromYearOfStudy()).thenComparing(c -> c.module().code()));
        return out;
    }

    /** A carried-over module: the semester number it is taken again in, and where it was failed. */
    public record Carried(FailedModule module, short semesterNo, short fromYearOfStudy, String failedIn) {
    }

    /** What the end of the student's latest year with confirmed results means for them (not saved). */
    @Transactional(readOnly = true)
    public Outcome evaluate(Student s, Long academicYearId) {
        return decide(results.finalSemesters(s.getId()), s.getYearOfStudy(), s.getProgramme().getId(), s.getProgramme().getDurationSemesters(), academicYearId);
    }

    /** The decision from a student's confirmed semester results (oldest first), their year of study and the programme's length. */
    static Outcome decide(List<FinalSemester> fs, short year, Long programmeId, int durationSemesters, Long academicYearId) {
        List<FinalSemester> thisYear = fs.stream().filter(f -> f.yearOfStudy() == year && f.programmeId().equals(programmeId)
                && (academicYearId == null || f.academicYearId().equals(academicYearId))).toList();
        if (thisYear.isEmpty()) return Outcome.none(year, "No confirmed results for year " + year);
        // the latest academic year of results at this year of study
        FinalSemester last = thisYear.get(thisYear.size() - 1);
        Long ay = last.academicYearId();
        List<FinalSemester> ofYear = thisYear.stream().filter(f -> f.academicYearId().equals(ay)).toList();
        int duration = Math.max(1, durationSemesters);
        int semestersInYear = Math.max(1, Math.min(2, duration - (year - 1) * 2));
        Set<Short> have = new HashSet<>();
        ofYear.forEach(f -> have.add(f.semesterNo()));
        for (short n = 1; n <= semestersInYear; n++) {
            if (!have.contains(n)) {
                return new Outcome("HELD", year, year, ay, last.academicYear(), "Semester " + n + " of year " + year + " has no confirmed result yet", List.of());
            }
        }
        for (FinalSemester f : ofYear) {
            switch (f.decision()) {
                case "SUPPLEMENTARY", "SPECIAL_EXAM", "INCOMPLETE" -> {
                    return new Outcome("HELD", year, year, ay, last.academicYear(), "Semester " + f.semesterNo() + ": "
                            + f.decision().toLowerCase().replace('_', ' ') + " examinations still to sit", List.of());
                }
                case "DISCONTINUE" -> {
                    return new Outcome("HELD", year, year, ay, last.academicYear(), "Semester " + f.semesterNo()
                            + ": discontinued (Registry records the status change)", List.of());
                }
                default -> {
                }
            }
        }
        if (ofYear.stream().anyMatch(f -> f.decision().equals("REPEAT"))) {
            return new Outcome("REPEATS", year, year, ay, last.academicYear(), "Repeats year " + year, List.of());
        }
        List<FailedModule> carried = carried(fs).stream().map(Carried::module).toList();
        int years = (duration + 1) / 2;
        if (year >= years) {
            return new Outcome("COMPLETED", year, year, ay, last.academicYear(), carried.isEmpty() ? "Finished the programme"
                    : "Finished the final year, still carrying " + carried.size() + " module(s)", carried);
        }
        short next = (short) (year + 1);
        return new Outcome("MOVES", year, next, ay, last.academicYear(), carried.isEmpty() ? "Moves to year " + next
                : "Moves to year " + next + ", carrying " + carried.size() + " module(s)", carried);
    }

    /**
     * Semester registration: a student registering in a later academic year than their latest year of results, for which progression
     * was not run, is moved first. Returns the outcome applied (or NONE).
     */
    @Transactional
    public Outcome applyIfDue(Student s, Semester sem) {
        Outcome o = due(s, sem);
        if (o.applies()) apply(s, o, true);
        return o;   // HELD: the caller stops the registration
    }

    /** What applyIfDue would do, without saving (for the student's registration page). */
    @Transactional(readOnly = true)
    public Outcome due(Student s, Semester sem) {
        if (s.getStatus() != Student.Status.ACTIVE) return Outcome.none(s.getYearOfStudy(), "Not active");
        Outcome o = evaluate(s, null);
        if (o.kind().equals("NONE")) return o;
        AcademicYear ay = years.findById(o.academicYearId()).orElseThrow();
        if (!ay.getStartDate().isBefore(sem.getAcademicYear().getStartDate())) return Outcome.none(s.getYearOfStudy(), "Same academic year");
        if (done(s.getId(), o.academicYearId()).isPresent()) return Outcome.none(s.getYearOfStudy(), "Already done");
        return o;
    }

    private Optional<String> done(Long studentId, Long academicYearId) {
        return jdbc.query("select outcome || ' by ' || decided_by_name from year_progressions where student_id = ? and academic_year_id = ?",
                (rs, i) -> rs.getString(1), studentId, academicYearId).stream().findFirst();
    }

    private void apply(Student s, Outcome o, boolean automatic) {
        String outcome = switch (o.kind()) {
            case "MOVES" -> "MOVED";
            case "REPEATS" -> "REPEATS";
            default -> "COMPLETED";
        };
        jdbc.update("""
                insert into year_progressions (tenant_id, student_id, academic_year_id, from_year, to_year, outcome, carried_modules, automatic, decided_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)""", s.getId(), o.academicYearId(), o.fromYear(), o.toYear(), outcome,
                o.carried().size(), automatic, automatic ? "CIMS (at semester registration)" : CurrentUser.name());
        if (o.toYear() != s.getYearOfStudy()) s.setYearOfStudy(o.toYear());
        students.save(s);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("academicYear", o.academicYear());
        d.put("from", o.fromYear());
        d.put("to", o.toYear());
        d.put("outcome", outcome);
        d.put("carried", o.carried().stream().map(FailedModule::code).toList());
        d.put("automatic", automatic);
        audit.record("YEAR_PROGRESSION", "Student", s.getId(), d);
    }

    // ------------------------------------------------------------------ Registry, for a programme and a year

    @Transactional(readOnly = true)
    public Preview preview(Long academicYearId, Long programmeId) {
        AcademicYear ay = years.findById(academicYearId).orElseThrow(() -> new NotFoundException("Academic year", academicYearId));
        List<Line> lines = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Student s : candidates(academicYearId, programmeId)) {
            Optional<String> done = done(s.getId(), academicYearId);
            Outcome o = done.isPresent() ? Outcome.none(s.getYearOfStudy(), "Already done") : evaluate(s, academicYearId);
            if (done.isEmpty() && o.kind().equals("NONE")) continue;
            String k = done.isPresent() ? "DONE" : o.kind();
            counts.merge(k, 1, Integer::sum);
            lines.add(new Line(s.getId(), s.getRegistrationNo(), s.fullName(), o, done.orElse(null)));
        }
        lines.sort(Comparator.comparing((Line l) -> order(l.done() != null ? "DONE" : l.outcome().kind())).thenComparing(Line::registrationNo));
        return new Preview(ay.getId(), ay.getCode(), programmeId, lines, counts);
    }

    @Transactional
    public Applied applyAll(Long academicYearId, Long programmeId) {
        years.findById(academicYearId).orElseThrow(() -> new NotFoundException("Academic year", academicYearId));
        int moved = 0, repeats = 0, completed = 0, held = 0, already = 0;
        for (Student s : candidates(academicYearId, programmeId)) {
            if (done(s.getId(), academicYearId).isPresent()) {
                already++;
                continue;
            }
            Outcome o = evaluate(s, academicYearId);
            if (o.kind().equals("NONE")) continue;
            if (!o.applies()) {
                held++;
                continue;
            }
            apply(s, o, false);
            switch (o.kind()) {
                case "MOVES" -> moved++;
                case "REPEATS" -> repeats++;
                default -> completed++;
            }
        }
        if (moved + repeats + completed == 0 && held == 0 && already == 0) {
            throw new BusinessRuleException("NOTHING_TO_PROGRESS", "No active student has confirmed results in that year");
        }
        return new Applied(moved, repeats, completed, held, already);
    }

    /** Active students with a semester result on a confirmed sheet of the year (of the programme, when given). */
    private List<Student> candidates(Long academicYearId, Long programmeId) {
        List<Long> ids = jdbc.queryForList("""
                select distinct s.id from students s
                join semester_results r on r.student_id = s.id
                join result_sheets sh on sh.id = r.result_sheet_id and sh.status in ('CONFIRMED', 'PUBLISHED')
                join semesters se on se.id = sh.semester_id
                where se.academic_year_id = ? and s.status = 'ACTIVE' and (?::bigint is null or s.programme_id = ?)""",
                Long.class, academicYearId, programmeId, programmeId);
        return students.findAllById(ids);
    }

    private static int order(String kind) {
        return switch (kind) {
            case "HELD" -> 0;
            case "REPEATS" -> 1;
            case "MOVES" -> 2;
            case "COMPLETED" -> 3;
            default -> 4;
        };
    }

    static BigDecimal credits(List<FailedModule> l) {
        return l.stream().map(FailedModule::credits).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
