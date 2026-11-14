package tz.co.msingi.cims.platform.infra;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link SharedCache} on Redis, shared by every backend instance. When Redis cannot be reached, a read finds nothing, a write is
 * skipped and a lock is taken (the database still keeps one pull per college), so Redis being down slows CIMS but never stops it.
 * Active when {@code cims.redis.enabled=true}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.redis", name = "enabled", havingValue = "true")
public class RedisSharedCache implements SharedCache {

    private static final String UNLOCK = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    private final RespClient redis;
    private final String prefix;

    public RedisSharedCache(@Value("${cims.redis.host:redis}") String host, @Value("${cims.redis.port:6379}") int port,
                            @Value("${cims.redis.password:}") String password, @Value("${cims.redis.prefix:cims:}") String prefix) {
        this.redis = new RespClient(host, port, password, 8, 3000);
        this.prefix = prefix;
        try {
            log.info("Shared cache: Redis at {}:{} ({})", host, port, redis.call("PING"));
        } catch (RuntimeException e) {
            log.warn("Shared cache: Redis at {}:{} is not answering yet ({}); CIMS carries on without it until it does", host, port, e.getMessage());
        }
    }

    @PreDestroy
    void close() {
        redis.close();
    }

    @Override
    public Optional<byte[]> get(String key) {
        try {
            Object v = redis.call("GET", prefix + key);
            return v instanceof byte[] b ? Optional.of(b) : Optional.empty();
        } catch (RuntimeException e) {
            log.debug("Redis GET {} failed: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, byte[] value, Duration ttl) {
        try {
            redis.call("SET", prefix + key, value, "PX", ttl.toMillis());
        } catch (RuntimeException e) {
            log.debug("Redis SET {} failed: {}", key, e.getMessage());
        }
    }

    @Override
    public Optional<String> lock(String key, Duration ttl) {
        String token = UUID.randomUUID().toString();
        try {
            Object ok = redis.call("SET", prefix + "lock:" + key, token, "NX", "PX", ttl.toMillis());
            return "OK".equals(ok) ? Optional.of(token) : Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Redis lock {} could not be taken ({}); going on without it", key, e.getMessage());
            return Optional.of(token);
        }
    }

    @Override
    public void unlock(String key, String token) {
        try {
            redis.call("EVAL", UNLOCK, 1, prefix + "lock:" + key, token);
        } catch (RuntimeException e) {
            log.debug("Redis unlock {} failed: {}", key, e.getMessage());
        }
    }

    @Override
    public String mode() {
        return "REDIS";
    }
}
