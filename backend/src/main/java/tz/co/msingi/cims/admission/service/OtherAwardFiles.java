package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.document.ApplicationDocumentService;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b335: the scans of another award's certificate and transcript (PDF, JPEG or PNG, up to 5 MB each), both required. The applicant
 * uploads them with the award; the Admissions Office opens them to record the award, its modules and grades. Uploading again after the
 * office did not accept the award sends it back to be checked.
 */
@Service
@RequiredArgsConstructor
public class OtherAwardFiles {

    public static final int MAX_BYTES = 5 * 1024 * 1024;

    public enum Kind { CERTIFICATE, TRANSCRIPT }

    private final JdbcTemplate jdbc;
    private final ApplicantQualificationRepository qualifications;
    private final ApplicantProfileService profiles;
    private final ApplicationEditGuard editGuard;
    private final AuditService audit;
    private final OtherAwardReading reader;
    private final tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository applications;

    @Transactional
    public AdmissionDtos.QualificationView upload(Long qualificationId, String kind, String fileName, byte[] data) {
        Kind k = kind(kind);
        Applicant a = profiles.currentApplicant();
        ApplicantQualification q = own(a, qualificationId);
        if (q.getCheckStatus() == ApplicantQualification.CheckStatus.VERIFIED) {
            throw new BusinessRuleException("AWARD_CHECKED", "The Admissions Office has verified this award; its files can no longer change.");
        }
        ApplicantProfileService.requireUnlocked(q);
        List<Application> submitted = profiles.requireNoSubmittedApplication(a);
        if (data == null || data.length == 0) throw new BusinessRuleException("EMPTY_FILE", "The file is empty.");
        if (data.length > MAX_BYTES) {
            throw new BusinessRuleException("FILE_TOO_LARGE", "The file is larger than 5 MB. Scan at a lower resolution or compress it.");
        }
        String type = ApplicationDocumentService.sniff(data);
        if (type == null) throw new BusinessRuleException("FILE_TYPE", "Upload a clear scan as a PDF, JPEG or PNG file.");
        String name = ApplicationDocumentService.cleanName(fileName, type);
        tz.co.msingi.cims.common.web.UploadSafety.check(data, type, name);   // b378 (L-4)
        String hash = ApplicationDocumentService.sha256(data);
        int n = jdbc.update("""
                update qualification_files set file_name = ?, content_type = ?, data = ?, size_bytes = ?, sha256 = ?, uploaded_at = now()
                where qualification_id = ? and kind = ?""", name, type, data, data.length, hash, q.getId(), k.name());
        if (n == 0) {
            jdbc.update("""
                    insert into qualification_files (tenant_id, qualification_id, kind, file_name, content_type, data, size_bytes, sha256)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?)""", q.getId(), k.name(), name, type, data, data.length, hash);
        }
        if (k == Kind.CERTIFICATE) q.setHasCertificate(true);
        else q.setHasTranscript(true);
        if (q.getCheckStatus() == ApplicantQualification.CheckStatus.REJECTED) {
            // a new scan after the office did not accept the award: it is checked again
            q.setCheckStatus(ApplicantQualification.CheckStatus.PENDING);
            q.setVerified(false);
            q.setVerifiedAt(null);
        }
        qualifications.save(q);
        audit.record("OTHER_AWARD_FILE_UPLOADED", "Applicant", a.getId(), Map.of("award", q.getAwardName(), "file", k.name(), "bytes", data.length));
        submitted.forEach(editGuard::markAmended);
        return AdmissionDtos.QualificationView.of(q);
    }

    /**
     * b363: the Admissions Office uploads the certificate of a teacher certificate or diploma NECTA does not have (it carries the results,
     * so no transcript); it is then recorded from it and signed off. A new certificate after it was not accepted sends it back to be checked.
     */
    @Transactional
    public AdmissionDtos.QualificationView uploadByOffice(Long qualificationId, String kind, String fileName, byte[] data) {
        Kind k = kind(kind);
        ApplicantQualification q = qualifications.findById(qualificationId).orElseThrow(() -> new NotFoundException("Qualification", qualificationId));
        if (!q.getType().nectaTeacher() || k != Kind.CERTIFICATE) {
            throw new BusinessRuleException("NOT_TEACHER_CERTIFICATE", "The office uploads the certificate of a teacher certificate or diploma; other awards' scans come from the applicant.");
        }
        // b368: one verified before certificates were required (b363) may have its certificate filed once; the verification stays as it is
        boolean filing = q.getCheckStatus() == ApplicantQualification.CheckStatus.VERIFIED && !q.isHasCertificate();
        if (q.getSource() != ApplicantQualification.Source.MANUAL || (q.getCheckStatus() == ApplicantQualification.CheckStatus.VERIFIED && !filing)) {
            throw new BusinessRuleException("AWARD_CHECKED", "This qualification is verified; its certificate can no longer change.");
        }
        if (q.getCheckStatus() == ApplicantQualification.CheckStatus.RECORDED) {
            throw new BusinessRuleException("AWARD_RECORDED", "This certificate is recorded and waiting for sign-off; return it at sign-off to change the scan.");
        }
        if (data == null || data.length == 0) throw new BusinessRuleException("EMPTY_FILE", "The file is empty.");
        if (data.length > MAX_BYTES) {
            throw new BusinessRuleException("FILE_TOO_LARGE", "The file is larger than 5 MB. Scan at a lower resolution or compress it.");
        }
        String type = ApplicationDocumentService.sniff(data);
        if (type == null) throw new BusinessRuleException("FILE_TYPE", "Upload a clear scan as a PDF, JPEG or PNG file.");
        String name = ApplicationDocumentService.cleanName(fileName, type);
        tz.co.msingi.cims.common.web.UploadSafety.check(data, type, name);   // b378 (L-4)
        String hash = ApplicationDocumentService.sha256(data);
        int n = jdbc.update("update qualification_files set file_name = ?, content_type = ?, data = ?, size_bytes = ?, sha256 = ?, uploaded_at = now() "
                + "where qualification_id = ? and kind = ?", name, type, data, data.length, hash, q.getId(), k.name());
        if (n == 0) {
            jdbc.update("insert into qualification_files (tenant_id, qualification_id, kind, file_name, content_type, data, size_bytes, sha256) "
                    + "values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?)", q.getId(), k.name(), name, type, data, data.length, hash);
        }
        q.setHasCertificate(true);
        if (q.getCheckStatus() == ApplicantQualification.CheckStatus.REJECTED) {
            q.setCheckStatus(ApplicantQualification.CheckStatus.PENDING);
            q.setVerified(false);
            q.setVerifiedAt(null);
        }
        qualifications.save(q);
        audit.record(filing ? "VERIFIED_TEACHER_CERTIFICATE_FILED" : "TEACHER_CERTIFICATE_UPLOADED", "Applicant", q.getApplicant().getId(),
                Map.of("type", q.getType().name(), "number", q.getIndexNumber(), "bytes", data.length));
        return AdmissionDtos.QualificationView.of(q);
    }

    @Transactional(readOnly = true)
    public ApplicationDocumentService.FileContent mine(Long qualificationId, String kind) {
        ApplicantQualification q = own(profiles.currentApplicant(), qualificationId);
        return file(q.getId(), kind(kind));
    }

    /** The Admissions Office opens a scan; every opening is recorded. */
    @Transactional
    public ApplicationDocumentService.FileContent forOffice(Long qualificationId, String kind) {
        ApplicantQualification q = qualifications.findById(qualificationId).orElseThrow(() -> new NotFoundException("Qualification", qualificationId));
        ApplicationDocumentService.FileContent f = file(q.getId(), kind(kind));
        markStarted(q);
        audit.record("OTHER_AWARD_FILE_VIEWED", "Applicant", q.getApplicant().getId(), Map.of("qualificationId", q.getId(), "file", kind.toUpperCase(Locale.ROOT)));
        return f;
    }

    /** b341: the office has started checking a submitted application's award: the applicant's changes stop. */
    private void markStarted(ApplicantQualification q) {
        if (q.getCheckStatus() == ApplicantQualification.CheckStatus.PENDING && q.getCheckStartedAt() == null
                && applications.findByApplicantIdOrderByCreatedAtDesc(q.getApplicant().getId()).stream()
                .anyMatch(app -> app.getStatus() != Application.Status.DRAFT && app.getStatus() != Application.Status.WITHDRAWN
                        && app.getStatus() != Application.Status.PAYMENT_PENDING)) {
            q.setCheckStartedAt(java.time.OffsetDateTime.now());
            qualifications.save(q);
        }
    }

    /** b345: what CIMS reads in the scans, for the officer recording the award and the one signing it off. */
    @Transactional
    public OtherAwardReading.Reading reading(Long qualificationId) {
        ApplicantQualification q = qualifications.findById(qualificationId).orElseThrow(() -> new NotFoundException("Qualification", qualificationId));
        ApplicationDocumentService.FileContent c = q.isHasCertificate() ? file(q.getId(), Kind.CERTIFICATE) : null;
        ApplicationDocumentService.FileContent t = q.isHasTranscript() ? file(q.getId(), Kind.TRANSCRIPT) : null;
        markStarted(q);
        return reader.read(q, c == null ? null : c.data(), c == null ? null : c.contentType(), t == null ? null : t.data(), t == null ? null : t.contentType());
    }

    private ApplicationDocumentService.FileContent file(Long qualificationId, Kind k) {
        List<ApplicationDocumentService.FileContent> r = jdbc.query("select file_name, content_type, data from qualification_files where qualification_id = ? and kind = ?",
                (rs, i) -> new ApplicationDocumentService.FileContent(rs.getString(1), rs.getString(2), rs.getBytes(3)), qualificationId, k.name());
        if (r.isEmpty()) throw new NotFoundException("File", qualificationId);
        return r.get(0);
    }

    private ApplicantQualification own(Applicant a, Long id) {
        ApplicantQualification q = qualifications.findById(id).filter(x -> x.getApplicant().getId().equals(a.getId()))
                .orElseThrow(() -> new NotFoundException("Qualification", id));
        if (q.getType() != ApplicantQualification.Type.OTHER) {
            throw new BusinessRuleException("NOT_OTHER_AWARD", "Certificate and transcript scans are for another (non-NTA) award.");
        }
        return q;
    }

    private static Kind kind(String s) {
        try {
            return Kind.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new BusinessRuleException("FILE_KIND", "The file is the CERTIFICATE or the TRANSCRIPT.");
        }
    }
}
