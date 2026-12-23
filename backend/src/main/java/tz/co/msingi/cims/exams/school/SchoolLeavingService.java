package tz.co.msingi.cims.exams.school;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.letter.LetterCodes;
import tz.co.msingi.cims.common.document.HtmlTemplate;
import tz.co.msingi.cims.common.document.OfficialMarks;
import tz.co.msingi.cims.common.document.PdfRenderer;
import tz.co.msingi.cims.common.document.QrCodes;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.graduation.GraduationDtos.CertificateVerification;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.branding.PrincipalService;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantDomainRepository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * b461: the school leaving certificate. A pupil who finished the school (Standard VII, Form IV or VI: completed at year-end
 * promotion) or left it (transferred or withdrawn) gets one certificate: numbered, signed by the Head Teacher and verifiable by its
 * code on the school's verification page. A certificate issued in error is revoked and can then be issued again.
 */
@Service
@RequiredArgsConstructor
public class SchoolLeavingService {

    private static final HtmlTemplate TEMPLATE = HtmlTemplate.classpath("templates/leaving-certificate.html");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);
    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final JdbcTemplate jdbc;
    private final SchoolReportService reports;
    private final PrincipalService principal;
    private final NumberSequenceService sequences;
    private final TenantDomainRepository domains;
    private final AuditService audit;

    @Value("${cims.documents.verification-url:https://{host}/verify/{code}}")
    private String verificationUrlTemplate;

    public record Leaver(Long studentId, String registrationNo, String name, String status, String className, LocalDate leftOn,
                         Long certificateId, String certificateNo, String certificateStatus) {
    }

    public record IssueInput(String conduct, String remarks, String reason, LocalDate leftOn) {
    }

    public record Certificate(Long id, Long studentId, String certificateNo, String verificationCode, String name, String registrationNo,
                              String lastClass, LocalDate joinedOn, LocalDate leftOn, String reason, String conduct, String remarks,
                              String status, String issuedByName, OffsetDateTime issuedAt) {
    }

    /** Pupils who finished or left the school, with their certificate if one was issued. */
    @Transactional(readOnly = true)
    public List<Leaver> leavers() {
        reports.requireSchool();
        return jdbc.query("""
                select s.id, s.registration_no, s.first_name || ' ' || coalesce(s.middle_name || ' ', '') || s.surname, s.status, p.name,
                  (select max(sp.done_at)::date from school_promotions sp where sp.student_id = s.id and sp.outcome = 'LEFT'),
                  c.id, c.certificate_no, c.status
                from students s join programmes p on p.id = s.programme_id
                  left join school_leaving_certificates c on c.student_id = s.id and c.status = 'VALID'
                where s.status in ('COMPLETED', 'WITHDRAWN', 'GRADUATED')
                order by s.surname, s.first_name""",
                (rs, i) -> new Leaver(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), (Long) rs.getObject(7), rs.getString(8), rs.getString(9)));
    }

    @Transactional
    public Certificate issue(Long studentId, IssueInput in) {
        reports.requireSchool();
        Map<String, Object> s = jdbc.queryForList("""
                select s.id, s.status, s.admitted_at, p.name as class_name, s.registration_no from students s join programmes p on p.id = s.programme_id
                where s.id = ? for update of s""", studentId).stream().findFirst().orElseThrow(() -> new NotFoundException("Pupil", studentId));
        String status = (String) s.get("status");
        if (!List.of("COMPLETED", "WITHDRAWN", "GRADUATED").contains(status)) {
            throw new BusinessRuleException("STILL_AT_SCHOOL", "A leaving certificate is for a pupil who has finished or left the school.");
        }
        Integer valid = jdbc.queryForObject("select count(*) from school_leaving_certificates where student_id = ? and status = 'VALID'", Integer.class, studentId);
        if (valid != null && valid > 0) throw new BusinessRuleException("ALREADY_ISSUED", "This pupil already has a leaving certificate; revoke it first to issue another.");
        String conduct = in == null || in.conduct() == null ? "" : in.conduct().trim().toUpperCase(Locale.ROOT);
        if (!SchoolReportService.CONDUCT.contains(conduct)) throw new BusinessRuleException("CONDUCT_REQUIRED", "Give the pupil's conduct: Excellent, Very good, Good, Fair or Poor.");
        String reason = in.reason() == null || in.reason().isBlank() ? ("COMPLETED".equals(status) || "GRADUATED".equals(status) ? "COMPLETED" : "WITHDRAWN")
                : in.reason().trim().toUpperCase(Locale.ROOT);
        if (!List.of("COMPLETED", "TRANSFER", "WITHDRAWN").contains(reason)) throw new BusinessRuleException("REASON_INVALID", "Completed, transfer or withdrawn.");
        LocalDate left = in.leftOn() != null ? in.leftOn() : jdbc.query("""
                select max(done_at)::date from school_promotions where student_id = ? and outcome = 'LEFT'""",
                rs -> rs.next() ? rs.getObject(1, LocalDate.class) : null, studentId);
        if (left == null) left = LocalDate.now(ZONE);
        if (left.isAfter(LocalDate.now(ZONE))) throw new BusinessRuleException("LEFT_IN_FUTURE", "The day the pupil left cannot be in the future.");
        String code = jdbc.queryForObject("select code from tenants where id = ?", String.class, TenantContext.requireTenantId());
        int year = LocalDate.now(ZONE).getYear();
        String no = NumberSequenceService.format(code + "/SLC/" + year + "/", sequences.next("SCHOOL-LEAVING-" + year), 5);
        String remarks = in.remarks() == null || in.remarks().isBlank() ? null : in.remarks().strip().replaceAll("\\s+", " ");
        if (remarks != null && remarks.length() > 400) remarks = remarks.substring(0, 400);
        OffsetDateTime admitted = (OffsetDateTime) toOffset(s.get("admitted_at"));
        Long id = jdbc.queryForObject("""
                insert into school_leaving_certificates (tenant_id, student_id, certificate_no, verification_code, last_class, joined_on, left_on, reason,
                  conduct, remarks, signatory_id, issued_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                studentId, no, LetterCodes.newCode(), s.get("class_name"), admitted == null ? null : admitted.atZoneSameInstant(ZONE).toLocalDate(), left,
                reason, conduct, remarks, principal.currentId(), CurrentUser.name());
        audit.record("SCHOOL_LEAVING_CERTIFICATE_ISSUED", "Student", studentId, Map.of("certificateNo", no, "reason", reason));
        return get(id);
    }

    private static Object toOffset(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime x) return x;
        if (o instanceof java.sql.Timestamp t) return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        return null;
    }

    @Transactional(readOnly = true)
    public Certificate get(Long id) {
        return jdbc.query("""
                select c.*, s.first_name || ' ' || coalesce(s.middle_name || ' ', '') || s.surname as name, s.registration_no
                from school_leaving_certificates c join students s on s.id = c.student_id where c.id = ?""",
                (rs, i) -> new Certificate(rs.getLong("id"), rs.getLong("student_id"), rs.getString("certificate_no"), rs.getString("verification_code"),
                        rs.getString("name"), rs.getString("registration_no"), rs.getString("last_class"), rs.getObject("joined_on", LocalDate.class),
                        rs.getObject("left_on", LocalDate.class), rs.getString("reason"), rs.getString("conduct"), rs.getString("remarks"),
                        rs.getString("status"), rs.getString("issued_by_name"), rs.getObject("issued_at", OffsetDateTime.class)), id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Leaving certificate", id));
    }

    @Transactional
    public Certificate revoke(Long id, String reason) {
        reports.requireSchool();
        if (reason == null || reason.isBlank()) throw new BusinessRuleException("REASON_REQUIRED", "Say why the certificate is revoked.");
        Certificate c = get(id);
        if (!"VALID".equals(c.status())) throw new BusinessRuleException("ALREADY_REVOKED", "This certificate is already revoked.");
        jdbc.update("update school_leaving_certificates set status = 'REVOKED', revoked_reason = ? where id = ?", reason.strip(), id);
        audit.record("SCHOOL_LEAVING_CERTIFICATE_REVOKED", "Student", c.studentId(), Map.of("certificateNo", c.certificateNo(), "reason", reason.strip()));
        return get(id);
    }

    public record Download(String filename, byte[] content) {
    }

    @Transactional
    public Download pdf(Long id) {
        Certificate c = get(id);
        Long signatory = jdbc.queryForObject("select signatory_id from school_leaving_certificates where id = ?", Long.class, id);
        OfficialMarks marks = principal.marksFor(signatory);
        audit.record("SCHOOL_LEAVING_CERTIFICATE_PRINTED", "Student", c.studentId(), Map.of("certificateNo", c.certificateNo()));
        return new Download("leaving-certificate-" + c.certificateNo().replaceAll("[^A-Za-z0-9]+", "-") + ".pdf",
                PdfRenderer.render(html(c, marks), "leaving certificate " + c.certificateNo()));
    }

    String html(Certificate c, OfficialMarks marks) {
        Map<String, Object> t = jdbc.queryForMap("select name, short_name, contact_phone, contact_email, branding from tenants where id = ?",
                TenantContext.requireTenantId());
        String inst = (String) t.get("name");
        String shortName = t.get("short_name") == null ? inst.substring(0, Math.min(5, inst.length())) : (String) t.get("short_name");
        String colour = "#1F4E8C";
        if (t.get("branding") != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"primaryColor\"\\s*:\\s*\"(#[0-9a-fA-F]{6})\"").matcher(t.get("branding").toString());
            if (m.find()) colour = m.group(1);
        }
        String register = jdbc.query("select centre_number, registration_no from schools where tenant_id = ? limit 1", rs -> rs.next()
                ? java.util.stream.Stream.of(rs.getString(1) == null ? null : "NECTA centre " + rs.getString(1),
                        rs.getString(2) == null ? null : "Registration " + rs.getString(2)).filter(x -> x != null).reduce((a, b) -> a + " · " + b).orElse("")
                : "", TenantContext.requireTenantId());
        String url = verificationUrl(c.verificationCode());
        Map<String, String> v = new HashMap<>();
        v.put("primaryColor", colour);
        v.put("institutionName", inst);
        v.put("register", register);
        v.put("certificateNo", c.certificateNo());
        v.put("name", c.name());
        v.put("registrationNo", c.registrationNo());
        v.put("lastClass", c.lastClass());
        v.put("joinedOn", c.joinedOn() == null ? "—" : DATE.format(c.joinedOn()));
        v.put("leftOn", DATE.format(c.leftOn()));
        v.put("reason", switch (c.reason()) { case "COMPLETED" -> "Completed the school"; case "TRANSFER" -> "Transferred to another school"; default -> "Withdrawn"; });
        v.put("conduct", SchoolReportService.conduct(c.conduct()));
        v.put("remarks", c.remarks() == null ? "" : c.remarks());
        v.put("issuedOn", DATE.format(c.issuedAt().atZoneSameInstant(ZONE).toLocalDate()));
        v.put("verificationCode", c.verificationCode());
        v.put("verificationUrlBase", url.replaceAll("/[^/]+$", ""));
        Map<String, String> m = new HashMap<>();
        m.put("badge", marks.badge(shortName, 56));
        m.put("signatureBlock", marks.signatureBlock(null, 1, 180));
        m.put("qrImage", "<img alt=\"QR code\" style=\"width: 70pt; height: 70pt;\" src=\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(QrCodes.png(url, 300)) + "\" />");
        m.put("revoked", "REVOKED".equals(c.status()) ? "<div class=\"revoked\">REVOKED</div>" : "");
        return TEMPLATE.render(v, m);
    }

    private String verificationUrl(String code) {
        String host = domains.findFirstByTenantIdOrderByIdAsc(TenantContext.requireTenantId()).map(x -> x.getHost()).orElse("localhost");
        return verificationUrlTemplate.replace("{host}", host).replace("{code}", code);
    }

    /** The public verification page: a leaving certificate by its code (within the school's own address). */
    @Transactional(readOnly = true)
    public Optional<CertificateVerification> verify(String raw) {
        Optional<String> code = LetterCodes.normalise(raw);
        if (code.isEmpty()) return Optional.empty();
        return jdbc.query("select id from school_leaving_certificates where verification_code = ?", (rs, i) -> rs.getLong(1), code.get())
                .stream().findFirst().map(id -> {
                    Certificate c = get(id);
                    String inst = jdbc.queryForObject("select name from tenants where id = ?", String.class, TenantContext.requireTenantId());
                    return new CertificateVerification("SCHOOL_LEAVING_CERTIFICATE", c.status(), inst, null, c.certificateNo(), 1, c.issuedAt(),
                            c.name(), c.registrationNo(), c.lastClass(), null, null, null, c.leftOn());
                });
    }
}
