package tz.co.msingi.cims.common;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CIMS's own code of a programme from NACTVET ("N" and the start of its NACTVET programme ID) is for CIMS only (b99): nothing
 * people see carries it. Every JSON answer, CSV, PDF and spreadsheet CIMS makes shows NACTVET's category code in its place,
 * exactly as NACTVET gives it ("—" when NACTVET gives none). Links and lookups keep working on the CIMS code, the programme's
 * name or its window programme.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProgrammeCodes {

    /** CIMS's code for an imported programme: N and the start of its NACTVET ID in capitals, perhaps -2 (not inside a link). */
    static final Pattern N_CODE = Pattern.compile("(?<![/=A-Za-z0-9])N[0-9A-F]{4,25}(?:-\\d+)?(?![A-Za-z0-9])");
    private static final long TTL_MS = 30_000;
    private static volatile ProgrammeCodes instance;

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager txm;
    private final Map<Long, Cached> byTenant = new ConcurrentHashMap<>();

    private record Cached(Map<String, String> shown, long at) {
    }

    @PostConstruct
    void register() {
        instance = this;
    }

    /** The text with every CIMS programme code of the current college replaced by the code people see. */
    public static String scrub(String text) {
        if (text == null || text.length() < 5 || text.indexOf('N') < 0) return text;
        ProgrammeCodes me = instance;
        if (me == null) return text;
        Matcher m = N_CODE.matcher(text);
        if (!m.find()) return text;
        Map<String, String> shown = me.shown();
        if (shown.isEmpty()) return text;
        StringBuilder sb = new StringBuilder();
        do {
            String s = shown.get(m.group());
            m.appendReplacement(sb, Matcher.quoteReplacement(s == null ? m.group() : s));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    /** Every text cell of a spreadsheet, scrubbed before it is written. */
    public static void scrub(org.apache.poi.ss.usermodel.Workbook wb) {
        if (instance == null || instance.shown().isEmpty()) return;
        for (org.apache.poi.ss.usermodel.Sheet sh : wb) {
            for (org.apache.poi.ss.usermodel.Row r : sh) {
                for (org.apache.poi.ss.usermodel.Cell c : r) {
                    if (c.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING) {
                        String v = c.getStringCellValue();
                        String s = scrub(v);
                        if (!s.equals(v)) c.setCellValue(s);
                    }
                }
            }
        }
    }

    /** Forgets the current college's codes (after programmes change). */
    public static void forget() {
        ProgrammeCodes me = instance;
        Long t = TenantContext.currentTenantIdOrNull();
        if (me != null && t != null) me.byTenant.remove(t);
    }

    private Map<String, String> shown() {
        Long tenant = TenantContext.currentTenantIdOrNull();
        if (tenant == null) return Map.of();
        Cached c = byTenant.get(tenant);
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < TTL_MS) return c.shown();
        Map<String, String> m = new ConcurrentHashMap<>();
        try {
            DefaultTransactionDefinition def = new DefaultTransactionDefinition();
            def.setReadOnly(true);
            new TransactionTemplate(txm, def).executeWithoutResult(s -> jdbc.query("""
                    select code, case when nullif(btrim(nactvet_programme_id), '') is null then code
                                      else coalesce(nullif(btrim(nactvet_category_code), ''), '—') end
                    from programmes where code ~ '^N[0-9A-F]{4,25}(-[0-9]+)?$' and nullif(btrim(nactvet_programme_id), '') is not null""", rs -> {
                m.put(rs.getString(1), rs.getString(2));
            }));
        } catch (RuntimeException e) {
            log.debug("Programme codes not read: {}", e.getMessage());
            return Map.of();
        }
        byTenant.put(tenant, new Cached(m, now));
        return m;
    }
}
