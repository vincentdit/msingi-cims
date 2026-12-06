package tz.co.msingi.cims.exams.nactvet;

import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.curriculum.CurriculumRepositories.SemesterRepository;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.curriculum.Semester;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.exams.ExamAccess;
import tz.co.msingi.cims.integration.nactvet.NactvetMarksClient;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.infra.JobBus;
import tz.co.msingi.cims.platform.infra.JobHandler;
import tz.co.msingi.cims.platform.infra.SharedCache;
import tz.co.msingi.cims.platform.jobs.JobLock;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Module marks at NACTVET checked against CIMS's for a whole class (b108). A background job (on the {@link JobBus}) asks NACTVET's
 * ca-components and se-results about every student of a programme registered for a semester, twenty at a time, and keeps the answers
 * where the marks dialog keeps them. The job remembers the last student it finished, so a stop, a failure or a restart carries on from
 * there. The page then compares each student's module CA and SE in CIMS with NACTVET's and gives the upload workbook in NACTVET's
 * terms (registration number, examination number, module code, CA out of the CA weight, written and practical papers in per cent, SE
 * out of the SE weight), either for the whole class or only the rows NACTVET does not have right.
 */
@Slf4j
@Service
public class NactvetMarksCheckService implements JobHandler {

    public static final String KIND = "nactvet-marks-check";
    static final int CHUNK = 20;
    static final int STALE_MINUTES = 10;
    /** NACTVET rounds marks to two places; a difference this small is the same mark. */
    static final BigDecimal TOLERANCE = new BigDecimal("0.05");
    static final Set<String> TO_FIX = Set.of("DIFFERENT", "NOT_AT_NACTVET");

    private final JdbcTemplate jdbc;
    private final NactvetMarksClient nactvet;
    private final NactvetMarksService marks;
    private final NactvetCurriculumImporter curricula;
    private final SemesterRepository semesters;
    private final ProgrammeRepository programmes;
    private final ExamAccess access;
    private final AuditService audit;
    private final JobBus bus;
    private final SharedCache cache;
    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public NactvetMarksCheckService(JdbcTemplate jdbc, NactvetMarksClient nactvet, NactvetMarksService marks, NactvetCurriculumImporter curricula,
                                    SemesterRepository semesters, ProgrammeRepository programmes, ExamAccess access, AuditService audit,
                                    @Lazy JobBus bus, SharedCache cache, JobLock jobLock, TenantRepository tenants, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.nactvet = nactvet;
        this.marks = marks;
        this.curricula = curricula;
        this.semesters = semesters;
        this.programmes = programmes;
        this.access = access;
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

    public record Check(Long id, Long semesterId, Long programmeId, String intake, String status, int students, int asked, int failed, String message,
                        String requestedBy, OffsetDateTime requestedAt, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    public record ModuleSummary(String moduleCode, String moduleName, int students, int same, int different, int notAtNactvet, int notInCims,
                                int notChecked) {
    }

    public record Line(Long studentId, String registrationNo, String nactvetRegNo, String name, String level, String moduleCode, String moduleName,
                       BigDecimal cimsCa, BigDecimal nactvetCa, BigDecimal cimsSe, BigDecimal nactvetSe, String nactvetSeStatus, String outcome,
                       String note) {
    }

    public record Comparison(Long semesterId, Long programmeId, String programme, String nactvetProgrammeId, String academicYear, String nactvetSemester,
                             int students, int studentsAsked, int studentsFailed, Map<String, Integer> totals, List<ModuleSummary> modules,
                             List<Line> lines, Check latest) {
    }

    public record File(String filename, byte[] content) {
    }

    // ------------------------------------------------------------------ starting, stopping

    /** Queues a check of the whole class at NACTVET; one at a time per semester and programme. */
    public Check start(Long semesterId, Long programmeId, String intakeIn) {
        access.require("check marks at NACTVET", ExamAccess.EXAMS_OFFICE);
        String intake = intakeIn == null || intakeIn.isBlank() ? "SEPT" : intakeIn.trim().toUpperCase(Locale.ROOT);
        if (!intake.equals("SEPT") && !intake.equals("MARCH")) throw new BusinessRuleException("INTAKE_INVALID", "The intake is SEPT or MARCH");
        String by = CurrentUser.name();
        Long id = write.execute(x -> {
            Semester sem = semester(semesterId);
            Programme p = programme(programmeId);
            requireAtNactvet(sem, p);
            Integer n = jdbc.queryForObject("""
                    select count(*) from semester_registrations sr join students s on s.id = sr.student_id
                    where sr.semester_id = ? and sr.status = 'APPROVED' and s.programme_id = ?""", Integer.class, semesterId, programmeId);
            if (n == null || n == 0) throw new BusinessRuleException("NO_STUDENTS", "No students of this programme are registered for the semester");
            Long newId;
            try {
                newId = jdbc.queryForObject("""
                        insert into nactvet_marks_checks (tenant_id, semester_id, programme_id, intake, status, students, requested_by_name)
                        values (cims_current_tenant(), ?, ?, ?, 'QUEUED', ?, ?) returning id""", Long.class, semesterId, programmeId, intake, n, by);
            } catch (DuplicateKeyException e) {
                throw new BusinessRuleException("CHECK_RUNNING", "A check of this class at NACTVET is already going on");
            }
            audit.record("NACTVET_MARKS_CHECK_STARTED", "Semester", semesterId, Map.of("programme", programmeId, "students", n, "intake", intake));
            return newId;
        });
        kickAfterCommit();
        return check(id);
    }

    /** Carries on a stopped or failed check from the last student it finished. */
    public Check resume(Long id) {
        access.require("check marks at NACTVET", ExamAccess.EXAMS_OFFICE);
        write.execute(x -> {
            Map<String, Object> c = row(id);
            String st = (String) c.get("status");
            if (!st.equals("FAILED") && !st.equals("STOPPED")) throw new BusinessRuleException("NOT_STOPPED", "Only a stopped or failed check can carry on");
            try {
                jdbc.update("update nactvet_marks_checks set status = 'QUEUED', finished_at = null, message = null where id = ?", id);
            } catch (DuplicateKeyException e) {
                throw new BusinessRuleException("CHECK_RUNNING", "A check of this class at NACTVET is already going on");
            }
            return null;
        });
        kickAfterCommit();
        return check(id);
    }

    public Check stop(Long id) {
        access.require("check marks at NACTVET", ExamAccess.EXAMS_OFFICE);
        write.execute(x -> {
            row(id);
            jdbc.update("""
                    update nactvet_marks_checks set status = 'STOPPED', finished_at = now(), message = 'Stopped by ' || ?
                    where id = ? and status in ('QUEUED', 'RUNNING')""", CurrentUser.name(), id);
            return null;
        });
        return check(id);
    }

    public Check check(Long id) {
        access.require("check marks at NACTVET", ExamAccess.EXAMS_OFFICE);
        return read.execute(x -> toCheck(row(id)));
    }

    public Optional<Check> latest(Long semesterId, Long programmeId) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "select * from nactvet_marks_checks where semester_id = ? and programme_id = ? order by id desc limit 1", semesterId, programmeId);
        return r.isEmpty() ? Optional.empty() : Optional.of(toCheck(r.get(0)));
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

    // ------------------------------------------------------------------ the job

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public void handle(String payload) {
        TenantContext.TenantInfo tenant = TenantContext.require();
        String lock = KIND + ":" + tenant.id();
        Optional<String> token = cache.lock(lock, Duration.ofHours(2));
        if (token.isEmpty()) return;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Long id = write.execute(x -> {
                    List<Long> q = jdbc.queryForList(
                            "select id from nactvet_marks_checks where status = 'QUEUED' order by id limit 1 for update skip locked", Long.class);
                    if (q.isEmpty()) return null;
                    jdbc.update("update nactvet_marks_checks set status = 'RUNNING', started_at = coalesce(started_at, now()), heartbeat_at = now() where id = ?",
                            q.get(0));
                    return q.get(0);
                });
                if (id == null) break;
                try {
                    run(id);
                } catch (RuntimeException e) {
                    log.warn("NACTVET marks check {} failed: {}", id, e.getMessage());
                    String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    write.execute(x -> jdbc.update("""
                            update nactvet_marks_checks set status = 'FAILED', finished_at = now(), message = ? where id = ? and status = 'RUNNING'""",
                            NactvetMarksService.cut(m, 900), id));
                }
            }
        } finally {
            cache.unlock(lock, token.get());
        }
        Boolean more = read.execute(x -> jdbc.queryForObject("select exists (select 1 from nactvet_marks_checks where status = 'QUEUED')", Boolean.class));
        if (Boolean.TRUE.equals(more)) bus.publish(KIND, tenant, "");
    }

    private void run(Long id) {
        record Ask(Long id, String regNo, String level) {
        }
        record Ctx(Long semesterId, Long programmeId, String nactvetId, String year, String semester, String intake, List<String> levels) {
        }
        Ctx ctx = read.execute(x -> {
            Map<String, Object> c = row(id);
            Semester sem = semester(((Number) c.get("semester_id")).longValue());
            Programme p = programme(((Number) c.get("programme_id")).longValue());
            String pid = requireAtNactvet(sem, p);
            return new Ctx(sem.getId(), p.getId(), pid, NactvetCurriculumImporter.nactvetYear(sem.getAcademicYear()), NactvetMarksService.nactvetSemester(sem),
                    (String) c.get("intake"), NactvetCurriculumImporter.levels(p));
        });
        while (true) {
            long after = read.execute(x -> jdbc.queryForObject("select last_student_id from nactvet_marks_checks where id = ?", Long.class, id));
            List<Ask> asks = read.execute(x -> jdbc.query("""
                    select s.id, coalesce(nullif(s.nactvet_reg_no, ''), s.registration_no) as reg_no, sr.year_of_study
                    from semester_registrations sr join students s on s.id = sr.student_id
                    where sr.semester_id = ? and sr.status = 'APPROVED' and s.programme_id = ? and s.id > ? order by s.id limit ?""",
                    (rs, i) -> new Ask(rs.getLong("id"), rs.getString("reg_no"), NactvetMarksService.level(ctx.levels(), rs.getInt("year_of_study"))),
                    ctx.semesterId(), ctx.programmeId(), after, CHUNK));
            if (asks.isEmpty()) break;
            int failed = 0, unreachable = 0;
            for (Ask a : asks) {
                if (a.regNo() == null || a.regNo().isBlank()) {
                    failed++;
                    write.execute(x -> {
                        marks.asked(a.id(), ctx.semesterId(), true, "The student has no registration number");
                        return null;
                    });
                    continue;
                }
                NactvetMarksClient.Answer ca, se;
                try {
                    ca = nactvet.caComponents(ctx.nactvetId(), ctx.year(), a.regNo(), a.level(), ctx.semester(), ctx.intake());
                    se = nactvet.seResults(ctx.nactvetId(), ctx.year(), a.regNo(), a.level(), ctx.semester(), ctx.intake());
                } catch (RuntimeException e) {
                    failed++;
                    if (e instanceof NactvetUnavailableException) unreachable++;
                    String m = e.getMessage();
                    write.execute(x -> {
                        marks.asked(a.id(), ctx.semesterId(), true, m);
                        return null;
                    });
                    continue;
                }
                String msg = ca.rows().isEmpty() && se.rows().isEmpty()
                        ? (ca.message() != null ? ca.message() : se.message() != null ? se.message() : "NACTVET has no marks for this student") : null;
                write.execute(x -> {
                    marks.keep(a.id(), ctx.semesterId(), a.level(), ca, se);
                    marks.asked(a.id(), ctx.semesterId(), false, msg);
                    return null;
                });
            }
            if (unreachable == asks.size()) {
                // NACTVET did not answer for anyone in the batch: stop here and carry on from this batch later
                throw new NactvetUnavailableException("NACTVET could not be reached. Carry on later from where it stopped.", null);
            }
            long last = asks.get(asks.size() - 1).id();
            int f = failed, n = asks.size();
            String status = write.execute(x -> {
                jdbc.update("""
                        update nactvet_marks_checks set last_student_id = ?, asked = asked + ?, failed = failed + ?, heartbeat_at = now() where id = ?""",
                        last, n, f, id);
                return jdbc.queryForObject("select status from nactvet_marks_checks where id = ?", String.class, id);
            });
            if (!"RUNNING".equals(status)) return;
        }
        write.execute(x -> {
            Map<String, Object> c = row(id);
            int asked = ((Number) c.get("asked")).intValue(), failed = ((Number) c.get("failed")).intValue();
            jdbc.update("""
                    update nactvet_marks_checks set status = 'DONE', finished_at = now(), heartbeat_at = now(), message = ? where id = ? and status = 'RUNNING'""",
                    "NACTVET was asked about " + asked + " student(s)" + (failed > 0 ? "; " + failed + " could not be asked" : "") + ".", id);
            audit.record("NACTVET_MARKS_CHECK_DONE", "Semester", ctx.semesterId(), Map.of("programme", ctx.programmeId(), "asked", asked, "failed", failed));
            return null;
        });
    }

    /** Puts back in the queue checks whose worker stopped (server restart) and gives colleges with checks waiting a worker. */
    @Scheduled(cron = "${cims.exams.nactvet-marks-check-cron:50 */2 * * * *}", zone = "Africa/Dar_es_Salaam")
    public void sweep() {
        jobLock.runOnce("nactvet-marks-check-sweep", Duration.ofSeconds(90), Duration.ofSeconds(20), this::sweepNow);
    }

    public void sweepNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            TenantContext.TenantInfo info = new TenantContext.TenantInfo(t.getId(), t.getCode());
            try {
                Boolean waiting = TenantContext.callAs(info, () -> write.execute(x -> {
                    jdbc.update("""
                            update nactvet_marks_checks set status = 'QUEUED',
                              message = 'Carrying on from where it stopped (the server restarted or the worker stopped).'
                            where status = 'RUNNING' and coalesce(heartbeat_at, started_at, requested_at) < now() - make_interval(mins => ?)""", STALE_MINUTES);
                    return jdbc.queryForObject("select exists (select 1 from nactvet_marks_checks where status = 'QUEUED')", Boolean.class);
                }));
                if (Boolean.TRUE.equals(waiting)) bus.publish(KIND, info, "");
            } catch (RuntimeException e) {
                log.warn("NACTVET marks checks of {} not looked at: {}", t.getCode(), e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ the comparison

    public Comparison comparison(Long semesterId, Long programmeId, String outcome) {
        access.require("check marks at NACTVET", ExamAccess.EXAMS_OFFICE);
        return read.execute(x -> compare(semesterId, programmeId, outcome));
    }

    private Comparison compare(Long semesterId, Long programmeId, String outcome) {
        Semester sem = semester(semesterId);
        Programme p = programme(programmeId);
        List<String> levels = NactvetCurriculumImporter.levels(p);
        Map<String, Object> counts = jdbc.queryForMap("""
                select count(*) as students,
                       count(a.student_id) as asked,
                       count(a.student_id) filter (where a.failed) as failed
                from semester_registrations sr join students s on s.id = sr.student_id
                left join nactvet_marks_asked a on a.student_id = s.id and a.semester_id = sr.semester_id
                where sr.semester_id = ? and sr.status = 'APPROVED' and s.programme_id = ?""", semesterId, programmeId);
        List<Line> all = jdbc.query("""
                with people as (
                  select s.id, s.registration_no, s.nactvet_reg_no, concat_ws(' ', s.first_name, s.middle_name, s.surname) as name, sr.year_of_study
                  from semester_registrations sr join students s on s.id = sr.student_id
                  where sr.semester_id = ? and sr.status = 'APPROVED' and s.programme_id = ?),
                cims as (
                  select r.student_id, upper(m.code) as code, m.title, r.ca_total, r.se_total
                  from module_results r join module_offerings o on o.id = r.offering_id join modules m on m.id = o.module_id
                  where o.semester_id = ? and r.student_id in (select id from people)),
                nac as (
                  select n.student_id, upper(n.module_code) as code, n.module_name, n.ca_total, n.se_total, n.se_status
                  from nactvet_student_marks n where n.semester_id = ? and n.student_id in (select id from people))
                select p.id, p.registration_no, p.nactvet_reg_no, p.name, p.year_of_study, coalesce(c.code, n.code) as code,
                       coalesce(c.title, n.module_name) as title, c.ca_total as cims_ca, n.ca_total as nactvet_ca, c.se_total as cims_se,
                       n.se_total as nactvet_se, n.se_status, (c.student_id is not null) as in_cims, (n.student_id is not null) as at_nactvet,
                       a.student_id is not null and not a.failed as asked, a.message
                from cims c full join nac n on n.student_id = c.student_id and n.code = c.code
                join people p on p.id = coalesce(c.student_id, n.student_id)
                left join nactvet_marks_asked a on a.student_id = p.id and a.semester_id = ?
                order by p.registration_no, code""", (rs, i) -> {
            BigDecimal cCa = rs.getBigDecimal("cims_ca"), nCa = rs.getBigDecimal("nactvet_ca"), cSe = rs.getBigDecimal("cims_se"), nSe = rs.getBigDecimal("nactvet_se");
            boolean inCims = rs.getBoolean("in_cims"), atNactvet = rs.getBoolean("at_nactvet"), asked = rs.getBoolean("asked");
            String[] o = outcome(inCims, atNactvet, asked, cCa, nCa, cSe, nSe, rs.getString("se_status"), rs.getString("message"));
            return new Line(rs.getLong("id"), rs.getString("registration_no"), rs.getString("nactvet_reg_no"), rs.getString("name"),
                    NactvetMarksService.level(levels, rs.getInt("year_of_study")), rs.getString("code"), rs.getString("title"), cCa, nCa, cSe, nSe,
                    rs.getString("se_status"), o[0], o[1]);
        }, semesterId, programmeId, semesterId, semesterId, semesterId);
        Map<String, Integer> totals = new LinkedHashMap<>();
        for (String k : List.of("SAME", "DIFFERENT", "NOT_AT_NACTVET", "NOT_IN_CIMS", "NOT_CHECKED")) totals.put(k, 0);
        Map<String, int[]> byModule = new TreeMap<>();
        Map<String, String> names = new HashMap<>();
        for (Line l : all) {
            totals.merge(l.outcome(), 1, Integer::sum);
            int[] m = byModule.computeIfAbsent(l.moduleCode(), k -> new int[6]);
            names.putIfAbsent(l.moduleCode(), l.moduleName());
            m[0]++;
            switch (l.outcome()) {
                case "SAME" -> m[1]++;
                case "DIFFERENT" -> m[2]++;
                case "NOT_AT_NACTVET" -> m[3]++;
                case "NOT_IN_CIMS" -> m[4]++;
                default -> m[5]++;
            }
        }
        List<ModuleSummary> modules = byModule.entrySet().stream().map(e -> new ModuleSummary(e.getKey(), names.get(e.getKey()), e.getValue()[0],
                e.getValue()[1], e.getValue()[2], e.getValue()[3], e.getValue()[4], e.getValue()[5])).toList();
        String want = outcome == null || outcome.isBlank() ? null : outcome.trim().toUpperCase(Locale.ROOT);
        List<Line> lines = want == null ? all : want.equals("TO_FIX") ? all.stream().filter(l -> TO_FIX.contains(l.outcome())).toList()
                : all.stream().filter(l -> l.outcome().equals(want)).toList();
        return new Comparison(sem.getId(), p.getId(), p.label(), curricula.nactvetIdOf(p).orElse(null),
                NactvetCurriculumImporter.nactvetYear(sem.getAcademicYear()), NactvetMarksService.nactvetSemester(sem),
                ((Number) counts.get("students")).intValue(), ((Number) counts.get("asked")).intValue(), ((Number) counts.get("failed")).intValue(),
                totals, modules, lines, latest(semesterId, programmeId).orElse(null));
    }

    /** SAME, DIFFERENT, NOT_AT_NACTVET, NOT_IN_CIMS or NOT_CHECKED, and what differs. */
    static String[] outcome(boolean inCims, boolean atNactvet, boolean asked, BigDecimal cCa, BigDecimal nCa, BigDecimal cSe, BigDecimal nSe,
                            String seStatus, String askedMessage) {
        if (!asked) return new String[]{"NOT_CHECKED", "NACTVET not asked yet"};
        if (!atNactvet) return new String[]{"NOT_AT_NACTVET", askedMessage != null ? "NACTVET: " + askedMessage : "NACTVET has no marks for this module"};
        if (!inCims) return new String[]{"NOT_IN_CIMS", "No result in CIMS for this module this semester"};
        List<String> d = new ArrayList<>();
        if (!same(cCa, nCa)) d.add("CA " + show(cCa) + " in CIMS, " + show(nCa) + " at NACTVET");
        if (!same(cSe, nSe)) d.add("SE " + show(cSe) + " in CIMS, " + show(nSe) + " at NACTVET");
        if (d.isEmpty()) {
            boolean pending = nSe != null && !NactvetMarksService.confirmed(seStatus);
            return new String[]{"SAME", pending ? "SE not yet confirmed by NACTVET" : null};
        }
        return new String[]{"DIFFERENT", String.join("; ", d)};
    }

    static boolean same(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) return a == null && b == null;
        return a.subtract(b).abs().compareTo(TOLERANCE) <= 0;
    }

    private static String show(BigDecimal v) {
        return v == null ? "none" : v.stripTrailingZeros().toPlainString();
    }

    // ------------------------------------------------------------------ the upload workbook

    /**
     * The class's module marks from CIMS in NACTVET's terms, a CA sheet and an SE sheet (one row per student and module) and a summary;
     * with {@code onlyToFix} only the rows NACTVET does not have or has differently, as found by the last check.
     */
    public File workbook(Long semesterId, Long programmeId, boolean onlyToFix) {
        access.require("export marks for NACTVET", ExamAccess.EXAMS_OFFICE);
        return write.execute(x -> {
            Comparison c = compare(semesterId, programmeId, onlyToFix ? "TO_FIX" : null);
            Programme p = programme(programmeId);
            record Detail(String examNumber, String caItems, BigDecimal written, BigDecimal practical) {
            }
            Map<String, Detail> details = new HashMap<>();
            jdbc.query("""
                    select r.student_id, upper(m.code) as code,
                           coalesce((select max(n.exam_number) from nactvet_student_marks n where n.student_id = r.student_id and n.semester_id = o.semester_id),
                                    (select x.exam_no from exam_numbers x where x.student_id = r.student_id and x.semester_id = o.semester_id)) as exam_number,
                           (select string_agg(ac.name || ' ' || coalesce(sc.score::text, case when sc.absent then 'absent' else '-' end) || '/' || ac.max_score::text, '; '
                                              order by ac.sort_order, ac.id)
                              from assessment_components ac left join assessment_scores sc on sc.component_id = ac.id and sc.module_registration_id = r.module_registration_id
                              where ac.offering_id = o.id and ac.category = 'CA') as ca_items,
                           (select round(100 * sc.score / ac.max_score, 2) from assessment_components ac join assessment_scores sc on sc.component_id = ac.id
                              where ac.offering_id = o.id and ac.category = 'SE' and lower(ac.name) like '%writ%' and sc.module_registration_id = r.module_registration_id
                              limit 1) as written,
                           (select round(100 * sc.score / ac.max_score, 2) from assessment_components ac join assessment_scores sc on sc.component_id = ac.id
                              where ac.offering_id = o.id and ac.category = 'SE' and lower(ac.name) like '%pract%' and sc.module_registration_id = r.module_registration_id
                              limit 1) as practical
                    from module_results r join module_offerings o on o.id = r.offering_id join modules m on m.id = o.module_id
                    join students s on s.id = r.student_id
                    where o.semester_id = ? and s.programme_id = ?""", rs -> {
                details.put(rs.getLong("student_id") + "|" + rs.getString("code"), new Detail(rs.getString("exam_number"), rs.getString("ca_items"),
                        rs.getBigDecimal("written"), rs.getBigDecimal("practical")));
            }, semesterId, programmeId);
            try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                CellStyle head = wb.createCellStyle();
                Font bold = wb.createFont();
                bold.setBold(true);
                head.setFont(bold);
                head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
                head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
                CellStyle num = wb.createCellStyle();
                num.setDataFormat(wb.createDataFormat().getFormat("0.00"));

                Sheet sum = wb.createSheet("Summary");
                String[][] meta = {
                        {"Programme", c.programme()}, {"NACTVET programme ID", nz(c.nactvetProgrammeId())}, {"Academic year", nz(c.academicYear())},
                        {"Semester", nz(c.nactvetSemester())}, {"Rows", onlyToFix ? "Only those NACTVET does not have or has differently" : "All students and modules"},
                        {"Students", String.valueOf(c.students())}, {"Students NACTVET was asked about", String.valueOf(c.studentsAsked())},
                        {"Same at NACTVET", String.valueOf(c.totals().get("SAME"))}, {"Different at NACTVET", String.valueOf(c.totals().get("DIFFERENT"))},
                        {"Not at NACTVET", String.valueOf(c.totals().get("NOT_AT_NACTVET"))}, {"At NACTVET, not in CIMS", String.valueOf(c.totals().get("NOT_IN_CIMS"))},
                        {"Not checked yet", String.valueOf(c.totals().get("NOT_CHECKED"))},
                        {"Made", OffsetDateTime.now(ZoneOffset.ofHours(3)).toLocalDateTime().withNano(0).toString().replace('T', ' ') + " by " + CurrentUser.name()},
                        {"Note", "CA is out of the module's CA weight and SE out of its SE weight, as NACTVET keeps them; written and practical papers are in per cent."}};
                for (int i = 0; i < meta.length; i++) {
                    Row r = sum.createRow(i);
                    r.createCell(0).setCellValue(meta[i][0]);
                    r.getCell(0).setCellStyle(head);
                    r.createCell(1).setCellValue(meta[i][1]);
                }
                sum.setColumnWidth(0, 36 * 256);
                sum.setColumnWidth(1, 90 * 256);

                String[] caCols = {"No.", "Registration number", "Examination number", "Student name", "NTA level", "Module code", "Module name", "CA items",
                        "CA", "CA at NACTVET", "Check"};
                String[] seCols = {"No.", "Registration number", "Examination number", "Student name", "NTA level", "Module code", "Module name",
                        "Written paper (%)", "Practical paper (%)", "SE", "SE at NACTVET", "Check"};
                Sheet ca = sheet(wb, "CA", caCols, head);
                Sheet se = sheet(wb, "SE", seCols, head);
                int ri = 1, si = 1;
                for (Line l : c.lines()) {
                    if (l.cimsCa() == null && l.cimsSe() == null) continue;   // NOT_IN_CIMS rows: nothing of CIMS's to send
                    Detail d = details.getOrDefault(l.studentId() + "|" + l.moduleCode(), new Detail(null, null, null, null));
                    String reg = l.nactvetRegNo() != null && !l.nactvetRegNo().isBlank() ? l.nactvetRegNo() : l.registrationNo();
                    String check = label(l.outcome()) + (l.note() == null ? "" : ": " + l.note());
                    if (l.cimsCa() != null && (!onlyToFix || !same(l.cimsCa(), l.nactvetCa()))) {
                        Row r = ca.createRow(ri);
                        r.createCell(0).setCellValue(ri++);
                        text(r, 1, reg);
                        text(r, 2, d.examNumber());
                        text(r, 3, l.name());
                        text(r, 4, l.level());
                        text(r, 5, l.moduleCode());
                        text(r, 6, l.moduleName());
                        text(r, 7, d.caItems());
                        number(r, 8, l.cimsCa(), num);
                        number(r, 9, l.nactvetCa(), num);
                        text(r, 10, check);
                    }
                    if (l.cimsSe() != null && (!onlyToFix || !same(l.cimsSe(), l.nactvetSe()))) {
                        Row r = se.createRow(si);
                        r.createCell(0).setCellValue(si++);
                        text(r, 1, reg);
                        text(r, 2, d.examNumber());
                        text(r, 3, l.name());
                        text(r, 4, l.level());
                        text(r, 5, l.moduleCode());
                        text(r, 6, l.moduleName());
                        number(r, 7, d.written(), num);
                        number(r, 8, d.practical(), num);
                        number(r, 9, l.cimsSe(), num);
                        number(r, 10, l.nactvetSe(), num);
                        text(r, 11, check);
                    }
                }
                int[] widths = {6, 22, 20, 30, 10, 14, 34, 50, 10, 14, 60};
                for (int i = 0; i < caCols.length; i++) ca.setColumnWidth(i, widths[i] * 256);
                int[] sw = {6, 22, 20, 30, 10, 14, 34, 16, 16, 10, 14, 60};
                for (int i = 0; i < seCols.length; i++) se.setColumnWidth(i, sw[i] * 256);
                wb.write(out);
                audit.record("NACTVET_MARKS_WORKBOOK", "Semester", semesterId, Map.of("programme", programmeId, "onlyToFix", onlyToFix,
                        "caRows", ri - 1, "seRows", si - 1));
                String code = p.getName();
                String name = ("NACTVET marks " + code + " " + nz(c.academicYear()).replace('/', '-') + " semester " + nz(c.nactvetSemester())
                        + (onlyToFix ? " to fix" : "")).replaceAll("[^A-Za-z0-9 ._-]", "") + ".xlsx";
                return new File(name, out.toByteArray());
            } catch (IOException e) {
                throw new IllegalStateException("The workbook could not be made", e);
            }
        });
    }

    private static Sheet sheet(XSSFWorkbook wb, String name, String[] cols, CellStyle head) {
        Sheet sh = wb.createSheet(name);
        Row h = sh.createRow(0);
        for (int i = 0; i < cols.length; i++) {
            h.createCell(i).setCellValue(cols[i]);
            h.getCell(i).setCellStyle(head);
        }
        sh.createFreezePane(0, 1);
        return sh;
    }

    private static void text(Row r, int i, String v) {
        if (v != null) r.createCell(i).setCellValue(v);
    }

    private static void number(Row r, int i, BigDecimal v, CellStyle style) {
        if (v == null) return;
        r.createCell(i).setCellValue(v.setScale(2, RoundingMode.HALF_UP).doubleValue());
        r.getCell(i).setCellStyle(style);
    }

    static String label(String outcome) {
        return switch (outcome) {
            case "SAME" -> "Same at NACTVET";
            case "DIFFERENT" -> "Different at NACTVET";
            case "NOT_AT_NACTVET" -> "Not at NACTVET";
            case "NOT_IN_CIMS" -> "At NACTVET, not in CIMS";
            default -> "Not checked";
        };
    }

    // ------------------------------------------------------------------ helpers

    private String requireAtNactvet(Semester sem, Programme p) {
        if (NactvetMarksService.nactvetSemester(sem) == null) {
            throw new BusinessRuleException("SEMESTER_NOT_AT_NACTVET", "NACTVET has semesters ONE and TWO only");
        }
        if (p.getAwardFamily() != Programme.AwardFamily.NTA) throw new BusinessRuleException("NOT_NTA", "The programme is not an NTA programme");
        return curricula.nactvetIdOf(p).orElseThrow(() -> new BusinessRuleException("NACTVET_ID_MISSING",
                "The programme has no NACTVET programme ID: give it under Curricula → Get from NACTVET"));
    }

    private Semester semester(Long id) {
        return semesters.findById(id == null ? -1L : id).orElseThrow(() -> new NotFoundException("Semester", id));
    }

    private Programme programme(Long id) {
        return programmes.findById(id == null ? -1L : id).orElseThrow(() -> new NotFoundException("Programme", id));
    }

    private Map<String, Object> row(Long id) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from nactvet_marks_checks where id = ?", id);
        if (r.isEmpty()) throw new NotFoundException("NACTVET marks check", id);
        return r.get(0);
    }

    private static Check toCheck(Map<String, Object> c) {
        return new Check(((Number) c.get("id")).longValue(), ((Number) c.get("semester_id")).longValue(), ((Number) c.get("programme_id")).longValue(),
                (String) c.get("intake"), (String) c.get("status"), ((Number) c.get("students")).intValue(), ((Number) c.get("asked")).intValue(),
                ((Number) c.get("failed")).intValue(), (String) c.get("message"), (String) c.get("requested_by_name"), time(c.get("requested_at")),
                time(c.get("started_at")), time(c.get("finished_at")));
    }

    private static OffsetDateTime time(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime t) return t;
        if (o instanceof Timestamp t) return t.toInstant().atOffset(ZoneOffset.UTC);
        return null;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
