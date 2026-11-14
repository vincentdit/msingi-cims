package tz.co.msingi.cims.platform.infra;

import java.time.Duration;
import java.util.Optional;

/**
 * What the backend instances share for a short while (b104): Redis when {@code cims.redis.enabled=true}, else this server's memory.
 * Values for a while (pages read from NACTVET, so a second college reading the same national page does not ask NACTVET again) and
 * locks (one worker per college's queue across instances).
 */
public interface SharedCache {

    Optional<byte[]> get(String key);

    void put(String key, byte[] value, Duration ttl);

    /** Takes the lock for the time given; returns a token to release it with, or empty when someone else holds it. */
    Optional<String> lock(String key, Duration ttl);

    void unlock(String key, String token);

    /** REDIS or MEMORY. */
    String mode();
}
