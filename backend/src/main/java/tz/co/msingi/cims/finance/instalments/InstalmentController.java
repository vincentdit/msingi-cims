package tz.co.msingi.cims.finance.instalments;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.finance.instalments.InstalmentService.DueDate;
import tz.co.msingi.cims.finance.instalments.InstalmentService.DueDatesRequest;
import tz.co.msingi.cims.finance.instalments.InstalmentService.PenaltyView;
import tz.co.msingi.cims.finance.instalments.InstalmentService.Rules;
import tz.co.msingi.cims.finance.instalments.InstalmentService.RunResult;

import java.time.LocalDate;
import java.util.List;

/** Instalment due dates, reminder and penalty rules, and penalties applied. */
@Tag(name = "Finance — instalments, reminders and penalties")
@RestController
@RequestMapping("/api/finance")
@RequiredArgsConstructor
public class InstalmentController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT','MANAGEMENT_VIEWER','AUDITOR')";
    private static final String BURSAR = "hasAnyRole('INSTITUTION_ADMIN','BURSAR')";

    private final InstalmentService service;

    /** The college's dates, or (b226) a programme's own when programmeId is given. */
    @GetMapping("/instalment-dates")
    @PreAuthorize(READ)
    public List<DueDate> dueDates(@RequestParam Long academicYearId, @RequestParam(required = false) Long programmeId) {
        return service.dueDates(academicYearId, programmeId);
    }

    /** The college's dates, or (b226) a programme's own when programmeId is given (no dates: it follows the college's again). */
    @PutMapping("/instalment-dates")
    @PreAuthorize(BURSAR)
    public List<DueDate> setDueDates(@RequestParam Long academicYearId, @RequestParam(required = false) Long programmeId,
                                     @Valid @RequestBody DueDatesRequest req) {
        return service.setDueDates(academicYearId, programmeId, req.dates());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b226: the programmes with instalment dates of their own for the year")
    @GetMapping("/instalment-dates/programmes")
    @PreAuthorize(READ)
    public List<InstalmentService.ProgrammePlan> programmePlans(@RequestParam Long academicYearId) {
        return service.programmePlans(academicYearId);
    }

    @GetMapping("/collection-rules")
    @PreAuthorize(READ)
    public Rules rules() {
        return service.rules();
    }

    @PutMapping("/collection-rules")
    @PreAuthorize(BURSAR)
    public Rules setRules(@Valid @RequestBody Rules req) {
        return service.setRules(req);
    }

    @GetMapping("/penalties")
    @PreAuthorize(READ)
    public List<PenaltyView> penalties() {
        return service.penalties();
    }

    @Operation(summary = "Fee reminders sent in the last days (default 30), newest first")
    @GetMapping("/reminders")
    @PreAuthorize(READ)
    public java.util.List<InstalmentService.ReminderView> reminders(@org.springframework.web.bind.annotation.RequestParam(defaultValue = "30") int days) {
        return service.reminders(days);
    }

    @Operation(summary = "Send today's reminders and apply penalties now (also runs every morning); a past date re-runs a missed day")
    @PostMapping("/reminders/run")
    @PreAuthorize(BURSAR)
    public RunResult run(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate today = InstalmentService.today();
        if (date != null && date.isAfter(today)) {
            throw new tz.co.msingi.cims.common.exception.BusinessRuleException("FUTURE_DATE", "Reminders and penalties cannot be run for a future date");
        }
        return service.run(date == null ? today : date);
    }
}
