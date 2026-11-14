package tz.co.msingi.cims.platform.infra;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** The object store when MinIO is not configured: the same keys in the stored_objects table. */
@Component
@ConditionalOnProperty(prefix = "cims.minio", name = "enabled", havingValue = "false", matchIfMissing = true)
public class DbObjectStore implements ObjectStore {

    private final JdbcTemplate jdbc;

    public DbObjectStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void put(String key, byte[] data, String contentType) {
        jdbc.update("""
                insert into stored_objects (object_key, content_type, data) values (?, ?, ?)
                on conflict (object_key) do update set content_type = excluded.content_type, data = excluded.data, created_at = now()""",
                key, contentType, data);
    }

    @Override
    public Optional<byte[]> get(String key) {
        return jdbc.query("select data from stored_objects where object_key = ?", (rs, i) -> rs.getBytes(1), key).stream().findFirst();
    }

    @Override
    public String mode() {
        return "DATABASE";
    }
}
