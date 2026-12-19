package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.AdmissionWindowRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionWindow;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.Application.Status;
import tz.co.msingi.cims.admission.letter.AdmissionLetter;
import tz.co.msingi.cims.admission.letter.AdmissionLetterRepository;
import tz.co.msingi.cims.admission.offer.OfferService;
import tz.co.msingi.cims.admission.verification.VerificationDtos.ApplicantRow;
import tz.co.msingi.cims.admission.verification.VerificationDtos.OutcomeResult;
import tz.co.msingi.cims.admission.verification.VerificationDtos.Overview;
import tz.co.msingi.cims.admission.verification.VerificationDtos.ReadyRow;
import tz.co.msingi.cims.admission.verification.VerificationDtos.SubmissionView;
import tz.co.msingi.cims.admission.verification.VerificationRepositories.NactvetSubmissionItemRepository;
import tz.co.msingi.cims.admission.verification.VerificationRepositories.NactvetSubmissionRepository;
import tz.co.msingi.cims.common.Csv;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Candidate;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway.Outcome;
import tz.co.msingi.cims.integration.nactvet.NactvetTemplate;
import tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException;
import tz.co.msingi.cims.notification.Messaging;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * NACTVET admission verification (BP-04 steps 1–3, FR-ADM-12): pre-validate the selected applicants,
 * submit them by API or file, record NACTVET's outcome per applicant, and resolve queries for resubmission.
 * Verified applicants receive an offer (see {@link OfferService}).
 */
@Service
@RequiredArgsConstructor
public class VerificationService {

    /** Statuses shown on the verification screen, in lifecycle order. */
    static final List<Status> PIPELINE = List.of(Status.SELECTED, Status.PENDING_VERIFICATION, Status.QUERIED,
            Status.NACTVET_REJECTED, Status.OFFERED, Status.ACCEPTED, Status.DECLINED, Status.OFFER_LAPSED);

    private static final String OUTCOME_HEADER = "reference,index_number,outcome,reason,verification_no,multiple_admission";

    private final NactvetSubmissionRepository submissions;
    private final NactvetSubmissionItemRepository items;
    private final ApplicationRepository applications;
    private final ApplicantQualificationRepository qualifications;
    private final AdmissionWindowRepository windows;
    private final TenantRepository tenants;
    private final NactvetGateway nactvet;
    private final NactvetUploadKeyService uploadKeys;
    private final OfferService offers;
    private final SubmitProgress progress;
    private final AdmissionLetterRepository letters;
    private final Messaging messaging;
    private final AuditService audit;
    private final tz.co.msingi.cims.academic.curriculum.NactvetCurriculumImporter curricula;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public Overview overview(Long windowId) {
        AdmissionWindow window = requireWindow(windowId);
        List<Application> apps = applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, PIPELINE);
        Map<Long, ApplicantQualification> cseeQ = csee(qualificationsOf(apps));
        Map<Long, String> index = new HashMap<>();
        cseeQ.forEach((k, q) -> index.put(k, q.getIndexNumber()));
        Tenant tenant = currentTenant();

        Map<String, Long> counts = new LinkedHashMap<>();
        PIPELINE.forEach(s -> counts.put(s.name(), 0L));
        apps.forEach(a -> counts.merge(a.getStatus().name(), 1L, Long::sum));
        // b184: applicants who accepted the place while NACTVET verifies (counted in their status too)
        counts.put("PROVISIONALLY_ACCEPTED", apps.stream().filter(a -> a.isPlaceAccepted() && a.getStatus() != Status.ACCEPTED).count());
        long accepted = counts.get("ACCEPTED");
        long responded = accepted + counts.get("DECLINED") + counts.get("OFFER_LAPSED");
        Double acceptanceRate = responded == 0 ? null : Math.round(1000.0 * accepted / responded) / 10.0;

        Map<Long, Verified> done = verifiedAtNactvet(window, apps.stream().filter(a -> a.getStatus() == Status.SELECTED).toList());
        List<ReadyRow> ready = apps.stream().filter(a -> a.getStatus() == Status.SELECTED)
                .map(a -> new ReadyRow(a.getId(), a.getReferenceNo(), a.getApplicant().fullName(), programmeName(a),
                        index.get(a.getApplicant().getId()), a.getVerificationRemarks(), issues(a, index, tenant, done),
                        java.util.Optional.ofNullable(cseeQ.get(a.getApplicant().getId())).map(VerificationService::year).orElse(null),
                        a.getProvisionallyAcceptedAt()))
                .toList();
        OffsetDateTime now = OffsetDateTime.now();
        Map<Long, AdmissionLetter> validLetters = letters.findByApplicationIdInAndStatus(
                apps.stream().filter(Application::isPlaceAccepted).map(Application::getId).toList(), AdmissionLetter.Status.VALID)
                .stream().collect(Collectors.toMap(l -> l.getApplication().getId(), Function.identity()));
        List<ApplicantRow> rows = apps.stream().filter(a -> a.getStatus() != Status.SELECTED)
                // b158: the CSEE index number with its year, as NECTA writes it
                .map(a -> row(a, java.util.Optional.ofNullable(cseeQ.get(a.getApplicant().getId()))
                        .map(q -> NactvetTemplate.withYear(q.getIndexNumber(), year(q))).orElse(null), now, validLetters.get(a.getId()))).toList();
        // b184: provisional acceptances get their letter too (b179), so they are waiting for one as well
        long lettersPending = apps.stream().filter(a -> a.isPlaceAccepted() && !validLetters.containsKey(a.getId())).count();
        return new Overview(windowId, window.getOfferAcceptanceDays(), tenant.getNactvetRegNo(), counts, acceptanceRate,
                window.getJoiningInstructions() != null, lettersPending, ready, submissionViews(windowId), rows);
    }

    // ------------------------------------------------------------------ b146: what an API submission sends

    /**
     * b150: the applicants to send - every one that is ready, or only those asked for (one applicant, or those ticked). Each asked
     * for must be selected in this window and ready; otherwise nothing is sent and the office is told who and why.
     */
    private List<Application> chosen(List<Application> ready, List<Application> selected, List<Long> applicationIds) {
        if (applicationIds == null || applicationIds.isEmpty()) return ready;
        Set<Long> asked = new LinkedHashSet<>(applicationIds);
        Set<Long> readyIds = new HashSet<>();
        ready.forEach(a -> readyIds.add(a.getId()));
        Set<Long> selectedIds = new HashSet<>();
        selected.forEach(a -> selectedIds.add(a.getId()));
        List<String> notReady = selected.stream().filter(a -> asked.contains(a.getId()) && !readyIds.contains(a.getId()))
                .map(a -> a.getReferenceNo() + " " + a.getApplicant().fullName()).toList();
        if (!notReady.isEmpty()) {
            throw new BusinessRuleException("NOT_READY", "Not ready to submit (fix the issues shown first): " + String.join("; ", notReady));
        }
        if (asked.stream().anyMatch(i -> !selectedIds.contains(i))) {
            throw new BusinessRuleException("NOT_AWAITING_SUBMISSION", "One or more of the applicants chosen are no longer waiting to be submitted. Refresh the page.");
        }
        return ready.stream().filter(a -> asked.contains(a.getId())).toList();
    }

    /**
     * Exactly what Submit by API would send NACTVET, one programme per entry, with the key left out (to paste in when testing
     * with Postman): to find which programme or applicant NACTVET refuses when it answers a whole upload with an error.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> uploadPreview(Long windowId, String paymentReference, List<Long> applicationIds) {
        AdmissionWindow window = requireWindow(windowId);
        Tenant tenant = currentTenant();
        String payment = blank(paymentReference) ? "" : paymentReference.trim();
        List<Application> selected = applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Status.SELECTED));
        Map<Long, List<ApplicantQualification>> quals = qualificationsOf(selected);
        Map<Long, ApplicantQualification> csee = csee(quals);
        Map<Long, String> index = new HashMap<>();
        csee.forEach((k, q) -> index.put(k, q.getIndexNumber()));
        Map<Long, Verified> done = verifiedAtNactvet(window, selected);
        List<Application> valid = chosen(selected.stream().filter(a -> issues(a, index, tenant, done).isEmpty()).toList(), selected, applicationIds);
        String year = applicationYear(window), intake = nactvetIntake(window);
        Map<String, List<Application>> byProgramme = new LinkedHashMap<>();
        valid.forEach(a -> byProgramme.computeIfAbsent(nactvetId(a.getSelectedWindowProgramme().getProgramme()), k -> new ArrayList<>()).add(a));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<Application>> e : byProgramme.entrySet()) {
            var programme = e.getValue().get(0).getSelectedWindowProgramme().getProgramme();
            NactvetGateway.Heading heading = new NactvetGateway.Heading(intake, e.getKey(), year, String.valueOf(programme.getAwardLevel()), payment);
            List<Candidate> group = e.getValue().stream().map(a -> candidate(a, csee.get(a.getApplicant().getId()),
                    index.get(a.getApplicant().getId()), a.getVerificationRemarks(), quals.get(a.getApplicant().getId()), e.getKey())).toList();
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("programme", programme.getName());
            one.put("applicants", group.size());
            one.put("body", List.of(tz.co.msingi.cims.integration.nactvet.NactvetTemplate.batch(heading, group, "PASTE THE COLLEGE'S UPLOAD KEY")));
            out.add(one);
        }
        return out;
    }

    // ------------------------------------------------------------------ commands

    /**
     * Submits every selected applicant whose record passes pre-validation (BP-04 steps 1–2). By API, the applicants are
     * uploaded to NACTVET one programme at a time under the payment reference of the verification fee, as NOAS does; a
     * programme NACTVET refuses stays selected (listed in {@code notSent}) while the others go ahead.
     */
    @Transactional
    public SubmissionView submit(Long windowId, NactvetSubmission.Channel channel, String paymentReference, List<Long> applicationIds) {
        AdmissionWindow window = requireWindow(windowId);
        Tenant tenant = currentTenant();
        if (blank(tenant.getNactvetRegNo())) {
            throw new BusinessRuleException("INSTITUTION_NOT_REGISTERED",
                    "The institution's NACTVET registration number is not set. Ask the system administrator to set it.");
        }
        String payment = blank(paymentReference) ? null : paymentReference.trim();
        if (channel == NactvetSubmission.Channel.API && payment == null) {
            throw new BusinessRuleException("PAYMENT_REFERENCE_REQUIRED",
                    "Enter the payment reference of the NACTVET verification fee. NACTVET needs it with every upload.");
        }
        List<Application> selected = applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Status.SELECTED));
        Map<Long, List<ApplicantQualification>> quals = qualificationsOf(selected);
        Map<Long, ApplicantQualification> csee = csee(quals);
        Map<Long, String> index = new HashMap<>();
        csee.forEach((k, q) -> index.put(k, q.getIndexNumber()));
        Map<Long, Verified> done = verifiedAtNactvet(window, selected);
        List<Application> valid = chosen(selected.stream().filter(a -> issues(a, index, tenant, done).isEmpty()).toList(), selected, applicationIds);
        if (valid.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_SUBMIT", selected.isEmpty()
                    ? "There are no selected applicants awaiting NACTVET verification"
                    : "None of the selected applicants is ready: fix the issues listed and try again");
        }

        NactvetSubmission sub = new NactvetSubmission();
        sub.setWindow(window);
        sub.setChannel(channel);
        List<Application> sent = valid;
        List<String> notSent = new ArrayList<>();
        if (channel == NactvetSubmission.Channel.API) {
            String year = applicationYear(window);
            String intake = nactvetIntake(window);
            Map<String, List<Application>> byProgramme = new LinkedHashMap<>();
            // grouped by NACTVET's programme id in full, as NOAS sends it (the 30-character NACTVET code is cut short)
            valid.forEach(a -> byProgramme.computeIfAbsent(nactvetId(a.getSelectedWindowProgramme().getProgramme()), k -> new ArrayList<>()).add(a));
            String institutionId = nactvetInstitutionId();
            String uploadKey = uploadKeys.current();   // b145: the institution's own key; none: the shared key
            sent = new ArrayList<>();
            List<String> answers = new ArrayList<>();
            NactvetUnavailableException firstFailure = null;
            // b169: each programme goes up in parts of at most UPLOAD_PART applicants, and the office sees the progress in per cent
            List<List<Application>> parts = new ArrayList<>();
            byProgramme.values().forEach(list -> {
                for (int i = 0; i < list.size(); i += UPLOAD_PART) parts.add(list.subList(i, Math.min(list.size(), i + UPLOAD_PART)));
            });
            Long tenantId = tenant.getId();
            progress.start(tenantId, windowId, valid.size(), parts.size());
            int upTo = 0, partNo = 0;
            try {
                for (List<Application> part : parts) {
                    partNo++;
                    var programme = part.get(0).getSelectedWindowProgramme().getProgramme();
                    String programmeId = nactvetId(programme);
                    progress.at(tenantId, windowId, upTo, partNo, programme.getName());
                    NactvetGateway.Heading heading = new NactvetGateway.Heading(intake, programmeId, year,
                            String.valueOf(programme.getAwardLevel()), payment, institutionId, uploadKey);
                    List<Candidate> group = part.stream().map(a -> candidate(a, csee.get(a.getApplicant().getId()),
                            index.get(a.getApplicant().getId()), a.getVerificationRemarks(), quals.get(a.getApplicant().getId()), programmeId)).toList();
                    try {
                        answers.add(programmeId + ": " + nactvet.upload(heading, group));
                        sent.addAll(part);
                    } catch (NactvetUnavailableException ex) {
                        if (firstFailure == null) firstFailure = ex;
                        notSent.add(programme.getName() + " (" + part.size() + "): " + ex.getMessage());
                    }
                    upTo += part.size();
                    progress.at(tenantId, windowId, upTo, partNo, programme.getName());
                }
            } finally {
                progress.finish(tenantId, windowId);
            }
            if (sent.isEmpty()) throw firstFailure;
            sub.setExternalRef(year + "/" + intake);
            sub.setPaymentReference(payment);
            String response = String.join("\n", answers);
            sub.setNactvetResponse(response.length() > 2000 ? response.substring(0, 2000) : response);
        }
        sub.setBatchNo((short) (submissions.maxBatchNo(windowId) + 1));
        sub.setSubmittedAt(OffsetDateTime.now());
        sub.setSubmittedBy(CurrentUser.requireId());
        sub.setSubmittedByName(CurrentUser.name());
        submissions.save(sub);

        for (Application a : sent) {
            NactvetSubmissionItem item = new NactvetSubmissionItem();
            item.setSubmission(sub);
            item.setApplication(a);
            item.setWindowProgramme(a.getSelectedWindowProgramme());
            item.setIndexNumber(index.get(a.getApplicant().getId()));
            item.setProgrammeCode(a.getSelectedWindowProgramme().getProgramme().getNactvetCode());
            item.setRemarks(a.getVerificationRemarks());
            items.save(item);
            a.setStatus(Status.PENDING_VERIFICATION);
        }
        items.flush();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("batchNo", sub.getBatchNo());
        details.put("channel", channel.name());
        details.put("applicants", sent.size());
        details.put("skipped", selected.size() - sent.size());
        if (payment != null) details.put("paymentReference", payment);
        if (!notSent.isEmpty()) details.put("notSent", notSent);
        audit.record("NACTVET_SUBMITTED", "NactvetSubmission", sub.getId(), details);
        SubmissionView v = submissionView(sub);
        return notSent.isEmpty() ? v : withNotSent(v, notSent);
    }

    /**
     * b170: the selected applicants of a window as the Ready to submit tab sorts them, so the waiting strip and the counts agree with
     * it: {ready to submit, to fix first}. Those NACTVET has already verified and those not eligible are counted apart.
     */
    @Transactional(readOnly = true)
    public int[] readiness(Long windowId) {
        AdmissionWindow window = requireWindow(windowId);
        Tenant tenant = currentTenant();
        List<Application> selected = applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Status.SELECTED));
        if (selected.isEmpty()) return new int[]{0, 0};
        Map<Long, ApplicantQualification> csee = csee(qualificationsOf(selected));
        Map<Long, String> index = new HashMap<>();
        csee.forEach((k, q) -> index.put(k, q.getIndexNumber()));
        Map<Long, Verified> done = verifiedAtNactvet(window, selected);
        int ready = 0, fix = 0;
        for (Application a : selected) {
            if (done.containsKey(a.getId()) || "NOT_ELIGIBLE".equals(a.getEligibilityCheck())) continue;
            if (issues(a, index, tenant, done).isEmpty()) ready++;
            else fix++;
        }
        return new int[]{ready, fix};
    }

    /** b169: how far the submission running for this window has got (nothing when none is running). */
    public SubmitProgress.Progress submitProgress(Long windowId) {
        return progress.of(TenantContext.currentTenantIdOrNull(), windowId);
    }

    /** Fetches outcomes of an API submission from NACTVET (BP-04 step 2). */
    @Transactional
    public OutcomeResult fetchOutcomes(Long submissionId) {
        NactvetSubmission sub = requireSubmission(submissionId);
        if (sub.getChannel() != NactvetSubmission.Channel.API) {
            throw new BusinessRuleException("NOT_AN_API_SUBMISSION", "This batch was submitted as a file. Import NACTVET's outcome file instead.");
        }
        List<NactvetSubmissionItem> pending = requireOpen(sub);
        String[] feedback = feedbackKey(sub);
        // b380: the bar keeps moving (0-40%) while NACTVET answers, then counts the outcomes as they are recorded (40-99%)
        List<Outcome> outcomes = tz.co.msingi.cims.platform.jobs.Job.current().waiting("Asking NACTVET for the outcomes", 0, 40, 20,
                () -> nactvet.fetchOutcomes(feedback[0], feedback[1], candidates(pending), institutionIds()));
        return apply(sub, pending, outcomes, "API", 40);
    }

    /**
     * Imports NACTVET's outcome file for a submission (file channel, or when NACTVET returns results by email).
     * All rows are validated first; nothing is applied if any row is wrong.
     */
    @Transactional
    public OutcomeResult importOutcomes(Long submissionId, String csv) {
        NactvetSubmission sub = requireSubmission(submissionId);
        List<NactvetSubmissionItem> pending = requireOpen(sub);
        tz.co.msingi.cims.platform.jobs.Job.current().stage("Checking the file", 0, 10);   // b380
        Map<String, NactvetSubmissionItem> byRef = pending.stream()
                .collect(Collectors.toMap(i -> i.getApplication().getReferenceNo().toUpperCase(Locale.ROOT), Function.identity()));

        List<List<String>> rows;
        try {
            rows = Csv.parse(csv);
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("INVALID_FILE", e.getMessage());
        }
        if (rows.isEmpty()) {
            throw new BusinessRuleException("INVALID_FILE", "The file is empty");
        }
        Map<String, Integer> col = new HashMap<>();
        List<String> header = rows.get(0);
        for (int c = 0; c < header.size(); c++) {
            col.put(header.get(c).trim().toLowerCase(Locale.ROOT).replace(' ', '_'), c);
        }
        for (String required : List.of("reference", "outcome")) {
            if (!col.containsKey(required)) {
                throw new BusinessRuleException("INVALID_FILE", "Missing column '" + required + "'. Expected columns: " + OUTCOME_HEADER);
            }
        }

        List<String> errors = new ArrayList<>();
        List<Outcome> outcomes = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (int r = 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            String ref = value(row, col, "reference").toUpperCase(Locale.ROOT);
            String outcome = value(row, col, "outcome").toUpperCase(Locale.ROOT);
            String reason = value(row, col, "reason");
            String vno = value(row, col, "verification_no");
            String multiple = value(row, col, "multiple_admission").toUpperCase(Locale.ROOT);
            int line = r + 1;
            if (outcome.isEmpty() || outcome.equals("PENDING")) {
                continue; // not decided yet by NACTVET
            }
            if (!byRef.containsKey(ref)) {
                errors.add("Row " + line + ": " + (ref.isEmpty() ? "reference is missing" : ref + " is not awaiting an outcome in this batch"));
                continue;
            }
            if (!seen.add(ref)) {
                errors.add("Row " + line + ": " + ref + " appears more than once");
                continue;
            }
            NactvetGateway.Result result;
            try {
                result = NactvetGateway.Result.valueOf(outcome);
            } catch (IllegalArgumentException e) {
                errors.add("Row " + line + ": outcome must be VERIFIED, QUERIED or REJECTED");
                continue;
            }
            if (result == NactvetGateway.Result.VERIFIED && vno.isEmpty()) {
                errors.add("Row " + line + ": verification_no is required for VERIFIED");
                continue;
            }
            if (result != NactvetGateway.Result.VERIFIED && reason.isEmpty()) {
                errors.add("Row " + line + ": reason is required for " + result);
                continue;
            }
            if (reason.length() > 300 || vno.length() > 40) {
                errors.add("Row " + line + ": reason (300) or verification_no (40) is too long");
                continue;
            }
            outcomes.add(new Outcome(byRef.get(ref).getApplication().getReferenceNo(), result, emptyToNull(reason),
                    emptyToNull(vno), Set.of("YES", "Y", "TRUE", "1").contains(multiple)));
        }
        if (!errors.isEmpty()) {
            String shown = String.join("; ", errors.subList(0, Math.min(10, errors.size())));
            throw new BusinessRuleException("INVALID_FILE", errors.size() + " row(s) need correcting: " + shown
                    + (errors.size() > 10 ? "; …" : ""));
        }
        if (outcomes.isEmpty()) {
            throw new BusinessRuleException("INVALID_FILE", "The file contains no outcomes");
        }
        return apply(sub, pending, outcomes, "FILE", 10);
    }

    /**
     * Withdraws a batch NACTVET has answered for none of its applicants (b91), e.g. to send them by the other method. The
     * applicants go back to Ready to submit; the batch stays as history, marked withdrawn. CIMS cannot take back what NACTVET
     * already received: an API upload, or a file already uploaded on NACTVET's site, has to be removed there too.
     */
    @Transactional
    public SubmissionView withdraw(Long submissionId, String reason) {
        NactvetSubmission sub = requireSubmission(submissionId);
        if (sub.getStatus() != NactvetSubmission.Status.SUBMITTED) {
            throw new BusinessRuleException("NOT_PENDING", sub.getStatus() == NactvetSubmission.Status.WITHDRAWN
                    ? "This batch is already withdrawn" : "NACTVET has answered for every applicant in this batch, so it cannot be withdrawn");
        }
        List<NactvetSubmissionItem> all = items.findBySubmissionIdOrderByIdAsc(submissionId);
        long answered = all.stream().filter(i -> i.getOutcome() != NactvetSubmissionItem.Outcome.PENDING).count();
        if (answered > 0) {
            throw new BusinessRuleException("PARTLY_ANSWERED", "NACTVET has already answered for " + answered
                    + " applicant(s) in this batch, so it cannot be withdrawn. Record the remaining outcomes instead.");
        }
        OffsetDateTime now = OffsetDateTime.now();
        for (NactvetSubmissionItem i : all) {
            i.setOutcome(NactvetSubmissionItem.Outcome.WITHDRAWN);
            i.setOutcomeAt(now);
            Application app = i.getApplication();
            if (app.getStatus() == Status.PENDING_VERIFICATION) {
                app.setStatus(Status.SELECTED);
            }
        }
        sub.setStatus(NactvetSubmission.Status.WITHDRAWN);
        sub.setWithdrawnAt(now);
        sub.setWithdrawnByName(CurrentUser.name());
        sub.setWithdrawReason(reason.trim());
        items.flush();
        audit.record("NACTVET_SUBMISSION_WITHDRAWN", "NactvetSubmission", sub.getId(), Map.of("batchNo", sub.getBatchNo(),
                "channel", sub.getChannel().name(), "applicants", all.size(), "reason", reason.trim()));
        return submissionView(sub);
    }

    /** Records how a NACTVET query was resolved; the applicant goes back to the next submission (BP-04 step 3). */
    @Transactional
    public ApplicantRow resolveQuery(Long applicationId, String remarks) {
        Application app = applications.findById(applicationId).orElseThrow(() -> new NotFoundException("Application", applicationId));
        if (app.getStatus() != Status.QUERIED) {
            throw new BusinessRuleException("NOT_QUERIED", "Only applicants queried by NACTVET can be resolved");
        }
        app.setStatus(Status.SELECTED);
        app.setVerificationRemarks(remarks.trim());
        audit.record("NACTVET_QUERY_RESOLVED", "Application", applicationId,
                Map.of("query", String.valueOf(app.getVerificationReason()), "remarks", remarks.trim()));
        return row(app, indexNumbers(List.of(app)).get(app.getApplicant().getId()), OffsetDateTime.now(), null);
    }

    // ------------------------------------------------------------------ files

    /**
     * The submission in NACTVET's applicant upload template (the heading and particulars NACTVET's upload API takes), with
     * CIMS's application reference first so NACTVET's outcomes can be matched back. Downloads are audited: personal data
     * leaves the system.
     */
    @Transactional
    public String submissionFile(Long submissionId) {
        NactvetSubmission sub = requireSubmission(submissionId);
        List<Object> header = new ArrayList<>(List.of("S/N", "Application Ref", "Institution", "intake", "programme_id",
                "programme_name", "application_year", "level", "payment_reference_number"));
        header.addAll(NactvetTemplate.FIELDS);
        StringBuilder sb = new StringBuilder(Csv.line(header.toArray()));
        String institution = currentTenant().getNactvetRegNo();
        String year = applicationYear(sub.getWindow());
        String intake = nactvetIntake(sub.getWindow());
        int n = 0;
        List<NactvetSubmissionItem> all = items.findBySubmissionIdOrderByIdAsc(submissionId);
        List<Candidate> cs = candidates(all);
        for (int k = 0; k < all.size(); k++) {
            NactvetSubmissionItem i = all.get(k);
            Candidate c = cs.get(k);
            List<Object> row = new ArrayList<>(List.of(++n, c.applicationRef(), nz(institution), intake, nz(i.getProgrammeCode()),
                    nz(c.programmeName()), year, String.valueOf(c.awardLevel()), nz(sub.getPaymentReference())));
            row.addAll(NactvetTemplate.row(c));
            sb.append(Csv.line(row.toArray()));
        }
        audit.record("NACTVET_FILE_DOWNLOADED", "NactvetSubmission", sub.getId(), Map.of("batchNo", sub.getBatchNo()));
        return sb.toString();
    }

    /** Outcome template pre-filled with the applicants still awaiting an outcome, to record NACTVET's response. */
    @Transactional(readOnly = true)
    public String outcomeTemplate(Long submissionId) {
        requireSubmission(submissionId);
        StringBuilder sb = new StringBuilder(OUTCOME_HEADER).append('\n');
        for (NactvetSubmissionItem i : items.findBySubmissionIdAndOutcome(submissionId, NactvetSubmissionItem.Outcome.PENDING)) {
            sb.append(Csv.line(i.getApplication().getReferenceNo(), i.getIndexNumber(), "", "", "", ""));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ outcome handling

    private OutcomeResult apply(NactvetSubmission sub, List<NactvetSubmissionItem> pending, List<Outcome> outcomes, String source, int from) {
        Map<String, NactvetSubmissionItem> byRef = pending.stream()
                .collect(Collectors.toMap(i -> i.getApplication().getReferenceNo(), Function.identity()));
        String institution = currentTenant().getName();
        OffsetDateTime now = OffsetDateTime.now();
        int verified = 0, queried = 0, rejected = 0;
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        progressJob.stage("Recording the outcomes", from, 99);
        var progressItems = outcomes;
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (Outcome o : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            NactvetSubmissionItem item = byRef.remove(o.applicationRef());
            if (item == null) {
                continue; // unknown or already decided: outcomes are idempotent
            }
            Application app = item.getApplication();
            item.setOutcomeAt(now);
            item.setReason(o.reason());
            switch (o.result()) {
                case VERIFIED -> {
                    item.setOutcome(NactvetSubmissionItem.Outcome.VERIFIED);
                    item.setVerificationNo(o.verificationNo());
                    item.setMultipleAdmission(o.multipleAdmission());
                    offers.issue(app, o.verificationNo(), o.multipleAdmission(), institution);
                    verified++;
                }
                case QUERIED -> {
                    item.setOutcome(NactvetSubmissionItem.Outcome.QUERIED);
                    app.setStatus(Status.QUERIED);
                    app.setVerificationReason(o.reason());
                    queried++;
                }
                case REJECTED -> {
                    item.setOutcome(NactvetSubmissionItem.Outcome.REJECTED);
                    app.setStatus(Status.NACTVET_REJECTED);
                    app.setVerificationReason(o.reason());
                    if (!offers.alreadyStudent(app)) messaging.event("NACTVET_NOT_VERIFIED", app.getApplicant().getPhone(), Map.of("programme", programmeName(app),
                            "institution", institution, "reason", o.reason() == null ? "" : o.reason()));
                    rejected++;
                }
            }
        }
        sub.setLastOutcomeAt(now);
        if (byRef.isEmpty()) {
            sub.setStatus(NactvetSubmission.Status.COMPLETED);
            sub.setCompletedAt(now);
        }
        int applied = verified + queried + rejected;
        audit.record("NACTVET_OUTCOMES_RECORDED", "NactvetSubmission", sub.getId(), Map.of("source", source,
                "verified", verified, "queried", queried, "rejected", rejected, "stillPending", byRef.size()));
        items.flush();
        return new OutcomeResult(applied, verified, queried, rejected, byRef.size(), submissionView(sub));
    }

    // ------------------------------------------------------------------ pre-validation

    /** Problems NACTVET would query or reject, so they are fixed before submission. */
    List<String> issues(Application a, Map<Long, String> index, Tenant tenant, Map<Long, Verified> done) {
        List<String> out = new ArrayList<>();
        Verified v = done.get(a.getId());
        if (v != null) out.add(ALREADY_PREFIX + (v.svid() == null ? "" : " (SVID " + v.svid() + ")")
                + ": take NACTVET's verification instead of submitting again, which would be paid for twice");
        Applicant ap = a.getApplicant();
        if (index.get(ap.getId()) == null) out.add("No verified CSEE index number");
        if (blank(ap.getFirstName()) || blank(ap.getSurname())) out.add("Name incomplete");
        if (ap.getSex() == null) out.add("Sex not stated");
        if (ap.getDateOfBirth() == null) out.add("Date of birth missing");
        if (blank(ap.getNationality())) out.add("Nationality missing");
        List<String> missing = ApplicantContactsService.missingContacts(ap);
        if (!missing.isEmpty()) out.add(MISSING_PREFIX + String.join(", ", missing));
        if (a.getSelectedWindowProgramme() == null) {
            out.add("No selected programme");
        } else if (nactvetId(a.getSelectedWindowProgramme().getProgramme()) == null) {
            out.add("Programme " + a.getSelectedWindowProgramme().getProgramme().label() + " has no NACTVET programme ID");
        }
        if (blank(tenant.getNactvetRegNo())) out.add("Institution NACTVET registration number not set");
        // b107: selected by another body with the eligibility check: only eligible ones go to NACTVET
        if ("PENDING".equals(a.getEligibilityCheck())) out.add("Eligibility being checked (NECTA, NACTVET, entry requirements)");
        else if ("NOT_ELIGIBLE".equals(a.getEligibilityCheck())) {
            out.add("Not eligible: " + (blank(a.getEligibilityReasons()) ? "see Selected by other bodies" : a.getEligibilityReasons()));
        }
        return out;
    }

    /** Applicants whose particulars may still be corrected (b267): waiting for NACTVET, queried or not verified. */
    static final Set<Status> CORRECTABLE = Set.of(Status.SELECTED, Status.PENDING_VERIFICATION, Status.QUERIED, Status.NACTVET_REJECTED);

    /** b151: how the missing-contacts issue starts (the page offers Fill in on it). */
    static final String MISSING_PREFIX = "Missing for NACTVET: ";
    static final String ALREADY_PREFIX = "Already verified by NACTVET";
    /** b169: applicants sent to NACTVET in one upload at most; a programme with more goes up in parts. */
    static final int UPLOAD_PART = 20;

    /** An applicant NACTVET has already verified and approved for this window's year and intake (from Pull from NACTVET). */
    record Verified(String svid, boolean multiple) {
    }

    /**
     * b168: selected applicants whose verification NACTVET already gives as 'Verified and Approved' for the window's year and intake
     * in the results read from NACTVET (verifiedresultsall, linked to the applicant by Form Four index, names and date of birth).
     * They were verified by another route (NOAS, an earlier upload): sending them again would be charged and could read as a
     * second admission.
     */
    private Map<Long, Verified> verifiedAtNactvet(AdmissionWindow w, List<Application> apps) {
        if (apps.isEmpty()) return Map.of();
        String ids = apps.stream().map(a -> String.valueOf(a.getId())).collect(Collectors.joining(","));
        String intake = nactvetIntake(w).substring(0, 3);
        Map<Long, Verified> out = new HashMap<>();
        jdbc.query("select ap.id, v.verification_id, v.multiple_selection from applications ap join nactvet_verified_applicants v"
                + " on v.outcome = 'VERIFIED' and v.academic_year = ? and upper(left(v.intake, 3)) = ?"
                + " and (v.application_id = ap.id or v.applicant_id = ap.applicant_id)"
                + " where ap.id in (" + ids + ") order by v.last_seen_at desc nulls last", rs -> {
            long id = rs.getLong(1);
            if (out.containsKey(id)) return;
            String m = rs.getString(3);
            out.put(id, new Verified(blank(rs.getString(2)) ? null : rs.getString(2).trim(),
                    m != null && m.trim().toLowerCase(Locale.ROOT).matches("yes|y|true|1|multiple.*")));
        }, applicationYear(w), intake);
        return out;
    }

    /**
     * b168: takes NACTVET's verification for the selected applicants it has already verified and approved: each is verified with its
     * SVID and offered a place, as if the outcome had come back from a submission, without sending (or paying for) them again.
     */
    @Transactional
    public int takeNactvetVerification(Long windowId) {
        AdmissionWindow window = requireWindow(windowId);
        List<Application> selected = applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Status.SELECTED));
        Map<Long, Verified> done = verifiedAtNactvet(window, selected);
        if (done.isEmpty()) throw new BusinessRuleException("NONE_VERIFIED", "NACTVET has verified none of the applicants waiting to be submitted");
        String institution = currentTenant().getName();
        int n = 0;
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        progressJob.stage("Taking NACTVET's verification", 0, 99);
        var progressItems = selected;
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (Application a : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            Verified v = done.get(a.getId());
            if (v == null) continue;
            if ("NOT_ELIGIBLE".equals(a.getEligibilityCheck())) {
                // b170: NACTVET's verification settles what CIMS's own eligibility check had found
                a.setEligibilityCheck("ELIGIBLE");
                String why = "Verified and approved by NACTVET" + (v.svid() == null ? "" : " (SVID " + v.svid() + ")")
                        + "; CIMS had found: " + (a.getEligibilityReasons() == null ? "-" : a.getEligibilityReasons());
                a.setEligibilityReasons(why.length() > 2000 ? why.substring(0, 2000) : why);
                a.setEligibilityCheckedAt(OffsetDateTime.now());
                a.setEligibilityCheckedBy("NACTVET");
            }
            offers.issue(a, v.svid(), v.multiple(), institution);
            n++;
        }
        audit.record("NACTVET_VERIFICATION_TAKEN", "AdmissionWindow", windowId, Map.of("applicants", n));
        return n;
    }

    /** b269: what NACTVET's lists (Pull, verifiedresultsall) already decide for the applicants this window sent and still waits for. */
    public record ListOutcomes(int verified, int queried, int rejected, int stillWaiting, int waiting, int alreadyStudents) {
    }

    /** One waiting applicant and NACTVET's decision for them in the lists. */
    private record ListOutcome(Long itemId, Long submissionId, NactvetGateway.Outcome outcome) {
    }

    private List<ListOutcome> listOutcomes(AdmissionWindow w) {
        Map<Long, ListOutcome> out = new LinkedHashMap<>();
        jdbc.query("""
                select i.id, i.submission_id, a.reference_no, v.outcome, v.verification_id, v.multiple_selection,
                       nullif(concat_ws(' · ', nullif(v.eligibility, ''), nullif(v.verification_status, ''), nullif(v.remarks, '')), '') as reason
                from nactvet_submission_items i
                join nactvet_submissions s on s.id = i.submission_id
                join applications a on a.id = i.application_id
                join nactvet_verified_applicants v on v.outcome <> 'PENDING' and v.academic_year = ? and upper(left(v.intake, 3)) = ?
                     and (v.application_id = a.id or v.applicant_id = a.applicant_id)
                where s.window_id = ? and s.status <> 'WITHDRAWN' and i.outcome = 'PENDING'
                order by i.id, v.changed_at desc""", rs -> {
            long item = rs.getLong(1);
            if (out.containsKey(item)) return;
            NactvetGateway.Result r = switch (rs.getString(4)) {
                case "VERIFIED" -> NactvetGateway.Result.VERIFIED;
                case "QUERIED" -> NactvetGateway.Result.QUERIED;
                default -> NactvetGateway.Result.REJECTED;
            };
            String svid = blank(rs.getString(5)) ? null : rs.getString(5).trim();
            if (r == NactvetGateway.Result.VERIFIED && svid == null) return;   // NACTVET gave no SVID yet: it stays waiting
            String m = rs.getString(6);
            String reason = rs.getString(7);
            if (r != NactvetGateway.Result.VERIFIED && blank(reason)) reason = r == NactvetGateway.Result.QUERIED ? "Queried by NACTVET" : "Not approved by NACTVET";
            out.put(item, new ListOutcome(item, rs.getLong(2), new NactvetGateway.Outcome(rs.getString(3), r, r == NactvetGateway.Result.VERIFIED ? null : reason, svid,
                    r == NactvetGateway.Result.VERIFIED && m != null && m.trim().toLowerCase(Locale.ROOT).matches("yes|y|true|1|multiple.*"))));
        }, applicationYear(w), nactvetIntake(w).substring(0, 3), w.getId());
        return new ArrayList<>(out.values());
    }

    private int waitingInWindow(Long windowId) {
        Integer n = jdbc.queryForObject("""
                select count(*) from nactvet_submission_items i join nactvet_submissions s on s.id = i.submission_id
                where s.window_id = ? and s.status <> 'WITHDRAWN' and i.outcome = 'PENDING'""", Integer.class, windowId);
        return n == null ? 0 : n;
    }

    /** b269: how many of the applicants still waiting for NACTVET its lists already decide, before they are recorded. */
    @Transactional(readOnly = true)
    public ListOutcomes listOutcomesPreview(Long windowId) {
        AdmissionWindow w = requireWindow(windowId);
        List<ListOutcome> found = listOutcomes(w);
        int waiting = waitingInWindow(windowId);
        long v = found.stream().filter(x -> x.outcome().result() == NactvetGateway.Result.VERIFIED).count();
        long q = found.stream().filter(x -> x.outcome().result() == NactvetGateway.Result.QUERIED).count();
        long r = found.stream().filter(x -> x.outcome().result() == NactvetGateway.Result.REJECTED).count();
        // b271: those already students here are recorded without a message
        Integer students = found.isEmpty() ? 0 : jdbc.queryForObject("select count(*) from nactvet_submission_items i join applications a on a.id = i.application_id"
                + " join students st on st.applicant_id = a.applicant_id where i.id in (" + found.stream().map(x -> String.valueOf(x.itemId()))
                .collect(Collectors.joining(",")) + ")", Integer.class);
        return new ListOutcomes((int) v, (int) q, (int) r, waiting - found.size(), waiting, students == null ? 0 : students);
    }

    /**
     * b269: records NACTVET's decisions for the applicants this window sent and still waits for, from NACTVET's lists as last pulled
     * (NACTVET verification › Pull) instead of reading its whole feedback again. Each is handled as an outcome from a submission: the
     * verified are offered a place (and told by SMS), the queried and the not verified are marked with NACTVET's reason (the not
     * verified told by SMS). Those NACTVET has not decided stay waiting.
     */
    @Transactional
    public ListOutcomes takeListOutcomes(Long windowId) {
        AdmissionWindow w = requireWindow(windowId);
        List<ListOutcome> found = listOutcomes(w);
        if (found.isEmpty()) {
            throw new BusinessRuleException("NO_LIST_OUTCOMES", "NACTVET's lists decide none of the applicants still waiting: pull the latest results first");
        }
        Map<Long, List<NactvetGateway.Outcome>> bySubmission = new LinkedHashMap<>();
        found.forEach(x -> bySubmission.computeIfAbsent(x.submissionId(), k -> new ArrayList<>()).add(x.outcome()));
        int v = 0, q = 0, r = 0;
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        progressJob.stage("Recording NACTVET's decisions", 0, 99);
        var progressItems = bySubmission.entrySet();
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (var e : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            NactvetSubmission sub = requireSubmission(e.getKey());
            List<NactvetSubmissionItem> pending = items.findBySubmissionIdAndOutcome(sub.getId(), NactvetSubmissionItem.Outcome.PENDING);
            OutcomeResult res = apply(sub, pending, e.getValue(), "NACTVET_LIST", 0);
            v += res.verified();
            q += res.queried();
            r += res.rejected();
        }
        audit.record("NACTVET_LIST_OUTCOMES_TAKEN", "AdmissionWindow", windowId, Map.of("verified", v, "queried", q, "rejected", r));
        return new ListOutcomes(v, q, r, waitingInWindow(windowId), v + q + r + waitingInWindow(windowId), 0);
    }

    Application requireApplication(Long applicationId) {
        return applications.findById(applicationId).orElseThrow(() -> new NotFoundException("Application", applicationId));
    }

    /** NACTVET's programme id in full (as NOAS sends it), or null when CIMS does not know it whole. */
    String nactvetId(tz.co.msingi.cims.academic.domain.Programme p) {
        if (p == null) return null;
        return curricula.nactvetIdOf(p).map(String::trim).filter(x -> !x.isEmpty()).orElseGet(() -> {
            // a code under 30 characters was not cut short, so it can be the whole id; one of 30 may be cut, so it is not sent
            String code = p.getNactvetCode() == null ? "" : p.getNactvetCode().trim();
            return !code.isEmpty() && code.length() < 30 ? code : null;
        });
    }

    /** The college's own ids at NACTVET (institution id, registration code, key): feedback rows of other institutions are left out. */
    private Set<String> institutionIds() {
        Set<String> ids = new java.util.HashSet<>();
        for (Map<String, Object> r : jdbc.queryForList("select nactvet_id, code, nactvet_key from nactvet_institutions where tenant_id = cims_current_tenant()")) {
            r.values().forEach(v -> { if (v != null && !v.toString().isBlank()) ids.add(v.toString().trim()); });
        }
        return ids;
    }

    /** (b138) The college's institution id at NACTVET for the upload heading: only when it has exactly one, otherwise empty. */
    String nactvetInstitutionId() {
        List<String> ids = jdbc.queryForList("select distinct trim(nactvet_id) from nactvet_institutions where tenant_id = cims_current_tenant()"
                + " and nactvet_id is not null and trim(nactvet_id) <> ''", String.class);
        return ids.size() == 1 ? ids.get(0) : null;
    }

    /** Every qualification of the applicants, per applicant. */
    Map<Long, List<ApplicantQualification>> qualificationsOf(List<Application> apps) {
        if (apps.isEmpty()) return Map.of();
        return qualifications.findByApplicantIdIn(apps.stream().map(a -> a.getApplicant().getId()).distinct().toList()).stream()
                .collect(Collectors.groupingBy(q -> q.getApplicant().getId()));
    }

    /** The CSEE sitting used for NACTVET, per applicant: the latest verified one. */
    static Map<Long, ApplicantQualification> csee(Map<Long, List<ApplicantQualification>> quals) {
        Map<Long, ApplicantQualification> out = new HashMap<>();
        quals.forEach((applicantId, list) -> latest(list, ApplicantQualification.Type.CSEE, null, true)
                .ifPresent(q -> out.put(applicantId, q)));
        return out;
    }

    private Map<Long, String> indexNumbers(List<Application> apps) {
        Map<Long, String> out = new HashMap<>();
        csee(qualificationsOf(apps)).forEach((applicantId, q) -> out.put(applicantId, NactvetTemplate.withYear(q.getIndexNumber(), year(q))));
        return out;
    }

    /** The latest qualification of a type (and NTA level) with an index or registration number; verified ones first. */
    private static java.util.Optional<ApplicantQualification> latest(List<ApplicantQualification> list, ApplicantQualification.Type type,
                                                                     Integer level, boolean verifiedOnly) {
        Comparator<ApplicantQualification> order = Comparator
                .comparing((ApplicantQualification q) -> q.isVerified())
                .thenComparing(q -> q.getExamYear() == null ? 0 : (int) q.getExamYear());
        return list.stream()
                .filter(q -> q.getType() == type && !blank(q.getIndexNumber()) && (!verifiedOnly || q.isVerified()))
                .filter(q -> level == null || (q.getAwardLevel() != null && q.getAwardLevel().intValue() == level))
                .max(order);
    }

    // ------------------------------------------------------------------ helpers

    static Candidate candidate(Application a, ApplicantQualification q, String indexNumber, String remarks,
                                       List<ApplicantQualification> quals, String programmeId) {
        Applicant ap = a.getApplicant();
        var p = a.getSelectedWindowProgramme().getProgramme();
        Integer year = q == null || q.getExamYear() == null ? null : (int) q.getExamYear();
        return new Candidate(a.getReferenceNo(), indexNumber, year, ap.getFirstName(), ap.getMiddleName(), ap.getSurname(),
                ap.getSex(), ap.getDateOfBirth(), ap.getNationality(), ap.getPhone(), programmeId != null ? programmeId : p.getNactvetCode(), p.getName(),
                p.getAwardLevel(), remarks, background(ap, quals == null ? List.of() : quals));
    }

    /** The rest of NACTVET's particulars: impairment, the latest ACSEE and NTA 4/5 awards, contacts and next of kin. */
    private static NactvetGateway.Background background(Applicant ap, List<ApplicantQualification> quals) {
        var acsee = latest(quals, ApplicantQualification.Type.ACSEE, null, false);
        var nta4 = latest(quals, ApplicantQualification.Type.NTA, 4, false);
        var nta5 = latest(quals, ApplicantQualification.Type.NTA, 5, false);
        var form4 = latest(quals, ApplicantQualification.Type.CSEE, null, true);
        Map<String, NactvetGateway.Sitting> teaching = new LinkedHashMap<>();
        // CIMS's teacher examinations by NACTVET's names; CIMS keeps no DPPEE or SDPEESM, so those go empty
        latest(quals, ApplicantQualification.Type.DSEE, null, false).ifPresent(q -> teaching.put("DSEE", sitting(q)));
        latest(quals, ApplicantQualification.Type.GATCE, null, false).ifPresent(q -> teaching.put("GATCE", sitting(q)));
        latest(quals, ApplicantQualification.Type.GATSCEE, null, false).ifPresent(q -> teaching.put("GATSCCE", sitting(q)));
        return new NactvetGateway.Background(ap.getDisability(),
                acsee.map(ApplicantQualification::getIndexNumber).orElse(null), acsee.map(VerificationService::year).orElse(null),
                nta4.map(ApplicantQualification::getIndexNumber).orElse(null), nta4.map(VerificationService::year).orElse(null),
                nta5.map(ApplicantQualification::getIndexNumber).orElse(null), nta5.map(VerificationService::year).orElse(null),
                ap.getEmail(), ap.getPostalAddress(), ap.getRegion(), ap.getDistrict(),
                // b154: the next of kin's email is optional; one that is not an email address (a name) is sent empty
                ap.getNextOfKinName(), ap.getNextOfKinAddress(), ApplicantContactsService.isEmail(ap.getNextOfKinEmail()) ? ap.getNextOfKinEmail().trim() : null, ap.getNextOfKinPhone(),
                ap.getNextOfKinRegion(), ap.getNextOfKinRelation(),
                others(quals, ApplicantQualification.Type.CSEE, form4.orElse(null)), others(quals, ApplicantQualification.Type.ACSEE, acsee.orElse(null)),
                teaching);
    }

    /** (b138) The applicant's other sittings of an examination (not the one sent as the main index number), oldest first. */
    private static List<NactvetGateway.Sitting> others(List<ApplicantQualification> quals, ApplicantQualification.Type type, ApplicantQualification main) {
        String mainIndex = main == null ? "" : main.getIndexNumber().trim();
        Set<String> seen = new java.util.HashSet<>();
        return quals.stream()
                .filter(q -> q.getType() == type && !blank(q.getIndexNumber()) && !q.getIndexNumber().trim().equalsIgnoreCase(mainIndex))
                .sorted(Comparator.comparing((ApplicantQualification q) -> q.getExamYear() == null ? 0 : (int) q.getExamYear()))
                .filter(q -> seen.add(q.getIndexNumber().trim().toUpperCase(java.util.Locale.ROOT)))
                .map(VerificationService::sitting).toList();
    }

    private static NactvetGateway.Sitting sitting(ApplicantQualification q) {
        return new NactvetGateway.Sitting(q.getIndexNumber().trim(), year(q));
    }

    static Integer year(ApplicantQualification q) {
        return q.getExamYear() == null ? null : (int) q.getExamYear();
    }

    /** Candidates for submitted items, as they were sent (index number and remarks from the item). */
    private List<Candidate> candidates(List<NactvetSubmissionItem> list) {
        Map<Long, List<ApplicantQualification>> quals = qualificationsOf(list.stream().map(NactvetSubmissionItem::getApplication).toList());
        Map<Long, ApplicantQualification> q = csee(quals);
        return list.stream().map(i -> {
            Long applicantId = i.getApplication().getApplicant().getId();
            return candidate(i.getApplication(), q.get(applicantId), i.getIndexNumber(), i.getRemarks(), quals.get(applicantId),
                    nactvetId(i.getWindowProgramme() != null ? i.getWindowProgramme().getProgramme() : i.getApplication().getSelectedWindowProgramme().getProgramme()));
        }).toList();
    }

    /**
     * NACTVET's intake, as NOAS names it: MARCH or SEPTEMBER, from the intake's name, otherwise its starting month
     * (July to December is the September intake).
     */
    static String nactvetIntake(AdmissionWindow w) {
        var intake = w.getIntake();
        String name = (intake.getName() == null ? "" : intake.getName()) + " " + (intake.getCode() == null ? "" : intake.getCode());
        name = name.toUpperCase(Locale.ROOT);
        if (name.contains("MAR")) return "MARCH";
        if (name.contains("SEP")) return "SEPTEMBER";
        return intake.getStartMonth() >= 7 ? "SEPTEMBER" : "MARCH";
    }

    /** The calendar year the intake starts in: the academic year's first year, or the next one for a month before it starts. */
    static String applicationYear(AdmissionWindow w) {
        var start = w.getAcademicYear().getStartDate();
        int month = w.getIntake().getStartMonth();
        return String.valueOf(month > 0 && month < start.getMonthValue() ? start.getYear() + 1 : start.getYear());
    }

    /** The application year and intake whose NACTVET feedback holds a batch's outcomes. */
    private static String[] feedbackKey(NactvetSubmission sub) {
        String ref = sub.getExternalRef() == null ? "" : sub.getExternalRef();
        int slash = ref.indexOf('/');
        if (slash > 0 && ref.substring(0, slash).matches("\\d{4}")) {
            return new String[]{ref.substring(0, slash), ref.substring(slash + 1)};
        }
        // a batch from before uploads by programme: read the window's year and intake
        return new String[]{applicationYear(sub.getWindow()), nactvetIntake(sub.getWindow())};
    }

    private static SubmissionView withNotSent(SubmissionView v, List<String> notSent) {
        return new SubmissionView(v.id(), v.batchNo(), v.channel(), v.status(), v.externalRef(), v.submittedAt(), v.submittedByName(),
                v.lastOutcomeAt(), v.completedAt(), v.total(), v.pending(), v.verified(), v.queried(), v.rejected(),
                v.paymentReference(), List.copyOf(notSent), v.withdrawnAt(), v.withdrawnByName(), v.withdrawReason());
    }

    private List<NactvetSubmissionItem> requireOpen(NactvetSubmission sub) {
        if (sub.getStatus() == NactvetSubmission.Status.WITHDRAWN) {
            throw new BusinessRuleException("SUBMISSION_WITHDRAWN", "This batch was withdrawn; its applicants were sent back to Ready to submit");
        }
        List<NactvetSubmissionItem> pending = items.findBySubmissionIdAndOutcome(sub.getId(), NactvetSubmissionItem.Outcome.PENDING);
        if (pending.isEmpty()) {
            throw new BusinessRuleException("SUBMISSION_COMPLETE", "NACTVET has already returned an outcome for every applicant in this batch");
        }
        return pending;
    }

    private List<SubmissionView> submissionViews(Long windowId) {
        Map<Long, Map<NactvetSubmissionItem.Outcome, Long>> counts = new HashMap<>();
        for (Object[] r : items.outcomeCounts(windowId)) {
            counts.computeIfAbsent((Long) r[0], k -> new java.util.EnumMap<>(NactvetSubmissionItem.Outcome.class))
                    .put((NactvetSubmissionItem.Outcome) r[1], ((Number) r[2]).longValue());
        }
        return submissions.findByWindowIdOrderByBatchNoDesc(windowId).stream()
                .map(s -> view(s, counts.getOrDefault(s.getId(), Map.of()))).toList();
    }

    private SubmissionView submissionView(NactvetSubmission s) {
        Map<NactvetSubmissionItem.Outcome, Long> c = items.findBySubmissionIdOrderByIdAsc(s.getId()).stream()
                .collect(Collectors.groupingBy(NactvetSubmissionItem::getOutcome, Collectors.counting()));
        return view(s, c);
    }

    private static SubmissionView view(NactvetSubmission s, Map<NactvetSubmissionItem.Outcome, Long> c) {
        long total = c.values().stream().mapToLong(Long::longValue).sum();
        return new SubmissionView(s.getId(), s.getBatchNo(), s.getChannel().name(), s.getStatus().name(), s.getExternalRef(),
                s.getSubmittedAt(), s.getSubmittedByName(), s.getLastOutcomeAt(), s.getCompletedAt(), total,
                c.getOrDefault(NactvetSubmissionItem.Outcome.PENDING, 0L), c.getOrDefault(NactvetSubmissionItem.Outcome.VERIFIED, 0L),
                c.getOrDefault(NactvetSubmissionItem.Outcome.QUERIED, 0L), c.getOrDefault(NactvetSubmissionItem.Outcome.REJECTED, 0L),
                s.getPaymentReference(), null, s.getWithdrawnAt(), s.getWithdrawnByName(), s.getWithdrawReason());
    }

    private static ApplicantRow row(Application a, String indexNumber, OffsetDateTime now, AdmissionLetter letter) {
        Applicant ap = a.getApplicant();
        boolean expired = a.getStatus() == Status.OFFERED && a.getOfferExpiresAt() != null && !now.isBefore(a.getOfferExpiresAt());
        return new ApplicantRow(a.getId(), a.getReferenceNo(), ap.fullName(), ap.getPhone(), ap.getSex(), programmeName(a),
                a.getStatus().name(), indexNumber, a.getNactvetVerificationNo(), a.isMultipleAdmission(), a.getVerificationReason(),
                a.getVerificationRemarks(), a.getVerifiedAt(), a.getOfferExpiresAt(), a.getOfferRespondedAt(),
                a.getOfferDeclineReason(), expired, letter == null ? null : letter.getLetterNo(),
                letter == null ? null : (int) letter.getEdition(), letter == null ? null : letter.getIssuedAt(), a.getProvisionallyAcceptedAt(),
                a.getOfferAnsweredByName(), a.getOfferAnsweredHow(), a.getOfferAnsweredNote());
    }

    static String programmeName(Application a) {
        return a.getSelectedWindowProgramme() == null ? null : a.getSelectedWindowProgramme().getProgramme().getName();
    }

    AdmissionWindow requireWindow(Long id) {
        return windows.findById(id).orElseThrow(() -> new NotFoundException("Admission window", id));
    }

    private NactvetSubmission requireSubmission(Long id) {
        return submissions.findById(id).orElseThrow(() -> new NotFoundException("NACTVET submission", id));
    }

    Tenant currentTenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private static String value(List<String> row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return i == null || i >= row.size() ? "" : row.get(i).trim();
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

}
