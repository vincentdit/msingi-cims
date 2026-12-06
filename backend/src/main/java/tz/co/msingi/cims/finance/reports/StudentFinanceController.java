package tz.co.msingi.cims.finance.reports;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.reports.StudentFinanceService.Filter;

import java.time.LocalDate;
import java.util.List;

/**
 * b219: students' payment history and the programme / level finance report, with exports under the college letterhead.
 * format: pdf or xlsx.
 */
@RestController
@RequestMapping("/api/finance")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT','MANAGEMENT_VIEWER','AUDITOR')")
public class StudentFinanceController {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    /** Individual statements are one page each: a programme of a few hundred students at most in one file. */
    private static final int MAX_STATEMENTS = 600;

    private final StudentFinanceService service;
    private final FinanceDocuments documents;

    @Operation(summary = "Students with their fees billed, paid and owed: search by name, registration number or phone, or list by programme and level")
    @GetMapping("/student-accounts")
    public StudentFinanceService.Report list(@RequestParam(required = false) String q, @RequestParam(required = false) Long programmeId,
                                             @RequestParam(required = false) Integer ntaLevel, @RequestParam(required = false) Integer yearOfStudy,
                                             @RequestParam(required = false) Long academicYearId, @RequestParam(required = false) String status,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.report(new Filter(q, programmeId, ntaLevel, yearOfStudy, academicYearId, status, from, to));
    }

    @Operation(summary = "One student's payments (receipt, method, reference) and fees billed")
    @GetMapping("/student-accounts/{studentId}")
    public StudentFinanceService.StudentStatement one(@PathVariable Long studentId, @RequestParam(required = false) Long academicYearId,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.statement(studentId, academicYearId, from, to);
    }

    @Operation(summary = "One student's fees statement as a PDF or Excel file with the college letterhead")
    @GetMapping("/student-accounts/{studentId}/statement.{format}")
    public ResponseEntity<byte[]> statementFile(@PathVariable Long studentId, @PathVariable String format,
                                                @RequestParam(required = false) Long academicYearId,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var s = service.statement(studentId, academicYearId, from, to);
        service.exported("STATEMENT", new Filter(s.student().registrationNo(), null, null, null, academicYearId, "ALL", from, to), 1);
        String name = "fees-statement-" + s.student().registrationNo().replaceAll("[^A-Za-z0-9-]", "-");
        return file(format, name, () -> documents.statementPdf(s), () -> documents.statementXlsx(s));
    }

    @Operation(summary = "The list (payment history or programme / level report) as a PDF or Excel file with the college letterhead")
    @GetMapping("/student-accounts/report.{format}")
    public ResponseEntity<byte[]> reportFile(@PathVariable String format, @RequestParam(required = false) String q,
                                             @RequestParam(required = false) Long programmeId, @RequestParam(required = false) Integer ntaLevel,
                                             @RequestParam(required = false) Integer yearOfStudy, @RequestParam(required = false) Long academicYearId,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             @RequestParam(defaultValue = "Student fees and payments") String title) {
        Filter f = new Filter(q, programmeId, ntaLevel, yearOfStudy, academicYearId, status, from, to);
        var r = service.report(f);
        service.exported("REPORT", f, r.rows().size());
        String t = title.length() > 80 ? title.substring(0, 80) : title;
        return file(format, "finance-report-" + LocalDate.now(), () -> documents.reportPdf(r, t), () -> documents.reportXlsx(r, t, null));
    }

    @Operation(summary = "Every student of the programme / level with their own statement: a page each (PDF) or a sheet each after the summary (Excel)")
    @GetMapping("/student-accounts/statements.{format}")
    public ResponseEntity<byte[]> statementsFile(@PathVariable String format, @RequestParam(required = false) Long programmeId,
                                                 @RequestParam(required = false) Integer ntaLevel, @RequestParam(required = false) Integer yearOfStudy,
                                                 @RequestParam(required = false) Long academicYearId, @RequestParam(required = false) String status,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        Filter f = new Filter(null, programmeId, ntaLevel, yearOfStudy, academicYearId, status, from, to);
        var r = service.report(f);
        if (r.rows().size() > MAX_STATEMENTS) {
            throw new BusinessRuleException("TOO_MANY_STATEMENTS", r.rows().size() + " students: choose a programme or a level to have at most "
                    + MAX_STATEMENTS + " statements in one file");
        }
        List<StudentFinanceService.StudentStatement> all = service.statements(f);
        service.exported("STATEMENTS", f, all.size());
        return file(format, "fees-statements-" + LocalDate.now(), () -> documents.statementsPdf(all, "Student fees statements"),
                () -> documents.reportXlsx(r, "Student fees statements", all));
    }

    private static ResponseEntity<byte[]> file(String format, String name, java.util.function.Supplier<byte[]> pdf, java.util.function.Supplier<byte[]> xlsx) {
        boolean excel = "xlsx".equalsIgnoreCase(format);
        if (!excel && !"pdf".equalsIgnoreCase(format)) throw new BusinessRuleException("FORMAT", "Choose pdf or xlsx");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name + (excel ? ".xlsx" : ".pdf")).build().toString())
                .contentType(excel ? MediaType.parseMediaType(XLSX) : MediaType.APPLICATION_PDF)
                .body(excel ? xlsx.get() : pdf.get());
    }
}
