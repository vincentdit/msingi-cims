package tz.co.msingi.cims.platform.pages;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which parts of CIMS are off for an institution (FR-ADM-S10). Read on every request to a part's API, so kept for a minute per
 * institution and forgotten as soon as Msingi changes it.
 */
@Service
public class PageSwitches {

    private static final long KEEP_MILLIS = 60_000;

    private final JdbcTemplate jdbc;
    private final org.springframework.transaction.support.TransactionTemplate read;

    public PageSwitches(JdbcTemplate jdbc, org.springframework.transaction.PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.read = new org.springframework.transaction.support.TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }
    private final Map<Long, Kept> kept = new ConcurrentHashMap<>();

    /** A part that is off: why, and who turned it off. */
    public record Off(String page, String label, String reason, String reasonText, String note, String turnedOffBy, OffsetDateTime turnedOffAt, String planCode) {
    }

    private record Kept(Map<String, Off> off, long at) {
    }

    /** The parts off for the institution of the current tenant context (called inside it). */
    public Map<String, Off> offNow(Long tenantId) {
        Kept k = kept.get(tenantId);
        if (k != null && System.currentTimeMillis() - k.at() < KEEP_MILLIS) return k.off();
        Map<String, Off> off = new java.util.LinkedHashMap<>();
        read.executeWithoutResult(x -> jdbc.query("select page, reason, note, turned_off_by, turned_off_at, plan_code from institution_pages_off order by page", rs -> {
            InstitutionPages.Page p = InstitutionPages.BY_KEY.get(rs.getString(1));
            if (p == null || p.alwaysOn()) return;
            off.put(p.key(), new Off(p.key(), p.label(), rs.getString(2), InstitutionPages.REASONS.get(rs.getString(2)), rs.getString(3),
                    rs.getString(4), rs.getTimestamp(5).toInstant().atOffset(ZoneOffset.UTC), rs.getString(6)));
        }));
        kept.put(tenantId, new Kept(Map.copyOf(off), System.currentTimeMillis()));
        return off;
    }

    /** Turns a part on or off (inside the institution's tenant context). */
    public void set(Long tenantId, String page, boolean on, String reason, String note, String by) {
        InstitutionPages.Page p = InstitutionPages.BY_KEY.get(page);
        if (p == null) throw new NotFoundException("Part of CIMS", page);
        if (!on && p.alwaysOn()) throw new BusinessRuleException("ALWAYS_ON", p.label() + " is always on, so the college can run its users and reach Msingi");
        if (on) {
            jdbc.update("delete from institution_pages_off where page = ?", page);
        } else {
            if (reason == null || !InstitutionPages.REASONS.containsKey(reason)) {
                throw new BusinessRuleException("REASON_REQUIRED", "Choose why " + p.label() + " is turned off");
            }
            String n = note == null || note.isBlank() ? null : note.trim();
            if (n != null && n.length() > 300) throw new BusinessRuleException("NOTE_TOO_LONG", "Keep the note under 300 characters");
            jdbc.update("""
                    insert into institution_pages_off (tenant_id, page, reason, note, turned_off_by) values (cims_current_tenant(), ?, ?, ?, ?)
                    on conflict (tenant_id, page) do update set reason = excluded.reason, note = excluded.note, turned_off_by = excluded.turned_off_by,
                      turned_off_at = now(), plan_code = null""", page, reason, n, by);
        }
        kept.remove(tenantId);
    }

    /**
     * Applies a subscription's menu plan (inside the institution's tenant context): parts outside it are turned off as not subscribed,
     * parts in it that the plan had turned off come back on. Parts Msingi turned off by hand stay as they are. A null code (no plan)
     * turns every part a plan had turned off back on; included null means every part.
     */
    public void applyPlan(Long tenantId, String code, String name, java.util.Set<String> included, String by) {
        for (InstitutionPages.Page p : InstitutionPages.ALL) {
            if (p.alwaysOn()) continue;
            boolean in = code == null || included == null || included.contains(p.key());
            if (in) {
                jdbc.update("delete from institution_pages_off where page = ? and plan_code is not null", p.key());
            } else {
                jdbc.update("""
                        insert into institution_pages_off (tenant_id, page, reason, note, turned_off_by, plan_code)
                        values (cims_current_tenant(), ?, 'NOT_SUBSCRIBED', ?, ?, ?)
                        on conflict (tenant_id, page) do update set note = excluded.note, turned_off_by = excluded.turned_off_by, plan_code = excluded.plan_code,
                          turned_off_at = case when institution_pages_off.plan_code = excluded.plan_code then institution_pages_off.turned_off_at else now() end
                        where institution_pages_off.plan_code is not null""", p.key(), "Not in the " + name + " plan", by, code);
            }
        }
        kept.remove(tenantId);
    }

    public List<Off> list(Long tenantId) {
        return List.copyOf(offNow(tenantId).values());
    }
}
