package tz.co.msingi.cims.common.web;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** b475 (L-4): the ClamAV INSTREAM conversation, against a stand-in clamd that names any file containing "EICAR". */
class VirusScanTest {

    private ServerSocket server;

    @AfterEach
    void close() throws IOException {
        if (server != null) server.close();
        new VirusScan("", 3310, 1000);   // scanning off again for other tests
    }

    private int fakeClamd() throws IOException {
        server = new ServerSocket(0);
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    assertThat(new String(cmd, StandardCharsets.US_ASCII)).isEqualTo("zINSTREAM\0");
                    ByteArrayOutputStream all = new ByteArrayOutputStream();
                    for (int n = in.readInt(); n > 0; n = in.readInt()) {
                        byte[] b = new byte[n];
                        in.readFully(b);
                        all.write(b);
                    }
                    String body = all.toString(StandardCharsets.ISO_8859_1);
                    s.getOutputStream().write((body.contains("EICAR") ? "stream: Eicar-Test-Signature FOUND\0" : "stream: OK\0").getBytes(StandardCharsets.US_ASCII));
                } catch (IOException e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    @Test
    void aFileClamAvNamesIsRefusedAndACleanOnePasses() throws IOException {
        new VirusScan("127.0.0.1", fakeClamd(), 5000);
        assertThatCode(() -> VirusScan.check(new byte[200_000], "scan.pdf")).doesNotThrowAnyException();   // more than one chunk
        assertThatThrownBy(() -> VirusScan.check("X5O!P%@AP EICAR-STANDARD-ANTIVIRUS-TEST-FILE".getBytes(StandardCharsets.US_ASCII), "birth.pdf"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Eicar-Test-Signature");
    }

    @Test
    void anUnreachableScannerLetsTheFileThroughAndCountsIt() throws IOException {
        int free;
        try (ServerSocket s = new ServerSocket(0)) { free = s.getLocalPort(); }
        new VirusScan("127.0.0.1", free, 1000);
        long before = VirusScan.unscanned();
        assertThatCode(() -> VirusScan.check(new byte[10], "a.png")).doesNotThrowAnyException();
        assertThat(VirusScan.unscanned()).isEqualTo(before + 1);
    }

    @Test
    void repliesAreRead() throws IOException {
        assertThat(VirusScan.parse("stream: OK")).isNull();
        assertThat(VirusScan.parse("stream: Win.Test.EICAR_HDB-1 FOUND")).isEqualTo("Win.Test.EICAR_HDB-1");
        assertThatThrownBy(() -> VirusScan.parse("INSTREAM size limit exceeded. ERROR")).isInstanceOf(IOException.class);
    }
}
