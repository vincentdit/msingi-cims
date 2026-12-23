package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantQualificationRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicantRepository;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.service.AdmissionDtos.NectaFetchRequest;
import tz.co.msingi.cims.admission.service.AdmissionDtos.PriorAwardRequest;
import tz.co.msingi.cims.admission.service.AdmissionDtos.ProfileRequest;
import tz.co.msingi.cims.admission.service.AdmissionDtos.ProfileView;
import tz.co.msingi.cims.admission.service.AdmissionDtos.QualificationView;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.integration.necta.NectaClient;
import tz.co.msingi.cims.integration.nactvet.NactvetAwardClient;
import tz.co.msingi.cims.admission.service.AdmissionDtos.NtaAwardRequest;
import tz.co.msingi.cims.admission.service.AdmissionDtos.OtherAwardRequest;
import tz.co.msingi.cims.reference.Address;
import tz.co.msingi.cims.reference.GeographyService;
import tz.co.msingi.cims.reference.PrimarySchoolDirectory;
import tz.co.msingi.cims.reference.ProfileOptions;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Applicant profile and qualifications (NECTA results, prior NTA/NVA awards). */
@Service
@RequiredArgsConstructor
public class ApplicantProfileService {

    private final ApplicantRepository applicants;
    private final ApplicantQualificationRepository qualifications;
    private final ApplicationRepository applications;
    private final NectaClient necta;
    private final NactvetAwardClient nactvetAwards;
    private final GeographyService geo;
    private final ApplicationEditGuard editGuard;
    private final tz.co.msingi.cims.admission.eligibility.EligibilityEngine engine;
    private final PrimarySchoolDirectory primarySchools;
    private final AuditService audit;

    /** b349: the applicant opened the bell: everything sent until now is read. */
    @Transactional
    public java.util.Map<String, Object> noticesRead() {
        Applicant a = currentApplicant();
        a.setNoticesReadAt(OffsetDateTime.now());
        applicants.save(a);
        return java.util.Map.of("unread", 0);
    }

    @Transactional(readOnly = true)
    public Applicant currentApplicant() {
        return applicants.findByUserId(CurrentUser.requireId())
                .orElseThrow(() -> new NotFoundException("Applicant profile not found for this account"));
    }

    /** The signed-in account's applicant record, if it has one (a student brought in by Data import has none). */
    @Transactional(readOnly = true)
    public java.util.Optional<Applicant> currentApplicantIfAny() {
        return applicants.findByUserId(CurrentUser.requireId());
    }

    @Transactional(readOnly = true)
    public ProfileView myProfile() {
        return ProfileView.of(currentApplicant());
    }

    @Transactional
    public ProfileView updateProfile(ProfileRequest req) {
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        if (!a.isNamesFromNecta()) { // names registered from NECTA stay as NECTA has them
            a.setFirstName(req.firstName().trim());
            a.setMiddleName(ApplicantAccountService.blankToNull(req.middleName()));
            a.setSurname(req.surname().trim());
        }
        a.setSex(req.sex());
        a.setDateOfBirth(req.dateOfBirth());
        a.setNationality(ApplicantAccountService.blankToNull(req.nationality()));
        a.setEmail(ApplicantAccountService.blankToNull(req.email()));
        Address home = Address.check(geo, "", req.region(), req.district(), req.ward(), req.street());
        Address kin = Address.check(geo, "Next of kin", req.nextOfKinRegion(), req.nextOfKinDistrict(), req.nextOfKinWard(), req.nextOfKinStreet());
        a.setDisability(Address.choice(ProfileOptions.DISABILITIES, req.disability(), a.getDisability(), "INVALID_DISABILITY", "impairment"));
        a.setNextOfKinRelation(Address.choice(ProfileOptions.RELATIONSHIPS, req.nextOfKinRelation(), a.getNextOfKinRelation(), "INVALID_RELATIONSHIP", "relationship"));
        a.setRegion(home.region());
        a.setDistrict(home.district());
        a.setWard(home.ward());
        a.setStreet(home.street());
        a.setPostalAddress(ApplicantAccountService.blankToNull(req.postalAddress()));
        a.setNextOfKinName(ApplicantAccountService.blankToNull(req.nextOfKinName()));
        a.setNextOfKinPhone(req.nextOfKinPhone() == null || req.nextOfKinPhone().isBlank() ? null : PhoneNumbers.normalise(req.nextOfKinPhone()));
        a.setNextOfKinEmail(ApplicantAccountService.blankToNull(req.nextOfKinEmail()));
        a.setNextOfKinAddress(ApplicantAccountService.blankToNull(req.nextOfKinAddress()));
        a.setNextOfKinRegion(kin.region());
        a.setNextOfKinDistrict(kin.district());
        a.setNextOfKinWard(kin.ward());
        a.setNextOfKinStreet(kin.street());
        // primary school: one from NECTA's PSLE list (by code), or typed when it is not on the list
        Optional<PrimarySchoolDirectory.School> listed = primarySchools.byCode(req.primarySchoolCode())
                .filter(x -> req.primarySchool() == null || req.primarySchool().isBlank() || x.name().equalsIgnoreCase(req.primarySchool().trim()));
        a.setPrimarySchool(listed.map(PrimarySchoolDirectory.School::name).orElse(ApplicantAccountService.blankToNull(req.primarySchool())));
        a.setPrimarySchoolCode(listed.map(PrimarySchoolDirectory.School::code).orElse(null));
        // secondary schools from NECTA results stay as NECTA has them
        if (!a.isOlevelFromNecta()) a.setOlevelSchool(upper(req.olevelSchool()));
        if (!a.isAlevelFromNecta()) a.setAlevelSchool(upper(req.alevelSchool()));
        a.getUser().setFullName(a.fullName());
        if (!submitted.isEmpty() && !a.missingProfileFields().isEmpty()) {
            throw new BusinessRuleException("PROFILE_INCOMPLETE", "Your application is submitted, so these details cannot be left empty: "
                    + String.join(", ", a.missingProfileFields()));
        }
        audit.record(submitted.isEmpty() ? "UPDATE" : "AMEND_PROFILE", "Applicant", a.getId(), null);
        amended(submitted);
        return ProfileView.of(a);
    }

    @Transactional(readOnly = true)
    public List<QualificationView> myQualifications() {
        return qualifications.findByApplicantIdOrderByIdAsc(currentApplicant().getId()).stream().map(QualificationView::of).toList();
    }

    /** Retrieves CSEE/ACSEE results, or a teacher qualification (b120), from NECTA and stores them as verified (BR-04). */
    @Transactional
    public QualificationView fetchNectaResults(NectaFetchRequest req) {
        if (!req.type().fromNecta()) {
            throw new BusinessRuleException("INVALID_TYPE", "NECTA results are Form Four (CSEE), Form Six (ACSEE) or a teacher certificate or diploma (GATCE, GATSCEE, DSEE, DTE)");
        }
        if (!req.type().nectaTeacher() && req.indexNumber().trim().toUpperCase().startsWith("E")) {
            throw new BusinessRuleException("INVALID_INDEX_NUMBER", "An index number starting with E is a teachers' college candidate's: choose the teacher certificate or diploma");
        }
        notInFuture(req.year(), "The examination year");
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        String index = req.indexNumber().trim().toUpperCase();
        if (qualifications.existsByApplicantIdAndTypeAndIndexNumber(a.getId(), req.type(), index)) {
            throw new BusinessRuleException("QUALIFICATION_EXISTS", "These results are already on your application");
        }
        NectaClient.NectaResult r = necta.fetchResults(NectaClient.ExamType.valueOf(req.type().name()), index, req.year())
                .orElseThrow(() -> new BusinessRuleException("NECTA_NOT_FOUND",
                        "No NECTA results found for " + index + " (" + req.year() + "). Check the index number and year."));
        requireSameNames(a, r);
        ApplicantQualification q = fromNecta(a, req.type(), r);
        takeSchool(a, req.type(), r);
        if (a.getPremNumber() == null && r.premNumber() != null) a.setPremNumber(r.premNumber());
        qualifications.save(q);
        audit.record("NECTA_RESULTS_ADDED", "Applicant", a.getId(), Map.of("index", index, "year", req.year()));
        requireChoicesStillOpen(a, submitted, "With this qualification");
        amended(submitted);
        return QualificationView.of(q);
    }

    /** The secondary school of the first CSEE / ACSEE results fetched from NECTA becomes the O-level / A-level school. */
    static void takeSchool(Applicant a, ApplicantQualification.Type type, NectaClient.NectaResult r) {
        if (r.centreName() == null) return;
        if (type == ApplicantQualification.Type.CSEE && !a.isOlevelFromNecta()) {
            a.setOlevelSchool(r.centreName());
            a.setOlevelFromNecta(true);
        } else if (type == ApplicantQualification.Type.ACSEE && !a.isAlevelFromNecta()) {
            a.setAlevelSchool(r.centreName());
            a.setAlevelFromNecta(true);
        }
    }

    private static String upper(String s) {
        String v = ApplicantAccountService.blankToNull(s);
        return v == null ? null : v.toUpperCase();
    }

    /** A verified qualification from NECTA's answer: Form Four, Form Six or a teacher certificate or diploma. */
    public static ApplicantQualification fromNecta(Applicant a, ApplicantQualification.Type type, NectaClient.NectaResult r) {
        ApplicantQualification q = new ApplicantQualification();
        q.setApplicant(a);
        q.setType(type);
        q.setIndexNumber(r.indexNumber());
        q.setExamYear((short) r.year());
        q.setCentreName(r.centreName());
        q.setDivision(r.division());
        q.setPoints(r.points() == null ? null : r.points().shortValue());
        if (type.nectaTeacher()) {
            // b120: Distinction, Credit or Pass with decimal points (3.8); the college is the centre
            q.setGpa(r.exactPoints());
            q.setClassAward(r.division());
            q.setAwardName(r.exam().label());
            q.setInstitution(r.centreName());
        }
        q.setCandidateName(r.candidateName());
        q.setPremNumber(r.premNumber());
        q.setSource(ApplicantQualification.Source.NECTA);
        q.verifiedAtSource();
        r.subjects().forEach(sub -> q.addSubject(sub.code(), sub.name(), sub.grade()));
        return q;
    }

    /**
     * Looks up an NTA award at NACTVET by registration number and graduation year and stores it as verified,
     * with the programme, institution, GPA, class of award and modules. As in NOAS, the award must carry the
     * applicant's first name, and second name when both have one.
     */
    @Transactional
    public QualificationView lookupNtaAward(NtaAwardRequest req) {
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        String reg = req.registrationNumber().trim().toUpperCase().replaceAll("\\s+", "").replace('-', '/');
        notInFuture(req.graduationYear(), "The year you graduated");
        java.util.regex.Matcher joined = java.util.regex.Pattern.compile("/(\\d{4})$").matcher(reg);
        if (joined.find() && req.graduationYear() < Integer.parseInt(joined.group(1))) {
            throw new BusinessRuleException("INVALID_YEAR", "The year you graduated cannot be before " + joined.group(1) + ", the year of the registration number");
        }
        if (qualifications.existsByApplicantIdAndTypeAndIndexNumber(a.getId(), ApplicantQualification.Type.NTA, reg)) {
            throw new BusinessRuleException("QUALIFICATION_EXISTS", "This NTA award is already on your application");
        }
        NactvetAwardClient.NtaAward award = nactvetAwards.fetchAward(reg, req.graduationYear())
                .orElseThrow(() -> new BusinessRuleException("NTA_AWARD_NOT_FOUND", "NACTVET has no NTA award " + reg + " for graduation in "
                        + req.graduationYear() + ". Check the registration number and the year you graduated."));
        requireSameNames(a, award);
        if (award.ntaLevel() == null) {
            throw new BusinessRuleException("NTA_LEVEL_UNKNOWN", "NACTVET did not give the NTA level of this award. Contact the Admissions Office.");
        }
        ApplicantQualification q = new ApplicantQualification();
        q.setApplicant(a);
        q.setType(ApplicantQualification.Type.NTA);
        q.setIndexNumber(reg);
        q.setExamYear(req.graduationYear().shortValue());
        q.setAwardLevel(award.ntaLevel().shortValue());
        q.setAwardName(award.programme());
        q.setInstitution(award.institution());
        q.setCentreName(award.institution());
        q.setGpa(award.gpa());
        q.setClassAward(award.classAward());
        q.setCandidateName(String.join(" ", java.util.stream.Stream.of(award.firstName(), award.middleName(), award.surname())
                .filter(x -> x != null && !x.isBlank()).toList()));
        if (q.getCandidateName().isEmpty()) q.setCandidateName(null);
        q.setSource(ApplicantQualification.Source.NACTVET);
        q.verifiedAtSource();
        award.modules().forEach(m -> q.addSubject(m.code() == null ? "" : m.code(), m.name() == null ? "" : m.name(),
                m.grade() == null ? "-" : m.grade(), m.credits() == null ? null : m.credits().shortValue()));
        qualifications.save(q);
        audit.record("NTA_AWARD_ADDED", "Applicant", a.getId(), Map.of("registrationNumber", reg, "level", award.ntaLevel()));
        requireChoicesStillOpen(a, submitted, "With this qualification");
        amended(submitted);
        return QualificationView.of(q);
    }

    /** b341: another award the Admissions Office verified, or has started checking, stays as it is. */
    static void requireUnlocked(ApplicantQualification q) {
        if (q.lockedForApplicant()) {
            throw new BusinessRuleException("AWARD_LOCKED", q.getCheckStatus() == ApplicantQualification.CheckStatus.VERIFIED
                    ? "The Admissions Office has verified this award; it can no longer be changed."
                    : "The Admissions Office is checking this award; it can no longer be changed. Contact the Admissions Office for corrections.");
        }
    }

    /** b341: the applicant corrects another award (its scans are replaced separately), until the office starts checking it. */
    @Transactional
    public QualificationView updateOtherAward(Long id, OtherAwardRequest req) {
        notInFuture(req.year(), "The year of the award");
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        ApplicantQualification q = qualifications.findById(id).filter(x -> x.getApplicant().getId().equals(a.getId()))
                .filter(x -> x.getType() == ApplicantQualification.Type.OTHER)
                .orElseThrow(() -> new NotFoundException("Qualification", id));
        requireUnlocked(q);
        String index = req.reference().trim().toUpperCase();
        if (!index.equals(q.getIndexNumber()) && qualifications.existsByApplicantIdAndTypeAndIndexNumber(a.getId(), ApplicantQualification.Type.OTHER, index)) {
            throw new BusinessRuleException("QUALIFICATION_EXISTS", "An award with this reference is already on your application");
        }
        q.setIndexNumber(index);
        q.setExamYear(req.year().shortValue());
        q.setAwardName(req.awardName().trim());
        q.setInstitution(req.institution().trim());
        q.setCentreName(req.institution().trim());
        q.setOtherLevel(req.level());
        q.setCountry(tz.co.msingi.cims.reference.Countries.match(req.country())
                .orElseThrow(() -> new BusinessRuleException("INVALID_COUNTRY", "Choose the country from the list")));
        if (q.getCheckStatus() == ApplicantQualification.CheckStatus.REJECTED) {
            // corrected after the office did not accept it: it is checked again
            q.setCheckStatus(ApplicantQualification.CheckStatus.PENDING);
            q.setVerified(false);
            q.setVerifiedAt(null);
        }
        qualifications.save(q);
        audit.record("OTHER_AWARD_CHANGED", "Applicant", a.getId(), Map.of("award", q.getAwardName(), "year", req.year()));
        amended(submitted);
        return QualificationView.of(q);
    }

    /** Another award (not NTA or NVA) declared by the applicant; the Admissions Office checks it against the certificate. */
    @Transactional
    public QualificationView addOtherAward(OtherAwardRequest req) {
        notInFuture(req.year(), "The year of the award");
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        String ref = ApplicantAccountService.blankToNull(req.reference());
        String index = ref != null ? ref.toUpperCase() : "OTH-" + Long.toString(System.nanoTime() % 2176782336L, 36).toUpperCase();
        if (qualifications.existsByApplicantIdAndTypeAndIndexNumber(a.getId(), ApplicantQualification.Type.OTHER, index)) {
            throw new BusinessRuleException("QUALIFICATION_EXISTS", "An award with this reference is already on your application");
        }
        ApplicantQualification q = new ApplicantQualification();
        q.setApplicant(a);
        q.setType(ApplicantQualification.Type.OTHER);
        q.setIndexNumber(index);
        q.setExamYear(req.year().shortValue());
        q.setAwardName(req.awardName().trim());
        q.setInstitution(req.institution().trim());
        q.setCentreName(req.institution().trim());
        q.setOtherLevel(req.level());
        q.setCountry(tz.co.msingi.cims.reference.Countries.match(req.country())
                .orElseThrow(() -> new BusinessRuleException("INVALID_COUNTRY", "Choose the country from the list")));
        q.setSource(ApplicantQualification.Source.MANUAL);
        q.setVerified(false);
        qualifications.save(q);
        audit.record("OTHER_AWARD_ADDED", "Applicant", a.getId(), Map.of("award", q.getAwardName(), "year", req.year()));
        requireChoicesStillOpen(a, submitted, "With this qualification");
        amended(submitted);
        return QualificationView.of(q);
    }

    /**
     * The first name must match, and one more of the names (b465, as for NECTA's results): NECTA writes a middle name as an initial
     * (SHADHIRU J. MANDWANJE) and NACTVET may write it in full or leave it out (SHADHIRU MANDWANJE), so the second name is not
     * compared position by position.
     */
    static void requireSameNames(Applicant a, NactvetAwardClient.NtaAward award) {
        List<String> mine = tokens(a.getFirstName(), a.getMiddleName(), a.getSurname());
        List<String> theirs = tokens(award.firstName(), award.middleName(), award.surname());
        if (theirs.isEmpty()) return; // NACTVET gave no names to compare
        if (!namesMatch(mine, theirs)) {
            // the award holder's names are not shown: they belong to someone else
            throw new BusinessRuleException("NTA_AWARD_NAME_MISMATCH", "The names on this NTA award do not match your names from NECTA ("
                    + String.join(" ", mine) + "). You can only add an award that is yours.");
        }
    }

    /**
     * Results from NECTA must be the applicant's own (b122): before they are kept or shown, NECTA's candidate must carry the
     * applicant's first name and one more of the applicant's names. A middle name written as an initial (MARIA F MZELELA) matches the
     * full name (MARIA FRANCIS MZELELA). NECTA's names are not shown when they do not match: they belong to someone else.
     */
    static void requireSameNames(Applicant a, NectaClient.NectaResult r) {
        List<String> mine = tokens(a.getFirstName(), a.getMiddleName(), a.getSurname());
        if (!namesMatch(mine, tokens(r.firstName(), r.middleName(), r.surname()))) {
            throw new BusinessRuleException("NECTA_NAME_MISMATCH", "The names on these " + r.exam().label() + " results do not match your names ("
                    + String.join(" ", mine) + "). Check the index number, the year and the examination: you can only add results that are yours.");
        }
    }

    /** The first names are the same and at least one other name is too (an initial matches a name with that first letter). */
    static boolean namesMatch(List<String> mine, List<String> theirs) {
        if (theirs.isEmpty() || mine.isEmpty()) return true;      // nothing to compare
        if (!same(mine.get(0), theirs.get(0))) return false;
        if (mine.size() < 2 || theirs.size() < 2) return true;
        for (String t : theirs.subList(1, theirs.size())) {
            for (String m : mine.subList(1, mine.size())) if (same(m, t)) return true;
        }
        return false;
    }

    private static boolean same(String a, String b) {
        String x = a.replaceAll("[^A-Z]", ""), y = b.replaceAll("[^A-Z]", "");
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        return (x.length() == 1 && y.startsWith(x)) || (y.length() == 1 && x.startsWith(y));
    }

    /** b123: no qualification is from a year still to come. */
    static void notInFuture(Integer year, String what) {
        int now = java.time.Year.now(java.time.ZoneId.of("Africa/Dar_es_Salaam")).getValue();
        if (year != null && year > now) throw new BusinessRuleException("INVALID_YEAR", what + " cannot be after " + now);
    }

    static List<String> tokens(String... parts) {
        List<String> out = new java.util.ArrayList<>();
        for (String p : parts) {
            if (p == null) continue;
            for (String t : p.trim().toUpperCase().split("\\s+")) if (!t.isBlank()) out.add(t);
        }
        return out;
    }

    /**
     * Records a prior NTA (by AVN) or NVA award. It stays unverified until checked by an
     * Admissions Officer (or automatically once the NACTVET AVN interface is connected).
     */
    @Transactional
    public QualificationView addPriorAward(PriorAwardRequest req) {
        notInFuture(req.year() == null ? null : req.year().intValue(), "The year of the award");
        if (req.type() != ApplicantQualification.Type.NTA && req.type() != ApplicantQualification.Type.NVA) {
            throw new BusinessRuleException("INVALID_TYPE", "Prior awards are NTA or NVA");
        }
        boolean nva = req.type() == ApplicantQualification.Type.NVA;
        if ((nva && (req.level() < 1 || req.level() > 3)) || (!nva && (req.level() < 4 || req.level() > 8))) {
            throw new BusinessRuleException("INVALID_AWARD_LEVEL", nva ? "NVA levels are 1–3" : "NTA levels are 4–8");
        }
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        ApplicantQualification q = new ApplicantQualification();
        q.setApplicant(a);
        q.setType(req.type());
        q.setIndexNumber(req.number().trim().toUpperCase());
        q.setAwardLevel(req.level());
        q.setExamYear(req.year());
        q.setSource(ApplicantQualification.Source.MANUAL);
        q.setVerified(false);
        qualifications.save(q);
        audit.record("PRIOR_AWARD_ADDED", "Applicant", a.getId(), Map.of("type", req.type().name(), "number", q.getIndexNumber()));
        requireChoicesStillOpen(a, submitted, "With this qualification");
        amended(submitted);
        return QualificationView.of(q);
    }

    @Transactional
    public void removeQualification(Long id) {
        Applicant a = currentApplicant();
        List<Application> submitted = requireNoSubmittedApplication(a);
        ApplicantQualification q = qualifications.findById(id)
                .filter(x -> x.getApplicant().getId().equals(a.getId()))
                .orElseThrow(() -> new NotFoundException("Qualification", id));
        if (QualificationView.of(q).registration()) {
            throw new BusinessRuleException("QUALIFICATION_LOCKED", "These are the Form Four results you registered with, so they cannot be removed");
        }
        requireUnlocked(q);
        // a submitted application's programmes must stay within reach without it
        List<tz.co.msingi.cims.admission.eligibility.EligibilityEngine.Qualification> rest = qualifications.findByApplicantIdOrderByIdAsc(a.getId()).stream()
                .filter(x -> !x.getId().equals(q.getId())).map(ApplicantQualification::toEngine).toList();
        checkChoices(submitted, rest, "Without this qualification");
        qualifications.delete(q);
        amended(submitted);
        // the school came from these results: take it from another NECTA sitting, or let the applicant type it
        if (q.getSource() == ApplicantQualification.Source.NECTA && (q.getType() == ApplicantQualification.Type.CSEE || q.getType() == ApplicantQualification.Type.ACSEE)) {
            boolean olevel = q.getType() == ApplicantQualification.Type.CSEE;
            Optional<ApplicantQualification> other = qualifications.findByApplicantIdOrderByIdAsc(a.getId()).stream()
                    .filter(x -> !x.getId().equals(q.getId()) && x.getType() == q.getType() && x.getSource() == ApplicantQualification.Source.NECTA
                            && x.getCentreName() != null).findFirst();
            if (olevel) {
                a.setOlevelSchool(other.map(ApplicantQualification::getCentreName).orElse(null));
                a.setOlevelFromNecta(other.isPresent());
            } else {
                a.setAlevelSchool(other.map(ApplicantQualification::getCentreName).orElse(null));
                a.setAlevelFromNecta(other.isPresent());
            }
        }
        audit.record("QUALIFICATION_REMOVED", "Applicant", a.getId(), Map.of("index", q.getIndexNumber()));
    }

    /**
     * After adding a qualification to a submitted application (b329): never refused. A higher award can move the applicant's entry level
     * (an NTA Level 5 holder applies for Level 6), and the new programmes can only be chosen once the award is in, so refusing it until
     * the choices change left the applicant stuck. The choices that no longer fit show as "Change your choice of ..." on the application
     * (ApplicationService.todo), and selection only considers choices the applicant qualifies for.
     */
    private void requireChoicesStillOpen(Applicant a, List<Application> submitted, String what) {
        if (!submitted.isEmpty()) qualifications.flush();
    }

    private void checkChoices(List<Application> submitted, List<tz.co.msingi.cims.admission.eligibility.EligibilityEngine.Qualification> quals, String what) {
        for (Application app : submitted) {
            for (var c : app.getChoices()) {
                var p = c.getWindowProgramme().getProgramme();
                var r = engine.evaluate(p.getAwardFamily().name(), p.entryLevel(), c.getWindowProgramme().getEntryRules(), quals);
                if (!r.eligible()) {
                    throw new BusinessRuleException("NEEDED_FOR_CHOICES", what + " you would no longer qualify for " + p.getName()
                            + " (" + r.summary() + "). Change your programme choices first.");
                }
            }
        }
    }

    private void amended(List<Application> submitted) {
        submitted.forEach(editGuard::markAmended);
    }

    /**
     * Details and qualifications can change while every application not in draft is still amendable (b327: submitted, the window
     * open and not selected); returns those applications, whose choices must stay valid.
     */
    List<Application> requireNoSubmittedApplication(Applicant a) {
        List<Application> submitted = applications.findByApplicantIdOrderByCreatedAtDesc(a.getId()).stream()
                .filter(app -> !app.isEditable() && app.getStatus() != Application.Status.WITHDRAWN).toList();
        if (submitted.stream().anyMatch(app -> !editGuard.amendable(app))) {
            throw new BusinessRuleException("APPLICATION_SUBMITTED",
                    "Your details are locked: the application window has closed or you have been selected. Contact the Admissions Office for corrections.");
        }
        return submitted;
    }
}
