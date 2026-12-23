package tz.co.msingi.cims.platform.imports;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.finance.domain.Invoice;
import tz.co.msingi.cims.finance.domain.Payment;
import tz.co.msingi.cims.finance.service.BillingService;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.imports.ImportService.Kind;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Writes a checked import into CIMS (inside the sign-off transaction). */
@lombok.extern.slf4j.Slf4j
@Component
@RequiredArgsConstructor
class ImportApplier {

    /** b142: the selecting body as an SMS names it ("OTHER" was sent as it is). */
    static final Map<String, String> BODY_NAMES = Map.of("TAMISEMI", "TAMISEMI", "MINISTRY_OF_HEALTH", "the Ministry of Health",
            "NACTVET_CAS", "NACTVET", "SPONSOR", "your sponsor", "OTHER", "");


    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final BillingService billing;
    private final tz.co.msingi.cims.finance.domain.FinanceRepositories.InvoiceRepository invoiceRepo;
    private final NumberSequenceService sequences;
    private final tz.co.msingi.cims.registry.RegistrationNumbers registrationNumbers;
    private final Messaging messaging;
    private final tz.co.msingi.cims.integration.necta.NectaClient necta;
    private final tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantRepository applicants;
    private final tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository qualifications;
    private final SecureRandom random = new SecureRandom();

    Map<String, Object> apply(Kind kind, Long batchId, List<Map<String, String>> rows, Long windowId, String body) {
        if (kind != Kind.SELECTIONS) ImportProgress.current().at(ImportProgress.Stage.RECORDS, 0, rows.size(), "Applying " + rows.size() + " rows");
        return switch (kind) {
            case STUDENTS -> students(batchId, rows);
            case RESULTS -> results(batchId, rows);
            case BALANCES -> balances(rows);
            case PAYMENTS -> payments(rows);
            case SELECTIONS -> selections(batchId, rows, windowId, body);
            case DETAILS -> details(rows);
            case GRADUATES -> graduates(rows);
        };
    }

    // ---------------------------------------------------------------- students

    private Map<String, Object> students(Long batchId, List<Map<String, String>> rows) {
        List<String> yearsAdded = new ArrayList<>();
        int accounts = 0, withIndex = 0, nactvet = 0, generated = 0, continued = 0, earlier = 0;
        for (Map<String, String> row : rows) {
            Map<String, String> r = row;
            Long programme = id("select id from programmes where upper(code) = upper(?)", r.get("programmeCode"));
            Long intake = id("select id from intakes where upper(code) = upper(?)", r.get("intakeCode"));
            Long year = academicYear(r.get("entryYear"), yearsAdded);
            Long campus = r.get("campusCode") == null
                    ? jdbc.queryForList("select id from campuses where main", Long.class).stream().findFirst().orElse(null)
                    : id("select id from campuses where upper(code) = upper(?)", r.get("campusCode"));
            String name = String.join(" ", Objects.toString(r.get("firstName"), ""), Objects.toString(r.get("middleName"), ""), r.get("surname")).replaceAll("\\s+", " ").trim();
            // b222: no college number in the file (students brought from NACTVET): CIMS gives one in the college's format
            if (r.get("registrationNo") == null || r.get("registrationNo").isBlank()) {
                r = new java.util.HashMap<>(r);
                r.put("registrationNo", registrationNumbers.next(programme, year, intake));
                generated++;
            }
            // b289: going on to the next NTA level: the earlier record hands over NACTVET's number (one per person) and the portal sign-in
            Long before = r.get("continuesRegistrationNo") == null ? null
                    : id("select id from students where upper(registration_no) = upper(?)", r.get("continuesRegistrationNo"));
            // b464: the level before a student already in CIMS: no sign-in of its own (the later record keeps the student's), and NACTVET's
            // number stays with the later record, this one keeping it as its earlier number
            Long laterLevel = r.get("continuedByRegistrationNo") == null ? null
                    : id("select id from students where upper(registration_no) = upper(?)", r.get("continuedByRegistrationNo"));
            String earlierNumber = null;
            if (laterLevel != null) {
                earlierNumber = r.get("nactvetRegNo");
                r = new java.util.HashMap<>(r);
                r.put("nactvetRegNo", null);
            }
            Long user = null;
            if (before != null) {
                user = jdbc.queryForObject("select user_id from students where id = ?", Long.class, before);
                jdbc.update("""
                        update students set earlier_nactvet_reg_no = coalesce(nactvet_reg_no, earlier_nactvet_reg_no), nactvet_reg_no = null,
                          nactvet_reg_no_confirmed_at = null, user_id = null, updated_at = now() where id = ?""", before);
                continued++;
            }
            // a sign-in for the student portal: by registration number, or the phone once they set a password with it
            boolean phoneFree = count("select count(*) from user_accounts where phone = ?", r.get("phone")) == 0;
            if (laterLevel == null && user == null && count("select count(*) from user_accounts where lower(username) = lower(?)", r.get("registrationNo")) == 0) {
                user = jdbc.queryForObject("""
                        insert into user_accounts (tenant_id, username, email, phone, full_name, password_hash, user_type, status)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, 'APPLICANT', 'ACTIVE') returning id""", Long.class,
                        r.get("registrationNo"), r.get("email") != null && count("select count(*) from user_accounts where lower(email) = lower(?)", r.get("email")) == 0 ? r.get("email") : null,
                        phoneFree ? r.get("phone") : null, name, encoder.encode(randomSecret()));
                jdbc.update("insert into user_roles (user_id, role) values (?, 'STUDENT')", user);
                accounts++;
            }
            Long studentId = jdbc.queryForObject("""
                    insert into students (tenant_id, user_id, registration_no, first_name, middle_name, surname, sex, date_of_birth, nationality, phone,
                      email, programme_id, entry_academic_year_id, intake_id, year_of_study, status, admitted_at, admitted_by_name, campus_id, import_batch_id)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?::date, ?, ?, ?, ?, ?, ?, ?, ?,
                      -- b222: admitted when their entry year began, not on the day the file was signed off
                      coalesce((select least(start_date::timestamp at time zone 'Africa/Dar_es_Salaam', now()) from academic_years where id = ?), now()),
                      ?, ?, ?) returning id""", Long.class,
                    user, r.get("registrationNo"), r.get("firstName"), r.get("middleName"), r.get("surname"), r.get("sex"), r.get("dateOfBirth"),
                    r.get("nationality"), r.get("phone"), r.get("email"), programme, year, intake, Short.parseShort(r.get("yearOfStudy")),
                    r.get("status"), year, "Data migration (" + CurrentUser.name() + ")", campus, batchId);
            if (before != null) {
                jdbc.update("update students set continued_from_student_id = ? where id = ?", before, studentId);
            }
            if (laterLevel != null) {
                // between the later record and the level it continued (if any): earlier -> this one -> later
                Long previous = jdbc.queryForObject("select continued_from_student_id from students where id = ?", Long.class, laterLevel);
                jdbc.update("update students set earlier_nactvet_reg_no = ?, continued_from_student_id = ? where id = ?", earlierNumber, previous, studentId);
                jdbc.update("update students set continued_from_student_id = ?, updated_at = now() where id = ?", studentId, laterLevel);
                earlier++;
            }
            if (extras(studentId, r)) withIndex++;
            if (before != null && r.get("nactvetRegNo") != null) {
                jdbc.update("update students set nactvet_reg_no_confirmed_at = now(), nactvet_reg_status = 'REGISTERED' where id = ? and upper(nactvet_reg_no) = upper(?)",
                        studentId, r.get("nactvetRegNo"));
            }
            if (r.get("nactvetRegNo") != null) nactvet += confirmFromNactvet(studentId, r.get("nactvetRegNo"));
        }
        return Map.of("students", rows.size(), "accounts", accounts, "academicYearsAdded", yearsAdded, "withIndexNumber", withIndex,
                "nactvetConfirmed", nactvet, "registrationNumbersGiven", generated, "continuedAtNewLevel", continued, "earlierLevels", earlier);
    }

    /**
     * A student whose NACTVET number is the one NACTVET's own enrolment list gave an applicant it registered (b111): the student is
     * linked to that applicant's row of NACTVET's verification list and the number is confirmed, so it can no longer be changed.
     */
    private int confirmFromNactvet(Long studentId, String nactvetRegNo) {
        int linked = jdbc.update("""
                update nactvet_verified_applicants set student_id = ? where student_id is null and nactvet_reg_no is not null
                  and upper(nactvet_reg_no) = upper(?)""", studentId, nactvetRegNo);
        if (linked == 0) return 0;
        jdbc.update("""
                update students set nactvet_reg_no_confirmed_at = coalesce(nactvet_reg_no_confirmed_at, now()), nactvet_reg_status = 'REGISTERED',
                  updated_at = now() where id = ? and upper(nactvet_reg_no) = upper(?)""", studentId, nactvetRegNo);
        return 1;
    }

    // ---------------------------------------------------------------- details of students already in CIMS

    private Map<String, Object> details(List<Map<String, String>> rows) {
        int indexNumbers = 0, nactvet = 0;
        for (Map<String, String> r : rows) {
            Long id = jdbc.queryForObject("select id from students where upper(registration_no) = upper(?)", Long.class, r.get("registrationNo"));
            if (r.get("phone") != null || r.get("email") != null) {
                jdbc.update("update students set phone = coalesce(?, phone), email = coalesce(?, email), updated_at = now() where id = ?",
                        r.get("phone"), r.get("email"), id);
                // the portal account gets the phone too (to reset a forgotten password), unless another account has it
                if (r.get("phone") != null) {
                    jdbc.update("""
                            update user_accounts u set phone = ? from students s where s.id = ? and u.id = s.user_id and u.phone is null
                              and not exists (select 1 from user_accounts o where o.phone = ?)""", r.get("phone"), id, r.get("phone"));
                }
            }
            if (r.get("nactvetRegNo") != null) nactvet++;
            if (extras(id, r)) indexNumbers++;
        }
        return Map.of("students", rows.size(), "nactvetNumbers", nactvet, "indexNumbers", indexNumbers);
    }

    /**
     * The optional details on the student; empty values leave what is there. The Form Four index number belongs to the applicant record
     * NACTVET, HESLB and NHIF read: a student brought in from an old system gets one (with no application) linked to their sign-in.
     * True when an index number was recorded.
     */
    private boolean extras(Long studentId, Map<String, String> r) {
        jdbc.update("""
                update students set nactvet_reg_no = case when nactvet_reg_no_confirmed_at is null then coalesce(?, nactvet_reg_no) else nactvet_reg_no end, nactvet_verification_no = coalesce(?, nactvet_verification_no),
                  region = coalesce(?, region), district = coalesce(?, district), postal_address = coalesce(?, postal_address),
                  disability = coalesce(?, disability), next_of_kin_name = coalesce(?, next_of_kin_name), next_of_kin_phone = coalesce(?, next_of_kin_phone),
                  next_of_kin_relation = coalesce(?, next_of_kin_relation), updated_at = now()
                where id = ?""", r.get("nactvetRegNo"), r.get("avn"), r.get("region"), r.get("district"), r.get("postalAddress"), r.get("disability"),
                r.get("nextOfKinName"), r.get("nextOfKinPhone"), r.get("nextOfKinRelation"), studentId);
        if (r.get("indexNumber") == null) return false;
        short year = Short.parseShort(r.get("examYear"));
        Map<String, Object> st = jdbc.queryForMap("""
                select applicant_id, user_id, first_name, middle_name, surname, sex, date_of_birth, nationality, phone from students where id = ?""", studentId);
        Long applicant = st.get("applicant_id") == null ? null : ((Number) st.get("applicant_id")).longValue();
        Long user = st.get("user_id") == null ? null : ((Number) st.get("user_id")).longValue();
        if (applicant == null && user != null) {
            applicant = jdbc.queryForList("select id from applicants where user_id = ?", Long.class, user).stream().findFirst().orElse(null);
        }
        if (applicant == null && user != null) {
            applicant = jdbc.queryForObject("""
                    insert into applicants (tenant_id, user_id, first_name, middle_name, surname, sex, date_of_birth, nationality, phone,
                      necta_index_number, necta_exam_year, names_from_necta, privacy_consent_at, privacy_notice_version)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, false, now(), 'MIGRATED') returning id""", Long.class,
                    user, st.get("first_name"), st.get("middle_name"), st.get("surname"), st.get("sex"), st.get("date_of_birth"),
                    st.get("nationality"), st.get("phone"), r.get("indexNumber"), year);
        } else if (applicant != null) {
            jdbc.update("update applicants set necta_index_number = ?, necta_exam_year = ? where id = ?", r.get("indexNumber"), year, applicant);
        }
        if (applicant == null) return false;
        jdbc.update("update students set applicant_id = ? where id = ? and applicant_id is null", applicant, studentId);
        return true;
    }

    private Long academicYear(String code, List<String> added) {
        List<Long> found = jdbc.queryForList("select id from academic_years where code = ?", Long.class, code);
        if (!found.isEmpty()) return found.get(0);
        int start = Integer.parseInt(code.substring(0, 4));
        added.add(code);
        return jdbc.queryForObject("insert into academic_years (tenant_id, code, start_date, end_date) values (cims_current_tenant(), ?, ?, ?) returning id",
                Long.class, code, LocalDate.of(start, 9, 1), LocalDate.of(start + 1, 8, 31));
    }

    // ---------------------------------------------------------------- results

    private Map<String, Object> results(Long batchId, List<Map<String, String>> rows) {
        Map<String, Long> semesters = new LinkedHashMap<>();
        for (Map<String, String> r : rows) {
            String key = r.get("registrationNo").toUpperCase() + "|" + r.get("academicYear") + "|" + r.get("semester");
            Long sem = semesters.computeIfAbsent(key, k -> jdbc.queryForObject("""
                    insert into legacy_semester_results (tenant_id, student_id, academic_year, semester_no, year_of_study, gpa, cgpa, decision, batch_id)
                    values (cims_current_tenant(), (select id from students where upper(registration_no) = upper(?)), ?, ?, ?, ?, ?, ?, ?) returning id""",
                    Long.class, r.get("registrationNo"), r.get("academicYear"), Short.parseShort(r.get("semester")), Short.parseShort(r.get("yearOfStudy")),
                    ImportService.decimal(r.get("gpa")), ImportService.decimal(r.get("cgpa")), r.get("decision"), batchId));
            jdbc.update("""
                    insert into legacy_module_results (tenant_id, semester_result_id, module_code, module_title, credits, marks, grade, points)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?)""",
                    sem, r.get("moduleCode"), r.get("moduleTitle"), ImportService.decimal(r.get("credits")), ImportService.decimal(r.get("marks")),
                    r.get("grade").toUpperCase(), ImportService.decimal(r.get("points")));
        }
        long students = rows.stream().map(r -> r.get("registrationNo").toUpperCase()).distinct().count();
        return Map.of("students", students, "semesters", semesters.size(), "modules", rows.size());
    }

    // ---------------------------------------------------------------- graduates from before CIMS (b136)

    /**
     * Each graduation year (and ceremony date) becomes an approved graduation list "Past graduates <year>", its graduands with their
     * award, classification, CGPA, certificate number and AVN; the students become graduated. Tracer studies, the AVN check and
     * the alumni list then cover them like graduates of CIMS's own lists. No certificate is printed for them.
     */
    private Map<String, Object> graduates(List<Map<String, String>> rows) {
        Map<String, Long> lists = new LinkedHashMap<>();
        String by = "Data migration (" + CurrentUser.name() + ")";
        for (Map<String, String> r : rows) {
            String key = r.get("graduationYear") + "|" + (r.get("ceremonyDate") == null ? "" : r.get("ceremonyDate"));
            Long list = lists.computeIfAbsent(key, k -> {
                String name = "Past graduates " + r.get("graduationYear") + (r.get("ceremonyDate") == null ? "" : " (" + DATE.format(LocalDate.parse(r.get("ceremonyDate"))) + ")");
                List<Long> have = jdbc.queryForList("select id from graduations where name = ?", Long.class, name);
                if (!have.isEmpty()) return have.get(0);
                return jdbc.queryForObject("""
                        insert into graduations (tenant_id, name, ceremony_date, status, approved_by_name, approved_at, board_minute_ref, created_by_name)
                        values (cims_current_tenant(), ?, ?, 'APPROVED', ?, now(), 'From the old records', ?) returning id""", Long.class,
                        name, r.get("ceremonyDate") == null ? null : LocalDate.parse(r.get("ceremonyDate")), by, by);
            });
            Map<String, Object> s = jdbc.queryForMap("select id, programme_id from students where upper(registration_no) = upper(?)", r.get("registrationNo"));
            jdbc.update("""
                    insert into graduands (tenant_id, graduation_id, student_id, programme_id, award_name, classification, cgpa, completed_semester, certificate_no, nactvet_avn)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?)""", list, s.get("id"), s.get("programme_id"), r.get("awardName"), r.get("classification"),
                    ImportService.decimal(r.get("cgpa")), r.get("completedSemester"), r.get("certificateNo"), r.get("avn"));
            jdbc.update("update students set status = 'GRADUATED', updated_at = now() where id = ?", s.get("id"));
        }
        return Map.of("graduates", rows.size(), "lists", lists.size());
    }

    // ---------------------------------------------------------------- balances

    private Map<String, Object> balances(List<Map<String, String>> rows) {
        BigDecimal owed = BigDecimal.ZERO, credit = BigDecimal.ZERO;
        int invoices = 0, credits = 0;
        for (Map<String, String> r : rows) {
            Map<String, Object> s = jdbc.queryForMap("""
                    select id, trim(first_name || ' ' || coalesce(middle_name || ' ', '') || surname) as name, phone, email
                    from students where upper(registration_no) = upper(?)""", r.get("registrationNo"));
            BigDecimal amount = new BigDecimal(r.get("amount"));
            String asAt = DATE.format(LocalDate.parse(r.get("asAt")));
            String desc = r.get("description") != null ? r.get("description")
                    : (amount.signum() > 0 ? "Balance brought forward as at " : "Credit brought forward as at ") + asAt;
            // b217: the old system's payment reference and method, kept with the balance
            String ref = r.get("paymentReference"), method = r.get("paymentMethod");
            if (ref != null || method != null) {
                String paid = " · " + (ref != null ? "Ref " + ref : "") + (ref != null && method != null ? ", " : "") + (method != null ? method : "");
                desc = desc.length() + paid.length() > 200 ? desc.substring(0, Math.max(0, 200 - paid.length())) + paid : desc + paid;
            }
            Long studentId = ((Number) s.get("id")).longValue();
            Invoice inv = billing.createInvoice(new BillingService.NewInvoice(Invoice.PayerType.STUDENT, studentId, (String) s.get("name"),
                    (String) s.get("phone"), (String) s.get("email"), "OPENING_BALANCE", null, desc,
                    List.of(new BillingService.NewInvoice.Line("OPENING_BALANCE", desc, amount.signum() > 0 ? amount : BigDecimal.ZERO))));
            if (amount.signum() > 0) {
                owed = owed.add(amount);
                invoices++;
            } else {
                // money the student paid in excess before CIMS: held as credit and used against the next invoice
                billing.postDirect(inv, amount.negate(), "Bank".equals(method) ? Payment.Source.BANK : Payment.Source.INTERNAL,
                        method != null ? method : "Opening balance", ref != null ? ref : "Credit brought forward " + asAt, null,
                        LocalDate.parse(r.get("asAt")).atStartOfDay().atOffset(ZoneOffset.ofHours(3)));
                credit = credit.add(amount.negate());
                credits++;
            }
        }
        return Map.of("balancesOwed", invoices, "amountOwed", owed, "credits", credits, "amountInCredit", credit);
    }

    // ---------------------------------------------------------------- payments made outside CIMS (b228)

    /**
     * Each payment is set against what the student owes, oldest invoice first, as several postings with the payment's reference, method and
     * day; what is left after every invoice is paid is held as credit for the next invoice.
     */
    private Map<String, Object> payments(List<Map<String, String>> rows) {
        BigDecimal total = BigDecimal.ZERO, credit = BigDecimal.ZERO;
        java.util.Set<String> students = new java.util.HashSet<>();
        int n = 0;
        for (Map<String, String> r : rows) {
            ImportProgress.current().at(ImportProgress.Stage.RECORDS, n++, rows.size(), r.get("registrationNo") + " " + r.get("paymentReference"));
            List<Long> ids = jdbc.queryForList("""
                    select i.id from invoices i join students s on (i.payer_type = 'STUDENT' and i.payer_id = s.id)
                                                              or (i.payer_type = 'APPLICANT' and s.applicant_id is not null and i.payer_id = s.applicant_id)
                    where upper(s.registration_no) = upper(?) and i.status not in ('CANCELLED', 'CREDITED')
                    order by i.created_at, i.id""", Long.class, r.get("registrationNo"));
            List<Invoice> invoices = ids.stream().map(id -> invoiceRepo.findById(id).orElseThrow()).toList();
            BigDecimal left = new BigDecimal(r.get("amount"));
            Payment.Source source = "Bank".equals(r.get("paymentMethod")) || "Cheque".equals(r.get("paymentMethod")) ? Payment.Source.BANK : Payment.Source.INTERNAL;
            java.time.OffsetDateTime paidAt = LocalDate.parse(r.get("paidDate")).atTime(12, 0).atOffset(ZoneOffset.ofHours(3));
            String ref = r.get("paymentReference");
            List<Invoice> open = invoices.stream().filter(i -> i.balance().signum() > 0).toList();
            for (int k = 0; k < open.size() && left.signum() > 0; k++) {
                Invoice inv = open.get(k);
                // the last invoice owed takes the rest: anything beyond its balance is held as credit, in the same posting
                BigDecimal part = k == open.size() - 1 ? left : left.min(inv.balance());
                if (part.compareTo(inv.balance()) > 0) credit = credit.add(part.subtract(inv.balance()));
                billing.postDirect(inv, part, source, r.get("channel"), ref, null, paidAt, false);
                left = left.subtract(part);
            }
            if (left.signum() > 0) {
                // nothing owed at all: held as credit on the latest invoice, used against the next one
                billing.postDirect(invoices.get(invoices.size() - 1), left, source, r.get("channel"), ref, null, paidAt, false);
                credit = credit.add(left);
            }
            total = total.add(new BigDecimal(r.get("amount")));
            students.add(r.get("registrationNo").toUpperCase());
        }
        return Map.of("payments", rows.size(), "students", students.size(), "amountPaid", total, "amountInCredit", credit);
    }

    // ---------------------------------------------------------------- external selections

    private Map<String, Object> selections(Long batchId, List<Map<String, String>> rows, Long windowId, String body) {
        Map<String, Object> w = jdbc.queryForMap("""
                select ay.code as year, w.name from admission_windows w join academic_years ay on ay.id = w.academic_year_id where w.id = ?""", windowId);
        String yearPart = ((String) w.get("year")).substring(0, 4);
        String prefix = TenantContext.require().code() + "/APP/" + yearPart + "/";
        int newAccounts = 0, ntaAwards = 0, teacherAwards = 0;
        List<String> notAtNecta = new ArrayList<>();
        // NECTA asked for everyone first, several at a time (b120): the rows below then find the answers ready
        List<tz.co.msingi.cims.integration.necta.NectaClient.Ask> asks = new ArrayList<>();
        for (Map<String, String> r : rows) {
            asks.add(new tz.co.msingi.cims.integration.necta.NectaClient.Ask(tz.co.msingi.cims.integration.necta.NectaClient.ExamType.CSEE,
                    r.get("indexNumber"), Integer.parseInt(r.get("examYear"))));
            if (r.get("acseeIndexNumber") != null) asks.add(new tz.co.msingi.cims.integration.necta.NectaClient.Ask(
                    tz.co.msingi.cims.integration.necta.NectaClient.ExamType.ACSEE, r.get("acseeIndexNumber"), Integer.parseInt(r.get("acseeExamYear"))));
            if (r.get("teacherIndexNumber") != null) asks.add(new tz.co.msingi.cims.integration.necta.NectaClient.Ask(
                    tz.co.msingi.cims.integration.necta.NectaClient.ExamType.valueOf(r.get("teacherExam")), r.get("teacherIndexNumber"),
                    Integer.parseInt(r.get("teacherExamYear"))));
        }
        // in parts, so the bar moves while NECTA answers
        ImportProgress progress = ImportProgress.current();
        int part = 24;
        for (int i = 0; i < asks.size(); i += part) {
            progress.at(ImportProgress.Stage.NECTA, i, asks.size(), "Results " + (i + 1) + "–" + Math.min(i + part, asks.size()) + " of " + asks.size()
                    + " (Form Four, Form Six and teacher certificates), six at a time");
            necta.prefetch(asks.subList(i, Math.min(i + part, asks.size())));
        }
        progress.at(ImportProgress.Stage.NECTA, asks.size(), asks.size(), "NECTA has answered");
        int rowNo = 0;
        for (Map<String, String> r : rows) {
          progress.at(ImportProgress.Stage.APPLYING, rowNo++, rows.size(), "Row " + r.get("_row") + ": " + r.get("firstName") + " " + r.get("surname")
                  + " (" + r.get("indexNumber") + ")");
          try {
            short examYear = Short.parseShort(r.get("examYear"));
            List<Long> existing = jdbc.queryForList("select id from applicants where necta_index_number = ? and necta_exam_year = ?", Long.class,
                    r.get("indexNumber"), examYear);
            Long applicant;
            if (!existing.isEmpty()) {
                applicant = existing.get(0);
                jdbc.update("update applicants set date_of_birth = coalesce(date_of_birth, ?::date), nationality = coalesce(nationality, ?) where id = ?",
                        r.get("dateOfBirth"), r.get("nationality"), applicant);
                details(applicant, r, false);
            } else {
                // as an unfinished sign-up: when the student signs up with the index number, the account is theirs (password and phone check)
                String name = String.join(" ", r.get("firstName"), Objects.toString(r.get("middleName"), ""), r.get("surname")).replaceAll("\\s+", " ").trim();
                Long user = jdbc.queryForObject("""
                        insert into user_accounts (tenant_id, username, phone, full_name, password_hash, user_type, status)
                        values (cims_current_tenant(), ?, ?, ?, ?, 'APPLICANT', 'PENDING_VERIFICATION') returning id""", Long.class,
                        r.get("phone"), r.get("phone"), name, encoder.encode(randomSecret()));
                jdbc.update("insert into user_roles (user_id, role) values (?, 'APPLICANT')", user);
                applicant = jdbc.queryForObject("""
                        insert into applicants (tenant_id, user_id, first_name, middle_name, surname, sex, date_of_birth, nationality, phone,
                          necta_index_number, necta_exam_year, names_from_necta, privacy_consent_at, privacy_notice_version)
                        values (cims_current_tenant(), ?, ?, ?, ?, ?, ?::date, ?, ?, ?, ?, false, now(), 'EXTERNAL') returning id""", Long.class,
                        user, r.get("firstName"), r.get("middleName"), r.get("surname"), r.get("sex"), r.get("dateOfBirth"), r.get("nationality"),
                        r.get("phone"), r.get("indexNumber"), examYear);
                details(applicant, r, true);
                if (r.get("email") != null && count("select count(*) from user_accounts where lower(email) = lower(?)", r.get("email")) == 0) {
                    jdbc.update("update user_accounts set email = ? where id = ?", r.get("email"), user);
                }
                newAccounts++;
            }
            // the Form Four results from NECTA, which NACTVET verification needs
            if (!qualifications.existsByApplicantIdAndTypeAndIndexNumber(applicant, tz.co.msingi.cims.admission.domain.ApplicantQualification.Type.CSEE, r.get("indexNumber"))) {
                var res = necta.fetchResults(tz.co.msingi.cims.integration.necta.NectaClient.ExamType.CSEE, r.get("indexNumber"), examYear);
                if (res.isPresent()) {
                    qualifications.save(tz.co.msingi.cims.admission.service.ApplicantProfileService.fromNecta(applicants.findById(applicant).orElseThrow(),
                            tz.co.msingi.cims.admission.domain.ApplicantQualification.Type.CSEE, res.get()));
                    if (res.get().premNumber() != null) {
                        jdbc.update("update applicants set prem_number = coalesce(prem_number, ?) where id = ?", res.get().premNumber(), applicant);
                    }
                } else {
                    notAtNecta.add(r.get("indexNumber") + "/" + examYear);
                }
            }
            // Form Six, from NECTA too
            if (r.get("acseeIndexNumber") != null && !qualifications.existsByApplicantIdAndTypeAndIndexNumber(applicant,
                    tz.co.msingi.cims.admission.domain.ApplicantQualification.Type.ACSEE, r.get("acseeIndexNumber"))) {
                var six = necta.fetchResults(tz.co.msingi.cims.integration.necta.NectaClient.ExamType.ACSEE, r.get("acseeIndexNumber"),
                        Short.parseShort(r.get("acseeExamYear")));
                if (six.isPresent()) {
                    qualifications.save(tz.co.msingi.cims.admission.service.ApplicantProfileService.fromNecta(applicants.findById(applicant).orElseThrow(),
                            tz.co.msingi.cims.admission.domain.ApplicantQualification.Type.ACSEE, six.get()));
                } else {
                    notAtNecta.add(r.get("acseeIndexNumber") + "/" + r.get("acseeExamYear") + " (Form Six)");
                }
            }
            // a teacher certificate or diploma (b120): from NECTA when NECTA has it, otherwise kept to be looked up again by the check
            if (r.get("teacherIndexNumber") != null) {
                var type = tz.co.msingi.cims.admission.domain.ApplicantQualification.Type.valueOf(r.get("teacherExam"));
                var exam = tz.co.msingi.cims.integration.necta.NectaClient.ExamType.valueOf(r.get("teacherExam"));
                short ty = Short.parseShort(r.get("teacherExamYear"));
                if (!qualifications.existsByApplicantIdAndTypeAndIndexNumber(applicant, type, r.get("teacherIndexNumber"))) {
                    java.util.Optional<tz.co.msingi.cims.integration.necta.NectaClient.NectaResult> t;
                    try {
                        t = necta.fetchResults(exam, r.get("teacherIndexNumber"), ty);
                    } catch (RuntimeException e) {
                        log.warn("NECTA lookup for a teacher certificate failed during an import, left unchecked: {}", e.toString());   // b408 (R-13)
                        t = java.util.Optional.empty();
                    }
                    if (t.isPresent()) {
                        qualifications.save(tz.co.msingi.cims.admission.service.ApplicantProfileService.fromNecta(applicants.findById(applicant).orElseThrow(), type, t.get()));
                    } else {
                        jdbc.update("""
                                insert into applicant_qualifications (tenant_id, applicant_id, type, index_number, exam_year, award_name, source, verified, check_status)
                                values (cims_current_tenant(), ?, ?, ?, ?, ?, 'MANUAL', false, 'PENDING')""",
                                applicant, type.name(), r.get("teacherIndexNumber"), ty, exam.label());
                        notAtNecta.add(r.get("teacherIndexNumber") + "/" + ty + " (" + type.name() + ")");
                    }
                    teacherAwards++;
                }
            }
            // an earlier NACTVET award, declared: checked by the admissions office like one declared online
            if (r.get("ntaAwardLevel") != null && r.get("ntaRegistrationNo") != null && count("select count(*) from applicant_qualifications where applicant_id = ? and type = 'NTA' and upper(index_number) = upper(?)",
                    applicant, r.get("ntaRegistrationNo")) == 0) {
                jdbc.update("""
                        insert into applicant_qualifications (tenant_id, applicant_id, type, index_number, exam_year, award_level, award_name, institution, gpa,
                          class_award, source, verified, check_status)
                        values (cims_current_tenant(), ?, 'NTA', ?, ?, ?, ?, ?, ?::numeric, ?, 'MANUAL', false, 'PENDING')""",
                        applicant, r.get("ntaRegistrationNo"), r.get("ntaAwardYear") == null ? null : Short.parseShort(r.get("ntaAwardYear")),
                        Short.parseShort(r.get("ntaAwardLevel")), r.get("ntaAwardName"), r.get("ntaInstitution"), r.get("ntaGpa"), r.get("ntaClass"));
                ntaAwards++;
            }
            Map<String, Object> wp = jdbc.queryForMap("""
                    select wp.id, p.name from window_programmes wp join programmes p on p.id = wp.programme_id
                    where wp.window_id = ? and upper(p.code) = upper(?)""", windowId, r.get("programmeCode"));
            Long wpId = ((Number) wp.get("id")).longValue();
            String ref = NumberSequenceService.format(prefix, sequences.next("APPLICATION-" + yearPart), 6);
            Long app = jdbc.queryForObject("""
                    insert into applications (tenant_id, applicant_id, window_id, reference_no, status, fee_paid, submitted_at, selected_window_programme_id,
                      source, external_body, external_ref, import_batch_id)
                    values (cims_current_tenant(), ?, ?, ?, 'SELECTED', true, now(), ?, 'EXTERNAL', ?, ?, ?) returning id""", Long.class,
                    applicant, windowId, ref, wpId, body, r.get("reference"), batchId);
            jdbc.update("""
                    insert into application_choices (tenant_id, application_id, window_programme_id, choice_order, eligible, eligibility_detail)
                    values (cims_current_tenant(), ?, ?, 1, true, ?::jsonb)""", app, wpId,
                    "{\"eligible\":true,\"matchedPathway\":\"" + body + "\",\"summary\":\"Selected by " + body + "\",\"pathways\":[]}");
            messaging.event("EXTERNAL_SELECTION", r.get("phone"), Map.of("organisation", BODY_NAMES.getOrDefault(body, ""),
                    "programme", tz.co.msingi.cims.notification.CourseNames.course((String) wp.get("name")), "referenceNo", ref));
          } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // b125: nothing is applied, and the person signing off is told which row and why, not only that something conflicts
            throw rowConflict(r, e);
          }
        }
        return Map.of("applications", rows.size(), "newApplicants", newAccounts, "window", w.get("name"), "selectedBy", body,
                "notFoundAtNecta", notAtNecta, "earlierAwardsToCheck", ntaAwards, "teacherQualifications", teacherAwards);
    }

    /** A row the database refused (b125), in words: the row, the applicant and what is already there. */
    static tz.co.msingi.cims.common.exception.BusinessRuleException rowConflict(Map<String, String> r, org.springframework.dao.DataIntegrityViolationException e) {
        String cause = e.getMostSpecificCause().getMessage();
        org.slf4j.LoggerFactory.getLogger(ImportApplier.class).warn("Selections row {} refused by the database: {}", r.get("_row"), cause);
        String who = String.join(" ", java.util.Objects.toString(r.get("firstName"), ""), java.util.Objects.toString(r.get("surname"), "")).trim()
                + " (" + r.get("indexNumber") + ", " + r.get("examYear") + ")";
        return new tz.co.msingi.cims.common.exception.BusinessRuleException("IMPORT_ROW_CONFLICT",
                "Row " + r.get("_row") + ", " + who + ": " + conflictReason(cause, r) + ". Nothing was applied: correct the row (or discard the file and upload it again).");
    }

    static String conflictReason(String cause, Map<String, String> r) {
        String c = cause == null ? "" : cause;
        if (c.contains("uq_user_accounts_phone") || c.contains("uq_user_accounts_username")) {
            return "the phone number " + r.get("phone") + " already belongs to another CIMS account (an applicant, a student or staff)";
        }
        if (c.contains("uq_user_accounts_email")) return "the e-mail " + r.get("email") + " already belongs to another CIMS account";
        if (c.contains("uq_applications_window")) return "this applicant already has an application in this admission window, perhaps withdrawn";
        if (c.contains("uq_applicants_necta_index")) return "an applicant with this Form Four index number and year is already in CIMS";
        if (c.contains("uq_applicant_qualifications")) return "the same qualification is given twice";
        if (c.contains("uq_applications_reference")) return "the next application number was already taken; sign off again";
        if (c.contains("value too long")) return "a value is longer than CIMS keeps (" + c.replaceAll("(?s).*value too long for type ([^\\n]*).*", "$1") + ")";
        if (c.contains("violates check constraint")) return "a value is not one CIMS accepts (" + c.replaceAll("(?s).*check constraint \"([^\"]+)\".*", "$1") + ")";
        if (c.contains("violates foreign key")) return "it refers to something no longer in CIMS";
        return "the database refused it (" + (c.length() > 160 ? c.substring(0, 160) : c) + ")";
    }

    /**
     * The details an applicant fills in online (b106): a new applicant takes them all; an applicant already in CIMS keeps what they
     * gave and takes only what is missing.
     */
    private void details(Long applicant, Map<String, String> r, boolean fresh) {
        String[][] cols = {{"email", "email"}, {"disability", "disability"}, {"prem_number", "premNumber"}, {"region", "region"},
                {"district", "district"}, {"ward", "ward"}, {"street", "street"}, {"postal_address", "postalAddress"},
                {"next_of_kin_name", "nextOfKinName"}, {"next_of_kin_relation", "nextOfKinRelation"}, {"next_of_kin_phone", "nextOfKinPhone"},
                {"next_of_kin_email", "nextOfKinEmail"}, {"next_of_kin_address", "nextOfKinAddress"}, {"next_of_kin_region", "nextOfKinRegion"},
                {"next_of_kin_district", "nextOfKinDistrict"}, {"primary_school", "primarySchool"}, {"olevel_school", "olevelSchool"},
                {"alevel_school", "alevelSchool"}};
        StringBuilder sql = new StringBuilder("update applicants set updated_at = now()");
        List<Object> args = new ArrayList<>();
        for (String[] c : cols) {
            if (r.get(c[1]) == null) continue;
            sql.append(", ").append(c[0]).append(fresh ? " = ?" : " = coalesce(nullif(" + c[0] + ", ''), ?)");
            args.add(r.get(c[1]));
        }
        if (args.isEmpty()) return;
        sql.append(" where id = ?");
        args.add(applicant);
        jdbc.update(sql.toString(), args.toArray());
    }

    // ---------------------------------------------------------------- helpers

    private Long id(String sql, Object arg) {
        return jdbc.queryForObject(sql, Long.class, arg);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private String randomSecret() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return Base64.getUrlEncoder().encodeToString(b);
    }
}
