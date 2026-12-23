package tz.co.msingi.cims.platform.imports;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.admission.service.NectaIndex;
import tz.co.msingi.cims.admission.service.PhoneNumbers;
import tz.co.msingi.cims.platform.imports.ImportService.Checked;
import tz.co.msingi.cims.platform.imports.ImportService.Kind;
import tz.co.msingi.cims.platform.imports.ImportService.Problem;
import tz.co.msingi.cims.registry.Student;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Row-by-row checks of an import file against the rules and the data already in CIMS. */
@Component
@RequiredArgsConstructor
class ImportValidator {

    static final Map<Kind, List<String>> COLUMNS = Map.of(
            Kind.STUDENTS, List.of("registration_no", "first_name", "middle_name", "surname", "sex", "date_of_birth", "phone", "email",
                    "nationality", "programme_code", "entry_year", "intake_code", "year_of_study", "status", "campus_code", "nactvet_reg_no", "index_number",
                    "exam_year", "avn", "region", "district", "postal_address", "disability", "next_of_kin_name", "next_of_kin_phone", "next_of_kin_relation",
                    "continues_registration_no"),   // b289: the student's record at the level before
            Kind.DETAILS, List.of("registration_no", "nactvet_reg_no", "index_number", "exam_year", "avn", "phone", "email", "region", "district", "postal_address",
                    "disability", "next_of_kin_name", "next_of_kin_phone", "next_of_kin_relation"),
            Kind.RESULTS, List.of("registration_no", "academic_year", "semester", "year_of_study", "module_code", "module_title", "credits",
                    "marks", "grade", "points", "gpa", "cgpa", "decision"),
            Kind.BALANCES, List.of("registration_no", "amount", "as_at", "description", "payment_reference", "payment_method"),
            // b228: payments made outside CIMS, several per student
            Kind.PAYMENTS, List.of("registration_no", "amount", "paid_date", "payment_method", "payment_reference", "description"),
            Kind.SELECTIONS, SelectionTemplate.COLUMNS.stream().map(SelectionTemplate::csvName).toList(),
            // b136: graduates from before CIMS (their students and results are imported first)
            Kind.GRADUATES, List.of("registration_no", "graduation_year", "ceremony_date", "award_name", "classification", "cgpa", "completed_semester",
                    "certificate_no", "avn"));

    static final Map<Kind, List<String>> EXAMPLES = Map.of(
            Kind.STUDENTS, List.of("DEMO/NTA4/24/0001", "Asha", "Juma", "Mwinyi", "F", "2005-03-14", "0700345678", "", "Tanzanian",
                    "ODIT", "2024/2025", "SEPTEMBER", "2", "ACTIVE", "", "NS9999/0024/2021", "S9999/0023", "2021", "", "Pwani", "Kibaha", "",
                    "", "Juma Mwinyi", "0700321098", "Father"),
            Kind.DETAILS, List.of("DEMO/NTA4/24/0001", "NS9999/0024/2021", "S9999/0023", "2021", "", "", "", "", "", "", "", "", "", ""),
            Kind.RESULTS, List.of("DEMO/NTA4/24/0001", "2024/2025", "1", "1", "ITU 04101", "Computer Applications", "12", "68", "B", "3", "3.4", "3.4", "PASS"),
            Kind.BALANCES, List.of("DEMO/NTA4/24/0001", "350000", "2026-06-30", "Fees balance from the old system", "RCT/2026/00451", "M-Pesa"),
            Kind.PAYMENTS, List.of("DEMO/NTA4/24/0001", "200000", "01/10/2026", "NMB", "GWX103518057708", "Fees instalment 1"),
            Kind.SELECTIONS, SelectionTemplate.COLUMNS.stream().map(SelectionTemplate.Col::example).toList(),
            Kind.GRADUATES, List.of("DEMO/NTA6/21/0001", "2024", "2024-11-23", "Ordinary Diploma in Information Technology", "Upper Second Class", "3.8",
                    "2023/2024 Semester 2", "CERT/2024/0001", "AVN0001234"));

    private static final Pattern YEAR = Pattern.compile("^(\\d{4})(?:\\s*[/-]\\s*(\\d{2}|\\d{4}))?$");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    // day first, as Tanzania writes dates; the month as a number or a name (b117)
    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE, strict("uuuu-M-d"),
            strict("uuuu/M/d"), strict("uuuu.M.d"), strict("d/M/uuuu"),
            strict("d-M-uuuu"), strict("d.M.uuuu"), strict("d M uuuu"),
            caseless("d MMM uuuu"), caseless("d-MMM-uuuu"), caseless("d/MMM/uuuu"), caseless("d MMMM uuuu"), caseless("d-MMMM-uuuu"),
            caseless("MMM d uuuu"), caseless("MMMM d uuuu"));

    private static DateTimeFormatter caseless(String pattern) {
        return new java.time.format.DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.ENGLISH)
                .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    }

    private static DateTimeFormatter strict(String pattern) {
        return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).withResolverStyle(java.time.format.ResolverStyle.STRICT);
    }

    private final JdbcTemplate jdbc;
    private final tz.co.msingi.cims.reference.GeographyService geo;

    Checked check(Kind kind, List<Map<String, String>> rows, Long windowId) {
        Ctx c = new Ctx();
        List<Map<String, String>> out = new ArrayList<>();
        int seenRows = 0;
        for (Map<String, String> r : rows) {
            int line = Integer.parseInt(r.getOrDefault("_row", "0"));
            ImportProgress.current().at(ImportProgress.Stage.CHECKING, seenRows++, rows.size(), "Row " + line);
            Map<String, String> clean = new LinkedHashMap<>();
            clean.put("_row", String.valueOf(line));
            switch (kind) {
                case STUDENTS -> student(c, line, r, clean);
                case RESULTS -> result(c, line, r, clean);
                case BALANCES -> balance(c, line, r, clean);
                case PAYMENTS -> payment(c, line, r, clean);
                case SELECTIONS -> selection(c, line, r, clean, windowId);
                case DETAILS -> details(c, line, r, clean);
                case GRADUATES -> graduate(c, line, r, clean);
            }
            if (clean.remove("_skip") == null) out.add(clean);
        }
        if (c.skipped > 0) {
            c.notes.add(c.skipped + (c.skipped == 1 ? " row has" : " rows have") + " nothing filled in and " + (c.skipped == 1 ? "is" : "are") + " skipped");
            if (out.isEmpty()) c.err(0, "registration_no", "Nothing to change: fill in at least one detail");
        }
        if (kind == Kind.RESULTS) consistentSemesters(c, out);
        if (c.alreadyInCims > 0) {   // b468
            c.notes.add(c.alreadyInCims + (c.alreadyInCims == 1 ? " student is" : " students are") + " already in CIMS in the same programme"
                    + " (same NACTVET number and names) and left out of this file" + (out.isEmpty() ? ": nothing else to bring in, so the file can be discarded" : ""));
        }
        if (c.newLevels > 0) {   // b466
            c.notes.add(c.newLevels + (c.newLevels == 1 ? " student goes" : " students go") + " on to the next level of a student already in CIMS"
                    + " (same NACTVET number and names, a higher NTA level): a new record that continues the earlier one, which hands over the number");
        }
        if (c.earlierLevels > 0) {   // b464
            c.notes.add(c.earlierLevels + (c.earlierLevels == 1 ? " student comes" : " students come") + " in as the completed earlier level of a student"
                    + " already in CIMS (same NACTVET number and names, a lower NTA level or an earlier course); the later record continues it");
        }
        if (c.missingPhones > 0) {
            c.notes.add(c.missingPhones + (c.missingPhones == 1 ? " student has" : " students have") + " no phone number: no SMS reaches them until one is"
                    + " added (Student details import, or the student record)");
        }
        return new Checked(out, c.errors, new ArrayList<>(c.notes));
    }

    // ---------------------------------------------------------------- students

    private void student(Ctx c, int line, Map<String, String> r, Map<String, String> out) {
        // b222: optional; left empty, CIMS gives the college's registration number in its format at sign-off
        String reg = text(c, line, r, "registrationno", "registration_no", 30, false);
        if (reg != null) {
            if (!c.seen.add("reg:" + reg.toUpperCase())) c.err(line, "registration_no", "Appears twice in the file");
            else if (count("select count(*) from students where upper(registration_no) = upper(?)", reg) > 0) c.err(line, "registration_no", "Already in CIMS");
            out.put("registrationNo", reg);
        }
        out.put("firstName", text(c, line, r, "firstname", "first_name", 60, true));
        out.put("middleName", text(c, line, r, "middlename", "middle_name", 60, false));
        out.put("surname", text(c, line, r, "surname", "surname", 60, true));
        out.put("sex", sex(c, line, r));
        LocalDate dob = date(c, line, r, "dateofbirth", "date_of_birth", true);
        // b438: a school's pupils start at about 2 years old (pre-primary); a college's students at 10
        if (dob != null && (dob.isAfter(LocalDate.now().minusYears(school(c) ? 2 : 10)) || dob.isBefore(LocalDate.now().minusYears(90)))) {
            c.err(line, "date_of_birth", "Not a likely date of birth");
        }
        out.put("dateOfBirth", dob == null ? null : dob.toString());
        // optional: NACTVET gives no phone for students brought in from its list; a student without one gets no SMS until one is added
        String phone = phone(c, line, r, false);
        if (phone == null && r.get("phone") == null) c.missingPhones++;
        out.put("phone", phone);
        String email = text(c, line, r, "email", "email", 120, false);
        if (email != null && !EMAIL.matcher(email).matches()) c.err(line, "email", "Not an email address");
        out.put("email", email);
        String nat = text(c, line, r, "nationality", "nationality", 60, false);
        out.put("nationality", nat == null ? "Tanzanian" : nat);
        out.put("programmeCode", programme(c, line, r, null));
        String year = academicYear(c, line, r, "entryyear", "entry_year");
        if (year != null && count("select count(*) from academic_years where code = ?", year) == 0) c.notes.add("Academic year " + year + " will be added to CIMS for the migrated students");
        out.put("entryYear", year);
        out.put("intakeCode", lookup(c, line, r, "intakecode", "intake_code", "select count(*) from intakes where upper(code) = upper(?)", "No intake with this code"));
        Integer yos = integer(c, line, r, "yearofstudy", "year_of_study", 1, 8, true);
        out.put("yearOfStudy", yos == null ? null : yos.toString());
        String status = r.get("status") == null ? "ACTIVE" : r.get("status").trim().toUpperCase();
        try {
            Student.Status.valueOf(status);
        } catch (IllegalArgumentException e) {
            c.err(line, "status", "Use one of " + Arrays.toString(Student.Status.values()));
        }
        out.put("status", status);
        out.put("campusCode", r.get("campuscode") == null ? null
                : lookup(c, line, r, "campuscode", "campus_code", "select count(*) from campuses where upper(code) = upper(?)", "No campus with this code"));
        // b289: a student going on to the next NTA level: a new record that continues the earlier one, which hands it NACTVET's number
        Long continues = null;
        if (r.get("continuesregistrationno") != null && !r.get("continuesregistrationno").isBlank()) {
            String before = lookup(c, line, r, "continuesregistrationno", "continues_registration_no",
                    "select count(*) from students where upper(registration_no) = upper(?)", "No student with this registration number");
            if (before != null) {
                continues = jdbc.queryForList("select id from students where upper(registration_no) = upper(?)", Long.class, before).stream().findFirst().orElse(null);
                if (!c.seen.add("continues:" + before.toUpperCase())) c.err(line, "continues_registration_no", "Appears twice in the file");
                else if (count("select count(*) from students where continued_from_student_id = ?", continues) > 0) {
                    c.err(line, "continues_registration_no", "Already continued by another record");
                }
            }
            out.put("continuesRegistrationNo", before);
        }
        // b464: NACTVET's list of an earlier year, brought in after the student's later level is already in CIMS: this row is the level before
        Long laterLevel = continues == null ? earlierLevel(c, r, out) : null;
        if (out.containsKey("_skip")) return;   // b468: already in CIMS in this programme
        if (laterLevel != null && out.get("continuesRegistrationNo") != null) {
            // b466: the other way round: the row is the level after the student's latest record in CIMS, which it continues
            if (!c.seen.add("continues:" + out.get("continuesRegistrationNo").toUpperCase(Locale.ROOT))) c.err(line, "continues_registration_no", "Appears twice in the file");
            continues = laterLevel;
            laterLevel = null;
        }
        c.earlierLevel = laterLevel != null;
        try {
            extras(c, line, r, out, continues != null ? continues : laterLevel);
        } finally {
            c.earlierLevel = false;
        }
    }

    /** A record of the same person at another NTA level, sharing the NACTVET number. */
    private record Level(Long id, String regNo, String first, String surname, int level, String family, Long continuedFrom, String programme, String year) {
    }

    /**
     * b464: the student already in CIMS whom this row precedes: the row's NACTVET number is held by a chain of the same person's levels
     * (the latest holds it, earlier ones keep it as their earlier number), the names are the same, and the row's level is below a level in
     * the chain and equal to none. The row then comes in as the completed level before that record, between it and the one it continued.
     */
    private Long earlierLevel(Ctx c, Map<String, String> r, Map<String, String> out) {
        String number = r.get("nactvetregno") == null ? null : r.get("nactvetregno").trim().toUpperCase(Locale.ROOT);
        String code = out.get("programmeCode");
        if (number == null || number.isEmpty() || code == null || out.get("firstName") == null || out.get("surname") == null) return null;
        List<Map<String, Object>> prog = jdbc.queryForList("select award_level, award_family from programmes where upper(code) = upper(?)", code);
        if (prog.isEmpty() || prog.get(0).get("award_level") == null) return null;
        int level = ((Number) prog.get(0).get("award_level")).intValue();
        String family = (String) prog.get(0).get("award_family");
        List<Level> chain = jdbc.query("""
                select s.id, s.registration_no, s.first_name, s.surname, p.award_level, p.award_family, s.continued_from_student_id, p.code, y.code
                from students s join programmes p on p.id = s.programme_id join academic_years y on y.id = s.entry_academic_year_id
                where upper(s.nactvet_reg_no) = ? or upper(s.earlier_nactvet_reg_no) = ?""", (rs, i) -> new Level(rs.getLong(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getInt(5), rs.getString(6), (Long) rs.getObject(7, Long.class), rs.getString(8), rs.getString(9)),
                number, number);
        // b468: NACTVET lists a student in every year of a programme; the person already has a record in this programme: nothing to bring in
        if (chain.stream().anyMatch(l -> code.equalsIgnoreCase(l.programme()) && sameName(l.first(), out.get("firstName")) && sameName(l.surname(), out.get("surname")))) {
            out.put("_skip", "1");
            c.alreadyInCims++;
            return null;
        }
        if (chain.isEmpty() || chain.stream().anyMatch(l -> !Objects.equals(l.family(), family))) return null;
        if (chain.stream().anyMatch(l -> l.level() == level)) return byYear(c, out, chain, level, number);
        Level next = chain.stream().filter(l -> l.level() > level).min(Comparator.comparingInt(Level::level)).orElse(null);
        if (next == null) {
            // b466: above every level in CIMS: the next level of the record that holds the number now, when nothing continues it yet
            Level top = chain.stream().max(Comparator.comparingInt(Level::level)).orElseThrow();
            boolean holds = count("select count(*) from students where id = ? and upper(nactvet_reg_no) = ?", top.id(), number) > 0;
            if (!holds || !sameName(top.first(), out.get("firstName")) || !sameName(top.surname(), out.get("surname"))
                    || count("select count(*) from students where continued_from_student_id = ?", top.id()) > 0) return null;
            out.put("continuesRegistrationNo", top.regNo());
            c.newLevels++;
            return top.id();
        }
        if (!sameName(next.first(), out.get("firstName")) || !sameName(next.surname(), out.get("surname"))) return null;
        out.put("continuedByRegistrationNo", next.regNo());
        // the level before a later one is finished
        if (!"COMPLETED".equals(out.get("status")) && !"GRADUATED".equals(out.get("status"))) out.put("status", "COMPLETED");
        c.earlierLevels++;
        return next.id();
    }

    /**
     * b469: a change of course at the same NTA level (SMART: Pharmaceutical Sciences NTA4, then ICT NTA4, NTA5, NTA6): the student
     * already has a record at this level in another programme, so levels cannot order the records; their entry years do. The row is
     * placed before the first record of a later year, or after the latest one when it is the newest; a record of the same year stays
     * refused, for a person to look at.
     */
    private Long byYear(Ctx c, Map<String, String> out, List<Level> chain, int level, String number) {
        String year = out.get("entryYear");
        if (year == null || chain.stream().anyMatch(l -> year.equals(l.year()))) return null;
        Level next = chain.stream().filter(l -> l.year() != null && l.year().compareTo(year) > 0).min(Comparator.comparing(Level::year)).orElse(null);
        if (next == null) {
            Level top = chain.stream().max(Comparator.comparing(Level::year)).orElseThrow();
            boolean holds = count("select count(*) from students where id = ? and upper(nactvet_reg_no) = ?", top.id(), number) > 0;
            if (!holds || top.level() > level || !sameName(top.first(), out.get("firstName")) || !sameName(top.surname(), out.get("surname"))
                    || count("select count(*) from students where continued_from_student_id = ?", top.id()) > 0) return null;
            out.put("continuesRegistrationNo", top.regNo());
            c.newLevels++;
            return top.id();
        }
        if (next.level() < level || !sameName(next.first(), out.get("firstName")) || !sameName(next.surname(), out.get("surname"))) return null;
        out.put("continuedByRegistrationNo", next.regNo());
        if (!"COMPLETED".equals(out.get("status")) && !"GRADUATED".equals(out.get("status"))) out.put("status", "COMPLETED");
        c.earlierLevels++;
        return next.id();
    }

    private static boolean sameName(String a, String b) {
        return a != null && b != null && a.trim().replaceAll("\\s+", " ").equalsIgnoreCase(b.trim().replaceAll("\\s+", " "));
    }

    // ---------------------------------------------------------------- details of students already in CIMS

    /** Fills in or corrects details of students already in CIMS; an empty cell leaves the detail as it is. */
    private void details(Ctx c, int line, Map<String, String> r, Map<String, String> out) {
        String reg = lookup(c, line, r, "registrationno", "registration_no", "select count(*) from students where upper(registration_no) = upper(?)",
                "No student with this registration number");
        Long id = reg == null ? null : jdbc.queryForList("select id from students where upper(registration_no) = upper(?)", Long.class, reg)
                .stream().findFirst().orElse(null);
        if (reg != null && !c.seen.add("reg:" + reg.toUpperCase())) c.err(line, "registration_no", "Appears twice in the file");
        out.put("registrationNo", reg);
        if (r.get("phone") != null && !r.get("phone").isBlank()) out.put("phone", phone(c, line, r, false));
        String email = text(c, line, r, "email", "email", 120, false);
        if (email != null && !EMAIL.matcher(email).matches()) c.err(line, "email", "Not an email address");
        out.put("email", email);
        extras(c, line, r, out, id);
        boolean any = out.entrySet().stream().anyMatch(e -> !e.getKey().equals("_row") && !e.getKey().equals("registrationNo") && e.getValue() != null);
        if (!any) {   // b270: a row left empty (as in the workbook of students lacking a detail) is skipped, not refused
            c.skipped++;
            out.put("_skip", "1");
        }
    }

    private static final Pattern NACTVET_NUMBER = tz.co.msingi.cims.registry.RegistryService.NACTVET_NUMBER;

    /**
     * Details a student may have from the old system: NACTVET registration number, Form Four index number and year (NACTVET, HESLB and
     * NHIF need them), AVN, where they live and their next of kin. {@code studentId}: the student being updated, null for a new one.
     */
    private void extras(Ctx c, int line, Map<String, String> r, Map<String, String> out, Long studentId) {
        String nactvet = text(c, line, r, "nactvetregno", "nactvet_reg_no", 40, false);
        if (nactvet != null) {
            nactvet = nactvet.toUpperCase();
            if (!NACTVET_NUMBER.matcher(nactvet).matches()) c.err(line, "nactvet_reg_no", "Letters, digits and / - . only, like NS9999/0024/2021");
            else if (!c.seen.add("nactvet:" + nactvet)) c.err(line, "nactvet_reg_no", "Appears twice in the file");
            else if (!c.earlierLevel && count("select count(*) from students where upper(nactvet_reg_no) = ? and id <> coalesce(?, -1)", nactvet, studentId) > 0) {
                c.err(line, "nactvet_reg_no", "Already the NACTVET number of another student");
            } else if (studentId != null && !c.earlierLevel && count("""
                    select count(*) from students where id = ? and nactvet_reg_no_confirmed_at is not null and upper(nactvet_reg_no) <> ?""",
                    studentId, nactvet) > 0) {
                c.err(line, "nactvet_reg_no", "The student's NACTVET number is confirmed by NACTVET and cannot be changed; leave the cell empty");
            }
        }
        out.put("nactvetRegNo", nactvet);
        String index = null;
        Integer year = integer(c, line, r, "examyear", "exam_year", NectaIndex.FIRST_YEAR, LocalDate.now().getYear(), false);
        if (r.get("indexnumber") != null && !r.get("indexnumber").isBlank()) {
            try {
                NectaIndex idx = NectaIndex.parse(r.get("indexnumber"), year);
                index = idx.indexNumber();
                year = idx.year();
                if (!c.seen.add("idx:" + index + "/" + year)) c.err(line, "index_number", "Appears twice in the file");
                else if (count("""
                        select count(*) from applicants a where a.necta_index_number = ? and a.necta_exam_year = ?
                          and a.id is distinct from (select applicant_id from students where id = ?)""", index, year, studentId) > 0) {
                    c.err(line, "index_number", "Already used in CIMS by another student or applicant");
                }
            } catch (RuntimeException e) {
                c.err(line, "index_number", e.getMessage());
            }
        } else if (year != null) {
            c.err(line, "exam_year", "Give the index number too");
        }
        out.put("indexNumber", index);
        out.put("examYear", index == null || year == null ? null : year.toString());
        out.put("avn", text(c, line, r, "avn", "avn", 40, false));
        out.put("region", text(c, line, r, "region", "region", 60, false));
        out.put("district", text(c, line, r, "district", "district", 60, false));
        out.put("postalAddress", text(c, line, r, "postaladdress", "postal_address", 200, false));
        out.put("disability", text(c, line, r, "disability", "disability", 120, false));
        out.put("nextOfKinName", text(c, line, r, "nextofkinname", "next_of_kin_name", 150, false));
        String kinPhone = r.get("nextofkinphone");
        if (kinPhone != null && !kinPhone.isBlank()) {
            try {
                out.put("nextOfKinPhone", PhoneNumbers.normalise(kinPhone));
            } catch (RuntimeException e) {
                c.err(line, "next_of_kin_phone", "Not a Tanzanian mobile number");
            }
        }
        out.put("nextOfKinRelation", text(c, line, r, "nextofkinrelation", "next_of_kin_relation", 40, false));
    }


    // ---------------------------------------------------------------- results

    private void result(Ctx c, int line, Map<String, String> r, Map<String, String> out) {
        String reg = lookup(c, line, r, "registrationno", "registration_no", "select count(*) from students where upper(registration_no) = upper(?)", "No student with this registration number");
        String year = academicYear(c, line, r, "academicyear", "academic_year");
        Integer sem = integer(c, line, r, "semester", "semester", 1, 3, true);
        Integer yos = integer(c, line, r, "yearofstudy", "year_of_study", 1, 8, true);
        String module = text(c, line, r, "modulecode", "module_code", 20, true);
        out.put("registrationNo", reg);
        out.put("academicYear", year);
        out.put("semester", sem == null ? null : sem.toString());
        out.put("yearOfStudy", yos == null ? null : yos.toString());
        out.put("moduleCode", module);
        out.put("moduleTitle", text(c, line, r, "moduletitle", "module_title", 200, true));
        out.put("credits", number(c, line, r, "credits", "credits", BigDecimal.valueOf(0.5), BigDecimal.valueOf(60), true));
        out.put("marks", number(c, line, r, "marks", "marks", BigDecimal.ZERO, BigDecimal.valueOf(100), false));
        out.put("grade", text(c, line, r, "grade", "grade", 3, true));
        out.put("points", number(c, line, r, "points", "points", BigDecimal.ZERO, BigDecimal.valueOf(5), false));
        out.put("gpa", number(c, line, r, "gpa", "gpa", BigDecimal.ZERO, BigDecimal.valueOf(5), false));
        out.put("cgpa", number(c, line, r, "cgpa", "cgpa", BigDecimal.ZERO, BigDecimal.valueOf(5), false));
        out.put("decision", text(c, line, r, "decision", "decision", 40, false));
        if (reg != null && year != null && sem != null && module != null) {
            if (!c.seen.add("res:" + reg.toUpperCase() + "|" + year + "|" + sem + "|" + module.toUpperCase())) c.err(line, "module_code", "This module appears twice for the semester");
            if (count("""
                    select count(*) from legacy_semester_results l join students s on s.id = l.student_id
                    where upper(s.registration_no) = upper(?) and l.academic_year = ? and l.semester_no = ?""", reg, year, sem) > 0) {
                c.err(line, "semester", "Results of this semester were already imported for the student");
            }
        }
    }

    // ---------------------------------------------------------------- graduates from before CIMS (b136)

    private void graduate(Ctx c, int line, Map<String, String> r, Map<String, String> out) {
        String reg = lookup(c, line, r, "registrationno", "registration_no", "select count(*) from students where upper(registration_no) = upper(?)",
                "No student with this registration number: import the student first");
        if (reg != null) {
            if (!c.seen.add("grad:" + reg.toUpperCase())) c.err(line, "registration_no", "Appears twice in the file");
            else if (count("select count(*) from graduands g join students s on s.id = g.student_id where upper(s.registration_no) = upper(?)", reg) > 0) {
                c.err(line, "registration_no", "Already on a graduation list in CIMS");
            }
        }
        out.put("registrationNo", reg);
        Integer year = integer(c, line, r, "graduationyear", "graduation_year", 1960, LocalDate.now().getYear(), true);
        out.put("graduationYear", year == null ? null : year.toString());
        LocalDate ceremony = date(c, line, r, "ceremonydate", "ceremony_date", false);
        if (ceremony != null && year != null && ceremony.getYear() != year) c.err(line, "ceremony_date", "Not in the graduation year");
        if (ceremony != null && ceremony.isAfter(LocalDate.now())) c.err(line, "ceremony_date", "In the future");
        out.put("ceremonyDate", ceremony == null ? null : ceremony.toString());
        out.put("awardName", text(c, line, r, "awardname", "award_name", 200, true));
        out.put("classification", text(c, line, r, "classification", "classification", 60, false));
        out.put("cgpa", number(c, line, r, "cgpa", "cgpa", BigDecimal.ZERO, BigDecimal.valueOf(5), false));
        String sem = text(c, line, r, "completedsemester", "completed_semester", 60, false);
        out.put("completedSemester", sem != null ? sem : year == null ? null : String.valueOf(year));
        String cert = text(c, line, r, "certificateno", "certificate_no", 40, false);
        if (cert != null) {
            if (!c.seen.add("cert:" + cert.toUpperCase())) c.err(line, "certificate_no", "Appears twice in the file");
            else if (count("select count(*) from graduands where upper(certificate_no) = upper(?)", cert) > 0) c.err(line, "certificate_no", "Already in CIMS");
        }
        out.put("certificateNo", cert);
        String avn = text(c, line, r, "avn", "avn", 40, false);
        if (avn != null && !avn.matches("[A-Za-z0-9/._-]+")) c.err(line, "avn", "Not an Award Verification Number");
        out.put("avn", avn);
    }

    /** The semester figures (year of study, GPA, decision) must agree on every row of the same semester. */
    private void consistentSemesters(Ctx c, List<Map<String, String>> rows) {
        Map<String, Map<String, String>> first = new HashMap<>();
        for (Map<String, String> r : rows) {
            if (r.get("registrationNo") == null) continue;
            String k = r.get("registrationNo").toUpperCase() + "|" + r.get("academicYear") + "|" + r.get("semester");
            Map<String, String> f = first.putIfAbsent(k, r);
            if (f == null) continue;
            for (String field : List.of("yearOfStudy", "gpa", "cgpa", "decision")) {
                if (!Objects.equals(f.get(field), r.get(field))) {
                    c.err(Integer.parseInt(r.get("_row")), field, "Differs from row " + f.get("_row") + " of the same semester");
                }
            }
        }
    }

    // ---------------------------------------------------------------- balances

    private void balance(Ctx c, int line, Map<String, String> r, Map<String, String> out) {
        String reg = lookup(c, line, r, "registrationno", "registration_no", "select count(*) from students where upper(registration_no) = upper(?)", "No student with this registration number");
        if (reg != null) {
            if (!c.seen.add("bal:" + reg.toUpperCase())) c.err(line, "registration_no", "One balance per student: this one appears twice");
            if (count("""
                    select count(*) from invoices i join students s on s.id = i.payer_id and i.payer_type = 'STUDENT'
                    where upper(s.registration_no) = upper(?) and i.purpose = 'OPENING_BALANCE' and i.status <> 'CANCELLED'""", reg) > 0) {
                c.err(line, "registration_no", "An opening balance was already brought in for this student");
            }
        }
        out.put("registrationNo", reg);
        String amount = number(c, line, r, "amount", "amount", BigDecimal.valueOf(-100_000_000), BigDecimal.valueOf(100_000_000), true);
        if (amount != null && new BigDecimal(amount).signum() == 0) c.err(line, "amount", "A zero balance needs no row");
        out.put("amount", amount);
        LocalDate asAt = date(c, line, r, "asat", "as_at", true);
        if (asAt != null && asAt.isAfter(LocalDate.now())) c.err(line, "as_at", "Cannot be in the future");
        out.put("asAt", asAt == null ? null : asAt.toString());
        out.put("description", text(c, line, r, "description", "description", 200, false));
        // b217: the old system's receipt or transaction number, and how it was paid (both optional)
        out.put("paymentReference", text(c, line, r, "paymentreference", "payment_reference", 60, false));
        out.put("paymentMethod", paymentMethod(c, line, r));
    }

    /**
     * b228: a payment made outside CIMS: the student, the amount, the day, how it was paid and its reference (the bank's or network's
     * transaction number, or the receipt). A student may have several; the same reference is taken once, in the file and in CIMS.
     */
    private void payment(Ctx c, int line, Map<String, String> r, Map<String, String> out) {
        String reg = lookup(c, line, r, "registrationno", "registration_no", "select count(*) from students where upper(registration_no) = upper(?)", "No student with this registration number");
        if (reg != null && count("""
                select count(*) from invoices i join students s on (i.payer_type = 'STUDENT' and i.payer_id = s.id)
                                                                 or (i.payer_type = 'APPLICANT' and s.applicant_id is not null and i.payer_id = s.applicant_id)
                where upper(s.registration_no) = upper(?) and i.status not in ('CANCELLED', 'CREDITED')""", reg) == 0) {
            c.err(line, "registration_no", "The student has no fees invoice to pay against yet: bill them first (Billing run) or bring in an opening balance");
        }
        out.put("registrationNo", reg);
        String amount = number(c, line, r, "amount", "amount", new BigDecimal("1"), BigDecimal.valueOf(100_000_000), true);
        out.put("amount", amount);
        LocalDate paid = date(c, line, r, "paiddate", "paid_date", true);
        if (paid != null && paid.isAfter(LocalDate.now())) c.err(line, "paid_date", "Cannot be in the future");
        else if (paid != null && count("select count(*) from reconciliation_signoffs where month = ?", paid.withDayOfMonth(1)) > 0) {
            c.err(line, "paid_date", "That month is signed off after reconciliation: nothing is recorded in it");
        }
        out.put("paidDate", paid == null ? null : paid.toString());
        String given = text(c, line, r, "paymentmethod", "payment_method", 30, true);
        String method = given == null ? null : paymentMethod(c, line, r);
        out.put("paymentMethod", method);
        // the name as written (NMB, CRDB...) is kept with the method
        out.put("channel", given == null ? null : method != null && !given.trim().equalsIgnoreCase(method) ? method + " (" + given.trim() + ")" : given.trim());
        String ref = text(c, line, r, "paymentreference", "payment_reference", 60, true);
        if (ref != null) {
            if (!c.seen.add("payref:" + ref.toUpperCase())) c.err(line, "payment_reference", "Appears twice in the file: each payment once");
            else if (count("select count(*) from payments where upper(psp_receipt_no) = upper(?) and status <> 'REVERSED'", ref) > 0) {
                c.err(line, "payment_reference", "Already recorded in CIMS");
            }
        }
        out.put("paymentReference", ref);
        out.put("description", text(c, line, r, "description", "description", 120, false));
    }

    /** How money was paid, as the old system wrote it: mobile money networks, bank, cash and so on. */
    static final List<String> PAYMENT_METHODS = List.of("Mobile money", "M-Pesa", "Tigo Pesa", "Airtel Money", "HaloPesa", "T-Pesa", "Bank",
            "Cash", "Cheque", "GePG", "Other");

    private String paymentMethod(Ctx c, int line, Map<String, String> r) {
        String v = text(c, line, r, "paymentmethod", "payment_method", 30, false);
        if (v == null) return null;
        String k = v.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        String m = switch (k) {
            case "mobile", "mobilemoney", "mobilepayment", "simu", "pesaxsimu" -> "Mobile money";
            case "mpesa", "vodacom", "vodacommpesa" -> "M-Pesa";
            case "tigopesa", "tigo", "mixx", "mixxbyyas", "yas" -> "Tigo Pesa";
            case "airtel", "airtelmoney" -> "Airtel Money";
            case "halopesa", "halotel" -> "HaloPesa";
            case "tpesa", "ttcl" -> "T-Pesa";
            case "bank", "bankdeposit", "banktransfer", "deposit", "crdb", "nmb", "nbc", "eft" -> "Bank";
            case "cash" -> "Cash";
            case "cheque", "check" -> "Cheque";
            case "gepg", "controlnumber" -> "GePG";
            case "other" -> "Other";
            default -> null;
        };
        if (m == null) c.err(line, "payment_method", "Choose one of: " + String.join(", ", PAYMENT_METHODS));
        return m;
    }

    // ---------------------------------------------------------------- selections

    private void selection(Ctx c, int line, Map<String, String> in, Map<String, String> out, Long windowId) {
        // the Excel template's headings and older ones read as the same columns
        Map<String, String> r = new HashMap<>(in);
        SelectionTemplate.ALIASES.forEach((alias, key) -> { if (r.get(key) == null && r.get(alias) != null) r.put(key, r.get(alias)); });
        String index = null;
        Integer year = integer(c, line, r, "examyear", "exam_year", NectaIndex.FIRST_YEAR, LocalDate.now().getYear(), false);
        try {
            if (r.get("indexnumber") == null) c.err(line, "index_number", "Required");
            else {
                NectaIndex idx = NectaIndex.parse(r.get("indexnumber"), year);
                index = idx.indexNumber();
                year = idx.year();
            }
        } catch (RuntimeException e) {
            c.err(line, "index_number", e.getMessage());
        }
        out.put("indexNumber", index);
        out.put("examYear", year == null ? null : year.toString());
        out.put("firstName", text(c, line, r, "firstname", "first_name", 60, true));
        out.put("middleName", text(c, line, r, "middlename", "middle_name", 60, false));
        out.put("surname", text(c, line, r, "surname", "surname", 60, true));
        out.put("sex", sex(c, line, r));
        LocalDate dob = date(c, line, r, "dateofbirth", "date_of_birth", true);
        out.put("dateOfBirth", dob == null ? null : dob.toString());
        String nat = text(c, line, r, "nationality", "nationality", 60, false);
        out.put("nationality", nat == null ? "Tanzanian" : nat);
        String phone = phone(c, line, r, true);
        out.put("phone", phone);
        out.put("programmeCode", programme(c, line, r, windowId == null ? -1L : windowId));
        out.put("reference", text(c, line, r, "reference", "reference", 60, false));
        // b106: everything else an applicant fills in when applying online
        out.put("email", email(c, line, r, "email", "email"));
        out.put("disability", choice(c, line, r, "disability", "disability", tz.co.msingi.cims.reference.ProfileOptions.DISABILITIES));
        out.put("premNumber", text(c, line, r, "premnumber", "prem_number", 30, false));
        String region = region(c, line, r, "region", "region");
        out.put("region", region);
        out.put("district", district(c, line, r, region, "district", "district"));
        out.put("ward", text(c, line, r, "ward", "ward", 60, false));
        out.put("street", text(c, line, r, "street", "street", 100, false));
        out.put("postalAddress", text(c, line, r, "postaladdress", "postal_address", 150, false));
        out.put("nextOfKinName", text(c, line, r, "nextofkinname", "next_of_kin_name", 150, false));
        out.put("nextOfKinRelation", choice(c, line, r, "nextofkinrelation", "next_of_kin_relation", tz.co.msingi.cims.reference.ProfileOptions.RELATIONSHIPS));
        out.put("nextOfKinPhone", otherPhone(c, line, r, "nextofkinphone", "next_of_kin_phone"));
        out.put("nextOfKinEmail", email(c, line, r, "nextofkinemail", "next_of_kin_email"));
        out.put("nextOfKinAddress", text(c, line, r, "nextofkinaddress", "next_of_kin_address", 200, false));
        String kinRegion = region(c, line, r, "nextofkinregion", "next_of_kin_region");
        out.put("nextOfKinRegion", kinRegion);
        out.put("nextOfKinDistrict", district(c, line, r, kinRegion, "nextofkindistrict", "next_of_kin_district"));
        out.put("primarySchool", text(c, line, r, "primaryschool", "primary_school", 150, false));
        out.put("olevelSchool", text(c, line, r, "olevelschool", "olevel_school", 150, false));
        out.put("alevelSchool", text(c, line, r, "alevelschool", "alevel_school", 150, false));
        // Form Six: the results come from NECTA like Form Four's
        Integer sixYear = integer(c, line, r, "acseeexamyear", "form_six_year", NectaIndex.FIRST_YEAR, LocalDate.now().getYear(), false);
        if (r.get("acseeindexnumber") != null) {
            try {
                NectaIndex six = NectaIndex.parse(r.get("acseeindexnumber"), sixYear);
                out.put("acseeIndexNumber", six.indexNumber());
                out.put("acseeExamYear", String.valueOf(six.year()));
            } catch (RuntimeException e) {
                c.err(line, "form_six_index_number", e.getMessage());
            }
        } else if (sixYear != null) {
            c.err(line, "form_six_index_number", "Required with the Form Six year");
        }
        // an earlier NACTVET award, declared: the admissions office checks it like one an applicant declares online
        // a teacher certificate or diploma, read from NECTA (b120); a teachers' college number put in the NTA columns is one
        String ntaRegIn = nothing(r.get("ntaregistrationno")) ? null : r.get("ntaregistrationno");
        String teacherIn = nothing(r.get("teacherindexnumber")) ? null : r.get("teacherindexnumber");
        String teacherYearIn = nothing(r.get("teacherexamyear")) ? null : r.get("teacherexamyear");
        boolean moved = false;
        if (teacherIn == null && ntaRegIn != null && tz.co.msingi.cims.admission.service.NectaIndex.looksLikeTeacherIndex(ntaRegIn)) {
            teacherIn = ntaRegIn;
            if (teacherYearIn == null && !nothing(r.get("ntaawardyear"))) teacherYearIn = r.get("ntaawardyear");
            ntaRegIn = null;
            moved = true;
            c.notes.add("Teachers' college numbers (E0545-0045-2020) in the NTA registration number column are read as teacher qualifications from NECTA, "
                    + "Grade IIIA (GATCE) unless the Teacher qualification column says otherwise");
        }
        String exam = teacherExam(c, line, r.get("teacherexam"), teacherIn != null);
        if (teacherIn != null) {
            Integer ty = teacherYearIn == null ? null : integer(c, line, Map.of("y", teacherYearIn), "y", "teacher_exam_year", NectaIndex.FIRST_YEAR, LocalDate.now().getYear(), false);
            try {
                NectaIndex t = NectaIndex.parseTeacher(teacherIn, ty);
                out.put("teacherExam", exam);
                out.put("teacherIndexNumber", t.indexNumber());
                out.put("teacherExamYear", String.valueOf(t.year()));
                if (!c.seen.add("teacher:" + exam + "|" + t.indexNumber() + "|" + t.year()))
                    c.err(line, "teacher_index_number", "'" + t.indexNumber() + " (" + t.year() + ")' appears twice in the file: the same applicant twice?");
            } catch (RuntimeException e) {
                c.err(line, moved ? "nta_registration_no" : "teacher_index_number", e.getMessage());
            }
        } else if (r.get("teacherexam") != null && !nothing(r.get("teacherexam"))) {
            c.err(line, "teacher_index_number", "Required with the teacher qualification");
        }
        // "none", "N/A", "-" or "0" in either column means no earlier award (b117); the level can also be read from the award's name
        String levelIn = moved || nothing(r.get("ntaawardlevel")) ? null : r.get("ntaawardlevel");
        if (levelIn == null && ntaRegIn != null) levelIn = levelFromName(r.get("ntaawardname"));
        // b127: a level with no registration number is no NTA award CIMS can keep or check: left out, and said so
        if (levelIn != null && ntaRegIn == null) {
            c.notes.add("NTA award level is filled in without an NTA registration number on some rows: those levels are left out"
                    + (teacherIn != null ? " (a teacher qualification is read from NECTA instead)" : "") + ". Give the registration number for an earlier NTA award.");
            levelIn = null;
        }
        Integer level = levelIn == null ? null
                : integer(c, line, Map.of("l", levelIn.replaceAll("(?i)nta\\s*|level\\s*", "")), "l", "nta_award_level", 4, 8, false);
        String ntaReg = ntaRegIn == null ? null : text(c, line, Map.of("n", ntaRegIn), "n", "nta_registration_no", 40, false);
        if (level == null && levelIn == null && ntaReg != null)
            c.err(line, "nta_award_level", "Required with the NTA registration number '" + ntaReg + "' (4, 5 or 6). Leave both empty if the applicant has no earlier NTA award");
        // the same award twice is the same person twice, even under another Form Four index or year (b118)
        if (ntaReg != null && !c.seen.add("nta:" + ntaReg.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "")))
            c.err(line, "nta_registration_no", "'" + ntaReg + "' appears twice in the file: the same applicant twice?");
        out.put("ntaAwardLevel", level == null ? null : level.toString());
        out.put("ntaRegistrationNo", ntaReg);
        out.put("ntaAwardName", text(c, line, r, "ntaawardname", "nta_award_name", 200, false));
        out.put("ntaInstitution", text(c, line, r, "ntainstitution", "nta_college", 200, false));
        out.put("ntaGpa", number(c, line, r, "ntagpa", "nta_gpa", BigDecimal.ZERO, new BigDecimal("5"), false));
        Integer ntaYear = integer(c, line, r, "ntaawardyear", "nta_award_year", 1990, LocalDate.now().getYear(), false);
        out.put("ntaAwardYear", ntaYear == null ? null : ntaYear.toString());
        out.put("ntaClass", text(c, line, r, "ntaclass", "nta_class", 60, false));
        if (index != null && year != null) {
            if (!c.seen.add("idx:" + index + "/" + year)) c.err(line, "index_number", "Appears twice in the file");
            // b125: one application per applicant and window, a withdrawn one included (the database allows no second)
            String had = first("""
                    select ap.status from applications ap join applicants a on a.id = ap.applicant_id
                    where ap.window_id = ? and a.necta_index_number = ? and a.necta_exam_year = ?""", windowId, index, year);
            if (had != null) {
                c.err(line, "index_number", "WITHDRAWN".equals(had) ? "Has a withdrawn application in this window: reinstate it there instead"
                        : "Already has an application in this window");
            }
            if (count("select count(*) from students s join applicants a on a.id = s.applicant_id where a.necta_index_number = ? and a.necta_exam_year = ?", index, year) > 0) {
                c.err(line, "index_number", "Already a student of the institution");
            }
            // b125: the phone is the new account's sign-in name too; say whose it is when the account is an applicant's
            if (phone != null) {
                String owner = first("""
                        select coalesce(a.necta_index_number || '/' || a.necta_exam_year || ' ', '') || u.full_name from user_accounts u
                        left join applicants a on a.user_id = u.id
                        where (u.phone = ? or u.username = ?) and not exists
                          (select 1 from applicants x where x.user_id = u.id and x.necta_index_number = ? and x.necta_exam_year = ?)
                        limit 1""", phone, phone, index, year);
                if (owner != null) c.err(line, "phone", "This phone number belongs to another account (" + owner + "): give this applicant's own number");
            }
            if (phone != null && !c.seen.add("phone:" + phone)) c.err(line, "phone", "Two students in the file have this phone number");
        }
    }

    private String first(String sql, Object... args) {
        List<String> l = jdbc.queryForList(sql, String.class, args);
        return l.isEmpty() ? null : l.get(0);
    }

    // ---------------------------------------------------------------- helpers

    /** b438: whether this institution is a school (pre-primary and primary) rather than a college; read once per file. */
    private boolean school(Ctx c) {
        if (c.school == null) {
            c.school = "SCHOOL".equals(jdbc.queryForList("select institution_type from tenants where id = cims_current_tenant()", String.class)
                    .stream().findFirst().orElse("COLLEGE"));
        }
        return c.school;
    }

    private static final class Ctx {
        final List<Problem> errors = new ArrayList<>();
        final Set<String> notes = new LinkedHashSet<>();
        final Set<String> seen = new HashSet<>();
        int missingPhones;
        int skipped;
        int earlierLevels;      // b464
        int newLevels;          // b466
        int alreadyInCims;      // b468
        boolean earlierLevel;   // b464: the row being checked is the level before a student already in CIMS
        Boolean school;   // b438: the institution is a SCHOOL (asked once per file)

        void err(int row, String field, String message) {
            errors.add(new Problem(row, field, message));
        }
    }

    /** The teacher examination from what people write: GATCE, "Grade IIIA", "Diploma in Secondary Education"... (b120); GATCE by default. */
    private static String teacherExam(Ctx c, int line, String v, boolean needed) {
        if (nothing(v)) return needed ? "GATCE" : null;
        String t = v.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").replaceAll("\\s+", " ");
        if (t.matches("GATCE|GRADE III ?A|GRADE 3 ?A|GRADE IIIA|CERTIFICATE|CHETI.*")) return "GATCE";
        if (t.matches("GATSCEE|GATSCCE|GRADE A.*SPECIAL.*|SPECIAL COURSE")) return "GATSCEE";
        if (t.matches("DSEE|DIPLOMA IN SECONDARY.*")) return "DSEE";
        if (t.matches("DTE|DIPLOMA IN TEACHER.*|DIPLOMA|STASHAHADA.*")) return "DTE";
        c.err(line, "teacher_exam", "'" + v.trim() + "' is not a teacher qualification NECTA examines: GATCE, GATSCEE, DSEE or DTE");
        return null;
    }

    private static boolean nothing(String v) {
        return v == null || v.isBlank() || v.trim().matches("(?i)none|nil|no|n/?a|-+|0|null|hakuna");
    }

    /** NTA level from an award's name: "NTA Level 5", "Ordinary Diploma (NTA 6)", "Technician Certificate"... */
    static String levelFromName(String name) {
        if (name == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)nta\\s*(level)?\\s*([4-8])").matcher(name);
        if (m.find()) return m.group(2);
        String n = name.toLowerCase(Locale.ROOT);
        if (n.contains("basic technician")) return "4";
        if (n.contains("technician certificate")) return "5";
        if (n.contains("ordinary diploma")) return "6";
        return null;
    }

    private String text(Ctx c, int line, Map<String, String> r, String key, String col, int max, boolean required) {
        String v = r.get(key);
        if (v == null || v.isBlank()) {
            if (required) c.err(line, col, "Required");
            return null;
        }
        v = v.trim().replaceAll("\\s+", " ");
        if (v.length() > max) c.err(line, col, "Longer than " + max + " characters");
        return v;
    }

    private String email(Ctx c, int line, Map<String, String> r, String key, String col) {
        String v = text(c, line, r, key, col, 120, false);
        if (v != null && !EMAIL.matcher(v).matches()) {
            c.err(line, col, "Not an email address");
            return null;
        }
        return v == null ? null : v.toLowerCase(Locale.ROOT);
    }

    /** One of the options the online application offers (case does not matter); empty, "None" or "No" means none. */
    private String choice(Ctx c, int line, Map<String, String> r, String key, String col, List<String> options) {
        String v = text(c, line, r, key, col, 100, false);
        if (v == null || v.equalsIgnoreCase("none") || v.equalsIgnoreCase("no") || v.equals("-")) return null;
        for (String o : options) if (o.equalsIgnoreCase(v)) return o;
        c.err(line, col, "Choose one of: " + String.join(", ", options));
        return null;
    }

    private String region(Ctx c, int line, Map<String, String> r, String key, String col) {
        String v = text(c, line, r, key, col, 60, false);
        if (v == null) return null;
        for (String g : geo.regions()) if (g.equalsIgnoreCase(v) || g.equalsIgnoreCase(v + " Region")) return g;
        c.err(line, col, "Not a region of Tanzania");
        return null;
    }

    private String district(Ctx c, int line, Map<String, String> r, String region, String key, String col) {
        String v = text(c, line, r, key, col, 60, false);
        if (v == null || region == null) return v;
        List<String> known = geo.districts(region);
        if (known.isEmpty()) return v;
        String d = districtOf(known, v);
        if (d != null) return d;
        c.err(line, col, "'" + v + "' is not a district of " + region + " (one of: " + String.join(", ", known) + ")");
        return v;
    }

    private static final java.util.regex.Pattern COUNCIL = java.util.regex.Pattern.compile(
            "(?i)\\b(mu?ni?ci?pa?l?\\w*|munispaa|manispaa|mc|tc|dc|cc|urban|mjini|town|city|jiji|cbd|rural|vijijini|district|wilaya|council|halmashauri|ya|of)\\b");

    /**
     * The district of {@code known} meant by {@code v} (b117): its name, or the same place named after its council the way people
     * write it: "Tabora Municipal", "Tabora Muncipal", "Tabora MC", "Tabora Urban" or "Tabora Mjini" for Tabora CBD, "Uyui DC" for Uyui.
     */
    static String districtOf(List<String> known, String v) {
        for (String d : known) if (d.equalsIgnoreCase(v) || d.toLowerCase(Locale.ROOT).startsWith(v.toLowerCase(Locale.ROOT) + " ")) return d;
        String renamed = RENAMED.get(v.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT));
        if (renamed != null) for (String d : known) if (d.equalsIgnoreCase(renamed)) return d;
        String base = base(v);
        if (base.isEmpty()) return null;
        boolean urban = urban(v), rural = rural(v);
        List<String> same = known.stream().filter(d -> base(d).equals(base)).toList();
        // "Tabora DC" is the district council around the town, never the town itself (b118)
        if (rural) same = same.stream().filter(d -> !urban(d)).toList();
        if (same.size() == 1) return same.get(0);
        for (String d : same) if (urban(d) == urban) return d;
        return null;
    }

    /** District councils still called by the town's name although the district now has its own (b118). */
    private static final Map<String, String> RENAMED = Map.of(
            "tabora dc", "Uyui", "tabora rural", "Uyui", "tabora district council", "Uyui", "tabora vijijini", "Uyui",
            "mpanda dc", "Tanganyika", "mpanda rural", "Tanganyika");

    private static boolean rural(String name) {
        return name.matches("(?i).*\\b(dc|rural|vijijini|district council|halmashauri ya wilaya)\\b.*");
    }

    private static String base(String name) {
        return COUNCIL.matcher(name).replaceAll(" ").replaceAll("[^A-Za-z ]", " ").trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static boolean urban(String name) {
        return name.matches("(?i).*\\b(mu?ni?ci?pa?l?\\w*|munispaa|manispaa|mc|tc|cc|urban|mjini|town|city|jiji|cbd)\\b.*");
    }

    private String otherPhone(Ctx c, int line, Map<String, String> r, String key, String col) {
        String v = r.get(key);
        if (v == null) return null;
        try {
            return PhoneNumbers.normalise(v);
        } catch (RuntimeException e) {
            c.err(line, col, "Not a Tanzanian mobile number");
            return null;
        }
    }

    private String sex(Ctx c, int line, Map<String, String> r) {
        String v = r.get("sex");
        if (v == null) {
            c.err(line, "sex", "Required");
            return null;
        }
        String s = v.trim().toUpperCase();
        if (s.equals("MALE") || s.equals("ME") || s.equals("M")) return "M";
        if (s.equals("FEMALE") || s.equals("KE") || s.equals("F")) return "F";
        c.err(line, "sex", "Use M or F");
        return null;
    }

    private String phone(Ctx c, int line, Map<String, String> r, boolean required) {
        String v = r.get("phone");
        if (v == null) {
            if (required) c.err(line, "phone", "Required");
            return null;
        }
        try {
            return PhoneNumbers.normalise(v);
        } catch (RuntimeException e) {
            c.err(line, "phone", "Not a Tanzanian mobile number");
            return null;
        }
    }

    private LocalDate date(Ctx c, int line, Map<String, String> r, String key, String col, boolean required) {
        String v = r.get(key);
        if (v == null) {
            if (required) c.err(line, col, "Required");
            return null;
        }
        LocalDate d = parseDate(v);
        if (d == null) c.err(line, col, "'" + v.trim() + "' is not a date (use DD/MM/YYYY, e.g. 14/03/2005)");
        return d;
    }

    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    /**
     * The file's dates written the way people read them, DD/MM/YYYY (b119): Excel's day numbers ("35105" or "35105.0", from a date
     * column without a date format) and the other forms {@link #parseDate} reads, in every column whose heading says date. This is
     * what the preview shows and what is kept; a value that is not a date is left as it is, for the check to report.
     */
    public static List<Map<String, String>> readableDates(List<Map<String, String>> rows) {
        for (Map<String, String> row : rows) {
            for (Map.Entry<String, String> e : row.entrySet()) {
                if (e.getValue() == null || !e.getKey().contains("date")) continue;
                LocalDate d = parseDate(e.getValue());
                if (d != null) e.setValue(d.format(SHOWN));
            }
        }
        return rows;
    }

    /**
     * A date as people type it (b117): the forms in {@link #DATES}, a time after it (Excel's "14/03/2005 00:00:00"), commas, a
     * two-digit year (a birth year: 05 is 2005, 98 is 1998), month-first when the day cannot be the month (03/14/2005), and Excel's
     * day number when a date cell lost its date format (38425).
     */
    static LocalDate parseDate(String raw) {
        String v = raw.trim().replaceAll("[T ]\\d{1,2}:\\d{2}(:\\d{2}(\\.\\d+)?)?\\s*(?i:am|pm)?$", "").replace(",", " ")
                .replaceAll("(?i)(\\d)(st|nd|rd|th)\\b", "$1").replaceAll("\\s+", " ").trim();
        if (v.matches("\\d{5}(\\.0+)?")) {
            int n = (int) Double.parseDouble(v);
            if (n > 7000 && n < 60000) return LocalDate.of(1899, 12, 30).plusDays(n);
        }
        java.util.regex.Matcher two = java.util.regex.Pattern.compile("^(\\d{1,2})([/.-])(\\d{1,2})\\2(\\d{2})$").matcher(v);
        if (two.matches()) {
            int y = Integer.parseInt(two.group(4));
            int now = LocalDate.now().getYear() % 100;
            v = two.group(1) + two.group(2) + two.group(3) + two.group(2) + (y <= now ? 2000 + y : 1900 + y);
        }
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(v, f);
            } catch (DateTimeParseException ignored) {
                // try the next form
            }
        }
        java.util.regex.Matcher us = java.util.regex.Pattern.compile("^(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})$").matcher(v);
        if (us.matches() && Integer.parseInt(us.group(2)) > 12) {
            try {
                return LocalDate.of(Integer.parseInt(us.group(3)), Integer.parseInt(us.group(1)), Integer.parseInt(us.group(2)));
            } catch (java.time.DateTimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private Integer integer(Ctx c, int line, Map<String, String> r, String key, String col, int min, int max, boolean required) {
        String v = r.get(key);
        if (v == null) {
            if (required) c.err(line, col, "Required");
            return null;
        }
        try {
            int n = new BigDecimal(v.trim()).intValueExact();
            if (n < min || n > max) {
                c.err(line, col, "Must be from " + min + " to " + max);
                return null;
            }
            return n;
        } catch (RuntimeException e) {
            c.err(line, col, "Not a whole number");
            return null;
        }
    }

    private String number(Ctx c, int line, Map<String, String> r, String key, String col, BigDecimal min, BigDecimal max, boolean required) {
        String v = r.get(key);
        if (v == null) {
            if (required) c.err(line, col, "Required");
            return null;
        }
        try {
            BigDecimal n = ImportService.decimal(v);
            if (n.compareTo(min) < 0 || n.compareTo(max) > 0) {
                c.err(line, col, "Must be from " + min.stripTrailingZeros().toPlainString() + " to " + max.stripTrailingZeros().toPlainString());
                return null;
            }
            return n.stripTrailingZeros().toPlainString();
        } catch (RuntimeException e) {
            c.err(line, col, "Not a number");
            return null;
        }
    }

    private String academicYear(Ctx c, int line, Map<String, String> r, String key, String col) {
        String v = r.get(key);
        if (v == null) {
            c.err(line, col, "Required");
            return null;
        }
        Matcher m = YEAR.matcher(v.trim());
        if (!m.matches()) {
            c.err(line, col, "Use the form 2024/2025");
            return null;
        }
        int a = Integer.parseInt(m.group(1));
        if (m.group(2) != null) {
            int b = Integer.parseInt(m.group(2).length() == 2 ? m.group(1).substring(0, 2) + m.group(2) : m.group(2));
            if (b != a + 1) {
                c.err(line, col, "The second year must follow the first, e.g. 2024/2025");
                return null;
            }
        }
        if (a < 1990 || a > LocalDate.now().getYear() + 1) {
            c.err(line, col, "Year out of range");
            return null;
        }
        return a + "/" + (a + 1);
    }

    /**
     * The programme of a row, by CIMS's code, NACTVET's programme ID, the programme's name, or NACTVET's category code when only
     * one programme has it (b99: people see category codes, not CIMS's codes). Gives CIMS's code to the rest of the import.
     */
    private String programme(Ctx c, int line, Map<String, String> r, Long windowId) {
        String key = r.get("programme") != null || r.get("programmecode") == null ? "programme" : "programmecode";
        String col = key.equals("programme") ? "programme" : "programme_code";
        String v = text(c, line, r, key, col, 200, true);
        if (v == null) return null;
        String in = windowId == null ? "" : " and exists (select 1 from window_programmes wp where wp.programme_id = p.id and wp.window_id = " + windowId + ")";
        List<String> exact = jdbc.queryForList("select p.code from programmes p where (upper(p.code) = upper(?) or p.nactvet_programme_id = ? "
                + "or lower(btrim(p.name)) = lower(btrim(?)))" + in, String.class, v, v, v);
        if (exact.size() == 1) return exact.get(0);
        List<String> byCategory = jdbc.queryForList("select p.code from programmes p where upper(btrim(p.nactvet_category_code)) = upper(btrim(?))" + in,
                String.class, v);
        if (byCategory.size() == 1) return byCategory.get(0);
        if (byCategory.size() > 1) {
            String chosen = oneOf(byCategory, r);
            if (chosen != null) return chosen;
        }
        c.err(line, col, byCategory.size() > 1
                ? "Several programmes have NACTVET category code " + v + ": give the programme's name or its NACTVET programme ID instead"
                : windowId == null ? "No programme with this code or name" : "This programme is not offered in the window");
        return v;
    }

    /**
     * NACTVET gives several programmes of a college the same category code (TC0008, OD0008). The row's other columns settle which one
     * is meant: a programme name or NACTVET programme ID column, or the student's NACTVET registration number - the programme NACTVET's
     * own list of the college's students gives it (the NACTVET number scan the file came from), else that of the CIMS student with it.
     */
    private String oneOf(List<String> candidates, Map<String, String> r) {
        for (String key : List.of("programmename", "nactvetprogrammeid", "programmeid")) {
            String v = r.get(key);
            if (v == null || v.isBlank()) continue;
            List<String> m = jdbc.queryForList("select p.code from programmes p where lower(btrim(p.name)) = lower(btrim(?)) or lower(p.nactvet_programme_id) = lower(btrim(?))",
                    String.class, v, v).stream().filter(candidates::contains).distinct().toList();
            if (m.size() == 1) return m.get(0);
        }
        for (String key : List.of("nactvetregno", "nactvetregistrationno", "registrationno")) {
            String v = r.get(key);
            if (v == null || v.isBlank()) continue;
            String no = v.trim();
            List<String> m = jdbc.queryForList("select p.code from nactvet_number_lines l join programmes p on lower(p.nactvet_programme_id) = lower(l.nactvet_programme_id)"
                    + " where upper(l.nactvet_reg_no) = upper(?) order by l.id desc", String.class, no).stream().filter(candidates::contains).distinct().toList();
            if (m.size() == 1) return m.get(0);
            m = jdbc.queryForList("select p.code from students s join programmes p on p.id = s.programme_id where upper(s.nactvet_reg_no) = upper(?) or upper(s.registration_no) = upper(?)",
                    String.class, no, no).stream().filter(candidates::contains).distinct().toList();
            if (m.size() == 1) return m.get(0);
        }
        return null;
    }

    private String lookup(Ctx c, int line, Map<String, String> r, String key, String col, String sql, String message) {
        String v = text(c, line, r, key, col, 60, true);
        if (v == null) return null;
        if (count(sql, v) == 0) c.err(line, col, message);
        return v;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }
}
