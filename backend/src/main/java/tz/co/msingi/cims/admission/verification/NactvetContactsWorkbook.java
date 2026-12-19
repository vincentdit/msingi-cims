package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.*;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.reference.GeographyService;
import tz.co.msingi.cims.reference.ProfileOptions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * b157: the contacts NACTVET needs, for all applicants at once. The office downloads a coloured workbook of the applicants
 * waiting to be submitted - what CIMS has, the empty cells NACTVET needs in red (they turn white once filled), the optional next of
 * kin's email in yellow, lists to choose the region and the relationship from - fills in the gaps, and loads it back. CIMS reads
 * each row by its application reference and saves what was filled in; rows with a wrong value are reported and left as they were.
 */
@Component
@RequiredArgsConstructor
public class NactvetContactsWorkbook {

    static final String SHEET = "Contacts for NACTVET";
    static final String REF = "Application Ref";

    /** A column the office fills in: its heading, whether NACTVET needs it, its width, and how to read it from CIMS. */
    record Col(String heading, boolean required, int width, Function<ApplicantContactsService.Contacts, String> get) {
    }

    static final List<Col> FIELDS = List.of(
            new Col("Email", true, 30, ApplicantContactsService.Contacts::email),
            new Col("Address (P.O. Box)", true, 22, ApplicantContactsService.Contacts::address),
            new Col("Region", true, 18, ApplicantContactsService.Contacts::region),
            new Col("District", true, 20, ApplicantContactsService.Contacts::district),
            new Col("Next of kin's name", true, 26, ApplicantContactsService.Contacts::nextOfKinName),
            new Col("Relationship", true, 15, ApplicantContactsService.Contacts::nextOfKinRelation),
            new Col("Next of kin's phone", true, 18, ApplicantContactsService.Contacts::nextOfKinPhone),
            new Col("Next of kin's email (optional)", false, 30, ApplicantContactsService.Contacts::nextOfKinEmail),
            new Col("Next of kin's address", true, 22, ApplicantContactsService.Contacts::nextOfKinAddress),
            new Col("Next of kin's region", true, 18, ApplicantContactsService.Contacts::nextOfKinRegion));

    /** The columns before the ones to fill in: who the applicant is, what is missing and any other issue. */
    static final String[] INFO = {REF, "Applicant", "Phone", "Programme", "CSEE index / year", "Missing for NACTVET", "Other issues (fix in CIMS)"};
    static final int[] INFO_WIDTH = {24, 28, 15, 34, 18, 36, 40};
    static final int HEADER_ROW = 3;

    private final ApplicantContactsService service;   // b410 (R-10): was VerificationService
    private final GeographyService geography;

    public byte[] download(Long windowId, boolean all) {
        List<ApplicantContactsService.ContactRow> rows = service.contactRows(windowId, all);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet s = wb.createSheet(SHEET);
            XSSFColor teal = new XSSFColor(new byte[]{(byte) 0x0B, (byte) 0x4D, (byte) 0x4A}, null);
            XSSFCellStyle title = style(wb, null, true, false, 14, null);
            XSSFCellStyle note = style(wb, null, false, true, 10, null);
            XSSFCellStyle head = style(wb, teal, true, true, 10, IndexedColors.WHITE);
            XSSFCellStyle headInfo = style(wb, new XSSFColor(new byte[]{(byte) 0x45, (byte) 0x55, (byte) 0x5F}, null), true, true, 10, IndexedColors.WHITE);
            XSSFCellStyle info = style(wb, new XSSFColor(new byte[]{(byte) 0xEE, (byte) 0xF1, (byte) 0xF3}, null), false, false, 10, null);
            XSSFCellStyle infoWrap = style(wb, new XSSFColor(new byte[]{(byte) 0xEE, (byte) 0xF1, (byte) 0xF3}, null), false, true, 10, null);
            XSSFCellStyle missing = style(wb, new XSSFColor(new byte[]{(byte) 0xFD, (byte) 0xEC, (byte) 0xEA}, null), false, true, 10, IndexedColors.DARK_RED);
            XSSFCellStyle input = style(wb, null, false, false, 10, null);
            input.setLocked(false);
            DataFormat fmt = wb.createDataFormat();
            input.setDataFormat(fmt.getFormat("@"));   // text: phone numbers keep their leading 0
            for (XSSFCellStyle st : List.of(head, headInfo, info, infoWrap, missing, input)) border(st);

            Row t = s.createRow(0);
            t.createCell(0).setCellValue("Contacts NACTVET needs - " + rows.size() + " applicant(s) waiting to be submitted");
            t.getCell(0).setCellStyle(title);
            Row n = s.createRow(1);
            n.createCell(0).setCellValue("Fill in the white columns: red cells are empty and needed by NACTVET (they turn white once filled), yellow is optional. "
                    + "Choose the region and relationship from the list. Leave a cell empty to keep what CIMS has. Do not change the Application Ref. "
                    + "Then load the file back in CIMS (NACTVET verification > Ready to submit > Load filled workbook).");
            n.getCell(0).setCellStyle(note);
            int last = INFO.length + FIELDS.size() - 1;
            s.addMergedRegion(new CellRangeAddress(1, 1, 0, last));
            n.setHeightInPoints(42);

            Row h = s.createRow(HEADER_ROW);
            h.setHeightInPoints(32);
            for (int i = 0; i < INFO.length; i++) {
                h.createCell(i).setCellValue(INFO[i]);
                h.getCell(i).setCellStyle(headInfo);
                s.setColumnWidth(i, INFO_WIDTH[i] * 256);
            }
            for (int i = 0; i < FIELDS.size(); i++) {
                Col c = FIELDS.get(i);
                h.createCell(INFO.length + i).setCellValue(c.heading() + (c.required() ? " *" : ""));
                h.getCell(INFO.length + i).setCellStyle(head);
                s.setColumnWidth(INFO.length + i, c.width() * 256);
            }
            int r = HEADER_ROW + 1;
            for (ApplicantContactsService.ContactRow x : rows) {
                Row row = s.createRow(r++);
                String[] values = {x.referenceNo(), x.applicantName(), tz.co.msingi.cims.integration.nactvet.NactvetTemplate.phone(x.phone()), x.programme(), x.index(),
                        x.missing().isEmpty() ? "Complete" : String.join(", ", x.missing()), String.join("; ", x.otherIssues())};
                for (int i = 0; i < values.length; i++) {
                    Cell cell = row.createCell(i);
                    cell.setCellValue(values[i] == null ? "" : values[i]);
                    cell.setCellStyle(i == 5 && !x.missing().isEmpty() ? missing : i >= 5 ? infoWrap : info);
                }
                for (int i = 0; i < FIELDS.size(); i++) {
                    Cell cell = row.createCell(INFO.length + i);
                    String v = FIELDS.get(i).get().apply(x.contacts());
                    if (v != null && FIELDS.get(i).heading().contains("phone")) v = tz.co.msingi.cims.integration.nactvet.NactvetTemplate.phone(v);
                    // an email field holding something else (a name) is shown, but counts as empty: it turns red below
                    cell.setCellValue(v == null ? "" : v.trim());
                    cell.setCellStyle(input);
                }
            }
            int lastRow = Math.max(HEADER_ROW + 1, r - 1);

            // colours that follow what is typed: needed and empty (or not an email) red, optional and empty yellow
            XSSFSheetConditionalFormatting cf = s.getSheetConditionalFormatting();
            for (int i = 0; i < FIELDS.size(); i++) {
                int col = INFO.length + i;
                String ref = org.apache.poi.ss.util.CellReference.convertNumToColString(col) + (HEADER_ROW + 2);
                boolean email = FIELDS.get(i).heading().contains("email") || FIELDS.get(i).heading().equals("Email");
                String rule = email
                        ? (FIELDS.get(i).required() ? "OR(LEN(TRIM(" + ref + "))=0,ISERROR(SEARCH(\"?@?*.?*\"," + ref + ")))"
                        : "AND(LEN(TRIM(" + ref + "))>0,ISERROR(SEARCH(\"?@?*.?*\"," + ref + ")))")
                        : "LEN(TRIM(" + ref + "))=0";
                XSSFConditionalFormattingRule red = cf.createConditionalFormattingRule(rule);
                red.createPatternFormatting().setFillBackgroundColor(new XSSFColor(new byte[]{(byte) 0xF8, (byte) 0xC9, (byte) 0xC4}, null));
                CellRangeAddress[] range = {new CellRangeAddress(HEADER_ROW + 1, lastRow, col, col)};
                if (FIELDS.get(i).required() || email) cf.addConditionalFormatting(range, red);
                if (!FIELDS.get(i).required()) {
                    XSSFConditionalFormattingRule yellow = cf.createConditionalFormattingRule("LEN(TRIM(" + ref + "))=0");
                    yellow.createPatternFormatting().setFillBackgroundColor(new XSSFColor(new byte[]{(byte) 0xFF, (byte) 0xF4, (byte) 0xCC}, null));
                    cf.addConditionalFormatting(range, yellow);
                }
            }

            // lists to choose from (a hidden sheet), for the regions and the relationship
            XSSFSheet lists = wb.createSheet("Lists");
            List<String> regions = geography.loaded() ? geography.regions() : List.of();
            List<String> relations = ProfileOptions.RELATIONSHIPS;
            for (int i = 0; i < Math.max(regions.size(), relations.size()); i++) {
                Row lr = lists.createRow(i);
                if (i < regions.size()) lr.createCell(0).setCellValue(regions.get(i));
                if (i < relations.size()) lr.createCell(1).setCellValue(relations.get(i));
            }
            wb.setSheetHidden(wb.getSheetIndex(lists), true);
            XSSFDataValidationHelper dv = new XSSFDataValidationHelper(s);
            if (!regions.isEmpty()) {
                for (String heading : List.of("Region", "Next of kin's region")) {
                    int col = INFO.length + indexOf(heading);
                    var v = dv.createValidation(dv.createFormulaListConstraint("Lists!$A$1:$A$" + regions.size()),
                            new CellRangeAddressList(HEADER_ROW + 1, Math.max(lastRow, HEADER_ROW + 500), col, col));
                    v.setShowErrorBox(true);
                    v.createErrorBox("Region", "Choose a region of Tanzania from the list.");
                    s.addValidationData(v);
                }
            }
            int relCol = INFO.length + indexOf("Relationship");
            var rv = dv.createValidation(dv.createFormulaListConstraint("Lists!$B$1:$B$" + relations.size()),
                    new CellRangeAddressList(HEADER_ROW + 1, Math.max(lastRow, HEADER_ROW + 500), relCol, relCol));
            rv.setShowErrorBox(true);
            rv.createErrorBox("Relationship", "Choose the relationship from the list.");
            s.addValidationData(rv);

            s.createFreezePane(2, HEADER_ROW + 1);
            // printed: landscape, the width on one page, the heading on every page
            s.getPrintSetup().setLandscape(true);
            s.getPrintSetup().setPaperSize(PrintSetup.A4_PAPERSIZE);
            s.setFitToPage(true);
            s.getPrintSetup().setFitWidth((short) 1);
            s.getPrintSetup().setFitHeight((short) 0);
            s.setRepeatingRows(new CellRangeAddress(HEADER_ROW, HEADER_ROW, -1, -1));
            s.setAutoFilter(new CellRangeAddress(HEADER_ROW, lastRow, 0, last));
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads the filled-in workbook and saves it: each row by its application reference. */
    public ApplicantContactsService.ContactsImport load(Long windowId, MultipartFile file) {
        if (file == null || file.isEmpty()) throw new BusinessRuleException("FILE_REQUIRED", "Choose the filled-in workbook.");
        if (file.getSize() > 5_000_000) throw new BusinessRuleException("FILE_TOO_LARGE", "The workbook is larger than 5 MB.");
        List<ApplicantContactsService.FilledRow> rows = new ArrayList<>();
        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet s = wb.getSheet(SHEET);
            if (s == null) s = wb.getSheetAt(0);
            DataFormatter text = new DataFormatter(Locale.ROOT);
            int header = -1;
            for (int i = 0; i <= Math.min(20, s.getLastRowNum()); i++) {
                Row r = s.getRow(i);
                if (r != null && r.getCell(0) != null && REF.equalsIgnoreCase(text.formatCellValue(r.getCell(0)).trim())) {
                    header = i;
                    break;
                }
            }
            if (header < 0) {
                throw new BusinessRuleException("NOT_THE_WORKBOOK", "This is not the contacts workbook from CIMS: its first column must be \"" + REF + "\". Download it again.");
            }
            // the columns by heading, so a moved column still reads right
            Row h = s.getRow(header);
            int[] at = new int[FIELDS.size()];
            for (int i = 0; i < FIELDS.size(); i++) {
                at[i] = -1;
                for (Cell c : h) {
                    String v = text.formatCellValue(c).replace("*", "").trim();
                    if (v.equalsIgnoreCase(FIELDS.get(i).heading())) at[i] = c.getColumnIndex();
                }
                if (at[i] < 0) throw new BusinessRuleException("COLUMN_MISSING", "The column \"" + FIELDS.get(i).heading() + "\" is missing. Download the workbook again.");
            }
            for (int i = header + 1; i <= s.getLastRowNum(); i++) {
                Row r = s.getRow(i);
                if (r == null) continue;
                String ref = r.getCell(0) == null ? "" : text.formatCellValue(r.getCell(0)).trim();
                if (ref.isEmpty()) continue;
                String[] v = new String[FIELDS.size()];
                for (int k = 0; k < FIELDS.size(); k++) {
                    Cell c = r.getCell(at[k]);
                    String x = c == null ? "" : text.formatCellValue(c).trim();
                    // a phone typed as a number loses its leading 0 in Excel: 700864712 is 0700864712
                    if (FIELDS.get(k).heading().contains("phone") && x.matches("[1-9]\\d{8}")) x = "0" + x;
                    v[k] = x.isEmpty() ? null : x;
                }
                rows.add(new ApplicantContactsService.FilledRow(i + 1, ref, new ApplicantContactsService.Contacts(null, v[0], v[1], v[2], v[3], v[4], v[8], v[7],
                        v[6], v[9], v[5])));
            }
        } catch (IOException | org.apache.poi.EncryptedDocumentException e) {
            throw new BusinessRuleException("NOT_A_WORKBOOK", "The file could not be read as an Excel workbook (.xlsx).");
        }
        if (rows.isEmpty()) throw new BusinessRuleException("NO_ROWS", "The workbook has no applicants.");
        return service.importContacts(windowId, rows);
    }

    static int indexOf(String heading) {
        for (int i = 0; i < FIELDS.size(); i++) if (FIELDS.get(i).heading().equals(heading)) return i;
        throw new IllegalArgumentException(heading);
    }

    private static XSSFCellStyle style(XSSFWorkbook wb, XSSFColor fill, boolean bold, boolean wrap, int size, IndexedColors colour) {
        XSSFCellStyle st = wb.createCellStyle();
        if (fill != null) {
            st.setFillForegroundColor(fill);
            st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        XSSFFont f = wb.createFont();
        f.setBold(bold);
        f.setFontHeightInPoints((short) size);
        if (colour != null) f.setColor(colour.getIndex());
        st.setFont(f);
        st.setWrapText(wrap);
        st.setVerticalAlignment(VerticalAlignment.TOP);
        return st;
    }

    private static void border(CellStyle st) {
        st.setBorderBottom(BorderStyle.THIN);
        st.setBorderTop(BorderStyle.THIN);
        st.setBorderLeft(BorderStyle.THIN);
        st.setBorderRight(BorderStyle.THIN);
        short grey = IndexedColors.GREY_25_PERCENT.getIndex();
        st.setBottomBorderColor(grey);
        st.setTopBorderColor(grey);
        st.setLeftBorderColor(grey);
        st.setRightBorderColor(grey);
    }
}
