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
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * b440: the national schools register on the Msingi platform. Schools come from the Ministry of Education's School Accreditation System
 * (SaS: the registration number EM.19566, the registered name, the place), from NECTA's lists (the centre number PS1604098 of a school
 * that sits PSLE, S0101 for CSEE; ZP/ZS for Zanzibar's examinations), as a CSV, or by hand. b441: a school keeps both names and both
 * numbers, the other names it is known by, and how sure the tie between its centre number and its registration number is, because the
 * two bodies often spell a school differently (Cavendish is KAVENDISHI at the Ministry). A school is matched on its centre number, else
 * on its registration number, else on its name and district; a list never removes a school or blanks what another list gave. Only names,
 * places and registration facts are kept, never candidates or results. A school that becomes a Msingi customer is linked to its
 * CIMS institution.
 */
@Service
@RequiredArgsConstructor
public class SchoolRegisterService {

    /** A primary school's centre number (PS0101049) or a secondary school's (S0101); ZP0674 and ZS0123 are Zanzibar's. P0101 alone is a private candidates' centre. */
    static final Pattern PRIMARY_CENTRE = Pattern.compile("PS\\d{7}|ZP\\d{4}");
    static final Pattern SECONDARY_CENTRE = Pattern.compile("S\\d{4}|ZS\\d{4}");
    static final List<String> LEVELS = List.of("PRE_PRIMARY", "PRIMARY", "SECONDARY", "ADVANCED");
    static final List<String> MATCHES = List.of("CONFIRMED", "LIKELY", "NAME_ONLY");

    private final JdbcTemplate jdbc;
    private final PlatformAuditService audit;
    private final tz.co.msingi.cims.reference.TzPlaceService places;

    public record SchoolView(Long id, String centreNumber, String name, String registeredName, String otherNames, String level,
                             String category, String ownership, String ownerType, String registrationNo, String region, String district,
                             String ward, String street, String accommodation, LocalDate registeredOn, String sasId, String centreMatch,
                             String source, Integer sourceYear, OffsetDateTime lastSeenAt, Long tenantId, String tenantCode, String notes) {
    }

    public record SchoolPage(List<SchoolView> content, long totalElements, int page, int size) {
    }

    public record Count(String key, long schools) {
    }

    public record Summary(long schools, long customers, long withBoth, List<Count> byLevel, List<Count> byOwnership, List<Count> byRegion,
                          List<Count> bySource, List<Count> byMatch) {
    }

    /** One school as a list gives it. Blank fields leave what the register already has. */
    public record Row(String centreNumber, String name, String registeredName, String otherNames, String level, String category,
                      String ownership, String ownerType, String registrationNo, String region, String district, String ward, String street,
                      String accommodation, String registeredOn, String sasId, String centreMatch, String source) {
        /** The b440 shape: centre, name, level, ownership, registration number and place. */
        public Row(String centreNumber, String name, String level, String ownership, String registrationNo, String region, String district,
                   String ward) {
            this(centreNumber, name, null, null, level, null, ownership, null, registrationNo, region, district, ward, null, null, null, null,
                    null, null);
        }
    }

    public record SchoolInput(String centreNumber, String name, String registeredName, String otherNames, String level, String category,
                              String ownership, String ownerType, String registrationNo, String region, String district, String ward,
                              String street, String accommodation, LocalDate registeredOn, String centreMatch, String notes) {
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
            where.append(" and (lower(s.name) like ? or lower(coalesce(s.registered_name, '')) like ? or lower(coalesce(s.other_names, '')) like ?"
                    + " or lower(coalesce(s.centre_number, '')) like ? or lower(coalesce(s.registration_no, '')) like ?)");
            for (int i = 0; i < 5; i++) args.add(like);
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
        Long both = jdbc.queryForObject("select count(*) from schools where centre_number is not null and registration_no is not null", Long.class);
        return new Summary(all == null ? 0 : all, customers == null ? 0 : customers, both == null ? 0 : both,
                counts("select level as k, count(*) as n from schools group by 1 order by 1"),
                counts("select coalesce(ownership, 'UNKNOWN') as k, count(*) as n from schools group by 1 order by 1"),
                counts("select coalesce(region, '(no region)') as k, count(*) as n from schools group by 1 order by 1"),
                counts("select source || coalesce(' ' || source_year, '') as k, count(*) as n from schools group by 1 order by 1"),
                counts("select centre_match as k, count(*) as n from schools where centre_match is not null group by 1 order by 1"));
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
        String registeredName = clean(in.registeredName());
        String name = clean(in.name());
        if (name == null) name = registeredName;
        if (name == null) throw new BusinessRuleException("NAME_REQUIRED", "Give the school's name.");
        String centre = centre(in.centreNumber());
        if (clean(in.centreNumber()) != null && centre == null) {
            throw new BusinessRuleException("CENTRE_INVALID", clean(in.centreNumber()) + " is not a school's NECTA centre number (PS0101049, S0101, ZP0674).");
        }
        String level = level(in.level(), centre);
        if (level == null) throw new BusinessRuleException("LEVEL_REQUIRED", "Choose the school's level: pre-primary, primary, secondary or advanced.");
        String reg = registration(in.registrationNo());
        String match = match(in.centreMatch());
        if (centre != null) {
            Long other = jdbc.query("select id from schools where upper(centre_number) = ? and id <> coalesce(?, -1)", rs -> rs.next() ? rs.getLong(1) : null, centre, id);
            if (other != null) throw new BusinessRuleException("CENTRE_TAKEN", "The centre number " + centre + " is already in the register.");
        }
        if (reg != null) {
            Long other = jdbc.query("select id from schools where upper(registration_no) = ? and id <> coalesce(?, -1)", rs -> rs.next() ? rs.getLong(1) : null, reg, id);
            if (other != null) throw new BusinessRuleException("REGISTRATION_TAKEN", "The registration number " + reg + " is already in the register.");
        }
        if (centre == null || reg == null) match = null;   // a tie needs both numbers
        Object[] values = {centre, name, registeredName, aliases(null, in.otherNames(), name, registeredName), level, clean(in.category()),
                ownership(in.ownership()), clean(in.ownerType()), reg, place(in.region()), place(in.district()), place(in.ward()), place(in.street()),
                accommodation(in.accommodation()), in.registeredOn() == null ? null : Date.valueOf(in.registeredOn()), match, clean(in.notes())};
        Long sid = id;
        if (id == null) {
            sid = jdbc.queryForObject("""
                    insert into schools (centre_number, name, registered_name, other_names, level, category, ownership, owner_type, registration_no,
                                         region, district, ward, street, accommodation, registered_on, centre_match, notes, source)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'MSINGI') returning id""", Long.class, values);
            audit.record("SCHOOL_ADDED", null, "School", sid, Map.of("name", name, "centre", centre == null ? "-" : centre, "registration", reg == null ? "-" : reg));
        } else {
            get(id);
            Object[] withId = Arrays.copyOf(values, values.length + 1);
            withId[values.length] = id;
            jdbc.update("""
                    update schools set centre_number = ?, name = ?, registered_name = ?, other_names = ?, level = ?, category = ?, ownership = ?,
                           owner_type = ?, registration_no = ?, region = ?, district = ?, ward = ?, street = ?, accommodation = ?, registered_on = ?,
                           centre_match = ?, notes = ?, updated_at = now() where id = ?""", withId);
            audit.record("SCHOOL_CHANGED", null, "School", id, Map.of("name", name, "match", match == null ? "-" : match));
        }
        places.place(sid);   // b453: its point on the map, from the place given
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
        // b442: only a school is linked to the register; a college runs on NACTVET
        String kind = jdbc.query("select institution_type from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null, tenantId);
        if (kind == null) throw new NotFoundException("Institution not found");
        if (!"SCHOOL".equals(kind)) {
            throw new BusinessRuleException("NOT_A_SCHOOL", "That institution is a college. Make it a school on its page first.");
        }
        Long other = jdbc.query("select id from schools where tenant_id = ? and id <> ?", rs -> rs.next() ? rs.getLong(1) : null, tenantId, schoolId);
        if (other != null) throw new BusinessRuleException("INSTITUTION_LINKED", "That institution is already linked to another school in the register.");
        jdbc.update("update schools set tenant_id = ?, updated_at = now() where id = ?", tenantId, schoolId);
        audit.record("SCHOOL_LINKED", tenantId, "School", schoolId, Map.of("name", s.name()));
        return get(schoolId);
    }

    // ---------------------------------------------------------------- lists

    /** A school as the import holds it while it reads a list: what the register has, with what the list adds. */
    private static final class Rec {
        Long id;
        String centre, name, registeredName, otherNames, level, category, ownership, ownerType, reg, region, district, ward, street,
                accommodation, sasId, match, source;
        LocalDate registeredOn;
        Integer year;
        boolean changed, seen;

        String nameKey() {
            return nameKey(name, district, level);
        }

        static String nameKey(String name, String district, String level) {
            return name.toLowerCase(Locale.ROOT) + "|" + (district == null ? "" : district) + "|" + level;
        }
    }

    /**
     * Brings a list into the register: a school is matched on its centre number, else on its registration number, else (with neither)
     * on its name, district and level. New schools are added; known ones get what the list gives (a blank field leaves the register's,
     * other names are added to, and a CONFIRMED tie is never lowered); none is removed. The whole list is read against the register in
     * memory and written in batches, so a national list of 40,000 schools takes seconds.
     */
    @Transactional
    public Imported importRows(String source, Integer year, String defaultLevel, List<Row> rows) {
        String src = source(source);
        if (src == null) src = "LIST";
        Map<String, Rec> byCentre = new HashMap<>(), byReg = new HashMap<>(), byName = new HashMap<>();
        jdbc.query("select * from schools", rs -> {
            Rec r = rec(rs);
            index(r, byCentre, byReg, byName);
        });
        List<Rec> fresh = new ArrayList<>(), seenBefore = new ArrayList<>();
        int added = 0, updated = 0, unchanged = 0, n = 0;
        List<String> skipped = new ArrayList<>();
        for (Row row : rows) {
            n++;
            String registeredName = clean(row.registeredName());
            String name = clean(row.name());
            if (name == null) name = registeredName;
            String centre = centre(row.centreNumber());
            String rawCentre = clean(row.centreNumber());
            if (name == null) { skip(skipped, n, "no school name"); continue; }
            if (rawCentre != null && centre == null) { skip(skipped, n, name + ": " + rawCentre + " is not a school's centre number"); continue; }
            // the row's own level, else what its centre number says (PS primary, S secondary), else the level chosen for the list
            String level = level(row.level(), centre);
            if (level == null) level = level(defaultLevel, null);
            if (level == null) { skip(skipped, n, name + ": no level"); continue; }
            String reg = registration(row.registrationNo());
            String district = place(row.district());

            Rec r = centre != null ? byCentre.get(centre) : null;
            if (r == null && reg != null) {
                Rec byNumber = byReg.get(reg);
                // a school found by its registration number that already has another centre number is a different school
                if (byNumber != null && (centre == null || byNumber.centre == null)) r = byNumber;
            }
            if (r == null && centre == null && reg == null) r = byName.get(Rec.nameKey(name, district, level));
            if (r != null && reg != null && r.reg != null && !r.reg.equals(reg)) {
                skip(skipped, n, name + ": " + (centre != null ? centre : r.reg) + " already has the registration number " + r.reg + ", not " + reg);
                reg = null;
            }
            if (r != null && reg != null && r.reg == null && byReg.containsKey(reg) && byReg.get(reg) != r) {
                skip(skipped, n, name + ": the registration number " + reg + " is on another school (" + byReg.get(reg).name + "); tie them by hand");
                reg = null;
            }
            if (r == null && reg != null && byReg.containsKey(reg)) {
                skip(skipped, n, name + ": the registration number " + reg + " is on another school (" + byReg.get(reg).name + ") with another centre number");
                continue;
            }

            boolean isNew = r == null;
            if (isNew) {
                r = new Rec();
                r.name = name;
                r.level = level;
                r.source = source(row.source()) == null ? src : source(row.source());
                r.year = year;
                fresh.add(r);
            }
            boolean before = r.changed;
            r.changed = false;
            String oldName = r.name, oldRegistered = r.registeredName;
            if (!isNew) {
                if (!name.equalsIgnoreCase(r.name)) r.name = keep(r, r.name, name);   // the same name in capitals keeps how it is written
                r.level = keep(r, r.level, level);
                if (!r.seen) seenBefore.add(r);
            }
            r.centre = keep(r, r.centre, centre);
            if (registeredName == null || !registeredName.equalsIgnoreCase(r.registeredName)) r.registeredName = keep(r, r.registeredName, registeredName);
            r.otherNames = keep(r, r.otherNames, aliases(r.otherNames, row.otherNames(), r.name, r.registeredName,
                    oldName, oldRegistered));
            r.category = keep(r, r.category, clean(row.category()));
            r.ownership = keep(r, r.ownership, ownership(row.ownership()));
            r.ownerType = keep(r, r.ownerType, clean(row.ownerType()));
            r.reg = keep(r, r.reg, reg);
            r.region = keep(r, r.region, place(row.region()));
            r.district = keep(r, r.district, district);
            r.ward = keep(r, r.ward, place(row.ward()));
            r.street = keep(r, r.street, place(row.street()));
            r.accommodation = keep(r, r.accommodation, accommodation(row.accommodation()));
            LocalDate on = date(row.registeredOn());
            if (on != null && !on.equals(r.registeredOn)) { r.registeredOn = on; r.changed = true; }
            r.sasId = keep(r, r.sasId, clean(row.sasId()));
            String m = match(row.centreMatch());
            if (m != null && r.centre != null && r.reg != null && !"CONFIRMED".equals(r.match)) r.match = keep(r, r.match, m);
            if (year != null && (r.year == null || year > r.year)) { r.year = year; r.changed = true; }
            if (isNew) added++;
            else if (!r.seen && r.changed) updated++;
            else if (!r.seen) unchanged++;
            r.changed = r.changed || before;
            r.seen = true;
            index(r, byCentre, byReg, byName);
        }
        writeNew(fresh);
        writeSeen(seenBefore);

        Map<String, Object> d = new LinkedHashMap<>();
        d.put("source", src);
        d.put("year", year == null ? "-" : year);
        d.put("read", n);
        d.put("added", added);
        d.put("updated", updated);
        d.put("skipped", skipped.size());
        jdbc.update("update schools set place_match = null where updated_at = now() or created_at = now()");   // now() is this import's own time
        places.place(null);   // b453: put the new and changed schools on the map
        audit.record("SCHOOLS_IMPORTED", null, "School", null, d);
        return new Imported(src, year, n, added, updated, unchanged, skipped.size() > 50 ? skipped.subList(0, 50) : skipped);
    }

    private static void index(Rec r, Map<String, Rec> byCentre, Map<String, Rec> byReg, Map<String, Rec> byName) {
        if (r.centre != null) byCentre.put(r.centre, r);
        if (r.reg != null) byReg.put(r.reg, r);
        if (r.centre == null && r.reg == null) byName.putIfAbsent(r.nameKey(), r);
    }

    private static final String COLUMNS = "centre_number, name, registered_name, other_names, level, category, ownership, owner_type, registration_no,"
            + " region, district, ward, street, accommodation, registered_on, sas_id, centre_match";

    private static Object[] values(Rec r) {
        return new Object[]{r.centre, cut(r.name, 200), cut(r.registeredName, 200), cut(r.otherNames, 400), r.level, cut(r.category, 60), r.ownership,
                cut(r.ownerType, 60), cut(r.reg, 40), cut(r.region, 60), cut(r.district, 80), cut(r.ward, 80), cut(r.street, 80), r.accommodation,
                r.registeredOn == null ? null : Date.valueOf(r.registeredOn), cut(r.sasId, 20), r.match};
    }

    private void writeNew(List<Rec> fresh) {
        List<Object[]> batch = new ArrayList<>();
        for (Rec r : fresh) {
            Object[] base = values(r);
            Object[] row = Arrays.copyOf(base, base.length + 2);
            row[base.length] = cut(r.source, 40);
            row[base.length + 1] = r.year;
            batch.add(row);
        }
        for (int i = 0; i < batch.size(); i += 1000) {
            jdbc.batchUpdate("insert into schools (" + COLUMNS + ", source, source_year) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    batch.subList(i, Math.min(i + 1000, batch.size())));
        }
    }

    private void writeSeen(List<Rec> seen) {
        List<Object[]> changed = new ArrayList<>(), same = new ArrayList<>();
        for (Rec r : seen) {
            if (r.changed) {
                Object[] base = values(r);
                Object[] row = Arrays.copyOf(base, base.length + 2);
                row[base.length] = r.year;
                row[base.length + 1] = r.id;
                changed.add(row);
            } else {
                same.add(new Object[]{r.id});
            }
        }
        for (int i = 0; i < changed.size(); i += 1000) {
            jdbc.batchUpdate("""
                    update schools set centre_number = ?, name = ?, registered_name = ?, other_names = ?, level = ?, category = ?, ownership = ?,
                           owner_type = ?, registration_no = ?, region = ?, district = ?, ward = ?, street = ?, accommodation = ?, registered_on = ?,
                           sas_id = ?, centre_match = ?, source_year = ?, last_seen_at = now(), updated_at = now() where id = ?""",
                    changed.subList(i, Math.min(i + 1000, changed.size())));
        }
        for (int i = 0; i < same.size(); i += 1000) {
            jdbc.batchUpdate("update schools set last_seen_at = now() where id = ?", same.subList(i, Math.min(i + 1000, same.size())));
        }
    }

    /**
     * A CSV with a header row; the columns are found by name: centre number (centre, centre_number, centre no, code, NECTA code), name
     * (school, school name, NECTA name), registered name (Ministry name), other names (aliases), level, category, ownership, owner type,
     * registration number (registration_no, reg no), region, district (council), ward, street (village, mtaa), accommodation (day or
     * boarding, Kutwa/Bweni), registered on (registration date), SaS ID, centre match (how sure the tie is) and source.
     */
    public Imported importCsv(InputStream in, String source, Integer year, String defaultLevel) throws IOException {
        List<Row> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String header = r.readLine();
            if (header == null) throw new BusinessRuleException("EMPTY_FILE", "The file is empty.");
            if (header.startsWith("\uFEFF")) header = header.substring(1);
            char sep = header.chars().filter(c -> c == ';').count() > header.chars().filter(c -> c == ',').count() ? ';' : ',';
            List<String> cols = split(header, sep).stream().map(c -> c.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "")).toList();
            int centre = find(cols, "centrenumber", "centreno", "centre", "centernumber", "centerno", "center", "nectacode", "necta", "code", "examcode");
            int name = find(cols, "schoolname", "name", "school", "nectaname", "nectaschool", "jinalashule", "jina");
            int registeredName = find(cols, "registeredname", "ministryname", "moename", "sasname");
            if (name < 0 && registeredName < 0) {
                throw new BusinessRuleException("NO_NAME_COLUMN", "The file has no column for the school's name (name, school or school name).");
            }
            int other = find(cols, "othernames", "aliases", "alias", "alsoknownas", "majinamengine");
            int level = find(cols, "level", "schoollevel", "ngazi");
            int category = find(cols, "category", "registeredcategory", "kundi");
            int owner = find(cols, "ownership", "owner", "umiliki");
            int ownerType = find(cols, "ownertype", "aina", "ainayammiliki");
            int reg = find(cols, "registrationno", "registrationnumber", "regno", "registration", "usajili", "namba");
            int region = find(cols, "region", "mkoa");
            int district = find(cols, "district", "council", "lga", "wilaya", "halmashauri");
            int ward = find(cols, "ward", "kata");
            int street = find(cols, "street", "streetorvillage", "village", "mtaa", "kijiji");
            int accommodation = find(cols, "accommodation", "schooltype", "dayorboarding", "boarding", "kutwabweni");
            int registeredOn = find(cols, "registeredon", "registrationdate", "dateregistered", "tareheyausajili");
            int sas = find(cols, "sasid", "sas");
            int match = find(cols, "centrematch", "match", "matchbasis");
            int src = find(cols, "source", "chanzo");
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                List<String> v = split(line, sep);
                rows.add(new Row(at(v, centre), at(v, name), at(v, registeredName), at(v, other), at(v, level), at(v, category), at(v, owner),
                        at(v, ownerType), at(v, reg), at(v, region), at(v, district), at(v, ward), at(v, street), at(v, accommodation),
                        at(v, registeredOn), at(v, sas), at(v, match), at(v, src)));
            }
        }
        if (rows.isEmpty()) throw new BusinessRuleException("EMPTY_FILE", "The file has no schools under its header row.");
        return importRows(source, year, defaultLevel, rows);
    }

    // ---------------------------------------------------------------- helpers

    private List<Count> counts(String sql) {
        return jdbc.query(sql, (rs, i) -> new Count(rs.getString("k"), rs.getLong("n")));
    }

    private static void skip(List<String> skipped, int n, String why) {
        skipped.add("Row " + n + ": " + why);
    }

    /** A list's value for a field: it replaces the register's, but a blank keeps the register's. */
    private static String keep(Rec r, String now, String fromList) {
        if (fromList == null || fromList.equals(now)) return now;
        r.changed = true;
        return fromList;
    }

    private static Rec rec(ResultSet rs) throws SQLException {
        Rec r = new Rec();
        r.id = rs.getLong("id");
        r.centre = rs.getString("centre_number");
        if (r.centre != null) r.centre = r.centre.toUpperCase(Locale.ROOT);
        r.name = rs.getString("name");
        r.registeredName = rs.getString("registered_name");
        r.otherNames = rs.getString("other_names");
        r.level = rs.getString("level");
        r.category = rs.getString("category");
        r.ownership = rs.getString("ownership");
        r.ownerType = rs.getString("owner_type");
        r.reg = rs.getString("registration_no");
        if (r.reg != null) r.reg = r.reg.toUpperCase(Locale.ROOT);
        r.region = rs.getString("region");
        r.district = rs.getString("district");
        r.ward = rs.getString("ward");
        r.street = rs.getString("street");
        r.accommodation = rs.getString("accommodation");
        Date on = rs.getDate("registered_on");
        r.registeredOn = on == null ? null : on.toLocalDate();
        r.sasId = rs.getString("sas_id");
        r.match = rs.getString("centre_match");
        r.source = rs.getString("source");
        r.year = (Integer) rs.getObject("source_year");
        return r;
    }

    /** A school's NECTA centre number in capitals, or null when blank; a value that is not one gives null too (the caller tells which). */
    static String centre(String raw) {
        String c = clean(raw);
        if (c == null) return null;
        c = c.toUpperCase(Locale.ROOT).replaceAll("[\\s/-]", "");
        return PRIMARY_CENTRE.matcher(c).matches() || SECONDARY_CENTRE.matcher(c).matches() ? c : null;
    }

    /** A Ministry registration number in capitals (EM.19566, S.1234, EA.106). */
    static String registration(String raw) {
        String r = clean(raw);
        return r == null ? null : r.toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    static String level(String raw, String centre) {
        String l = clean(raw);
        if (l != null) {
            String u = l.toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
            // a school with both pre-primary and primary classes (Awali na Msingi, Pre-primary + primary) is a primary school
            boolean primaryToo = u.contains("PRIMARY") && (u.contains("+") || u.contains("_AND_")) || u.contains("MSINGI");
            if (primaryToo) return "PRIMARY";
            if (u.startsWith("PRE") || u.contains("AWALI") || u.contains("NURSERY") || u.contains("KINDERGARTEN")) return "PRE_PRIMARY";
            if (u.startsWith("PRIMARY") || u.equals("PSLE") || u.equals("SFNA")) return "PRIMARY";
            if (u.startsWith("ADVANCED") || u.equals("A_LEVEL") || u.equals("ACSEE")) return "ADVANCED";
            if (u.startsWith("SECONDARY") || u.startsWith("SEKONDARI") || u.equals("O_LEVEL") || u.equals("CSEE") || u.equals("FTNA")) return "SECONDARY";
            if (LEVELS.contains(u)) return u;
        }
        if (centre != null) return centre.startsWith("PS") || centre.startsWith("ZP") ? "PRIMARY" : "SECONDARY";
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

    /** Day (Kutwa), boarding (Bweni) or both (Kutwa na Bweni). */
    static String accommodation(String raw) {
        String a = clean(raw);
        if (a == null) return null;
        String u = a.toUpperCase(Locale.ROOT);
        boolean day = u.contains("DAY") || u.contains("KUTWA");
        boolean boarding = u.contains("BOARD") || u.contains("BWENI");
        if (day && boarding) return "DAY_AND_BOARDING";
        if (boarding) return "BOARDING";
        if (day) return "DAY";
        return List.of("DAY", "BOARDING", "DAY_AND_BOARDING").contains(u) ? u : null;
    }

    /** How sure a tie between a centre number and a registration number is. */
    static String match(String raw) {
        String m = clean(raw);
        if (m == null) return null;
        String u = m.toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
        if (MATCHES.contains(u)) return u;
        if (u.startsWith("CONFIRM") || u.startsWith("VERIFIED")) return "CONFIRMED";
        if (u.startsWith("NAME_ONLY")) return "NAME_ONLY";
        if (u.contains("LIKELY") || u.contains("CANDIDATE") || u.contains("ALIAS")) return "LIKELY";
        return null;
    }

    static LocalDate date(String raw) {
        String d = clean(raw);
        if (d == null) return null;
        for (DateTimeFormatter f : List.of(DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu"), DateTimeFormatter.ofPattern("d-M-uuuu"))) {
            try {
                return LocalDate.parse(d.length() > 10 && d.charAt(4) == '-' ? d.substring(0, 10) : d, f);
            } catch (DateTimeParseException ignored) {
                // the next form
            }
        }
        return null;
    }

    /** The other names a school is known by: what it had, what the list gives, and any name it no longer goes by, without the current ones. */
    static String aliases(String had, String given, String name, String registeredName, String... earlier) {
        Set<String> out = new LinkedHashSet<>();
        for (String list : new String[]{had, given}) {
            if (list == null) continue;
            for (String a : list.split("[;|]")) if (clean(a) != null) out.add(clean(a));
        }
        for (String e : earlier) if (clean(e) != null) out.add(clean(e));
        out.removeIf(a -> a.equalsIgnoreCase(Objects.toString(name, "")) || a.equalsIgnoreCase(Objects.toString(registeredName, "")));
        if (out.isEmpty()) return null;
        String joined = String.join("; ", out);
        return joined.length() > 400 ? joined.substring(0, 400) : joined;
    }

    private static String source(String raw) {
        String s = clean(raw);
        if (s == null) return null;
        s = s.toUpperCase(Locale.ROOT);
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static String place(String raw) {
        String p = clean(raw);
        return p == null ? null : p.toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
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
        Date on = rs.getDate("registered_on");
        return new SchoolView(rs.getLong("id"), rs.getString("centre_number"), rs.getString("name"), rs.getString("registered_name"),
                rs.getString("other_names"), rs.getString("level"), rs.getString("category"), rs.getString("ownership"), rs.getString("owner_type"),
                rs.getString("registration_no"), rs.getString("region"), rs.getString("district"), rs.getString("ward"), rs.getString("street"),
                rs.getString("accommodation"), on == null ? null : on.toLocalDate(), rs.getString("sas_id"), rs.getString("centre_match"),
                rs.getString("source"), (Integer) rs.getObject("source_year"), rs.getObject("last_seen_at", OffsetDateTime.class),
                (Long) rs.getObject("tenant_id"), rs.getString("tenant_code"), rs.getString("notes"));
    }
}
