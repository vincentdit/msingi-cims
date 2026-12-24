package tz.co.msingi.cims.admission.verification;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.imports.ImportService;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Applicants NACTVET has registered (they have NACTVET's registration number) but CIMS has no student for, made CIMS students (b111):
 * as for the students a NACTVET number scan finds, they go into a Students file under Administration › Data import, checked and signed
 * off there by someone other than the person who made it. NACTVET's number is both the registration number and the NACTVET number
 * (confirmed once the file is signed off, as NACTVET gave it); names, sex and date of birth come from NACTVET's verification list;
 * phone, email and next of kin from the particulars CIMS holds; the Form Four index number from NACTVET's list. The year of study
 * follows from the entry year: those whose programme should have ended come in as COMPLETED, for the registry to graduate or correct.
 * Those already students (by NACTVET's number) are linked instead; those whose programme is not in CIMS are listed.
 */
@Service
public class NactvetVerifiedRegistry {

    static final List<String> COLUMNS = List.of("registration_no", "first_name", "middle_name", "surname", "sex", "date_of_birth", "phone", "email",
            "nationality", "programme_code", "entry_year", "intake_code", "year_of_study", "status", "nactvet_reg_no", "index_number", "disability",
            "next_of_kin_name", "next_of_kin_phone", "next_of_kin_relation");

    private final JdbcTemplate jdbc;
    private final ImportService imports;
    private final AuditService audit;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    public NactvetVerifiedRegistry(JdbcTemplate jdbc, ImportService imports, AuditService audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.imports = imports;
        this.audit = audit;
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
        this.write = new TransactionTemplate(txm);
    }

    /** What would happen: students to make, already students (linked now), and those that cannot come in yet. */
    public record Preview(String academicYear, String intake, int toMake, int linked, int active, int completed, List<String> left, String waitingBatchNo) {
    }

    public record Brought(Long batchId, String batchNo, int rows, int errorRows, int linked, List<String> left,
                          tz.co.msingi.cims.platform.imports.LeftOut.Report leftOut) {
    }

    private record Plan(List<Map<String, String>> rows, int linked, List<String> left) {
    }

    public Preview preview(String year, String intake) {
        String in = intake(intake);
        int linked = link(year, in);
        Plan p = read.execute(x -> plan(year, in));
        int completed = (int) p.rows().stream().filter(r -> "COMPLETED".equals(r.get("status"))).count();
        return new Preview(year, in, p.rows().size(), linked, p.rows().size() - completed, completed, p.left(), waiting(year, in));
    }

    /** Makes the Students file for Data import; it does not make students until it is signed off there. */
    public Brought bring(String year, String intake) {
        String in = intake(intake);
        String earlier = waiting(year, in);
        if (earlier != null) {
            throw new BusinessRuleException("ALREADY_BROUGHT", "These students are already in Data import file " + earlier
                    + ": sign it off or discard it there first");
        }
        int linked = link(year, in);
        Plan p = read.execute(x -> plan(year, in));
        List<String> left = new ArrayList<>(p.left());
        tz.co.msingi.cims.platform.imports.LeftOut out = new tz.co.msingi.cims.platform.imports.LeftOut();   // b424
        left.forEach(out::programme);
        if (p.rows().isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_BRING", left.isEmpty()
                    ? "Every applicant NACTVET registered for " + year + " " + in + " is already a student in CIMS" + (linked > 0 ? " (" + linked + " linked now)" : "")
                    : out.summary(true), left.isEmpty() ? null : out.report());
        }
        // rows the import would refuse (a missing date of birth, say) are left out and listed, so the file can be signed off
        ImportService.Checked checked = imports.precheck(ImportService.Kind.STUDENTS, csv(p.rows()).getBytes(StandardCharsets.UTF_8));
        Map<Integer, List<String>> problems = new TreeMap<>();
        checked.errors().forEach(e -> problems.computeIfAbsent(e.row(), k -> new ArrayList<>()).add(e.field() + ": " + e.message()));
        List<Map<String, String>> clean = new ArrayList<>();
        for (int i = 0; i < p.rows().size(); i++) {
            Map<String, String> r = p.rows().get(i);
            List<String> wrong = problems.get(i + 2);                     // row 1 is the header
            if (wrong == null) {
                clean.add(r);
                continue;
            }
            // an index number CIMS already has (an applicant who is not a student yet) is no reason to leave the student out
            if (wrong.stream().allMatch(w -> w.startsWith("index_number:"))) {
                Map<String, String> without = new LinkedHashMap<>(r);
                without.put("index_number", null);
                clean.add(without);
                continue;
            }
            out.student(r, wrong);
        }
        if (clean.isEmpty()) throw new BusinessRuleException("NOTHING_TO_BRING", out.summary(true), out.report());
        ImportService.BatchView b = imports.upload(ImportService.Kind.STUDENTS, fileName(year, in), csv(clean).getBytes(StandardCharsets.UTF_8), null, null);
        write.execute(x -> {
            audit.record("NACTVET_REGISTERED_TO_REGISTRY", "ImportBatch", b.id(), Map.of("year", year, "intake", in, "rows", b.totalRows(),
                    "linked", linked, "left", out.report().total()));
            return null;
        });
        return new Brought(b.id(), b.batchNo(), b.totalRows(), b.errorRows(), linked, out.lines(), out.isEmpty() ? null : out.report());
    }

    /**
     * Rows of applicants NACTVET registered that are already CIMS students by NACTVET's number get linked to them. b478: NACTVET keeps
     * one number for a person across levels, so an earlier-level record (b464) holds it as its earlier number; and where the person
     * has several records, the one in the row's programme is taken, else the latest. Each record is linked to one row at most.
     */
    private int link(String year, String intake) {
        Integer n = write.execute(x -> jdbc.update("""
                with pick as (
                  select distinct on (sid) vid, sid from (
                    select v.id as vid, (select s.id from students s
                        where (upper(s.nactvet_reg_no) = upper(v.nactvet_reg_no) or upper(s.registration_no) = upper(v.nactvet_reg_no)
                               or upper(s.earlier_nactvet_reg_no) = upper(v.nactvet_reg_no))
                          and not exists (select 1 from nactvet_verified_applicants o where o.student_id = s.id)
                        order by (s.programme_id is not distinct from v.programme_id) desc, s.id desc limit 1) as sid
                    from nactvet_verified_applicants v
                    where v.student_id is null and v.academic_year = ? and v.intake = ? and v.nactvet_reg_no is not null) c
                  where sid is not null order by sid, vid)
                update nactvet_verified_applicants v set student_id = pick.sid from pick where v.id = pick.vid""", year, intake));
        return n == null ? 0 : n;
    }

    private Plan plan(String year, String intake) {
        int month = "MARCH".equals(intake) ? 3 : 9;
        String entry = NactvetVerifiedJobs.academicYear(year, intake);
        String intakeCode = intakeFor(month, year);
        if (intakeCode == null) {
            throw new BusinessRuleException("NO_INTAKE", "Add the " + (month == 3 ? "March" : "September") + " intake on the academic calendar first");
        }
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam"));
        List<Map<String, String>> rows = new ArrayList<>();
        List<String> left = new ArrayList<>();
        Map<String, Integer> noProgramme = new TreeMap<>();
        int[] noNumber = {0};
        jdbc.query("""
                select v.id, v.nactvet_reg_no, v.first_name, v.middle_name, v.surname, v.sex, v.user_id, v.nactvet_programme_id, v.applicant_id,
                       p.code as programme_code, p.duration_semesters, p.name as programme_name, s.id as sid,""" + NactvetVerifiedSql.BIO_COLUMNS
                + " from nactvet_verified_applicants v left join programmes p on p.id = v.programme_id" + NactvetVerifiedSql.JOINS
                + " where v.academic_year = ? and v.intake = ? and v.student_id is null and" + NactvetVerifiedSql.REGISTERED
                + " order by v.nactvet_reg_no nulls last, v.surname", rs -> {
            if (rs.getString("nactvet_reg_no") == null) {
                noNumber[0]++;
                return;
            }
            if (rs.getString("programme_code") == null) {
                noProgramme.merge(rs.getString("nactvet_programme_id").isBlank() ? "a programme NACTVET did not name" : "NACTVET programme "
                        + rs.getString("nactvet_programme_id"), 1, Integer::sum);
                return;
            }
            int years = Math.max(1, (rs.getInt("duration_semesters") + 1) / 2);
            // b480: counted from the intake itself: the application year is the calendar year it begins in (March 2026 is 2026), and its
            // years turn in the intake's month, as the NACTVET numbers scan counts
            int[] now = tz.co.msingi.cims.registry.nactvet.NactvetNumberService.yearNow(1, years, Integer.parseInt(year.trim()), month, today);
            boolean done = now[1] == 1;
            Map<String, String> r = new LinkedHashMap<>();
            r.put("registration_no", null);   // b222: CIMS gives the college number at sign-off; NACTVET's number stays the NACTVET number
            r.put("first_name", rs.getString("first_name"));
            r.put("middle_name", rs.getString("middle_name"));
            r.put("surname", rs.getString("surname"));
            String g = rs.getString("bio_gender");
            r.put("sex", g == null ? null : g.substring(0, 1).toUpperCase());
            LocalDate dob = rs.getObject("bio_dob", LocalDate.class);
            r.put("date_of_birth", dob == null ? null : dob.toString());
            r.put("phone", rs.getString("bio_mobile"));
            r.put("email", rs.getString("bio_email"));
            r.put("nationality", rs.getString("bio_nationality"));
            r.put("programme_code", rs.getString("programme_code"));
            r.put("entry_year", entry);
            r.put("intake_code", intakeCode);
            r.put("year_of_study", String.valueOf(now[0]));
            r.put("status", done ? "COMPLETED" : "ACTIVE");
            r.put("nactvet_reg_no", rs.getString("nactvet_reg_no"));
            // the Form Four index number NACTVET keys the applicant by, kept on an applicant record (which needs a phone); an applicant
            // CIMS already has keeps theirs
            r.put("index_number", rs.getObject("applicant_id") == null && rs.getString("bio_mobile") != null ? rs.getString("user_id") : null);
            String impairment = rs.getString("bio_impairment");
            r.put("disability", impairment == null || impairment.equalsIgnoreCase("None") ? null : impairment);
            r.put("next_of_kin_name", rs.getString("bio_nok_name"));
            r.put("next_of_kin_phone", rs.getString("bio_nok_phone"));
            r.put("next_of_kin_relation", rs.getString("bio_nok_relationship"));
            rows.add(r);
        }, year, intake);
        noProgramme.forEach((name, n) -> left.add(n + (n == 1 ? " student" : " students") + " of " + name + ": the programme is not in CIMS"
                + " (or has no NACTVET programme ID)"));
        if (noNumber[0] > 0) {
            left.add(noNumber[0] + " registered at NACTVET without the number in CIMS yet: click Check at NACTVET first");
        }
        return new Plan(rows, 0, left);
    }

    /**
     * The college's intake for the month and the year it starts: an intake named or coded with that year (some colleges keep one per
     * year, "September 2024"), else one with no year in its name, else the first (b112).
     */
    String intakeFor(int month, String year) {
        List<Map<String, Object>> all = jdbc.queryForList("select code, name from intakes where start_month = ? order by active desc, id", month);
        Map<String, Object> best = null;
        for (Map<String, Object> i : all) {
            String text = i.get("code") + " " + i.get("name");
            if (text.contains(year)) return (String) i.get("code");
            if (best == null && !text.matches(".*\\b20\\d\\d\\b.*")) best = i;
        }
        if (best == null && !all.isEmpty()) best = all.get(0);
        return best == null ? null : (String) best.get("code");
    }

    /** A Students file for this year and intake still waiting to be signed off, if any. */
    private String waiting(String year, String intake) {
        return read.execute(x -> jdbc.queryForList("""
                select batch_no from import_batches where kind = 'STUDENTS' and status = 'VALIDATED' and file_name = ? order by id desc limit 1""",
                String.class, fileName(year, intake)).stream().findFirst().orElse(null));
    }

    static String fileName(String year, String intake) {
        return "NACTVET registered " + year + " " + intake + ".csv";
    }

    private static String intake(String intake) {
        String in = intake == null ? "" : intake.trim().toUpperCase();
        if (!NactvetVerifiedService.INTAKES.contains(in)) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        return in;
    }

    static String csv(List<Map<String, String>> rows) {
        StringBuilder csv = new StringBuilder(String.join(",", COLUMNS)).append('\n');
        for (Map<String, String> r : rows) csv.append(String.join(",", COLUMNS.stream().map(k -> cell(r.get(k))).toList())).append('\n');
        return csv.toString();
    }

    private static String cell(String v) {
        if (v == null) return "";
        return v.contains(",") || v.contains("\"") || v.contains("\n") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }
}
