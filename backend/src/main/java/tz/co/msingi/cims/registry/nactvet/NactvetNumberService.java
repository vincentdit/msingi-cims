package tz.co.msingi.cims.registry.nactvet;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient.Enrolled;
import tz.co.msingi.cims.platform.audit.AuditService;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Students' NACTVET registration numbers from NACTVET's list of enrolled students (FR-REG-07), read the way NOAS pulls it: one page
 * at a time for an academic year and intake. A student found by Form Four index number gets the number when they have none; one found
 * only by name in the same programme is suggested for the Registrar to accept; a different number already in CIMS is reported, never
 * overwritten.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NactvetNumberService {

    public static final int PAGE_SIZE = 200;

    private final JdbcTemplate jdbc;
    private final NactvetEnrolmentClient nactvet;
    private final NactvetCurriculumImporter curricula;
    private final ProgrammeRepository programmes;
    private final AcademicYearRepository years;
    private final AuditService audit;
    private final PlatformTransactionManager txm;

    public enum Outcome { FILLED, SAME, SUGGESTED, DIFFERENT, TAKEN, NOT_IN_CIMS }

    /** A NACTVET student matched (or not) to a CIMS student; {@code reason} explains suggestions and conflicts. */
    public record Line(Outcome outcome, String nactvetRegNo, String nactvetName, String programme, String level, Long studentId,
                       String registrationNo, String name, String currentNactvetRegNo, String reason) {
    }

    public record PageResult(String academicYear, String intake, int pageNumber, int totalPages, long totalRecords, int read, int ours,
                             int filled, int same, List<Line> lines, String message) {
    }

    private record Ours(long id, String regNo, String first, String middle, String surname, LocalDate dob, String nactvetRegNo, long programmeId,
                        String index, Integer indexYear) {
        String name() {
            return String.join(" ", java.util.stream.Stream.of(first, middle, surname).filter(Objects::nonNull).toList());
        }
    }

    /** One page of NACTVET's enrolled students for the academic year and intake, matched to this institution's students. */
    public PageResult pull(Long academicYearId, String intakeIn, int pageNumber) {
        String intake = intakeIn == null ? "SEPT" : intakeIn.trim().toUpperCase(Locale.ROOT);
        if (!intake.equals("SEPT") && !intake.equals("MARCH")) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        if (pageNumber < 1) throw new BusinessRuleException("PAGE_INVALID", "Pages start at 1");
        String year = read(x -> NactvetCurriculumImporter.nactvetYear(years.findById(academicYearId == null ? -1L : academicYearId)
                .orElseThrow(() -> new NotFoundException("Academic year", academicYearId))));
        // NACTVET is asked outside any database transaction
        NactvetEnrolmentClient.Page page = nactvet.enrolled(year, intake, pageNumber, PAGE_SIZE);
        PageResult r = write(x -> match(year, intake, page));
        return r;
    }

    private PageResult match(String year, String intake, NactvetEnrolmentClient.Page page) {
        Map<String, Long> programmeByNactvetId = new HashMap<>();
        Map<Long, String> programmeCode = new HashMap<>();
        for (Programme p : programmes.findAll()) {
            programmeCode.put(p.getId(), p.getCode());
            if (p.getAwardFamily() == Programme.AwardFamily.NTA) curricula.nactvetIdOf(p).ifPresent(id -> programmeByNactvetId.put(id.toLowerCase(Locale.ROOT), p.getId()));
        }
        List<Ours> students = jdbc.query("""
                select s.id, s.registration_no, s.first_name, s.middle_name, s.surname, s.date_of_birth, s.nactvet_reg_no, s.programme_id,
                       a.necta_index_number, a.necta_exam_year
                from students s left join applicants a on a.id = s.applicant_id""", (rs, i) -> new Ours(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getString(7), rs.getLong(8), rs.getString(9),
                (Integer) rs.getObject(10, Integer.class)));
        Map<String, List<Ours>> byIndex = new HashMap<>();
        Map<String, Ours> byNumber = new HashMap<>();
        for (Ours o : students) {
            if (o.index() != null) byIndex.computeIfAbsent(o.index().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(o);
            if (o.nactvetRegNo() != null) byNumber.put(o.nactvetRegNo().toUpperCase(Locale.ROOT), o);
        }
        List<Line> lines = new ArrayList<>();
        int ours = 0, filled = 0, same = 0;
        for (Enrolled e : page.students()) {
            String number = e.registrationNumber().toUpperCase(Locale.ROOT);
            String nName = String.join(" ", java.util.stream.Stream.of(e.firstName(), e.middleName(), e.surname()).filter(Objects::nonNull).toList());
            Long programmeId = e.programmeId() == null ? null : programmeByNactvetId.get(e.programmeId().toLowerCase(Locale.ROOT));
            Ours match = byIndex(e, byIndex);
            if (match == null && programmeId == null) continue;              // another institution's student
            ours++;
            Ours holder = byNumber.get(number);
            if (match != null) {
                Line base = line(null, number, nName, e, match, programmeCode, null);
                if (number.equalsIgnoreCase(match.nactvetRegNo() == null ? "" : match.nactvetRegNo())) {
                    same++;
                    continue;
                }
                if (match.nactvetRegNo() != null) {
                    lines.add(with(base, Outcome.DIFFERENT, "CIMS has " + match.nactvetRegNo() + "; NACTVET lists " + number + " for the same index number"));
                } else if (holder != null && holder.id() != match.id()) {
                    lines.add(with(base, Outcome.TAKEN, number + " is already the NACTVET number of " + holder.regNo()));
                } else {
                    jdbc.update("update students set nactvet_reg_no = ?, updated_at = now() where id = ? and nactvet_reg_no is null", number, match.id());
                    audit.record("STUDENT_NACTVET_NUMBER_SET", "Student", match.id(), Map.of("to", number, "from", "NACTVET enrolment " + year + " " + intake));
                    byNumber.put(number, match);
                    filled++;
                    lines.add(with(base, Outcome.FILLED, "Same Form Four index number"));
                }
                continue;
            }
            if (holder != null) {
                if (holder.programmeId() == programmeId) same++;
                else lines.add(line(Outcome.TAKEN, number, nName, e, holder, programmeCode, number + " is the NACTVET number of " + holder.regNo()
                        + ", in another programme"));
                continue;
            }
            // same programme and names, no index number to go by: the Registrar decides
            List<Ours> byName = students.stream().filter(o -> o.programmeId() == programmeId && o.nactvetRegNo() == null && sameName(o, e)).toList();
            if (byName.size() == 1) {
                Ours o = byName.get(0);
                lines.add(line(Outcome.SUGGESTED, number, nName, e, o, programmeCode, o.index() == null
                        ? "Same names and programme; no Form Four index number in CIMS to confirm" : "Same names and programme; index numbers differ"));
            } else {
                lines.add(line(Outcome.NOT_IN_CIMS, number, nName, e, null, programmeCode, byName.isEmpty()
                        ? "No student in CIMS with these names in " + programmeCode.get(programmeId) : byName.size() + " students in CIMS have these names"));
            }
        }
        audit.record("NACTVET_NUMBERS_PULLED", "AcademicYear", null, Map.of("academicYear", year, "intake", intake, "page", page.pageNumber(),
                "read", page.students().size(), "ours", ours, "filled", filled));
        return new PageResult(year, intake, page.pageNumber(), page.totalPages(), page.totalRecords(), page.students().size(), ours, filled, same, lines,
                page.message());
    }

    private static final java.util.regex.Pattern INDEX = java.util.regex.Pattern.compile("^([SP]\\d{4}/\\d{4})(?:/(\\d{4}))?$");

    /** The CIMS student with this Form Four index number (and year, when NACTVET gives it), as S0101/0023 or S0101/0023/2020. */
    static Ours byIndex(Enrolled e, Map<String, List<Ours>> byIndex) {
        if (e.indexNumber() == null) return null;
        java.util.regex.Matcher m = INDEX.matcher(e.indexNumber().trim().toUpperCase(Locale.ROOT).replace('-', '/').replace('.', '/'));
        if (!m.matches()) return null;
        Integer year = m.group(2) == null ? null : Integer.valueOf(m.group(2));
        List<Ours> same = byIndex.getOrDefault(m.group(1), List.of()).stream()
                .filter(o -> year == null || o.indexYear() == null || o.indexYear().equals(year)).toList();
        return same.size() == 1 ? same.get(0) : null;
    }

    private static boolean sameName(Ours o, Enrolled e) {
        if (e.firstName() == null || e.surname() == null) return false;
        if (!norm(o.first()).equals(norm(e.firstName())) || !norm(o.surname()).equals(norm(e.surname()))) return false;
        return o.dob() == null || e.dateOfBirth() == null || o.dob().equals(e.dateOfBirth());
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
    }

    private static Line line(Outcome outcome, String number, String nName, Enrolled e, Ours o, Map<Long, String> codes, String reason) {
        return new Line(outcome, number, nName, e.programmeName(), e.level(), o == null ? null : o.id(), o == null ? null : o.regNo(),
                o == null ? null : o.name(), o == null ? null : o.nactvetRegNo(), reason);
    }

    private static Line with(Line l, Outcome outcome, String reason) {
        return new Line(outcome, l.nactvetRegNo(), l.nactvetName(), l.programme(), l.level(), l.studentId(), l.registrationNo(), l.name(),
                l.currentNactvetRegNo(), reason);
    }

    private <T> T read(org.springframework.transaction.support.TransactionCallback<T> work) {
        TransactionTemplate t = new TransactionTemplate(txm);
        t.setReadOnly(true);
        return t.execute(work);
    }

    private <T> T write(org.springframework.transaction.support.TransactionCallback<T> work) {
        return new TransactionTemplate(txm).execute(work);
    }
}
