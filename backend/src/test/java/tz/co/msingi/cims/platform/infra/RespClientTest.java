package tz.co.msingi.cims.platform.infra;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The small Redis client and the shared cache on it, against a stand-in Redis that speaks RESP (password, SET NX PX, GET, EVAL). */
class RespClientTest {

    private ServerSocket server;
    private final Map<String, byte[]> data = new ConcurrentHashMap<>();
    private volatile boolean closing;

    @BeforeEach
    void start() throws IOException {
        server = new ServerSocket(0);
        Thread t = new Thread(() -> {
            while (!closing) {
                try {
                    Socket s = server.accept();
                    new Thread(() -> serve(s)).start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @AfterEach
    void stop() throws IOException {
        closing = true;
        server.close();
    }

    private void serve(Socket s) {
        try (s) {
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            boolean authed = false;
            while (true) {
                List<byte[]> cmd = command(in);
                if (cmd == null) return;
                String name = new String(cmd.get(0), StandardCharsets.UTF_8).toUpperCase();
                if (name.equals("AUTH")) {
                    authed = new String(cmd.get(1)).equals("secret");
                    out.write((authed ? "+OK\r\n" : "-WRONGPASS invalid password\r\n").getBytes());
                    continue;
                }
                if (!authed) {
                    out.write("-NOAUTH Authentication required.\r\n".getBytes());
                    continue;
                }
                switch (name) {
                    case "PING" -> out.write("+PONG\r\n".getBytes());
                    case "GET" -> bulk(out, data.get(new String(cmd.get(1))));
                    case "SET" -> {
                        String k = new String(cmd.get(1));
                        boolean nx = cmd.stream().anyMatch(x -> new String(x).equalsIgnoreCase("NX"));
                        if (nx && data.containsKey(k)) bulk(out, null);
                        else {
                            data.put(k, cmd.get(2));
                            out.write("+OK\r\n".getBytes());
                        }
                    }
                    case "EVAL" -> {   // the unlock script: delete when the value is the token
                        String k = new String(cmd.get(3));
                        boolean mine = data.containsKey(k) && new String(data.get(k)).equals(new String(cmd.get(4)));
                        if (mine) data.remove(k);
                        out.write((":" + (mine ? 1 : 0) + "\r\n").getBytes());
                    }
                    default -> out.write("-ERR unknown command\r\n".getBytes());
                }
                out.flush();
            }
        } catch (IOException ignored) {
            // the client went away
        }
    }

    private static void bulk(OutputStream out, byte[] v) throws IOException {
        if (v == null) {
            out.write("$-1\r\n".getBytes());
            return;
        }
        out.write(("$" + v.length + "\r\n").getBytes());
        out.write(v);
        out.write("\r\n".getBytes());
    }

    private static List<byte[]> command(InputStream in) throws IOException {
        int c = in.read();
        if (c < 0) return null;
        int n = Integer.parseInt(line(in));
        List<byte[]> parts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            in.read();
            int len = Integer.parseInt(line(in));
            parts.add(in.readNBytes(len));
            line(in);
        }
        return parts;
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != '\r') b.append((char) c);
        in.read();
        return b.toString();
    }

    @Test
    void talksRespWithAPassword() {
        RespClient redis = new RespClient("127.0.0.1", server.getLocalPort(), "secret", 2, 2000);
        assertThat(redis.call("PING")).isEqualTo("PONG");
        assertThat(redis.call("SET", "k", new byte[]{1, 2, 3}, "PX", 1000)).isEqualTo("OK");
        assertThat((byte[]) redis.call("GET", "k")).containsExactly(1, 2, 3);
        assertThat(redis.call("GET", "missing")).isNull();
        assertThatThrownBy(() -> redis.call("NOPE")).isInstanceOf(RespClient.RedisError.class).hasMessageContaining("unknown command");
        assertThat(redis.call("PING")).isEqualTo("PONG");   // the connection is still good after an error answer
        redis.close();
        RespClient wrong = new RespClient("127.0.0.1", server.getLocalPort(), "bad", 1, 2000);
        assertThatThrownBy(() -> wrong.call("PING")).isInstanceOf(RespClient.RedisError.class);
    }

    @Test
    void theSharedCacheLocksOnceAndKeepsValues() {
        RedisSharedCache cache = new RedisSharedCache("127.0.0.1", server.getLocalPort(), "secret", "cims:");
        cache.put("page", "hello".getBytes(), Duration.ofMinutes(1));
        assertThat(new String(cache.get("page").orElseThrow())).isEqualTo("hello");
        String token = cache.lock("college:1", Duration.ofMinutes(1)).orElseThrow();
        assertThat(cache.lock("college:1", Duration.ofMinutes(1))).isEmpty();
        cache.unlock("college:1", "someone-else");
        assertThat(cache.lock("college:1", Duration.ofMinutes(1))).isEmpty();
        cache.unlock("college:1", token);
        assertThat(cache.lock("college:1", Duration.ofMinutes(1))).isPresent();
    }

    @Test
    void redisDownSlowsButNeverStops() throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        RedisSharedCache cache = new RedisSharedCache("127.0.0.1", port, "", "cims:");
        assertThat(cache.get("x")).isEmpty();
        cache.put("x", new byte[]{1}, Duration.ofSeconds(1));
        assertThat(cache.lock("college:1", Duration.ofSeconds(1))).isPresent();
    }
}
