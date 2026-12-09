package tz.co.msingi.cims.platform.imports;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * b270: the students who lack a detail (a phone by default), as a Student details import ready to fill in: their registration number,
 * name, programme and year of study for finding them, and empty columns for what is missing. Filled in and uploaded under Data import ›
 * Student details, it sets only what was typed; rows left empty are skipped.
 */
@Service
@RequiredArgsConstructor
public class DetailsWorkbook {

    /** What is missing: a phone, an email, the next of kin, or any of them. */
    public enum Missing { PHONE, EMAIL, NEXT_OF_KIN, ANY }

    private static final String[] INFO = {"registration_no", "student_name", "programme", "year_of_study"};
    private static final String[] FILL = {"phone", "email", "next_of_kin_name", "next_of_kin_phone", "next_of_kin_relation", "region", "district",
            "postal_address"};

    private final JdbcTemplate jdbc;

    public record Counts(long students, long noPhone, long noEmail, long noNextOfKin) {
    }

    /** How many students (admitted, active, postponed or suspended) lack each detail. */
    @Transactional(readOnly = true)
    public Counts counts() {
        return jdbc.queryForObject("""
                select count(*), count(*) filter (where nullif(trim(phone), '') is null), count(*) filter (where nullif(trim(email), '') is null),
                       count(*) filter (where nullif(trim(next_of_kin_name), '') is null or nullif(trim(next_of_kin_phone), '') is null)
                from students where status in ('ADMITTED', 'ACTIVE', 'POSTPONED', 'SUSPENDED')""",
                (rs, i) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)));
    }

    @Transactional(readOnly = true)
    public byte[] build(Missing missing, Long programmeId) {
        String where = switch (missing == null ? Missing.PHONE : missing) {
            case PHONE -> "nullif(trim(s.phone), '') is null";
            case EMAIL -> "nullif(trim(s.email), '') is null";
            case NEXT_OF_KIN -> "(nullif(trim(s.next_of_kin_name), '') is null or nullif(trim(s.next_of_kin_phone), '') is null)";
            case ANY -> "(nullif(trim(s.phone), '') is null or nullif(trim(s.email), '') is null or nullif(trim(s.next_of_kin_name), '') is null"
                    + " or nullif(trim(s.next_of_kin_phone), '') is null)";
        };
        List<Object> args = new ArrayList<>();
        if (programmeId != null) args.add(programmeId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname) as name, p.name as programme, s.year_of_study
                from students s join programmes p on p.id = s.programme_id
                where s.status in ('ADMITTED', 'ACTIVE', 'POSTPONED', 'SUSPENDED') and""" + " " + where
                + (programmeId == null ? "" : " and s.programme_id = ?") + " order by p.name, s.year_of_study, s.registration_no", args.toArray());
        if (rows.isEmpty()) throw new BusinessRuleException("NOTHING_MISSING", "No student lacks that detail");
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle info = wb.createCellStyle();
            info.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
            info.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle text = wb.createCellStyle();
            text.setDataFormat(wb.createDataFormat().getFormat("@"));   // phones keep their leading 0
            Sheet sh = wb.createSheet("Student details");
            Row h = sh.createRow(0);
            int col = 0;
            for (String x : INFO) h.createCell(col++).setCellValue(x);
            for (String x : FILL) h.createCell(col++).setCellValue(x);
            for (Cell c : h) c.setCellStyle(head);
            int r = 1;
            for (Map<String, Object> m : rows) {
                Row row = sh.createRow(r++);
                row.createCell(0).setCellValue(String.valueOf(m.get("registration_no")));
                row.createCell(1).setCellValue(String.valueOf(m.get("name")));
                row.createCell(2).setCellValue(String.valueOf(m.get("programme")));
                row.createCell(3).setCellValue(((Number) m.get("year_of_study")).intValue());
                for (int i = 0; i < 4; i++) row.getCell(i).setCellStyle(info);
                for (int i = 0; i < FILL.length; i++) row.createCell(4 + i).setCellStyle(text);
            }
            for (int i = 0; i < FILL.length; i++) sh.setDefaultColumnStyle(4 + i, text);
            sh.createFreezePane(2, 1);
            int[] widths = {20, 32, 40, 8, 16, 28, 28, 16, 16, 16, 16, 24};
            for (int i = 0; i < widths.length; i++) sh.setColumnWidth(i, widths[i] * 256);
            Sheet how = wb.createSheet("How to fill");
            String[] lines = {
                    "Fill in what you know in the white columns, from phone to postal_address. Leave the rest empty.",
                    "The blue columns (registration number, name, programme, year) are for finding the student: do not change them.",
                    "Phones: 07XXXXXXXX or 2557XXXXXXXX. A row left empty is skipped; an empty cell leaves what CIMS has.",
                    "Upload the file under Data import › Student details. It is checked first, and nothing changes until it is signed off.",
                    "Phones are also given to the student's portal account, so they can sign in and reset a forgotten password.",
                    rows.size() + " student(s) listed."};
            for (int i = 0; i < lines.length; i++) how.createRow(i).createCell(0).setCellValue(lines[i]);
            how.setColumnWidth(0, 120 * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
