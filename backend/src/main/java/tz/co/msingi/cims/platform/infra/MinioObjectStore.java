package tz.co.msingi.cims.platform.infra;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * MinIO (S3) as the object store: path-style requests signed with Signature V4, through Java's own HTTP client (no SDK to keep
 * in step with Spring Boot). The bucket is made on first use. Active when {@code cims.minio.enabled=true}.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.minio", name = "enabled", havingValue = "true")
public class MinioObjectStore implements ObjectStore {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final URI endpoint;
    private final String bucket, accessKey, secretKey, region;
    private volatile boolean bucketReady;

    public MinioObjectStore(@Value("${cims.minio.endpoint:http://minio:9000}") String endpoint, @Value("${cims.minio.bucket:cims}") String bucket,
                            @Value("${cims.minio.access-key:}") String accessKey, @Value("${cims.minio.secret-key:}") String secretKey,
                            @Value("${cims.minio.region:us-east-1}") String region) {
        if (accessKey.isBlank() || secretKey.isBlank()) {
            throw new IllegalStateException("cims.minio.enabled=true needs CIMS_MINIO_ACCESS_KEY and CIMS_MINIO_SECRET_KEY");
        }
        this.endpoint = URI.create(endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint);
        this.bucket = bucket;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.region = region;
        log.info("Object store: MinIO at {} bucket {}", endpoint, bucket);
    }

    @Override
    public void put(String key, byte[] data, String contentType) {
        ensureBucket();
        HttpResponse<byte[]> r = send("PUT", path(key), data, contentType);
        if (r.statusCode() / 100 != 2) throw new IllegalStateException("MinIO did not keep " + key + " (HTTP " + r.statusCode() + ")");
    }

    @Override
    public Optional<byte[]> get(String key) {
        HttpResponse<byte[]> r = send("GET", path(key), null, null);
        if (r.statusCode() == 404) return Optional.empty();
        if (r.statusCode() / 100 != 2) throw new IllegalStateException("MinIO did not give " + key + " (HTTP " + r.statusCode() + ")");
        return Optional.of(r.body());
    }

    @Override
    public String mode() {
        return "MINIO";
    }

    private void ensureBucket() {
        if (bucketReady) return;
        synchronized (this) {
            if (bucketReady) return;
            HttpResponse<byte[]> head = send("HEAD", "/" + SigV4.encode(bucket), null, null);
            if (head.statusCode() == 404) {
                HttpResponse<byte[]> made = send("PUT", "/" + SigV4.encode(bucket), new byte[0], null);
                if (made.statusCode() / 100 != 2 && made.statusCode() != 409) {
                    throw new IllegalStateException("MinIO did not make the bucket " + bucket + " (HTTP " + made.statusCode() + ")");
                }
            }
            bucketReady = true;
        }
    }

    private String path(String key) {
        return "/" + SigV4.encode(bucket) + "/" + Arrays.stream(key.split("/")).map(SigV4::encode).collect(Collectors.joining("/"));
    }

    private HttpResponse<byte[]> send(String method, String path, byte[] body, String contentType) {
        String hash = body == null || body.length == 0 ? SigV4.EMPTY_SHA256 : SigV4.hex(SigV4.sha256(body));
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        String host = endpoint.getHost() + (endpoint.getPort() > 0 ? ":" + endpoint.getPort() : "");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("host", host);
        headers.put("x-amz-content-sha256", hash);
        headers.put("x-amz-date", SigV4.AMZ_DATE.format(now));
        if (contentType != null) headers.put("content-type", contentType);
        String auth = SigV4.authorization(method, path, Map.of(), headers, hash, accessKey, secretKey, region, now);
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(endpoint + path)).timeout(Duration.ofSeconds(30))
                .header("x-amz-content-sha256", hash).header("x-amz-date", headers.get("x-amz-date")).header("Authorization", auth);
        if (contentType != null) b.header("Content-Type", contentType);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (java.io.IOException e) {
            throw new IllegalStateException("MinIO could not be reached at " + endpoint + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while talking to MinIO", e);
        }
    }
}
