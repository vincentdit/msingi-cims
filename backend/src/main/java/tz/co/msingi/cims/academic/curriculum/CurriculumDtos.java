package tz.co.msingi.cims.academic.curriculum;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public final class CurriculumDtos {

    private CurriculumDtos() {
    }

    // ------------------------------------------------------------------ calendar (FR-ACA-04)

    public record SemesterRequest(@NotNull Long academicYearId, @Min(1) @Max(3) short semesterNo, @NotBlank @Size(max = 60) String name,
                                  @NotNull LocalDate startDate, @NotNull LocalDate endDate, @NotNull LocalDate registrationOpens,
                                  @NotNull LocalDate registrationCloses, LocalDate lateRegistrationCloses,
                                  LocalDate marksEntryOpens, LocalDate marksEntryCloses,
                                  @jakarta.validation.constraints.DecimalMin("0") java.math.BigDecimal lateRegistrationFee) {
        public SemesterRequest(Long academicYearId, short semesterNo, String name, LocalDate startDate, LocalDate endDate, LocalDate registrationOpens,
                               LocalDate registrationCloses, LocalDate lateRegistrationCloses, LocalDate marksEntryOpens, LocalDate marksEntryCloses) {
            this(academicYearId, semesterNo, name, startDate, endDate, registrationOpens, registrationCloses, lateRegistrationCloses,
                    marksEntryOpens, marksEntryCloses, null);
        }
    }

    public record SemesterView(Long id, Long academicYearId, String academicYear, short semesterNo, String name, LocalDate startDate,
                               LocalDate endDate, LocalDate registrationOpens, LocalDate registrationCloses, LocalDate lateRegistrationCloses,
                               LocalDate marksEntryOpens, LocalDate marksEntryCloses, String window, java.math.BigDecimal lateRegistrationFee) {
        static SemesterView of(Semester s, LocalDate today) {
            return new SemesterView(s.getId(), s.getAcademicYear().getId(), s.getAcademicYear().getCode(), s.getSemesterNo(), s.getName(),
                    s.getStartDate(), s.getEndDate(), s.getRegistrationOpens(), s.getRegistrationCloses(), s.getLateRegistrationCloses(),
                    s.getMarksEntryOpens(), s.getMarksEntryCloses(), s.window(today).name(), s.getLateRegistrationFee());
        }
    }

    public record EventRequest(@NotNull Long academicYearId, Long semesterId, @NotNull CalendarEvent.Kind kind,
                               @NotBlank @Size(max = 150) String title, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                               CalendarEvent.Audience audience, @Size(max = 150) String venue, @Size(max = 150) String responsible,
                               @Size(max = 500) String description) {
    }

    public record EventView(Long id, Long academicYearId, Long semesterId, String semesterName, String kind, String title, LocalDate startDate,
                            LocalDate endDate, String audience, String venue, String responsible, String description) {
        static EventView of(CalendarEvent e) {
            return new EventView(e.getId(), e.getAcademicYear().getId(), e.getSemester() == null ? null : e.getSemester().getId(),
                    e.getSemester() == null ? null : e.getSemester().getName(), e.getKind().name(), e.getTitle(), e.getStartDate(), e.getEndDate(),
                    e.getAudience().name(), e.getVenue(), e.getResponsible(), e.getDescription());
        }
    }

    /**
     * One line of the almanac: an entry of the calendar (with an id), or a date that comes from a semester (teaching, registration,
     * marks entry), which is changed on the semester itself.
     */
    public record AlmanacEntry(Long eventId, String kind, String title, LocalDate startDate, LocalDate endDate, String audience, String venue,
                               String responsible, String description, String semesterName, boolean fromSemester) {
    }

    public record AlmanacView(Long academicYearId, String academicYear, LocalDate startDate, LocalDate endDate, boolean published,
                             java.time.OffsetDateTime publishedAt, String publishedBy, List<AlmanacEntry> entries) {
    }

    public record AlmanacYear(Long id, String code, boolean current, boolean published) {
    }

    public record CalendarView(Long academicYearId, String academicYear, List<SemesterView> semesters, List<EventView> events) {
    }

    // ------------------------------------------------------------------ modules and curricula (FR-ACA-02/03)

    public record ModuleRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9 _/-]{2,20}") String code, @NotBlank @Size(max = 200) String title,
                                @NotNull @DecimalMin(value = "0.5") @DecimalMax("60") BigDecimal credits, @Min(1) @Max(8) Short ntaLevel,
                                @NotNull Module.AssessmentType assessmentType, Long departmentId, @Size(max = 1000) String description,
                                boolean active, @Min(0) @Max(5000) Short theoryHours, @Min(0) @Max(5000) Short practicalHours, Boolean softSkills) {
    }

    public record ModuleView(Long id, String code, String title, BigDecimal credits, Short ntaLevel, String assessmentType, Long departmentId,
                             String departmentName, String description, boolean active, long usedInCurricula, ModuleAssessment assessment,
                             Short theoryHours, Short practicalHours, boolean softSkills) {
    }

    /** The module's own CA/SE weights and pass marks out of 100 (from NACTVET's curriculum); absent when the regulations apply. */
    public record ModuleAssessment(BigDecimal caWeight, BigDecimal seWeight, BigDecimal caPassMark, BigDecimal sePassMark, BigDecimal writtenWeight,
                                   BigDecimal practicalWeight) {
    }

    /** b299: credits, when given and different from the module's, change the module's credits (a draft curriculum being corrected). */
    public record CurriculumModuleRequest(@NotNull Long moduleId, @Min(1) @Max(8) short yearOfStudy, @Min(1) @Max(3) short semesterNo,
                                          @NotNull CurriculumModule.Category category,
                                          @DecimalMin(value = "0.5", message = "Credits are at least 0.5") @DecimalMax(value = "60", message = "Credits are at most 60") BigDecimal credits) {
        public CurriculumModuleRequest(Long moduleId, short yearOfStudy, short semesterNo, CurriculumModule.Category category) {
            this(moduleId, yearOfStudy, semesterNo, category, null);
        }
    }

    public record ElectiveRuleRequest(@Min(1) @Max(8) short yearOfStudy, @Min(1) @Max(3) short semesterNo, @Min(0) short minElectives,
                                      @Min(0) short maxElectives) {
    }

    public record CurriculumRequest(@NotNull Long programmeId, @NotNull Long effectiveYearId, @Size(max = 1000) String notes,
                                    @NotNull List<@Valid CurriculumModuleRequest> modules, @NotNull List<@Valid ElectiveRuleRequest> electiveRules) {
    }

    /** {@code credits} are this curriculum's; {@code catalogueCredits} (b320) the module catalogue's, when the curriculum carries its own. */
    public record CurriculumModuleView(Long id, Long moduleId, String code, String title, BigDecimal credits, Short ntaLevel, String assessmentType,
                                       short yearOfStudy, short semesterNo, String category, BigDecimal catalogueCredits) {
    }

    public record SlotView(short yearOfStudy, short semesterNo, BigDecimal coreCredits, int core, int electives, Short minElectives,
                           Short maxElectives, List<String> problems) {
    }

    public record CurriculumView(Long id, Long programmeId, String programmeCode, String programmeName, int programmeSemesters,
                                 short curriculumVersion, Long effectiveYearId, String effectiveYear, String status, String notes,
                                 String createdByName, OffsetDateTime approvedAt, String approvedByName, OffsetDateTime retiredAt,
                                 boolean canApprove, long studentsOnIt, List<CurriculumModuleView> modules, List<ElectiveRuleRequest> electiveRules,
                                 List<SlotView> slots, List<String> problems, List<String> warnings, List<YearCredits> years,
                                 BigDecimal totalCredits, List<SlotLock> lockedSlots,
                                 /* b306: years with more credits than the standard, confirmed at approval */ List<String> creditsToVerify) {
    }

    /** b306: approval; {@code creditsVerified} confirms that credits above the standard were checked against the approved curriculum document. */
    public record ApproveRequest(Boolean creditsVerified) {
    }

    /**
     * b234: a semester whose modules students already take and whose results are locked (submitted or approved): its modules cannot
     * be added, removed or moved between core and elective.
     */
    public record SlotLock(short yearOfStudy, short semesterNo, int students, List<String> modules, String reason) {
    }

    /** b193: a year of study's credits against NACTVET's standard (core plus the electives a student takes, fewest to most). */
    public record YearCredits(int yearOfStudy, BigDecimal least, BigDecimal most, BigDecimal required, boolean meetsStandard) {
    }

    public record CurriculumSummary(Long id, Long programmeId, String programmeCode, String programmeName, short curriculumVersion,
                                    String effectiveYear, String status, int modules, BigDecimal totalCredits, OffsetDateTime approvedAt,
                                    List<String> flags) {
    }
}
