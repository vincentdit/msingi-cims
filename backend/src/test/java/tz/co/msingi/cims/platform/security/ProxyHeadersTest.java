package tz.co.msingi.cims.platform.security;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * b376 (security assessment H-1): the backend takes the caller's address from X-Forwarded-For / Forwarded
 * (server.forward-headers-strategy), so the proxy must replace them with the address it sees, or a caller could forge
 * its own address past sign-in throttling, the CRDB address allow-list and the audit log. Every proxy block that sends
 * requests to the backend must set X-Forwarded-For to $remote_addr and clear Forwarded.
 */
class ProxyHeadersTest {

    private static final Pattern LOCATION = Pattern.compile("location[^{]*\\{([^{}]*)\\}");

    @Test
    void theProxyNeverPassesOnACallersOwnForwardingHeaders() throws Exception {
        for (String file : List.of("../deploy/nginx/cims.conf", "../frontend/nginx.conf")) {
            Path p = Path.of(file);
            assumeTrue(Files.exists(p), file + " is not beside the backend (a build of the backend alone)");
            String conf = Files.readString(p);
            assertThat(conf).doesNotContain("$proxy_add_x_forwarded_for");
            List<String> toBackend = new ArrayList<>();
            Matcher m = LOCATION.matcher(conf);
            while (m.find()) {
                String block = m.group(1);
                if (block.contains("proxy_pass") && block.contains("X-Forwarded-Proto")) toBackend.add(block);
            }
            assertThat(toBackend).as(file).isNotEmpty();
            for (String block : toBackend) {
                assertThat(block).as(file).contains("proxy_set_header X-Forwarded-For $remote_addr;")
                        .contains("proxy_set_header Forwarded \"\";")
                        .contains("proxy_set_header X-Forwarded-Host $host;");
                // L-1: on the servers the college comes from the address; X-Tenant is for development only
                if (file.contains("deploy")) assertThat(block).as(file).contains("proxy_set_header X-Tenant \"\";");
            }
        }
    }
}
