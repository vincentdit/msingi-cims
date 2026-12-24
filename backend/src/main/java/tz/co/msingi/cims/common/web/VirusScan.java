package tz.co.msingi.cims.common.web;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

/**
 * b475 (security assessment L-4): every uploaded file is scanned by ClamAV (the clamav service in the compose file) before it is
 * kept, through UploadSafety.check, which every upload passes. clamd's INSTREAM command takes the bytes over TCP; a file it names
 * is refused with the malware's name. Without a scanner configured (CIMS_CLAMAV_HOST empty: development, tests) nothing is
 * scanned. When the scanner cannot be reached (starting, reloading its signatures) the file is accepted and the miss is logged and
 * counted, so uploads never stop because of it; the deploy and the server watch report the scanner's state.
 */
@Slf4j
@Component
public class VirusScan {

    private static volatile VirusScan instance;
    private static final AtomicLong UNSCANNED = new AtomicLong();
    private static final int CHUNK = 64 * 1024;

    private final String host;
    private final int port;
    private final int timeoutMs;

    public VirusScan(@Value("${cims.clamav.host:}") String host, @Value("${cims.clamav.port:3310}") int port,
                     @Value("${cims.clamav.timeout-ms:30000}") int timeoutMs) {
        this.host = host == null ? "" : host.trim();
        this.port = port;
        this.timeoutMs = timeoutMs;
        instance = this;
        if (!this.host.isEmpty()) log.info("Uploads are scanned by ClamAV at {}:{}", this.host, port);
    }

    /** Files accepted without a scan since start-up because the scanner could not be reached. */
    public static long unscanned() {
        return UNSCANNED.get();
    }

    /** Refuses a file ClamAV names; does nothing when no scanner is configured. */
    public static void check(byte[] data, String shownName) {
        VirusScan s = instance;
        if (s == null || s.host.isEmpty() || data == null) return;
        String found;
        try {
            found = s.scan(data);
        } catch (IOException | RuntimeException e) {
            UNSCANNED.incrementAndGet();
            log.warn("Upload {} accepted without a malware scan: ClamAV at {}:{} could not be reached ({})", shownName, s.host, s.port, e.toString());
            return;
        }
        if (found != null) {
            log.warn("Upload {} refused: ClamAV found {}", shownName, found);
            throw new BusinessRuleException("FILE_INFECTED", shownName + " carries malware (" + found + ") and was refused. "
                    + "Scan the computer it came from, then upload a clean copy.");
        }
    }

    /** The signature ClamAV names, or null for a clean file. */
    String scan(byte[] data) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), Math.min(timeoutMs, 5000));
            socket.setSoTimeout(timeoutMs);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int off = 0; off < data.length; off += CHUNK) {
                int n = Math.min(CHUNK, data.length - off);
                out.writeInt(n);
                out.write(data, off, n);
            }
            out.writeInt(0);
            out.flush();
            String reply = read(socket.getInputStream());
            return parse(reply);
        }
    }

    static String parse(String reply) throws IOException {
        String r = reply == null ? "" : reply.trim();
        if (r.endsWith("OK")) return null;
        if (r.endsWith("FOUND")) {
            String s = r.substring(r.indexOf(':') + 1, r.length() - "FOUND".length()).trim();
            return s.isEmpty() ? "unnamed" : s;
        }
        throw new IOException("unexpected ClamAV reply: " + r);   // e.g. "INSTREAM size limit exceeded. ERROR"
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1 && c != 0) b.write(c);
        return b.toString(StandardCharsets.US_ASCII);
    }
}
