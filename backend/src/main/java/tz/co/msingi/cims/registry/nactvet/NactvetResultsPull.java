package tz.co.msingi.cims.registry.nactvet;

import lombok.extern.slf4j.Slf4j;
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
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetAwardClient;
import tz.co.msingi.cims.integration.nactvet.NactvetCurriculumClient;
import tz.co.msingi.cims.integration.nactvet.NactvetMarksClient;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Results of students CIMS has no results for, read from NACTVET (b112): those brought in from NACTVET's registered list or from an
 * older system. A background job (on the {@link JobBus}) takes the students of an entry year and intake (and a programme, or all),
 * and for each academic year since they joined, at the NTA level of that year of study, asks NACTVET for each semester's module
 * coursework (ca-components) and examination (se-results) marks and for the year's GPAs and classes (resultdetails). They are kept as
 * the student's earlier results (shown with the student's record and in the student's portal), marked as from NACTVET: CA and SE as
 * NACTVET keeps them, the module mark their sum, its grade and points by the college's examination regulations for the level (the
 * usual NACTVET bands when it has none), the credits of CIMS's own module of the same code when it has one. A semester CIMS has
 * results for itself, or earlier results from a Data import, is left as it is; asking again replaces what came from NACTVET before.
 */
@Slf4j
@Service
public class NactvetResultsPull implements JobHandler {

    public static final String KIND = "nactvet-results";
    static final int CHUNK = 10;
    static final int STALE_MINUTES = 10;

    private final JdbcTemplate jdbc;
    private final NactvetMarksClient marks;
    private final NactvetStudentClient students;
    private final NactvetAwardClient awards;
    private final NactvetCurriculumClient curriculum;
    private final NactvetCurriculumImporter curricula;
    private final ProgrammeRepository programmes;
    private final AuditService audit;
    private final JobBus bus;
    private final SharedCache cache;
    private final JobLock jobLock;
    private final TenantRepository tenants;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public NactvetResultsPull(JdbcTemplate jdbc, NactvetMarksClient marks, NactvetStudentClient students, NactvetAwardClient awards,
                              NactvetCurriculumClient curriculum, NactvetCurriculumImporter curricula,
                              ProgrammeRepository programmes, AuditService audit, @Lazy JobBus bus, SharedCache cache, JobLock jobLock,
                              TenantRepository tenants, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.marks = marks;
        this.students = students;
        this.awards = awards;
        this.curriculum = curriculum;
        this.curricula = curricula;
        this.programmes = programmes;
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

    public record Pull(Long id, Long entryYearId, String entryYear, Long intakeId, String intake, Long programmeId, String programme, String status,
                       int students, int asked, int found, int failed, int semesters, String message, String requestedBy, OffsetDateTime requestedAt,
                       OffsetDateTime finishedAt, int gaps, boolean onlyMissing, int skipped) {
    }

    /** A student a reading kept results for (b175), with the semesters kept, to open the student's record. */
    public record Kept(Long studentId, String registrationNo, String name, String nactvetRegNo, String programme, String semesters) {
    }

    /** A student a reading left gaps for (b124): the semesters NACTVET had nothing for, or why the student could not be asked. */
    public record Gap(Long studentId, String registrationNo, String name, String nactvetRegNo, String programme, String missing) {
    }

    /** Students of the entry year and intake (and programme) NACTVET can be asked about: with a NACTVET number, of an NTA programme with its NACTVET id. */
    public record Cohort(int students, int withNumber, int withResultsInCims, List<String> notAsked, int withResultsFromNactvet) {
    }

    // ------------------------------------------------------------------ starting, stopping, views

    public Cohort cohort(Long entryYearId, Long intakeId, Long programmeId) {
        return read.execute(x -> {
            List<Map<String, Object>> rows = withIds(jdbc.queryForList(cohortSql(), entryYearId, intakeId, intakeId, programmeId, programmeId));
            int n = rows.size(), numbered = 0, own = 0, earlier = 0;
            Map<String, Integer> notAsked = new LinkedHashMap<>();
            for (Map<String, Object> r : rows) {
                if (Boolean.TRUE.equals(r.get("has_cims_results"))) own++;
                if (Boolean.TRUE.equals(r.get("has_nactvet_results"))) earlier++;
                String why = whyNot(r);
                if (why == null) numbered++;
                else notAsked.merge(why, 1, Integer::sum);
            }
            List<String> left = new ArrayList<>();
            notAsked.forEach((why, k) -> left.add(k + " " + (k == 1 ? "student" : "students") + ": " + why));
            return new Cohort(n, numbered, own, left, earlier);
        });
    }

    public Pull start(Long entryYearId, Long intakeId, Long programmeId) {
        return start(entryYearId, intakeId, programmeId, true);
    }

    /** b175: {@code onlyMissing} asks NACTVET only for the semesters CIMS does not have yet; false reads every semester again. */
    public Pull start(Long entryYearId, Long intakeId, Long programmeId, boolean onlyMissing) {
        String by = CurrentUser.name();
        Long id = write.execute(x -> {
            Cohort c = cohortIn(entryYearId, intakeId, programmeId);
            if (c.withNumber() == 0) {
                throw new BusinessRuleException("NOBODY_TO_ASK", "No student of this entry year and intake can be asked about at NACTVET"
                        + (c.notAsked().isEmpty() ? "" : ": " + String.join("; ", c.notAsked())));
            }
            try {
                Long newId = jdbc.queryForObject("""
                        insert into nactvet_result_pulls (tenant_id, entry_year_id, intake_id, programme_id, status, students, requested_by_name, only_missing)
                        values (cims_current_tenant(), ?, ?, ?, 'QUEUED', ?, ?, ?) returning id""", Long.class, entryYearId, intakeId, programmeId,
                        c.withNumber(), by, onlyMissing);
                audit.record("NACTVET_RESULTS_PULL_STARTED", "AcademicYear", entryYearId, Map.of("intake", intakeId == null ? "all" : intakeId, "students", c.withNumber(),
                        "programme", programmeId == null ? "all" : programmeId, "onlyMissing", onlyMissing));
                return newId;
            } catch (DuplicateKeyException e) {
                throw new BusinessRuleException("PULL_RUNNING", "Results are already being read from NACTVET: wait for it to finish or stop it");
            }
        });
        kickAfterCommit();
        return pull(id);
    }

    private Cohort cohortIn(Long entryYearId, Long intakeId, Long programmeId) {
        List<Map<String, Object>> rows = withIds(jdbc.queryForList(cohortSql(), entryYearId, intakeId, intakeId, programmeId, programmeId));
        int numbered = 0;
        Map<String, Integer> notAsked = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String why = whyNot(r);
            if (why == null) numbered++;
            else notAsked.merge(why, 1, Integer::sum);
        }
        List<String> left = new ArrayList<>();
        notAsked.forEach((why, k) -> left.add(k + " " + (k == 1 ? "student" : "students") + ": " + why));
        return new Cohort(rows.size(), numbered, 0, left, 0);
    }

    public Pull resume(Long id) {
        write.execute(x -> {
            String st = jdbc.queryForObject("select status from nactvet_result_pulls where id = ?", String.class, id);
            if (!"FAILED".equals(st) && !"STOPPED".equals(st)) throw new BusinessRuleException("NOT_STOPPED", "Only a stopped or failed reading can carry on");
            try {
                jdbc.update("update nactvet_result_pulls set status = 'QUEUED', finished_at = null, message = null where id = ?", id);
            } catch (DuplicateKeyException e) {
                throw new BusinessRuleException("PULL_RUNNING", "Results are already being read from NACTVET");
            }
            return null;
        });
        kickAfterCommit();
        return pull(id);
    }

    public Pull stop(Long id) {
        write.execute(x -> jdbc.update("""
                update nactvet_result_pulls set status = 'STOPPED', finished_at = now(), message = 'Stopped by ' || ? where id = ? and status in ('QUEUED', 'RUNNING')""",
                CurrentUser.name(), id));
        return pull(id);
    }

    public Pull pull(Long id) {
        return read.execute(x -> {
            List<Pull> p = jdbc.query(PULL_SQL + " where r.id = ?", (rs, i) -> toPull(rs), id);
            if (p.isEmpty()) throw new NotFoundException("Results reading", id);
            return p.get(0);
        });
    }

    /** The students a reading left gaps for, with what is missing in words (b124). */
    public List<Gap> gaps(Long id) {
        pull(id);
        return read.execute(x -> {
            Map<Long, Gap> out = new LinkedHashMap<>();
            Map<Long, List<String>> missing = new LinkedHashMap<>();
            jdbc.query("""
                    select g.student_id, s.registration_no, s.first_name || ' ' || s.surname as name, coalesce(nullif(s.nactvet_reg_no, ''), s.earlier_nactvet_reg_no) as nactvet_reg_no, p.name as programme,
                      g.academic_year, g.nta_level, g.reason, g.detail, string_agg(g.semester::text, ',' order by g.semester) as sems, count(*) as n,
                      bool_or(g.semester is null) as whole
                    from nactvet_result_gaps g join students s on s.id = g.student_id join programmes p on p.id = s.programme_id
                    where g.pull_id = ?
                    group by g.student_id, s.registration_no, s.first_name, s.surname, s.nactvet_reg_no, s.earlier_nactvet_reg_no, p.name, g.academic_year, g.nta_level, g.reason, g.detail
                    order by s.surname, s.first_name, g.student_id, g.academic_year""", rs -> {
                long sid = rs.getLong("student_id");
                out.putIfAbsent(sid, new Gap(sid, rs.getString("registration_no"), rs.getString("name"), rs.getString("nactvet_reg_no"), rs.getString("programme"), null));
                String reason = rs.getString("reason");
                String text;
                if (rs.getString("academic_year") == null) {
                    text = "UNREACHABLE".equals(reason) ? "NACTVET could not be reached for this student" : "Not read: " + rs.getString("detail");
                } else {
                    String sems = rs.getString("sems");
                    String which = rs.getBoolean("whole") || "1,2".equals(sems) ? "nothing for the year" : "nothing for semester " + sems;
                    text = rs.getString("academic_year") + " (" + rs.getString("nta_level") + "): " + which;
                }
                missing.computeIfAbsent(sid, k -> new ArrayList<>()).add(text);
            }, id);
            List<Gap> list = new ArrayList<>();
            out.forEach((sid, g) -> list.add(new Gap(g.studentId(), g.registrationNo(), g.name(), g.nactvetRegNo(), g.programme(), String.join("; ", missing.get(sid)))));
            return list;
        });
    }

    /** The students a reading kept results for (b175): the semesters read from NACTVET during it. */
    public List<Kept> kept(Long id) {
        pull(id);
        return read.execute(x -> jdbc.query("""
                select s.id, s.registration_no, s.first_name || ' ' || s.surname as name, coalesce(nullif(s.nactvet_reg_no, ''), s.earlier_nactvet_reg_no) as nactvet_reg_no, p.name as programme,
                  string_agg(l.academic_year || ' sem ' || l.semester_no, ', ' order by l.academic_year, l.semester_no) as sems
                from nactvet_result_pulls r
                join legacy_semester_results l on l.source = 'NACTVET' and l.fetched_at >= coalesce(r.started_at, r.requested_at)
                  and l.fetched_at <= coalesce(r.finished_at, now())
                join students s on s.id = l.student_id join programmes p on p.id = s.programme_id
                where r.id = ? and s.entry_academic_year_id = r.entry_year_id and (r.intake_id is null or s.intake_id = r.intake_id)
                  and (r.programme_id is null or s.programme_id = r.programme_id)
                group by s.id, s.registration_no, s.first_name, s.surname, s.nactvet_reg_no, s.earlier_nactvet_reg_no, p.name
                order by s.surname, s.first_name""", (rs, i) -> new Kept(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6)), id));
    }

    public List<Pull> pulls() {
        return read.execute(x -> jdbc.query(PULL_SQL + " order by r.id desc limit 10", (rs, i) -> toPull(rs)));
    }

    private static final String PULL_SQL = """
            select r.*, y.code as entry_year, i.name as intake_name, p.name as programme_name,
              (select count(distinct g.student_id) from nactvet_result_gaps g where g.pull_id = r.id) as gaps from nactvet_result_pulls r
            join academic_years y on y.id = r.entry_year_id left join intakes i on i.id = r.intake_id left join programmes p on p.id = r.programme_id""";

    private static Pull toPull(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Pull(rs.getLong("id"), rs.getLong("entry_year_id"), rs.getString("entry_year"), (Long) rs.getObject("intake_id", Long.class), rs.getString("intake_name") == null ? "All intakes" : rs.getString("intake_name"),
                (Long) rs.getObject("programme_id", Long.class), rs.getString("programme_name"), rs.getString("status"), rs.getInt("students"),
                rs.getInt("asked"), rs.getInt("found"), rs.getInt("failed"), rs.getInt("semesters"), rs.getString("message"),
                rs.getString("requested_by_name"), time(rs.getTimestamp("requested_at")), time(rs.getTimestamp("finished_at")), rs.getInt("gaps"),
                rs.getBoolean("only_missing"), rs.getInt("skipped"));
    }

    private static OffsetDateTime time(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }

    private String cohortSql() {
        return """
                select s.id, coalesce(nullif(s.nactvet_reg_no, ''), s.earlier_nactvet_reg_no) as nactvet_reg_no, s.programme_id, p.award_family,
                       p.nactvet_programme_id,
                       exists (select 1 from semester_results r where r.student_id = s.id) as has_cims_results,
                       exists (select 1 from legacy_semester_results l where l.student_id = s.id and l.source = 'NACTVET') as has_nactvet_results
                from students s join programmes p on p.id = s.programme_id
                where s.entry_academic_year_id = ? and (cast(? as bigint) is null or s.intake_id = ?) and (cast(? as bigint) is null or s.programme_id = ?)
                order by s.id""";
    }

    /** Each row's programme's NACTVET id as CIMS knows it (given, or from NACTVET's catalogue by the NACTVET code). */
    private List<Map<String, Object>> withIds(List<Map<String, Object>> rows) {
        Map<Long, String> ids = new java.util.HashMap<>();
        for (Map<String, Object> r : rows) {
            Long pid = ((Number) r.get("programme_id")).longValue();
            String id = ids.computeIfAbsent(pid, k -> programmes.findById(k).flatMap(curricula::nactvetIdOf).orElse(""));
            r.put("nactvet_programme_id", id.isEmpty() ? null : id);
        }
        return rows;
    }

    private static String whyNot(Map<String, Object> r) {
        if (r.get("nactvet_reg_no") == null || r.get("nactvet_reg_no").toString().isBlank()) return "no NACTVET registration number";
        if (!"NTA".equals(r.get("award_family"))) return "not an NTA programme";
        if (r.get("nactvet_programme_id") == null || r.get("nactvet_programme_id").toString().isBlank()) return "the programme has no NACTVET programme ID";
        return null;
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
        Optional<String> token = cache.lock(lock, Duration.ofHours(4));
        if (token.isEmpty()) return;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Long id = write.execute(x -> {
                    List<Long> q = jdbc.queryForList("select id from nactvet_result_pulls where status = 'QUEUED' order by id limit 1 for update skip locked", Long.class);
                    if (q.isEmpty()) return null;
                    jdbc.update("update nactvet_result_pulls set status = 'RUNNING', started_at = coalesce(started_at, now()), heartbeat_at = now() where id = ?", q.get(0));
                    return q.get(0);
                });
                if (id == null) break;
                try {
                    run(id);
                } catch (RuntimeException e) {
                    log.warn("Reading results from NACTVET ({}) failed: {}", id, e.getMessage());
                    String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    write.execute(x -> jdbc.update("update nactvet_result_pulls set status = 'FAILED', finished_at = now(), message = ? where id = ? and status = 'RUNNING'",
                            m.length() > 900 ? m.substring(0, 900) : m, id));
                }
            }
        } finally {
            cache.unlock(lock, token.get());
        }
    }

    private record Who(Long id, String regNo, Programme programme, String nactvetId, int entryStart, int years, String intake, boolean onlyMissing) {
        Who(Long id, String regNo, Programme programme, String nactvetId, int entryStart, int years, String intake) {
            this(id, regNo, programme, nactvetId, entryStart, years, intake, false);
        }
    }

    /**
     * The year the student started, for asking NACTVET: the year CIMS has them joining in. With {@code years}, how many years of study
     * to ask about: as far as the student has gone (all the programme's years once completed).
     * <p>b290: no longer the year at the end of the NACTVET number. That year is the student's Form Four examination year, not the year
     * NACTVET registered them (NEQ9999000001/2024 was registered in 2025/2026, NS9999/0004/2021 joined in 2025), so asking from it
     * asked NACTVET about a year before the student was at the college and found nothing.
     */
    static int[] startAndYears(int entryStart, int yearOfStudy, String status, int levels, String regNo) {
        boolean done = "COMPLETED".equals(status) || "GRADUATED".equals(status);
        int years = done ? Math.max(yearOfStudy, levels) : yearOfStudy;
        return new int[]{entryStart, Math.max(1, Math.min(years, Math.max(levels, 1)))};
    }

    private void run(Long id) {
        Map<String, Object> p = read.execute(x -> jdbc.queryForMap("""
                select r.entry_year_id, r.intake_id, r.programme_id, r.only_missing, y.code as entry_year from nactvet_result_pulls r
                join academic_years y on y.id = r.entry_year_id where r.id = ?""", id));
        Long entryYearId = ((Number) p.get("entry_year_id")).longValue();
        Long intakeId = p.get("intake_id") == null ? null : ((Number) p.get("intake_id")).longValue();
        Long programmeId = p.get("programme_id") == null ? null : ((Number) p.get("programme_id")).longValue();
        String entryCode = (String) p.get("entry_year");
        int entryStart = Integer.parseInt(entryCode.replaceAll("^\\D*(\\d{4}).*$", "$1"));
        boolean onlyMissing = Boolean.TRUE.equals(p.get("only_missing"));
        while (true) {
            long after = read.execute(x -> jdbc.queryForObject("select last_student_id from nactvet_result_pulls where id = ?", Long.class, id));
            List<Who> chunk = read.execute(x -> {
                List<Who> out = new ArrayList<>();
                jdbc.query("""
                        select s.id, coalesce(nullif(s.nactvet_reg_no, ''), s.earlier_nactvet_reg_no) as nactvet_reg_no, s.programme_id, s.year_of_study,
                          s.status, i.start_month
                        from students s join programmes p on p.id = s.programme_id join intakes i on i.id = s.intake_id
                        where s.entry_academic_year_id = ? and (cast(? as bigint) is null or s.intake_id = ?) and (cast(? as bigint) is null or s.programme_id = ?)
                          and s.id > ?
                          -- b470: a person keeps one NACTVET number through every NTA level; an earlier level's record keeps it as its earlier number
                          and coalesce(nullif(s.nactvet_reg_no, ''), s.earlier_nactvet_reg_no) is not null and p.award_family = 'NTA'
                        order by s.id limit ?""", rs -> {
                    Programme pr = programmes.findById(rs.getLong("programme_id")).orElseThrow();
                    String nid = curricula.nactvetIdOf(pr).orElse(null);     // none: passed over (kept so the reading moves on)
                    List<String> levels = NactvetCurriculumImporter.levels(pr);
                    String st = rs.getString("status");
                    int[] sy = startAndYears(entryStart, rs.getInt("year_of_study"), st, levels.size(), rs.getString("nactvet_reg_no"));
                    // NACTVET's intake as the student's: March, else September
                    String intake = rs.getInt("start_month") == 3 ? "MARCH" : "SEPT";
                    out.add(new Who(rs.getLong("id"), rs.getString("nactvet_reg_no"), pr, nid, sy[0], sy[1], intake, onlyMissing));
                }, entryYearId, intakeId, intakeId, programmeId, programmeId, after, CHUNK);
                return out;
            });
            if (chunk.isEmpty()) break;
            int asked = 0, found = 0, failed = 0, semesters = 0, unreachable = 0;
            skipped.get()[0] = 0;
            String reason = null;
            for (Who w : chunk) {
                if (w.nactvetId() == null) continue;
                asked++;
                try {
                    int kept = ask(w, id);
                    if (kept > 0) found++;
                    semesters += kept;
                } catch (NactvetUnavailableException e) {
                    failed++;
                    unreachable++;
                    if (reason == null) reason = e.getMessage();
                    log.warn("NACTVET could not be asked about student {}: {}", w.id(), e.getMessage());
                    gap(id, w, null, 0, null, 0, "UNREACHABLE", e.getMessage());
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("Results of student {} from NACTVET not kept: {}", w.id(), e.getMessage());
                    gap(id, w, null, 0, null, 0, "FAILED", e.getMessage());
                }
            }
            if (asked > 0 && unreachable == asked) {
                throw new NactvetUnavailableException((reason == null ? "NACTVET could not be reached" : reason) + ". Carry on later from where it stopped.", null);
            }
            long last = chunk.get(chunk.size() - 1).id();
            int a = asked, f = found, fl = failed, sm = semesters, sk = skipped.get()[0];
            String status = write.execute(x -> {
                jdbc.update("""
                        update nactvet_result_pulls set last_student_id = ?, asked = asked + ?, found = found + ?, failed = failed + ?, semesters = semesters + ?,
                          skipped = skipped + ?, heartbeat_at = now() where id = ?""", last, a, f, fl, sm, sk, id);
                return jdbc.queryForObject("select status from nactvet_result_pulls where id = ?", String.class, id);
            });
            if (!"RUNNING".equals(status)) return;
        }
        write.execute(x -> {
            Map<String, Object> r = jdbc.queryForMap("select asked, found, failed, semesters, skipped from nactvet_result_pulls where id = ?", id);
            jdbc.update("update nactvet_result_pulls set status = 'DONE', finished_at = now(), message = ? where id = ? and status = 'RUNNING'",
                    "NACTVET was asked about " + r.get("asked") + " student(s): results of " + r.get("found") + " (" + r.get("semesters") + " semester(s)) kept"
                            + (((Number) r.get("skipped")).intValue() > 0 ? "; " + r.get("skipped") + " semester(s) already in CIMS left as they were" : "")
                            + (((Number) r.get("failed")).intValue() > 0 ? "; " + r.get("failed") + " could not be asked" : "") + ".", id);
            audit.record("NACTVET_RESULTS_PULL_DONE", "AcademicYear", entryYearId, Map.of("asked", r.get("asked"), "found", r.get("found"),
                    "semesters", r.get("semesters")));
            return null;
        });
    }

    int ask(Who w) {
        return ask(w, null);
    }

    /** Semesters a reading left as they were because CIMS already had them (b175), counted per chunk on the reading's own thread. */
    private final ThreadLocal<int[]> skipped = ThreadLocal.withInitial(() -> new int[1]);

    /** Whether CIMS already has results for the student's semester: its own, a Data import's or an earlier reading's (b175). */
    private boolean inCims(Long studentId, String year, int sem) {
        return Boolean.TRUE.equals(read.execute(x -> jdbc.queryForObject("""
                select exists (select 1 from semester_results r join result_sheets h on h.id = r.result_sheet_id join semesters m on m.id = h.semester_id
                               join academic_years y on y.id = m.academic_year_id where r.student_id = ? and m.semester_no = ? and y.code = ?)
                    or exists (select 1 from legacy_semester_results l where l.student_id = ? and l.academic_year = ? and l.semester_no = ?)""",
                Boolean.class, studentId, sem, year, studentId, year, sem)));
    }

    /** The first calendar year of the academic year going on now (September to August). */
    static int currentYearStart() {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Dar_es_Salaam"));
        return today.getMonthValue() >= 9 ? today.getYear() : today.getYear() - 1;
    }

    /** One gap of a reading (b124); never fails the reading. */
    private void gap(Long pullId, Who w, String year, int yearOfStudy, String level, int semester, String reason, String detail) {
        if (pullId == null) return;
        try {
            write.execute(x -> jdbc.update("""
                    insert into nactvet_result_gaps (tenant_id, pull_id, student_id, academic_year, year_of_study, nta_level, semester, reason, detail)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)""", pullId, w.id(), year, yearOfStudy == 0 ? null : (short) yearOfStudy, level,
                    semester == 0 ? null : (short) semester, reason, detail == null ? null : detail.length() > 300 ? detail.substring(0, 300) : detail));
        } catch (RuntimeException e) {
            log.debug("Gap of student {} not kept: {}", w.id(), e.getMessage());
        }
    }

    /** Asks NACTVET about one student, year by year; the number of semesters of results kept. Semesters NACTVET has nothing for are noted. */
    int ask(Who w, Long pullId) {
        List<String> levels = NactvetCurriculumImporter.levels(w.programme());
        int kept = 0;
        for (int k = 1; k <= w.years() && k <= levels.size(); k++) {
            String year = (w.entryStart() + k - 1) + "/" + (w.entryStart() + k);
            String level = levels.get(k - 1);
            boolean[] have = {false, w.onlyMissing() && inCims(w.id(), year, 1), w.onlyMissing() && inCims(w.id(), year, 2)};
            if (have[1] && have[2]) {     // b175: both semesters already in CIMS: NACTVET is not asked
                skipped.get()[0] += 2;
                continue;
            }
            NactvetStudentClient.Gpa gpa = null;
            try {
                gpa = students.resultDetails(w.regNo(), year);
            } catch (RuntimeException e) {
                // the GPA is a bonus: without it the marks are still read (b113)
                log.debug("No GPA from NACTVET for {} {}: {}", w.regNo(), year, e.getMessage());
            }
            // the award of the level, when the student finished it (NACTVET's particulars by graduation year): the final grades and credits
            // of each module and the level's GPA and class (b115)
            NactvetAwardClient.NtaAward award = award(w.regNo(), w.entryStart() + k, level);
            for (int sem = 1; sem <= 2; sem++) {
                if (have[sem]) {
                    skipped.get()[0]++;
                    continue;
                }
                String s = sem == 1 ? "ONE" : "TWO";
                List<NactvetAwardClient.Module> finals = award == null || award.modules() == null ? List.of()
                        : award.modules().stream().filter(m -> s.equals(semesterOf(m.semester()))).toList();
                NactvetMarksClient.Answer ca = marks.caComponents(w.nactvetId(), year, w.regNo(), level, s, w.intake());
                NactvetMarksClient.Answer se = marks.seResults(w.nactvetId(), year, w.regNo(), level, s, w.intake());
                String semGpa = gpa == null || !gpa.found() ? null : sem == 1 ? gpa.semesterOneGpa() : gpa.semesterTwoGpa();
                String semClass = gpa == null || !gpa.found() ? null : sem == 1 ? gpa.semesterOneClass() : gpa.semesterTwoClass();
                String overall = gpa == null || !gpa.found() || sem == 1 ? null : gpa.overallGpa();
                if (ca.rows().isEmpty() && se.rows().isEmpty() && blank(semGpa) && finals.isEmpty()) {
                    // the year still going on has no results yet: not a gap
                    if (w.entryStart() + k - 1 < currentYearStart()) gap(pullId, w, year, k, level, sem, "NO_RECORDS", null);
                    continue;
                }
                Map<String, NactvetCurriculumClient.ModuleRow> modules = curriculumOf(w.nactvetId(), year, level, s, w.intake());
                int y = k, sn = sem;
                // the level's GPA and class from the award go with the second semester
                String cgpa = sem == 2 && award != null && award.gpa() != null ? award.gpa().toPlainString() : overall;
                String decision = sem == 2 && award != null && !blank(award.classAward())
                        ? award.classAward() + (blank(award.status()) || award.status().trim().equalsIgnoreCase(award.classAward().trim()) ? "" : " · " + award.status()) : semClass;
                Boolean stored = write.execute(x -> store(w, year, sn, y, level, ca, se, semGpa, decision, cgpa, finals, modules));
                if (Boolean.TRUE.equals(stored)) kept++;
            }
        }
        return kept;
    }

    private boolean store(Who w, String year, int sem, int yearOfStudy, String level, NactvetMarksClient.Answer ca, NactvetMarksClient.Answer se,
                          String gpa, String gpaClass, String overall, List<NactvetAwardClient.Module> finals,
                          Map<String, NactvetCurriculumClient.ModuleRow> modules) {
        Boolean own = jdbc.queryForObject("""
                select exists (select 1 from semester_results r join result_sheets h on h.id = r.result_sheet_id join semesters m on m.id = h.semester_id
                               join academic_years y on y.id = m.academic_year_id where r.student_id = ? and m.semester_no = ? and y.code = ?)""",
                Boolean.class, w.id(), sem, year);
        if (Boolean.TRUE.equals(own)) return false;                     // CIMS's own results stand
        List<Map<String, Object>> existing = jdbc.queryForList("""
                select id, source from legacy_semester_results where student_id = ? and academic_year = ? and semester_no = ?""", w.id(), year, sem);
        if (!existing.isEmpty() && "IMPORT".equals(existing.get(0).get("source"))) return false;   // a Data import's results stand
        Long semId;
        if (existing.isEmpty()) {
            semId = jdbc.queryForObject("""
                    insert into legacy_semester_results (tenant_id, student_id, academic_year, semester_no, year_of_study, gpa, cgpa, decision, source, nta_level, fetched_at)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, 'NACTVET', ?, now()) returning id""", Long.class,
                    w.id(), year, sem, yearOfStudy, number(gpa), number(overall), blank(gpaClass) ? null : gpaClass, level);
        } else {
            semId = ((Number) existing.get(0).get("id")).longValue();
            jdbc.update("""
                    update legacy_semester_results set year_of_study = ?, gpa = ?, cgpa = ?, decision = ?, nta_level = ?, fetched_at = now() where id = ?""",
                    yearOfStudy, number(gpa), number(overall), blank(gpaClass) ? null : gpaClass, level, semId);
            jdbc.update("delete from legacy_module_results where semester_result_id = ?", semId);
        }
        Map<String, NactvetMarksClient.Row> byCa = new LinkedHashMap<>(), bySe = new LinkedHashMap<>();
        ca.rows().forEach(r -> byCa.put(r.moduleCode().trim().toUpperCase(Locale.ROOT), r));
        se.rows().forEach(r -> bySe.put(r.moduleCode().trim().toUpperCase(Locale.ROOT), r));
        Map<String, NactvetAwardClient.Module> byAward = new LinkedHashMap<>();
        finals.forEach(m -> { if (m.code() != null) byAward.put(m.code().trim().toUpperCase(Locale.ROOT), m); });
        java.util.Set<String> codes = new java.util.TreeSet<>(byCa.keySet());
        codes.addAll(bySe.keySet());
        codes.addAll(byAward.keySet());
        List<Band> bands = bands(level);
        for (String code : codes) {
            NactvetMarksClient.Row c = byCa.get(code), e = bySe.get(code);
            // CA from ca-components, else the CA NACTVET repeats in se-results (b115)
            BigDecimal caMark = c != null && c.ca() != null ? c.ca() : e == null ? null : e.ca();
            BigDecimal seMark = e == null ? null : e.se();
            String items = c == null || c.caItems() == null || c.caItems().isEmpty() ? null : itemsJson(c.caItems());
            boolean confirmed = e != null && "CONFIRMED".equalsIgnoreCase(e.status());
            BigDecimal total = caMark != null && seMark != null ? caMark.add(seMark).min(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP) : null;
            NactvetAwardClient.Module f = byAward.get(code);
            // NACTVET's awarded grade is final; otherwise the grade of the mark by the regulations
            Band b = f != null && !blank(f.grade()) ? bandOf(bands, f.grade().trim()) : total == null ? null : band(bands, total);
            NactvetCurriculumClient.ModuleRow cm = modules.get(code);
            String title = c != null && c.moduleName() != null ? c.moduleName() : e != null && e.moduleName() != null ? e.moduleName()
                    : f != null && f.name() != null ? f.name() : cm != null && cm.title() != null ? cm.title() : code;
            // credits: NACTVET's award, else NACTVET's curriculum of that year (curriculum-details), else CIMS's module of the same code
            BigDecimal credits = f != null && f.credits() != null && f.credits() > 0 ? BigDecimal.valueOf(f.credits())
                    : cm != null && cm.credits() != null && cm.credits().signum() > 0 ? cm.credits()
                    : jdbc.queryForList("select credits from modules where upper(code) = ? order by id desc limit 1", BigDecimal.class, code)
                    .stream().findFirst().orElse(null);
            jdbc.update("""
                    insert into legacy_module_results (tenant_id, semester_result_id, module_code, module_title, credits, marks, grade, points, ca, se, se_confirmed,
                                                       ca_items, written, practical)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)""", semId, code.length() > 20 ? code.substring(0, 20) : code,
                    title.length() > 200 ? title.substring(0, 200) : title, credits, total, b == null ? null : b.grade(), b == null ? null : b.points(),
                    caMark, seMark, e == null ? null : confirmed, items, e == null ? null : e.written(), e == null ? null : e.practical());
        }
        return true;
    }

    private static String itemsJson(Map<String, BigDecimal> items) {
        StringBuilder b = new StringBuilder("{");
        items.forEach((k, v) -> {
            if (b.length() > 1) b.append(',');
            b.append('"').append(k.replace("\\", "").replace("\"", "")).append("\":").append(v.toPlainString());
        });
        return b.append('}').toString();
    }

    record Band(String grade, int min, int max, BigDecimal points) {
    }

    /** The college's grade bands for the NTA level, else NACTVET's usual ones (as in the default examination regulations). */
    List<Band> bands(String level) {
        int lv = Integer.parseInt(level.replaceAll("\\D", ""));
        List<Band> mine = jdbc.query("""
                select b.grade, b.min_mark, b.max_mark, b.points from grade_bands b where b.regulation_set_id = (
                  select r.id from regulation_sets r join academic_years y on y.id = r.effective_year_id
                  where r.award_family = 'NTA' and ? between r.level_from and r.level_to order by y.start_date desc, r.id desc limit 1)
                order by b.min_mark desc""", (rs, i) -> new Band(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getBigDecimal(4)), lv);
        if (!mine.isEmpty()) return mine;
        if (lv <= 5) {
            return List.of(new Band("A", 80, 100, bd("4")), new Band("B", 65, 79, bd("3")), new Band("C", 50, 64, bd("2")), new Band("D", 40, 49, bd("1")),
                    new Band("F", 0, 39, bd("0")));
        }
        return List.of(new Band("A", 75, 100, bd("5")), new Band("B+", 70, 74, bd("4")), new Band("B", 65, 69, bd("3")), new Band("C", 50, 64, bd("2")),
                new Band("D", 40, 49, bd("1")), new Band("F", 0, 39, bd("0")));
    }

    /** NACTVET's curriculum of the programme for the year, level and semester, by module code; empty when it cannot be read (b115). */
    private Map<String, NactvetCurriculumClient.ModuleRow> curriculumOf(String programmeId, String year, String level, String semester, String intake) {
        Map<String, NactvetCurriculumClient.ModuleRow> out = new LinkedHashMap<>();
        try {
            NactvetCurriculumClient.Semester c = curriculum.fetch(programmeId, year, level, semester, intake);
            if (c != null && c.modules() != null) {
                c.modules().forEach(m -> { if (m.code() != null) out.put(m.code().trim().toUpperCase(Locale.ROOT), m); });
            }
        } catch (RuntimeException e) {
            log.debug("No curriculum from NACTVET for {} {} {}: {}", year, level, semester, e.getMessage());
        }
        return out;
    }

    /** NACTVET's semester as ONE or TWO ("ONE", "1", "I", "Semester 2" …). */
    static String semesterOf(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if (t.endsWith("ONE") || t.endsWith("1") || t.equals("I")) return "ONE";
        if (t.endsWith("TWO") || t.endsWith("2") || t.equals("II")) return "TWO";
        return t;
    }

    /** A grade NACTVET awarded, with its points by the bands (none when the bands have no such grade). */
    static Band bandOf(List<Band> bands, String grade) {
        for (Band b : bands) if (b.grade().equalsIgnoreCase(grade)) return b;
        return new Band(grade.length() > 3 ? grade.substring(0, 3) : grade, 0, 0, null);
    }

    /** NACTVET's award of the level for the graduation year, when it has one for this student at this level; none otherwise. */
    private NactvetAwardClient.NtaAward award(String regNo, int graduationYear, String level) {
        try {
            NactvetAwardClient.NtaAward a = awards.fetchAward(regNo, graduationYear).orElse(null);
            if (a == null) return null;
            if (a.registrationNumber() != null && !a.registrationNumber().trim().equalsIgnoreCase(regNo.trim())) return null;
            Integer lv = NactvetAwardClient.level(level);
            if (a.ntaLevel() != null && lv != null && !a.ntaLevel().equals(lv)) return null;
            return a;
        } catch (RuntimeException e) {
            log.debug("No award from NACTVET for {} {}: {}", regNo, graduationYear, e.getMessage());
            return null;
        }
    }

    static Band band(List<Band> bands, BigDecimal mark) {
        int m = mark.setScale(0, RoundingMode.HALF_UP).intValue();
        for (Band b : bands) if (m >= b.min() && m <= b.max()) return b;
        return null;
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static BigDecimal number(String v) {
        if (blank(v)) return null;
        try {
            BigDecimal d = new BigDecimal(v.trim());
            return d.signum() < 0 || d.compareTo(BigDecimal.valueOf(99)) > 0 ? null : d.setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** Puts back in the queue readings whose worker stopped (server restart) and gives colleges with readings waiting a worker. */
    @Scheduled(cron = "${cims.registry.nactvet-results-cron:20 */2 * * * *}", zone = "Africa/Dar_es_Salaam")
    public void sweep() {
        jobLock.runOnce("nactvet-results-sweep", Duration.ofSeconds(90), Duration.ofSeconds(20), this::sweepNow);
    }

    public void sweepNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            TenantContext.TenantInfo info = new TenantContext.TenantInfo(t.getId(), t.getCode());
            try {
                Boolean waiting = TenantContext.callAs(info, () -> write.execute(x -> {
                    jdbc.update("""
                            update nactvet_result_pulls set status = 'QUEUED', message = 'Carrying on from where it stopped (the server restarted or the worker stopped).'
                            where status = 'RUNNING' and coalesce(heartbeat_at, started_at, requested_at) < now() - make_interval(mins => ?)""", STALE_MINUTES);
                    return jdbc.queryForObject("select exists (select 1 from nactvet_result_pulls where status = 'QUEUED')", Boolean.class);
                }));
                if (Boolean.TRUE.equals(waiting)) bus.publish(KIND, info, "");
            } catch (RuntimeException e) {
                log.warn("NACTVET result readings of {} not looked at: {}", t.getCode(), e.getMessage());
            }
        }
    }
}
