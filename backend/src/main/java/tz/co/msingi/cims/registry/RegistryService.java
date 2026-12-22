package tz.co.msingi.cims.registry;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.AdmissionWindowRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.letter.AdmissionLetter;
import tz.co.msingi.cims.admission.letter.AdmissionLetterRepository;
import tz.co.msingi.cims.admission.letter.JoiningInstructions;
import tz.co.msingi.cims.common.Csv;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.common.web.PageResponse;
import tz.co.msingi.cims.finance.accounts.AccountService;
import tz.co.msingi.cims.finance.billing.AnnualBillingService;
import tz.co.msingi.cims.finance.fees.ClearanceGate;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.security.UserAccountRepository;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.registry.RegistryDtos.ChecklistRequest;
import tz.co.msingi.cims.registry.RegistryDtos.FirstRegistrationView;
import tz.co.msingi.cims.registry.RegistryDtos.HandoverOverview;
import tz.co.msingi.cims.registry.RegistryDtos.HandoverResult;
import tz.co.msingi.cims.registry.RegistryDtos.HandoverRow;
import tz.co.msingi.cims.registry.RegistryDtos.SettingsView;
import tz.co.msingi.cims.registry.RegistryDtos.StudentDetail;
import tz.co.msingi.cims.registry.RegistryDtos.StudentSummary;
import tz.co.msingi.cims.registry.RegistryRepositories.FirstRegistrationRepository;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Registration hand-over (BP-05 step 1, FR-REG-01/02): accepted applicants become students with a registration
 * number, without re-entering data. First registration (steps 4–5): originals checked at reporting, then approved.
 */
@Service
@RequiredArgsConstructor
public class RegistryService {

    private final tz.co.msingi.cims.academic.campus.CampusService campuses;

    /** Used when a window has no joining instructions listing documents to bring. */
    static final List<String> DEFAULT_DOCUMENTS = List.of("Original academic certificates", "Original birth certificate");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final StudentRepository students;
    private final tz.co.msingi.cims.platform.security.DataScope scope;
    private final FirstRegistrationRepository firstRegistrations;
    private final ApplicationRepository applications;
    private final AdmissionWindowRepository windows;
    private final AdmissionLetterRepository letters;
    private final TenantRepository tenants;
    private final UserAccountRepository users;
    private final NumberSequenceService sequences;
    private final Messaging messaging;
    private final AuditService audit;
    private final tz.co.msingi.cims.portal.ChangeRequestService changeRequests;   // b279
    private final AnnualBillingService annualBilling;
    private final AccountService accounts;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    // ------------------------------------------------------------------ settings (FR-REG-02)

    @Transactional(readOnly = true)
    public SettingsView settings() {
        Tenant t = currentTenant();
        String p = t.getRegistrationNoPattern() == null ? RegistrationNumberPattern.DEFAULT : t.getRegistrationNoPattern();
        return new SettingsView(p, t.getRegistrationNoPattern() == null, example(RegistrationNumberPattern.parse(p), t));
    }

    @Transactional(readOnly = true)
    public SettingsView preview(String pattern) {
        return new SettingsView(pattern.trim(), false, example(parse(pattern), currentTenant()));
    }

    /** Changes apply to new students only: existing registration numbers never change (BRU-06). */
    @Transactional
    public SettingsView updatePattern(String pattern) {
        RegistrationNumberPattern rp = parse(pattern);
        Tenant t = currentTenant();
        String before = t.getRegistrationNoPattern();
        t.setRegistrationNoPattern(rp.pattern());
        tenants.save(t);
        audit.record("REGISTRATION_NO_PATTERN_SET", "Tenant", t.getId(),
                Map.of("from", before == null ? RegistrationNumberPattern.DEFAULT : before, "to", rp.pattern()));
        return settings();
    }

    private static RegistrationNumberPattern parse(String pattern) {
        try {
            return RegistrationNumberPattern.parse(pattern);
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("INVALID_PATTERN", e.getMessage());
        }
    }

    private static String example(RegistrationNumberPattern p, Tenant t) {
        return p.render(new RegistrationNumberPattern.Values(t.getCode(), "ODIT", "NTA", 6, 2027, "SEPTEMBER"), 1);
    }

    // ------------------------------------------------------------------ hand-over

    @Transactional(readOnly = true)
    public HandoverOverview handoverOverview(Long windowId) {
        AdmissionWindow w = requireWindow(windowId);
        List<Application> accepted = accepted(windowId);
        List<HandoverRow> rows = rows(accepted);
        long handed = rows.stream().filter(r -> r.studentId() != null).count();
        SettingsView settings = settings();
        return new HandoverOverview(windowId, w.getName(), accepted.size(), handed, accepted.size() - handed,
                settings.registrationNoPattern(), settings.example(), rows);
    }

    /**
     * Creates student records for accepted applicants of the window (all not yet handed over, or the ones given).
     * Only applicants who accepted the offer qualify: that implies NACTVET verification and, for multiple
     * admissions, confirmation of this institution (BRU-04, BRU-05).
     */
    @Transactional
    public HandoverResult handover(Long windowId, List<Long> applicationIds) {
        AdmissionWindow w = requireWindow(windowId);
        List<Application> accepted = accepted(windowId);
        Set<Long> already = students.findByApplicationIdIn(accepted.stream().map(Application::getId).toList()).stream()
                .map(Student::getApplicationId).collect(Collectors.toSet());
        List<Application> targets;
        if (applicationIds == null || applicationIds.isEmpty()) {
            targets = accepted.stream().filter(a -> !already.contains(a.getId())).toList();
        } else {
            Map<Long, Application> byId = accepted.stream().collect(Collectors.toMap(Application::getId, Function.identity()));
            targets = new ArrayList<>();
            for (Long id : new LinkedHashSet<>(applicationIds)) {
                Application a = byId.get(id);
                if (a == null) {
                    throw new BusinessRuleException("NOT_ACCEPTED", "Application " + id + " is not an accepted offer in this window");
                }
                if (already.contains(id)) {
                    throw new BusinessRuleException("ALREADY_HANDED_OVER", a.getReferenceNo() + " already has a student record");
                }
                targets.add(a);
            }
        }
        if (targets.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_HAND_OVER", "Every accepted applicant already has a student record");
        }
        Tenant tenant = currentTenant();
        RegistrationNumberPattern pattern = RegistrationNumberPattern.parse(
                tenant.getRegistrationNoPattern() == null ? RegistrationNumberPattern.DEFAULT : tenant.getRegistrationNoPattern());
        List<Student> created = new ArrayList<>();
        var job = tz.co.msingi.cims.platform.jobs.Job.current();
        job.at(0, targets.size(), null);
        for (Application a : targets) {
            Student made = createStudent(a, w, tenant, pattern);
            created.add(made);
            job.at(created.size(), targets.size(), made.getRegistrationNo() + " " + made.fullName());   // b225
        }
        audit.record("STUDENTS_HANDED_OVER", "AdmissionWindow", windowId, Map.of("count", created.size(),
                "first", created.get(0).getRegistrationNo(), "last", created.get(created.size() - 1).getRegistrationNo()));
        return new HandoverResult(created.size(), rows(targets));
    }

    private Student createStudent(Application app, AdmissionWindow w, Tenant tenant, RegistrationNumberPattern pattern) {
        Applicant ap = app.getApplicant();
        var programme = app.getSelectedWindowProgramme().getProgramme();
        Student s = new Student();
        s.setApplicantId(ap.getId());
        s.setApplicationId(app.getId());
        s.setUserId(ap.getUser().getId());
        s.setRegistrationNo(nextRegistrationNo(pattern, new RegistrationNumberPattern.Values(tenant.getCode(), programme.getCode(),
                programme.getAwardFamily().name(), programme.getAwardLevel(), w.getAcademicYear().getStartDate().getYear(), w.getIntake().getCode())));
        s.setFirstName(ap.getFirstName());
        s.setMiddleName(ap.getMiddleName());
        s.setSurname(ap.getSurname());
        s.setSex(ap.getSex());
        s.setDateOfBirth(ap.getDateOfBirth());
        s.setNationality(ap.getNationality());
        s.setPhone(ap.getPhone());
        s.setEmail(ap.getEmail());
        s.setRegion(ap.getRegion());
        s.setDistrict(ap.getDistrict());
        s.setPostalAddress(ap.getPostalAddress());
        s.setDisability(ap.getDisability());
        s.setNextOfKinName(ap.getNextOfKinName());
        s.setNextOfKinPhone(ap.getNextOfKinPhone());
        s.setNextOfKinRelation(ap.getNextOfKinRelation());
        s.setWard(ap.getWard());
        s.setStreet(ap.getStreet());
        s.setNextOfKinEmail(ap.getNextOfKinEmail());
        s.setNextOfKinAddress(ap.getNextOfKinAddress());
        s.setNextOfKinRegion(ap.getNextOfKinRegion());
        s.setNextOfKinDistrict(ap.getNextOfKinDistrict());
        s.setNextOfKinWard(ap.getNextOfKinWard());
        s.setNextOfKinStreet(ap.getNextOfKinStreet());
        s.setPrimarySchool(ap.getPrimarySchool());
        s.setPrimarySchoolCode(ap.getPrimarySchoolCode());
        s.setOlevelSchool(ap.getOlevelSchool());
        s.setPremNumber(ap.getPremNumber());
        s.setAlevelSchool(ap.getAlevelSchool());
        s.setProgramme(programme);
        s.setEntryAcademicYear(w.getAcademicYear());
        s.setIntake(w.getIntake());
        s.setCampusId(campuses.defaultCampusFor(programme.getId()));
        s.setNactvetVerificationNo(app.getNactvetVerificationNo());
        s.setAdmissionLetterNo(letters.findByApplicationIdAndStatus(app.getId(), AdmissionLetter.Status.VALID)
                .map(AdmissionLetter::getLetterNo).orElse(null));
        s.setAdmittedAt(OffsetDateTime.now());
        s.setAdmittedByName(CurrentUser.name());
        students.save(s);

        JoiningInstructions j = w.getJoiningInstructions();
        List<String> docs = j == null || j.documentsToBring().isEmpty() ? DEFAULT_DOCUMENTS : j.documentsToBring();
        FirstRegistration f = new FirstRegistration();
        f.setStudent(s);
        f.setDocuments(docs.stream().map(d -> new FirstRegistration.DocumentCheck(d, false)).collect(Collectors.toCollection(ArrayList::new)));
        firstRegistrations.save(f);

        // fees: the invoice raised at acceptance moves to the student; bill now if it was not raised yet (BP-06)
        annualBilling.transferToStudent(s);
        annualBilling.billStudent(s, w.getAcademicYear());

        // the applicant account becomes the student's sign-in for the student portal, by registration number or phone
        users.findById(ap.getUser().getId()).ifPresent(u -> {
            u.grant(Role.STUDENT);
            if (!users.existsByUsernameIgnoreCase(s.getRegistrationNo())) u.setUsername(s.getRegistrationNo());
        });

        if (j == null) {
            messaging.event("STUDENT_WELCOME_NO_DATE", s.getPhone(), Map.of("institution", tenant.getName(), "registrationNo", s.getRegistrationNo()));
        } else {
            messaging.event("STUDENT_WELCOME", s.getPhone(), Map.of("institution", tenant.getName(), "registrationNo", s.getRegistrationNo(),
                    "reportingDate", j.reportingDate(), "venue", j.reportingVenue()));
        }
        audit.record("STUDENT_ADMITTED", "Student", s.getId(), Map.of("registrationNo", s.getRegistrationNo(), "application", app.getReferenceNo()));
        return s;
    }

    /** Next free number for the prefix; skips numbers taken under an earlier pattern so a number is never reused. */
    private String nextRegistrationNo(RegistrationNumberPattern pattern, RegistrationNumberPattern.Values v) {
        String sequenceName = "REGNO:" + pattern.prefix(v);
        for (int attempt = 0; attempt < 1000; attempt++) {
            String candidate = pattern.render(v, sequences.next(sequenceName));
            if (!students.existsByRegistrationNo(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not find a free registration number for " + sequenceName);
    }

    /** b179: applicants who accepted the offer, or accepted the place while NACTVET verifies (NACTVET stays with the offices). */
    private List<Application> accepted(Long windowId) {
        return applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Application.Status.ACCEPTED,
                Application.Status.SELECTED, Application.Status.PENDING_VERIFICATION, Application.Status.QUERIED)).stream()
                .filter(Application::isPlaceAccepted).toList();
    }

    private List<HandoverRow> rows(List<Application> apps) {
        Map<Long, Student> byApp = students.findByApplicationIdIn(apps.stream().map(Application::getId).toList()).stream()
                .collect(Collectors.toMap(Student::getApplicationId, Function.identity()));
        Map<Long, String> letterNos = letters.findByApplicationIdInAndStatus(apps.stream().map(Application::getId).toList(),
                AdmissionLetter.Status.VALID).stream().collect(Collectors.toMap(l -> l.getApplication().getId(), AdmissionLetter::getLetterNo));
        return apps.stream().map(a -> {
            Student s = byApp.get(a.getId());
            return new HandoverRow(a.getId(), a.getReferenceNo(), a.getApplicant().fullName(),
                    a.getSelectedWindowProgramme() == null ? null : a.getSelectedWindowProgramme().getProgramme().getName(),
                    letterNos.get(a.getId()), a.placeAcceptedAt(), s == null ? null : s.getId(),
                    s == null ? null : s.getRegistrationNo(), s == null ? null : s.getStatus().name(), a.getStatus() != Application.Status.ACCEPTED);
        }).toList();
    }

    // ------------------------------------------------------------------ students

    @Transactional(readOnly = true)
    public PageResponse<StudentSummary> search(Long programmeId, Student.Status status, String q, int page, int size) {
        return search(programmeId, status, null, null, q, page, size);
    }

    /** Students by programme, status, the academic year and intake they entered in (b101), and name, number or phone. */
    @Transactional(readOnly = true)
    public PageResponse<StudentSummary> search(Long programmeId, Student.Status status, Long yearId, Long intakeId, String q, int page, int size) {
        return search(programmeId, status, yearId, intakeId, null, null, q, page, size);
    }

    /** As above; {@code nactvet} HAS: only students with a NACTVET registration number, NONE: only those without (b277). */
    @Transactional(readOnly = true)
    public PageResponse<StudentSummary> search(Long programmeId, Student.Status status, Long yearId, Long intakeId, String nactvet, String missing,
                                               String q, int page, int size) {
        String nv = "HAS".equalsIgnoreCase(nactvet) ? "HAS" : "NONE".equalsIgnoreCase(nactvet) ? "NONE" : null;
        // b280: only students missing a phone, an email or the next of kin; b282: or the NIN
        String ms = missing == null ? null : switch (missing.trim().toUpperCase(Locale.ROOT)) {
            case "PHONE", "EMAIL", "NEXT_OF_KIN", "NIN" -> missing.trim().toUpperCase(Locale.ROOT);
            default -> null;
        };
        var mine = scope.current();
        if (programmeId != null) scope.requireProgramme(programmeId);
        String text = q == null || q.isBlank() ? null : q.trim();
        PageRequest paging = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.by("registrationNo"));
        java.util.Collection<Long> progs = programmeId != null ? java.util.List.of(programmeId)
                : mine.programmeIds().isEmpty() ? java.util.List.of(-1L) : mine.programmeIds();
        Page<Student> p = mine.campusLimited()
                ? students.searchInCampus(progs, mine.campusIds(), mine.mainCampus(), status, yearId, intakeId, nv, ms, text, paging)
                : mine.all() || programmeId != null ? students.search(programmeId, status, yearId, intakeId, nv, ms, text, paging)
                : students.searchIn(progs, status, yearId, intakeId, nv, ms, text, paging);
        return PageResponse.of(p, StudentSummary::of);
    }

    /**
     * b283: how many of the students the list shows (same filters, same scope) have no phone, email, next of kin, NIN or NACTVET
     * registration number; "students" is the total.
     */
    @Transactional(readOnly = true)
    public Map<String, Long> completeness(Long programmeId, Student.Status status, Long yearId, Long intakeId, String q) {
        Map<String, Long> m = new java.util.LinkedHashMap<>();
        m.put("students", search(programmeId, status, yearId, intakeId, null, null, q, 0, 1).totalElements());
        for (String k : List.of("PHONE", "EMAIL", "NEXT_OF_KIN", "NIN")) {
            m.put(k, search(programmeId, status, yearId, intakeId, null, k, q, 0, 1).totalElements());
        }
        m.put("NACTVET", search(programmeId, status, yearId, intakeId, "NONE", null, q, 0, 1).totalElements());
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Long> stats() {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Student.Status s : Student.Status.values()) out.put(s.name(), 0L);
        var mine = scope.current();
        java.util.Collection<Long> progs = mine.programmeIds().isEmpty() ? java.util.List.of(-1L) : mine.programmeIds();
        (mine.all() ? students.countByStatus() : mine.campusLimited() ? students.countByStatusInCampus(progs, mine.campusIds(), mine.mainCampus())
                : students.countByStatusIn(progs))
                .forEach(r -> out.put(((Student.Status) r[0]).name(), ((Number) r[1]).longValue()));
        return out;
    }

    @Transactional(readOnly = true)
    public StudentDetail detail(Long studentId) {
        Student s = requireStudent(studentId);
        scope.requireStudent(s.getProgramme().getId(), s.getCampusId());
        return detail(s);
    }

    private StudentDetail detail(Student s) {
        String ref = s.getApplicationId() == null ? null : applications.findById(s.getApplicationId()).map(Application::getReferenceNo).orElse(null);
        return new StudentDetail(StudentSummary.of(s), s.getFirstName(), s.getMiddleName(), s.getSurname(), s.getDateOfBirth(),
                s.getNationality(), s.getEmail(), s.getRegion(), s.getDistrict(), s.getPostalAddress(), s.getDisability(),
                s.getNextOfKinName(), s.getNextOfKinPhone(), s.getNextOfKinRelation(), s.getProgramme().getAwardName(), ref,
                s.getNactvetVerificationNo(), s.getAdmissionLetterNo(), s.getAdmittedAt(), s.getAdmittedByName(),
                FirstRegistrationView.of(firstRegistrations.findByStudentId(s.getId()).orElse(null)),
                s.getCampusId() != null ? s.getCampusId() : campuses.defaultCampusFor(s.getProgramme().getId()),
                campuses.campusName(s.getCampusId() != null ? s.getCampusId() : campuses.defaultCampusFor(s.getProgramme().getId())),
                s.getStudentCategoryId(), campuses.categoryName(s.getStudentCategoryId()), s.getPremNumber(), s.getNactvetRegNo(),
                s.getId() == null ? null : jdbc.queryForObject("select nactvet_reg_status from students where id = ?", String.class, s.getId()),
                s.getNactvetRegNo() != null && s.getId() != null && nactvetNumberConfirmed(s.getId()),
                s.getId() == null ? null : levelLink("s.id = (select continued_from_student_id from students where id = ?)", s.getId()),
                s.getId() == null ? null : levelLink("s.continued_from_student_id = ?", s.getId()),
                s.getId() == null ? null : jdbc.queryForObject("select earlier_nactvet_reg_no from students where id = ?", String.class, s.getId()),
                s.getWard(), s.getStreet());
    }

    /** b289: the student's record at the level before or after this one. */
    private RegistryDtos.LevelLink levelLink(String where, Long id) {
        return jdbc.query("select s.id, s.registration_no, p.name, s.status from students s join programmes p on p.id = s.programme_id where " + where
                        + " order by s.id limit 1",
                (rs, i) -> new RegistryDtos.LevelLink(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), id)
                .stream().findFirst().orElse(null);
    }

    /** NACTVET has confirmed the student's number (registered there, or the number came from NACTVET's list): it is fixed. */
    private boolean nactvetNumberConfirmed(long studentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select nactvet_reg_no_confirmed_at is not null from students where id = ?", Boolean.class, studentId));
    }

    /** Letters, digits and / - . only, as NACTVET writes its registration numbers (NS9999/0024/2021). */
    public static final java.util.regex.Pattern NACTVET_NUMBER = java.util.regex.Pattern.compile("^[A-Za-z0-9][A-Za-z0-9/.-]{3,39}$");

    /** b279: Registry fills in or corrects a student's contact details (phone, email, address, disability, next of kin). */
    @Transactional
    public StudentDetail editContacts(Long studentId, Map<String, String> values) {
        Student s = requireStudent(studentId);
        scope.requireStudent(s.getProgramme().getId(), s.getCampusId());
        changeRequests.staffEdit(s, values == null ? Map.of() : values);
        return detail(s);
    }

    /** The Registrar records the student's NACTVET registration number (FR-REG-07); it must not belong to another student. */
    @Transactional
    public StudentDetail setNactvetNumber(Long studentId, String number) {
        Student s = requireStudent(studentId);
        scope.requireStudent(s.getProgramme().getId(), s.getCampusId());
        String n = number == null || number.isBlank() ? null : number.trim().toUpperCase(Locale.ROOT);
        if (n != null && !NACTVET_NUMBER.matcher(n).matches()) {
            throw new tz.co.msingi.cims.common.exception.BusinessRuleException("NACTVET_NUMBER_INVALID",
                    "A NACTVET registration number has letters, digits and / - . only, like NS9999/0024/2021");
        }
        if (n != null) {
            String other = jdbc.queryForList("select registration_no from students where upper(nactvet_reg_no) = ? and id <> ?", String.class, n, s.getId())
                    .stream().findFirst().orElse(null);
            if (other != null) {
                throw new tz.co.msingi.cims.common.exception.BusinessRuleException("NACTVET_NUMBER_TAKEN", n + " is already the NACTVET number of " + other);
            }
        }
        String before = s.getNactvetRegNo();
        if (java.util.Objects.equals(before, n)) return detail(s);
        if (before != null && nactvetNumberConfirmed(s.getId())) {
            throw new tz.co.msingi.cims.common.exception.BusinessRuleException("NACTVET_NUMBER_CONFIRMED", before
                    + " is confirmed by NACTVET and is how NACTVET knows this student, so it cannot be changed. If NACTVET has it wrong, ask NACTVET to correct it.");
        }
        s.setNactvetRegNo(n);
        // a number from NACTVET's own list of enrolled students (accepting a suggestion) is confirmed from now on
        if (n != null) {
            jdbc.update("""
                    update students set nactvet_reg_no_confirmed_at = now() where id = ?
                      and (nactvet_reg_status = 'REGISTERED'
                           or exists (select 1 from nactvet_number_lines l where l.student_id = ? and upper(l.nactvet_reg_no) = ?))""",
                    s.getId(), s.getId(), n);
        }
        audit.record("STUDENT_NACTVET_NUMBER_SET", "Student", s.getId(), java.util.Map.of("from", String.valueOf(before), "to", String.valueOf(n)));
        return detail(s);
    }

    /** Sets the fee category the student is billed under from now on (FR-FIN-01); invoices already issued keep their amounts. */
    @Transactional
    public StudentDetail setCategory(Long studentId, Long categoryId) {
        Student s = requireStudent(studentId);
        scope.requireStudent(s.getProgramme().getId(), s.getCampusId());
        if (categoryId != null && campuses.categoryName(categoryId) == null) {
            throw new tz.co.msingi.cims.common.exception.NotFoundException("Student category", categoryId);
        }
        Long before = s.getStudentCategoryId();
        s.setStudentCategoryId(categoryId);
        audit.record("STUDENT_CATEGORY_SET", "Student", s.getId(), java.util.Map.of("from", String.valueOf(campuses.categoryName(before)),
                "to", String.valueOf(campuses.categoryName(categoryId))));
        return detail(s);
    }

    /** Class list for a programme (CSV): registered (active) students, or all non-exited ones. */
    @Transactional
    public String classList(Long programmeId, boolean activeOnly) {
        scope.requireProgramme(programmeId);
        Set<Student.Status> statuses = activeOnly ? Set.of(Student.Status.ACTIVE) : Set.of(Student.Status.ADMITTED, Student.Status.ACTIVE);
        StringBuilder sb = new StringBuilder(Csv.line("S/N", "Registration No", "Name", "Sex", "Programme", "Year of study", "Phone", "Status"));
        int n = 0;
        for (Student s : students.findByProgrammeIdAndStatusInOrderBySurnameAscFirstNameAsc(programmeId, statuses)) {
            sb.append(Csv.line(++n, s.getRegistrationNo(), s.getSurname().toUpperCase(Locale.ROOT) + ", " + s.getFirstName()
                    + (s.getMiddleName() == null ? "" : " " + s.getMiddleName()), s.getSex(), s.getProgramme().getName(),
                    s.getYearOfStudy(), s.getPhone(), s.getStatus().name()));
        }
        audit.record("CLASS_LIST_EXPORTED", "Programme", programmeId, Map.of("students", n, "activeOnly", activeOnly));
        return sb.toString();
    }

    // ------------------------------------------------------------------ first registration (BP-05 steps 4–5)

    /** Records which originals were seen when the student reported; can be saved as often as needed until approval. */
    @Transactional
    public StudentDetail saveChecklist(Long studentId, ChecklistRequest req) {
        Student s = requireStudent(studentId);
        FirstRegistration f = requirePendingRegistration(s);
        Map<String, Boolean> given = new LinkedHashMap<>();
        req.documents().forEach(d -> given.put(d.item().trim(), d.verified()));
        Set<String> known = f.getDocuments().stream().map(FirstRegistration.DocumentCheck::item).collect(Collectors.toSet());
        for (String item : given.keySet()) {
            if (!known.contains(item)) {
                throw new BusinessRuleException("UNKNOWN_DOCUMENT", "'" + item + "' is not on this student's checklist");
            }
        }
        f.setDocuments(f.getDocuments().stream()
                .map(d -> new FirstRegistration.DocumentCheck(d.item(), given.getOrDefault(d.item(), d.verified())))
                .collect(Collectors.toCollection(ArrayList::new)));
        if (f.getReportedAt() == null) f.setReportedAt(OffsetDateTime.now());
        f.setRemarks(req.remarks() == null || req.remarks().isBlank() ? null : req.remarks().trim());
        f.setCheckedByName(CurrentUser.name());
        audit.record("FIRST_REGISTRATION_CHECKED", "Student", s.getId(), Map.of("verified",
                f.getDocuments().stream().filter(FirstRegistration.DocumentCheck::verified).count(), "of", f.getDocuments().size()));
        return detail(s);
    }

    /** Registry approval: the student becomes ACTIVE (BRU-04). All originals on the checklist must have been seen. */
    @Transactional
    public StudentDetail approveFirstRegistration(Long studentId) {
        Student s = requireStudent(studentId);
        FirstRegistration f = requirePendingRegistration(s);
        List<String> outstanding = f.getDocuments().stream().filter(d -> !d.verified()).map(FirstRegistration.DocumentCheck::item).toList();
        if (!outstanding.isEmpty()) {
            throw new BusinessRuleException("DOCUMENTS_OUTSTANDING", "Originals not yet verified: " + String.join(", ", outstanding));
        }
        if (s.getStatus() != Student.Status.ADMITTED) {
            throw new BusinessRuleException("INVALID_STATUS", "Only admitted students can complete first registration");
        }
        accounts.requireCleared(s, ClearanceGate.Gate.REGISTRATION); // FR-FIN-06 registration gate
        f.setStatus(FirstRegistration.Status.APPROVED);
        f.setApprovedAt(OffsetDateTime.now());
        f.setApprovedBy(CurrentUser.requireId());
        f.setApprovedByName(CurrentUser.name());
        s.setStatus(Student.Status.ACTIVE);
        audit.record("FIRST_REGISTRATION_APPROVED", "Student", s.getId(), Map.of("registrationNo", s.getRegistrationNo()));
        messaging.event("REGISTRATION_COMPLETE", s.getPhone(), Map.of("institution", currentTenant().getName(), "registrationNo", s.getRegistrationNo()));
        return detail(s);
    }

    // ------------------------------------------------------------------ helpers

    private FirstRegistration requirePendingRegistration(Student s) {
        FirstRegistration f = firstRegistrations.findByStudentId(s.getId())
                .orElseThrow(() -> new BusinessRuleException("NO_FIRST_REGISTRATION", "This student has no first registration record"));
        if (f.getStatus() == FirstRegistration.Status.APPROVED) {
            throw new BusinessRuleException("ALREADY_REGISTERED", "First registration was already approved");
        }
        return f;
    }

    private Student requireStudent(Long id) {
        return students.findById(id).orElseThrow(() -> new NotFoundException("Student", id));
    }

    private AdmissionWindow requireWindow(Long id) {
        return windows.findById(id).orElseThrow(() -> new NotFoundException("Admission window", id));
    }

    private Tenant currentTenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }
}
