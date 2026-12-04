package tz.co.msingi.cims.registry.idcard;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.admission.letter.LetterCodes;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.DataScope;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantDomainRepository;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.registry.RegistryRepositories.StudentRepository;
import tz.co.msingi.cims.registry.Student;
import tz.co.msingi.cims.registry.idcard.IdCardDtos.BatchPreview;
import tz.co.msingi.cims.registry.idcard.IdCardDtos.CardView;
import tz.co.msingi.cims.registry.idcard.IdCardDtos.IdCardSummary;
import tz.co.msingi.cims.registry.idcard.IdCardDtos.IdCardVerification;
import tz.co.msingi.cims.registry.idcard.IdCardDtos.MyIdCard;
import tz.co.msingi.cims.registry.idcard.IdCardDtos.PhotoState;
import tz.co.msingi.cims.registry.idcard.IdCardRepositories.IdCardRepository;
import tz.co.msingi.cims.registry.idcard.IdCardRepositories.StudentPhotoRepository;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Student photos and ID cards (FR-REG-06). A card carries the photo, name, registration number, programme, validity and a QR
 * code that opens the public verification page, which shows whether the card is still valid and the student's status.
 */
@Service
@RequiredArgsConstructor
public class IdCardService {

    public static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;
    /** b187: a photo up to this size is taken and made smaller (phone photos); the stored photo stays within MAX_PHOTO_BYTES. */
    public static final int MAX_UPLOAD_BYTES = 12 * 1024 * 1024;
    /** b187: the stored photo's height at most, enough for a card printed at 300 dpi. */
    static final int STORED_HEIGHT = 900;
    public static final int MAX_BULK_FILES = 300;
    public static final int MIN_PHOTO_PX = 200;
    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    private static final int MAX_BATCH = 500;

    private final StudentRepository students;
    private final tz.co.msingi.cims.platform.branding.PrincipalService principal;
    private final StudentPhotoRepository photos;
    private final IdCardRepository cards;
    private final AcademicYearRepository years;
    private final TenantRepository tenants;
    private final TenantDomainRepository domains;
    private final NumberSequenceService sequences;
    private final DataScope scope;
    private final AuditService audit;

    @Value("${cims.documents.verification-url:https://{host}/verify/{code}}")
    private String verificationUrlTemplate;

    public record Download(String filename, byte[] content) {
    }

    // ------------------------------------------------------------------ photos

    @Transactional
    public IdCardSummary uploadPhoto(Long studentId, byte[] bytes) {
        Student s = student(studentId);
        store(s, bytes, "STAFF");
        return summary(studentId);
    }

    public record PhotoFile(String name, byte[] bytes) {
    }

    public record PhotoResult(String file, String registrationNo, String name, boolean saved, String message) {
    }

    public record BulkPhotoResult(int saved, int notSaved, List<PhotoResult> files) {
    }

    /**
     * b187: photos for many students at once. Each file is named with the student's registration number (slashes replaced, e.g.
     * NS4855_0034_2022.jpg or NS4855-0034-2022.jpg); a photo that is too large or wider than tall is made smaller and cropped
     * to an upright card photo. Each file is saved or refused on its own.
     */
    @Transactional
    public BulkPhotoResult uploadPhotos(List<PhotoFile> files) {
        if (files == null || files.isEmpty()) throw new BusinessRuleException("PHOTO_EMPTY", "Choose the photos to upload.");
        if (files.size() > MAX_BULK_FILES) throw new BusinessRuleException("TOO_MANY_FILES", "Upload at most " + MAX_BULK_FILES + " photos at a time.");
        List<PhotoResult> out = new ArrayList<>();
        int saved = 0;
        for (PhotoFile f : files) {
            String name = f.name() == null ? "" : f.name().replaceAll("^.*[/\\\\]", "");
            String key = registrationKey(name);
            List<Student> found = key.isEmpty() ? List.of() : students.findByRegistrationKey(key);
            if (found.size() != 1) {
                out.add(new PhotoResult(name, null, null, false, found.isEmpty()
                        ? "No student has this registration number; name the file with it, e.g. NS4855_0034_2022.jpg"
                        : "More than one student matches this name"));
                continue;
            }
            Student s = found.get(0);
            try {
                scope.requireStudent(s.getProgramme().getId(), s.getCampusId());
                store(s, f.bytes(), "STAFF");
                saved++;
                out.add(new PhotoResult(name, s.getRegistrationNo(), s.fullName(), true, null));
            } catch (BusinessRuleException | org.springframework.security.access.AccessDeniedException e) {
                out.add(new PhotoResult(name, s.getRegistrationNo(), s.fullName(), false, e.getMessage()));
            }
        }
        audit.record("STUDENT_PHOTOS_UPLOADED", "Student", null, Map.of("files", files.size(), "saved", saved));
        return new BulkPhotoResult(saved, files.size() - saved, out);
    }

    /** The registration number in a file name: its letters and digits, upper case, without the extension. */
    static String registrationKey(String fileName) {
        String stem = fileName.replaceFirst("\\.[A-Za-z]{3,4}$", "");
        stem = stem.replaceFirst("\\s*\\(\\d+\\)$", "");   // "NS4855_0034_2022 (1).jpg", a copy made by Windows
        return stem.replaceAll("[^A-Za-z0-9]", "").toUpperCase(java.util.Locale.ROOT);
    }

    private void store(Student s, byte[] bytes, String by) {
        Long studentId = s.getId();
        StudentPhoto p = photos.findByStudentId(studentId).orElseGet(StudentPhoto::new);
        if (p.isVerified()) {
            throw new BusinessRuleException("PHOTO_LOCKED", "This photo was verified by Registry and is locked; it cannot be changed.");
        }
        bytes = prepare(bytes);
        String type = sniff(bytes);
        boolean replaced = p.getId() != null;
        // b188: a new photo waits for Registry to compare it with the student in person
        p.setStatus("PENDING");
        p.setUploadedBy(by);
        p.setVerifiedByName(null);
        p.setVerifiedAt(null);
        p.setReviewNote(null);
        p.setStudentId(studentId);
        p.setContentType(type);
        p.setData(bytes);
        p.setSizeBytes(bytes.length);
        p.setUploadedByName(CurrentUser.name());
        photos.saveAndFlush(p);
        audit.record(replaced ? "STUDENT_PHOTO_REPLACED" : "STUDENT_PHOTO_UPLOADED", "Student", s.getId(),
                Map.of("registrationNo", String.valueOf(s.getRegistrationNo()), "bytes", bytes.length));
    }

    /**
     * Checks the photo and makes it fit for a card (b187): a large photo is made smaller, one wider than tall is cropped to an
     * upright 3:4 photo from its centre. A small or unreadable photo is refused.
     */
    static byte[] prepare(byte[] bytes) {
        if (bytes == null || bytes.length == 0) throw new BusinessRuleException("PHOTO_EMPTY", "Choose a photo to upload.");
        if (bytes.length > MAX_UPLOAD_BYTES) {
            throw new BusinessRuleException("PHOTO_TOO_LARGE", "The photo is larger than 12 MB. Save it smaller and try again.");
        }
        if (sniff(bytes) == null) throw new BusinessRuleException("PHOTO_TYPE", "Upload a JPEG or PNG photo.");
        BufferedImage img;
        try {
            img = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        if (img == null) throw new BusinessRuleException("PHOTO_UNREADABLE", "The photo could not be read. Try saving it again as JPEG.");
        if (img.getWidth() < MIN_PHOTO_PX || img.getHeight() < MIN_PHOTO_PX) {
            throw new BusinessRuleException("PHOTO_TOO_SMALL", "The photo is " + img.getWidth() + "×" + img.getHeight()
                    + " pixels; use one at least " + MIN_PHOTO_PX + " pixels each way so the card prints clearly.");
        }
        boolean landscape = img.getWidth() > img.getHeight() * 1.1;
        if (!landscape && bytes.length <= MAX_PHOTO_BYTES && img.getHeight() <= STORED_HEIGHT * 2) return bytes;
        if (landscape) {
            int w = Math.max(1, img.getHeight() * 3 / 4);
            img = img.getSubimage((img.getWidth() - w) / 2, 0, w, img.getHeight());
        }
        double scale = Math.min(1.0, (double) STORED_HEIGHT / img.getHeight());
        int w = Math.max(1, (int) Math.round(img.getWidth() * scale)), h = Math.max(1, (int) Math.round(img.getHeight() * scale));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            javax.imageio.ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.88f);
            try (javax.imageio.stream.ImageOutputStream ios = ImageIO.createImageOutputStream(bo)) {
                writer.setOutput(ios);
                writer.write(null, new javax.imageio.IIOImage(out, null, null), param);
            } finally {
                writer.dispose();
            }
            return bo.toByteArray();
        } catch (IOException e) {
            throw new BusinessRuleException("PHOTO_UNREADABLE", "The photo could not be prepared. Try saving it again as JPEG.");
        }
    }

    @Transactional(readOnly = true)
    public StudentPhoto photo(Long studentId) {
        student(studentId);
        return photos.findByStudentId(studentId).orElseThrow(() -> new NotFoundException("No photo has been uploaded for this student"));
    }

    // ------------------------------------------------------------------ cards

    @Transactional(readOnly = true)
    public IdCardSummary summary(Long studentId) {
        Student s = student(studentId);
        Optional<StudentPhoto> photo = photos.findByStudentId(studentId);
        List<CardView> history = cards.findByStudentIdOrderByIssuedAtDesc(studentId).stream().map(IdCardService::view).toList();
        CardView current = history.stream().filter(c -> c.status().equals("VALID")).findFirst().orElse(null);
        String blocker = s.getStatus() != Student.Status.ACTIVE
                ? "Cards are issued to active students; this student is " + s.getStatus().name().toLowerCase()
                : photo.isEmpty() ? "Upload the student's photo first"
                : !photo.get().isVerified() ? "Verify the photo against the student in person first" : null;
        return new IdCardSummary(photo.isPresent(), photo.map(p -> String.valueOf(p.getVersion())).orElse(null), blocker == null, blocker,
                current, history, photo.map(IdCardService::state).orElse(null));
    }

    static PhotoState state(StudentPhoto p) {
        return new PhotoState(p.getStatus(), p.getUploadedBy(), p.getUploadedByName(), p.getUpdatedAt(), p.getVerifiedByName(), p.getVerifiedAt(),
                p.getReviewNote());
    }

    // ------------------------------------------------------------------ photo verification (b188)

    /** Registry has seen the student in person and the photo is of them: the photo is locked. */
    @Transactional
    public IdCardSummary verifyPhoto(Long studentId) {
        Student s = student(studentId);
        StudentPhoto p = photos.findByStudentId(studentId).orElseThrow(() -> new BusinessRuleException("NO_PHOTO", "There is no photo to verify."));
        if (p.isVerified()) throw new BusinessRuleException("ALREADY_VERIFIED", "The photo is already verified.");
        p.setStatus("VERIFIED");
        p.setVerifiedByName(CurrentUser.name());
        p.setVerifiedAt(OffsetDateTime.now());
        p.setReviewNote(null);
        photos.saveAndFlush(p);
        audit.record("STUDENT_PHOTO_VERIFIED", "Student", s.getId(), Map.of("registrationNo", s.getRegistrationNo(), "uploadedBy", p.getUploadedBy()));
        return summary(studentId);
    }

    /** The photo is not of the student or does not meet the rules: returned with the reason, for a new one. */
    @Transactional
    public IdCardSummary rejectPhoto(Long studentId, String note) {
        Student s = student(studentId);
        if (note == null || note.isBlank()) throw new BusinessRuleException("REASON_REQUIRED", "Say why the photo is not accepted, so the student can take a new one.");
        StudentPhoto p = photos.findByStudentId(studentId).orElseThrow(() -> new BusinessRuleException("NO_PHOTO", "There is no photo to check."));
        if (p.isVerified()) throw new BusinessRuleException("PHOTO_LOCKED", "This photo was verified and is locked.");
        p.setStatus("REJECTED");
        p.setReviewNote(note.trim());
        photos.saveAndFlush(p);
        audit.record("STUDENT_PHOTO_REJECTED", "Student", s.getId(), Map.of("registrationNo", s.getRegistrationNo(), "reason", note.trim()));
        return summary(studentId);
    }

    /** Unlocks a verified photo (e.g. verified for the wrong student), with the reason kept in the audit trail. */
    @Transactional
    public IdCardSummary unlockPhoto(Long studentId, String note) {
        Student s = student(studentId);
        if (note == null || note.trim().length() < 5) throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for unlocking the verified photo.");
        StudentPhoto p = photos.findByStudentId(studentId).orElseThrow(() -> new BusinessRuleException("NO_PHOTO", "There is no photo."));
        if (!p.isVerified()) throw new BusinessRuleException("NOT_VERIFIED", "The photo is not verified, so it is not locked.");
        p.setStatus("PENDING");
        p.setReviewNote("Unlocked: " + note.trim());
        p.setVerifiedByName(null);
        p.setVerifiedAt(null);
        photos.saveAndFlush(p);
        audit.record("STUDENT_PHOTO_UNLOCKED", "Student", s.getId(), Map.of("registrationNo", s.getRegistrationNo(), "reason", note.trim()));
        return summary(studentId);
    }

    // ------------------------------------------------------------------ the student's own (student portal, b188)

    @Transactional(readOnly = true)
    public MyIdCard mine() {
        Student s = me();
        Optional<StudentPhoto> photo = photos.findByStudentId(s.getId());
        CardView card = cards.findByStudentIdAndStatus(s.getId(), IdCard.Status.VALID).map(IdCardService::view).orElse(null);
        String printBlocker = card == null ? "Registry has not issued your ID card yet."
                : s.getStatus() != Student.Status.ACTIVE ? "Your ID card can be printed while you are a registered student."
                : card.validUntil().isBefore(LocalDate.now(ZONE)) ? "Your ID card expired on " + card.validUntil() + "; ask Registry for a new one."
                : null;
        boolean ended = Set.of(Student.Status.DISCONTINUED, Student.Status.WITHDRAWN, Student.Status.DECEASED, Student.Status.GRADUATED, Student.Status.COMPLETED).contains(s.getStatus());
        return new MyIdCard(photo.map(IdCardService::state).orElse(null), !ended && photo.map(p -> !p.isVerified()).orElse(true), card,
                printBlocker == null, printBlocker);
    }

    @Transactional
    public MyIdCard uploadMine(byte[] bytes) {
        Student s = me();
        if (!mine().canUpload()) {
            throw new BusinessRuleException("PHOTO_LOCKED", "Your photo was verified by Registry and is locked; it cannot be changed.");
        }
        store(s, bytes, "STUDENT");
        return mine();
    }

    @Transactional(readOnly = true)
    public StudentPhoto myPhoto() {
        return photos.findByStudentId(me().getId()).orElseThrow(() -> new NotFoundException("You have not uploaded a photo yet"));
    }

    /** The student prints their own card while it is valid. */
    @Transactional
    public Download myPdf() {
        Student s = me();
        MyIdCard m = mine();
        if (!m.canPrint()) throw new BusinessRuleException("CANNOT_PRINT", m.printBlocker());
        IdCard c = cards.findByStudentIdAndStatus(s.getId(), IdCard.Status.VALID).orElseThrow();
        audit.record("ID_CARD_PRINTED_BY_STUDENT", "Student", s.getId(), details(c, null));
        return new Download("id-card-" + safe(c.getCardNo()) + ".pdf", IdCardRenderer.pdf(List.of(printable(c)), tenant(), principal.marks()));
    }

    private Student me() {
        return students.findByUserId(CurrentUser.requireId()).orElseThrow(() -> new NotFoundException("No student record is linked to this account"));
    }

    /** Issues a card, or a replacement (with a reason) when the student already has a valid one. */
    @Transactional
    public IdCardSummary issue(Long studentId, String reason) {
        Student s = student(studentId);
        Optional<IdCard> existing = cards.findByStudentIdAndStatus(studentId, IdCard.Status.VALID);
        if (existing.isPresent() && (reason == null || reason.isBlank())) {
            throw new BusinessRuleException("REASON_REQUIRED", "The student already has a valid card; give the reason for the replacement (lost, damaged…)");
        }
        IdCard card = issueFor(s, existing.orElse(null), reason);
        audit.record(existing.isPresent() ? "ID_CARD_REISSUED" : "ID_CARD_ISSUED", "Student", s.getId(),
                details(card, existing.isPresent() ? reason.trim() : null));
        return summary(studentId);
    }

    @Transactional
    public IdCardSummary revoke(Long studentId, Long cardId, String reason) {
        Student s = student(studentId);
        IdCard c = cards.findById(cardId).filter(x -> x.getStudent().getId().equals(studentId))
                .orElseThrow(() -> new NotFoundException("ID card", cardId));
        if (c.getStatus() != IdCard.Status.VALID) throw new BusinessRuleException("NOT_VALID", "This card is already " + c.getStatus().name().toLowerCase());
        end(c, IdCard.Status.REVOKED, reason.trim());
        audit.record("ID_CARD_REVOKED", "Student", s.getId(), details(c, reason.trim()));
        return summary(studentId);
    }

    /** Revokes the student's valid card when their studies end (called when a status change is applied). */
    @Transactional
    public void revokeAll(Student s, String reason) {
        cards.findByStudentIdAndStatus(s.getId(), IdCard.Status.VALID).ifPresent(c -> {
            end(c, IdCard.Status.REVOKED, reason);
            audit.record("ID_CARD_REVOKED", "Student", s.getId(), details(c, reason));
        });
    }

    /** The student's valid card as a printable CR80 PDF (front and back). */
    @Transactional
    public Download pdf(Long studentId) {
        Student s = student(studentId);
        IdCard c = cards.findByStudentIdAndStatus(studentId, IdCard.Status.VALID)
                .orElseThrow(() -> new BusinessRuleException("NO_VALID_CARD", "This student has no valid ID card to print"));
        audit.record("ID_CARD_PRINTED", "Student", s.getId(), details(c, null));
        return new Download("id-card-" + safe(c.getCardNo()) + ".pdf", IdCardRenderer.pdf(List.of(printable(c)), tenant(), principal.marks()));
    }

    @Transactional(readOnly = true)
    public BatchPreview batchPreview(Long programmeId, Short yearOfStudy) {
        Batch b = batch(programmeId, yearOfStudy);
        return new BatchPreview(b.ready.size(), b.noPhoto.size(), b.carded,
                b.noPhoto.stream().limit(MAX_BATCH).map(x -> x.getRegistrationNo() + " " + x.fullName()).toList(), b.unverified.size(),
                b.unverified.stream().limit(MAX_BATCH).map(x -> x.getRegistrationNo() + " " + x.fullName()).toList());
    }

    /** Issues cards to every active student of the programme (and year) who has a photo and no valid card, and prints them together. */
    @Transactional
    public Download issueBatch(Long programmeId, Short yearOfStudy) {
        scope.requireProgramme(programmeId);
        Batch b = batch(programmeId, yearOfStudy);
        if (b.ready.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_ISSUE", b.noPhoto.isEmpty()
                    && b.unverified.isEmpty() ? "Every active student in this group already has a valid card"
                    : "No student in this group is ready: " + b.noPhoto.size() + " still need a photo, " + b.unverified.size()
                    + " a photo verified in person");
        }
        if (b.ready.size() > MAX_BATCH) {
            throw new BusinessRuleException("BATCH_TOO_LARGE", "Issue at most " + MAX_BATCH + " cards at a time; choose a year of study");
        }
        List<IdCardRenderer.Card> printable = new ArrayList<>();
        for (Student s : b.ready) printable.add(printable(issueFor(s, null, null)));
        audit.record("ID_CARDS_ISSUED", "Programme", programmeId, Map.of("count", printable.size(),
                "yearOfStudy", yearOfStudy == null ? "all" : yearOfStudy.toString()));
        String code = b.ready.get(0).getProgramme().getCode();
        return new Download("id-cards-" + safe(code) + (yearOfStudy == null ? "" : "-year-" + yearOfStudy) + ".pdf",
                IdCardRenderer.pdf(printable, tenant(), principal.marks()));
    }

    @Transactional(readOnly = true)
    public Optional<IdCardVerification> verify(String code) {
        return LetterCodes.normalise(code).flatMap(cards::findByVerificationCode).map(c -> {
            Student s = c.getStudent();
            Tenant t = tenants.findById(c.getTenantId()).orElseThrow();
            String status = c.getStatus() == IdCard.Status.REPLACED ? "SUPERSEDED"
                    : c.getStatus() == IdCard.Status.VALID && c.getValidUntil().isBefore(LocalDate.now(ZONE)) ? "EXPIRED"
                    : c.getStatus().name();
            return new IdCardVerification("STUDENT_ID_CARD", status, t.getName(), t.getNactvetRegNo(), c.getCardNo(), c.getIssuedAt(),
                    s.fullName(), s.getRegistrationNo(), s.getProgramme().getName(), c.getValidUntil(), s.getStatus().name());
        });
    }

    // ------------------------------------------------------------------ helpers

    private record Batch(List<Student> ready, List<Student> noPhoto, int carded, List<Student> unverified) {
    }

    private Batch batch(Long programmeId, Short yearOfStudy) {
        scope.requireProgramme(programmeId);
        List<Student> active = students.findByProgrammeIdAndStatusInOrderBySurnameAscFirstNameAsc(programmeId, List.of(Student.Status.ACTIVE))
                .stream().filter(s -> yearOfStudy == null || s.getYearOfStudy() == yearOfStudy).toList();
        List<Long> ids = active.stream().map(Student::getId).toList();
        Set<Long> carded = ids.isEmpty() ? Set.of() : cards.studentsWithValidCard(ids);
        Set<Long> withPhoto = ids.isEmpty() ? Set.of() : photos.studentsWithPhoto(ids);
        Set<Long> verified = ids.isEmpty() ? Set.of() : photos.studentsWithVerifiedPhoto(ids);
        List<Student> ready = new ArrayList<>(), noPhoto = new ArrayList<>(), unverified = new ArrayList<>();
        for (Student s : active) {
            if (carded.contains(s.getId())) continue;
            (verified.contains(s.getId()) ? ready : withPhoto.contains(s.getId()) ? unverified : noPhoto).add(s);
        }
        return new Batch(ready, noPhoto, carded.size(), unverified);
    }

    private IdCard issueFor(Student s, IdCard replacing, String reason) {
        if (s.getStatus() != Student.Status.ACTIVE) {
            throw new BusinessRuleException("NOT_ACTIVE", "Cards are issued to active students; " + s.getRegistrationNo() + " is "
                    + s.getStatus().name().toLowerCase());
        }
        Optional<StudentPhoto> photo = photos.findByStudentId(s.getId());
        if (photo.isEmpty()) {
            throw new BusinessRuleException("PHOTO_REQUIRED", "Upload the student's photo before issuing a card");
        }
        if (!photo.get().isVerified()) {
            throw new BusinessRuleException("PHOTO_NOT_VERIFIED", "Verify " + s.getRegistrationNo() + "'s photo against the student in person before issuing a card");
        }
        if (replacing != null) {
            end(replacing, IdCard.Status.REPLACED, "Replaced: " + reason.trim());
            cards.flush();
        }
        int year = LocalDate.now(ZONE).getYear();
        IdCard c = new IdCard();
        c.setStudent(s);
        c.setCardNo(NumberSequenceService.format("ID" + year + "-", sequences.next("ID_CARD_" + year), 5));
        c.setVerificationCode(LetterCodes.newCode());
        c.setValidUntil(validUntil(s));
        c.setIssuedByName(CurrentUser.name());
        c.setIssuedAt(OffsetDateTime.now());
        return cards.saveAndFlush(c);
    }

    /**
     * The end of the student's expected final academic year: entry year end plus the programme's remaining years. If that has
     * passed (a student taking longer), the end of the current academic year, or a year from today when none is set.
     */
    LocalDate validUntil(Student s) {
        LocalDate today = LocalDate.now(ZONE);
        AcademicYear entry = s.getEntryAcademicYear();
        int years = Math.max(1, (s.getProgramme().getDurationSemesters() + 1) / 2);
        LocalDate expected = entry == null || entry.getEndDate() == null ? null : entry.getEndDate().plusYears(years - 1L);
        if (expected != null && expected.isAfter(today)) return expected;
        return years().stream().filter(AcademicYear::isCurrent).map(AcademicYear::getEndDate)
                .filter(d -> d != null && d.isAfter(today)).findFirst().orElse(today.plusYears(1));
    }

    private List<AcademicYear> years() {
        return years.findAllByOrderByStartDateDesc();
    }

    private IdCardRenderer.Card printable(IdCard c) {
        Student s = c.getStudent();
        StudentPhoto p = photos.findByStudentId(s.getId()).orElse(null);
        return new IdCardRenderer.Card(s.fullName(), s.getRegistrationNo(), s.getProgramme().getName(), s.getProgramme().getCode(),
                c.getCardNo(), c.getValidUntil(), c.getVerificationCode(), verificationUrl(c.getVerificationCode()),
                p == null ? null : p.getData(), p == null ? null : p.getContentType(), s.getPhone());
    }

    private void end(IdCard c, IdCard.Status status, String reason) {
        c.setStatus(status);
        c.setEndedReason(reason.length() > 300 ? reason.substring(0, 300) : reason);
        c.setEndedAt(OffsetDateTime.now());
    }

    private static Map<String, Object> details(IdCard c, String reason) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("cardNo", c.getCardNo());
        m.put("registrationNo", String.valueOf(c.getStudent().getRegistrationNo()));
        m.put("validUntil", c.getValidUntil().toString());
        if (reason != null) m.put("reason", reason);
        return m;
    }

    static CardView view(IdCard c) {
        return new CardView(c.getId(), c.getCardNo(), c.getVerificationCode(), c.getValidUntil(), c.getStatus().name(), c.getIssuedByName(),
                c.getIssuedAt(), c.getEndedReason(), c.getEndedAt());
    }

    private Student student(Long id) {
        Student s = students.findById(id).orElseThrow(() -> new NotFoundException("Student", id));
        scope.requireStudent(s.getProgramme().getId(), s.getCampusId());
        return s;
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private String verificationUrl(String code) {
        Tenant t = tenant();
        String host = domains.findFirstByTenantIdOrderByIdAsc(t.getId()).map(d -> d.getHost()).orElse("localhost");
        return verificationUrlTemplate.replace("{host}", host).replace("{code}", code);
    }

    private static String safe(String s) {
        return s == null ? "card" : s.replaceAll("[^A-Za-z0-9]+", "-");
    }

    static String sniff(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (b.length >= 8 && Arrays.equals(Arrays.copyOf(b, 8), new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) return "image/png";
        return null;
    }
}
