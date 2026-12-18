package tz.co.msingi.cims.console.institutions;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.time.OffsetDateTime;
import java.util.Locale;

/**
 * HTTPS for college addresses (b100). The console asks for it here; the server's {@code deploy/scripts/certs.sh sync} (cron, every
 * 5 minutes) checks each address points at the server, adds it to the Let's Encrypt certificate and writes the outcome back.
 */
@lombok.extern.slf4j.Slf4j
@Component
@RequiredArgsConstructor
public class HttpsHosts {

    public record State(String state, String detail, OffsetDateTime checkedAt) {
    }

    private final JdbcTemplate jdbc;

    @Value("${cims.platform.console-hosts:app.cims.ac.tz}")
    private String consoleHosts;

    @Value("${cims.platform.server-ip:}")
    private String serverIp;

    public State state(String host) {
        return jdbc.query("select state, detail, checked_at from https_hosts where host = ?",
                rs -> rs.next() ? new State(rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class)) : null,
                host.toLowerCase(Locale.ROOT));
    }

    /** Asked for (again): a failed or not-yet-pointing address is tried at the next sync. */
    public void request(String host) {
        jdbc.update("""
                insert into https_hosts (host, state, requested_at) values (?, 'REQUESTED', now())
                on conflict (host) do update set requested_at = now(),
                  state = case when https_hosts.state = 'COVERED' then 'COVERED' else 'REQUESTED' end""", host.toLowerCase(Locale.ROOT));
    }

    /** The server's address: as configured, else where the console's own address points. */
    public String serverIp() {
        if (serverIp != null && !serverIp.isBlank()) return serverIp.trim();
        String console = consoleHosts == null ? "" : consoleHosts.split(",")[0].trim();
        return console.isEmpty() ? null : resolve(console);
    }

    /** Where an address points now (IPv4), or null. */
    public String resolve(String host) {
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (a instanceof java.net.Inet4Address) return a.getHostAddress();
            }
        } catch (Exception e) {
            log.debug("Address of a web address could not be resolved: {}", e.toString());   // b408 (R-13)
            return null;
        }
        return null;
    }
}
