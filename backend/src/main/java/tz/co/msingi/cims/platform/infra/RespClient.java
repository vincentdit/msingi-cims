package tz.co.msingi.cims.platform.infra;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * A small Redis client (the RESP protocol over a socket) for the few commands CIMS uses: GET, SET with PX and NX, DEL, EVAL, PING.
 * A few connections are pooled; a broken one is dropped and the command tried once more on a new one.
 */
public final class RespClient implements AutoCloseable {

    /** Redis answered with an error (-ERR ...). */
    public static final class RedisError extends RuntimeException {
        RedisError(String m) {
            super(m);
        }
    }

    private final String host;
    private final int port;
    private final String password;
    private final int timeoutMs;
    private final BlockingQueue<Conn> idle;

    public RespClient(String host, int port, String password, int poolSize, int timeoutMs) {
        this.host = host;
        this.port = port;
        this.password = password == null || password.isBlank() ? null : password;
        this.timeoutMs = timeoutMs;
        this.idle = new ArrayBlockingQueue<>(Math.max(1, poolSize));
    }

    /** Runs one command; the answer is a byte[] (bulk), String (simple), Long (integer), List (array) or null. */
    public Object call(Object... args) {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            Conn c = null;
            try {
                c = borrow();
                Object answer = c.call(args);
                release(c);
                return answer;
            } catch (IOException e) {
                last = e;
                if (c != null) c.close();
            } catch (RedisError e) {
                if (c != null) release(c);
                throw e;
            }
        }
        throw new IllegalStateException("Redis could not be reached at " + host + ":" + port + ": " + last.getMessage(), last);
    }

    private Conn borrow() throws IOException {
        Conn c = idle.poll();
        return c != null ? c : open();
    }

    private void release(Conn c) {
        if (!idle.offer(c)) c.close();
    }

    private Conn open() throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), timeoutMs);
        s.setSoTimeout(timeoutMs);
        s.setTcpNoDelay(true);
        Conn c = new Conn(s);
        if (password != null) c.call("AUTH", password);
        return c;
    }

    @Override
    public void close() {
        Conn c;
        while ((c = idle.poll()) != null) c.close();
    }

    private static final class Conn {
        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;

        Conn(Socket socket) throws IOException {
            this.socket = socket;
            this.in = new BufferedInputStream(socket.getInputStream());
            this.out = socket.getOutputStream();
        }

        Object call(Object... args) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(("*" + args.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
            for (Object a : args) {
                byte[] v = a instanceof byte[] bytes ? bytes : String.valueOf(a).getBytes(StandardCharsets.UTF_8);
                b.write(("$" + v.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
                b.write(v);
                b.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            }
            out.write(b.toByteArray());
            out.flush();
            return read();
        }

        private Object read() throws IOException {
            int type = in.read();
            if (type < 0) throw new IOException("Redis closed the connection");
            String line = line();
            switch (type) {
                case '+':
                    return line;
                case '-':
                    throw new RedisError(line);
                case ':':
                    return Long.parseLong(line);
                case '$': {
                    int n = Integer.parseInt(line);
                    if (n < 0) return null;
                    byte[] v = in.readNBytes(n);
                    if (v.length < n) throw new IOException("Redis answer cut short");
                    line();
                    return v;
                }
                case '*': {
                    int n = Integer.parseInt(line);
                    if (n < 0) return null;
                    List<Object> list = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) list.add(read());
                    return list;
                }
                default:
                    throw new IOException("Unexpected Redis answer " + (char) type);
            }
        }

        private String line() throws IOException {
            StringBuilder sb = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\r') {
                    in.read();
                    break;
                }
                sb.append((char) c);
            }
            if (c == -1) throw new IOException("Redis closed the connection");
            return sb.toString();
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }
}
