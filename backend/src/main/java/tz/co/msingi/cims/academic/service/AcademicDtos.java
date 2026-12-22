package tz.co.msingi.cims.academic.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tz.co.msingi.cims.academic.domain.AcademicYear;
import tz.co.msingi.cims.academic.domain.Department;
import tz.co.msingi.cims.academic.domain.Intake;
import tz.co.msingi.cims.academic.domain.Programme;

import java.time.LocalDate;
import java.util.List;

public final class AcademicDtos {

    private AcademicDtos() {
    }

    public record AcademicYearRequest(
            @NotBlank @Pattern(regexp = "\\d{4}(/\\d{4})?", message = "Use the format 2027/2028 (a school: 2027)") String code,
            LocalDate startDate,
            LocalDate endDate,
            boolean current,
            @Valid List<YearIntakeRequest> intakes) {
        public AcademicYearRequest(String code, LocalDate startDate, LocalDate endDate, boolean current) {
            this(code, startDate, endDate, current, null);
        }
    }

    /**
     * An intake the year takes and the day its students start. An intake already on the college's list goes by its id; a new one
     * by its name (e.g. "September"), and is added to the list.
     */
    public record YearIntakeRequest(Long intakeId, @Size(max = 60) String name, @NotNull LocalDate startDate) {
    }

    public record YearIntakeView(Long intakeId, String code, String name, LocalDate startDate) {
    }

    public record AcademicYearView(Long id, String code, LocalDate startDate, LocalDate endDate, boolean current, List<YearIntakeView> intakes) {
        public static AcademicYearView of(AcademicYear y) {
            return of(y, List.of());
        }

        public static AcademicYearView of(AcademicYear y, List<YearIntakeView> intakes) {
            return new AcademicYearView(y.getId(), y.getCode(), y.getStartDate(), y.getEndDate(), y.isCurrent(), intakes);
        }
    }

    public record IntakeRequest(@NotBlank @Pattern(regexp = "[A-Z_]{2,20}") String code, @NotBlank String name,
                                @Min(1) @Max(12) short startMonth, boolean active) {
    }

    public record IntakeView(Long id, String code, String name, short startMonth, boolean active) {
        public static IntakeView of(Intake i) {
            return new IntakeView(i.getId(), i.getCode(), i.getName(), i.getStartMonth(), i.isActive());
        }
    }

    /** b295: programmeIds, when given, are the programmes the department runs: they are moved into it from wherever they are. */
    public record DepartmentRequest(@NotBlank @Pattern(regexp = "[A-Z0-9_]{2,20}") String code, @NotBlank @Size(max = 150) String name, boolean active,
                                    Long facultyId, List<Long> programmeIds) {
        public DepartmentRequest(String code, String name, boolean active) {
            this(code, name, active, null, null);
        }

        public DepartmentRequest(String code, String name, boolean active, Long facultyId) {
            this(code, name, active, facultyId, null);
        }
    }

    /** b308: deleting an inactive department: its code typed again, a reason, and where its programmes go when it still has some. */
    public record DeleteDepartmentRequest(Long moveTo, String confirmCode, String reason) {
    }

    public record DepartmentView(Long id, String code, String name, boolean active, Long facultyId, boolean placeholder, int programmes) {
        public static DepartmentView of(Department d) {
            return of(d, 0);
        }

        public static DepartmentView of(Department d, int programmes) {
            return new DepartmentView(d.getId(), d.getCode(), d.getName(), d.isActive(), d.getFacultyId(), d.isPlaceholder(), programmes);
        }
    }

    public record ProgrammeRequest(
            @NotNull Long departmentId,
            @Pattern(regexp = "[A-Z0-9_\\-]{2,30}") String code,   // optional when editing: the programme keeps its code
            String nactvetCode,
            @NotBlank String name,
            @NotNull Programme.AwardFamily awardFamily,
            @Min(1) @Max(8) short awardLevel,
            String awardName,
            @Min(1) @Max(16) short durationSemesters,
            @Positive Integer accreditedCapacity,
            String description,
            boolean active,
            @Min(1) @Max(8) Short entryLevel,
            @Size(max = 64) String nactvetProgrammeId) {
    }

    public record ProgrammeView(Long id, String code, String nactvetCode, String name, String awardFamily, short awardLevel,
                                String awardName, short durationSemesters, Integer accreditedCapacity, String description,
                                boolean active, Long departmentId, String departmentName, int entryLevel, boolean entryLevelSet,
                                String nactvetProgrammeId, String nactvetCategory, String nactvetCategoryCode, String displayCode,
                                boolean fromNactvet, boolean departmentPlaceholder, /* b311 */ Short heslbCluster) {
        public static ProgrammeView of(Programme p) {
            return of(p, false);
        }

        /** fromNactvet: the programme is in NACTVET's catalogue, so what NACTVET gives cannot be changed in CIMS (b97). */
        public static ProgrammeView of(Programme p, boolean fromNactvet) {
            return new ProgrammeView(p.getId(), p.getCode(), p.getNactvetCode(), p.getName(), p.getAwardFamily().name(),
                    p.getAwardLevel(), p.getAwardName(), p.getDurationSemesters(), p.getAccreditedCapacity(),
                    p.getDescription(), p.isActive(), p.getDepartment().getId(), p.getDepartment().getName(), p.entryLevel(),
                    p.getEntryLevelSet() != null, p.getNactvetProgrammeId(), p.getNactvetCategoryName(), p.getNactvetCategoryCode(),
                    p.displayCode(), fromNactvet, p.getDepartment().isPlaceholder(), p.getHeslbCluster());
        }
    }
}
