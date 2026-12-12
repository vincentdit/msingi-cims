package tz.co.msingi.cims.academic.curriculum;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.AlmanacEntry;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.AlmanacView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.AlmanacYear;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.CalendarView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.EventRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.EventView;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.SemesterRequest;
import tz.co.msingi.cims.academic.curriculum.CurriculumDtos.SemesterView;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.CalendarEventRepository;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.SemesterRepository;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.AcademicYearRepository;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Semesters with their registration periods, and the key dates of the academic calendar (FR-ACA-04). */
@Service
@RequiredArgsConstructor
public class AcademicCalendarService {

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final SemesterRepository semesters;
    private final CalendarEventRepository events;
    private final AcademicYearRepository years;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public CalendarView calendar(Long academicYearId) {
        AcademicYear y = year(academicYearId);
        LocalDate today = LocalDate.now(ZONE);
        return new CalendarView(y.getId(), y.getCode(),
                semesters.findByAcademicYearIdOrderBySemesterNoAsc(y.getId()).stream().map(s -> SemesterView.of(s, today)).toList(),
                events.findByAcademicYearIdOrderByStartDateAscIdAsc(y.getId()).stream().map(EventView::of).toList());
    }

    @Transactional(readOnly = true)
    public List<SemesterView> allSemesters() {
        LocalDate today = LocalDate.now(ZONE);
        return semesters.findAllByOrderByStartDateDesc().stream().map(s -> SemesterView.of(s, today)).toList();
    }

    @Transactional
    public SemesterView createSemester(SemesterRequest req) {
        AcademicYear y = year(req.academicYearId());
        if (semesters.existsByAcademicYearIdAndSemesterNo(y.getId(), req.semesterNo())) {
            throw new BusinessRuleException("DUPLICATE_SEMESTER", "Semester " + req.semesterNo() + " of " + y.getCode() + " already exists");
        }
        Semester s = new Semester();
        s.setAcademicYear(y);
        apply(s, req, y);
        semesters.save(s);
        audit.record("SEMESTER_CREATED", "Semester", s.getId(), Map.of("year", y.getCode(), "semester", s.getSemesterNo()));
        return SemesterView.of(s, LocalDate.now(ZONE));
    }

    @Transactional
    public SemesterView updateSemester(Long id, SemesterRequest req) {
        Semester s = semesters.findById(id).orElseThrow(() -> new NotFoundException("Semester", id));
        if (!Objects.equals(s.getAcademicYear().getId(), req.academicYearId()) || s.getSemesterNo() != req.semesterNo()) {
            throw new BusinessRuleException("CANNOT_MOVE_SEMESTER", "A semester's year and number cannot change; create a new semester instead");
        }
        apply(s, req, s.getAcademicYear());
        audit.record("SEMESTER_UPDATED", "Semester", s.getId(), Map.of("registrationCloses", s.getRegistrationCloses().toString()));
        return SemesterView.of(s, LocalDate.now(ZONE));
    }

    private static void apply(Semester s, SemesterRequest req, AcademicYear y) {
        if (!req.endDate().isAfter(req.startDate())) throw new BusinessRuleException("INVALID_DATES", "The semester must end after it starts");
        if (req.startDate().isBefore(y.getStartDate()) || req.endDate().isAfter(y.getEndDate())) {
            throw new BusinessRuleException("INVALID_DATES", "The semester must fall within " + y.getCode() + " (" + y.getStartDate() + " to " + y.getEndDate() + ")");
        }
        if (req.registrationCloses().isBefore(req.registrationOpens())) {
            throw new BusinessRuleException("INVALID_DATES", "Registration must close after it opens");
        }
        if (req.marksEntryOpens() != null && req.marksEntryCloses() != null && req.marksEntryCloses().isBefore(req.marksEntryOpens())) {
            throw new BusinessRuleException("INVALID_DATES", "Marks entry must close after it opens");
        }
        if (req.lateRegistrationCloses() != null && req.lateRegistrationCloses().isBefore(req.registrationCloses())) {
            throw new BusinessRuleException("INVALID_DATES", "Late registration must end after normal registration closes");
        }
        java.math.BigDecimal lateFee = req.lateRegistrationFee() == null ? java.math.BigDecimal.ZERO : req.lateRegistrationFee();
        if (lateFee.signum() > 0 && req.lateRegistrationCloses() == null) {
            throw new BusinessRuleException("LATE_FEE_WITHOUT_LATE_PERIOD", "Set the date late registration ends before giving a late registration fee");
        }
        s.setLateRegistrationFee(lateFee.setScale(2, java.math.RoundingMode.HALF_UP));
        s.setSemesterNo(req.semesterNo());
        s.setName(req.name().trim());
        s.setStartDate(req.startDate());
        s.setEndDate(req.endDate());
        s.setRegistrationOpens(req.registrationOpens());
        s.setRegistrationCloses(req.registrationCloses());
        s.setLateRegistrationCloses(req.lateRegistrationCloses());
        s.setMarksEntryOpens(req.marksEntryOpens());
        s.setMarksEntryCloses(req.marksEntryCloses());
    }

    @Transactional
    public EventView createEvent(EventRequest req) {
        CalendarEvent e = new CalendarEvent();
        applyEvent(e, req);
        events.save(e);
        audit.record("CALENDAR_EVENT_CREATED", "CalendarEvent", e.getId(), Map.of("title", e.getTitle(), "start", e.getStartDate().toString()));
        return EventView.of(e);
    }

    @Transactional
    public EventView updateEvent(Long id, EventRequest req) {
        CalendarEvent e = events.findById(id).orElseThrow(() -> new NotFoundException("Calendar event", id));
        applyEvent(e, req);
        audit.record("CALENDAR_EVENT_UPDATED", "CalendarEvent", e.getId(), Map.of("title", e.getTitle()));
        return EventView.of(e);
    }

    @Transactional
    public void deleteEvent(Long id) {
        CalendarEvent e = events.findById(id).orElseThrow(() -> new NotFoundException("Calendar event", id));
        events.delete(e);
        audit.record("CALENDAR_EVENT_DELETED", "CalendarEvent", id, Map.of("title", e.getTitle()));
    }

    // ------------------------------------------------------------------ b297: key dates from a file

    public record ImportResult(int added, int skipped, int alreadyThere, List<String> problems) {
    }

    /** The Excel template for the year's key dates, with the year's semesters in the Semester list. */
    @Transactional(readOnly = true)
    public byte[] eventTemplate(Long academicYearId) {
        AcademicYear y = year(academicYearId);
        return CalendarTemplate.build(y.getCode(), semesters.findByAcademicYearIdOrderBySemesterNoAsc(y.getId()).stream().map(Semester::getName).toList());
    }

    /**
     * Adds the key dates of a CSV or Excel file (the template's columns) to the year. Each row is checked as if added by hand; a row with
     * a problem is listed and left out; a row already in the calendar (same What, start and end) is not added again.
     */
    @Transactional
    public ImportResult importEvents(Long academicYearId, byte[] data) {
        AcademicYear y = year(academicYearId);
        List<java.util.Map<String, String>> rows = tz.co.msingi.cims.common.TabularFile.read(data);
        java.util.Map<String, Semester> sems = new java.util.HashMap<>();
        for (Semester s : semesters.findByAcademicYearIdOrderBySemesterNoAsc(y.getId())) sems.put(s.getName().trim().toLowerCase(java.util.Locale.ROOT), s);
        java.util.Set<String> existing = new java.util.HashSet<>();
        for (CalendarEvent e : events.findByAcademicYearIdOrderByStartDateAscIdAsc(y.getId())) existing.add(key(e.getTitle(), e.getStartDate(), e.getEndDate()));
        int added = 0, skipped = 0, there = 0;
        List<String> problems = new java.util.ArrayList<>();
        for (java.util.Map<String, String> row : rows) {
            String line = "Row " + row.get("_row") + ": ";
            try {
                java.time.LocalDate start = date(row.get("startdate"), "the start date");
                java.time.LocalDate end = row.get("enddate") == null ? start : date(row.get("enddate"), "the end date");
                String what = row.get("what");
                if (what == null) throw new BusinessRuleException("FIELD_REQUIRED", "Write what happens (What).");
                if (what.length() > 150) throw new BusinessRuleException("FIELD_TOO_LONG", "What is longer than 150 characters.");
                CalendarEvent.Kind kind = CalendarTemplate.kind(row.get("kind"));
                if (kind == null) throw new BusinessRuleException("FIELD_INVALID", "Choose the Kind from the list (" + (row.get("kind") == null ? "empty" : row.get("kind")) + ").");
                CalendarEvent.Audience audience = CalendarTemplate.audience(row.get("for"));
                if (audience == null) throw new BusinessRuleException("FIELD_INVALID", "For is Everyone, Staff or Students (" + row.get("for") + ").");
                Long semesterId = null;
                if (row.get("semester") != null) {
                    Semester s = sems.get(row.get("semester").trim().toLowerCase(java.util.Locale.ROOT));
                    if (s == null) throw new BusinessRuleException("FIELD_INVALID", "No semester " + row.get("semester") + " in " + y.getCode() + ".");
                    semesterId = s.getId();
                }
                if (existing.contains(key(what, start, end))) {
                    there++;
                    continue;
                }
                String notes = row.get("notes");
                if (notes != null && notes.length() > 500) notes = notes.substring(0, 500);
                String who = row.get("who");
                if (who != null && who.length() > 150) who = who.substring(0, 150);
                String venue = row.get("venue");
                if (venue != null && venue.length() > 150) venue = venue.substring(0, 150);
                CalendarEvent e = new CalendarEvent();
                applyEvent(e, new EventRequest(y.getId(), semesterId, kind, what, start, end, audience, venue, who, notes));
                events.save(e);
                existing.add(key(what, start, end));
                added++;
            } catch (BusinessRuleException ex) {
                skipped++;
                problems.add(line + ex.getMessage());
            }
        }
        audit.record("CALENDAR_EVENTS_IMPORTED", "AcademicYear", y.getId(), java.util.Map.of("added", added, "skipped", skipped, "alreadyThere", there));
        return new ImportResult(added, skipped, there, problems.size() > 200 ? problems.subList(0, 200) : problems);
    }

    private static String key(String title, java.time.LocalDate start, java.time.LocalDate end) {
        return title.trim().toLowerCase(java.util.Locale.ROOT) + "|" + start + "|" + end;
    }

    private static java.time.LocalDate date(String s, String what) {
        if (s == null || s.isBlank()) throw new BusinessRuleException("FIELD_REQUIRED", "Give " + what + ".");
        String t = s.trim();
        try {
            if (t.matches("\\d{1,2}/\\d{1,2}/\\d{4}")) {
                String[] p = t.split("/");
                return java.time.LocalDate.of(Integer.parseInt(p[2]), Integer.parseInt(p[1]), Integer.parseInt(p[0]));
            }
            return java.time.LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
        } catch (RuntimeException e) {
            throw new BusinessRuleException("DATE_INVALID", "Write " + what + " as yyyy-mm-dd (" + s + ").");
        }
    }

    private void applyEvent(CalendarEvent e, EventRequest req) {
        AcademicYear y = year(req.academicYearId());
        if (req.endDate().isBefore(req.startDate())) throw new BusinessRuleException("INVALID_DATES", "The event must end on or after its start");
        if (req.startDate().isBefore(y.getStartDate()) || req.endDate().isAfter(y.getEndDate())) {
            throw new BusinessRuleException("INVALID_DATES", "The dates must fall within " + y.getCode() + " (" + y.getStartDate() + " to " + y.getEndDate() + ")");
        }
        Semester s = req.semesterId() == null ? null : semesters.findById(req.semesterId()).orElseThrow(() -> new NotFoundException("Semester", req.semesterId()));
        if (s != null && !s.getAcademicYear().getId().equals(y.getId())) {
            throw new BusinessRuleException("SEMESTER_OF_OTHER_YEAR", "The semester belongs to another academic year");
        }
        e.setAcademicYear(y);
        e.setSemester(s);
        e.setKind(req.kind());
        e.setTitle(req.title().trim());
        e.setStartDate(req.startDate());
        e.setEndDate(req.endDate());
        e.setAudience(req.audience() == null ? CalendarEvent.Audience.ALL : req.audience());
        e.setVenue(blankToNull(req.venue()));
        e.setResponsible(blankToNull(req.responsible()));
        e.setDescription(blankToNull(req.description()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    // ------------------------------------------------------------------ almanac

    public enum Reader { STAFF, STUDENT, PUBLIC }

    /**
     * The almanac of a year for a reader: staff see everything (published or not); students see a published year's entries for
     * everyone and for students; the public site sees a published year's entries for everyone. The semesters' own dates (teaching,
     * registration, late registration, marks entry) are part of it.
     */
    @Transactional(readOnly = true)
    public AlmanacView almanac(Long academicYearId, Reader reader) {
        AcademicYear y = year(academicYearId);
        boolean published = y.getAlmanacPublishedAt() != null;
        if (reader != Reader.STAFF && !published) throw new NotFoundException("Almanac", academicYearId);
        java.util.List<AlmanacEntry> out = new java.util.ArrayList<>();
        for (CalendarEvent e : events.findByAcademicYearIdOrderByStartDateAscIdAsc(y.getId())) {
            if (!visible(e.getAudience(), reader)) continue;
            out.add(new AlmanacEntry(e.getId(), e.getKind().name(), e.getTitle(), e.getStartDate(), e.getEndDate(), e.getAudience().name(),
                    e.getVenue(), e.getResponsible(), e.getDescription(), e.getSemester() == null ? null : e.getSemester().getName(), false));
        }
        for (Semester s : semesters.findByAcademicYearIdOrderBySemesterNoAsc(y.getId())) {
            String n = s.getName();
            out.add(derived("TEACHING", n + ": teaching begins", s.getStartDate(), s.getStartDate(), n));
            out.add(derived("TEACHING", n + ": semester ends", s.getEndDate(), s.getEndDate(), n));
            out.add(derived("REGISTRATION", n + ": registration", s.getRegistrationOpens(), s.getRegistrationCloses(), n));
            if (s.getLateRegistrationCloses() != null && s.getLateRegistrationCloses().isAfter(s.getRegistrationCloses())) {
                out.add(derived("REGISTRATION", n + ": late registration", s.getRegistrationCloses().plusDays(1), s.getLateRegistrationCloses(), n));
            }
            if (reader == Reader.STAFF && s.getMarksEntryOpens() != null) {
                LocalDate to = s.getMarksEntryCloses() != null ? s.getMarksEntryCloses() : s.getMarksEntryOpens();
                AlmanacEntry m = derived("MARKS_ENTRY", n + ": examination marks entry", s.getMarksEntryOpens(), to, n);
                out.add(new AlmanacEntry(null, m.kind(), m.title(), m.startDate(), m.endDate(), "STAFF", null, "Examinations Office", null, n, true));
            }
        }
        out.sort(java.util.Comparator.comparing(AlmanacEntry::startDate).thenComparing(AlmanacEntry::endDate).thenComparing(AlmanacEntry::title));
        return new AlmanacView(y.getId(), y.getCode(), y.getStartDate(), y.getEndDate(), published, y.getAlmanacPublishedAt(),
                reader == Reader.STAFF ? y.getAlmanacPublishedBy() : null, out);
    }

    private static AlmanacEntry derived(String kind, String title, LocalDate from, LocalDate to, String semester) {
        return new AlmanacEntry(null, kind, title, from, to, "ALL", null, null, null, semester, true);
    }

    private static boolean visible(CalendarEvent.Audience a, Reader reader) {
        return switch (reader) {
            case STAFF -> true;
            case STUDENT -> a != CalendarEvent.Audience.STAFF;
            case PUBLIC -> a == CalendarEvent.Audience.ALL;
        };
    }

    /** The years with an almanac the reader may see (staff: every year), the current one first. */
    @Transactional(readOnly = true)
    public java.util.List<AlmanacYear> almanacYears(Reader reader) {
        return years.findAllByOrderByStartDateDesc().stream()
                .filter(y -> reader == Reader.STAFF || y.getAlmanacPublishedAt() != null)
                .sorted(java.util.Comparator.comparing(AcademicYear::isCurrent).reversed())
                .map(y -> new AlmanacYear(y.getId(), y.getCode(), y.isCurrent(), y.getAlmanacPublishedAt() != null)).toList();
    }

    /** Publishes the year's almanac to students and the public site, or takes it back to staff only. */
    @Transactional
    public AlmanacView publishAlmanac(Long academicYearId, boolean publish) {
        AcademicYear y = year(academicYearId);
        y.setAlmanacPublishedAt(publish ? java.time.OffsetDateTime.now() : null);
        y.setAlmanacPublishedBy(publish ? tz.co.msingi.cims.platform.security.CurrentUser.name() : null);
        audit.record(publish ? "ALMANAC_PUBLISHED" : "ALMANAC_WITHDRAWN", "AcademicYear", y.getId(), Map.of("year", y.getCode()));
        return almanac(y.getId(), Reader.STAFF);
    }

    private AcademicYear year(Long id) {
        return years.findById(id).orElseThrow(() -> new NotFoundException("Academic year", id));
    }
}
