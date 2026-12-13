package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b342: NACTVET's award codes (TC0017, OD0053 …) with the programme each stands for, for the Admissions Office recording another award:
 * from NACTVET's catalogue (each programme's category code and name) and the NTA routes into its programmes (code and name).
 */
@Service
@RequiredArgsConstructor
public class NactvetAwardCodes {

    public record AwardCode(String code, String name, Integer level) {
    }

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<AwardCode> search(String q, Integer level) {
        String like = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        Map<String, AwardCode> out = new LinkedHashMap<>();
        // the catalogue: a code's most common name
        jdbc.query("""
                select upper(category_code) code, mode() within group (order by name) as name, max(nta_level) lvl
                from nactvet_programmes where category_code ~* '^[A-Z]{2}[0-9]{3,5}$'
                group by 1 having lower(upper(category_code) || ' ' || mode() within group (order by name)) like ?""", rs -> {
            String code = rs.getString("code");
            out.put(code, new AwardCode(code, rs.getString("name"), level(code, (Integer) rs.getObject("lvl", Integer.class))));
        }, like);
        // the NTA routes into programmes: codes the catalogue does not have
        jdbc.query("""
                select upper(r->>'programme_dip_code') code, mode() within group (order by r->>'programme_dip_name') as name
                from nactvet_programmes, jsonb_array_elements(case when jsonb_typeof(nta_routes) = 'array' then nta_routes else '[]'::jsonb end) r
                where r->>'programme_dip_code' ~* '^[A-Z]{2}[0-9]{3,5}$'
                group by 1 having lower(upper(r->>'programme_dip_code') || ' ' || coalesce(mode() within group (order by r->>'programme_dip_name'), '')) like ?""", rs -> {
            String code = rs.getString("code");
            out.putIfAbsent(code, new AwardCode(code, title(rs.getString("name")), level(code, null)));
        }, like);
        List<AwardCode> list = new ArrayList<>(out.values());
        if (level != null) list.removeIf(c -> c.level() != null && !c.level().equals(level));
        list.sort(Comparator.comparing(AwardCode::code));
        return list.size() > 50 ? list.subList(0, 50) : list;
    }

    /** The NTA level of a code: BT 4, TC 5, OD 6, else what the catalogue says. */
    static Integer level(String code, Integer catalogue) {
        if (code.startsWith("BT")) return 4;
        if (code.startsWith("TC")) return 5;
        if (code.startsWith("OD")) return 6;
        return catalogue;
    }

    private static String title(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim().toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (String w : t.split("\\s+")) b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }
}
