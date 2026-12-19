package tz.co.msingi.cims.admission.verification;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.admission.domain.AdmissionRepositories.ApplicationRepository;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.admission.domain.ApplicantQualification;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.domain.Application.Status;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.integration.nactvet.NactvetTemplate;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.tenancy.Tenant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static tz.co.msingi.cims.admission.verification.VerificationService.CORRECTABLE;
import static tz.co.msingi.cims.admission.verification.VerificationService.MISSING_PREFIX;
import static tz.co.msingi.cims.admission.verification.VerificationService.blank;
import static tz.co.msingi.cims.admission.verification.VerificationService.csee;
import static tz.co.msingi.cims.admission.verification.VerificationService.programmeName;
import static tz.co.msingi.cims.admission.verification.VerificationService.year;

/**
 * The contacts NACTVET needs before an applicant is submitted (b151, b153, b157): the contacts dialog and the contacts workbook.
 * Taken out of {@link VerificationService} in b410 (review R-10).
 */
@Service
@RequiredArgsConstructor
public class ApplicantContactsService {

    private final VerificationService verification;
    private final ApplicationRepository applications;
    private final AuditService audit;
    private final tz.co.msingi.cims.reference.GeographyService geography;

    // ------------------------------------------------------------------ b157: the contacts workbook

    /** An applicant waiting to be submitted, for the contacts workbook: what NACTVET still needs, and any other issue. */
    public record ContactRow(Long applicationId, String referenceNo, String applicantName, String phone, String programme, String index,
                             Contacts contacts, List<String> missing, List<String> otherIssues) {
    }

    /** One row read back from the workbook: the application reference and what the office filled in. */
    public record FilledRow(int rowNo, String referenceNo, Contacts contacts) {
    }

    public record RowProblem(int rowNo, String referenceNo, String applicantName, String problem) {
    }

    public record ContactsImport(int rows, int updated, int unchanged, int nowReady, int stillMissing, List<RowProblem> problems) {
    }

    /** The applicants of the window waiting to be submitted (or queried), those missing contacts first unless all are asked for. */
    @Transactional(readOnly = true)
    public List<ContactRow> contactRows(Long windowId, boolean all) {
        verification.requireWindow(windowId);
        Tenant tenant = verification.currentTenant();
        List<Application> apps = applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Status.SELECTED, Status.QUERIED));
        Map<Long, ApplicantQualification> cseeQ = csee(verification.qualificationsOf(apps));
        Map<Long, String> index = new HashMap<>();
        cseeQ.forEach((k, q) -> index.put(k, q.getIndexNumber()));
        List<ContactRow> out = new ArrayList<>();
        for (Application a : apps) {
            Applicant ap = a.getApplicant();
            List<String> missing = missingContacts(ap);
            if (!all && missing.isEmpty()) continue;
            List<String> other = verification.issues(a, index, tenant, Map.of()).stream().filter(i -> !i.startsWith(MISSING_PREFIX)).toList();
            ApplicantQualification q = cseeQ.get(ap.getId());
            out.add(new ContactRow(a.getId(), a.getReferenceNo(), ap.fullName(), ap.getPhone(), programmeName(a),
                    q == null ? null : NactvetTemplate.withYear(q.getIndexNumber(), year(q)),
                    new Contacts(ap.fullName(), ap.getEmail(), ap.getPostalAddress(), ap.getRegion(), ap.getDistrict(), ap.getNextOfKinName(),
                            ap.getNextOfKinAddress(), ap.getNextOfKinEmail(), ap.getNextOfKinPhone(), ap.getNextOfKinRegion(), ap.getNextOfKinRelation()),
                    missing, other));
        }
        return out;
    }

    /**
     * Applies the filled-in workbook: each row by its application reference, only applicants of this window still waiting to be
     * submitted. A row with a wrong value is left as it was and reported with the reason; the others are saved.
     */
    @Transactional
    public ContactsImport importContacts(Long windowId, List<FilledRow> rows) {
        verification.requireWindow(windowId);
        Map<String, Application> byRef = new HashMap<>();
        applications.findByWindowIdAndStatusInOrderByReferenceNoAsc(windowId, Set.of(Status.SELECTED, Status.QUERIED))
                .forEach(a -> byRef.put(a.getReferenceNo().trim().toUpperCase(Locale.ROOT), a));
        int updated = 0, unchanged = 0, ready = 0, still = 0;
        List<RowProblem> problems = new ArrayList<>();
        for (FilledRow r : rows) {
            Application a = r.referenceNo() == null ? null : byRef.get(r.referenceNo().trim().toUpperCase(Locale.ROOT));
            if (a == null) {
                problems.add(new RowProblem(r.rowNo(), r.referenceNo(), null, "Not an applicant of this window waiting to be submitted (already sent, or the reference was changed)"));
                continue;
            }
            Applicant ap = a.getApplicant();
            try {
                List<String> changed = applyContacts(ap, r.contacts());
                if (changed.isEmpty()) unchanged++;
                else {
                    updated++;
                    audit.record("NACTVET_CONTACTS_COMPLETED", "Application", a.getId(), Map.of("fields", String.join(", ", changed), "by", "workbook"));
                }
                if (missingContacts(ap).isEmpty()) ready++;
                else still++;
            } catch (BusinessRuleException e) {
                problems.add(new RowProblem(r.rowNo(), a.getReferenceNo(), ap.fullName(), e.getMessage()));
            }
        }
        audit.record("NACTVET_CONTACTS_WORKBOOK_LOADED", "AdmissionWindow", windowId,
                Map.of("rows", rows.size(), "updated", updated, "problems", problems.size()));
        return new ContactsImport(rows.size(), updated, unchanged, ready, still, problems);
    }

    /**
     * b151: NACTVET's upload answers 405 "Check mandatory field" unless the contacts and next of kin are filled in (tested with
     * Postman: the same applicant was accepted once the email, the next of kin's email and the relationship were filled). Every
     * contact field NACTVET's sample fills is checked here, except (b154) the next of kin's email, which is optional.
     */
    static List<String> missingContacts(Applicant ap) {
        List<String> m = new ArrayList<>();
        if (!isEmail(ap.getEmail())) m.add(blank(ap.getEmail()) ? "email" : "email (not an email address)");
        if (blank(ap.getPostalAddress())) m.add("address");
        if (blank(ap.getRegion())) m.add("region");
        if (blank(ap.getDistrict())) m.add("district");
        if (blank(ap.getNextOfKinName())) m.add("next of kin's name");
        if (blank(ap.getNextOfKinAddress())) m.add("next of kin's address");
        if (blank(ap.getNextOfKinPhone())) m.add("next of kin's phone");
        if (blank(ap.getNextOfKinRegion())) m.add("next of kin's region");
        if (blank(ap.getNextOfKinRelation())) m.add("next of kin's relationship");
        return m;
    }

    public record Contacts(String applicantName, String email, String address, String region, String district, String nextOfKinName,
                           String nextOfKinAddress, String nextOfKinEmail, String nextOfKinPhone, String nextOfKinRegion, String nextOfKinRelation) {
    }

    /** b151: the contacts NACTVET needs, as CIMS has them, for the office to complete. */
    @Transactional(readOnly = true)
    public Contacts contacts(Long applicationId) {
        Applicant ap = verification.requireApplication(applicationId).getApplicant();
        return new Contacts(ap.fullName(), ap.getEmail(), ap.getPostalAddress(), ap.getRegion(), ap.getDistrict(), ap.getNextOfKinName(),
                ap.getNextOfKinAddress(), ap.getNextOfKinEmail(), ap.getNextOfKinPhone(), ap.getNextOfKinRegion(), ap.getNextOfKinRelation());
    }

    /** b151: the office completes the contacts NACTVET needs (from the applicant's form or a phone call), before submitting. */
    @Transactional
    public Contacts saveContacts(Long applicationId, Contacts c) {
        Application app = verification.requireApplication(applicationId);
        if (!CORRECTABLE.contains(app.getStatus())) {   // b267: also while NACTVET looks, or after it did not verify, to send a correction
            throw new BusinessRuleException("NOT_AWAITING_SUBMISSION", "Only applicants waiting for or corrected after NACTVET's verification can be completed here");
        }
        List<String> changed = applyContacts(app.getApplicant(), c);
        if (!changed.isEmpty()) {
            audit.record("NACTVET_CONTACTS_COMPLETED", "Application", applicationId, Map.of("fields", String.join(", ", changed)));
        }
        return contacts(applicationId);
    }

    /**
     * b157: checks the contacts the office filled in (the dialog or the workbook) and sets them on the applicant; an empty value
     * keeps what CIMS has. Everything is checked before anything is set, so a wrong value changes nothing. Returns what changed.
     */
    List<String> applyContacts(Applicant ap, Contacts c) {
        String email = clean(c.email(), 120), kinEmail = clean(c.nextOfKinEmail(), 120);
        // b153: say which field is wrong (a name typed, or imported, into an email field)
        if (email != null && !isEmail(email)) {
            throw new BusinessRuleException("INVALID_EMAIL", "Email: \"" + email + "\" is not an email address (like name@example.com)");
        }
        if (kinEmail != null && !isEmail(kinEmail)) {
            throw new BusinessRuleException("INVALID_EMAIL", "Next of kin's email: \"" + kinEmail + "\" is not an email address (like name@example.com)");
        }
        String kinPhone = clean(c.nextOfKinPhone(), 20);
        if (kinPhone != null) {
            try {
                kinPhone = tz.co.msingi.cims.admission.service.PhoneNumbers.normalise(kinPhone);
            } catch (RuntimeException ex) {
                throw new BusinessRuleException("INVALID_PHONE", "Next of kin's phone: \"" + kinPhone + "\" is not a phone number (07XXXXXXXX or 2557XXXXXXXX)");
            }
        }
        String region = region(clean(c.region(), 60), "Region");
        String district = district(clean(c.district(), 60), region != null ? region : ap.getRegion());
        String kinRegion = region(clean(c.nextOfKinRegion(), 60), "Next of kin's region");
        String relation = clean(c.nextOfKinRelation(), 40);
        if (relation != null) {
            String r = relation;
            relation = tz.co.msingi.cims.reference.ProfileOptions.RELATIONSHIPS.stream().filter(x -> x.equalsIgnoreCase(r)).findFirst()
                    .orElseThrow(() -> new BusinessRuleException("INVALID_RELATIONSHIP", "Relationship: \"" + r + "\" is not one of "
                            + String.join(", ", tz.co.msingi.cims.reference.ProfileOptions.RELATIONSHIPS)));
        }
        List<String> changed = new ArrayList<>();
        changed.addAll(set(email, ap.getEmail(), ap::setEmail, "email"));
        changed.addAll(set(clean(c.address(), 200), ap.getPostalAddress(), ap::setPostalAddress, "address"));
        changed.addAll(set(region, ap.getRegion(), ap::setRegion, "region"));
        changed.addAll(set(district, ap.getDistrict(), ap::setDistrict, "district"));
        changed.addAll(set(clean(c.nextOfKinName(), 120), ap.getNextOfKinName(), ap::setNextOfKinName, "nextOfKinName"));
        changed.addAll(set(clean(c.nextOfKinAddress(), 200), ap.getNextOfKinAddress(), ap::setNextOfKinAddress, "nextOfKinAddress"));
        changed.addAll(set(kinEmail, ap.getNextOfKinEmail(), ap::setNextOfKinEmail, "nextOfKinEmail"));
        changed.addAll(set(kinPhone, ap.getNextOfKinPhone(), ap::setNextOfKinPhone, "nextOfKinPhone"));
        changed.addAll(set(kinRegion, ap.getNextOfKinRegion(), ap::setNextOfKinRegion, "nextOfKinRegion"));
        changed.addAll(set(relation, ap.getNextOfKinRelation(), ap::setNextOfKinRelation, "nextOfKinRelation"));
        return changed;
    }

    /** A region of Tanzania as the address lists write it; with the lists not loaded, as typed. */
    private String region(String value, String field) {
        if (value == null || !geography.loaded()) return value;
        return geography.region(value).orElseThrow(() -> new BusinessRuleException("INVALID_REGION", field + ": \"" + value + "\" is not a region of Tanzania"));
    }

    /** A district of the region as the address lists write it; with the region unknown or the lists not loaded, as typed. */
    private String district(String value, String region) {
        if (value == null || region == null || !geography.loaded() || geography.region(region).isEmpty()) return value;
        List<String> options = geography.districts(geography.region(region).get());
        return tz.co.msingi.cims.reference.GeographyService.match(options, value).orElseThrow(() -> new BusinessRuleException("INVALID_DISTRICT",
                "District: \"" + value + "\" is not a district of " + region + " (" + String.join(", ", options) + ")"));
    }

    static boolean isEmail(String e) {
        return e != null && e.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    }

    private static String clean(String v, int max) {
        if (v == null || v.isBlank()) return null;
        String t = v.trim().replaceAll("\\s+", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** Sets a field the office filled in; an empty value leaves what CIMS has. */
    private static List<String> set(String value, String old, java.util.function.Consumer<String> setter, String name) {
        if (value == null || value.equals(old)) return List.of();
        setter.accept(value);
        return List.of(name);
    }
}
