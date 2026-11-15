package tz.co.msingi.cims.platform;

import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Secrets kept in files instead of deploy/.env (b110, NFR-SEC: secrets management). Two ways, both read before anything else
 * resolves its settings:
 * <ul>
 *   <li>a directory of files, one per setting, named as the variable: {@code deploy/secrets/env/NACTE_AUTHORIZATION} holds the
 *   value of NACTE_AUTHORIZATION (the directory is {@code /run/secrets/cims/env} in the container, or {@code CIMS_SECRETS_DIR});</li>
 *   <li>{@code NAME_FILE=/path/to/file} for any variable NAME, as Docker and Kubernetes secrets are usually given.</li>
 * </ul>
 * A value from a file wins over the same variable in the environment, so a secret moved out of .env cannot be shadowed by an old
 * copy left behind. Only the names read are logged, never the values; a file others can read is reported.
 */
public class FileSecrets implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE = "cimsFileSecrets";
    static final String DEFAULT_DIR = "/run/secrets/cims/env";
    private static final Pattern NAME = Pattern.compile("[A-Z][A-Z0-9_]{1,80}");

    private final Log log;

    public FileSecrets(DeferredLogFactory logs) {
        this.log = logs.getLog(FileSecrets.class);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        Map<String, Object> values = read(env.getSystemEnvironment(), Path.of(dir(env)));
        if (values.isEmpty()) return;
        MapPropertySource source = new MapPropertySource(SOURCE, values);
        if (env.getPropertySources().contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            env.getPropertySources().addBefore(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, source);
        } else {
            env.getPropertySources().addFirst(source);
        }
        log.info("Settings read from secret files: " + String.join(", ", new TreeSet<>(values.keySet())));
    }

    private static String dir(ConfigurableEnvironment env) {
        String d = env.getSystemEnvironment().get("CIMS_SECRETS_DIR") instanceof String s && !s.isBlank() ? s : null;
        if (d == null) d = System.getProperty("cims.secrets-dir");
        return d == null || d.isBlank() ? DEFAULT_DIR : d;
    }

    /** The settings found: the directory's files first, then NAME_FILE variables (which win). */
    Map<String, Object> read(Map<String, Object> environment, Path dir) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(Files::isRegularFile).sorted().forEach(f -> {
                    String name = f.getFileName().toString();
                    if (NAME.matcher(name).matches()) value(f).ifPresent(v -> out.put(name, v));
                });
            } catch (IOException e) {
                log.warn("The secrets directory " + dir + " could not be read: " + e.getMessage());
            }
        }
        environment.forEach((k, v) -> {
            if (!k.endsWith("_FILE") || !(v instanceof String path) || path.isBlank()) return;
            String name = k.substring(0, k.length() - 5);
            if (!NAME.matcher(name).matches()) return;
            Path f = Path.of(path.trim());
            if (!Files.isRegularFile(f)) {
                log.warn(k + " names " + f + ", which is not a file: " + name + " is not set from it");
                return;
            }
            value(f).ifPresent(x -> out.put(name, x));
        });
        return out;
    }

    private java.util.Optional<String> value(Path f) {
        try {
            warnIfOpen(f);
            String v = Files.readString(f, StandardCharsets.UTF_8);
            // the newline an editor or `echo` leaves at the end is not part of the secret; PEM keys keep their inner lines
            v = v.replaceAll("[\\r\\n]+$", "");
            return v.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(v);
        } catch (IOException | SecurityException e) {
            log.warn("The secret file " + f.getFileName() + " could not be read: " + e.getMessage());
            return java.util.Optional.empty();
        }
    }

    private void warnIfOpen(Path f) {
        try {
            Set<PosixFilePermission> p = Files.getPosixFilePermissions(f);
            if (p.contains(PosixFilePermission.OTHERS_READ) || p.contains(PosixFilePermission.GROUP_WRITE) || p.contains(PosixFilePermission.OTHERS_WRITE)) {
                log.warn("The secret file " + f.getFileName() + " can be read or changed by others: chmod 600 it");
            }
        } catch (UnsupportedOperationException | IOException e) {
            // not a POSIX file system (Windows development): nothing to check
        }
    }
}
