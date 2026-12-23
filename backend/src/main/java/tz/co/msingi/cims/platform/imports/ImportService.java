package tz.co.msingi.cims.platform.imports;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.Csv;
import tz.co.msingi.cims.common.TabularFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Bringing data into CIMS from files (BR-39 / FR-ADM-S07, BR-08 / FR-ADM-15). A file is read and checked first, row by row, and
 * nothing changes until someone other than the uploader signs it off; it is checked again against the database at that moment
 * and applied only when every row is valid, all or nothing.
 */
@Service
@RequiredArgsConstructor
public class ImportService {

    public enum Kind {
        STUDENTS, RESULTS, BALANCES, SELECTIONS, DETAILS, GRADUATES, PAYMENTS;

        /** b228: opening balances and payments made outside CIMS: the Bursar approves, then the Internal Auditor gives the final approval. */
        public boolean twoStep() {
            return this == BALANCES || this == PAYMENTS;
        }
    }

    static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");

    private static final Map<Kind, Set<String>> ROLES = Map.of(
            Kind.STUDENTS, Set.of("INSTITUTION_ADMIN", "REGISTRAR"),
            Kind.RESULTS, Set.of("INSTITUTION_ADMIN", "REGISTRAR", "EXAMINATIONS_OFFICER"),
            Kind.BALANCES, Set.of("INSTITUTION_ADMIN", "BURSAR", "ACCOUNTANT", "AUDITOR"),
            Kind.PAYMENTS, Set.of("INSTITUTION_ADMIN", "BURSAR", "ACCOUNTANT", "AUDITOR"),
            Kind.SELECTIONS, Set.of("INSTITUTION_ADMIN", "ADMISSIONS_OFFICER"),
            Kind.DETAILS, Set.of("INSTITUTION_ADMIN", "REGISTRAR"),
            Kind.GRADUATES, Set.of("INSTITUTION_ADMIN", "REGISTRAR"));

    /** A date as people type it or a bank writes it (b248: for bank statements), or null. */
    public static java.time.LocalDate parseDate(String raw) {
        return raw == null || raw.isBlank() ? null : ImportValidator.parseDate(raw);
    }

    public static final List<String> EXTERNAL_BODIES = List.of("TAMISEMI", "MINISTRY_OF_HEALTH", "NACTVET_CAS", "SPONSOR", "OTHER");

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final NumberSequenceService sequences;
    private final ImportValidator validator;
    private final ImportApplier applier;
    private final tz.co.msingi.cims.integration.settings.IntegrationSettingsService integrations;
    private final SelectionTemplate selectionTemplate;
    private final tz.co.msingi.cims.admission.service.ExternalEligibilityService eligibility;
    private final tz.co.msingi.cims.platform.infra.SharedCache cache;
    private final org.springframework.transaction.PlatformTransactionManager txm;

    /** Files being signed off in the background (b126), a few at a time across the colleges of this instance. */
    private static final java.util.concurrent.ExecutorService SIGNING = java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "import-sign-off");
        t.setDaemon(true);
        return t;
    });

    /** The Excel sheet for applicants selected by another body, for an admission window and optionally one of its programmes (b106). */
    @Transactional(readOnly = true)
    public byte[] selectionTemplate(Long windowId, Long programmeId) {
        requireRole(Kind.SELECTIONS);
        return selectionTemplate.build(windowId, programmeId);
    }

    /** Who can have selected students for this institution: TAMISEMI selects for government institutions only. */
    @Transactional(readOnly = true)
    public List<String> externalBodies() {
        return integrations.government() ? EXTERNAL_BODIES : EXTERNAL_BODIES.stream().filter(b -> !"TAMISEMI".equals(b)).toList();
    }

    public record Problem(int row, String field, String message) {
    }

    public record BatchView(Long id, String batchNo, String kind, String fileName, String status, int totalRows, int errorRows,
                            List<Problem> errors, List<String> notes, Long windowId, String externalBody, String uploadedByName,
                            OffsetDateTime uploadedAt, String decidedByName, OffsetDateTime decidedAt, String signOffNote,
                            Map<String, Object> summary, List<Map<String, String>> preview, boolean checkEligibility, Standing standing,
                            String approvedByName, OffsetDateTime approvedAt, String approvalNote) {
    }

    /** Where the applicants of a signed-off selections file stand after the eligibility check (b131). */
    public record Standing(int pending, int eligible, int notEligible, int notChecked) {
        public boolean finished() {
            return pending == 0;
        }
    }

    Standing standing(Long batchId) {
        return jdbc.queryForObject("""
                select count(*) filter (where eligibility_check = 'PENDING'), count(*) filter (where eligibility_check = 'ELIGIBLE'),
                       count(*) filter (where eligibility_check = 'NOT_ELIGIBLE' and status not in ('WITHDRAWN', 'NOT_SELECTED')),
                       count(*) filter (where eligibility_check is null and status not in ('WITHDRAWN', 'NOT_SELECTED'))
                from applications where import_batch_id = ?""", (rs, i) -> new Standing(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)), batchId);
    }

    /** What a check of the file produced. */
    public record Checked(List<Map<String, String>> rows, List<Problem> errors, List<String> notes) {
    }

    /** The problems a file would have, without keeping it: rows as read (with {@code _row}) and their problems. */
    @Transactional(readOnly = true)
    public Checked precheck(Kind kind, byte[] data) {
        return precheck(kind, data, null);
    }

    /** As {@link #precheck(Kind, byte[])}, for a selections file joining an admission window. */
    @Transactional(readOnly = true)
    public Checked precheck(Kind kind, byte[] data, Long windowId) {
        requireRole(kind);
        List<Map<String, String>> raw = ImportValidator.readableDates(TabularFile.read(data));
        Checked c = validator.check(kind, raw, windowId);
        return new Checked(raw, c.errors(), c.notes());
    }

    @Transactional
    public BatchView upload(Kind kind, String fileName, byte[] data, Long windowId, String externalBody) {
        return upload(kind, fileName, data, windowId, externalBody, false);
    }

    /** As above; {@code checkEligibility}: selected applicants have their eligibility checked at sign-off, before NACTVET (b107). */
    @Transactional
    public BatchView upload(Kind kind, String fileName, byte[] data, Long windowId, String externalBody, boolean checkEligibility) {
        requireRole(kind);
        if (kind.twoStep() && has("AUDITOR") && !has("INSTITUTION_ADMIN") && !has("BURSAR") && !has("ACCOUNTANT")) {
            throw new org.springframework.security.access.AccessDeniedException("The Internal Auditor approves these files; they are uploaded by the Bursar's office");
        }
        if (kind == Kind.SELECTIONS) {
            if (windowId == null) throw new BusinessRuleException("WINDOW_REQUIRED", "Choose the admission window the selected students join.");
            List<String> bodies = externalBodies();
            if (externalBody == null || !bodies.contains(externalBody)) {
                throw new BusinessRuleException("BODY_REQUIRED", "Choose who selected the students: " + String.join(", ", bodies));
            }
        }
        List<Map<String, String>> raw = ImportValidator.readableDates(TabularFile.read(data));
        if (raw.isEmpty()) throw new BusinessRuleException("EMPTY_FILE", "The file has a header row but no data.");
        Checked c = validator.check(kind, raw, windowId);
        int errorRows = (int) c.errors().stream().map(Problem::row).distinct().count();
        String no = "IMP-" + LocalDate.now(TZ).getYear() + "-" + NumberSequenceService.format("", sequences.next("IMPORT-BATCH"), 4);
        Long id = jdbc.queryForObject("""
                insert into import_batches (tenant_id, batch_no, kind, file_name, total_rows, error_rows, rows, errors, notes, window_id,
                  external_body, uploaded_by_id, uploaded_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, ?) returning id""", Long.class,
                no, kind.name(), clean(fileName), raw.size(), errorRows, stored(raw), json(c.errors()), json(c.notes()), windowId,
                kind == Kind.SELECTIONS ? externalBody : null, CurrentUser.id().orElse(null), CurrentUser.name());
        if (kind == Kind.SELECTIONS && checkEligibility) jdbc.update("update import_batches set check_eligibility = true where id = ?", id);
        audit.record("IMPORT_CHECKED", "ImportBatch", id, Map.of("kind", kind.name(), "rows", raw.size(), "errorRows", errorRows));
        return get(id);
    }

    @Transactional(readOnly = true)
    public List<BatchView> list(Kind kind) {
        List<Long> ids = jdbc.queryForList("select id from import_batches where (?::text is null or kind = ?) order by uploaded_at desc limit 100",
                Long.class, kind == null ? null : kind.name(), kind == null ? null : kind.name());
        return ids.stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public BatchView get(Long id) {
        return view(id);
    }

    /** The second person signs the batch off; it is checked again now and applied whole, or not at all. */
    @Transactional
    public BatchView apply(Long id, String note) {
        Map<String, Object> b = row(id);
        Kind kind = Kind.valueOf((String) b.get("kind"));
        requireRole(kind);
        readyToApply(b, kind);
        List<Map<String, String>> rows = read((String) b.get("rows"));
        Long windowId = b.get("window_id") == null ? null : ((Number) b.get("window_id")).longValue();
        Checked again = validator.check(kind, rows, windowId);
        if (!again.errors().isEmpty()) {
            // b126: kept apart from the work, which is undone, so the file shows its problems afterwards
            int bad = (int) again.errors().stream().map(Problem::row).distinct().count();
            org.springframework.transaction.support.TransactionTemplate keep = new org.springframework.transaction.support.TransactionTemplate(txm);
            keep.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            keep.executeWithoutResult(x -> jdbc.update("update import_batches set errors = ?::jsonb, error_rows = ? where id = ?", json(again.errors()), bad, id));
            String first = String.join("; ", again.errors().stream().limit(3).map(e -> "row " + e.row() + " " + e.field() + ": " + e.message()).toList());
            throw new BusinessRuleException("IMPORT_HAS_ERRORS", bad + " row(s) are not valid now (" + first + (again.errors().size() > 3 ? "; …" : "")
                    + "). The file now lists them: correct the file and upload it again.");
        }
        Map<String, Object> summary = applier.apply(kind, id, again.rows(), windowId, (String) b.get("external_body"));
        if (kind == Kind.SELECTIONS && Boolean.TRUE.equals(b.get("check_eligibility"))) {
            eligibility.startForImport(id);
            summary = new java.util.LinkedHashMap<>(summary);
            summary.put("eligibilityCheck", "started");
        }
        jdbc.update("""
                update import_batches set status = 'APPLIED', decided_by_name = ?, decided_at = now(), sign_off_note = ?, summary = ?::jsonb where id = ?""",
                CurrentUser.name(), note == null || note.isBlank() ? null : note.trim(), json(summary), id);
        audit.record("IMPORT_APPLIED", "ImportBatch", id, Map.of("kind", kind.name(), "summary", summary));
        return get(id);
    }

    /**
     * Signs the file off in the background (b126), so the person sees a progress bar instead of a button that waits: the checks of who
     * may sign it off are made now; the work - checking every row again, asking NECTA, adding the records - runs after, all or nothing,
     * reporting where it is to {@link #progress}.
     */
    public Map<String, Object> startApply(Long id, String note) {
        Map<String, Object> b = new org.springframework.transaction.support.TransactionTemplate(txm).execute(x -> row(id));
        Kind kind = Kind.valueOf((String) b.get("kind"));
        requireRole(kind);
        readyToApply(b, kind);
        tz.co.msingi.cims.platform.tenancy.TenantContext.TenantInfo tenant = tz.co.msingi.cims.platform.tenancy.TenantContext.require();
        String lockKey = "import-apply:" + tenant.id() + ":" + id;
        String token = cache.lock(lockKey, java.time.Duration.ofHours(2))
                .orElseThrow(() -> new BusinessRuleException("SIGN_OFF_RUNNING", "This file is being signed off already: watch its progress."));
        ImportProgress p = ImportProgress.start(cache, tenant.id(), id);
        p.at(ImportProgress.Stage.STARTING, 0, 1, "Signed off by " + CurrentUser.name());
        ImportProgress.clear();
        Runnable work = () -> tz.co.msingi.cims.platform.tenancy.TenantContext.runAs(tenant, () -> {
            ImportProgress mine = ImportProgress.start(cache, tenant.id(), id);
            try {
                BatchView v = new org.springframework.transaction.support.TransactionTemplate(txm).execute(x -> apply(id, note));
                mine.done(v == null || v.summary() == null ? null : String.valueOf(v.summary().getOrDefault("applications", v.totalRows())) + " row(s) applied");
            } catch (BusinessRuleException e) {
                mine.failed(e.getMessage());
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(ImportService.class).warn("Signing off file {} failed", id, e);
                mine.failed("Not applied: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            } finally {
                ImportProgress.clear();
                cache.unlock(lockKey, token);
            }
        });
        SIGNING.submit(new org.springframework.security.concurrent.DelegatingSecurityContextRunnable(work));
        return progress(id);
    }

    /**
     * The checks before a file is applied: still waiting, signed off by someone other than its uploader; b218 an opening balances file
     * only after the Bursar's approval, and then by the Internal Auditor, who is neither the uploader nor the Bursar who approved it.
     */
    private void readyToApply(Map<String, Object> b, Kind kind) {
        String status = (String) b.get("status");
        Long me = CurrentUser.id().orElse(null);
        Long uploader = b.get("uploaded_by_id") == null ? null : ((Number) b.get("uploaded_by_id")).longValue();
        if (kind.twoStep()) {
            if ("VALIDATED".equals(status)) {
                throw new BusinessRuleException("BURSAR_APPROVAL_FIRST", "The Bursar approves the file first; the Internal Auditor then gives the final approval.");
            }
            if (!"APPROVED".equals(status)) throw new BusinessRuleException("BATCH_CLOSED", "This file has already been applied or discarded.");
            if (!has("AUDITOR")) throw new org.springframework.security.access.AccessDeniedException("The Internal Auditor gives the final approval of this file");
            Long approver = b.get("approved_by_id") == null ? null : ((Number) b.get("approved_by_id")).longValue();
            if ((uploader != null && uploader.equals(me)) || (approver != null && approver.equals(me))) {
                throw new BusinessRuleException("SIGN_OFF_OWN", "The final approval is given by an Internal Auditor who neither uploaded nor approved the file.");
            }
            return;
        }
        if (!"VALIDATED".equals(status)) throw new BusinessRuleException("BATCH_CLOSED", "This file has already been applied or discarded.");
        if (uploader != null && uploader.equals(me)) {
            throw new BusinessRuleException("SIGN_OFF_OWN", "Someone other than the person who uploaded the file must sign it off.");
        }
    }

    /** b218: the Bursar approves an opening balances file (checked again now); the Internal Auditor then gives the final approval. */
    @Transactional
    public BatchView approve(Long id, String note) {
        Map<String, Object> b = row(id);
        Kind kind = Kind.valueOf((String) b.get("kind"));
        if (!kind.twoStep()) throw new BusinessRuleException("NOT_TWO_STEP", "Only opening balances and payments are approved in two steps; sign this file off.");
        if (!has("BURSAR")) throw new org.springframework.security.access.AccessDeniedException("The Bursar approves this file");
        if (!"VALIDATED".equals(b.get("status"))) throw new BusinessRuleException("BATCH_CLOSED", "This file has already been approved, applied or discarded.");
        Long uploader = b.get("uploaded_by_id") == null ? null : ((Number) b.get("uploaded_by_id")).longValue();
        if (uploader != null && uploader.equals(CurrentUser.id().orElse(null))) {
            throw new BusinessRuleException("SIGN_OFF_OWN", "A Bursar other than the person who uploaded the file approves it.");
        }
        Checked again = validator.check(kind, read((String) b.get("rows")), null);
        if (!again.errors().isEmpty()) {
            int bad = (int) again.errors().stream().map(Problem::row).distinct().count();
            jdbc.update("update import_batches set errors = ?::jsonb, error_rows = ? where id = ?", json(again.errors()), bad, id);
            return get(id);
        }
        jdbc.update("""
                update import_batches set status = 'APPROVED', approved_by_id = ?, approved_by_name = ?, approved_at = now(), approval_note = ? where id = ?""",
                CurrentUser.id().orElse(null), CurrentUser.name(), note == null || note.isBlank() ? null : note.trim(), id);
        audit.record("IMPORT_BURSAR_APPROVED", "ImportBatch", id, Map.of("kind", kind.name(), "rows", again.rows().size()));
        return get(id);
    }

    private static boolean has(String role) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + role));
    }

    /** Where signing the file off has got to: state NONE, RUNNING, DONE or FAILED, with the percentage, stage and detail. */
    public Map<String, Object> progress(Long id) {
        return ImportProgress.read(cache, tz.co.msingi.cims.platform.tenancy.TenantContext.require().id(), id);
    }

    @Transactional
    public BatchView discard(Long id) {
        return discard(id, null);
    }

    /** b218: discarded (rejected) with a reason, also by the Internal Auditor after the Bursar's approval. */
    @Transactional
    public BatchView discard(Long id, String note) {
        Map<String, Object> b = row(id);
        requireRole(Kind.valueOf((String) b.get("kind")));
        if (!"VALIDATED".equals(b.get("status")) && !"APPROVED".equals(b.get("status"))) {
            throw new BusinessRuleException("BATCH_CLOSED", "This file has already been applied or discarded.");
        }
        jdbc.update("update import_batches set status = 'DISCARDED', decided_by_name = ?, decided_at = now(), sign_off_note = coalesce(?, sign_off_note) where id = ?",
                CurrentUser.name(), note == null || note.isBlank() ? null : note.trim(), id);
        audit.record("IMPORT_DISCARDED", "ImportBatch", id, Map.of("note", note == null ? "" : note.trim()));
        return get(id);
    }

    /**
     * b464: a file with problems checked again as it stands, after something in CIMS changed (a later file signed off, a programme
     * added): its problems and notes are brought up to date, and a file now without problems can be signed off.
     */
    @Transactional
    public BatchView recheck(Long id) {
        Map<String, Object> b = row(id);
        Kind kind = Kind.valueOf((String) b.get("kind"));
        requireRole(kind);
        if (!"VALIDATED".equals(b.get("status"))) throw new BusinessRuleException("BATCH_CLOSED", "This file has already been approved, applied or discarded.");
        Long windowId = b.get("window_id") == null ? null : ((Number) b.get("window_id")).longValue();
        Checked again = validator.check(kind, read((String) b.get("rows")), windowId);
        int bad = (int) again.errors().stream().map(Problem::row).distinct().count();
        jdbc.update("update import_batches set errors = ?::jsonb, error_rows = ?, notes = ?::jsonb where id = ?",
                json(again.errors()), bad, json(again.notes()), id);
        audit.record("IMPORT_RECHECKED", "ImportBatch", id, Map.of("errorRows", bad));
        return get(id);
    }

    /** The rows with their problems, as a CSV to correct the file from. */
    @Transactional(readOnly = true)
    public String errorReport(Long id) {
        BatchView v = view(id);
        StringBuilder sb = new StringBuilder(Csv.line("Row", "Column", "Problem")).append("\n");
        v.errors().forEach(p -> sb.append(Csv.line(p.row(), p.field(), p.message())).append("\n"));
        return sb.toString();
    }

    public static String template(Kind kind) {
        List<String> cols = ImportValidator.COLUMNS.get(kind);
        List<String> example = ImportValidator.EXAMPLES.get(kind);
        return Csv.line(cols.toArray()) + "\n" + Csv.line(example.toArray()) + "\n";
    }

    // ----------------------------------------------------------------

    private void requireRole(Kind kind) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean ok = auth != null && auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(a -> ROLES.get(kind).contains(a.replaceFirst("^ROLE_", "")));
        if (!ok) throw new org.springframework.security.access.AccessDeniedException("Not allowed to import " + kind.name().toLowerCase());
    }

    private Map<String, Object> row(Long id) {
        List<Map<String, Object>> r = jdbc.queryForList("select kind, status, uploaded_by_id, rows::text as rows, window_id, external_body, check_eligibility, approved_by_id from import_batches where id = ?", id);
        if (r.isEmpty()) throw new NotFoundException("Import", id);
        return r.get(0);
    }

    private BatchView view(Long id) {
        List<BatchView> r = jdbc.query("""
                select id, batch_no, kind, file_name, status, total_rows, error_rows, errors::text, notes::text, window_id, external_body,
                       uploaded_by_name, uploaded_at, decided_by_name, decided_at, sign_off_note, summary::text, rows::text, check_eligibility,
                       approved_by_name, approved_at, approval_note
                from import_batches where id = ?""", (rs, i) -> {
            List<Map<String, String>> rows = read(rs.getString(18));
            return new BatchView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getInt(7),
                    parse(rs.getString(8), new TypeReference<List<Problem>>() {}), parse(rs.getString(9), new TypeReference<List<String>>() {}),
                    (Long) rs.getObject(10), rs.getString(11), rs.getString(12), rs.getObject(13, OffsetDateTime.class), rs.getString(14),
                    rs.getObject(15, OffsetDateTime.class), rs.getString(16),
                    rs.getString(17) == null ? null : parse(rs.getString(17), new TypeReference<Map<String, Object>>() {}),
                    rows.subList(0, Math.min(rows.size(), 20)), rs.getBoolean(19),
                    "SELECTIONS".equals(rs.getString(3)) && "APPLIED".equals(rs.getString(5)) ? standing(rs.getLong(1)) : null,
                    rs.getString(20), rs.getObject(21, OffsetDateTime.class), rs.getString(22));
        }, id);
        if (r.isEmpty()) throw new NotFoundException("Import", id);
        return r.get(0);
    }

    private List<Map<String, String>> read(String s) {
        return parse(s, new TypeReference<List<Map<String, String>>>() {});
    }

    private <T> T parse(String s, TypeReference<T> t) {
        try {
            return mapper.readValue(s, t);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The rows exactly as uploaded. CIMS's JSON answers show NACTVET's category code in place of CIMS's programme code (b99); kept
     * through that mapper, a stored file read again at sign-off could no longer tell apart programmes sharing a category code
     * (TC0008, OD0008), and every such row failed at sign-off although it passed at upload.
     */
    private static final ObjectMapper ROWS = new ObjectMapper();

    private static String stored(Object o) {
        try {
            return ROWS.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String clean(String name) {
        String n = name == null ? "upload" : name.replaceAll(".*[\\\\/]", "").replaceAll("[^A-Za-z0-9 ._()-]", "");
        return n.isBlank() ? "upload" : n.length() > 200 ? n.substring(0, 200) : n;
    }

    static BigDecimal decimal(String s) {
        return s == null ? null : new BigDecimal(s.replace(",", "").trim());
    }
}
