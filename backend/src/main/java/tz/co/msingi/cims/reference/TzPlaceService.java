package tz.co.msingi.cims.reference;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * b453: points for Tanzania's regions, districts and wards from GeoNames (CC BY 4.0; shown as "Place data: GeoNames (CC BY 4.0)"),
 * and the register's schools placed on them by the names in the Ministry's list. A school gets its ward's point when the ward is found
 * in its region (and district, where the ward name repeats), else its district's, else its region's. Zanzibar's schools are listed
 * under "Zanzibar"; their wards (shehia) are looked for in all five Zanzibar regions.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TzPlaceService {

    public static final String ATTRIBUTION = "Place data: GeoNames (CC BY 4.0)";
    private static final Pattern WORDS = Pattern.compile("\\b(region|mkoa|city|municipal|municipality|town|district|council|dc|mc|tc|cc|wilaya)\\b");
    private static final Set<String> ZANZIBAR = Set.of("kaskazinipemba", "kusinipemba", "kaskaziniunguja", "kusiniunguja", "mjinimagharibi");

    private final JdbcTemplate jdbc;

    record Point(String region, String district, String ward, BigDecimal lat, BigDecimal lng) {
    }

    public record MapPoint(BigDecimal lat, BigDecimal lng, String region, String district, String ward, String match, int schools, int onCims) {
    }

    public record SchoolsMap(List<MapPoint> points, int placed, int notPlaced, String attribution) {
    }

    static String norm(String s) {
        if (s == null) return "";
        return WORDS.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("").replaceAll("[^a-z]", "");
    }

    /**
     * b454: in its own thread. Spring Boot reports the backend ready only after the start-up listeners return, so placing 32,000 schools
     * here held the readiness check down (the watch saw the sites "not answering") for the first start after b453.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void atStart() {
        Thread t = new Thread(this::loadAndPlace, "tz-places");
        t.setDaemon(true);
        t.start();
    }

    void loadAndPlace() {
        try {
            int n = load();
            int placed = place(null);
            if (n > 0 || placed > 0) log.info("Tanzania places: {} loaded, {} schools placed", n, placed);
        } catch (Exception e) {
            log.warn("Tanzania places could not be loaded or schools placed: {}", e.getMessage());
        }
    }

    /** Loads geo/tz-places.csv when the table holds a different number of places; returns how many were loaded (0 = already there). */
    @Transactional
    public int load() throws Exception {
        List<Object[]> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new ClassPathResource("geo/tz-places.csv").getInputStream(), StandardCharsets.UTF_8))) {
            r.readLine();
            for (String line; (line = r.readLine()) != null; ) {
                List<String> c = csv(line);
                if (c.size() < 7) continue;
                rows.add(new Object[]{c.get(0), c.get(1), blank(c.get(2)), blank(c.get(3)), new BigDecimal(c.get(4)), new BigDecimal(c.get(5)),
                        c.get(6).isBlank() ? null : Long.valueOf(c.get(6))});
            }
        }
        Integer have = jdbc.queryForObject("select count(*) from tz_places", Integer.class);
        if (have != null && have == rows.size()) return 0;
        jdbc.update("delete from tz_places");
        jdbc.batchUpdate("insert into tz_places (kind, region, district, ward, latitude, longitude, geonames_id) values (?, ?, ?, ?, ?, ?, ?)", rows);
        jdbc.update("update schools set place_match = null");   // new points: place every school again
        return rows.size();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static List<String> csv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { b.append('"'); i++; }
                else if (ch == '"') q = false;
                else b.append(ch);
            } else if (ch == '"') q = true;
            else if (ch == ',') { out.add(b.toString()); b.setLength(0); }
            else b.append(ch);
        }
        out.add(b.toString());
        return out;
    }

    /** Places the schools not placed yet (schoolId null), or that one school again; returns how many were looked up. */
    @Transactional
    public int place(Long schoolId) {
        List<Point> all = jdbc.query("select kind, region, district, ward, latitude, longitude from tz_places",
                (rs, i) -> new Point(rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6)));
        if (all.isEmpty()) return 0;
        Map<String, List<Point>> wards = new HashMap<>(), districts = new HashMap<>();
        Map<String, Point> regions = new HashMap<>();
        for (Point p : all) {
            String r = norm(p.region());
            if (p.ward() != null) wards.computeIfAbsent(r + "|" + norm(p.ward()), k -> new ArrayList<>()).add(p);
            else if (p.district() != null) districts.computeIfAbsent(r + "|" + norm(p.district()), k -> new ArrayList<>()).add(p);
            else regions.put(r, p);
        }
        List<Map<String, Object>> schools = schoolId == null
                ? jdbc.queryForList("select id, region, district, ward from schools where place_match is null")
                : jdbc.queryForList("select id, region, district, ward from schools where id = ?", schoolId);
        List<Object[]> updates = new ArrayList<>();
        for (Map<String, Object> s : schools) {
            String region = norm((String) s.get("region")), district = norm((String) s.get("district")), ward = norm((String) s.get("ward"));
            List<String> rs = region.equals("zanzibar") || region.equals("pemba") || region.equals("unguja") ? List.copyOf(ZANZIBAR) : List.of(region);
            Point hit = null;
            String match = "NONE";
            if (!ward.isEmpty()) {
                List<Point> c = new ArrayList<>();
                for (String r : rs) c.addAll(wards.getOrDefault(r + "|" + ward, List.of()));
                List<Point> inDistrict = c.stream().filter(p -> norm(p.district()).equals(district)).toList();
                if (inDistrict.size() == 1) hit = inDistrict.get(0);
                else if (c.size() == 1) hit = c.get(0);
                if (hit != null) match = "WARD";
            }
            if (hit == null && !district.isEmpty()) {
                List<Point> c = new ArrayList<>();
                for (String r : rs) c.addAll(districts.getOrDefault(r + "|" + district, List.of()));
                if (c.size() == 1) { hit = c.get(0); match = "DISTRICT"; }
            }
            if (hit == null && rs.size() == 1 && regions.containsKey(region)) { hit = regions.get(region); match = "REGION"; }
            updates.add(new Object[]{hit == null ? null : hit.lat(), hit == null ? null : hit.lng(), match, ((Number) s.get("id")).longValue()});
        }
        if (!updates.isEmpty()) jdbc.batchUpdate("update schools set latitude = ?, longitude = ?, place_match = ? where id = ?", updates);
        return updates.size();
    }

    /** The register's schools grouped by the point they are placed at, for the console map; region and level narrow it. */
    @Transactional(readOnly = true)
    public SchoolsMap map(String region, String level) {
        String r = region == null || region.isBlank() ? null : region.trim();
        String l = level == null || level.isBlank() ? null : level.trim();
        List<MapPoint> points = jdbc.query("""
                select latitude, longitude, min(region), min(district), min(ward), min(place_match), count(*), count(tenant_id)
                from schools where latitude is not null and (cast(? as varchar) is null or region = ?) and (cast(? as varchar) is null or level = ?)
                group by latitude, longitude order by count(*) desc""",
                (rs, i) -> new MapPoint(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getInt(7), rs.getInt(8)), r, r, l, l);
        Integer not = jdbc.queryForObject("""
                select count(*) from schools where latitude is null and (cast(? as varchar) is null or region = ?) and (cast(? as varchar) is null or level = ?)""",
                Integer.class, r, r, l, l);
        int placed = points.stream().mapToInt(MapPoint::schools).sum();
        return new SchoolsMap(points, placed, not == null ? 0 : not, ATTRIBUTION);
    }
}
