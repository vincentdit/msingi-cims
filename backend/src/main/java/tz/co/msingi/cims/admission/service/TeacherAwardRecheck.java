package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.integration.necta.NectaClient;
import tz.co.msingi.cims.integration.necta.NectaUnavailableException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * b363: the teacher certificates and diplomas (GATCE, GATSCEE, DSEE, DTE) NECTA did not return when applicants were imported or
 * declared, asked of NECTA again. Those NECTA now has under the applicant's name become NECTA's results, verified at source; the rest stay
 * for the office to record from the certificate (with its results) and another officer to sign off, as other awards are.
 */
@Service
@RequiredArgsConstructor
public class TeacherAwardRecheck {

    /** A click asks NECTA for at most this long; what is left is asked at the next click. */
    static final long BUDGET_MILLIS = 40_000;

    private final ApplicantQualificationRepository qualifications;
    private final NectaClient necta;
    private final AuditService audit;

    public record Result(int asked, int verified, int notAtNecta, int otherName, int remaining, boolean nectaUnavailable, List<String> otherNames) {
    }

    @Transactional
    public Result recheck(Long windowId) {
        return recheck(windowId, BUDGET_MILLIS);
    }

    /** b367: in the background (with a progress bar) every certificate is asked in one go: no request is waiting, so no time budget. */
    @Transactional
    public Result recheckAll(Long windowId) {
        return recheck(windowId, Long.MAX_VALUE / 4);
    }

    private Result recheck(Long windowId, long budgetMillis) {
        List<ApplicantQualification> waiting = Stream.of(ApplicantQualification.CheckStatus.PENDING, ApplicantQualification.CheckStatus.RECORDED)
                .flatMap(s -> qualifications.findForCheck(windowId, s).stream())
                .filter(q -> q.getType().nectaTeacher() && q.getSource() == ApplicantQualification.Source.MANUAL && q.getExamYear() != null)
                .toList();
        long until = System.currentTimeMillis() + budgetMillis;
        var job = tz.co.msingi.cims.platform.jobs.Job.current();
        job.stage("Asking NECTA for the teacher certificates", 0, 99);
        job.at(0, waiting.size(), null);
        int asked = 0, verified = 0, missing = 0, other = 0;
        boolean unavailable = false;
        List<String> otherNames = new ArrayList<>();
        for (ApplicantQualification q : waiting) {
            if (System.currentTimeMillis() > until) break;
            job.at(asked, waiting.size(), q.getApplicant().fullName() + " · " + q.getIndexNumber());
            asked++;
            java.util.Optional<NectaClient.NectaResult> r;
            try {
                r = necta.fetchResults(NectaClient.ExamType.valueOf(q.getType().name()), q.getIndexNumber(), q.getExamYear());
            } catch (NectaUnavailableException e) {
                asked--;
                unavailable = true;
                break;
            }
            if (r.isEmpty()) {
                missing++;
                continue;
            }
            Applicant a = q.getApplicant();
            if (!sameNames(a, r.get())) {
                other++;
                if (otherNames.size() < 20) otherNames.add(a.fullName() + ": NECTA has " + q.getIndexNumber() + " under " + r.get().candidateName());
                q.setCheckNote("NECTA has " + q.getIndexNumber() + " (" + q.getExamYear() + ") under " + r.get().candidateName() + ": check whose certificate it is");
                qualifications.save(q);
                continue;
            }
            fromNecta(q, ApplicantProfileService.fromNecta(a, q.getType(), r.get()));
            qualifications.save(q);
            Map<String, Object> d = new HashMap<>();
            d.put("type", q.getType().name());
            d.put("number", q.getIndexNumber());
            d.put("division", String.valueOf(q.getDivision()));
            audit.record("QUALIFICATION_VERIFIED_AT_NECTA", "Applicant", a.getId(), d);
            verified++;
        }
        int remaining = unavailable ? waiting.size() - asked : Math.max(0, waiting.size() - asked);
        Map<String, Object> d = new HashMap<>();
        d.put("asked", asked);
        d.put("verified", verified);
        d.put("notAtNecta", missing);
        d.put("by", CurrentUser.name());
        audit.record("TEACHER_AWARDS_RECHECKED_AT_NECTA", "AdmissionWindow", windowId, d);
        return new Result(asked, verified, missing, other, remaining, unavailable, otherNames);
    }

    /** The waiting qualification takes NECTA's results: verified at source, its recording (if any) set aside. */
    static void fromNecta(ApplicantQualification q, ApplicantQualification n) {
        q.setExamYear(n.getExamYear());
        q.setCentreName(n.getCentreName());
        q.setDivision(n.getDivision());
        q.setPoints(n.getPoints());
        q.setGpa(n.getGpa());
        q.setClassAward(n.getClassAward());
        q.setAwardName(n.getAwardName());
        q.setInstitution(n.getInstitution());
        q.setCandidateName(n.getCandidateName());
        q.setPremNumber(n.getPremNumber());
        q.setSource(ApplicantQualification.Source.NECTA);
        q.getSubjects().clear();
        n.getSubjects().forEach(s -> q.addSubject(s.getSubjectCode(), s.getSubjectName(), s.getGrade()));
        q.setRecordedById(null);
        q.setRecordedByName(null);
        q.setRecordedAt(null);
        q.setCheckNote("Verified at NECTA");
        q.setCheckedByName("NECTA");
        q.verifiedAtSource();
    }

    /** The applicant's first name and surname are among NECTA's names for the candidate (in any order, any case). */
    static boolean sameNames(Applicant a, NectaClient.NectaResult r) {
        Set<String> theirs = words(r.firstName(), r.middleName(), r.surname());
        if (theirs.isEmpty()) theirs = words(r.candidateName());
        if (theirs.isEmpty()) return true;
        Set<String> first = words(a.getFirstName()), last = words(a.getSurname());
        return !first.isEmpty() && !last.isEmpty() && theirs.containsAll(first) && theirs.containsAll(last);
    }

    private static Set<String> words(String... parts) {
        return Stream.of(parts).filter(java.util.Objects::nonNull)
                .flatMap(p -> Stream.of(p.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ").trim().split(" ")))
                .filter(w -> w.length() >= 2).collect(Collectors.toSet());
    }
}
