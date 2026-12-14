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

    /**
     * b344: a code with NACTVET's category name for it (e.g. BT0011, INFORMATION TECHNOLOGY (IT)) and the catalogue's programmes in that
     * category (e.g. Basic Technician Certificate In Information Technology).
     */
    public record AwardCode(String code, String name, Integer level, String category, List<String> programmes) {
    }

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<AwardCode> search(String q, Integer level) {
        String like = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        Map<String, AwardCode> out = new LinkedHashMap<>();
        // the catalogue: a code's category name and its programmes; searched by code, category or programme
        jdbc.query("""
                select upper(category_code) code, mode() within group (order by category_name) as category,
                       mode() within group (order by name) as name, max(nta_level) lvl,
                       (array_agg(distinct name order by name))[1:3] as programmes
                from nactvet_programmes where category_code ~* '^[A-Z]{2}[0-9]{3,5}$'
                group by 1
                having bool_or(lower(upper(category_code) || ' ' || coalesce(category_name, '') || ' ' || coalesce(name, '')) like ?)""", rs -> {
            String code = rs.getString("code");
            java.sql.Array a = rs.getArray("programmes");
            List<String> programmes = a == null ? List.of() : java.util.Arrays.stream((Object[]) a.getArray()).map(String::valueOf).toList();
            out.put(code, new AwardCode(code, rs.getString("name"), level(code, (Integer) rs.getObject("lvl", Integer.class)),
                    rs.getString("category"), programmes));
        }, like);
        // the NTA routes into programmes: codes the catalogue does not have (their names are NACTVET's category names)
        jdbc.query("""
                select upper(r->>'programme_dip_code') code, mode() within group (order by r->>'programme_dip_name') as name
                from nactvet_programmes, jsonb_array_elements(case when jsonb_typeof(nta_routes) = 'array' then nta_routes else '[]'::jsonb end) r
                where r->>'programme_dip_code' ~* '^[A-Z]{2}[0-9]{3,5}$'
                group by 1 having bool_or(lower(upper(r->>'programme_dip_code') || ' ' || coalesce(r->>'programme_dip_name', '')) like ?)""", rs -> {
            String code = rs.getString("code");
            out.putIfAbsent(code, new AwardCode(code, null, level(code, null), rs.getString("name"), List.of()));
        }, like);
        List<AwardCode> list = new ArrayList<>(out.values());
        // b346: a level chosen shows only that level's codes
        if (level != null) list.removeIf(c -> !level.equals(c.level()));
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

}
