package tz.co.msingi.cims.admission.letter;

import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.infra.SharedCache;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Admission letters for a window in one go (b131): issued in the background, one applicant at a time, with the progress shown as for
 * signing off a file; and the window's valid letters as one PDF to print. Letters go only to applicants who have accepted their offer;
 * {@code external} limits both to applicants selected by other bodies.
 */
@Slf4j
@Service
public class LetterBatchService {

    private static final ExecutorService LETTERS = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "admission-letters");
        t.setDaemon(true);
        return t;
    });

    private final JdbcTemplate jdbc;
    private final AdmissionLetterService letters;
    private final AdmissionLetterRepository repo;
    private final SharedCache cache;
    private final PlatformTransactionManager txm;
    private final ObjectMapper mapper;
    private final AuditService audit;

    public LetterBatchService(JdbcTemplate jdbc, AdmissionLetterService letters, AdmissionLetterRepository repo, SharedCache cache,
                              PlatformTransactionManager txm, ObjectMapper mapper, AuditService audit) {
        this.jdbc = jdbc;
        this.letters = letters;
        this.repo = repo;
        this.cache = cache;
        this.txm = txm;
        this.mapper = mapper;
        this.audit = audit;
    }

    private static String scope(boolean external) {
        return external ? " and ap.source = 'EXTERNAL'" : "";
    }

    /** Accepted applicants of the window without a valid letter. */
    List<Long> waiting(Long windowId, boolean external) {
        return jdbc.queryForList("""
                select ap.id from applications ap where ap.window_id = ?
                  and (ap.status = 'ACCEPTED' or (ap.provisionally_accepted_at is not null and ap.status in ('SELECTED', 'PENDING_VERIFICATION', 'QUERIED')))
                  and not exists (select 1 from admission_letters l where l.application_id = ap.id and l.status = 'VALID')""" + scope(external)
                + " order by ap.reference_no", Long.class, windowId);
    }

    /** Starts issuing the letters; returns the progress. */
    public Map<String, Object> start(Long windowId, boolean external) {
        TransactionTemplate read = new TransactionTemplate(txm);
        read.setReadOnly(true);
        List<Long> ids = read.execute(x -> {
            letters.requireConfigured(windowId);
            return waiting(windowId, external);
        });
        if (ids == null || ids.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_ISSUE", "Every accepted applicant" + (external ? " selected by other bodies" : "") + " already has a valid admission letter");
        }
        TenantContext.TenantInfo tenant = TenantContext.require();
        String lockKey = "letters-issue:" + tenant.id() + ":" + windowId;
        String token = cache.lock(lockKey, Duration.ofHours(2))
                .orElseThrow(() -> new BusinessRuleException("LETTERS_RUNNING", "Letters for this window are being issued already: watch the progress."));
        String by = CurrentUser.name();
        Map<String, Object> p = new LinkedHashMap<>(Map.of("state", "RUNNING", "total", ids.size(), "done", 0, "issued", 0, "failed", 0,
                "problems", List.of(), "startedBy", by));
        save(tenant.id(), windowId, p);
        Runnable work = () -> TenantContext.runAs(tenant, () -> {
            int issued = 0;
            List<String> problems = new ArrayList<>();
            try {
                for (int i = 0; i < ids.size(); i++) {
                    Long id = ids.get(i);
                    try {
                        letters.issueInNewTransaction(id);
                        issued++;
                    } catch (RuntimeException e) {
                        String ref = jdbc.queryForObject("select reference_no from applications where id = ?", String.class, id);
                        if (problems.size() < 50) problems.add(ref + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                        log.warn("Admission letter for application {} not issued: {}", id, e.getMessage());
                    }
                    p.put("done", i + 1);
                    p.put("issued", issued);
                    p.put("failed", i + 1 - issued);
                    p.put("problems", problems);
                    save(tenant.id(), windowId, p);
                }
                p.put("state", "DONE");
                new TransactionTemplate(txm).executeWithoutResult(x -> audit.record("ADMISSION_LETTERS_BATCH", "AdmissionWindow", windowId,
                        Map.of("issued", p.get("issued"), "failed", p.get("failed"), "external", external)));
            } catch (RuntimeException e) {
                log.warn("Admission letters of window {} stopped", windowId, e);
                p.put("state", "FAILED");
                p.put("message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            } finally {
                save(tenant.id(), windowId, p);
                cache.unlock(lockKey, token);
            }
        });
        LETTERS.submit(new DelegatingSecurityContextRunnable(work));
        return progress(windowId, external);
    }

    /** NONE, RUNNING, DONE or FAILED, with how many are done, issued and failed, and how many still wait. */
    @Transactional(readOnly = true)
    public Map<String, Object> progress(Long windowId, boolean external) {
        Map<String, Object> p = new LinkedHashMap<>(cache.get(key(TenantContext.require().id(), windowId))
                .map(b -> mapper.readValue(new String(b, StandardCharsets.UTF_8), new TypeReference<Map<String, Object>>() {}))
                .orElse(Map.of("state", "NONE")));
        p.put("waiting", waiting(windowId, external).size());
        return p;
    }

    private void save(Long tenant, Long windowId, Map<String, Object> p) {
        cache.put(key(tenant, windowId), mapper.writeValueAsString(p).getBytes(StandardCharsets.UTF_8), Duration.ofHours(6));
    }

    private static String key(Long tenant, Long windowId) {
        return "letters-progress:" + tenant + ":" + windowId;
    }

    /** The window's valid letters as one PDF, in reference order, to print (personal documents: the download is audited). */
    @Transactional
    public byte[] combined(Long windowId, boolean external) {
        List<Long> ids = jdbc.queryForList("""
                select l.id from admission_letters l join applications ap on ap.id = l.application_id
                where ap.window_id = ? and l.status = 'VALID'""" + scope(external) + " order by ap.reference_no", Long.class, windowId);
        if (ids.isEmpty()) throw new BusinessRuleException("NO_LETTERS", "No valid admission letters" + (external ? " for applicants selected by other bodies" : "") + " in this window yet");
        if (ids.size() > 600) throw new BusinessRuleException("TOO_MANY_LETTERS", ids.size() + " letters are too many for one file: print them by programme from each applicant");
        PDFMergerUtility merger = new PDFMergerUtility();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        merger.setDestinationStream(out);
        for (AdmissionLetter l : repo.findAllById(ids).stream().sorted(Comparator.comparing(x -> ids.indexOf(x.getId()))).toList()) {
            merger.addSource(new RandomAccessReadBuffer(letters.pdf(l)));
        }
        try {
            merger.mergeDocuments(IOUtils.createTempFileOnlyStreamCache());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        audit.record("ADMISSION_LETTERS_PRINTED", "AdmissionWindow", windowId, Map.of("letters", ids.size(), "external", external));
        return out.toByteArray();
    }
}
