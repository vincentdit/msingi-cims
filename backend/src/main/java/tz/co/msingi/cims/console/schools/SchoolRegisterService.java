package tz.co.msingi.cims.console.schools;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * b440: the national schools register on the Msingi platform. Schools come from NECTA's published lists (the centre numbers of the
 * schools that sit PSLE and CSEE), from other lists Msingi loads as a CSV (PO-RALG's registered schools, BEST), or by hand. A school
 * is matched on its NECTA centre number; a list never removes a school or blanks what another list gave. Only the school's name and
 * place are kept, never candidates or results. A school that becomes a Msingi customer is linked to its CIMS institution.
 */
@Service
@RequiredArgsConstructor
public class SchoolRegisterService {

    /** A primary school's centre number (PS0101049) or a secondary school's (S0101). P0101 alone is a private candidates' centre, not a school. */
    static final Pattern PRIMARY_CENTRE = Pattern.compile("PS\\d{7}");
    static final Pattern SECONDARY_CENTRE = Pattern.compile("S\\d{4}");
    static final List<String> LEVELS = List.of("PRE_PRIMARY", "PRIMARY", "SECONDARY", "ADVANCED");

    private final JdbcTemplate jdbc;
    private final PlatformAuditService audit;

    public record SchoolView(Long id, String centreNumber, String name, String level, String ownership, String registrationNo, String region,
                             String district, String ward, String source, Integer sourceYear, OffsetDateTime lastSeenAt, Long tenantId,
                             String tenantCode, String notes) {
    }

    public record SchoolPage(List<SchoolView> content, long totalElements, int page, int size) {
    }

    public record Count(String key, long schools) {
    }

    public record Summary(long schools, long customers, List<Count> byLevel, List<Count> byOwnership, List<Count> byRegion, List<Count> bySource) {
    }

    /** One school as a list gives it. Blank fields leave what the register already has. */
    public record Row(String centreNumber, String name, String level, String ownership, String registrationNo, String region, String district,
                      String ward) {
    }

    public record SchoolInput(String centreNumber, String name, String level, String ownership, String registrationNo, String region,
                              String district, String ward, String notes) {
    }

    public record Imported(String source, Integer year, int read, int added, int updated, int unchanged, List<String> skipped) {
    }

    // ---------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    public SchoolPage page(String q, String level, String region, String district, String ownership, Boolean customer, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200), p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" where true");
        List<Object> args = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" and (lower(s.name) like ? or lower(coalesce(s.centre_number, '')) like ? or lower(coalesce(s.registration_no, '')) like ?)");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (level != null && !level.isBlank()) { where.append(" and s.level = ?"); args.add(level); }
        if (region != null && !region.isBlank()) { where.append(" and upper(s.region) = upper(?)"); args.add(region.trim()); }
        if (district != null && !district.isBlank()) { where.append(" and upper(s.district) = upper(?)"); args.add(district.trim()); }
        if (ownership != null && !ownership.isBlank()) {
            if ("UNKNOWN".equals(ownership)) where.append(" and s.ownership is null");
            else { where.append(" and s.ownership = ?"); args.add(ownership); }
        }
        if (customer != null) where.append(customer ? " and s.tenant_id is not null" : " and s.tenant_id is null");
        Long total = jdbc.queryForObject("select count(*) from schools s" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add((long) p * s);
        List<SchoolView> rows = jdbc.query("select s.*, t.code as tenant_code from schools s left join tenants t on t.id = s.tenant_id" + where
                + " order by s.region nulls last, s.district nulls last, s.name limit ? offset ?", SchoolRegisterService::view, pageArgs.toArray());
        return new SchoolPage(rows, total == null ? 0 : total, p, s);
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        Long all = jdbc.queryForObject("select count(*) from schools", Long.class);
        Long customers = jdbc.queryForObject("select count(*) from schools where tenant_id is not null", Long.class);
        return new Summary(all == null ? 0 : all, customers == null ? 0 : customers,
                counts("select level as k, count(*) as n from schools group by 1 order by 1"),
                counts("select coalesce(ownership, 'UNKNOWN') as k, count(*) as n from schools group by 1 order by 1"),
                counts("select coalesce(region, '(no region)') as k, count(*) as n from schools group by 1 order by 1"),
                counts("select source || coalesce(' ' || source_year, '') as k, count(*) as n from schools group by 1 order by 1"));
    }

    @Transactional(readOnly = true)
    public SchoolView get(Long id) {
        List<SchoolView> r = jdbc.query("select s.*, t.code as tenant_code from schools s left join tenants t on t.id = s.tenant_id where s.id = ?",
                SchoolRegisterService::view, id);
        if (r.isEmpty()) throw new NotFoundException("School not found in the register");
        return r.get(0);
    }

    /** The school linked to an institution, if any. */
    @Transactional(readOnly = true)
    public SchoolView ofTenant(Long tenantId) {
        List<SchoolView> r = jdbc.query("select s.*, t.code as tenant_code from schools s left join tenants t on t.id = s.tenant_id where s.tenant_id = ?",
                SchoolRegisterService::view, tenantId);
        return r.isEmpty() ? null : r.get(0);
    }

    // ---------------------------------------------------------------- by hand

    @Transactional
    public SchoolView save(Long id, SchoolInput in) {
        String name = clean(in.name());
        if (name == null) throw new BusinessRuleException("NAME_REQUIRED", "Give the school's name.");
        String centre = centre(in.centreNumber());
        String level = level(in.level(), centre);
        if (level == null) throw new BusinessRuleException("LEVEL_REQUIRED", "Choose the school's level: pre-primary, primary, secondary or advanced.");
        String ownership = ownership(in.ownership());
        if (centre != null) {
            Long other = jdbc.query("select id from schools where upper(centre_number) = ? and id <> coalesce(?, -1)", rs -> rs.next() ? rs.getLong(1) : null, centre, id);
            if (other != null) throw new BusinessRuleException("CENTRE_TAKEN", "The centre number " + centre + " is already in the register.");
        }
        Long sid = id;
        if (id == null) {
            sid = jdbc.queryForObject("""
                    insert into schools (centre_number, name, level, ownership, registration_no, region, district, ward, source, notes)
                    values (?, ?, ?, ?, ?, ?, ?, ?, 'MSINGI', ?) returning id""", Long.class,
                    centre, name, level, ownership, clean(in.registrationNo()), place(in.region()), place(in.district()), place(in.ward()), clean(in.notes()));
            audit.record("SCHOOL_ADDED", null, "School", sid, Map.of("name", name, "centre", centre == null ? "-" : centre));
        } else {
            get(id);
            jdbc.update("""
                    update schools set centre_number = ?, name = ?, level = ?, ownership = ?, registration_no = ?, region = ?, district = ?, ward = ?,
                           notes = ?, updated_at = now() where id = ?""",
                    centre, name, level, ownership, clean(in.registrationNo()), place(in.region()), place(in.district()), place(in.ward()), clean(in.notes()), id);
            audit.record("SCHOOL_CHANGED", null, "School", id, Map.of("name", name));
        }
        return get(sid);
    }

    /** Links a school to the CIMS institution that runs it (one each way). */
    @Transactional
    public SchoolView link(Long schoolId, Long tenantId) {
        SchoolView s = get(schoolId);
        if (tenantId == null) {
            jdbc.update("update schools set tenant_id = null, updated_at = now() where id = ?", schoolId);
            audit.record("SCHOOL_UNLINKED", s.tenantId(), "School", schoolId, Map.of("name", s.name()));
            return get(schoolId);
        }
        if (s.tenantId() != null && !s.tenantId().equals(tenantId)) {
            throw new BusinessRuleException("SCHOOL_LINKED", s.name() + " is already linked to " + s.tenantCode() + ".");
        }
        Long other = jdbc.query("select id from schools where tenant_id = ? and id <> ?", rs -> rs.next() ? rs.getLong(1) : null, tenantId, schoolId);
        if (other != null) throw new BusinessRuleException("INSTITUTION_LINKED", "That institution is already linked to another school in the register.");
        jdbc.update("update schools set tenant_id = ?, updated_at = now() where id = ?", tenantId, schoolId);
        audit.record("SCHOOL_LINKED", tenantId, "School", schoolId, Map.of("name", s.name()));
        return get(schoolId);
    }

    // ---------------------------------------------------------------- lists

    /**
     * Brings a list into the register: a school with a centre number is matched on it, one without on its name and district.
     * New schools are added; known ones get what the list gives (a blank field leaves the register's); none is removed.
     */
    @Transactional
    public Imported importRows(String source, Integer year, String defaultLevel, List<Row> rows) {
        String src = clean(source) == null ? "LIST" : clean(source).toUpperCase(Locale.ROOT);
        if (src.length() > 40) src = src.substring(0, 40);
        int added = 0, updated = 0, unchanged = 0, n = 0;
        List<String> skipped = new ArrayList<>();
        for (Row r : rows) {
            n++;
            String name = clean(r.name());
            String centre = centre(r.centreNumber());
            String rawCentre = clean(r.centreNumber());
            if (name == null) { skip(skipped, n, "no school name"); continue; }
            if (rawCentre != null && centre == null) { skip(skipped, n, name + ": " + rawCentre + " is not a school's centre number"); continue; }
            // the row's own level, else what its centre number says (PS primary, S secondary), else the level chosen for the list
            String level = level(r.level(), centre);
            if (level == null) level = level(defaultLevel, null);
            if (level == null) { skip(skipped, n, name + ": no level"); continue; }
            String ownership = ownership(r.ownership());
            String region = place(r.region()), district = place(r.district()), ward = place(r.ward()), reg = clean(r.registrationNo());
            Map<String, Object> known = centre != null
                    ? first("select * from schools where upper(centre_number) = ?", centre)
                    : first("select * from schools where centre_number is null and lower(name) = lower(?) and coalesce(upper(district), '') = coalesce(upper(?), '') and level = ?",
                    name, district, level);
            if (known == null) {
                jdbc.update("""
                        insert into schools (centre_number, name, level, ownership, registration_no, region, district, ward, source, source_year)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", centre, name, level, ownership, reg, region, district, ward, src, year);
                added++;
                continue;
            }
            boolean same = name.equals(known.get("name")) && eq(level, known.get("level"))
                    && keeps(ownership, known.get("ownership")) && keeps(reg, known.get("registration_no")) && keeps(region, known.get("region"))
                    && keeps(district, known.get("district")) && keeps(ward, known.get("ward"));
            jdbc.update("""
                    update schools set name = ?, level = ?, ownership = coalesce(?, ownership), registration_no = coalesce(?, registration_no),
                           region = coalesce(?, region), district = coalesce(?, district), ward = coalesce(?, ward), last_seen_at = now(),
                           source_year = greatest(coalesce(source_year, 0), coalesce(?, 0)), updated_at = case when ? then updated_at else now() end
                    where id = ?""", name, level, ownership, reg, region, district, ward, year, same, ((Number) known.get("id")).longValue());
            if (same) unchanged++;
            else updated++;
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("source", src);
        d.put("year", year == null ? "-" : year);
        d.put("read", n);
        d.put("added", added);
        d.put("updated", updated);
        d.put("skipped", skipped.size());
        audit.record("SCHOOLS_IMPORTED", null, "School", null, d);
        return new Imported(src, year, n, added, updated, unchanged, skipped.size() > 50 ? skipped.subList(0, 50) : skipped);
    }

    /**
     * A CSV with a header row; the columns are found by name: centre number (centre, centre_number, centre no, code), name (school,
     * school name), level, ownership, registration number (registration_no, reg no), region, district (council), ward.
     */
    public Imported importCsv(InputStream in, String source, Integer year, String defaultLevel) throws IOException {
        List<Row> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String header = r.readLine();
            if (header == null) throw new BusinessRuleException("EMPTY_FILE", "The file is empty.");
            if (header.startsWith("\uFEFF")) header = header.substring(1);
            char sep = header.chars().filter(c -> c == ';').count() > header.chars().filter(c -> c == ',').count() ? ';' : ',';
            List<String> cols = split(header, sep).stream().map(c -> c.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "")).toList();
            int centre = find(cols, "centrenumber", "centreno", "centre", "centernumber", "centerno", "center", "necta", "code");
            int name = find(cols, "schoolname", "name", "school", "jinalashule", "jina");
            if (name < 0) throw new BusinessRuleException("NO_NAME_COLUMN", "The file has no column for the school's name (name, school or school name).");
            int level = find(cols, "level", "schoollevel", "ngazi");
            int owner = find(cols, "ownership", "owner", "umiliki");
            int reg = find(cols, "registrationno", "registrationnumber", "regno", "registration", "usajili");
            int region = find(cols, "region", "mkoa");
            int district = find(cols, "district", "council", "lga", "wilaya", "halmashauri");
            int ward = find(cols, "ward", "kata");
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                List<String> v = split(line, sep);
                rows.add(new Row(at(v, centre), at(v, name), at(v, level), at(v, owner), at(v, reg), at(v, region), at(v, district), at(v, ward)));
            }
        }
        if (rows.isEmpty()) throw new BusinessRuleException("EMPTY_FILE", "The file has no schools under its header row.");
        return importRows(source, year, defaultLevel, rows);
    }

    // ---------------------------------------------------------------- helpers

    private List<Count> counts(String sql) {
        return jdbc.query(sql, (rs, i) -> new Count(rs.getString("k"), rs.getLong("n")));
    }

    private Map<String, Object> first(String sql, Object... args) {
        List<Map<String, Object>> r = jdbc.queryForList(sql + " limit 1", args);
        return r.isEmpty() ? null : r.get(0);
    }

    private static void skip(List<String> skipped, int n, String why) {
        skipped.add("Row " + n + ": " + why);
    }

    private static boolean eq(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    /** The list's value would leave the register as it is (blank keeps the register's). */
    private static boolean keeps(String fromList, Object inRegister) {
        return fromList == null || fromList.equals(inRegister);
    }

    /** A school's NECTA centre number in capitals, or null when blank; a value that is not one gives null too (the caller tells which). */
    static String centre(String raw) {
        String c = clean(raw);
        if (c == null) return null;
        c = c.toUpperCase(Locale.ROOT).replaceAll("[\\s/-]", "");
        return PRIMARY_CENTRE.matcher(c).matches() || SECONDARY_CENTRE.matcher(c).matches() ? c : null;
    }

    static String level(String raw, String centre) {
        String l = clean(raw);
        if (l != null) {
            String u = l.toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
            if (u.startsWith("PRE") || u.contains("AWALI") || u.contains("NURSERY") || u.contains("KINDERGARTEN")) return "PRE_PRIMARY";
            if (u.startsWith("PRIMARY") || u.equals("MSINGI") || u.equals("PSLE") || u.equals("SFNA")) return "PRIMARY";
            if (u.startsWith("ADVANCED") || u.equals("A_LEVEL") || u.equals("ACSEE")) return "ADVANCED";
            if (u.startsWith("SECONDARY") || u.equals("SEKONDARI") || u.equals("O_LEVEL") || u.equals("CSEE") || u.equals("FTNA")) return "SECONDARY";
            if (LEVELS.contains(u)) return u;
        }
        if (centre != null) return centre.startsWith("PS") ? "PRIMARY" : "SECONDARY";
        return null;
    }

    static String ownership(String raw) {
        String o = clean(raw);
        if (o == null) return null;
        String u = o.toUpperCase(Locale.ROOT);
        if (u.startsWith("GOV") || u.startsWith("SERIKALI") || u.equals("PUBLIC") || u.equals("G")) return "GOVERNMENT";
        if (u.startsWith("NON") || u.startsWith("PRIVATE") || u.startsWith("BINAFSI") || u.contains("ISIYO") || u.equals("NG") || u.equals("P")) return "NON_GOVERNMENT";
        return null;
    }

    private static String place(String raw) {
        String p = clean(raw);
        return p == null ? null : p.toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    static String clean(String s) {
        if (s == null) return null;
        String t = s.replace('\u00A0', ' ').strip().replaceAll("\\s+", " ");
        return t.isEmpty() ? null : t;
    }

    private static int find(List<String> cols, String... names) {
        for (String n : names) {
            int i = cols.indexOf(n);
            if (i >= 0) return i;
        }
        return -1;
    }

    private static String at(List<String> v, int i) {
        return i >= 0 && i < v.size() ? v.get(i) : null;
    }

    /** One CSV line, with quoted fields ("a, b" and "" for a quote). */
    static List<String> split(String line, char sep) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                else if (c == '"') quoted = false;
                else cur.append(c);
            } else if (c == '"') quoted = true;
            else if (c == sep) { out.add(cur.toString()); cur.setLength(0); }
            else cur.append(c);
        }
        out.add(cur.toString());
        return out;
    }

    private static SchoolView view(ResultSet rs, int i) throws SQLException {
        return new SchoolView(rs.getLong("id"), rs.getString("centre_number"), rs.getString("name"), rs.getString("level"), rs.getString("ownership"),
                rs.getString("registration_no"), rs.getString("region"), rs.getString("district"), rs.getString("ward"), rs.getString("source"),
                (Integer) rs.getObject("source_year"), rs.getObject("last_seen_at", OffsetDateTime.class), (Long) rs.getObject("tenant_id"),
                rs.getString("tenant_code"), rs.getString("notes"));
    }
}
