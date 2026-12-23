package tz.co.msingi.cims.teaching.biometric;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Biometric attendance (b135; NACTVET Std 3 asks for attendance on biometric registers). Fingerprint or face devices either post
 * their punches to CIMS with the device's key, or the office imports the devices' exports (the attendance log of ZKTeco-type
 * devices, or a CSV of person and time). Each punch is matched to the student (by the number the student is enrolled under on the
 * devices, or the registration number) and to a class session of a module the student is registered for, held that day: from 20
 * minutes before the start to the end (session times are kept as UTC times of day, like the rest of CIMS's times). A match marks the student present (late after the session's late margin, 15 minutes by
 * default) unless the register already has them present or excused. Unmatched punches are kept and matched again on request,
 * e.g. after the lecturer records the session.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BiometricService {

    static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    static final int EARLY_MINUTES = 20, DEFAULT_LATE_MINUTES = 15, MAX_LINES = 50_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern REF = Pattern.compile("[A-Za-z0-9/._-]{1,40}");
    private static final List<DateTimeFormatter> TIMES = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"), DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
            DateTimeFormatter.ofPattern("d/M/yyyy HH:mm:ss"), DateTimeFormatter.ofPattern("d/M/yyyy HH:mm"),
            DateTimeFormatter.ofPattern("d-M-yyyy HH:mm:ss"), DateTimeFormatter.ofPattern("d-M-yyyy HH:mm"));

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    // ------------------------------------------------------------------ devices

    public record Device(Long id, String name, String serialNo, Long venueId, String venue, String keyHint, boolean active, OffsetDateTime lastSeenAt,
                         int punchesToday, String admsAddress, String admsPendingAddress, OffsetDateTime admsPendingAt, int admsRefused) {
    }

    public record DeviceRequest(String name, String serialNo, Long venueId, Boolean active) {
    }

    /** The key is shown once, when the device is added or given a new key. */
    public record DeviceKey(Device device, String key) {
    }

    @Transactional(readOnly = true)
    public List<Device> devices() {
        return jdbc.query("""
                select d.id, d.name, d.serial_no, d.venue_id, v.name as venue, d.key_hint, d.active, d.last_seen_at,
                       (select count(*) from biometric_punches p where p.device_id = d.id and p.punched_at >= current_date) as today,
                       d.adms_address, d.adms_pending_address, d.adms_pending_at, d.adms_refused
                from biometric_devices d left join teaching_venues v on v.id = d.venue_id order by d.active desc, d.name""", DEVICE);
    }

    private static final org.springframework.jdbc.core.RowMapper<Device> DEVICE = (rs, i) -> new Device(rs.getLong(1), rs.getString(2), rs.getString(3),
            (Long) rs.getObject(4), rs.getString(5), rs.getString(6), rs.getBoolean(7), rs.getObject(8, OffsetDateTime.class), rs.getInt(9),
            rs.getString(10), rs.getString(11), rs.getObject(12, OffsetDateTime.class), rs.getInt(13));

    /**
     * b467 (N-1): the device's new address is accepted (it moved, or the college's internet address changed), or forgotten, in which
     * case the next address the device connects from is taken as its own.
     */
    @Transactional
    public Device deviceAddress(Long id, boolean accept) {
        Device d = device(id);
        if (accept && d.admsPendingAddress() == null) {
            throw new BusinessRuleException("NO_NEW_ADDRESS", "The device has not connected from another address");
        }
        jdbc.update("""
                update biometric_devices set adms_address = ?, adms_address_at = case when ? then now() end, adms_pending_address = null,
                  adms_pending_at = null, adms_refused = 0, updated_at = now() where id = ?""",
                accept ? d.admsPendingAddress() : null, accept, id);
        audit.record(accept ? "BIOMETRIC_DEVICE_ADDRESS_ACCEPTED" : "BIOMETRIC_DEVICE_ADDRESS_FORGOTTEN", "BiometricDevice", id,
                accept ? Map.of("from", Objects.toString(d.admsAddress(), ""), "to", d.admsPendingAddress()) : Map.of("was", Objects.toString(d.admsAddress(), "")));
        return device(id);
    }

    @Transactional
    public DeviceKey addDevice(DeviceRequest r) {
        String name = required(r.name(), "Give the device a name, e.g. Workshop block entrance", 100);
        venue(r.venueId());
        String key = newKey();
        Long id = jdbc.queryForObject("""
                insert into biometric_devices (tenant_id, name, serial_no, venue_id, key_hash, key_hint, active, created_by_name)
                values (?, ?, ?, ?, ?, ?, true, ?) returning id""", Long.class, TenantContext.require().id(), name, blank(r.serialNo(), 60), r.venueId(),
                sha256(key), key.substring(key.length() - 4), CurrentUser.name());
        serial(id, blank(r.serialNo(), 60));
        audit.record("BIOMETRIC_DEVICE_ADDED", "BiometricDevice", id, Map.of("name", name));
        return new DeviceKey(device(id), key);
    }

    @Transactional
    public Device updateDevice(Long id, DeviceRequest r) {
        device(id);
        venue(r.venueId());
        jdbc.update("update biometric_devices set name = ?, serial_no = ?, venue_id = ?, active = ?, updated_at = now() where id = ?",
                required(r.name(), "Give the device a name", 100), blank(r.serialNo(), 60), r.venueId(), !Boolean.FALSE.equals(r.active()), id);
        serial(id, blank(r.serialNo(), 60));
        audit.record("BIOMETRIC_DEVICE_CHANGED", "BiometricDevice", id, Map.of("active", !Boolean.FALSE.equals(r.active())));
        return device(id);
    }

    @Transactional
    public DeviceKey newDeviceKey(Long id) {
        device(id);
        String key = newKey();
        jdbc.update("update biometric_devices set key_hash = ?, key_hint = ?, updated_at = now() where id = ?", sha256(key), key.substring(key.length() - 4), id);
        audit.record("BIOMETRIC_DEVICE_KEY", "BiometricDevice", id, Map.of());
        return new DeviceKey(device(id), key);
    }

    /** b136: the serial number an ADMS device names itself by, registered across institutions (one institution per device). */
    private void serial(Long deviceId, String serialNo) {
        Long tenant = TenantContext.require().id();
        if (serialNo != null) {
            List<Map<String, Object>> taken = jdbc.queryForList("select tenant_id, device_id from biometric_serials where upper(serial_no) = upper(?)", serialNo);
            if (!taken.isEmpty() && !(tenant.equals(((Number) taken.get(0).get("tenant_id")).longValue())
                    && deviceId.equals(((Number) taken.get(0).get("device_id")).longValue()))) {
                throw new BusinessRuleException("SERIAL_TAKEN", "A device with this serial number is already registered");
            }
        }
        jdbc.update("delete from biometric_serials where tenant_id = ? and device_id = ?", tenant, deviceId);
        if (serialNo != null) {
            jdbc.update("insert into biometric_serials (serial_no, tenant_id, device_id) values (?, ?, ?)", serialNo.toUpperCase(Locale.ROOT), tenant, deviceId);
        }
    }

    private Device device(Long id) {
        return devices().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow(() -> new NotFoundException("Biometric device", id));
    }

    private void venue(Long venueId) {
        if (venueId == null) return;
        Integer n = jdbc.queryForObject("select count(*) from teaching_venues where id = ?", Integer.class, venueId);
        if (n == null || n == 0) throw new NotFoundException("Venue", venueId);
    }

    // ------------------------------------------------------------------ who is who on the devices

    public record PeopleResult(int linked, int changed, List<String> notFound) {
    }

    /** Lines of "number on the device, registration number"; a student enrolled under their registration number needs no line. */
    @Transactional
    public PeopleResult linkPeople(String text) {
        int linked = 0, changed = 0;
        List<String> notFound = new ArrayList<>();
        for (String[] f : rows(text)) {
            if (f.length < 2) continue;
            String ref = f[0].trim(), reg = f[1].trim();
            if (!REF.matcher(ref).matches() || reg.isEmpty() || isHeader(ref)) continue;
            // b136: the second column is a student's registration number or a member of staff's staff number
            List<Long> s = jdbc.queryForList("select id from students where lower(registration_no) = lower(?)", Long.class, reg);
            List<Long> st = s.isEmpty() ? jdbc.queryForList("select id from staff_members where lower(staff_no) = lower(?)", Long.class, reg) : List.of();
            if (s.isEmpty() && st.isEmpty()) {
                if (notFound.size() < 50) notFound.add(reg);
                continue;
            }
            Long student = s.isEmpty() ? null : s.get(0), staff = st.isEmpty() ? null : st.get(0);
            int n = jdbc.update("""
                    insert into biometric_people (tenant_id, person_ref, student_id, staff_member_id) values (?, ?, ?, ?)
                    on conflict (tenant_id, person_ref) do update set student_id = excluded.student_id, staff_member_id = excluded.staff_member_id
                    where biometric_people.student_id is distinct from excluded.student_id
                       or biometric_people.staff_member_id is distinct from excluded.staff_member_id""",
                    TenantContext.require().id(), ref, student, staff);
            if (n > 0) linked++;
            else changed++;
        }
        audit.record("BIOMETRIC_PEOPLE_LINKED", "BiometricPeople", null, Map.of("linked", linked, "notFound", notFound.size()));
        return new PeopleResult(linked, changed, notFound);
    }

    // ------------------------------------------------------------------ punches

    public record Punch(String personRef, String at) {
    }

    public record PushRequest(List<Punch> punches) {
    }

    public record IntakeResult(int received, int duplicates, int present, int late, int kept, int noPerson, int noSession, List<String> errors, int staff) {
    }

    /** Punches a device posts with its key (the college's own address resolves the institution). */
    @Transactional
    public IntakeResult push(String key, PushRequest req) {
        if (key == null || key.isBlank()) throw new BusinessRuleException("DEVICE_KEY_MISSING", "Send the device key in the X-Device-Key header");
        List<Map<String, Object>> d = jdbc.queryForList("select id, active from biometric_devices where key_hash = ?", sha256(key.trim()));
        if (d.isEmpty() || !Boolean.TRUE.equals(d.get(0).get("active"))) {
            throw new org.springframework.security.access.AccessDeniedException("Unknown or inactive device");
        }
        Long deviceId = ((Number) d.get(0).get("id")).longValue();
        jdbc.update("update biometric_devices set last_seen_at = now() where id = ?", deviceId);
        List<String[]> lines = new ArrayList<>();
        for (Punch p : req == null || req.punches() == null ? List.<Punch>of() : req.punches()) lines.add(new String[]{p.personRef(), p.at()});
        if (lines.size() > 5000) throw new BusinessRuleException("TOO_MANY_PUNCHES", "Send at most 5,000 punches at a time");
        return intake(lines, deviceId, "DEVICE", "device");
    }

    /** A device's export: its attendance log (person, date and time, ...) or a CSV of person and time, or of person, date and time. */
    @Transactional
    public IntakeResult importLog(Long deviceId, String text) {
        if (deviceId != null) device(deviceId);
        List<String[]> lines = new ArrayList<>();
        for (String[] f : rows(text)) {
            if (f.length < 2 || isHeader(f[0])) continue;
            String at = f[1].trim();
            // date and time in two columns
            if (f.length >= 3 && at.matches("\\d{1,4}[-/]\\d{1,2}[-/]\\d{1,4}") && f[2].trim().matches("\\d{1,2}:\\d{2}(:\\d{2})?")) at = at + " " + f[2].trim();
            lines.add(new String[]{f[0], at});
        }
        if (lines.isEmpty()) throw new BusinessRuleException("NOTHING_TO_IMPORT", "No punches found: each line is the person's number, then the date and time");
        IntakeResult r = intake(lines, deviceId, "IMPORT", CurrentUser.name());
        audit.record("BIOMETRIC_IMPORTED", "BiometricPunches", deviceId, Map.of("received", r.received(), "present", r.present() + r.late(),
                "unmatched", r.noPerson() + r.noSession()));
        return r;
    }

    private IntakeResult intake(List<String[]> lines, Long deviceId, String source, String by) {
        if (lines.size() > MAX_LINES) throw new BusinessRuleException("TOO_MANY_PUNCHES", "At most " + MAX_LINES + " punches at a time");
        int received = 0, duplicates = 0;
        Map<String, Integer> outcomes = new HashMap<>();
        List<String> errors = new ArrayList<>();
        int lineNo = 0;
        for (String[] l : lines) {
            lineNo++;
            String ref = l[0] == null ? "" : l[0].trim();
            OffsetDateTime at = time(l[1]);
            if (!REF.matcher(ref).matches() || at == null) {
                if (errors.size() < 20) errors.add("Line " + lineNo + ": " + (at == null ? "the date and time are not readable" : "the person's number is not valid"));
                continue;
            }
            Long id = jdbc.query("""
                    insert into biometric_punches (tenant_id, device_id, person_ref, punched_at, source, outcome, received_by_name)
                    values (?, ?, ?, ?, ?, 'NO_PERSON', ?) on conflict (tenant_id, person_ref, punched_at) do nothing returning id""",
                    (rs, i) -> rs.getLong(1), TenantContext.require().id(), deviceId, ref, at, source, by).stream().findFirst().orElse(null);
            if (id == null) {
                duplicates++;
                continue;
            }
            received++;
            outcomes.merge(match(id, ref, at), 1, Integer::sum);
        }
        return new IntakeResult(received, duplicates, outcomes.getOrDefault("PRESENT", 0), outcomes.getOrDefault("LATE", 0), outcomes.getOrDefault("KEPT", 0),
                outcomes.getOrDefault("NO_PERSON", 0), outcomes.getOrDefault("NO_SESSION", 0), errors,
                outcomes.getOrDefault("STAFF", 0));
    }

    /** Matches one punch to the student and a session that day, and marks the register. */
    String match(Long punchId, String ref, OffsetDateTime at) {
        List<Map<String, Object>> linked = jdbc.queryForList("select student_id, staff_member_id from biometric_people where person_ref = ?", ref);
        Long student = null, staff = null;
        if (!linked.isEmpty()) {
            student = linked.get(0).get("student_id") == null ? null : ((Number) linked.get(0).get("student_id")).longValue();
            staff = linked.get(0).get("staff_member_id") == null ? null : ((Number) linked.get(0).get("staff_member_id")).longValue();
        } else {
            student = jdbc.query("select id from students where lower(registration_no) = lower(?)", (rs, i) -> rs.getLong(1), ref).stream().findFirst().orElse(null);
            if (student == null) {
                staff = jdbc.query("select id from staff_members where lower(staff_no) = lower(?)", (rs, i) -> rs.getLong(1), ref).stream().findFirst().orElse(null);
            }
        }
        if (staff != null) {
            staffDay(staff, at);
            jdbc.update("update biometric_punches set staff_member_id = ?, outcome = 'STAFF' where id = ?", staff, punchId);
            return "STAFF";
        }
        if (student == null) return outcome(punchId, null, null, "NO_PERSON");
        LocalDateTime local = at.atZoneSameInstant(ZONE).toLocalDateTime();
        // session times are stored as UTC times of day (hibernate.jdbc.time_zone: UTC); the date as the college's date
        LocalTime utc = at.withOffsetSameInstant(ZoneOffset.UTC).toLocalTime();
        List<Map<String, Object>> s = jdbc.queryForList("""
                select cs.id as session_id, mr.id as reg_id, cs.start_time, coalesce(cs.checkin_late_after, ?) as late
                from class_sessions cs
                join module_offerings o on o.id = cs.offering_id
                join semester_registrations sr on sr.semester_id = o.semester_id and sr.student_id = ? and sr.status = 'APPROVED'
                join module_registrations mr on mr.semester_registration_id = sr.id and mr.module_id = o.module_id
                where cs.session_date = ? and o.status = 'DRAFT'
                  and ?::time between cs.start_time - make_interval(mins => ?) and cs.start_time + make_interval(mins => cs.duration_minutes)
                order by abs(extract(epoch from (?::time - cs.start_time))) limit 1""",
                DEFAULT_LATE_MINUTES, student, local.toLocalDate(), utc, EARLY_MINUTES, utc);
        if (s.isEmpty()) return outcome(punchId, student, null, "NO_SESSION");
        Map<String, Object> m = s.get(0);
        Long session = ((Number) m.get("session_id")).longValue();
        LocalTime start = ((java.sql.Time) m.get("start_time")).toLocalTime();
        boolean late = utc.isAfter(start.plusMinutes(((Number) m.get("late")).intValue()));
        String status = late ? "LATE" : "PRESENT";
        int n = jdbc.update("""
                insert into attendance_records (tenant_id, session_id, module_registration_id, student_id, status, source, checked_in_at)
                values (?, ?, ?, ?, ?, 'BIOMETRIC', ?)
                on conflict (session_id, module_registration_id) do update set status = excluded.status, source = 'BIOMETRIC',
                  checked_in_at = excluded.checked_in_at
                where attendance_records.status = 'ABSENT' or (attendance_records.status = 'LATE' and excluded.status = 'PRESENT')""",
                TenantContext.require().id(), session, ((Number) m.get("reg_id")).longValue(), student, status, at);
        return outcome(punchId, student, session, n > 0 ? status : "KEPT");
    }

    /** b136: a member of staff's day: the first punch is the arrival (late after the start of the day and its margin), the last the departure. */
    private void staffDay(Long staff, OffsetDateTime at) {
        LocalDateTime local = at.atZoneSameInstant(ZONE).toLocalDateTime();
        Map<String, Object> st = jdbc.queryForList("select day_starts, late_after_minutes from staff_attendance_settings").stream().findFirst()
                .orElse(Map.of("day_starts", java.sql.Time.valueOf(LocalTime.of(7, 30)), "late_after_minutes", 15));
        LocalTime starts = ((java.sql.Time) st.get("day_starts")).toLocalTime();
        boolean late = local.toLocalTime().isAfter(starts.plusMinutes(((Number) st.get("late_after_minutes")).intValue()));
        jdbc.update("""
                insert into staff_attendance_days (tenant_id, staff_member_id, day, first_in, last_out, punches, late) values (?, ?, ?, ?, null, 1, ?)
                on conflict (tenant_id, staff_member_id, day) do update set
                  first_in = least(staff_attendance_days.first_in, excluded.first_in),
                  last_out = greatest(coalesce(staff_attendance_days.last_out, staff_attendance_days.first_in), excluded.first_in),
                  punches = staff_attendance_days.punches + 1,
                  late = case when excluded.first_in < staff_attendance_days.first_in then excluded.late else staff_attendance_days.late end""",
                TenantContext.require().id(), staff, local.toLocalDate(), at, late);
    }

    private String outcome(Long punchId, Long student, Long session, String outcome) {
        jdbc.update("update biometric_punches set student_id = ?, session_id = ?, outcome = ? where id = ?", student, session, outcome, punchId);
        return outcome;
    }

    /** Punches of the last two weeks that found no student or no session, tried again (e.g. once the lecturer records the session). */
    @Transactional
    public IntakeResult rematch() {
        Map<String, Integer> outcomes = new HashMap<>();
        List<Map<String, Object>> open = jdbc.queryForList("""
                select id, person_ref, punched_at from biometric_punches where outcome in ('NO_PERSON', 'NO_SESSION')
                  and punched_at > now() - interval '14 days' order by punched_at limit 20000""");
        for (Map<String, Object> p : open) {
            OffsetDateTime at = ((java.sql.Timestamp) p.get("punched_at")).toInstant().atOffset(ZoneOffset.UTC);
            outcomes.merge(match(((Number) p.get("id")).longValue(), (String) p.get("person_ref"), at), 1, Integer::sum);
        }
        audit.record("BIOMETRIC_REMATCHED", "BiometricPunches", null, Map.of("tried", open.size()));
        return new IntakeResult(open.size(), 0, outcomes.getOrDefault("PRESENT", 0), outcomes.getOrDefault("LATE", 0), outcomes.getOrDefault("KEPT", 0),
                outcomes.getOrDefault("NO_PERSON", 0), outcomes.getOrDefault("NO_SESSION", 0), List.of(),
                outcomes.getOrDefault("STAFF", 0));
    }

    public record PunchView(Long id, String device, String personRef, OffsetDateTime punchedAt, String source, String student, String registrationNo,
                            String module, String outcome) {
    }

    public record Summary(int today, int week, int matchedWeek, int noPerson, int noSession, int linkedPeople, List<PunchView> recent) {
    }

    @Transactional(readOnly = true)
    public Summary summary(String outcome) {
        String filter = outcome == null || outcome.isBlank() ? "" : " where p.outcome = ?";
        Object[] args = filter.isEmpty() ? new Object[0] : new Object[]{outcome.toUpperCase(Locale.ROOT)};
        List<PunchView> recent = jdbc.query("""
                select p.id, d.name, p.person_ref, p.punched_at, p.source,
                       coalesce(trim(concat_ws(' ', s.first_name, s.middle_name, s.surname)), sm.full_name), coalesce(s.registration_no, sm.staff_no),
                       (select m.code || ' ' || m.title from class_sessions cs join module_offerings o on o.id = cs.offering_id join modules m on m.id = o.module_id
                        where cs.id = p.session_id) as module, p.outcome
                from biometric_punches p left join biometric_devices d on d.id = p.device_id left join students s on s.id = p.student_id
                left join staff_members sm on sm.id = p.staff_member_id""" + filter
                        + " order by p.punched_at desc limit 200",
                (rs, i) -> new PunchView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9)), args);
        return new Summary(count("select count(*) from biometric_punches where punched_at >= current_date"),
                count("select count(*) from biometric_punches where punched_at > now() - interval '7 days'"),
                count("select count(*) from biometric_punches where punched_at > now() - interval '7 days' and outcome in ('PRESENT', 'LATE', 'KEPT', 'STAFF')"),
                count("select count(*) from biometric_punches where outcome = 'NO_PERSON' and punched_at > now() - interval '14 days'"),
                count("select count(*) from biometric_punches where outcome = 'NO_SESSION' and punched_at > now() - interval '14 days'"),
                count("select count(*) from biometric_people"), recent);
    }

    // ------------------------------------------------------------------ ADMS ("iclock"): devices that push over their own protocol

    /** The options a device asks for when it starts: send attendance logs as they happen, in the college's time zone (UTC+3). */
    static String admsOptions(String serial) {
        return String.join("\r\n", "GET OPTION FROM: " + serial, "ATTLOGStamp=None", "OPERLOGStamp=9999", "ATTPHOTOStamp=None", "ErrorDelay=60", "Delay=30",
                "TransTimes=00:00;14:05", "TransInterval=1", "TransFlag=TransData AttLog", "TimeZone=3", "Realtime=1", "Encrypt=None") + "\r\n";
    }

    /** A device's ADMS request, inside its institution. Attendance logs (table ATTLOG) are taken in; other tables are acknowledged. */
    @Transactional
    public String adms(String serial, String table, String body, String address) {
        List<Map<String, Object>> d = jdbc.queryForList("select id, active, adms_address from biometric_devices where upper(serial_no) = upper(?)", serial);
        if (d.isEmpty() || !Boolean.TRUE.equals(d.get(0).get("active"))) return null;
        Long deviceId = ((Number) d.get(0).get("id")).longValue();
        // b467 (N-1): the serial number is printed on the device, so it is not enough: the device's address is taken the first time it
        // connects, and anything from another address is held (answered as an unknown device) until the college accepts the new one
        String known = (String) d.get(0).get("adms_address");
        String from = address == null ? "" : address.trim();
        if (known == null && !from.isEmpty()) {
            jdbc.update("update biometric_devices set adms_address = ?, adms_address_at = now() where id = ? and adms_address is null", from, deviceId);
            audit.record("BIOMETRIC_DEVICE_ADDRESS_SET", "BiometricDevice", deviceId, Map.of("address", from));
        } else if (known != null && !known.equals(from)) {
            jdbc.update("""
                    update biometric_devices set adms_pending_address = ?, adms_pending_at = coalesce(case when adms_pending_address = ? then adms_pending_at end, now()),
                      adms_refused = adms_refused + 1 where id = ?""", from, from, deviceId);
            log.warn("ADMS request for device {} from {} refused: the device's address is {}", deviceId, from, known);
            return null;
        }
        jdbc.update("update biometric_devices set last_seen_at = now() where id = ?", deviceId);
        if (table == null) return admsOptions(serial);
        if (!"ATTLOG".equalsIgnoreCase(table)) return "OK";
        List<String[]> lines = new ArrayList<>();
        for (String line : (body == null ? "" : body).split("\\r?\\n")) {
            String[] f = line.strip().split("\t");
            if (f.length >= 2 && !f[0].isBlank()) lines.add(new String[]{f[0].trim(), f[1].trim()});
        }
        if (lines.isEmpty()) return "OK: 0";
        intake(lines, deviceId, "DEVICE", "device " + serial);
        return "OK: " + lines.size();
    }

    // ------------------------------------------------------------------ helpers

    static OffsetDateTime time(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        try {
            return OffsetDateTime.parse(t);
        } catch (DateTimeParseException ignored) {
            // no offset: the college's time
        }
        String plain = t.replace('T', ' ');
        for (DateTimeFormatter f : TIMES) {
            try {
                LocalDateTime l = LocalDateTime.parse(plain, f);
                if (l.getYear() < 2000 || l.getYear() > 2100) return null;
                return l.atZone(ZONE).toOffsetDateTime();
            } catch (DateTimeParseException ignored) {
                // next format
            }
        }
        return null;
    }

    /** Lines split on tabs, commas or semicolons (the attendance log of ZKTeco-type devices is tab-separated). */
    static List<String[]> rows(String text) {
        if (text == null || text.isBlank()) throw new BusinessRuleException("NOTHING_TO_IMPORT", "The file is empty");
        List<String[]> out = new ArrayList<>();
        for (String line : text.split("\\r?\\n")) {
            String l = line.strip().replace("\"", "");
            if (l.isEmpty()) continue;
            out.add(l.split("\\t|;|,"));
        }
        return out;
    }

    private static boolean isHeader(String s) {
        String l = s.trim().toLowerCase(Locale.ROOT);
        return l.contains("id") && !l.matches(".*\\d.*") || l.startsWith("person") || l.startsWith("user") || l.startsWith("no.");
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    private static String required(String s, String message, int max) {
        if (s == null || s.isBlank()) throw new BusinessRuleException("FIELD_MISSING", message);
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String blank(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    static String newKey() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return "bio_" + HexFormat.of().formatHex(b);
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
