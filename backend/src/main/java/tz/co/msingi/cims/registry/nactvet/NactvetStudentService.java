package tz.co.msingi.cims.registry.nactvet;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter;
import tz.co.msingi.cims.academic.domain.AcademicRepositories.ProgrammeRepository;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetStudentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.registry.Student;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Keeping NACTVET up to date about the institution's students (FR-REG-07), with NACTVET's services as NOAS uses them: a change of
 * status (changestatus), a student starting the next NTA level (nextlevel) and students' particulars (updatebiodata). Changes are
 * queued as they happen in CIMS and sent by the Registrar, who sees NACTVET's answer to each; nothing is sent inside an approval.
 */
@Service
@RequiredArgsConstructor
public class NactvetStudentService {

    private final JdbcTemplate jdbc;
    private final NactvetStudentClient client;
    private final ProgrammeRepository programmes;
    private final NactvetCurriculumImporter curricula;
    private final AuditService audit;
    private final PlatformTransactionManager txm;

    public NactvetStudentClient client() {
        return client;
    }

    public record Update(Long id, Long studentId, String registrationNo, String nactvetRegNo, String name, String kind, Integer nactvetStatus,
                         String detail, String state, String answer, String createdByName, OffsetDateTime createdAt, String sentByName,
                         OffsetDateTime sentAt) {
    }

    public record Overview(String userAccount, int pending, int failed, int sent, List<Update> updates) {
    }

    public record Sent(int sent, int failed, List<String> problems) {
    }

    // ------------------------------------------------------------------ the college's user account at NACTVET

    /** The college's user account at NACTVET (upload_user / user_account), or null. */
    public String userAccount() {
        return jdbc.queryForList("select nactvet_user_account from integration_settings where nactvet_user_account is not null", String.class)
                .stream().findFirst().orElse(null);
    }

    /** {@link #userAccount()} in a transaction of its own (the settings are read under the college's row-level security). */
    public String readUserAccount() {
        return tx().execute(x -> userAccount());
    }

    /**
     * b250-b251: how the college's particulars go to NACTVET once one layout was taken: the layout, and how the heading's intake is written
     * (RAW: as NACTVET's own lists write it, e.g. SEPT; UPPER: SEPTEMBER; TITLE: September, the first way CIMS wrote it).
     */
    public record BiodataStyle(NactvetStudentClient.BiodataFormat layout, String intake) {
        public static final List<String> INTAKES = List.of("RAW", "UPPER", "TITLE");

        public String intakeFor(String raw) {
            boolean march = raw != null && raw.toUpperCase(java.util.Locale.ROOT).startsWith("MAR");
            return switch (intake) {
                case "RAW" -> raw;
                case "UPPER" -> march ? "MARCH" : "SEPTEMBER";
                default -> march ? "March" : "September";
            };
        }

        public String code() {
            return layout.name() + ":" + intake;
        }

        static BiodataStyle parse(String v) {
            if (v == null || v.isBlank()) return null;
            String[] p = v.split(":");
            return new BiodataStyle(NactvetStudentClient.BiodataFormat.valueOf(p[0]), p.length > 1 ? p[1] : "TITLE");
        }
    }

    /** The style NACTVET took for the college, or null (the first layout, values as recorded, intake as September/March). */
    public BiodataStyle readBiodataStyle() {
        return tx().execute(x -> jdbc.queryForList("select nactvet_biodata_format from integration_settings where nactvet_biodata_format is not null",
                String.class).stream().findFirst().map(BiodataStyle::parse).orElse(null));
    }

    public void saveBiodataStyle(BiodataStyle f) {
        String v = f == null ? null : f.code();
        tx().executeWithoutResult(x -> {
            int n = jdbc.update("update integration_settings set nactvet_biodata_format = ?", v);
            if (n == 0) jdbc.update("insert into integration_settings (tenant_id, nactvet_biodata_format) values (cims_current_tenant(), ?)", v);
            audit.record("NACTVET_BIODATA_FORMAT_SET", "IntegrationSettings", null, Map.of("format", String.valueOf(v)));
        });
    }

    public String setUserAccount(String account) {
        String a = account == null || account.isBlank() ? null : account.trim();
        if (a != null && (a.length() > 60 || !a.matches("[A-Za-z0-9@._/-]+"))) {
            throw new BusinessRuleException("NACTVET_USER_ACCOUNT_INVALID", "The NACTVET user account has letters, digits and @ . _ / - only");
        }
        tx().executeWithoutResult(x -> {
            int n = jdbc.update("update integration_settings set nactvet_user_account = ?", a);
            if (n == 0) jdbc.update("insert into integration_settings (tenant_id, nactvet_user_account) values (cims_current_tenant(), ?)", a);
            audit.record("NACTVET_USER_ACCOUNT_SET", "IntegrationSettings", null, Map.of("account", String.valueOf(a)));
        });
        return a;
    }

    // ------------------------------------------------------------------ what NACTVET must hear about

    /** NACTVET's code for a student status, or null when NACTVET has nothing for it. */
    public static Integer nactvetStatus(Student.Status s) {
        return switch (s) {
            case ACTIVE -> NactvetStudentClient.CONFIRMED;
            case GRADUATED -> NactvetStudentClient.GRADUATED;
            case DISCONTINUED, WITHDRAWN -> NactvetStudentClient.DISCONTINUED;
            case POSTPONED -> NactvetStudentClient.POSTPONED;
            case DECEASED -> NactvetStudentClient.DECEASED;
            case SUSPENDED -> NactvetStudentClient.SUSPENDED;
            default -> null;
        };
    }

    /**
     * A student's status changed in CIMS (called inside the change): NACTVET is told when the student is known to NACTVET. An earlier
     * status change not yet sent is replaced.
     */
    public void statusChanged(Long studentId, Student.Status to) {
        Integer code = nactvetStatus(to);
        if (code == null) return;
        Boolean known = jdbc.queryForObject("select nactvet_reg_no is not null or nactvet_reg_status = 'REGISTERED' from students where id = ?", Boolean.class, studentId);
        if (!Boolean.TRUE.equals(known)) return;
        jdbc.update("update nactvet_student_updates set state = 'CANCELLED' where student_id = ? and kind = 'STATUS' and state in ('PENDING', 'FAILED')", studentId);
        jdbc.update("""
                insert into nactvet_student_updates (tenant_id, student_id, kind, nactvet_status, detail, created_by_name)
                values (cims_current_tenant(), ?, 'STATUS', ?, ?, ?)""", studentId, code, NactvetStudentClient.statusName(code), CurrentUser.name());
    }

    /**
     * The students starting a new NTA level in the academic year (their year of study is the first of a new level of their programme)
     * who are registered with NACTVET, queued to be moved up at NACTVET once.
     */
    public int prepareNextLevel(Long academicYearId) {
        return tx().execute(x -> {
            String year = jdbc.queryForObject("select code from academic_years where id = ?", String.class, academicYearId);
            Map<Long, Programme> byId = new HashMap<>();
            programmes.findAll().forEach(p -> byId.put(p.getId(), p));
            List<Object[]> moving = new ArrayList<>();
            jdbc.query("""
                    select s.id, s.programme_id, s.year_of_study from students s
                    where s.status = 'ACTIVE' and s.year_of_study > 1 and s.nactvet_reg_no is not null
                      and exists (select 1 from semester_registrations r join semesters m on m.id = r.semester_id
                                  where r.student_id = s.id and r.status = 'APPROVED' and m.academic_year_id = ?)""", rs -> {
                Programme p = byId.get(rs.getLong(2));
                if (p == null) return;
                List<String> levels = NactvetCurriculumImporter.levels(p);
                int yos = rs.getInt(3);
                if (yos - 1 >= levels.size()) return;
                String now = levels.get(yos - 1), before = levels.get(yos - 2);
                if (!now.equals(before)) moving.add(new Object[]{rs.getLong(1), now + " in " + year});
            }, academicYearId);
            int added = 0;
            for (Object[] m : moving) {
                added += jdbc.update("""
                        insert into nactvet_student_updates (tenant_id, student_id, kind, detail, created_by_name)
                        select cims_current_tenant(), ?, 'NEXT_LEVEL', ?, ? where not exists (
                          select 1 from nactvet_student_updates u where u.student_id = ? and u.kind = 'NEXT_LEVEL' and u.detail = ? and u.state <> 'CANCELLED')""",
                        m[0], m[1], CurrentUser.name(), m[0], m[1]);
            }
            return added;
        });
    }

    /** The particulars of the students who entered in the academic year and have a NACTVET verification number, queued for NACTVET. */
    public int prepareBiodata(Long academicYearId) {
        return tx().execute(x -> jdbc.update("""
                insert into nactvet_student_updates (tenant_id, student_id, kind, detail, created_by_name)
                select cims_current_tenant(), s.id, 'BIODATA', 'Particulars', ? from students s
                where s.entry_academic_year_id = ? and s.status = 'ACTIVE' and s.nactvet_verification_no is not null
                  and not exists (select 1 from nactvet_student_updates u where u.student_id = s.id and u.kind = 'BIODATA' and u.state = 'PENDING')""",
                CurrentUser.name(), academicYearId));
    }

    public Overview overview(String state) {
        return tx().execute(x -> {
            Map<String, Integer> counts = new HashMap<>();
            jdbc.query("select state, count(*) from nactvet_student_updates group by state", rs -> {
                counts.put(rs.getString(1), rs.getInt(2));
            });
            List<Update> list = jdbc.query("""
                    select u.id, s.id, s.registration_no, s.nactvet_reg_no, concat_ws(' ', s.first_name, s.middle_name, s.surname), u.kind, u.nactvet_status,
                           u.detail, u.state, u.answer, u.created_by_name, u.created_at, u.sent_by_name, u.sent_at
                    from nactvet_student_updates u join students s on s.id = u.student_id
                    where (cast(? as varchar) is null and u.state <> 'CANCELLED') or u.state = cast(? as varchar)
                    order by case u.state when 'FAILED' then 0 when 'PENDING' then 1 else 2 end, u.created_at desc limit 300""", (rs, i) -> new Update(
                    rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), (Integer) rs.getObject(7, Integer.class),
                    rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getObject(12, OffsetDateTime.class), rs.getString(13),
                    rs.getObject(14, OffsetDateTime.class)), state, state);
            return new Overview(userAccount(), counts.getOrDefault("PENDING", 0), counts.getOrDefault("FAILED", 0), counts.getOrDefault("SENT", 0), list);
        });
    }

    public void cancel(Long id) {
        tx().executeWithoutResult(x -> {
            if (jdbc.update("update nactvet_student_updates set state = 'CANCELLED' where id = ? and state in ('PENDING', 'FAILED')", id) == 0) {
                throw new NotFoundException("Update waiting for NACTVET", id);
            }
        });
    }

    /**
     * Sends the waiting and failed updates to NACTVET (up to 200 at a time), outside any transaction: status changes and next levels
     * one by one, particulars per programme. Each keeps NACTVET's answer.
     */
    public Sent send() {
        String account = tx().execute(x -> userAccount());
        if (account == null) {
            throw new BusinessRuleException("NACTVET_USER_ACCOUNT_REQUIRED", "Give the college's user account at NACTVET first");
        }
        // b264: the college's NACTVET institution id, sent with status changes and next levels (the server's key is shared)
        String institutionId = tx().execute(x -> jdbc.queryForList(
                "select nactvet_id from nactvet_institutions where tenant_id = cims_current_tenant() and nactvet_id is not null", String.class)
                .stream().findFirst().orElse(null));
        String by = CurrentUser.name();
        record Row(long id, long studentId, String kind, Integer status, String nactvetRegNo, String registrationNo) {
        }
        List<Row> rows = tx().execute(x -> jdbc.query("""
                select u.id, u.student_id, u.kind, u.nactvet_status, s.nactvet_reg_no, s.registration_no from nactvet_student_updates u
                join students s on s.id = u.student_id where u.state in ('PENDING', 'FAILED') order by u.created_at limit 200""",
                (rs, i) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), (Integer) rs.getObject(4, Integer.class), rs.getString(5), rs.getString(6))));
        if (rows.isEmpty()) throw new BusinessRuleException("NOTHING_TO_SEND", "No updates are waiting for NACTVET");
        int sent = 0, failed = 0;
        List<String> problems = new ArrayList<>();
        List<Row> biodata = new ArrayList<>();
        for (Row r : rows) {
            if (r.kind().equals("BIODATA")) {
                biodata.add(r);
                continue;
            }
            NactvetStudentClient.Answer a;
            if (r.nactvetRegNo() == null) {
                a = new NactvetStudentClient.Answer(0, "No NACTVET registration number in CIMS");
            } else {
                try {
                    a = r.kind().equals("STATUS") ? client.changeStatus(r.nactvetRegNo(), r.status(), account, institutionId)
                            : client.nextLevel(r.nactvetRegNo(), account, institutionId);
                } catch (NactvetUnavailableException e) {
                    a = new NactvetStudentClient.Answer(0, e.getMessage());
                }
            }
            if (a.ok()) sent++;
            else {
                failed++;
                problems.add(r.registrationNo() + ": " + a.message());
            }
            record(r.id(), a, by);
        }
        if (!biodata.isEmpty()) {
            Map<String, List<Row>> byBatch = new LinkedHashMap<>();
            Map<Long, NactvetStudentClient.Particulars> particulars = new HashMap<>();
            tx().executeWithoutResult(x -> {
                Map<Long, String> programmeIds = new HashMap<>();
                programmes.findAll().forEach(p -> curricula.nactvetIdOf(p).ifPresent(id -> programmeIds.put(p.getId(), id)));
                for (Row r : biodata) {
                    Map<String, Object> s = jdbc.queryForMap("""
                            select s.nactvet_verification_no, s.date_of_birth, s.disability, s.sex, s.email, s.phone, s.nationality, s.next_of_kin_name,
                                   s.postal_address, s.next_of_kin_phone, s.next_of_kin_relation, s.region, s.district, s.programme_id, i.start_month, i.name, ay.start_date
                            from students s left join intakes i on i.id = s.intake_id join academic_years ay on ay.id = s.entry_academic_year_id
                            where s.id = ?""", r.studentId());
                    String pid = programmeIds.get(((Number) s.get("programme_id")).longValue());
                    if (pid == null) continue;
                    int month = s.get("start_month") == null ? 9 : ((Number) s.get("start_month")).intValue();
                    LocalDate start = ((java.sql.Date) s.get("start_date")).toLocalDate();
                    String intake = String.valueOf(s.get("name")).toUpperCase(Locale.ROOT).contains("MAR") || month < 7 ? "MARCH" : "SEPT";   // b255: NACTVET's spelling
                    int year = month > 0 && month < start.getMonthValue() ? start.getYear() + 1 : start.getYear();
                    byBatch.computeIfAbsent(pid + "|" + year + "|" + intake, k -> new ArrayList<>()).add(r);
                    particulars.put(r.id(), new NactvetStudentClient.Particulars(str(s.get("nactvet_verification_no")), str(s.get("date_of_birth")),
                            s.get("disability") == null ? "None" : str(s.get("disability")), "M".equals(s.get("sex")) ? "Male" : "Female", str(s.get("email")),
                            phone(str(s.get("phone"))), str(s.get("nationality")), str(s.get("next_of_kin_name")), str(s.get("postal_address")), null,
                            phone(str(s.get("next_of_kin_phone"))), str(s.get("next_of_kin_relation")), str(s.get("region")),
                            str(s.get("postal_address")), str(s.get("region")), str(s.get("district"))));
                }
            });
            for (Row r : biodata) {
                if (!particulars.containsKey(r.id())) {
                    failed++;
                    problems.add(r.registrationNo() + ": the programme has no NACTVET programme ID");
                    record(r.id(), new NactvetStudentClient.Answer(0, "The programme has no NACTVET programme ID"), by);
                }
            }
            for (Map.Entry<String, List<Row>> e : byBatch.entrySet()) {
                String[] k = e.getKey().split("\\|");
                NactvetStudentClient.Answer a;
                try {
                    a = client.updateBiodata(List.of(new NactvetStudentClient.BiodataBatch(k[0], k[1], k[2],
                            e.getValue().stream().map(r -> particulars.get(r.id())).toList(), readUserAccount())));
                } catch (NactvetUnavailableException ex) {
                    a = new NactvetStudentClient.Answer(0, ex.getMessage());
                }
                for (Row r : e.getValue()) {
                    if (a.ok()) sent++;
                    else failed++;
                    record(r.id(), a, by);
                }
                if (!a.ok()) problems.add("Particulars of " + e.getValue().size() + " students: " + a.message());
            }
        }
        int s0 = sent, f0 = failed;
        tx().executeWithoutResult(x -> audit.record("NACTVET_UPDATES_SENT", "NactvetStudentUpdate", null, Map.of("sent", s0, "failed", f0)));
        return new Sent(sent, failed, problems);
    }

    private void record(long id, NactvetStudentClient.Answer a, String by) {
        String answer = (a.code() == 0 ? "" : a.code() + " · ") + a.message();
        tx().executeWithoutResult(x -> jdbc.update("""
                update nactvet_student_updates set state = ?, answer = ?, sent_by_name = ?, sent_at = now() where id = ?""",
                a.ok() ? "SENT" : "FAILED", answer.length() > 1000 ? answer.substring(0, 1000) : answer, by, id));
    }

    /** 255712345678 → 0712345678, as NACTVET writes phone numbers. */
    private static String phone(String p) {
        return p != null && p.startsWith("255") && p.length() == 12 ? "0" + p.substring(3) : p;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(txm);
    }
}
