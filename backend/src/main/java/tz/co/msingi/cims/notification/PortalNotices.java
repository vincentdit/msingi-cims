package tz.co.msingi.cims.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.service.PhoneNumbers;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * b349: the event messages CIMS sent to a phone, kept for the portal's bell (both languages; whether or not event SMS are switched on).
 * Written in the caller's transaction, so a message for work that rolls back is not kept either.
 */
@Service
@RequiredArgsConstructor
public class PortalNotices {

    private final JdbcTemplate jdbc;

    public record Notice(Long id, String code, String bodyEn, String bodySw, OffsetDateTime createdAt, boolean read) {
    }

    public record Inbox(long unread, List<Notice> notices) {
    }

    void record(String phone, String code, String bodyEn, String bodySw) {
        String p = phone(phone);
        if (p == null) return;
        jdbc.update("insert into portal_notices (tenant_id, phone, code, body_en, body_sw) values (cims_current_tenant(), ?, ?, ?, ?)",
                p, code, cut(SmsText.plain(bodyEn)), cut(SmsText.plain(bodySw)));
    }

    /** The latest messages to the phone, newest first; those after {@code readAt} are unread. */
    @Transactional(readOnly = true)
    public Inbox inbox(String phone, OffsetDateTime readAt) {
        String p = phone(phone);
        if (p == null) return new Inbox(0, List.of());
        long unread = jdbc.queryForObject("select count(*) from portal_notices where phone = ? and created_at > coalesce(?, '-infinity'::timestamptz)",
                Long.class, p, readAt);
        List<Notice> l = jdbc.query("select id, code, body_en, body_sw, created_at from portal_notices where phone = ? order by created_at desc, id desc limit 50",
                (rs, i) -> {
                    OffsetDateTime at = rs.getObject(5, OffsetDateTime.class);
                    return new Notice(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), at, readAt != null && !at.isAfter(readAt));
                }, p);
        return new Inbox(unread, l);
    }

    @Transactional(readOnly = true)
    public long unread(String phone, OffsetDateTime readAt) {
        String p = phone(phone);
        return p == null ? 0 : jdbc.queryForObject("select count(*) from portal_notices where phone = ? and created_at > coalesce(?, '-infinity'::timestamptz)",
                Long.class, p, readAt);
    }

    private static String phone(String phone) {
        try {
            return PhoneNumbers.normalise(phone);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String cut(String s) {
        return s == null ? "" : s.length() > 1000 ? s.substring(0, 1000) : s;
    }
}
