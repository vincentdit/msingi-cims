package tz.co.msingi.cims.quality.standards;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * NACTVET's Standards for TVET in Tanzania (2025), phases 1 and 2 (b132): the admission capacity of each programme by Appendix 3,
 * the trainer compliance register (Std 2), trainer and technician ratios, external examiners (Std 3 Part III), attachment MoUs,
 * places and insurance (Std 3 Part II) and the NACTVET quality assurance fee (section 1.2.13). The figures the standards give are
 * settings, so they follow NACTVET's answers without a new release.
 */
@Service
@RequiredArgsConstructor
public class StandardsService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /** The code people see: NACTVET's category code for a programme NACTVET lists, else CIMS's own (never an internal N code). */
    static final String PCODE = "case when coalesce(p.nactvet_programme_id, '') = '' then p.code else coalesce(trim(p.nactvet_category_code), '') end";

    // ------------------------------------------------------------------ settings

    public record Settings(int practicalRatio, int otherRatio, int technicianPracticalRatio, int technicianOtherRatio, String trainerRule,
                           int licenceYears, int licenceAlertDays, int cpdDaysRequired, int cpdWindowYears, int attachmentDaysRequired,
                           int industryMonthsRequired, int mouMinYears, int examinerTermYears, int examinerMaxTerms, BigDecimal qaFeePerTrainee,
                           String updatedByName) {
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        List<Settings> s = jdbc.query("""
                select practical_ratio, other_ratio, technician_practical_ratio, technician_other_ratio, trainer_rule, licence_years,
                       licence_alert_days, cpd_days_required, cpd_window_years, attachment_days_required, industry_months_required, mou_min_years,
                       examiner_term_years, examiner_max_terms, qa_fee_per_trainee, updated_by_name from standards_settings""",
                (rs, i) -> new Settings(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getString(5), rs.getInt(6), rs.getInt(7),
                        rs.getInt(8), rs.getInt(9), rs.getInt(10), rs.getInt(11), rs.getInt(12), rs.getInt(13), rs.getInt(14), rs.getBigDecimal(15),
                        rs.getString(16)));
        return s.isEmpty() ? new Settings(20, 45, 10, 20, "TIMES", 3, 90, 90, 2, 30, 12, 5, 3, 2, null, null) : s.get(0);
    }

    /** The further figures the standards give (b134): curriculum shares, the library, results upload, the Board, plans, Std 6. */
    public record Thresholds(int practicalMinPct, int softSkillsMinPct, int hospitalitySoftSkillsPct, int digitalLibraryPct, int resultsUploadDays,
                             int boardMinMeetings, int boardTermYears, int boardMaxTerms, int strategicPlanYears, int meFrameworkYears,
                             String vtcCategory, boolean vtcSectorSpecific, Integer digitalDeliveryPct, Integer trainerMaxHours, Integer mentorMaxPerDay,
                             Integer librarySeatsPct, Integer librarySeats, Integer onlineInfoPct, BigDecimal minAreaPerTrainee) {
    }

    static final Thresholds DEFAULT_THRESHOLDS = new Thresholds(75, 20, 40, 60, 30, 2, 3, 2, 5, 3, null, false, 5, 40, 5, 10, null, 95, null);

    @Transactional(readOnly = true)
    public Thresholds thresholds() {
        return jdbc.query("""
                select practical_min_pct, soft_skills_min_pct, hospitality_soft_skills_pct, digital_library_pct, results_upload_days, board_min_meetings,
                       board_term_years, board_max_terms, strategic_plan_years, me_framework_years, vtc_category, vtc_sector_specific,
                       digital_delivery_pct, trainer_max_hours, mentor_max_per_day, library_seats_pct, library_seats, online_info_pct,
                       min_area_per_trainee from standards_settings""",
                (rs, i) -> new Thresholds(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8),
                        rs.getInt(9), rs.getInt(10), rs.getString(11), rs.getBoolean(12), rs.getInt(13), rs.getInt(14), rs.getInt(15), rs.getInt(16),
                        (Integer) rs.getObject(17), rs.getInt(18), rs.getBigDecimal(19))).stream().findFirst().orElse(DEFAULT_THRESHOLDS);
    }

    @Transactional
    public Thresholds saveThresholds(Thresholds r) {
        for (int v : new int[]{r.practicalMinPct(), r.softSkillsMinPct(), r.hospitalitySoftSkillsPct(), r.digitalLibraryPct()}) {
            if (v < 0 || v > 100) throw new BusinessRuleException("INVALID_SETTING", "Each share is between 0 and 100 %");
        }
        for (int v : new int[]{r.resultsUploadDays(), r.boardMinMeetings(), r.boardTermYears(), r.boardMaxTerms(), r.strategicPlanYears(), r.meFrameworkYears()}) {
            if (v <= 0 || v > 500) throw new BusinessRuleException("INVALID_SETTING", "Each number of days, meetings, terms and years is between 1 and 500");
        }
        // b135: figures not sent keep their value
        Thresholds now = thresholds();
        int digital = r.digitalDeliveryPct() == null ? now.digitalDeliveryPct() : r.digitalDeliveryPct();
        int hours = r.trainerMaxHours() == null ? now.trainerMaxHours() : r.trainerMaxHours();
        int mentor = r.mentorMaxPerDay() == null ? now.mentorMaxPerDay() : r.mentorMaxPerDay();
        int seatsPct = r.librarySeatsPct() == null ? now.librarySeatsPct() : r.librarySeatsPct();
        if (digital < 0 || digital > 100 || seatsPct < 0 || seatsPct > 100) throw new BusinessRuleException("INVALID_SETTING", "Each share is between 0 and 100 %");
        if (hours < 1 || hours > 80) throw new BusinessRuleException("INVALID_SETTING", "A trainer's hours a week are between 1 and 80");
        if (mentor < 1 || mentor > 50) throw new BusinessRuleException("INVALID_SETTING", "A mentor's trainees a day are between 1 and 50");
        if (r.librarySeats() != null && r.librarySeats() < 0) throw new BusinessRuleException("INVALID_SETTING", "Library seats cannot be negative");
        int online = r.onlineInfoPct() == null ? now.onlineInfoPct() : r.onlineInfoPct();
        if (online < 0 || online > 100) throw new BusinessRuleException("INVALID_SETTING", "Each share is between 0 and 100 %");
        BigDecimal area = r.minAreaPerTrainee();
        if (area != null && (area.signum() <= 0 || area.compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new BusinessRuleException("INVALID_SETTING", "The floor area a trainee needs is more than 0 and at most 100 m²");
        }
        String cat = r.vtcCategory() == null || r.vtcCategory().isBlank() ? null : r.vtcCategory().trim().toUpperCase(Locale.ROOT);
        if (cat != null && !List.of("A", "B", "C", "D").contains(cat)) throw new BusinessRuleException("INVALID_SETTING", "The category is A, B, C or D");
        jdbc.update("insert into standards_settings (tenant_id) values (?) on conflict (tenant_id) do nothing", TenantContext.require().id());
        jdbc.update("""
                update standards_settings set practical_min_pct = ?, soft_skills_min_pct = ?, hospitality_soft_skills_pct = ?, digital_library_pct = ?,
                    results_upload_days = ?, board_min_meetings = ?, board_term_years = ?, board_max_terms = ?, strategic_plan_years = ?,
                    me_framework_years = ?, vtc_category = ?, vtc_sector_specific = ?, digital_delivery_pct = ?, trainer_max_hours = ?,
                    mentor_max_per_day = ?, library_seats_pct = ?, library_seats = ?, online_info_pct = ?, min_area_per_trainee = ?, updated_by_name = ?, updated_at = now()""",
                r.practicalMinPct(), r.softSkillsMinPct(), r.hospitalitySoftSkillsPct(), r.digitalLibraryPct(), r.resultsUploadDays(), r.boardMinMeetings(),
                r.boardTermYears(), r.boardMaxTerms(), r.strategicPlanYears(), r.meFrameworkYears(), cat, r.vtcSectorSpecific(), digital, hours, mentor,
                seatsPct, r.librarySeats(), online, area, CurrentUser.name());
        audit.record("STANDARDS_THRESHOLDS_SAVED", "StandardsSettings", TenantContext.require().id(), Map.of("practicalMinPct", r.practicalMinPct(),
                "vtcCategory", String.valueOf(cat)));
        return thresholds();
    }

    @Transactional
    public Settings saveSettings(Settings r) {
        if (!"TIMES".equals(r.trainerRule()) && !"DIVIDED".equals(r.trainerRule())) {
            throw new BusinessRuleException("INVALID_RULE", "The trainer rule is TIMES or DIVIDED");
        }
        for (int v : new int[]{r.practicalRatio(), r.otherRatio(), r.technicianPracticalRatio(), r.technicianOtherRatio(), r.licenceYears(),
                r.cpdWindowYears(), r.mouMinYears(), r.examinerTermYears(), r.examinerMaxTerms()}) {
            if (v <= 0 || v > 500) throw new BusinessRuleException("INVALID_SETTING", "Each ratio and number of years is between 1 and 500");
        }
        if (r.qaFeePerTrainee() != null && r.qaFeePerTrainee().signum() < 0) throw new BusinessRuleException("INVALID_SETTING", "The fee cannot be negative");
        jdbc.update("""
                insert into standards_settings (tenant_id, practical_ratio, other_ratio, technician_practical_ratio, technician_other_ratio, trainer_rule,
                    licence_years, licence_alert_days, cpd_days_required, cpd_window_years, attachment_days_required, industry_months_required,
                    mou_min_years, examiner_term_years, examiner_max_terms, qa_fee_per_trainee, updated_by_name, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (tenant_id) do update set practical_ratio = excluded.practical_ratio, other_ratio = excluded.other_ratio,
                    technician_practical_ratio = excluded.technician_practical_ratio, technician_other_ratio = excluded.technician_other_ratio,
                    trainer_rule = excluded.trainer_rule, licence_years = excluded.licence_years, licence_alert_days = excluded.licence_alert_days,
                    cpd_days_required = excluded.cpd_days_required, cpd_window_years = excluded.cpd_window_years,
                    attachment_days_required = excluded.attachment_days_required, industry_months_required = excluded.industry_months_required,
                    mou_min_years = excluded.mou_min_years, examiner_term_years = excluded.examiner_term_years,
                    examiner_max_terms = excluded.examiner_max_terms, qa_fee_per_trainee = excluded.qa_fee_per_trainee,
                    updated_by_name = excluded.updated_by_name, updated_at = now()""",
                TenantContext.require().id(), r.practicalRatio(), r.otherRatio(), r.technicianPracticalRatio(), r.technicianOtherRatio(), r.trainerRule(),
                r.licenceYears(), Math.max(0, r.licenceAlertDays()), Math.max(0, r.cpdDaysRequired()), r.cpdWindowYears(),
                Math.max(0, r.attachmentDaysRequired()), Math.max(0, r.industryMonthsRequired()), r.mouMinYears(), r.examinerTermYears(),
                r.examinerMaxTerms(), r.qaFeePerTrainee(), CurrentUser.name());
        audit.record("STANDARDS_SETTINGS_SAVED", "StandardsSettings", TenantContext.require().id(), Map.of("trainerRule", r.trainerRule(),
                "practicalRatio", r.practicalRatio(), "otherRatio", r.otherRatio()));
        return settings();
    }

    // ------------------------------------------------------------------ the semester the figures are for

    public record SemesterOption(Long id, String name, String academicYear, boolean current) {
    }

    @Transactional(readOnly = true)
    public List<SemesterOption> semesters() {
        Long cur = currentSemester(null);
        return jdbc.query("""
                select s.id, s.name, y.code from semesters s join academic_years y on y.id = s.academic_year_id order by s.start_date desc limit 12""",
                (rs, i) -> new SemesterOption(rs.getLong(1), rs.getString(2), rs.getString(3), Objects.equals(cur, rs.getLong(1))));
    }

    /** The semester asked for, else the one running today, else the latest one with approved registrations, else the latest. */
    Long currentSemester(Long asked) {
        if (asked != null) return asked;
        List<Long> s = jdbc.queryForList("""
                select id from semesters order by (current_date between start_date and end_date) desc,
                  (exists (select 1 from semester_registrations r where r.semester_id = semesters.id and r.status = 'APPROVED')) desc,
                  start_date desc limit 1""", Long.class);
        return s.isEmpty() ? null : s.get(0);
    }

    // ------------------------------------------------------------------ Appendix 3: admission capacity

    /** One of the four limits of Appendix 3: its value in trainees, or null when its figures are not given. */
    public record Limit(String name, Integer value, String working) {
    }

    public record CapacityRow(Long programmeId, String code, String name, String awardFamily, int level, String department, boolean practical,
                              Integer seats, BigDecimal spacePerStudent, Integer equipment, BigDecimal equipmentPerStudent, Integer trainersGiven,
                              int trainersInCims, Integer placements, int ratio, List<Limit> limits, Integer capacity, String limitedBy,
                              Integer windowCapacity, String window, int enrolled, String note) {
    }

    public record CapacityRequest(Boolean practical, Integer seats, BigDecimal spacePerStudent, Integer equipment, BigDecimal equipmentPerStudent,
                                  Integer trainers, Integer placements, String note) {
    }

    /** C = min(I / S, T and R, M / Ms, P), with each limit shown so the office sees which one binds (Appendix 3). */
    static List<Limit> limits(Settings st, boolean practical, Integer seats, BigDecimal space, Integer equipment, BigDecimal perStudent,
                              int trainers, Integer placements) {
        int ratio = practical ? st.practicalRatio() : st.otherRatio();
        List<Limit> out = new ArrayList<>();
        out.add(seats == null || space == null ? new Limit("Infrastructure", null, "Give the seats (I) and the space per student (S)")
                : new Limit("Infrastructure", BigDecimal.valueOf(seats).divide(space, 0, RoundingMode.FLOOR).intValue(), seats + " ÷ " + plain(space)));
        out.add("DIVIDED".equals(st.trainerRule())
                ? new Limit("Trainers", BigDecimal.valueOf(trainers).divide(BigDecimal.valueOf(ratio), 0, RoundingMode.FLOOR).intValue(),
                        trainers + " ÷ " + ratio + " (as Appendix 3's worked example reads)")
                : new Limit("Trainers", trainers * ratio, trainers + " trainer(s) × " + ratio + " trainees each (1:" + ratio + ")"));
        out.add(equipment == null || perStudent == null ? new Limit("Equipment", null, "Give the equipment (M) and the equipment per student (Ms)")
                : new Limit("Equipment", BigDecimal.valueOf(equipment).divide(perStudent, 0, RoundingMode.FLOOR).intValue(), equipment + " ÷ " + plain(perStudent)));
        out.add(placements == null ? new Limit("Placements", null, "Give the guaranteed attachment places (P)")
                : new Limit("Placements", placements, placements + " guaranteed place(s)"));
        return out;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    @Transactional(readOnly = true)
    public List<CapacityRow> capacity(Long semesterIn) {
        Settings st = settings();
        Long sem = currentSemester(semesterIn);
        Map<Long, Integer> trainers = trainersByProgramme(sem);
        Map<Long, Integer> enrolled = enrolledByProgramme(sem);
        return jdbc.query("""
                select p.id, %s, p.name, p.award_family, p.award_level, d.name, coalesce(c.practical, true), c.seats, c.space_per_student, c.equipment,
                       c.equipment_per_student, c.trainers, c.placements, c.note,
                       (select wp.capacity from window_programmes wp join admission_windows w on w.id = wp.window_id
                         where wp.programme_id = p.id and w.status <> 'DRAFT' order by w.closes_at desc limit 1),
                       (select w.name from window_programmes wp join admission_windows w on w.id = wp.window_id
                         where wp.programme_id = p.id and w.status <> 'DRAFT' order by w.closes_at desc limit 1)
                from programmes p join departments d on d.id = p.department_id left join programme_capacity c on c.programme_id = p.id
                where p.active order by d.name, p.name""".formatted(PCODE), (rs, i) -> {
            long id = rs.getLong(1);
            boolean practical = rs.getBoolean(7);
            Integer seats = (Integer) rs.getObject(8), equipment = (Integer) rs.getObject(10), tGiven = (Integer) rs.getObject(12),
                    placements = (Integer) rs.getObject(13), window = (Integer) rs.getObject(15);
            int tCims = trainers.getOrDefault(id, 0);
            List<Limit> ls = limits(st, practical, seats, rs.getBigDecimal(9), equipment, rs.getBigDecimal(11), tGiven != null ? tGiven : tCims, placements);
            Limit min = ls.stream().filter(l -> l.value() != null).min(Comparator.comparingInt(Limit::value)).orElse(null);
            return new CapacityRow(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getString(6), practical, seats,
                    rs.getBigDecimal(9), equipment, rs.getBigDecimal(11), tGiven, tCims, placements, practical ? st.practicalRatio() : st.otherRatio(),
                    ls, min == null ? null : min.value(), min == null ? null : min.name(), window, rs.getString(16), enrolled.getOrDefault(id, 0),
                    rs.getString(14));
        });
    }

    @Transactional
    public List<CapacityRow> saveCapacity(Long programmeId, CapacityRequest r) {
        if (jdbc.queryForObject("select count(*) from programmes where id = ?", Integer.class, programmeId) == 0) {
            throw new NotFoundException("Programme", programmeId);
        }
        for (Integer v : new Integer[]{r.seats(), r.equipment(), r.trainers(), r.placements()}) {
            if (v != null && v < 0) throw new BusinessRuleException("INVALID_CAPACITY", "Numbers cannot be negative");
        }
        for (BigDecimal v : new BigDecimal[]{r.spacePerStudent(), r.equipmentPerStudent()}) {
            if (v != null && v.signum() <= 0) throw new BusinessRuleException("INVALID_CAPACITY", "Space and equipment per student are more than 0");
        }
        jdbc.update("""
                insert into programme_capacity (tenant_id, programme_id, practical, seats, space_per_student, equipment, equipment_per_student, trainers,
                    placements, note, updated_by_name, updated_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (tenant_id, programme_id) do update set practical = excluded.practical, seats = excluded.seats,
                    space_per_student = excluded.space_per_student, equipment = excluded.equipment, equipment_per_student = excluded.equipment_per_student,
                    trainers = excluded.trainers, placements = excluded.placements, note = excluded.note, updated_by_name = excluded.updated_by_name,
                    updated_at = now()""",
                TenantContext.require().id(), programmeId, r.practical() == null || r.practical(), r.seats(), r.spacePerStudent(), r.equipment(),
                r.equipmentPerStudent(), r.trainers(), r.placements(), blank(r.note()), CurrentUser.name());
        audit.record("PROGRAMME_CAPACITY_SAVED", "Programme", programmeId, Map.of("seats", String.valueOf(r.seats()), "equipment",
                String.valueOf(r.equipment()), "placements", String.valueOf(r.placements())));
        return capacity(null);
    }

    /** Distinct trainers teaching the programme's students in the semester: lecturers of the offerings its students are registered on. */
    Map<Long, Integer> trainersByProgramme(Long sem) {
        Map<Long, Integer> out = new HashMap<>();
        if (sem == null) return out;
        jdbc.query("""
                select c.programme_id, count(distinct os.user_id) from semester_registrations sr join curricula c on c.id = sr.curriculum_id
                join module_registrations mr on mr.semester_registration_id = sr.id
                join module_offerings mo on mo.module_id = mr.module_id and mo.semester_id = sr.semester_id
                join offering_staff os on os.offering_id = mo.id
                where sr.semester_id = ? and sr.status = 'APPROVED' group by c.programme_id""",
                rs -> { out.put(rs.getLong(1), rs.getInt(2)); }, sem);
        return out;
    }

    Map<Long, Integer> enrolledByProgramme(Long sem) {
        Map<Long, Integer> out = new HashMap<>();
        if (sem == null) return out;
        jdbc.query("""
                select c.programme_id, count(distinct sr.student_id) from semester_registrations sr join curricula c on c.id = sr.curriculum_id
                where sr.semester_id = ? and sr.status = 'APPROVED' group by c.programme_id""",
                rs -> { out.put(rs.getLong(1), rs.getInt(2)); }, sem);
        return out;
    }

    // ------------------------------------------------------------------ Std 2: ratios

    public record ProgrammeRatio(Long programmeId, String code, String name, boolean practical, int students, int trainers, int limit, boolean ok) {
    }

    public record DepartmentRatio(Long departmentId, String department, int students, int technicians, int limit, boolean practical, boolean ok) {
    }

    public record Ratios(Long semesterId, String semester, List<ProgrammeRatio> programmes, List<DepartmentRatio> departments) {
    }

    /** Trainees per trainer for each programme, and per technician for each department, against the limits of Std 2 (c) and (d). */
    @Transactional(readOnly = true)
    public Ratios ratios(Long semesterIn) {
        Settings st = settings();
        Long sem = currentSemester(semesterIn);
        String semName = sem == null ? null : jdbc.queryForObject("""
                select s.name || ' ' || y.code from semesters s join academic_years y on y.id = s.academic_year_id where s.id = ?""", String.class, sem);
        Map<Long, Integer> trainers = trainersByProgramme(sem), enrolled = enrolledByProgramme(sem);
        List<ProgrammeRatio> ps = new ArrayList<>();
        Map<Long, int[]> byDept = new LinkedHashMap<>();   // students, any practical
        Map<Long, String> deptNames = new HashMap<>();
        jdbc.query("""
                select p.id, %s, p.name, coalesce(c.practical, true), p.department_id, d.name from programmes p join departments d on d.id = p.department_id
                left join programme_capacity c on c.programme_id = p.id where p.active order by d.name, p.name""".formatted(PCODE), rs -> {
            long id = rs.getLong(1);
            int students = enrolled.getOrDefault(id, 0);
            if (students == 0) return;
            boolean practical = rs.getBoolean(4);
            int t = trainers.getOrDefault(id, 0), limit = practical ? st.practicalRatio() : st.otherRatio();
            ps.add(new ProgrammeRatio(id, rs.getString(2), rs.getString(3), practical, students, t, limit, t > 0 && students <= (long) t * limit));
            int[] d = byDept.computeIfAbsent(rs.getLong(5), k -> new int[2]);
            d[0] += students;
            if (practical) d[1] = 1;
            deptNames.put(rs.getLong(5), rs.getString(6));
        });
        Map<Long, Integer> techs = new HashMap<>();
        jdbc.query("select department_id, count(*) from staff_members where status = 'ACTIVE' and category = 'TECHNICAL' and department_id is not null "
                + "group by department_id", rs -> { techs.put(rs.getLong(1), rs.getInt(2)); });
        List<DepartmentRatio> ds = new ArrayList<>();
        byDept.forEach((dept, v) -> {
            boolean practical = v[1] == 1;
            int t = techs.getOrDefault(dept, 0), limit = practical ? st.technicianPracticalRatio() : st.technicianOtherRatio();
            ds.add(new DepartmentRatio(dept, deptNames.get(dept), v[0], t, limit, practical, t > 0 && v[0] <= (long) t * limit));
        });
        return new Ratios(sem, semName, ps, ds);
    }

    // ------------------------------------------------------------------ Std 2: the trainer compliance register

    /** OK, or what is wrong, for one requirement of Std 2. */
    public record Check(String state, String detail) {
        static Check ok(String d) {
            return new Check("OK", d);
        }

        static Check warn(String d) {
            return new Check("WARNING", d);
        }

        static Check bad(String d) {
            return new Check("MISSING", d);
        }
    }

    public record Trainer(Long staffId, String staffNo, String name, String department, String highestQualification, Integer levelTaught,
                          String licenceNo, LocalDate licenceExpiresOn, Integer industryMonths, int trainingDays, int attachmentDays,
                          Check licence, Check qualification, Check industry, Check training, Check attachment, boolean compliant) {
    }

    public record TrainerRequest(String licenceNo, LocalDate licenceExpiresOn, Integer industryExperienceMonths) {
    }

    public record Development(Long id, Long staffId, String kind, String title, String provider, LocalDate startsOn, LocalDate endsOn, int days,
                              String createdByName) {
    }

    public record DevelopmentRequest(String kind, String title, String provider, LocalDate startsOn, LocalDate endsOn, Integer days) {
    }

    /** NTA level of a staff qualification (Tanzania qualifications framework), to see it is at least one above the level taught. */
    static int qualificationLevel(String q) {
        if (q == null) return 0;
        return switch (q) {
            case "CERTIFICATE" -> 5;
            case "DIPLOMA" -> 6;
            case "ADVANCED_DIPLOMA" -> 7;
            case "BACHELOR" -> 8;
            case "POSTGRADUATE_DIPLOMA", "MASTERS" -> 9;
            case "PHD" -> 10;
            default -> 0;
        };
    }

    static Check licence(String no, LocalDate expires, LocalDate today, int alertDays) {
        if (no == null || no.isBlank()) return Check.bad("No NACTVET trainer licence recorded");
        if (expires == null) return Check.warn("Licence " + no + ": expiry date not recorded");
        if (expires.isBefore(today)) return Check.bad("Licence " + no + " expired on " + expires);
        if (!expires.isAfter(today.plusDays(alertDays))) return Check.warn("Licence " + no + " expires on " + expires + ": renew it");
        return Check.ok("Licence " + no + " valid to " + expires);
    }

    static Check qualification(String highest, Integer levelTaught) {
        int q = qualificationLevel(highest);
        if (q == 0) return Check.bad("Highest qualification not recorded");
        if (levelTaught == null) return Check.ok("Not teaching an NTA module this semester");
        return q > levelTaught ? Check.ok("Level " + q + " qualification for NTA Level " + levelTaught + " teaching")
                : Check.bad("Level " + q + " qualification for NTA Level " + levelTaught + " teaching: needs level " + (levelTaught + 1) + " or above");
    }

    @Transactional(readOnly = true)
    public List<Trainer> trainers(Long semesterIn) {
        Settings st = settings();
        Long sem = currentSemester(semesterIn);
        LocalDate today = LocalDate.now();
        Map<Long, Integer> taught = new HashMap<>();
        if (sem != null) {
            jdbc.query("""
                    select sm.id, max(m.nta_level) from staff_members sm join offering_staff os on os.user_id = sm.user_id
                    join module_offerings mo on mo.id = os.offering_id join modules m on m.id = mo.module_id
                    where mo.semester_id = ? and m.nta_level >= 4 group by sm.id""", rs -> { taught.put(rs.getLong(1), rs.getInt(2)); }, sem);
        }
        Map<Long, int[]> dev = new HashMap<>();
        jdbc.query("""
                select staff_id, coalesce(sum(days) filter (where kind = 'TRAINING' and ends_on >= ?), 0),
                       coalesce(sum(days) filter (where kind = 'ATTACHMENT' and ends_on >= ?), 0)
                from staff_development group by staff_id""",
                rs -> { dev.put(rs.getLong(1), new int[]{rs.getInt(2), rs.getInt(3)}); },
                today.minusYears(st.cpdWindowYears()), today.minusYears(1));
        return jdbc.query("""
                select sm.id, sm.staff_no, trim(coalesce(sm.title || ' ', '') || sm.full_name), d.name, sm.highest_qualification, sm.nactvet_licence_no,
                       sm.licence_expires_on, sm.industry_experience_months
                from staff_members sm left join departments d on d.id = sm.department_id
                where sm.status = 'ACTIVE' and sm.category = 'ACADEMIC' order by sm.full_name""", (rs, i) -> {
            long id = rs.getLong(1);
            Integer level = taught.get(id);
            Integer months = (Integer) rs.getObject(8);
            int[] d = dev.getOrDefault(id, new int[2]);
            LocalDate exp = rs.getObject(7, LocalDate.class);
            Check lic = licence(rs.getString(6), exp, today, st.licenceAlertDays());
            Check qual = qualification(rs.getString(5), level);
            Check ind = months == null ? Check.bad("Industry experience not recorded")
                    : months >= st.industryMonthsRequired() ? Check.ok(months + " months in industry")
                    : Check.bad(months + " months in industry: " + st.industryMonthsRequired() + " needed on first appointment");
            Check tr = d[0] >= st.cpdDaysRequired() ? Check.ok(d[0] + " days' training in " + st.cpdWindowYears() + " years")
                    : Check.warn(d[0] + " days' training in " + st.cpdWindowYears() + " years: " + st.cpdDaysRequired() + " needed");
            Check at = d[1] >= st.attachmentDaysRequired() ? Check.ok(d[1] + " days' industrial attachment in the last year")
                    : Check.warn(d[1] + " days' industrial attachment in the last year: " + st.attachmentDaysRequired() + " needed");
            boolean compliant = List.of(lic, qual, ind, tr, at).stream().allMatch(c -> "OK".equals(c.state()));
            return new Trainer(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), level, rs.getString(6), exp, months,
                    d[0], d[1], lic, qual, ind, tr, at, compliant);
        });
    }

    @Transactional
    public void saveTrainer(Long staffId, TrainerRequest r) {
        if (r.industryExperienceMonths() != null && (r.industryExperienceMonths() < 0 || r.industryExperienceMonths() > 720)) {
            throw new BusinessRuleException("INVALID_MONTHS", "Industry experience is between 0 and 720 months");
        }
        int n = jdbc.update("update staff_members set nactvet_licence_no = ?, licence_expires_on = ?, industry_experience_months = ?, updated_at = now() where id = ?",
                blank(r.licenceNo()), r.licenceExpiresOn(), r.industryExperienceMonths(), staffId);
        if (n == 0) throw new NotFoundException("Staff member", staffId);
        audit.record("TRAINER_LICENCE_SAVED", "StaffMember", staffId, Map.of("licence", String.valueOf(blank(r.licenceNo())),
                "expires", String.valueOf(r.licenceExpiresOn())));
    }

    @Transactional(readOnly = true)
    public List<Development> development(Long staffId) {
        return jdbc.query("""
                select id, staff_id, kind, title, provider, starts_on, ends_on, days, created_by_name from staff_development where staff_id = ?
                order by starts_on desc""", (rs, i) -> new Development(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getObject(6, LocalDate.class), rs.getObject(7, LocalDate.class), rs.getInt(8), rs.getString(9)), staffId);
    }

    @Transactional
    public List<Development> addDevelopment(Long staffId, DevelopmentRequest r) {
        if (!"TRAINING".equals(r.kind()) && !"ATTACHMENT".equals(r.kind())) throw new BusinessRuleException("INVALID_KIND", "TRAINING or ATTACHMENT");
        if (r.title() == null || r.title().isBlank() || r.startsOn() == null || r.endsOn() == null) {
            throw new BusinessRuleException("MISSING_DETAILS", "Give the title and the dates");
        }
        if (r.endsOn().isBefore(r.startsOn())) throw new BusinessRuleException("INVALID_DATES", "The end is before the start");
        if (r.startsOn().isAfter(LocalDate.now())) throw new BusinessRuleException("INVALID_DATES", "Record training or attachment once it has started");
        int days = r.days() != null ? r.days() : (int) ChronoUnit.DAYS.between(r.startsOn(), r.endsOn()) + 1;
        if (days <= 0 || days > 1000) throw new BusinessRuleException("INVALID_DAYS", "The number of days is between 1 and 1000");
        if (jdbc.queryForObject("select count(*) from staff_members where id = ?", Integer.class, staffId) == 0) throw new NotFoundException("Staff member", staffId);
        jdbc.update("""
                insert into staff_development (tenant_id, staff_id, kind, title, provider, starts_on, ends_on, days, created_by_name)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""", TenantContext.require().id(), staffId, r.kind(), r.title().trim(), blank(r.provider()),
                r.startsOn(), r.endsOn(), days, CurrentUser.name());
        audit.record("TRAINER_DEVELOPMENT_ADDED", "StaffMember", staffId, Map.of("kind", r.kind(), "title", r.title().trim(), "days", days));
        return development(staffId);
    }

    @Transactional
    public List<Development> deleteDevelopment(Long id) {
        List<Long> staff = jdbc.queryForList("select staff_id from staff_development where id = ?", Long.class, id);
        if (staff.isEmpty()) throw new NotFoundException("Training record", id);
        jdbc.update("delete from staff_development where id = ?", id);
        audit.record("TRAINER_DEVELOPMENT_REMOVED", "StaffMember", staff.get(0), Map.of("record", id));
        return development(staff.get(0));
    }

    // ------------------------------------------------------------------ Std 3 Part III: external examiners

    public record Examiner(Long id, String fullName, String institution, String specialisation, String phone, String email, Long departmentId,
                           String department, String programmes, String nactvetApproval, LocalDate approvedOn, int termNo, LocalDate termStartsOn,
                           LocalDate termEndsOn, boolean active, List<ExaminerReport> reports, List<String> problems) {
    }

    public record ExaminerReport(Long id, String academicYear, LocalDate receivedOn, LocalDate sentToNactvetOn, String note, String fileName) {
    }

    public record ExaminerRequest(String fullName, String institution, String specialisation, String phone, String email, Long departmentId,
                                  String programmes, String nactvetApproval, LocalDate approvedOn, Integer termNo, LocalDate termStartsOn,
                                  LocalDate termEndsOn, Boolean active) {
    }

    @Transactional(readOnly = true)
    public List<Examiner> examiners() {
        Settings st = settings();
        LocalDate today = LocalDate.now();
        Map<Long, List<ExaminerReport>> reports = new HashMap<>();
        jdbc.query("""
                select id, examiner_id, academic_year, received_on, sent_to_nactvet_on, note, file_name from external_examiner_reports
                order by academic_year desc""", rs -> {
            reports.computeIfAbsent(rs.getLong(2), k -> new ArrayList<>()).add(new ExaminerReport(rs.getLong(1), rs.getString(3),
                    rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7)));
        });
        String thisYear = jdbc.queryForList("select code from academic_years where is_current", String.class).stream().findFirst().orElse(null);
        return jdbc.query("""
                select e.id, e.full_name, e.institution, e.specialisation, e.phone, e.email, e.department_id, d.name, e.programmes, e.nactvet_approval,
                       e.approved_on, e.term_no, e.term_starts_on, e.term_ends_on, e.active
                from external_examiners e left join departments d on d.id = e.department_id order by e.active desc, e.full_name""", (rs, i) -> {
            List<ExaminerReport> rp = reports.getOrDefault(rs.getLong(1), List.of());
            List<String> problems = new ArrayList<>();
            LocalDate ends = rs.getObject(14, LocalDate.class), starts = rs.getObject(13, LocalDate.class);
            boolean active = rs.getBoolean(15);
            if (active) {
                if (rs.getString(10) == null) problems.add("No NACTVET approval recorded");
                if (rs.getInt(12) > st.examinerMaxTerms()) problems.add("Term " + rs.getInt(12) + ": at most " + st.examinerMaxTerms() + " terms");
                if (ends.isBefore(today)) problems.add("Term ended on " + ends);
                else if (!ends.isAfter(today.plusDays(90))) problems.add("Term ends on " + ends);
                if (ChronoUnit.MONTHS.between(starts, ends) > st.examinerTermYears() * 12L) problems.add("Term longer than " + st.examinerTermYears() + " years");
                if (thisYear != null && rp.stream().noneMatch(x -> thisYear.equals(x.academicYear()))) problems.add("No report for " + thisYear + " yet");
                rp.stream().filter(x -> x.sentToNactvetOn() == null).findFirst()
                        .ifPresent(x -> problems.add("Report for " + x.academicYear() + " not yet sent to NACTVET"));
            }
            return new Examiner(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                    (Long) rs.getObject(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getObject(11, LocalDate.class), rs.getInt(12),
                    starts, ends, active, rp, problems);
        });
    }

    @Transactional
    public List<Examiner> saveExaminer(Long id, ExaminerRequest r) {
        if (r.fullName() == null || r.fullName().isBlank() || r.institution() == null || r.institution().isBlank()
                || r.termStartsOn() == null || r.termEndsOn() == null) {
            throw new BusinessRuleException("MISSING_DETAILS", "Give the name, the institution and the term");
        }
        if (!r.termEndsOn().isAfter(r.termStartsOn())) throw new BusinessRuleException("INVALID_DATES", "The term ends after it starts");
        Settings st = settings();
        int term = r.termNo() == null ? 1 : r.termNo();
        if (term < 1 || term > st.examinerMaxTerms()) {
            throw new BusinessRuleException("TOO_MANY_TERMS", "An external examiner serves at most " + st.examinerMaxTerms() + " terms");
        }
        if (r.termEndsOn().isAfter(r.termStartsOn().plusYears(st.examinerTermYears()))) {
            throw new BusinessRuleException("TERM_TOO_LONG", "A term is at most " + st.examinerTermYears() + " years");
        }
        Object[] v = {r.fullName().trim(), r.institution().trim(), blank(r.specialisation()), blank(r.phone()), blank(r.email()), r.departmentId(),
                blank(r.programmes()), blank(r.nactvetApproval()), r.approvedOn(), term, r.termStartsOn(), r.termEndsOn(), r.active() == null || r.active()};
        if (id == null) {
            Object[] w = new Object[v.length + 2];
            w[0] = TenantContext.require().id();
            System.arraycopy(v, 0, w, 1, v.length);
            w[w.length - 1] = CurrentUser.name();
            jdbc.update("""
                    insert into external_examiners (tenant_id, full_name, institution, specialisation, phone, email, department_id, programmes,
                        nactvet_approval, approved_on, term_no, term_starts_on, term_ends_on, active, created_by_name)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", w);
        } else {
            Object[] w = Arrays.copyOf(v, v.length + 1);
            w[v.length] = id;
            if (jdbc.update("""
                    update external_examiners set full_name = ?, institution = ?, specialisation = ?, phone = ?, email = ?, department_id = ?,
                        programmes = ?, nactvet_approval = ?, approved_on = ?, term_no = ?, term_starts_on = ?, term_ends_on = ?, active = ? where id = ?""",
                    w) == 0) throw new NotFoundException("External examiner", id);
        }
        audit.record(id == null ? "EXTERNAL_EXAMINER_ADDED" : "EXTERNAL_EXAMINER_UPDATED", "ExternalExaminer", id == null ? 0L : id,
                Map.of("name", r.fullName().trim(), "term", term));
        return examiners();
    }

    @Transactional
    public List<Examiner> addReport(Long examinerId, String academicYear, LocalDate receivedOn, LocalDate sentOn, String note, MultipartFile file) {
        if (academicYear == null || !academicYear.matches("\\d{4}/\\d{4}")) throw new BusinessRuleException("INVALID_YEAR", "The academic year is like 2025/2026");
        if (receivedOn == null) throw new BusinessRuleException("MISSING_DETAILS", "Give the date the report was received");
        if (jdbc.queryForObject("select count(*) from external_examiners where id = ?", Integer.class, examinerId) == 0) {
            throw new NotFoundException("External examiner", examinerId);
        }
        byte[] data = null;
        String name = null, type = null;
        if (file != null && !file.isEmpty()) {
            if (file.getSize() > 10 * 1024 * 1024) throw new BusinessRuleException("FILE_TOO_LARGE", "The report file is at most 10 MB");
            try {
                data = file.getBytes();
            } catch (IOException e) {
                throw new BusinessRuleException("FILE_UNREADABLE", "The file could not be read");
            }
            name = file.getOriginalFilename();
            type = file.getContentType();
        }
        jdbc.update("""
                insert into external_examiner_reports (tenant_id, examiner_id, academic_year, received_on, sent_to_nactvet_on, note, file_name, content_type,
                    data, created_by_name) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (examiner_id, academic_year) do update set received_on = excluded.received_on, sent_to_nactvet_on = excluded.sent_to_nactvet_on,
                    note = excluded.note, file_name = coalesce(excluded.file_name, external_examiner_reports.file_name),
                    content_type = coalesce(excluded.content_type, external_examiner_reports.content_type),
                    data = coalesce(excluded.data, external_examiner_reports.data)""",
                TenantContext.require().id(), examinerId, academicYear, receivedOn, sentOn, blank(note), name, type, data, CurrentUser.name());
        audit.record("EXTERNAL_EXAMINER_REPORT", "ExternalExaminer", examinerId, Map.of("year", academicYear));
        return examiners();
    }

    public record ReportFile(String fileName, String contentType, byte[] data) {
    }

    @Transactional(readOnly = true)
    public ReportFile reportFile(Long reportId) {
        return jdbc.query("select file_name, content_type, data from external_examiner_reports where id = ? and data is not null",
                        (rs, i) -> new ReportFile(rs.getString(1), rs.getString(2), rs.getBytes(3)), reportId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Report file", reportId));
    }

    // ------------------------------------------------------------------ Std 3 Part II: attachment

    public record Organisation(Long id, String name, String region, Integer places, LocalDate mouSignedOn, LocalDate mouExpiresOn, boolean active,
                               Check mou) {
    }

    public record PlacementInsurance(Long id, String student, String registrationNo, String programme, String organisation, LocalDate startsOn,
                                     boolean insured, String insuranceRef) {
    }

    public record Attachment(Long periodId, String period, int guaranteedPlaces, int studentsInPeriod, List<Organisation> organisations,
                             List<PlacementInsurance> placements, int insured) {
    }

    public record MouRequest(LocalDate mouSignedOn, LocalDate mouExpiresOn, Integer places) {
    }

    public record InsuranceRequest(Boolean insured, String insuranceRef) {
    }

    static Check mou(LocalDate signed, LocalDate expires, LocalDate today, int minYears) {
        if (signed == null || expires == null) return Check.bad("No MoU recorded");
        if (expires.isBefore(today)) return Check.bad("MoU expired on " + expires);
        if (expires.isBefore(signed.plusYears(minYears))) return Check.warn("MoU for less than " + minYears + " years");
        if (!expires.isAfter(today.plusDays(180))) return Check.warn("MoU expires on " + expires);
        return Check.ok("MoU to " + expires);
    }

    /** Organisations with their MoU and places, and the placements of the latest attachment period with their insurance. */
    @Transactional(readOnly = true)
    public Attachment attachment() {
        Settings st = settings();
        LocalDate today = LocalDate.now();
        List<Organisation> orgs = jdbc.query("""
                select id, name, region, capacity, mou_signed_on, mou_expires_on, active from placement_organisations
                where not proposed_by_student or exists (select 1 from ipt_placements p where p.organisation_id = placement_organisations.id)
                order by active desc, name""", (rs, i) -> {
            LocalDate s = rs.getObject(5, LocalDate.class), e = rs.getObject(6, LocalDate.class);
            return new Organisation(rs.getLong(1), rs.getString(2), rs.getString(3), (Integer) rs.getObject(4), s, e, rs.getBoolean(7),
                    mou(s, e, today, st.mouMinYears()));
        });
        int guaranteed = orgs.stream().filter(o -> o.active() && !"MISSING".equals(o.mou().state()) && o.places() != null)
                .mapToInt(Organisation::places).sum();
        List<Map<String, Object>> period = jdbc.queryForList("select id, name from ipt_periods order by starts_on desc limit 1");
        Long pid = period.isEmpty() ? null : ((Number) period.get(0).get("id")).longValue();
        List<PlacementInsurance> pls = pid == null ? List.of() : jdbc.query("""
                select pl.id, trim(st.first_name || ' ' || st.surname), st.registration_no, %s, o.name, pl.starts_on, pl.insured, pl.insurance_ref
                from ipt_placements pl join students st on st.id = pl.student_id join placement_organisations o on o.id = pl.organisation_id
                left join programmes p on p.id = st.programme_id
                where pl.period_id = ? and pl.status not in ('CANCELLED', 'DECLINED') order by pl.insured, st.surname""".formatted(PCODE),
                (rs, i) -> new PlacementInsurance(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), rs.getBoolean(7), rs.getString(8)), pid);
        int students = pid == null ? 0 : jdbc.queryForObject("select count(distinct student_id) from ipt_placements where period_id = ? and status not in ('CANCELLED', 'DECLINED')", Integer.class, pid);
        return new Attachment(pid, pid == null ? null : (String) period.get(0).get("name"), guaranteed, students, orgs, pls,
                (int) pls.stream().filter(PlacementInsurance::insured).count());
    }

    @Transactional
    public Attachment saveMou(Long organisationId, MouRequest r) {
        if (r.mouSignedOn() != null && r.mouExpiresOn() != null && !r.mouExpiresOn().isAfter(r.mouSignedOn())) {
            throw new BusinessRuleException("INVALID_DATES", "The MoU expires after it is signed");
        }
        if (r.places() != null && r.places() < 0) throw new BusinessRuleException("INVALID_PLACES", "Places cannot be negative");
        if (jdbc.update("update placement_organisations set mou_signed_on = ?, mou_expires_on = ?, capacity = ? where id = ?",
                r.mouSignedOn(), r.mouExpiresOn(), r.places(), organisationId) == 0) throw new NotFoundException("Placement organisation", organisationId);
        audit.record("PLACEMENT_MOU_SAVED", "PlacementOrganisation", organisationId, Map.of("signed", String.valueOf(r.mouSignedOn()),
                "expires", String.valueOf(r.mouExpiresOn()), "places", String.valueOf(r.places())));
        return attachment();
    }

    @Transactional
    public Attachment saveInsurance(Long placementId, InsuranceRequest r) {
        boolean insured = r.insured() != null && r.insured();
        if (jdbc.update("update ipt_placements set insured = ?, insurance_ref = ? where id = ?", insured, insured ? blank(r.insuranceRef()) : null,
                placementId) == 0) throw new NotFoundException("Placement", placementId);
        audit.record("PLACEMENT_INSURANCE_SAVED", "IptPlacement", placementId, Map.of("insured", insured));
        return attachment();
    }

    // ------------------------------------------------------------------ section 1.2.13: NACTVET's quality assurance fee

    public record QaFee(String academicYear, int trainees, BigDecimal perTrainee, BigDecimal total, List<Map<String, Object>> byProgramme) {
    }

    /** Trainees enrolled in the academic year (an approved registration in any of its semesters) × the fee per trainee. */
    @Transactional(readOnly = true)
    public QaFee qaFee(Long academicYearId) {
        Long y = academicYearId != null ? academicYearId
                : jdbc.queryForList("select id from academic_years order by is_current desc, code desc limit 1", Long.class).stream().findFirst().orElse(null);
        if (y == null) return new QaFee(null, 0, settings().qaFeePerTrainee(), null, List.of());
        String code = jdbc.queryForObject("select code from academic_years where id = ?", String.class, y);
        List<Map<String, Object>> by = jdbc.queryForList("""
                select %s as code, p.name as name, count(distinct sr.student_id) as trainees from semester_registrations sr
                join semesters s on s.id = sr.semester_id join curricula c on c.id = sr.curriculum_id join programmes p on p.id = c.programme_id
                where s.academic_year_id = ? and sr.status = 'APPROVED' group by p.id order by 1""".formatted(PCODE), y);
        int trainees = jdbc.queryForObject("""
                select count(distinct sr.student_id) from semester_registrations sr join semesters s on s.id = sr.semester_id
                where s.academic_year_id = ? and sr.status = 'APPROVED'""", Integer.class, y);
        BigDecimal fee = settings().qaFeePerTrainee();
        return new QaFee(code, trainees, fee, fee == null ? null : fee.multiply(BigDecimal.valueOf(trainees)), by);
    }

    // ------------------------------------------------------------------ at a glance

    public record Summary(String semester, int programmes, int programmesOverCapacity, int programmesWithoutFigures, int trainers, int trainersCompliant,
                          int licencesToRenew, int ratiosOver, int examiners, int examinersWithProblems, int organisationsWithoutMou,
                          int placementsUninsured, BigDecimal qaFee) {
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        List<CapacityRow> cap = capacity(null);
        List<Trainer> ts = trainers(null);
        Ratios rs = ratios(null);
        List<Examiner> ex = examiners();
        Attachment at = attachment();
        return new Summary(rs.semester(), cap.size(),
                (int) cap.stream().filter(c -> c.capacity() != null && c.windowCapacity() != null && c.windowCapacity() > c.capacity()).count(),
                (int) cap.stream().filter(c -> c.limits().stream().anyMatch(l -> l.value() == null)).count(),
                ts.size(), (int) ts.stream().filter(Trainer::compliant).count(),
                (int) ts.stream().filter(t -> !"OK".equals(t.licence().state())).count(),
                (int) (rs.programmes().stream().filter(p -> !p.ok()).count() + rs.departments().stream().filter(d -> !d.ok()).count()),
                (int) ex.stream().filter(Examiner::active).count(), (int) ex.stream().filter(e -> e.active() && !e.problems().isEmpty()).count(),
                (int) at.organisations().stream().filter(o -> o.active() && !"OK".equals(o.mou().state())).count(),
                at.placements().size() - at.insured(), qaFee(null).total());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
