package tz.co.msingi.cims.registry;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.web.PageResponse;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.registry.RegistryDtos.StudentSummary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * b278: the students list as it is filtered on the screen (programme, year joined, intake, status, NACTVET number, search text), as an
 * Excel file, with the college's and NACTVET's registration numbers. Uses the same search as the screen, so a user sees only the
 * students of their programmes and campuses.
 */
@Service
@RequiredArgsConstructor
public class StudentListWorkbook {

    static final int MAX_ROWS = 20_000;
    private static final String[] HEAD = {"S/N", "Registration no.", "NACTVET reg. no.", "Name", "Sex", "Programme", "Joined in", "Intake",
            "Year of study", "Phone", "Status"};

    private final RegistryService registry;
    private final AuditService audit;

    @Transactional
    public byte[] build(Long programmeId, Student.Status status, Long yearId, Long intakeId, String nactvet, String missing, String q) {
        PageResponse<StudentSummary> first = registry.search(programmeId, status, yearId, intakeId, nactvet, missing, q, 0, 100);
        if (first.totalElements() > MAX_ROWS) {
            throw new BusinessRuleException("LIST_TOO_LONG", "This list has " + first.totalElements() + " students; narrow it down (by programme or year) to "
                    + MAX_ROWS + " or fewer to download it.");
        }
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Students");
            CellStyle bold = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(true);
            bold.setFont(f);
            Row h = sh.createRow(0);
            for (int i = 0; i < HEAD.length; i++) {
                Cell c = h.createCell(i);
                c.setCellValue(HEAD[i]);
                c.setCellStyle(bold);
            }
            sh.createFreezePane(0, 1);
            int n = 0;
            PageResponse<StudentSummary> p = first;
            for (int page = 0; ; ) {
                for (StudentSummary s : p.content()) {
                    Row r = sh.createRow(++n);
                    r.createCell(0).setCellValue(n);
                    text(r, 1, s.registrationNo());
                    text(r, 2, s.nactvetRegNo());
                    text(r, 3, s.fullName());
                    text(r, 4, s.sex());
                    text(r, 5, s.programmeName());
                    text(r, 6, s.academicYear());
                    text(r, 7, s.intake());
                    r.createCell(8).setCellValue(s.yearOfStudy());
                    text(r, 9, s.phone());
                    text(r, 10, s.status() == null ? null : s.status().charAt(0) + s.status().substring(1).toLowerCase().replace('_', ' '));
                }
                if (++page >= p.totalPages()) break;
                p = registry.search(programmeId, status, yearId, intakeId, nactvet, missing, q, page, 100);
            }
            int[] widths = {6, 24, 22, 34, 5, 50, 11, 12, 8, 15, 12};
            for (int i = 0; i < widths.length; i++) sh.setColumnWidth(i, widths[i] * 256);
            sh.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(n, 1), 0, HEAD.length - 1));
            wb.write(out);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("students", n);
            if (programmeId != null) d.put("programmeId", programmeId);
            if (status != null) d.put("status", status.name());
            if (yearId != null) d.put("academicYearId", yearId);
            if (intakeId != null) d.put("intakeId", intakeId);
            if (nactvet != null && !nactvet.isBlank()) d.put("nactvet", nactvet);
            if (missing != null && !missing.isBlank()) d.put("missing", missing);
            if (q != null && !q.isBlank()) d.put("q", q.trim());
            audit.record("STUDENT_LIST_EXPORTED", "Student", null, d);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void text(Row r, int i, String v) {
        r.createCell(i).setCellValue(v == null ? "" : v);
    }
}
