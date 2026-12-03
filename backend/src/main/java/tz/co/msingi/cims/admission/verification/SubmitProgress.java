package tz.co.msingi.cims.admission.verification;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * b169: how far a submission to NACTVET by API has got, so the office sees it in per cent while CIMS uploads one programme (in
 * parts of up to {@link VerificationService#UPLOAD_PART} applicants) after another. Kept in memory for the window being submitted:
 * the submission itself is one request, and this is only what it has done so far.
 */
@Component
public class SubmitProgress {

    public record Progress(boolean active, int sent, int total, int percent, int part, int parts, String programme, Instant startedAt,
                           Instant updatedAt) {
        static final Progress NONE = new Progress(false, 0, 0, 0, 0, 0, null, null, null);
    }

    private final Map<String, Progress> byWindow = new ConcurrentHashMap<>();

    private static String key(Long tenantId, Long windowId) {
        return tenantId + ":" + windowId;
    }

    void start(Long tenantId, Long windowId, int total, int parts) {
        Instant now = Instant.now();
        byWindow.put(key(tenantId, windowId), new Progress(true, 0, total, 0, 0, parts, null, now, now));
    }

    void at(Long tenantId, Long windowId, int sent, int part, String programme) {
        byWindow.computeIfPresent(key(tenantId, windowId), (k, p) -> new Progress(true, sent, p.total(),
                p.total() == 0 ? 0 : (int) Math.floor(100.0 * sent / p.total()), part, p.parts(), programme, p.startedAt(), Instant.now()));
    }

    void finish(Long tenantId, Long windowId) {
        byWindow.remove(key(tenantId, windowId));
    }

    public Progress of(Long tenantId, Long windowId) {
        return byWindow.getOrDefault(key(tenantId, windowId), Progress.NONE);
    }
}
