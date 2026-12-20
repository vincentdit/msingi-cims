package tz.co.msingi.cims.console.health;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b407: who receives Msingi's operational alerts: the operations address of the server (CIMS_ALERT_EMAIL, the same address the
 * server watch writes to) and every active Msingi staff member with an email who keeps alerts on (b430). Before, alerts went to staff emails only, and on the
 * pilot server no staff account had one, so they reached nobody.
 */
@Component
@RequiredArgsConstructor
public class OpsAlertRecipients {

    private final JdbcTemplate jdbc;

    @Value("${cims.alerts.ops-email:}")
    private String opsEmail;

    public record Recipient(String email, String name) {
    }

    public List<Recipient> all() {
        Map<String, Recipient> out = new LinkedHashMap<>();
        if (opsEmail != null) {
            for (String e : opsEmail.split("[,; ]+")) {
                if (e.contains("@")) out.putIfAbsent(e.trim().toLowerCase(Locale.ROOT), new Recipient(e.trim(), "Msingi operations"));
            }
        }
        for (Map<String, Object> s : jdbc.queryForList("select email, full_name from platform_users where status = 'ACTIVE' and receives_alerts and email is not null")) {
            String e = (String) s.get("email");
            if (e != null && e.contains("@")) out.putIfAbsent(e.trim().toLowerCase(Locale.ROOT), new Recipient(e.trim(), (String) s.get("full_name")));
        }
        return new ArrayList<>(out.values());
    }
}
