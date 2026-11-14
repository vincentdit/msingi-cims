package tz.co.msingi.cims.platform.infra;

import org.junit.jupiter.api.Test;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** MinIO's requests are signed as S3's: AWS's own worked example of a signed GET (Signature Version 4 for S3). */
class SigV4Test {

    @Test
    void signsAwssWorkedExample() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Host", "examplebucket.s3.amazonaws.com");
        headers.put("Range", "bytes=0-9");
        headers.put("x-amz-content-sha256", SigV4.EMPTY_SHA256);
        headers.put("x-amz-date", "20130524T000000Z");
        String auth = SigV4.authorization("GET", "/test.txt", Map.of(), headers, SigV4.EMPTY_SHA256, "AKIAIOSFODNN7EXAMPLE",
                "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", "us-east-1", ZonedDateTime.of(2013, 5, 24, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(auth).isEqualTo("AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request,"
                + "SignedHeaders=host;range;x-amz-content-sha256;x-amz-date,"
                + "Signature=f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41");
    }

    @Test
    void encodesKeysAsS3Does() {
        assertThat(SigV4.encode("2026-SEPT job 1.json")).isEqualTo("2026-SEPT%20job%201.json");
        assertThat(SigV4.encode("a~b*c")).isEqualTo("a~b%2Ac");
    }
}
