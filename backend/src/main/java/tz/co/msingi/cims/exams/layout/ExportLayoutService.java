package tz.co.msingi.cims.exams.layout;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.exams.ExamAccess;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * b321: the column layout of the files a college sends to NACTVET: the results file of a result sheet and the NVA award list.
 * NACTVET has not published official templates for either, and changes what its portal asks for; the Examinations Office sets the
 * columns (which, in what order, with what heading) so the file matches what NACTVET asks for now, with no new release. With no
 * layout saved the file has CIMS's own columns.
 */
@Service
@RequiredArgsConstructor
public class ExportLayoutService {

    private final JdbcTemplate jdbc;
    private final ExamAccess access;
    private final AuditService audit;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** A value a column can carry. {@code repeats}: one column per module of the sheet, the heading a pattern with {code}. */
    public record Field(String code, String label, String heading, boolean repeats) {
    }

    public record Column(String field, String heading) {
    }

    public record Layout(String kind, String title, List<Column> columns, boolean headingBlock, String sheetName, boolean custom,
                         String updatedByName, OffsetDateTime updatedAt, List<Field> fields) {
    }

    public record LayoutRequest(List<Column> columns, Boolean headingBlock, String sheetName) {
    }

    private static Field f(String code, String label, String heading) {
        return new Field(code, label, heading, false);
    }

    private static final List<Field> PERSON = List.of(
            f("SN", "Serial number", "S/N"),
            f("VERIFICATION_NO", "NACTVET verification number", "NACTVET verification no."),
            f("NACTVET_REG_NO", "NACTVET registration number", "Registration no."),
            f("COLLEGE_REG_NO", "College registration number", "College registration no."),
            f("FORM_FOUR_INDEX", "Form Four index number (with year)", "Form IV index no."),
            f("SURNAME", "Surname", "Surname"),
            f("FIRST_NAME", "First name", "First name"),
            f("MIDDLE_NAME", "Middle name", "Middle name"),
            f("OTHER_NAMES", "First and middle names", "Other names"),
            f("FULL_NAME", "Full name", "Name"),
            f("SEX", "Sex as a letter (M, F)", "Sex"),
            f("SEX_WORD", "Sex as a word (Male, Female)", "Gender"),
            f("DATE_OF_BIRTH", "Date of birth (DD/MM/YYYY)", "Date of birth"),
            f("PROGRAMME_CODE", "Programme code (NACTVET)", "Programme code"),
            f("PROGRAMME_NAME", "Programme name", "Programme"));

    /** The kinds of file, each with the values it can carry and CIMS's own layout. */
    public enum Kind {
        NACTVET_RESULTS("NACTVET results file", concat(PERSON, List.of(
                f("NTA_LEVEL", "NTA level", "NTA level"),
                f("ACADEMIC_YEAR", "Academic year", "Academic year"),
                f("SEMESTER", "Semester", "Semester"),
                f("YEAR_OF_STUDY", "Year of study", "Year of study"),
                new Field("MODULE_GRADES", "Each module's grade (one column per module)", "{code}", true),
                new Field("MODULE_MARKS", "Each module's total mark (one column per module)", "{code} total", true),
                f("CREDITS", "Credits registered", "Credits"),
                f("GPA", "GPA", "GPA"),
                f("REMARK", "Remark (the semester decision)", "Remark"),
                f("BLANK", "An empty column (with a heading)", ""))),
                List.of("SN", "VERIFICATION_NO", "NACTVET_REG_NO", "SURNAME", "OTHER_NAMES", "SEX", "MODULE_GRADES", "CREDITS", "GPA", "REMARK")),
        NVA_AWARD("NVA award list", concat(PERSON, List.of(
                f("AWARD", "Award", "Award"),
                f("UNITS_COMPETENT", "Units competent", "Units competent"),
                f("UNITS_REGISTERED", "Units registered", "Units registered"),
                f("ELIGIBLE", "Eligible for the award (Yes, No)", "Eligible for the award"),
                f("OUTSTANDING", "Units still outstanding", "Outstanding"),
                f("BLANK", "An empty column (with a heading)", ""))),
                List.of("SN", "COLLEGE_REG_NO", "FULL_NAME", "SEX", "UNITS_COMPETENT", "UNITS_REGISTERED", "ELIGIBLE", "OUTSTANDING"));

        public final String title;
        public final List<Field> fields;
        public final List<String> defaults;

        Kind(String title, List<Field> fields, List<String> defaults) {
            this.title = title;
            this.fields = fields;
            this.defaults = defaults;
        }

        public Field field(String code) {
            return fields.stream().filter(x -> x.code().equals(code)).findFirst().orElse(null);
        }
    }

    private static List<Field> concat(List<Field> a, List<Field> b) {
        List<Field> out = new ArrayList<>(a);
        out.addAll(b);
        return List.copyOf(out);
    }

    public static Kind kind(String raw) {
        try {
            return Kind.valueOf(raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("UNKNOWN_LAYOUT", "No such file: choose the NACTVET results file or the NVA award list");
        }
    }

    /** The layout in force: the college's own, else CIMS's (no access check: used when building the files). */
    @Transactional(readOnly = true)
    public Layout current(Kind k) {
        List<Map<String, Object>> rows = jdbc.queryForList("select columns::text as columns, heading_block, sheet_name, updated_by_name, updated_at "
                + "from export_layouts where kind = ?", k.name());
        if (rows.isEmpty()) {
            List<Column> cols = k.defaults.stream().map(c -> new Column(c, k.field(c).heading())).toList();
            return new Layout(k.name(), k.title, cols, true, null, false, null, null, k.fields);
        }
        Map<String, Object> r = rows.get(0);
        List<Column> cols = JSON.readValue((String) r.get("columns"), new TypeReference<List<Column>>() { });
        Object at = r.get("updated_at");
        OffsetDateTime when = at instanceof java.sql.Timestamp ts ? ts.toInstant().atOffset(java.time.ZoneOffset.UTC)
                : at instanceof OffsetDateTime o ? o : null;
        return new Layout(k.name(), k.title, cols, Boolean.TRUE.equals(r.get("heading_block")), (String) r.get("sheet_name"), true,
                (String) r.get("updated_by_name"), when, k.fields);
    }

    @Transactional(readOnly = true)
    public Layout get(String kind) {
        access.require("see the NACTVET file layouts", ExamAccess.EXAMS_OFFICE);
        return current(kind(kind));
    }

    @Transactional
    public Layout save(String kind, LayoutRequest req) {
        access.require("set the NACTVET file layouts", ExamAccess.EXAMS_OFFICE);
        Kind k = kind(kind);
        List<Column> clean = check(k, req.columns());
        String sheet = req.sheetName() == null || req.sheetName().isBlank() ? null : req.sheetName().trim().replaceAll("[\\\\/?*\\[\\]:]", " ");
        if (sheet != null && sheet.length() > 31) throw new BusinessRuleException("SHEET_NAME_TOO_LONG", "Sheet name: at most 31 characters (Excel's limit)");
        String cols = JSON.writeValueAsString(clean);
        boolean block = req.headingBlock() == null || req.headingBlock();
        int n = jdbc.update("update export_layouts set columns = ?::jsonb, heading_block = ?, sheet_name = ?, updated_by_name = ?, updated_at = now() where kind = ?",
                cols, block, sheet, CurrentUser.name(), k.name());
        if (n == 0) {
            jdbc.update("insert into export_layouts (tenant_id, kind, columns, heading_block, sheet_name, updated_by_name) values (cims_current_tenant(), ?, ?::jsonb, ?, ?, ?)",
                    k.name(), cols, block, sheet, CurrentUser.name());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("file", k.title);
        details.put("columns", clean.stream().map(Column::field).toList());
        audit.record("EXPORT_LAYOUT_SAVED", "ExportLayout", null, details);
        return current(k);
    }

    @Transactional
    public Layout reset(String kind) {
        access.require("set the NACTVET file layouts", ExamAccess.EXAMS_OFFICE);
        Kind k = kind(kind);
        jdbc.update("delete from export_layouts where kind = ?", k.name());
        audit.record("EXPORT_LAYOUT_RESET", "ExportLayout", null, Map.<String, Object>of("file", k.title));
        return current(k);
    }

    /** The columns as saved: known values, each once (empty columns may repeat), headings tidied, and someone to identify each row. */
    static List<Column> check(Kind k, List<Column> in) {
        if (in == null || in.isEmpty()) throw new BusinessRuleException("NO_COLUMNS", "Choose at least one column");
        if (in.size() > 60) throw new BusinessRuleException("TOO_MANY_COLUMNS", "At most 60 columns");
        Set<String> seen = new HashSet<>();
        List<Column> out = new ArrayList<>();
        for (Column c : in) {
            Field f = c == null || c.field() == null ? null : k.field(c.field().trim().toUpperCase(java.util.Locale.ROOT));
            if (f == null) throw new BusinessRuleException("UNKNOWN_FIELD", "Unknown column: " + (c == null ? "" : c.field()));
            if (!f.code().equals("BLANK") && !seen.add(f.code())) throw new BusinessRuleException("FIELD_TWICE", f.label() + " is chosen twice");
            String h = c.heading() == null ? "" : c.heading().replaceAll("\\s+", " ").trim();
            if (h.isEmpty() && !f.code().equals("BLANK")) h = f.heading();
            if (h.length() > 80) throw new BusinessRuleException("HEADING_TOO_LONG", "Heading of \"" + f.label() + "\": at most 80 characters");
            if (f.repeats() && !h.contains("{code}")) {
                throw new BusinessRuleException("HEADING_NEEDS_CODE", "The heading of \"" + f.label() + "\" must contain {code}, which becomes each module's code");
            }
            out.add(new Column(f.code(), h));
        }
        if (seen.stream().noneMatch(Set.of("NACTVET_REG_NO", "COLLEGE_REG_NO", "VERIFICATION_NO", "FORM_FOUR_INDEX")::contains)) {
            throw new BusinessRuleException("NO_IDENTITY", "Include a registration number, the NACTVET verification number or the Form Four index number, so NACTVET can tell whose row it is");
        }
        return out;
    }
}
