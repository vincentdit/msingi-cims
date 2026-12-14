package tz.co.msingi.cims.approvals;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.users.RoleCatalog;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * b160: who is waiting for whom. The steps an applicant goes through to become a student - each with how many wait at it, the
 * sign-off or action they wait for, and the people who give it (by name and role) - and the students' semester registrations
 * waiting for Registry; for the Executive page, everything in the college waiting for a sign-off, grouped, with the people.
 */
@Service
@RequiredArgsConstructor
public class SignoffService {

    private final JdbcTemplate jdbc;
    private final ApprovalsService approvals;
    private final tz.co.msingi.cims.admission.verification.VerificationService verification;

    /** b168: a selected applicant NACTVET has already verified and approved for the window's year: taken, not submitted again. */
    static final String VERIFIED = " " + """
            exists (select 1 from nactvet_verified_applicants v join admission_windows aw on aw.id = a.window_id
                    join academic_years ay on ay.id = aw.academic_year_id join intakes it on it.id = aw.intake_id
                    where v.outcome = 'VERIFIED' and v.academic_year = to_char(ay.start_date + case when it.start_month > 0
                          and it.start_month < extract(month from ay.start_date) then interval '1 year' else interval '0 day' end, 'YYYY')
                      and (v.application_id = a.id or v.applicant_id = a.applicant_id))""";

    /** A person who can give the sign-off. */
    public record Person(String name, String role) {
    }

    /**
     * A step with people waiting at it: what they wait for, who gives it (the body, and the people by name), since when the oldest
     * has waited, and the page where it is done. {@code external} when the step is not the college's (NACTVET, the applicant).
     */
    public record Stage(String key, String label, long count, String waitingFor, String responsible, List<Person> people, boolean external,
                        OffsetDateTime since, String link) {
    }

    public record Pipeline(List<Stage> stages, long waiting) {
    }

    /** One kind of college sign-off with how many wait, who gives it, and the oldest. */
    public record Group(String kind, String label, String responsible, long count, List<Person> people, OffsetDateTime since, String link,
                        List<String> examples) {
    }

    public record College(List<Group> groups, long total, Pipeline admissions, Stage registrations) {
    }

    // ------------------------------------------------------------------ admissions: applicant to student

    @Transactional(readOnly = true)
    public Pipeline admissions(Long windowId) {
        List<Object> w = windowId == null ? List.of() : List.of(windowId);
        String win = windowId == null ? "" : " and a.window_id = ?";
        String winR = windowId == null ? "" : " and r.window_id = ?";
        String winB = windowId == null ? "" : " and b.window_id = ?";
        String link = windowId == null ? "/staff/windows" : "/staff/windows/" + windowId;
        List<Stage> out = new ArrayList<>();

        Object[] sel = one("""
                select count(*), min(r.proposed_at), min(r.window_id) from selection_rounds r join selections s on s.round_id = r.id
                where r.status = 'PROPOSED' and s.status = 'SELECTED'""" + winR, w);
        add(out, "SELECTION", "Selection to approve", sel, "The Academic Committee to approve the proposed selection round",
                "Academic Committee (Deputy Principal (Academic) or the administrator; not the person who proposed it)",
                List.of(Role.DEPUTY_PRINCIPAL_ACADEMIC, Role.INSTITUTION_ADMIN), false,
                sel[2] == null ? link : "/staff/windows/" + sel[2] + "/selection");

        Object[] imp = one("""
                select coalesce(sum(jsonb_array_length(b.rows)), 0), min(b.uploaded_at), null from import_batches b
                where b.kind = 'SELECTIONS' and b.status = 'VALIDATED'""" + winB, w);
        add(out, "IMPORT", "Selections file to sign off", imp, "A second person to sign off the uploaded selections file (TAMISEMI, Ministry of Health, sponsors)",
                "Admissions Officer or the administrator (not the person who uploaded it)", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN), false,
                "/staff/imports");

        Object[] notEligible = one("""
                select count(*), min(a.updated_at), null from applications a where a.status = 'SELECTED' and a.eligibility_check = 'NOT_ELIGIBLE'
                and not """ + VERIFIED + win, w);
        add(out, "NOT_ELIGIBLE", "Selected by other bodies, not eligible", notEligible, "The Admissions Office to correct their qualifications and check again",
                "Admissions Office", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN), false, "/staff/external-selections");

        Object[] take = one("select count(*), min(a.updated_at), min(a.window_id) from applications a where a.status = 'SELECTED' and " + VERIFIED + win, w);
        add(out, "TAKE", "Verified by NACTVET already", take, "The Admissions Office to take NACTVET's verification (no new submission)",
                "Admissions Office", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN), false, at(windowId, take, "/verification"));

        // b170: sorted as the Ready to submit tab sorts them, so the strip agrees with what Submit sends
        Object[] eligible = one("""
                select count(*), min(a.updated_at), min(a.window_id) from applications a where a.status = 'SELECTED'
                and coalesce(a.eligibility_check, 'ELIGIBLE') <> 'NOT_ELIGIBLE' and not """ + VERIFIED + win, w);
        long readyN = 0, fixN = 0;
        List<Long> windows = windowId != null ? List.of(windowId)
                : jdbc.queryForList("select distinct window_id from applications where status = 'SELECTED'", Long.class);
        for (Long id : windows) {
            int[] r = verification.readiness(id);
            readyN += r[0];
            fixN += r[1];
        }
        add(out, "FIX", "To fix before NACTVET", new Object[]{fixN, eligible[1], null},
                "The Admissions Office to complete what NACTVET would query (shown on each row of Ready to submit)",
                "Admissions Office", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN), false, at(windowId, eligible, "/verification"));
        add(out, "SUBMIT", "To submit to NACTVET", new Object[]{readyN, eligible[1], null}, "The Admissions Office to submit them to NACTVET for verification",
                "Admissions Office", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN), false, at(windowId, eligible, "/verification"));

        Object[] queried = one("select count(*), min(a.updated_at), min(a.window_id) from applications a where a.status = 'QUERIED'" + win, w);
        add(out, "QUERIED", "Queried by NACTVET", queried, "The Admissions Office to answer NACTVET's query and submit again",
                "Admissions Office", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN), false, at(windowId, queried, "/verification"));

        Object[] atNactvet = one("select count(*), min(a.updated_at), min(a.window_id) from applications a where a.status = 'PENDING_VERIFICATION'" + win, w);
        add(out, "NACTVET", "At NACTVET", atNactvet, "NACTVET to verify them; the Admissions Office fetches the outcomes",
                "NACTVET (followed up by the Admissions Office)", List.of(Role.ADMISSIONS_OFFICER), true, at(windowId, atNactvet, "/verification"));

        Object[] offered = one("select count(*), min(a.updated_at), min(a.window_id) from applications a where a.status = 'OFFERED'" + win, w);
        add(out, "OFFER", "Offer open", offered, "The applicant to accept the offer in the applicant portal", "The applicants", List.of(), true,
                at(windowId, offered, "/verification"));

        Object[] handover = one("""
                select count(*), min(coalesce(a.offer_responded_at, a.provisionally_accepted_at)), min(a.window_id) from applications a
                where (a.status = 'ACCEPTED' or (a.provisionally_accepted_at is not null and a.status in ('SELECTED', 'PENDING_VERIFICATION', 'QUERIED')))
                and not exists (select 1 from students s where s.application_id = a.id)""" + win, w);
        add(out, "HANDOVER", "Accepted, to hand over to Registry", handover, "Registry to hand them over: each becomes a student with a registration number",
                "Registry (Registrar or the administrator)", List.of(Role.REGISTRAR, Role.INSTITUTION_ADMIN), false,
                at(windowId, handover, "/handover"));

        return new Pipeline(out, out.stream().mapToLong(Stage::count).sum());
    }

    /**
     * b368: where a stage's link goes: the window's page in that window's view; in the college's view the page of the window its
     * applicants are in (the earliest, when several), never "/staff/windows/verification" (a window page without a window).
     */
    private static String at(Long windowId, Object[] row, String page) {
        if (windowId != null) return "/staff/windows/" + windowId + page;
        if (row != null && row.length > 2 && row[2] instanceof Number n) return "/staff/windows/" + n.longValue() + page;
        return "/staff/windows";
    }

    // ------------------------------------------------------------------ students: semester registration

    @Transactional(readOnly = true)
    public Stage registrations() {
        Object[] r = one("select count(*), min(submitted_at), null from semester_registrations where status = 'SUBMITTED'", List.of());
        long n = ((Number) r[0]).longValue();
        return new Stage("REGISTRATION", "Semester registrations to approve", n, "Registry to approve the students' semester registrations",
                "Registry (Registrar or the administrator)", n == 0 ? List.of() : people(List.of(Role.REGISTRAR, Role.INSTITUTION_ADMIN)), false,
                (OffsetDateTime) r[1], "/staff/semester-registrations");
    }

    // ------------------------------------------------------------------ the college

    @Transactional(readOnly = true)
    public College college() {
        Map<String, List<ApprovalsService.Item>> byKind = new LinkedHashMap<>();
        for (ApprovalsService.Item i : approvals.everything().items()) byKind.computeIfAbsent(i.kind(), k -> new ArrayList<>()).add(i);
        List<Group> groups = new ArrayList<>();
        byKind.forEach((k, items) -> {
            ApprovalsService.Kind kind = ApprovalsService.Kind.valueOf(k);
            OffsetDateTime since = items.stream().map(ApprovalsService.Item::submittedAt).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            String link = items.stream().map(ApprovalsService.Item::link).distinct().count() == 1 ? items.get(0).link() : "/staff/approvals";
            groups.add(new Group(k, kind.label, kind.body, items.size(), people(kind.signers()), since, link,
                    items.stream().limit(5).map(ApprovalsService.Item::title).toList()));
        });
        groups.sort(Comparator.comparing(Group::since, Comparator.nullsLast(Comparator.naturalOrder())));
        return new College(groups, groups.stream().mapToLong(Group::count).sum(), admissions(null), registrations());
    }

    // ------------------------------------------------------------------ helpers

    private void add(List<Stage> out, String key, String label, Object[] r, String waitingFor, String responsible, List<Role> roles,
                     boolean external, String link) {
        long n = r[0] == null ? 0 : ((Number) r[0]).longValue();
        if (n == 0) return;
        out.add(new Stage(key, label, n, waitingFor, responsible, people(roles), external, (OffsetDateTime) r[1], link));
    }

    private Object[] one(String sql, List<Object> args) {
        return jdbc.query(sql, rs -> {
            rs.next();
            return new Object[]{rs.getObject(1), rs.getObject(2, OffsetDateTime.class), rs.getObject(3)};
        }, args.toArray());
    }

    /**
     * b161: the roles that give the sign-off and that someone active holds - the role only, never a person's name (people change; the
     * role is who is responsible). Empty when no one holds any of them yet.
     */
    List<Person> people(List<Role> roles) {
        if (roles.isEmpty()) return List.of();
        List<Person> out = new ArrayList<>();
        for (Role role : roles) {
            Long n = jdbc.queryForObject("""
                    select count(*) from user_accounts u join user_roles r on r.user_id = u.id
                    where u.user_type = 'STAFF' and u.status = 'ACTIVE' and r.role = ?""", Long.class, role.name());
            if (n != null && n > 0) out.add(new Person(null, RoleCatalog.of(role).label()));
        }
        return out;
    }

    // ------------------------------------------------------------------ files waiting for a second person

    /** b161: the data-import files waiting for a second person to sign them off, by kind, with the roles that do it. */
    @Transactional(readOnly = true)
    public List<Stage> imports() {
        Map<String, String> labels = Map.of("STUDENTS", "Students file", "DETAILS", "Student details file", "RESULTS", "Earlier results file",
                "GRADUATES", "Past graduates file", "BALANCES", "Opening balances file", "SELECTIONS", "Selections file", "PAYMENTS", "Payments file");
        Map<String, List<Role>> roles = Map.of("STUDENTS", List.of(Role.REGISTRAR, Role.INSTITUTION_ADMIN),
                "DETAILS", List.of(Role.REGISTRAR, Role.INSTITUTION_ADMIN),
                "RESULTS", List.of(Role.REGISTRAR, Role.EXAMINATIONS_OFFICER, Role.INSTITUTION_ADMIN),
                "GRADUATES", List.of(Role.REGISTRAR, Role.INSTITUTION_ADMIN),
                "BALANCES", List.of(Role.BURSAR),
                "PAYMENTS", List.of(Role.BURSAR),
                "SELECTIONS", List.of(Role.ADMISSIONS_OFFICER, Role.INSTITUTION_ADMIN));
        List<Stage> out = new ArrayList<>();
        jdbc.query("""
                select kind, coalesce(sum(total_rows), 0), min(uploaded_at), count(*) from import_batches
                where status = 'VALIDATED' and error_rows = 0 group by kind order by kind""", rs -> {
            boolean balances = "BALANCES".equals(rs.getString(1)) || "PAYMENTS".equals(rs.getString(1));
            String k = rs.getString(1);
            List<Role> r = roles.getOrDefault(k, List.of(Role.INSTITUTION_ADMIN));
            String body = String.join(" or ", r.stream().map(x -> RoleCatalog.of(x).label()).toList());
            long files = rs.getLong(4);
            out.add(new Stage("IMPORT_" + k, labels.getOrDefault(k, k) + (files == 1 ? (balances ? " to approve" : " to sign off")
                    : (balances ? "s to approve (" : "s to sign off (") + files + ")"),
                    rs.getLong(2), balances ? "The Bursar approves the file (" + rs.getLong(2) + " rows); the Internal Auditor then gives the final approval"
                            : "A second person to sign off the uploaded file (" + rs.getLong(2) + " rows); nothing changes until then",
                    body + " (not the person who uploaded it)", people(r), false, rs.getObject(3, OffsetDateTime.class), "/staff/imports"));
        });
        // b218: opening balances the Bursar approved, waiting for the Internal Auditor's final approval
        List<Role> auditor = List.of(Role.AUDITOR);
        jdbc.query("""
                select coalesce(sum(total_rows), 0), min(approved_at), count(*) from import_batches where kind in ('BALANCES', 'PAYMENTS') and status = 'APPROVED'
                having count(*) > 0""", rs -> {
            long files = rs.getLong(3);
            out.add(new Stage("IMPORT_BALANCES_AUDIT", "Balances or payments file" + (files == 1 ? " for final approval" : "s for final approval (" + files + ")"),
                    rs.getLong(1), "Approved by the Bursar; the Internal Auditor gives the final approval before anything is applied",
                    RoleCatalog.of(Role.AUDITOR).label() + " (not the person who uploaded or approved it)", people(auditor), false,
                    rs.getObject(2, OffsetDateTime.class), "/staff/imports"));
        });
        return out;
    }
}
