package tz.co.msingi.cims.admission.school;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.academic.campus.CampusService;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.IntakeRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.admission.service.PhoneNumbers;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.finance.billing.AnnualBillingService;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.portal.family.GuardianLinks;
import tz.co.msingi.cims.registry.RegistrationNumbers;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * b447: a parent asks a school for a place for a child: no account, no Form Four index number, no NECTA or NACTVET step. The school
 * offers a place (with an assessment date if it holds one), puts the child on the waiting list or declines, each by SMS to the parent,
 * and enrols an offered child as a pupil of the class: the parent becomes the pupil's guardian for the family portal and the class's
 * approved fee structure bills the pupil. Only a school takes requests.
 */
@Service
@RequiredArgsConstructor
public class EnrolmentRequestService {

    static final Set<String> KINDS = Set.of("BIRTH_CERTIFICATE", "TRANSFER_LETTER", "SCHOOL_REPORT", "PHOTO", "OTHER");
    static final Set<String> TYPES = Set.of("application/pdf", "image/jpeg", "image/png");
    static final int MAX_BYTES = 5 * 1024 * 1024;
    /** A parent's phone may send this many requests a day (one per child, with room for a correction). */
    static final int PER_PHONE_PER_DAY = 4;
    static final int PER_SCHOOL_PER_DAY = 400;
    private static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final NumberSequenceService sequences;
    private final Messaging messaging;
    private final AuditService audit;
    private final StudentRepository students;
    private final ProgrammeRepository programmes;
    private final AcademicYearRepository years;
    private final IntakeRepository intakes;
    private final RegistrationNumbers registrationNumbers;
    private final CampusService campuses;
    private final GuardianLinks guardians;
    private final AnnualBillingService annualBilling;

    public record ClassOption(Long id, String code, String name) {
    }

    public record Settings(boolean open, Long academicYearId, String academicYear, LocalDate closesOn, String note, String updatedByName,
                           OffsetDateTime updatedAt) {
    }

    public record SettingsInput(boolean open, Long academicYearId, LocalDate closesOn, String note) {
    }

    /** What the public page shows: whether requests are taken now, for which year, the classes, and the school's note. */
    public record PublicInfo(boolean school, boolean open, String academicYear, LocalDate closesOn, String note, List<ClassOption> classes) {
    }

    public record RequestInput(String firstName, String middleName, String surname, String sex, LocalDate dateOfBirth, Long classId,
                               String previousSchool, String previousCentreNo, String previousClass, String needs, String parentName,
                               String parentRelation, String parentPhone, String parentEmail, String parentOccupation, String region,
                               String district, String street, String otherContactName, String otherContactPhone, String message, String ward) {
    }

    public record Submitted(String referenceNo, String childName, String className) {
    }

    /** What a parent sees when checking a request: no one else's details, nothing the parent did not give. */
    public record PublicStatus(String referenceNo, String childName, String className, String status, OffsetDateTime assessmentAt, String note) {
    }

    public record Row(Long id, String referenceNo, String childName, String sex, LocalDate dateOfBirth, Long classId, String className,
                      String previousSchool, String parentName, String parentPhone, String status, OffsetDateTime assessmentAt, int documents,
                      Long studentId, String registrationNo, OffsetDateTime createdAt) {
    }

    public record Document(Long id, String kind, String fileName, String contentType, int sizeBytes) {
    }

    public record Detail(Long id, String referenceNo, String firstName, String middleName, String surname, String sex, LocalDate dateOfBirth,
                         Long classId, String className, String academicYear, String previousSchool, String previousCentreNo,
                         String previousClass, String needs, String parentName, String parentRelation, String parentPhone, String parentEmail,
                         String parentOccupation, String region, String district, String street, String otherContactName,
                         String otherContactPhone, String message, String status, OffsetDateTime assessmentAt, String decisionNote,
                         String decidedByName, OffsetDateTime decidedAt, Long studentId, String registrationNo, OffsetDateTime createdAt,
                         List<Document> documents, String ward) {
    }

    public record DecisionInput(String action, OffsetDateTime assessmentAt, String note, boolean sms) {
    }

    public record FileContent(String fileName, String contentType, byte[] data) {
    }

    // ---------------------------------------------------------------- settings

    private boolean school() {
        return "SCHOOL".equals(jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null,
                TenantContext.requireTenantId()));
    }

    private void requireSchool() {
        if (!school()) throw new BusinessRuleException("NOT_A_SCHOOL", "Requests for a place are for schools; a college admits through its admission windows.");
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        List<Settings> s = jdbc.query("""
                select s.open, s.academic_year_id, y.code as year_name, s.closes_on, s.note, s.updated_by_name, s.updated_at
                from school_enrolment_settings s left join academic_years y on y.id = s.academic_year_id""",
                (rs, i) -> new Settings(rs.getBoolean("open"), (Long) rs.getObject("academic_year_id"), rs.getString("year_name"),
                        rs.getObject("closes_on", LocalDate.class), rs.getString("note"), rs.getString("updated_by_name"),
                        rs.getObject("updated_at", OffsetDateTime.class)));
        return s.isEmpty() ? new Settings(false, null, null, null, null, null, null) : s.get(0);
    }

    @Transactional
    public Settings saveSettings(SettingsInput in) {
        requireSchool();
        if (in.open() && in.academicYearId() == null) {
            throw new BusinessRuleException("YEAR_REQUIRED", "Choose the school year the places are for before taking requests.");
        }
        if (in.academicYearId() != null && years.findById(in.academicYearId()).isEmpty()) throw new NotFoundException("School year not found");
        jdbc.update("""
                insert into school_enrolment_settings (tenant_id, open, academic_year_id, closes_on, note, updated_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?)
                on conflict (tenant_id) do update set open = excluded.open, academic_year_id = excluded.academic_year_id,
                  closes_on = excluded.closes_on, note = excluded.note, updated_by_name = excluded.updated_by_name, updated_at = now()""",
                in.open(), in.academicYearId(), in.closesOn(), clean(in.note(), 1000), CurrentUser.name());
        audit.record("ENROLMENT_SETTINGS_CHANGED", "School", TenantContext.requireTenantId(),
                Map.of("open", in.open(), "closesOn", in.closesOn() == null ? "-" : in.closesOn().toString()));
        return settings();
    }

    // ---------------------------------------------------------------- the public page

    @Transactional(readOnly = true)
    public PublicInfo publicInfo() {
        if (!school()) return new PublicInfo(false, false, null, null, null, List.of());
        Settings s = settings();
        boolean open = s.open() && (s.closesOn() == null || !LocalDate.now(TZ).isAfter(s.closesOn()));
        return new PublicInfo(true, open, s.academicYear(), s.closesOn(), s.note(), open ? classes() : List.of());
    }

    private List<ClassOption> classes() {
        return jdbc.query("select p.id, p.code, p.name from programmes p where p.active order by " + tz.co.msingi.cims.academic.school.SchoolClassService.ORDER,
                (rs, i) -> new ClassOption(rs.getLong(1), rs.getString(2), rs.getString(3)));
    }

    @Transactional
    public Submitted submit(RequestInput in, Map<String, MultipartFile> files) throws IOException {
        PublicInfo info = publicInfo();
        if (!info.school()) requireSchool();
        if (!info.open()) throw new BusinessRuleException("ENROLMENT_CLOSED", "The school is not taking requests for places at the moment.");
        String first = required(in.firstName(), 60, "the child's first name");
        String surname = required(in.surname(), 60, "the child's surname");
        String sex = in.sex() == null ? "" : in.sex().trim().toUpperCase(Locale.ROOT);
        if (!sex.equals("M") && !sex.equals("F")) throw new BusinessRuleException("SEX_REQUIRED", "Say whether the child is a boy or a girl.");
        LocalDate dob = in.dateOfBirth();
        LocalDate today = LocalDate.now(TZ);
        if (dob == null || dob.isAfter(today.minusYears(2)) || dob.isBefore(today.minusYears(25))) {
            throw new BusinessRuleException("DOB_INVALID", "Give the child's date of birth as on the birth certificate.");
        }
        ClassOption cls = info.classes().stream().filter(c -> c.id().equals(in.classId())).findFirst()
                .orElseThrow(() -> new BusinessRuleException("CLASS_REQUIRED", "Choose the class the place is for."));
        String parent = required(in.parentName(), 150, "your name");
        String relation = required(in.parentRelation(), 30, "how you are related to the child");
        String phone = phone(in.parentPhone(), "your mobile number");
        String other = in.otherContactPhone() == null || in.otherContactPhone().isBlank() ? null : phone(in.otherContactPhone(), "the other contact's mobile number");
        Integer byPhone = jdbc.queryForObject("select count(*) from enrolment_requests where parent_phone = ? and created_at > now() - interval '1 day'",
                Integer.class, phone);
        Integer all = jdbc.queryForObject("select count(*) from enrolment_requests where created_at > now() - interval '1 day'", Integer.class);
        if ((byPhone != null && byPhone >= PER_PHONE_PER_DAY) || (all != null && all >= PER_SCHOOL_PER_DAY)) {
            throw new BusinessRuleException("TOO_MANY_REQUESTS", "Too many requests today from this number. Call the school, or try again tomorrow.");
        }
        Map<String, MultipartFile> docs = new LinkedHashMap<>();
        if (files != null) {
            for (Map.Entry<String, MultipartFile> e : files.entrySet()) {
                MultipartFile f = e.getValue();
                if (f == null || f.isEmpty()) continue;
                String kind = e.getKey().toUpperCase(Locale.ROOT);
                if (!KINDS.contains(kind)) throw new BusinessRuleException("DOCUMENT_KIND", "Unknown document: " + e.getKey());
                if (f.getSize() > MAX_BYTES) throw new BusinessRuleException("DOCUMENT_TOO_BIG", f.getOriginalFilename() + " is over 5 MB.");
                if (!TYPES.contains(f.getContentType()) || !looksLike(f.getBytes(), f.getContentType())) {
                    throw new BusinessRuleException("DOCUMENT_TYPE", f.getOriginalFilename() + ": send a PDF or a photo (JPEG or PNG).");
                }
                // b475 (L-4): no active content in a PDF, and ClamAV, as for every other upload
                tz.co.msingi.cims.common.web.UploadSafety.check(f.getBytes(), f.getContentType(), f.getOriginalFilename());
                docs.put(kind, f);
            }
        }
        String year = String.valueOf(today.getYear());
        String ref = NumberSequenceService.format(code() + "/ENR/" + year + "/", sequences.next("ENROLMENT_REQUEST_" + year), 5);
        Long yearId = settings().academicYearId();
        Long id = jdbc.queryForObject("""
                insert into enrolment_requests (tenant_id, reference_no, first_name, middle_name, surname, sex, date_of_birth, programme_id,
                  academic_year_id, previous_school, previous_centre_no, previous_class, needs, parent_name, parent_relation, parent_phone,
                  parent_email, parent_occupation, region, district, street, other_contact_name, other_contact_phone, message, ward)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                ref, name(first), name(clean(in.middleName(), 60)), name(surname), sex, dob, cls.id(), yearId, clean(in.previousSchool(), 200),
                upper(clean(in.previousCentreNo(), 20)), clean(in.previousClass(), 60), clean(in.needs(), 500), parent, relation, phone,
                clean(in.parentEmail(), 150), clean(in.parentOccupation(), 100), clean(in.region(), 60), clean(in.district(), 80),
                clean(in.street(), 120), clean(in.otherContactName(), 150), other, clean(in.message(), 1000), clean(in.ward(), 80));
        for (Map.Entry<String, MultipartFile> d : docs.entrySet()) {
            MultipartFile f = d.getValue();
            jdbc.update("""
                    insert into enrolment_request_documents (tenant_id, request_id, kind, file_name, content_type, size_bytes, data)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?)""", id, d.getKey(), clean(f.getOriginalFilename(), 200) == null ? d.getKey().toLowerCase(Locale.ROOT)
                    : clean(f.getOriginalFilename(), 200), f.getContentType(), (int) f.getSize(), f.getBytes());
        }
        String child = name(first) + " " + name(surname);
        messaging.event("ENROLMENT_RECEIVED", phone, Map.of("student", child, "programme", cls.name(), "referenceNo", ref));
        audit.record("ENROLMENT_REQUESTED", "EnrolmentRequest", id, Map.of("reference", ref, "class", cls.code(), "documents", docs.size()));
        return new Submitted(ref, child, cls.name());
    }

    /** A parent checks a request with its reference and the phone it was made with. */
    @Transactional(readOnly = true)
    public PublicStatus status(String reference, String phone) {
        requireSchool();
        String p = PhoneNumbers.normalise(phone == null ? "" : phone);
        List<PublicStatus> r = jdbc.query("""
                select e.reference_no, e.first_name || ' ' || e.surname as child, p.name as class_name, e.status, e.assessment_at,
                  case when e.status in ('OFFERED', 'DECLINED', 'WAITLISTED') then e.decision_note end as note
                from enrolment_requests e join programmes p on p.id = e.programme_id
                where upper(e.reference_no) = upper(?) and e.parent_phone = ?""",
                (rs, i) -> new PublicStatus(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class), rs.getString(6)), reference == null ? "" : reference.trim(), p);
        if (r.isEmpty()) throw new NotFoundException("No request with that reference for this phone number");
        return r.get(0);
    }

    // ---------------------------------------------------------------- b467 (N-2): how long children's documents are kept

    /** Days the documents of a request that came to nothing are kept after it ended. */
    public static final int KEEP_DAYS = 90;

    /**
     * Removes the documents (birth certificate, photo, transfer letter, school report) of requests that came to nothing: declined or
     * withdrawn more than {@value #KEEP_DAYS} days ago, or never enrolled once their school year ended more than {@value #KEEP_DAYS}
     * days ago. The request stays, for the school's records. Documents of children enrolled stay with the pupil's request.
     */
    @Transactional
    public int removeLapsedDocuments() {
        List<Long> ids = jdbc.queryForList("""
                select e.id from enrolment_requests e left join academic_years y on y.id = e.academic_year_id
                where e.documents_removed_at is null and e.status <> 'ENROLLED'
                  and ((e.status in ('DECLINED', 'WITHDRAWN') and coalesce(e.decided_at, e.updated_at) < now() - make_interval(days => ?))
                       or (y.end_date is not null and y.end_date < current_date - ?))
                  and exists (select 1 from enrolment_request_documents d where d.request_id = e.id)""", Long.class, KEEP_DAYS, KEEP_DAYS);
        for (Long id : ids) {
            int files = jdbc.update("delete from enrolment_request_documents where request_id = ?", id);
            jdbc.update("update enrolment_requests set documents_removed_at = now() where id = ?", id);
            audit.recordAs(null, "CIMS (retention)", "ENROLMENT_DOCUMENTS_REMOVED", "EnrolmentRequest", id, Map.of("files", files, "keptDays", KEEP_DAYS));
        }
        return ids.size();
    }

    // ---------------------------------------------------------------- the school's office

    @Transactional(readOnly = true)
    public List<Row> list(String status, Long classId, String q) {
        StringBuilder where = new StringBuilder(" where true");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) { where.append(" and e.status = ?"); args.add(status); }
        if (classId != null) { where.append(" and e.programme_id = ?"); args.add(classId); }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim().toLowerCase(Locale.ROOT).replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" and (lower(e.first_name || ' ' || coalesce(e.middle_name, '') || ' ' || e.surname) like ? or lower(e.reference_no) like ?"
                    + " or e.parent_phone like ? or lower(e.parent_name) like ?)");
            args.add(like); args.add(like); args.add(like); args.add(like);
        }
        return jdbc.query("""
                select e.*, p.name as class_name, s.registration_no,
                  (select count(*) from enrolment_request_documents d where d.request_id = e.id) as documents
                from enrolment_requests e join programmes p on p.id = e.programme_id left join students s on s.id = e.student_id""" + where
                + " order by e.created_at desc limit 500", (rs, i) -> new Row(rs.getLong("id"), rs.getString("reference_no"),
                childName(rs.getString("first_name"), rs.getString("middle_name"), rs.getString("surname")), rs.getString("sex"),
                rs.getObject("date_of_birth", LocalDate.class), rs.getLong("programme_id"), rs.getString("class_name"),
                rs.getString("previous_school"), rs.getString("parent_name"), rs.getString("parent_phone"), rs.getString("status"),
                rs.getObject("assessment_at", OffsetDateTime.class), rs.getInt("documents"), (Long) rs.getObject("student_id"),
                rs.getString("registration_no"), rs.getObject("created_at", OffsetDateTime.class)), args.toArray());
    }

    @Transactional(readOnly = true)
    public Detail get(Long id) {
        List<Document> docs = jdbc.query("select id, kind, file_name, content_type, size_bytes from enrolment_request_documents where request_id = ? order by id",
                (rs, i) -> new Document(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5)), id);
        List<Detail> d = jdbc.query("""
                select e.*, p.name as class_name, y.code as year_name, s.registration_no
                from enrolment_requests e join programmes p on p.id = e.programme_id left join academic_years y on y.id = e.academic_year_id
                left join students s on s.id = e.student_id where e.id = ?""", (rs, i) -> new Detail(rs.getLong("id"), rs.getString("reference_no"),
                rs.getString("first_name"), rs.getString("middle_name"), rs.getString("surname"), rs.getString("sex"),
                rs.getObject("date_of_birth", LocalDate.class), rs.getLong("programme_id"), rs.getString("class_name"), rs.getString("year_name"),
                rs.getString("previous_school"), rs.getString("previous_centre_no"), rs.getString("previous_class"), rs.getString("needs"),
                rs.getString("parent_name"), rs.getString("parent_relation"), rs.getString("parent_phone"), rs.getString("parent_email"),
                rs.getString("parent_occupation"), rs.getString("region"), rs.getString("district"), rs.getString("street"),
                rs.getString("other_contact_name"), rs.getString("other_contact_phone"), rs.getString("message"), rs.getString("status"),
                rs.getObject("assessment_at", OffsetDateTime.class), rs.getString("decision_note"), rs.getString("decided_by_name"),
                rs.getObject("decided_at", OffsetDateTime.class), (Long) rs.getObject("student_id"), rs.getString("registration_no"),
                rs.getObject("created_at", OffsetDateTime.class), docs, rs.getString("ward")), id);
        if (d.isEmpty()) throw new NotFoundException("Enrolment request not found");
        return d.get(0);
    }

    @Transactional   // the viewing is audited
    public FileContent document(Long id, Long documentId) {
        List<FileContent> f = jdbc.query("select file_name, content_type, data from enrolment_request_documents where id = ? and request_id = ?",
                (rs, i) -> new FileContent(rs.getString(1), rs.getString(2), rs.getBytes(3)), documentId, id);
        if (f.isEmpty()) throw new NotFoundException("Document not found");
        audit.record("ENROLMENT_DOCUMENT_VIEWED", "EnrolmentRequest", id, Map.of("document", documentId));
        return f.get(0);
    }

    /** OFFER (with an assessment date, if the school holds one), WAITLIST, DECLINE or WITHDRAW (the parent no longer wants the place). */
    @Transactional
    public Detail decide(Long id, DecisionInput in) {
        requireSchool();
        lock(id);
        Detail d = get(id);
        String action = in.action() == null ? "" : in.action().toUpperCase(Locale.ROOT);
        String status = switch (action) {
            case "OFFER" -> "OFFERED";
            case "WAITLIST" -> "WAITLISTED";
            case "DECLINE" -> "DECLINED";
            case "WITHDRAW" -> "WITHDRAWN";
            default -> throw new BusinessRuleException("ACTION_INVALID", "Offer a place, put on the waiting list, decline or withdraw.");
        };
        if ("ENROLLED".equals(d.status())) throw new BusinessRuleException("ALREADY_ENROLLED", d.referenceNo() + " is already enrolled.");
        String note = clean(in.note(), 500);
        if ("DECLINED".equals(status) && note == null) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why there is no place: the parent reads it in the SMS.");
        }
        OffsetDateTime assessment = "OFFERED".equals(status) ? in.assessmentAt() : null;
        jdbc.update("""
                update enrolment_requests set status = ?, assessment_at = ?, decision_note = ?, decided_by_name = ?, decided_at = now(),
                  updated_at = now() where id = ?""", status, assessment == null ? null : Timestamp.from(assessment.toInstant()), note, CurrentUser.name(), id);
        audit.record("ENROLMENT_" + status, "EnrolmentRequest", id, Map.of("reference", d.referenceNo(), "note", note == null ? "-" : note));
        if (in.sms() && !"WITHDRAWN".equals(status)) {
            String child = d.firstName() + " " + d.surname();
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("student", child);
            v.put("programme", d.className());
            v.put("referenceNo", d.referenceNo());
            switch (status) {
                case "OFFERED" -> {
                    String when = assessment == null ? "" : "Come for the assessment on " + WHEN.format(assessment.atZoneSameInstant(TZ)) + ".";
                    v.put("date", (when + (note == null ? "" : " " + note)).trim());
                    messaging.event("ENROLMENT_OFFERED", d.parentPhone(), v);
                }
                case "WAITLISTED" -> messaging.event("ENROLMENT_WAITLISTED", d.parentPhone(), v);
                default -> {
                    v.put("reason", note);
                    messaging.event("ENROLMENT_DECLINED", d.parentPhone(), v);
                }
            }
        }
        return get(id);
    }

    /**
     * Enrols an offered child as a pupil of the class for the school year: a number in the school's format, the parent as next of kin
     * and guardian (family portal), the class's approved fee structure billed, and an SMS to the parent.
     */
    @Transactional
    public Detail enrol(Long id, Long intakeId) {
        requireSchool();
        lock(id);   // b460: two clicks on Enrol make one pupil, not two
        Detail d = get(id);
        if (!"OFFERED".equals(d.status())) throw new BusinessRuleException("NOT_OFFERED", "Offer " + d.referenceNo() + " a place before enrolling.");
        Long yearId = jdbc.queryForObject("select academic_year_id from enrolment_requests where id = ?", Long.class, id);
        if (yearId == null) yearId = settings().academicYearId();
        if (yearId == null) throw new BusinessRuleException("YEAR_REQUIRED", "Choose the school year on the enrolment settings first.");
        var year = years.findById(yearId).orElseThrow(() -> new NotFoundException("School year not found"));
        var intake = (intakeId != null ? intakes.findById(intakeId) : intakes.findAll().stream().findFirst())
                .orElseThrow(() -> new BusinessRuleException("INTAKE_REQUIRED", "Add the school's intake (Academic calendar) first."));
        var cls = programmes.findById(d.classId()).orElseThrow(() -> new NotFoundException("Class not found"));
        Student s = new Student();
        s.setRegistrationNo(registrationNumbers.next(cls.getId(), year.getId(), intake.getId()));
        s.setFirstName(d.firstName());
        s.setMiddleName(d.middleName());
        s.setSurname(d.surname());
        s.setSex(d.sex());
        s.setDateOfBirth(d.dateOfBirth());
        s.setNationality("Tanzanian");
        s.setPhone(d.parentPhone());   // a pupil's phone is the parent's
        s.setEmail(d.parentEmail());
        s.setRegion(d.region());
        s.setDistrict(d.district());
        s.setWard(d.ward());
        s.setStreet(d.street());
        s.setNextOfKinName(d.parentName());
        s.setNextOfKinPhone(d.parentPhone());
        s.setNextOfKinRelation(d.parentRelation());
        s.setNextOfKinEmail(d.parentEmail());
        s.setPrimarySchool(d.previousSchool());
        s.setPrimarySchoolCode(d.previousCentreNo());
        s.setProgramme(cls);
        s.setEntryAcademicYear(year);
        s.setIntake(intake);
        s.setCampusId(campuses.defaultCampusFor(cls.getId()));
        s.setStatus(Student.Status.ACTIVE);   // a school's pupil is in class from enrolment; no semester registration
        s.setAdmittedAt(OffsetDateTime.now());
        s.setAdmittedByName(CurrentUser.name());
        students.save(s);
        guardians.linkNextOfKin(s.getId());
        if (d.otherContactPhone() != null) {
            jdbc.update("""
                    insert into guardian_links (tenant_id, student_id, phone, name, relation, source, created_by_name)
                    values (cims_current_tenant(), ?, ?, ?, 'Other contact', 'NEXT_OF_KIN', ?) on conflict (tenant_id, student_id, phone) do nothing""",
                    s.getId(), d.otherContactPhone(), d.otherContactName() == null ? "Other contact" : d.otherContactName(), CurrentUser.name());
        }
        annualBilling.billStudent(s, year);
        jdbc.update("update enrolment_requests set status = 'ENROLLED', student_id = ?, updated_at = now() where id = ?", s.getId(), id);
        messaging.event("PUPIL_ENROLLED", d.parentPhone(), Map.of("student", d.firstName() + " " + d.surname(), "programme", d.className(),
                "registrationNo", s.getRegistrationNo()));
        audit.record("PUPIL_ENROLLED", "Student", s.getId(), Map.of("registrationNo", s.getRegistrationNo(), "request", d.referenceNo()));
        return get(id);
    }

    // ---------------------------------------------------------------- helpers

    private void lock(Long id) {
        if (jdbc.query("select id from enrolment_requests where id = ? for update", rs -> rs.next() ? rs.getLong(1) : null, id) == null) {
            throw new NotFoundException("Enrolment request not found");
        }
    }

    /** b460: the file is what it says it is: a PDF starts %PDF, a JPEG FF D8 FF, a PNG 89 50 4E 47 (the browser's word is not enough). */
    static boolean looksLike(byte[] b, String type) {
        if (b == null || b.length < 4) return false;
        return switch (type) {
            case "application/pdf" -> b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F';
            case "image/jpeg" -> (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
            case "image/png" -> (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
            default -> false;
        };
    }

    private String code() {
        return jdbc.queryForObject("select code from tenants where id = ?", String.class, TenantContext.requireTenantId());
    }

    private static String childName(String first, String middle, String surname) {
        return (first + " " + (middle == null ? "" : middle + " ") + surname).replaceAll("\\s+", " ").trim();
    }

    private static String phone(String raw, String what) {
        try {
            return PhoneNumbers.normalise(raw == null ? "" : raw);
        } catch (RuntimeException e) {
            throw new BusinessRuleException("PHONE_INVALID", "Give " + what + " as a Tanzanian mobile number, e.g. 0712 345 678.");
        }
    }

    private static String required(String v, int max, String what) {
        String c = clean(v, max);
        if (c == null) throw new BusinessRuleException("FIELD_REQUIRED", "Give " + what + ".");
        return c;
    }

    static String clean(String v, int max) {
        if (v == null) return null;
        String t = v.strip().replaceAll("\\s+", " ");
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String upper(String v) {
        return v == null ? null : v.toUpperCase(Locale.ROOT);
    }

    /** "aSHA" → "Asha"; names typed in capitals are kept readable. */
    static String name(String v) {
        if (v == null) return null;
        StringBuilder out = new StringBuilder();
        for (String part : v.split(" ")) {
            if (part.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }
}
