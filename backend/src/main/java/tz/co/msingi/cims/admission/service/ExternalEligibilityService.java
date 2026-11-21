package tz.co.msingi.cims.admission.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.ApplicationChoice;
import tz.co.msingi.cims.admission.domain.WindowProgramme;
import tz.co.msingi.cims.admission.eligibility.EligibilityEngine;
import tz.co.msingi.cims.admission.eligibility.EligibilityResult;
import tz.co.msingi.cims.admission.service.AdmissionDtos.QualificationView;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetAwardClient;
import tz.co.msingi.cims.integration.necta.NectaClient;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.infra.JobBus;
import tz.co.msingi.cims.platform.infra.JobHandler;
import tz.co.msingi.cims.platform.infra.SharedCache;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The eligibility check of applicants selected by another body, before NACTVET verification (b107). The uploader of an import asks for
 * it; at sign-off each new application waits (PENDING) and a background job, for each one:
 * <ol>
 *   <li>reads the Form Four (and Form Six) results from NECTA when CIMS does not have them;</li>
 *   <li>looks up at NACTVET each earlier NTA award that was typed in, and keeps it verified when NACTVET has it under the applicant's
 *       names;</li>
 *   <li>tests the qualifications against the entry requirements of the programme the applicant was selected for.</li>
 * </ol>
 * The application becomes ELIGIBLE, and goes to NACTVET with the next submission, or NOT_ELIGIBLE with the reasons, and stays out of
 * it. The admissions office then corrects the qualifications (results from NECTA under another index number or year, an NTA award
 * looked up at NACTVET, a typed-in award accepted against the certificate, a wrong qualification removed) and the check runs again.
 */
@Slf4j
@Service
public class ExternalEligibilityService implements JobHandler {

    public static final String KIND = "external-eligibility";

    private final JdbcTemplate jdbc;
    private final ApplicationRepository applications;
    private final ApplicantRepository applicants;
    private final ApplicantQualificationRepository qualifications;
    private final NectaClient necta;
    private final NactvetAwardClient awards;
    private final EligibilityEngine engine;
    private final AuditService audit;
    private final JobBus bus;
    private final SharedCache cache;
    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public ExternalEligibilityService(JdbcTemplate jdbc, ApplicationRepository applications, ApplicantRepository applicants,
                                      ApplicantQualificationRepository qualifications, NectaClient necta, NactvetAwardClient awards,
                                      EligibilityEngine engine, AuditService audit, @Lazy JobBus bus, SharedCache cache, JobLock jobLock,
                                      TenantRepository tenants, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.applications = applications;
        this.applicants = applicants;
        this.qualifications = qualifications;
        this.necta = necta;
        this.awards = awards;
        this.engine = engine;
        this.audit = audit;
        this.bus = bus;
        this.cache = cache;
        this.jobLock = jobLock;
        this.tenants = tenants;
        this.write = new TransactionTemplate(txm);
        this.write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    // ------------------------------------------------------------------ views

    public record Row(Long applicationId, String referenceNo, String applicantName, String indexNumber, String programme, String selectedBy,
                      String externalRef, String state, String reasons, OffsetDateTime checkedAt, String checkedBy, String status) {
    }

    public record Counts(long pending, long eligible, long notEligible, long notChecked) {
    }

    public record Listing(Counts counts, List<Row> rows) {
    }

    public record Detail(Row row, Long applicantId, String phone, List<QualificationView> qualifications, EligibilityResult eligibility,
                         boolean editable) {
    }

    public record NectaRequest(String type, String indexNumber, Integer year) {
    }

    public record NtaRequest(String registrationNumber, Integer graduationYear) {
    }

    private static final String ROW_SELECT = """
            select ap.id, ap.reference_no, concat_ws(' ', a.first_name, a.middle_name, a.surname) as name,
                   a.necta_index_number || coalesce('/' || a.necta_exam_year, '') as idx, p.name as programme, ap.external_body, ap.external_ref,
                   ap.eligibility_check, ap.eligibility_reasons, ap.eligibility_checked_at, ap.eligibility_checked_by, ap.status
            from applications ap join applicants a on a.id = ap.applicant_id
            left join window_programmes wp on wp.id = ap.selected_window_programme_id left join programmes p on p.id = wp.programme_id
            where ap.source = 'EXTERNAL'""";

    /** The window's applicants selected by another body, with where their eligibility check stands. */
    public Listing list(Long windowId, String state, String q) {
        return read.execute(x -> {
            Map<String, Object> c = jdbc.queryForMap("""
                    select count(*) filter (where eligibility_check = 'PENDING') as pending, count(*) filter (where eligibility_check = 'ELIGIBLE') as eligible,
                           count(*) filter (where eligibility_check = 'NOT_ELIGIBLE') as not_eligible,
                           count(*) filter (where eligibility_check is null and status = 'SELECTED') as not_checked
                    from applications where source = 'EXTERNAL' and window_id = ?""", windowId);
            StringBuilder sql = new StringBuilder(ROW_SELECT).append(" and ap.window_id = ?");
            List<Object> args = new ArrayList<>(List.of(windowId));
            if (state != null && !state.isBlank()) {
                if (state.equalsIgnoreCase("NOT_CHECKED")) sql.append(" and ap.eligibility_check is null and ap.status = 'SELECTED'");
                else {
                    sql.append(" and ap.eligibility_check = ?");
                    args.add(state.trim().toUpperCase(Locale.ROOT));
                }
            }
            if (q != null && !q.isBlank()) {
                sql.append(" and (upper(concat_ws(' ', a.first_name, a.middle_name, a.surname)) like ? or upper(coalesce(a.necta_index_number, '')) like ?"
                        + " or upper(ap.reference_no) like ? or upper(coalesce(ap.external_ref, '')) like ?)");
                String like = "%" + q.trim().toUpperCase(Locale.ROOT) + "%";
                for (int i = 0; i < 4; i++) args.add(like);
            }
            sql.append(" order by case ap.eligibility_check when 'NOT_ELIGIBLE' then 0 when 'PENDING' then 1 else 2 end, a.surname, a.first_name limit 1000");
            List<Row> rows = jdbc.query(sql.toString(), (rs, i) -> row(rs), args.toArray());
            return new Listing(new Counts(n(c.get("pending")), n(c.get("eligible")), n(c.get("not_eligible")), n(c.get("not_checked"))), rows);
        });
    }

    public Detail detail(Long applicationId) {
        return read.execute(x -> {
            Application app = external(applicationId);
            Applicant a = app.getApplicant();
            Row r = jdbc.query(ROW_SELECT + " and ap.id = ?", rs -> rs.next() ? row(rs) : null, applicationId);
            EligibilityResult e = app.getChoices().stream().filter(c -> app.getSelectedWindowProgramme() != null
                    && c.getWindowProgramme().getId().equals(app.getSelectedWindowProgramme().getId())).map(ApplicationChoice::getEligibilityDetail)
                    .findFirst().orElse(null);
            return new Detail(r, a.getId(), a.getPhone(), qualifications.findByApplicantIdOrderByIdAsc(a.getId()).stream().map(QualificationView::of).toList(),
                    e, app.getStatus() == Application.Status.SELECTED);
        });
    }

    // ------------------------------------------------------------------ starting checks

    /** Called at sign-off of an import that asked for the check: its applications wait for it, and a worker starts after commit. */
    public void startForImport(Long batchId) {
        int n = jdbc.update("""
                update applications set eligibility_check = 'PENDING', eligibility_reasons = null
                where import_batch_id = ? and source = 'EXTERNAL' and status = 'SELECTED'""", batchId);
        if (n > 0) kickAfterCommit();
    }

    /** Checks (again) the window's selected applicants of other bodies that are not checked or not eligible. */
    public int checkWindow(Long windowId) {
        int n = write.execute(x -> {
            int m = jdbc.update("""
                    update applications set eligibility_check = 'PENDING'
                    where window_id = ? and source = 'EXTERNAL' and status = 'SELECTED' and coalesce(eligibility_check, '') <> 'ELIGIBLE'""", windowId);
            if (m > 0) audit.record("EXTERNAL_ELIGIBILITY_STARTED", "AdmissionWindow", windowId, Map.of("applicants", m));
            return m;
        });
        if (n > 0) bus.publish(KIND, TenantContext.require(), "");
        return n;
    }

    /** Checks one applicant again now (after their qualifications were corrected). */
    public Detail recheck(Long applicationId) {
        write.execute(x -> {
            Application app = external(applicationId);
            requireSelected(app);
            return null;
        });
        check(applicationId, CurrentUser.name());
        return detail(applicationId);
    }

    private void kickAfterCommit() {
        TenantContext.TenantInfo tenant = TenantContext.require();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    bus.publish(KIND, tenant, "");
                }
            });
        } else {
            bus.publish(KIND, tenant, "");
        }
    }

    // ------------------------------------------------------------------ correcting qualifications

    /** Results from NECTA under the index number and year the office gives (Form Four replaces the one CIMS had). */
    public Detail fetchNecta(Long applicationId, NectaRequest req) {
        if (req == null || req.type() == null || req.indexNumber() == null || req.indexNumber().isBlank() || req.year() == null) {
            throw new BusinessRuleException("NECTA_DETAILS_REQUIRED", "Give the examination (CSEE, ACSEE or a teacher qualification), the index number and the year");
        }
        ApplicantQualification.Type type;
        try {
            type = ApplicantQualification.Type.valueOf(req.type().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            type = null;
        }
        if (type == null || !type.fromNecta()) {
            throw new BusinessRuleException("INVALID_TYPE", "NECTA results are CSEE (Form Four), ACSEE (Form Six), or a teacher certificate or diploma (GATCE, GATSCEE, DSEE, DTE)");
        }
        ApplicantQualification.Type t = type;
        NectaIndex idx;
        try {
            idx = t.nectaTeacher() ? NectaIndex.parseTeacher(req.indexNumber(), req.year()) : NectaIndex.parse(req.indexNumber(), req.year());
        } catch (RuntimeException e) {
            throw new BusinessRuleException("INVALID_INDEX_NUMBER", e.getMessage());
        }
        NectaClient.ExamType exam = NectaClient.ExamType.valueOf(t.name());
        NectaClient.NectaResult r = necta.fetchResults(exam, idx.indexNumber(), idx.year())
                .orElseThrow(() -> new BusinessRuleException("NECTA_NOT_FOUND", "NECTA has no " + exam.label()
                        + " results for " + idx.indexNumber() + " (" + idx.year() + "). Check the index number, the year and the examination."));
        write.execute(x -> {
            Application app = external(applicationId);
            requireSelected(app);
            Applicant a = app.getApplicant();
            if (t == ApplicantQualification.Type.CSEE) {
                // the Form Four index number is who the applicant is: another applicant must not have it
                Integer other = jdbc.queryForObject("select count(*) from applicants where necta_index_number = ? and necta_exam_year = ? and id <> ?",
                        Integer.class, idx.indexNumber(), idx.year(), a.getId());
                if (other != null && other > 0) {
                    throw new BusinessRuleException("INDEX_NUMBER_TAKEN", "Another applicant in CIMS has " + idx.indexNumber() + " (" + idx.year() + ")");
                }
            }
            List<ApplicantQualification> same = qualifications.findByApplicantIdOrderByIdAsc(a.getId()).stream()
                    .filter(q -> q.getType() == t && (t == ApplicantQualification.Type.CSEE || q.getIndexNumber().equalsIgnoreCase(idx.indexNumber()))).toList();
            qualifications.deleteAll(same);
            qualifications.flush();
            qualifications.save(ApplicantProfileService.fromNecta(a, t, r));
            if (t == ApplicantQualification.Type.CSEE) {
                a.setNectaIndexNumber(idx.indexNumber());
                a.setNectaExamYear((short) idx.year());
            }
            ApplicantProfileService.takeSchool(a, t, r);
            applicants.save(a);
            audit.record("EXTERNAL_NECTA_RESULTS_SET", "Application", applicationId, Map.of("type", t.name(), "index", idx.indexNumber(), "year", idx.year()));
            return null;
        });
        return recheck(applicationId);
    }

    /** An earlier NTA award looked up at NACTVET; kept verified when it carries the applicant's names. */
    public Detail lookupNta(Long applicationId, NtaRequest req) {
        if (req == null || req.registrationNumber() == null || req.registrationNumber().isBlank() || req.graduationYear() == null) {
            throw new BusinessRuleException("NTA_DETAILS_REQUIRED", "Give the NACTVET registration number and the year of the award");
        }
        String reg = req.registrationNumber().trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "").replace('-', '/');
        // b124: the format and the years checked as for applicants, before NACTVET is asked
        if (!reg.matches("[A-Z]{1,4}\\d{3,5}/\\d{3,5}/\\d{4}|\\d{2}[A-Z]{2,5}\\d{3,6}[A-Z]{0,3}")) {
            throw new BusinessRuleException("INVALID_REGISTRATION_NUMBER", "Use NACTVET's format, e.g. NS0816/0129/2015");
        }
        ApplicantProfileService.notInFuture(req.graduationYear(), "The year of the award");
        if (reg.matches(".*/\\d{4}") && req.graduationYear() < Integer.parseInt(reg.substring(reg.length() - 4))) {
            throw new BusinessRuleException("INVALID_YEAR", "The year of the award cannot be before " + reg.substring(reg.length() - 4) + ", the year of the registration number");
        }
        NactvetAwardClient.NtaAward award = awards.fetchAward(reg, req.graduationYear())
                .orElseThrow(() -> new BusinessRuleException("NTA_AWARD_NOT_FOUND", "NACTVET has no NTA award " + reg + " for " + req.graduationYear()
                        + ". Check the registration number and the year, or accept the typed-in award against the certificate."));
        write.execute(x -> {
            Application app = external(applicationId);
            requireSelected(app);
            Applicant a = app.getApplicant();
            ApplicantProfileService.requireSameNames(a, award);
            if (award.ntaLevel() == null) throw new BusinessRuleException("NTA_LEVEL_UNKNOWN", "NACTVET did not give the NTA level of this award");
            qualifications.deleteAll(qualifications.findByApplicantIdOrderByIdAsc(a.getId()).stream()
                    .filter(q -> q.getType() == ApplicantQualification.Type.NTA && q.getIndexNumber().equalsIgnoreCase(reg)).toList());
            qualifications.flush();
            qualifications.save(fromNactvet(a, reg, req.graduationYear(), award));
            audit.record("EXTERNAL_NTA_AWARD_SET", "Application", applicationId, Map.of("registrationNumber", reg, "level", award.ntaLevel()));
            return null;
        });
        return recheck(applicationId);
    }

    /** Takes a wrong qualification off the applicant. */
    public Detail removeQualification(Long applicationId, Long qualificationId) {
        write.execute(x -> {
            Application app = external(applicationId);
            requireSelected(app);
            ApplicantQualification q = qualifications.findById(qualificationId)
                    .filter(z -> z.getApplicant().getId().equals(app.getApplicant().getId()))
                    .orElseThrow(() -> new NotFoundException("Qualification", qualificationId));
            qualifications.delete(q);
            audit.record("EXTERNAL_QUALIFICATION_REMOVED", "Application", applicationId, Map.of("type", q.getType().name(), "number", q.getIndexNumber()));
            return null;
        });
        return recheck(applicationId);
    }

    // ------------------------------------------------------------------ the check

    @Override
    public String kind() {
        return KIND;
    }

    /** Applicants checked at the same time (b120): their look-ups at NECTA and NACTVET go together, so 354 take minutes, not an hour. */
    static final int AT_ONCE = 6;

    /** Works through the college's applicants waiting for the check, several at a time; one worker per college across instances. */
    @Override
    public void handle(String payload) {
        TenantContext.TenantInfo tenant = TenantContext.require();
        String lock = KIND + ":" + tenant.id();
        Optional<String> token = cache.lock(lock, Duration.ofHours(2));
        if (token.isEmpty()) return;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(AT_ONCE);
        try {
            for (int guard = 0; guard < 20_000; guard++) {
                List<Long> next = read.execute(x -> jdbc.queryForList("select id from applications where eligibility_check = 'PENDING' order by id limit ?",
                        Long.class, AT_ONCE));
                if (next.isEmpty()) return;
                List<java.util.concurrent.Callable<Void>> work = next.stream().<java.util.concurrent.Callable<Void>>map(id -> () -> {
                    TenantContext.runAs(tenant, () -> check(id, "CIMS"));
                    return null;
                }).toList();
                try {
                    pool.invokeAll(work);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                // check() never leaves an applicant PENDING; should one stay so, stop rather than ask again and again
                Integer still = read.execute(x -> jdbc.queryForObject("select count(*) from applications where eligibility_check = 'PENDING' and id = any(?)",
                        Integer.class, (Object) next.toArray(Long[]::new)));
                if (still != null && still == next.size()) return;
            }
        } finally {
            pool.shutdownNow();
            cache.unlock(lock, token.get());
        }
    }

    /** Every two minutes: colleges with applicants waiting for the check get a worker (after a restart, or a lost job). */
    @Scheduled(cron = "${cims.admission.external-eligibility-cron:40 */2 * * * *}", zone = "Africa/Dar_es_Salaam")
    public void sweep() {
        jobLock.runOnce("external-eligibility-sweep", Duration.ofSeconds(90), Duration.ofSeconds(20), () -> {
            for (Tenant t : tenants.findAll()) {
                if (!"ACTIVE".equals(t.getStatus())) continue;
                TenantContext.TenantInfo info = new TenantContext.TenantInfo(t.getId(), t.getCode());
                try {
                    Boolean waiting = TenantContext.callAs(info, () -> read.execute(x -> jdbc.queryForObject(
                            "select exists (select 1 from applications where eligibility_check = 'PENDING')", Boolean.class)));
                    if (Boolean.TRUE.equals(waiting)) bus.publish(KIND, info, "");
                } catch (RuntimeException e) {
                    log.warn("Eligibility checks of {} not looked at: {}", t.getCode(), e.getMessage());
                }
            }
        });
    }

    /**
     * One applicant: results from NECTA and awards from NACTVET first (outside the database transaction), then the test against the
     * programme's entry requirements. Never throws: what could not be done becomes a reason.
     */
    void check(Long applicationId, String by) {
        List<String> notes = new ArrayList<>();
        try {
            Map<String, Object> who = read.execute(x -> jdbc.queryForMap("""
                    select a.id, a.necta_index_number, a.necta_exam_year from applications ap join applicants a on a.id = ap.applicant_id where ap.id = ?""",
                    applicationId));
            Long applicantId = ((Number) who.get("id")).longValue();
            List<ApplicantQualification> have = read.execute(x -> {
                List<ApplicantQualification> l = qualifications.findByApplicantIdOrderByIdAsc(applicantId);
                l.forEach(q -> q.getSubjects().size());
                return l;
            });
            // 1. Form Four from NECTA
            if (have.stream().noneMatch(q -> q.getType() == ApplicantQualification.Type.CSEE && q.isVerified())) {
                String index = (String) who.get("necta_index_number");
                Number year = (Number) who.get("necta_exam_year");
                if (index == null || year == null) {
                    notes.add("No Form Four index number: give it with Results from NECTA");
                } else {
                    try {
                        Optional<NectaClient.NectaResult> r = necta.fetchResults(NectaClient.ExamType.CSEE, index, year.intValue());
                        if (r.isPresent()) {
                            write.execute(x -> {
                                Applicant a = applicants.findById(applicantId).orElseThrow();
                                qualifications.save(ApplicantProfileService.fromNecta(a, ApplicantQualification.Type.CSEE, r.get()));
                                ApplicantProfileService.takeSchool(a, ApplicantQualification.Type.CSEE, r.get());
                                return null;
                            });
                        } else {
                            // b129: the year one either side, or S and P swapped - kept only when NECTA's candidate is the applicant
                            Optional<Found> f = chase(read.execute(x -> applicants.findById(applicantId).orElseThrow()), NectaClient.ExamType.CSEE, index, year.intValue());
                            if (f.isPresent()) {
                                Found ok = f.get();
                                write.execute(x -> {
                                    Applicant a = applicants.findById(applicantId).orElseThrow();
                                    boolean free = jdbc.queryForObject("select count(*) from applicants where necta_index_number = ? and necta_exam_year = ? and id <> ?",
                                            Integer.class, ok.index(), ok.year(), applicantId) == 0;
                                    if (free) {
                                        a.setNectaIndexNumber(ok.index());
                                        a.setNectaExamYear((short) ok.year());
                                    }
                                    qualifications.save(ApplicantProfileService.fromNecta(a, ApplicantQualification.Type.CSEE, ok.result()));
                                    ApplicantProfileService.takeSchool(a, ApplicantQualification.Type.CSEE, ok.result());
                                    return null;
                                });
                                notes.add("Form Four found at NECTA as " + ok.index() + " (" + ok.year() + "), not " + index + " (" + year + "): corrected");
                            } else {
                                notes.add("NECTA has no Form Four results for " + index + " (" + year + "), nor in " + (year.intValue() - 1) + " or "
                                        + (year.intValue() + 1) + ": correct the index number or year");
                            }
                        }
                    } catch (RuntimeException e) {
                        notes.add("NECTA could not be reached for the Form Four results: check again later");
                    }
                }
            }
            // 1b. teacher certificates and diplomas typed in (b120): looked up at NECTA; kept when they carry the applicant's names
            for (ApplicantQualification q : have) {
                if (!q.getType().nectaTeacher() || q.isVerified() || q.getCheckStatus() == ApplicantQualification.CheckStatus.REJECTED) continue;
                NectaClient.ExamType exam = NectaClient.ExamType.valueOf(q.getType().name());
                if (q.getExamYear() == null) {
                    notes.add(exam.label() + " " + q.getIndexNumber() + " has no year: give it with Results from NECTA");
                    continue;
                }
                try {
                    Optional<NectaClient.NectaResult> r = necta.fetchResults(exam, q.getIndexNumber(), q.getExamYear());
                    if (r.isEmpty()) {
                        // b129: the other teacher examinations that year, then the same one the year either side
                        Optional<Found> f = chase(read.execute(x -> applicants.findById(applicantId).orElseThrow()), exam, q.getIndexNumber(), q.getExamYear());
                        if (f.isPresent()) {
                            Found ok = f.get();
                            write.execute(x -> {
                                Applicant a = applicants.findById(applicantId).orElseThrow();
                                qualifications.deleteById(q.getId());
                                qualifications.flush();
                                qualifications.save(ApplicantProfileService.fromNecta(a, ApplicantQualification.Type.valueOf(ok.exam().name()), ok.result()));
                                return null;
                            });
                            notes.add(ok.exam().label() + " found at NECTA as " + ok.index() + " (" + ok.year() + "), not " + exam.name() + " " + q.getIndexNumber()
                                    + " (" + q.getExamYear() + "): corrected");
                            continue;
                        }
                        notes.add("NECTA has no teacher results for " + q.getIndexNumber() + " (" + q.getExamYear() + ") under GATCE, GATSCEE, DSEE or DTE, nor in "
                                + (q.getExamYear() - 1) + " or " + (q.getExamYear() + 1) + ": correct the index number or year with Results from NECTA");
                        continue;
                    }
                    write.execute(x -> {
                        Applicant a = applicants.findById(applicantId).orElseThrow();
                        if (!sameNames(a, r.get())) {
                            notes.add(exam.label() + " " + q.getIndexNumber() + " at NECTA is " + r.get().candidateName() + ", not the applicant");
                            return null;
                        }
                        qualifications.deleteById(q.getId());
                        qualifications.flush();
                        qualifications.save(ApplicantProfileService.fromNecta(a, q.getType(), r.get()));
                        return null;
                    });
                } catch (RuntimeException e) {
                    notes.add("NECTA could not be reached for " + exam.label() + " " + q.getIndexNumber() + ": check again later");
                }
            }
            // 2. earlier NTA awards typed in: looked up at NACTVET
            for (ApplicantQualification q : have) {
                if (q.getType() != ApplicantQualification.Type.NTA || q.isVerified() || q.getSource() != ApplicantQualification.Source.MANUAL
                        || q.getCheckStatus() == ApplicantQualification.CheckStatus.REJECTED) continue;
                if (q.getExamYear() == null) {
                    notes.add("NTA award " + q.getIndexNumber() + " has no year: look it up at NACTVET with its year, or accept it against the certificate");
                    continue;
                }
                try {
                    Optional<NactvetAwardClient.NtaAward> award = awards.fetchAward(q.getIndexNumber(), q.getExamYear());
                    if (award.isEmpty()) {
                        notes.add("NACTVET has no NTA award " + q.getIndexNumber() + " for " + q.getExamYear()
                                + ": correct it and look it up, or accept it against the certificate");
                        continue;
                    }
                    write.execute(x -> {
                        Applicant a = applicants.findById(applicantId).orElseThrow();
                        try {
                            ApplicantProfileService.requireSameNames(a, award.get());
                        } catch (BusinessRuleException e) {
                            notes.add("NTA award " + q.getIndexNumber() + " at NACTVET carries other names than the applicant's");
                            return null;
                        }
                        if (award.get().ntaLevel() == null) {
                            notes.add("NACTVET did not give the level of NTA award " + q.getIndexNumber());
                            return null;
                        }
                        qualifications.deleteById(q.getId());
                        qualifications.flush();
                        qualifications.save(fromNactvet(a, q.getIndexNumber(), q.getExamYear().intValue(), award.get()));
                        return null;
                    });
                } catch (RuntimeException e) {
                    notes.add("NACTVET could not be reached for NTA award " + q.getIndexNumber() + ": check again later");
                }
            }
            // 3. the programme's entry requirements
            write.execute(x -> {
                Application app = applications.findById(applicationId).orElseThrow();
                if (app.getStatus() != Application.Status.SELECTED) {
                    app.setEligibilityCheck(null);
                    return null;
                }
                WindowProgramme wp = app.getSelectedWindowProgramme();
                List<EligibilityEngine.Qualification> quals = qualifications.findByApplicantIdOrderByIdAsc(app.getApplicant().getId()).stream()
                        .map(ApplicantQualification::toEngine).toList();
                EligibilityResult r = engine.evaluate(wp.getProgramme().getAwardFamily().name(), wp.getProgramme().entryLevel(), wp.getEntryRules(), quals);
                for (ApplicationChoice c : app.getChoices()) {
                    if (c.getWindowProgramme().getId().equals(wp.getId())) {
                        c.setEligible(r.eligible());
                        c.setEligibilityDetail(r);
                    }
                }
                List<String> reasons = new ArrayList<>();
                if (!r.eligible()) reasons.add(r.summary());
                reasons.addAll(notes);
                String text = String.join(" · ", reasons);
                app.setEligibilityCheck(r.eligible() ? "ELIGIBLE" : "NOT_ELIGIBLE");
                app.setEligibilityReasons(text.isEmpty() ? null : text.length() > 2000 ? text.substring(0, 2000) : text);
                app.setEligibilityCheckedAt(OffsetDateTime.now());
                app.setEligibilityCheckedBy(by);
                applications.save(app);
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("eligible", r.eligible());
                if (!text.isEmpty()) details.put("reasons", text);
                audit.recordAs(null, by, "EXTERNAL_ELIGIBILITY_CHECKED", "Application", applicationId, details);
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("Eligibility check of application {} failed: {}", applicationId, e.getMessage(), e);
            write.execute(x -> jdbc.update("""
                    update applications set eligibility_check = 'NOT_ELIGIBLE', eligibility_reasons = ?, eligibility_checked_at = now(), eligibility_checked_by = ?
                    where id = ?""", "The check could not be completed: " + e.getMessage(), by, applicationId));
        }
    }

    // ------------------------------------------------------------------ helpers

    /** What NECTA had under another examination, year or letter (b129). */
    record Found(NectaClient.ExamType exam, String index, int year, NectaClient.NectaResult result) {
    }

    /**
     * Looks for a number NECTA did not have as given (b129), in the places a typing mistake puts it: a teacher number under the other
     * teacher examinations that year, then under the same one the year before and after; a Form Four number the year before and after,
     * then with S and P swapped. Kept only when NECTA's candidate carries the applicant's names. Never fails: NECTA not answering is
     * the same as not found.
     */
    Optional<Found> chase(Applicant a, NectaClient.ExamType exam, String index, int year) {
        List<Found> tries = new ArrayList<>();
        if (exam.teacher()) {
            for (NectaClient.ExamType other : NectaClient.ExamType.teacherExams()) if (other != exam) tries.add(new Found(other, index, year, null));
            tries.add(new Found(exam, index, year - 1, null));
            tries.add(new Found(exam, index, year + 1, null));
        } else {
            tries.add(new Found(exam, index, year - 1, null));
            tries.add(new Found(exam, index, year + 1, null));
            if (index.startsWith("S") || index.startsWith("P")) tries.add(new Found(exam, (index.startsWith("S") ? "P" : "S") + index.substring(1), year, null));
        }
        for (Found t : tries) {
            if (t.year() < NectaIndex.FIRST_YEAR || t.year() > java.time.Year.now().getValue()) continue;
            try {
                Optional<NectaClient.NectaResult> r = necta.fetchResults(t.exam(), t.index(), t.year());
                if (r.isPresent() && sameNames(a, r.get())) return Optional.of(new Found(t.exam(), t.index(), t.year(), r.get()));
            } catch (RuntimeException e) {
                // as not found
            }
        }
        return Optional.empty();
    }

    /** NECTA's candidate is the applicant: the first name and one more name are the same (b122, as for applicants). */
    static boolean sameNames(Applicant a, NectaClient.NectaResult r) {
        return ApplicantProfileService.namesMatch(ApplicantProfileService.tokens(a.getFirstName(), a.getMiddleName(), a.getSurname()),
                ApplicantProfileService.tokens(r.firstName(), r.middleName(), r.surname()));
    }

    private static ApplicantQualification fromNactvet(Applicant a, String reg, Integer year, NactvetAwardClient.NtaAward award) {
        ApplicantQualification q = new ApplicantQualification();
        q.setApplicant(a);
        q.setType(ApplicantQualification.Type.NTA);
        q.setIndexNumber(reg);
        q.setExamYear(year.shortValue());
        q.setAwardLevel(award.ntaLevel().shortValue());
        q.setAwardName(award.programme());
        q.setInstitution(award.institution());
        q.setCentreName(award.institution());
        q.setGpa(award.gpa());
        q.setClassAward(award.classAward());
        String name = String.join(" ", java.util.stream.Stream.of(award.firstName(), award.middleName(), award.surname())
                .filter(x -> x != null && !x.isBlank()).toList());
        q.setCandidateName(name.isEmpty() ? null : name);
        q.setSource(ApplicantQualification.Source.NACTVET);
        q.verifiedAtSource();
        award.modules().forEach(m -> q.addSubject(m.code() == null ? "" : m.code(), m.name() == null ? "" : m.name(),
                m.grade() == null ? "-" : m.grade(), m.credits() == null ? null : m.credits().shortValue()));
        return q;
    }

    private Application external(Long id) {
        Application app = applications.findById(id).orElseThrow(() -> new NotFoundException("Application", id));
        if (!"EXTERNAL".equals(jdbc.queryForObject("select source from applications where id = ?", String.class, id))) {
            throw new BusinessRuleException("NOT_EXTERNAL", "This application was not selected by another body");
        }
        return app;
    }

    private static void requireSelected(Application app) {
        if (app.getStatus() != Application.Status.SELECTED) {
            throw new BusinessRuleException("ALREADY_SENT", "This applicant has gone on to NACTVET verification: the qualifications are no longer changed here");
        }
    }

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                rs.getString(8), rs.getString(9), rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant().atOffset(java.time.ZoneOffset.UTC),
                rs.getString(11), rs.getString(12));
    }

    private static long n(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
