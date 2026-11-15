package tz.co.msingi.cims.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.logging.DeferredLogs;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** b110: secrets read from files, by directory (one file per setting) or NAME_FILE. */
class FileSecretsTest {

    @TempDir
    Path dir;

    @Test
    void settingsComeFromTheSecretsDirectoryAndNameFileVariables() throws Exception {
        Files.writeString(dir.resolve("NACTE_AUTHORIZATION"), "secret-token\n");
        Files.writeString(dir.resolve("CIMS_JWT_PRIVATE_KEY"), "-----BEGIN KEY-----\nabc\n-----END KEY-----\n");
        Files.writeString(dir.resolve("README.txt"), "not a setting");
        Files.writeString(dir.resolve("EMPTY_ONE"), "\n");
        Path other = Files.writeString(dir.resolveSibling(dir.getFileName() + "-api"), "from-file");
        FileSecrets fs = new FileSecrets(new DeferredLogs());
        Map<String, Object> v = fs.read(Map.of("NECTA_API_KEY_FILE", other.toString(), "MISSING_FILE", "/no/such/file", "PATH", "/usr/bin"), dir);
        assertThat(v).containsEntry("NACTE_AUTHORIZATION", "secret-token")
                .containsEntry("CIMS_JWT_PRIVATE_KEY", "-----BEGIN KEY-----\nabc\n-----END KEY-----")
                .containsEntry("NECTA_API_KEY", "from-file")
                .doesNotContainKeys("README.txt", "EMPTY_ONE", "MISSING", "PATH");
    }

    @Test
    void aValueFromAFileWinsOverTheEnvironment() throws Exception {
        Files.writeString(dir.resolve("NACTE_API_CODE"), "from-file");
        System.setProperty("cims.secrets-dir", dir.toString());
        try {
            StandardEnvironment env = new StandardEnvironment();
            env.getPropertySources().addLast(new org.springframework.core.env.MapPropertySource("old", Map.of("NACTE_API_CODE", "old-value")));
            new FileSecrets(new DeferredLogs()).postProcessEnvironment(env, null);
            assertThat(env.getProperty("NACTE_API_CODE")).isEqualTo("from-file");
            MockEnvironment none = new MockEnvironment();
            assertThat(none.getProperty("NACTE_API_CODE")).isNull();
        } finally {
            System.clearProperty("cims.secrets-dir");
        }
    }
}
