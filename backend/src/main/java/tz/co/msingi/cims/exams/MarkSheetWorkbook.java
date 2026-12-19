package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.exams.ExamDtos.ScoreEntry;
import tz.co.msingi.cims.exams.ExamDtos.UploadError;
import tz.co.msingi.cims.exams.ExamDtos.UploadResult;
import tz.co.msingi.cims.exams.ExamRepositories.AssessmentScoreRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.registry.Student;
import tz.co.msingi.cims.registry.semester.ModuleRegistration;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The marks workbook of a module offering (FR-EXM-02): the Excel template with the class list and one column per assessment item,
 * and reading a filled one back, every row checked before anything is saved. Taken out of {@link OfferingService} in b410
 * (review R-10); the marks rules (windows, stages, clearance, eligibility) stay there and are used from here.
 */
@Service
@RequiredArgsConstructor
public class MarkSheetWorkbook {

    private final OfferingService offerings;
    private final ExamRegistrationQueries registrations;
    private final AssessmentScoreRepository scores;
    private final AuditService audit;

    /** An Excel sheet with the class list and one column per assessment item; a hidden sheet identifies the module and items. */
    @Transactional(readOnly = true)
    public byte[] template(Long id) {
        ModuleOffering o = offerings.require(id);
        offerings.requireRead(o);
        List<ModuleRegistration> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), OfferingService.APPROVED);
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(s -> OfferingService.key(s.getComponent().getId(), s.getModuleRegistrationId()), Function.identity()));
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(safeSheetName(o.getModule().getCode() + " marks"));
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Row h = sh.createRow(0);
            String[] fixed = {"Registration no.", "Name", "Programme"};
            for (int i = 0; i < fixed.length; i++) cell(h, i, fixed[i], head);
            for (int i = 0; i < o.getComponents().size(); i++) {
                AssessmentComponent c = o.getComponents().get(i);
                cell(h, 3 + i, c.getName() + " (" + c.getCategory() + ", out of " + Grading.plain(c.getMaxScore()) + ")", head);
            }
            int r = 1;
            for (ModuleRegistration m : regs) {
                Row row = sh.createRow(r++);
                Student s = m.getRegistration().getStudent();
                row.createCell(0).setCellValue(s.getRegistrationNo());
                row.createCell(1).setCellValue(s.fullName());
                row.createCell(2).setCellValue(s.getProgramme().label());
                for (int i = 0; i < o.getComponents().size(); i++) {
                    AssessmentScore sc = current.get(OfferingService.key(o.getComponents().get(i).getId(), m.getId()));
                    if (sc == null) continue;
                    if (sc.isAbsent()) row.createCell(3 + i).setCellValue("ABS");
                    else row.createCell(3 + i).setCellValue(sc.getScore().doubleValue());
                }
            }
            sh.createFreezePane(3, 1);
            sh.setColumnWidth(0, 24 * 256);
            sh.setColumnWidth(1, 32 * 256);
            sh.setColumnWidth(2, 12 * 256);
            for (int i = 0; i < o.getComponents().size(); i++) sh.setColumnWidth(3 + i, 26 * 256);
            Row note = sh.createRow(r + 1);
            note.createCell(0).setCellValue("Enter marks out of the number shown. Type ABS for absent. Leave a cell empty to keep it unchanged.");
            Sheet meta = wb.createSheet(OfferingService.TEMPLATE_SHEET);
            Row m0 = meta.createRow(0);
            m0.createCell(0).setCellValue("offering");
            m0.createCell(1).setCellValue(o.getId());
            Row m1 = meta.createRow(1);
            m1.createCell(0).setCellValue("components");
            for (int i = 0; i < o.getComponents().size(); i++) m1.createCell(1 + i).setCellValue(o.getComponents().get(i).getId());
            wb.setSheetVisibility(wb.getSheetIndex(meta), SheetVisibility.VERY_HIDDEN);
            tz.co.msingi.cims.common.ProgrammeCodes.scrub(wb);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the marks template", e);
        }
    }

    /** Reads a filled template. All rows are checked first; nothing is saved unless the whole file is valid. */
    @Transactional
    public UploadResult upload(Long id, byte[] file) {
        ModuleOffering o = offerings.require(id);
        Map<Long, Boolean> eligibleNow = offerings.eligibleByRegistration(o);
        offerings.requireLecturer(o);
        OfferingService.requireApprovedPlan(o);
        List<UploadError> errors = new ArrayList<>();
        List<ScoreEntry> entries = new ArrayList<>();
        Map<String, ModuleRegistration> byRegNo = registrations.students(o.getSemester().getId(), o.getModule().getId(), OfferingService.APPROVED).stream()
                .collect(Collectors.toMap(m -> m.getRegistration().getStudent().getRegistrationNo().toUpperCase(), Function.identity()));
        Map<Long, AssessmentComponent> comps = o.getComponents().stream().collect(Collectors.toMap(AssessmentComponent::getId, Function.identity()));
        OfferingService.Window w = OfferingService.window(o.getSemester());
        Map<String, AssessmentScore> stored = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(s -> OfferingService.key(s.getComponent().getId(), s.getModuleRegistrationId()), Function.identity()));
        boolean hasCa = o.getComponents().stream().anyMatch(c -> c.getCategory() == AssessmentComponent.Category.CA);
        Map<Long, List<String>> notCleared = o.getCaClosedAt() == null ? Map.of() : offerings.clearance(o);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(file))) {
            Sheet meta = wb.getSheet(OfferingService.TEMPLATE_SHEET);
            if (meta == null || meta.getRow(0) == null || (long) meta.getRow(0).getCell(1).getNumericCellValue() != o.getId()) {
                throw new BusinessRuleException("WRONG_TEMPLATE", "This is not the marks template of " + o.getModule().getCode()
                        + " " + o.getSemester().getName() + ". Download the template from this page and fill it in.");
            }
            Row ids = meta.getRow(1);
            List<Long> columns = new ArrayList<>();
            for (int i = 1; i < ids.getLastCellNum(); i++) columns.add((long) ids.getCell(i).getNumericCellValue());
            for (Long cid : columns) {
                if (!comps.containsKey(cid)) throw new BusinessRuleException("PLAN_CHANGED", "The assessment plan changed after this template was downloaded. Download it again.");
            }
            Sheet sh = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            Set<String> seen = new HashSet<>();
            for (int r = 1; r <= sh.getLastRowNum(); r++) {
                Row row = sh.getRow(r);
                if (row == null) continue;
                String regNo = fmt.formatCellValue(row.getCell(0)).trim();
                if (regNo.isEmpty() || regNo.startsWith("Enter marks")) continue;
                ModuleRegistration m = byRegNo.get(regNo.toUpperCase());
                if (m == null) {
                    errors.add(new UploadError(r + 1, regNo + " is not registered for " + o.getModule().getCode()));
                    continue;
                }
                if (!seen.add(regNo.toUpperCase())) {
                    errors.add(new UploadError(r + 1, regNo + " appears more than once"));
                    continue;
                }
                for (int i = 0; i < columns.size(); i++) {
                    AssessmentComponent c = comps.get(columns.get(i));
                    Cell cell = row.getCell(3 + i);
                    if (cell == null || cell.getCellType() == CellType.BLANK) continue;
                    String text = fmt.formatCellValue(cell).trim();
                    if (text.isEmpty()) continue;
                    boolean absent = text.equalsIgnoreCase("ABS") || text.equalsIgnoreCase("AB") || text.equalsIgnoreCase("ABSENT");
                    BigDecimal score = null;
                    if (!absent) {
                        try {
                            score = cell.getCellType() == CellType.NUMERIC ? BigDecimal.valueOf(cell.getNumericCellValue()) : new BigDecimal(text);
                        } catch (NumberFormatException ex) {
                            errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": \"" + text + "\" is not a mark (use a number or ABS)"));
                            continue;
                        }
                        score = score.setScale(2, RoundingMode.HALF_UP);
                    }
                    if (!OfferingService.changes(stored.get(OfferingService.key(c.getId(), m.getId())), new ScoreEntry(m.getId(), c.getId(), score, absent))) continue;
                    try {
                        OfferingService.checkWindow(w, c);
                        OfferingService.checkStage(o, c, hasCa);
                        OfferingService.checkScore(c, score, absent);
                    } catch (BusinessRuleException ex) {
                        errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": " + ex.getMessage()));
                        continue;
                    }
                    List<String> why = notCleared.get(m.getId());
                    if (c.getCategory() == AssessmentComponent.Category.SE && why != null && !why.isEmpty()) {
                        errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": not cleared for the semester examination ("
                                + String.join("; ", why) + "): leave it blank"));
                        continue;
                    }
                    if (c.getCategory() == AssessmentComponent.Category.SE && score != null && Boolean.FALSE.equals(eligibleNow.get(m.getId()))) {
                        errors.add(new UploadError(r + 1, regNo + ", " + c.getName() + ": not eligible to sit the examination (leave blank or ABS)"));
                        continue;
                    }
                    entries.add(new ScoreEntry(m.getId(), c.getId(), score, absent));
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BusinessRuleException b) throw b;
            throw new BusinessRuleException("UNREADABLE_FILE", "The file could not be read as an Excel workbook (.xlsx).");
        }
        if (!errors.isEmpty()) return new UploadResult(0, errors);
        if (!entries.isEmpty()) offerings.saveScores(id, entries);
        audit.record("MARKS_UPLOADED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "entries", entries.size()));
        return new UploadResult(entries.size(), List.of());
    }

    private static void cell(Row r, int i, String v, CellStyle style) {
        Cell c = r.createCell(i);
        c.setCellValue(v);
        c.setCellStyle(style);
    }

    private static String safeSheetName(String s) {
        String clean = s.replaceAll("[\\\\/*?:\\[\\]]", " ");
        return clean.length() > 31 ? clean.substring(0, 31) : clean;
    }
}
