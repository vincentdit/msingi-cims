package tz.co.msingi.cims.notification.email;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.support.AdmissionScenario;
import tz.co.msingi.cims.support.IntegrationTest;
import tz.co.msingi.cims.support.TestData;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * b272: an institution's own mail server. The administrator saves its settings (the password never shown again); they stay off until a
 * test e-mail goes through; then the institution's e-mails go out through it, from its own address. A server that cannot be reached
 * leaves them off, and the institution can go back to Msingi's server.
 */
@IntegrationTest
class InstitutionMailAccountIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TestData data;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired EmailService emails;

    TestData.Institution inst;
    AdmissionScenario s;
    String admin, registrar;
    MiniSmtp smtp;

    @BeforeEach
    void setUp() throws Exception {
        String tenant = "M" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inst = data.institution(tenant, BigDecimal.ZERO);
        data.staff(inst.tenant(), "admin", Role.INSTITUTION_ADMIN);
        data.staff(inst.tenant(), "reg", Role.REGISTRAR);
        s = new AdmissionScenario(mvc, json, tenant, inst);
        admin = s.staffToken("admin");
        registrar = s.staffToken("reg");
        smtp = new MiniSmtp();
    }

    @AfterEach
    void tearDown() throws Exception {
        smtp.close();
    }

    private String settings(int port, String password) {
        return "{\"host\":\"localhost\",\"port\":" + port + ",\"security\":\"NONE\",\"username\":null,\"password\":" + (password == null ? "null" : "\"" + password + "\"")
                + ",\"fromAddress\":\"registry@college.ac.tz\",\"fromName\":\"College Registry\"}";
    }

    @Test
    void theInstitutionsEmailsGoThroughItsOwnMailServerOnceATestGoesThrough() throws Exception {
        String path = "/api/messaging/mail-account";
        assertThat(s.body(s.call(get(path), admin, null)).get("set").asBoolean()).isFalse();
        s.call(put(path), registrar, settings(smtp.port(), null)).andExpect(status().isForbidden());

        JsonNode saved = s.body(s.call(put(path), admin, settings(smtp.port(), "S3cret!pass")).andExpect(status().isOk()));
        assertThat(saved.get("active").asBoolean()).isFalse();   // off until a test goes through
        assertThat(saved.get("passwordSet").asBoolean()).isTrue();
        assertThat(saved.toString()).doesNotContain("S3cret!pass");
        String stored = TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.queryForObject("select password_enc from institution_mail_accounts", String.class)));
        assertThat(stored).isNotBlank().doesNotContain("S3cret");

        JsonNode tested = s.body(s.call(post(path + "/test"), admin, "{\"to\":\"bursar@example.com\"}").andExpect(status().isOk()));
        assertThat(tested.get("lastTestOk").asBoolean()).isTrue();
        assertThat(tested.get("active").asBoolean()).isTrue();
        assertThat(smtp.received()).hasSize(1);
        assertThat(smtp.received().get(0)).contains("MAIL FROM:<registry@college.ac.tz>", "RCPT TO:<bursar@example.com>", "CIMS test e-mail");

        // the institution's e-mails now go out through it, from its address
        Long id = TenantContext.callAs(inst.info(), () -> tx.execute(x -> emails.queue("student@example.com", "Asha", EmailMessage.Kind.EVENT, null,
                "Your results", "Your results are out.", null)));
        String st = null;
        for (int i = 0; i < 50 && !"SENT".equals(st); i++) {
            Thread.sleep(200);
            st = TenantContext.callAs(inst.info(), () -> tx.execute(x -> jdbc.queryForObject("select status from email_messages where id = ?", String.class, id)));
        }
        assertThat(st).isEqualTo("SENT");
        assertThat(smtp.received()).hasSize(2);
        assertThat(smtp.received().get(1)).contains("MAIL FROM:<registry@college.ac.tz>", "RCPT TO:<student@example.com>", "Your results");

        // saved again with no password: the stored one is kept, and it is off until tested again
        JsonNode again = s.body(s.call(put(path), admin, settings(smtp.port(), null)).andExpect(status().isOk()));
        assertThat(again.get("passwordSet").asBoolean()).isTrue();
        assertThat(again.get("active").asBoolean()).isFalse();

        // a server that cannot be reached: the test fails with the reason, and it stays off
        int closed;
        try (ServerSocket x = new ServerSocket(0)) {
            closed = x.getLocalPort();
        }
        s.call(put(path), admin, settings(closed, null)).andExpect(status().isOk());
        JsonNode failed = s.body(s.call(post(path + "/test"), admin, "{\"to\":\"bursar@example.com\"}").andExpect(status().isOk()));
        assertThat(failed.get("lastTestOk").asBoolean()).isFalse();
        assertThat(failed.get("active").asBoolean()).isFalse();
        assertThat(failed.get("lastTestError").asString()).contains("Institution mail server localhost:" + closed);

        s.call(post(path + "/use-msingi"), admin, null).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        s.call(post(path + "/test"), admin, "{\"to\":\"not-an-email\"}").andExpect(jsonPath("$.code").value("NOT_AN_EMAIL"));
    }

    /** A mail server just good enough to take e-mails over plain SMTP, keeping what it was told. */
    static final class MiniSmtp implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0);
        private final List<String> mails = new CopyOnWriteArrayList<>();
        private final Thread loop;

        MiniSmtp() throws Exception {
            loop = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket c = server.accept()) {
                        serve(c);
                    } catch (Exception ignored) {
                        // closed
                    }
                }
            });
            loop.setDaemon(true);
            loop.start();
        }

        int port() {
            return server.getLocalPort();
        }

        List<String> received() {
            return mails;
        }

        private void serve(Socket c) throws Exception {
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(c.getOutputStream(), true);
            out.print("220 mini ESMTP\r\n");
            out.flush();
            StringBuilder mail = new StringBuilder();
            String line;
            boolean data = false;
            while ((line = in.readLine()) != null) {
                if (data) {
                    if (line.equals(".")) {
                        data = false;
                        mails.add(mail.toString());
                        mail.setLength(0);
                        out.print("250 OK\r\n");
                    } else {
                        mail.append(line).append('\n');
                    }
                    out.flush();
                    continue;
                }
                String u = line.toUpperCase();
                if (u.startsWith("EHLO") || u.startsWith("HELO")) out.print("250 mini\r\n");
                else if (u.startsWith("MAIL FROM") || u.startsWith("RCPT TO")) {
                    mail.append(line).append('\n');
                    out.print("250 OK\r\n");
                } else if (u.startsWith("DATA")) {
                    data = true;
                    out.print("354 go on\r\n");
                } else if (u.startsWith("QUIT")) {
                    out.print("221 bye\r\n");
                    out.flush();
                    return;
                } else out.print("250 OK\r\n");
                out.flush();
            }
        }

        @Override
        public void close() throws Exception {
            server.close();
        }
    }
}
