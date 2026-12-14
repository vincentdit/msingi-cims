package tz.co.msingi.cims.approvals;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.admission.verification.NactvetVerifiedService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.Role;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * What waits for the signed-in person, by menu item (b112), so the menu can show where there is work: decisions from the Approvals
 * list counted on the page where each is decided, and the work queues of the person's roles (files to sign off, applicants ready for
 * NACTVET, students NACTVET registered who are not CIMS students yet, external selections not eligible, semester registrations and
 * hostel applications not yet decided). Approvals and Helpdesk keep their own counts. A count that cannot be worked out is left out.
 */
@Slf4j
@Tag(name = "Approvals")
@RestController
public class PendingWork {

    /** Where each kind of decision in the Approvals list is made, as menu items. */
    static final Map<String, String> PAGES_BY_LINK = linkPages();

    private final JdbcTemplate jdbc;
    private final ApprovalsService approvals;
    private final NactvetVerifiedService verified;
    private final TransactionTemplate read;

    public PendingWork(JdbcTemplate jdbc, ApprovalsService approvals, NactvetVerifiedService verified, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.approvals = approvals;
        this.verified = verified;
        this.read = new TransactionTemplate(txm);
        this.read.setReadOnly(true);
    }

    /** b349: link, when given, opens the exact page to act on (the back office's bell); otherwise the menu item's page. */
    public record Pending(int count, String hint, String link) {
        public Pending(int count, String hint) {
            this(count, hint, null);
        }
    }

    @Operation(summary = "How many things wait for me on each menu item, with a short hint")
    @GetMapping("/api/staff/pending")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Pending> pending() {
        Set<Role> roles = ApprovalsService.roles();
        Long me = CurrentUser.id().orElse(-1L);
        Map<String, Pending> out = new LinkedHashMap<>();
        if (any(roles, Role.INSTITUTION_ADMIN, Role.DEPUTY_PRINCIPAL_ACADEMIC, Role.HEAD_OF_DEPARTMENT, Role.EXAMINATIONS_OFFICER, Role.BURSAR,
                Role.MANAGEMENT_VIEWER)) {
            safe("approvals", () -> {
                Map<String, Integer> byPage = new LinkedHashMap<>();
                for (ApprovalsService.Item i : approvals.inbox().items()) {
                    if (!i.canAct() || i.link() == null) continue;
                    String page = pageOf(i.link());
                    if (page != null) byPage.merge(page, 1, Integer::sum);
                }
                byPage.forEach((page, n) -> out.put(page, new Pending(n, n + " waiting for your decision")));
                return null;
            });
        }
        // files of Data import someone else made, for those who may sign them off
        safe("imports", () -> {
            List<String> kinds = new java.util.ArrayList<>();
            if (any(roles, Role.INSTITUTION_ADMIN, Role.REGISTRAR)) kinds.addAll(List.of("STUDENTS", "DETAILS", "RESULTS", "GRADUATES"));
            if (any(roles, Role.EXAMINATIONS_OFFICER)) kinds.add("RESULTS");
            if (any(roles, Role.INSTITUTION_ADMIN, Role.ADMISSIONS_OFFICER)) kinds.add("SELECTIONS");
            int n = kinds.isEmpty() ? 0 : jdbc.queryForObject("""
                    select count(*) from import_batches where status = 'VALIDATED' and error_rows = 0 and uploaded_by_id is distinct from ?
                      and kind = any(?)""", Integer.class, me, kinds.stream().distinct().toArray(String[]::new));
            // b218: opening balances - the Bursar approves, then the Internal Auditor gives the final approval
            if (any(roles, Role.BURSAR)) n += jdbc.queryForObject("""
                    select count(*) from import_batches where kind in ('BALANCES', 'PAYMENTS') and status = 'VALIDATED' and error_rows = 0
                      and uploaded_by_id is distinct from ?""", Integer.class, me);
            if (any(roles, Role.AUDITOR)) n += jdbc.queryForObject("""
                    select count(*) from import_batches where kind in ('BALANCES', 'PAYMENTS') and status = 'APPROVED'
                      and uploaded_by_id is distinct from ? and approved_by_id is distinct from ?""", Integer.class, me, me);
            // b131: my own signed-off selections files whose check left applicants to fix
            int mine = jdbc.queryForObject("""
                    select count(*) from import_batches b where b.kind = 'SELECTIONS' and b.status = 'APPLIED' and b.uploaded_by_id = ?
                      and exists (select 1 from applications a where a.import_batch_id = b.id and a.eligibility_check = 'NOT_ELIGIBLE'
                                  and a.status not in ('WITHDRAWN', 'NOT_SELECTED'))""", Integer.class, me);
            if (n + mine > 0) {
                out.put("imports", new Pending(n + mine, (n > 0 ? n + " file(s) to check and sign off" : "")
                        + (mine > 0 ? (n > 0 ? "; " : "") + mine + " of your selections file(s) with applicants to fix" : "")));
            }
            return null;
        });
        if (any(roles, Role.INSTITUTION_ADMIN, Role.ADMISSIONS_OFFICER, Role.REGISTRAR)) {
            safe("nactvetVerified", () -> {
                NactvetVerifiedService.Waiting w = verified.waiting();
                boolean registry = any(roles, Role.INSTITUTION_ADMIN, Role.REGISTRAR);
                long n = w.ready() + (registry ? w.notStudents() : 0);
                if (n > 0) {
                    String hint = (w.ready() > 0 ? w.ready() + " ready to register at NACTVET" : "")
                            + (registry && w.notStudents() > 0 ? (w.ready() > 0 ? "; " : "") + w.notStudents() + " registered at NACTVET, not CIMS students yet" : "");
                    out.put("nactvetVerified", new Pending((int) Math.min(n, Integer.MAX_VALUE), hint));
                }
                return null;
            });
        }
        if (any(roles, Role.INSTITUTION_ADMIN, Role.ADMISSIONS_OFFICER, Role.REGISTRAR)) {
            // b178: applicants who accepted their place (and may have paid) while NACTVET verified, then were queried or not verified
            safe("provisional", () -> {
                Integer n = jdbc.queryForObject("""
                        select count(*) from applications where provisionally_accepted_at is not null and status in ('QUERIED', 'NACTVET_REJECTED')""",
                        Integer.class);
                if (n != null && n > 0) {
                    String hint = n + " accepted their place while NACTVET verified, then NACTVET queried or did not verify them: correct and resubmit, or decide with Registry";
                    out.merge("windows", new Pending(n, hint), (x, y) -> new Pending(x.count() + y.count(), x.hint() + "; " + y.hint(), x.link()));
                }
                return null;
            });
        }
        if (any(roles, Role.INSTITUTION_ADMIN, Role.ADMISSIONS_OFFICER)) {
            // b349: declared awards of submitted applications to record (with both scans), and those another officer recorded to sign off
            safe("qualificationChecks", () -> {
                jdbc.query("""
                        select w.id, w.name,
                               count(distinct q.id) filter (where q.check_status = 'PENDING'
                                   and (q.type <> 'OTHER' or (q.has_certificate and q.has_transcript))) as to_record,
                               count(distinct q.id) filter (where q.check_status = 'RECORDED' and q.recorded_by_id is distinct from ?) as to_sign
                        from applicant_qualifications q
                        join applications a on a.applicant_id = q.applicant_id
                        join admission_windows w on w.id = a.window_id
                        where q.source = 'MANUAL' and q.check_status in ('PENDING', 'RECORDED')
                          and a.status not in ('DRAFT', 'PAYMENT_PENDING', 'WITHDRAWN')
                        group by w.id, w.name order by w.id desc""", rs -> {
                    long id = rs.getLong(1);
                    int rec = rs.getInt(3), sign = rs.getInt(4);
                    String base = "/staff/windows/" + id + "/qualification-checks";
                    if (rec > 0) out.put("qualificationChecks:" + id, new Pending(rec, rec + " declared award(s) to check against the certificates · " + rs.getString(2), base));
                    if (sign > 0) out.put("qualificationSignOff:" + id, new Pending(sign, sign + " recorded award(s) to sign off · " + rs.getString(2), base + "?tab=RECORDED"));
                }, me);
                return null;
            });
            safe("externalSelections", () -> {
                put(out, "externalSelections", jdbc.queryForObject("""
                        select count(*) from applications a where a.eligibility_check = 'NOT_ELIGIBLE' and a.status not in ('WITHDRAWN', 'NOT_SELECTED')
                          and not (a.status = 'SELECTED' and """ + " " + SignoffService.VERIFIED.strip() + ")",   // b221: the text block drops the space after "and"
                        Integer.class), " not eligible: correct their qualifications");
                return null;
            });
        }
        if (any(roles, Role.INSTITUTION_ADMIN, Role.REGISTRAR)) {
            safe("semesterRegistrations", () -> {
                put(out, "semesterRegistrations", jdbc.queryForObject("select count(*) from semester_registrations where status = 'SUBMITTED'", Integer.class),
                        " registration(s) to approve");
                return null;
            });
        }
        if (any(roles, Role.INSTITUTION_ADMIN, Role.HOSTEL_WARDEN)) {
            safe("hostels", () -> {
                put(out, "hostels", jdbc.queryForObject("""
                        select count(*) from hostel_applications a join hostel_windows w on w.id = a.window_id
                        where a.status = 'SUBMITTED' and w.occupancy_ends >= current_date""", Integer.class), " application(s) without a bed");
                return null;
            });
        }
        return out;
    }

    static String pageOf(String link) {
        String best = null;
        for (Map.Entry<String, String> e : PAGES_BY_LINK.entrySet()) {
            if ((link.equals(e.getKey()) || link.startsWith(e.getKey() + "/")) && (best == null || e.getKey().length() > best.length())) best = e.getKey();
        }
        return best == null ? null : PAGES_BY_LINK.get(best);
    }

    private static Map<String, String> linkPages() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("/staff/windows", "windows");
        m.put("/staff/curricula", "curricula");
        m.put("/staff/eligibility", "eligibility");
        m.put("/staff/amendments", "amendments");
        m.put("/staff/graduations", "graduations");
        m.put("/staff/marks", "marks");
        m.put("/staff/competence", "competence");
        m.put("/staff/status-changes", "statusChanges");
        m.put("/staff/transfers", "transfers");
        m.put("/staff/appeals", "appeals");
        m.put("/staff/waivers", "waivers");
        m.put("/staff/collections?tab=waivers", "waivers");
        m.put("/staff/payroll", "payroll");
        m.put("/staff/procurement", "procurement");
        m.put("/staff/welfare", "welfare");
        m.put("/staff/results", "results");
        return Map.copyOf(m);
    }

    private static void put(Map<String, Pending> out, String page, Integer n, String what) {
        if (n != null && n > 0) out.put(page, new Pending(n, n + what));
    }

    private static boolean any(Collection<Role> mine, Role... wanted) {
        for (Role r : wanted) if (mine.contains(r)) return true;
        return false;
    }

    private void safe(String what, Supplier<Void> work) {
        try {
            // each count in its own transaction, so one that fails does not spoil the others
            read.execute(x -> work.get());
        } catch (RuntimeException e) {
            log.debug("Pending count for {} left out: {}", what, e.getMessage());
        }
    }
}
