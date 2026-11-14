package tz.co.msingi.cims.platform.infra;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** {@link SharedCache} in this server's memory, for one instance without Redis (development, tests). Values are capped in number. */
@Component
@ConditionalOnProperty(prefix = "cims.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class MemorySharedCache implements SharedCache {

    private static final int MAX_VALUES = 2000;

    private record Entry(byte[] value, long expires) {
    }

    private final Map<String, Entry> values = new ConcurrentHashMap<>();
    private final Map<String, Entry> locks = new ConcurrentHashMap<>();

    @Override
    public Optional<byte[]> get(String key) {
        Entry e = values.get(key);
        if (e == null) return Optional.empty();
        if (e.expires() < System.currentTimeMillis()) {
            values.remove(key);
            return Optional.empty();
        }
        return Optional.of(e.value());
    }

    @Override
    public void put(String key, byte[] value, Duration ttl) {
        if (values.size() >= MAX_VALUES) {
            long now = System.currentTimeMillis();
            values.entrySet().removeIf(x -> x.getValue().expires() < now);
            if (values.size() >= MAX_VALUES) values.clear();
        }
        values.put(key, new Entry(value, System.currentTimeMillis() + ttl.toMillis()));
    }

    @Override
    public synchronized Optional<String> lock(String key, Duration ttl) {
        Entry held = locks.get(key);
        if (held != null && held.expires() > System.currentTimeMillis()) return Optional.empty();
        String token = UUID.randomUUID().toString();
        locks.put(key, new Entry(token.getBytes(), System.currentTimeMillis() + ttl.toMillis()));
        return Optional.of(token);
    }

    @Override
    public synchronized void unlock(String key, String token) {
        Entry held = locks.get(key);
        if (held != null && new String(held.value()).equals(token)) locks.remove(key);
    }

    @Override
    public String mode() {
        return "MEMORY";
    }
}
