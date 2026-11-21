package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.notification.Messaging;

import java.util.List;
import java.util.Map;

/**
 * Tells the person who uploaded a selections file that the eligibility check of its applicants has finished (b131): how many are
 * eligible and how many are to fix, by email to their account's address, else by SMS to their phone. Once per file.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SelectionsCheckedNotifier {

    private final JdbcTemplate jdbc;
    private final Messaging messaging;

    /** Files whose check has finished and whose uploader has not been told; returns how many were told. */
    @Transactional
    public int notifyFinished() {
        List<Map<String, Object>> done = jdbc.queryForList("""
                select b.id, b.batch_no, u.email, u.phone,
                       (select count(*) from applications a where a.import_batch_id = b.id and a.eligibility_check = 'ELIGIBLE') as eligible,
                       (select count(*) from applications a where a.import_batch_id = b.id and a.eligibility_check = 'NOT_ELIGIBLE'
                          and a.status not in ('WITHDRAWN', 'NOT_SELECTED')) as to_fix
                from import_batches b left join user_accounts u on u.id = b.uploaded_by_id
                where b.kind = 'SELECTIONS' and b.status = 'APPLIED' and b.check_notified_at is null
                  and exists (select 1 from applications a where a.import_batch_id = b.id and a.eligibility_check is not null)
                  and not exists (select 1 from applications a where a.import_batch_id = b.id and a.eligibility_check = 'PENDING')
                for update of b skip locked""");
        for (Map<String, Object> b : done) {
            Map<String, Object> v = Map.of("batchNo", b.get("batch_no"), "eligible", String.valueOf(b.get("eligible")), "toFix", String.valueOf(b.get("to_fix")));
            String email = (String) b.get("email");
            try {
                if (email != null && !email.isBlank()) messaging.emailEvent("SELECTIONS_CHECKED", email, v);
                else messaging.event("SELECTIONS_CHECKED", (String) b.get("phone"), v);
            } catch (RuntimeException e) {
                log.warn("Uploader of {} not told: {}", b.get("batch_no"), e.getMessage());
            }
            jdbc.update("update import_batches set check_notified_at = now() where id = ?", b.get("id"));
        }
        return done.size();
    }
}
