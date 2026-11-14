package tz.co.msingi.cims.platform.infra;

import java.util.Optional;

/**
 * Where CIMS keeps files it must be able to show later (b104): MinIO (S3) when {@code cims.minio.enabled=true}, else the database.
 * Keys are paths such as {@code tenant/Q6FE76A/nactvet/registration/2026-SEPT/412.json}.
 */
public interface ObjectStore {

    void put(String key, byte[] data, String contentType);

    Optional<byte[]> get(String key);

    /** MINIO or DATABASE, for the operations reference and the logs. */
    String mode();
}
