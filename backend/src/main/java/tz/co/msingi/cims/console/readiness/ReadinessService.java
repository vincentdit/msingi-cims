package tz.co.msingi.cims.console.readiness;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.notification.MessagingAdminService;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import javax.net.ssl.SSLException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Go-live check for a college (b85): what must be in place before its staff, applicants and students use CIMS for real, read from the
 * college's own data in its tenant. Each check is OK, a WARNING (works, but something is missing) or MISSING (must be done before go-live),
 * with where it is put right. A check that cannot be read is a warning saying so, never a failure of the whole report.
 */
@Slf4j
@Service
public class ReadinessService {

    public enum Status { OK, WARNING, MISSING }

    public record Check(String area, String key, String label, Status status, String detail, String fix) {
    }

    public record Report(Long tenantId, String code, String name, String verdict, int missing, int warnings, int ok, List<Check> checks,
                         OffsetDateTime checkedAt) {
    }

    public record Summary(Long tenantId, String code, String name, String tenantStatus, String verdict, int missing, int warnings) {
    }

    private static final List<String> KEY_ROLES = List.of("REGISTRAR", "ADMISSIONS_OFFICER", "EXAMINATIONS_OFFICER", "BURSAR");

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final TenantWork work;
    private final MessagingAdminService messaging;
    private final TransactionTemplate tx;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public ReadinessService(JdbcTemplate jdbc, TenantRepository tenants, TenantWork work, MessagingAdminService messaging, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.tenants = tenants;
        this.work = work;
        this.messaging = messaging;
        this.tx = new TransactionTemplate(txm);
        this.tx.setReadOnly(true);
    }

    /** The full report for one college; withHttps also checks, from this server, that each of its addresses has a valid certificate. */
    public Report report(Long tenantId, boolean withHttps) {
        Tenant t = tx.execute(x -> tenants.findById(tenantId).orElseThrow(() -> new NotFoundException("Institution", tenantId)));
        List<Check> checks = new ArrayList<>(collegeChecks(t));
        checks.addAll(msingiChecks(t.getId()));
        if (withHttps) checks.addAll(httpsChecks(t.getId()));
        int missing = (int) checks.stream().filter(c -> c.status() == Status.MISSING).count();
        int warnings = (int) checks.stream().filter(c -> c.status() == Status.WARNING).count();
        return new Report(t.getId(), t.getCode(), t.getName(), verdict(missing, warnings), missing, warnings, checks.size() - missing - warnings,
                List.copyOf(checks), OffsetDateTime.now());
    }

    /**
     * The college's own view (its administrator's dashboard): the same checks without Msingi's contract, items only Msingi can put right
     * pointing to Help › Ask for help.
     */
    public Report forCollege(Long tenantId) {
        Report r = report(tenantId, false);
        List<Check> checks = r.checks().stream().filter(c -> !c.key().equals("contract")).map(c -> {
            String fix = c.fix();
            if (fix != null && (fix.startsWith("Console") || fix.startsWith("On the server") || fix.startsWith("DNS"))) {
                fix = "Msingi does this: ask through Help › Ask for help";
            }
            return new Check(c.area(), c.key(), c.label(), c.status(), c.detail(), fix);
        }).toList();
        int missing = (int) checks.stream().filter(c -> c.status() == Status.MISSING).count();
        int warnings = (int) checks.stream().filter(c -> c.status() == Status.WARNING).count();
        return new Report(r.tenantId(), r.code(), r.name(), verdict(missing, warnings), missing, warnings, checks.size() - missing - warnings, checks, r.checkedAt());
    }

    /** Every college with its verdict (without the HTTPS checks, which take a few seconds each). */
    public List<Summary> summaries() {
        List<Tenant> all = tx.execute(x -> tenants.findAll());
        List<Summary> out = new ArrayList<>();
        for (Tenant t : all) {
            Report r = report(t.getId(), false);
            out.add(new Summary(t.getId(), t.getCode(), t.getName(), t.getStatus(), r.verdict(), r.missing(), r.warnings()));
        }
        out.sort((a, b) -> a.code().compareToIgnoreCase(b.code()));
        return out;
    }

    static String verdict(int missing, int warnings) {
        return missing > 0 ? "NOT_READY" : warnings > 0 ? "READY_WITH_WARNINGS" : "READY";
    }

    // ------------------------------------------------------------------ inside the college (its tenant)

    private List<Check> collegeChecks(Tenant t) {
        List<Check> c = new ArrayList<>();
        // b455: a school (Ministry/NECTA) has nothing to do with NACTVET: no NACTVET IDs, no fetch from NACTVET, its tie is the schools register
        boolean school = t.isSchool();
        // each check in its own read-only transaction in the college's tenant: one that fails cannot spoil the others
        Inside check = (out, area, key, label, p) -> ReadinessService.check(out, area, key, label, () -> work.read(t, () -> {
            try {
                return p.run();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }));
        // people
        check.add(c, "People", "admin", "Institution administrator", () -> {
            long admins = count("""
                    select count(distinct u.id) from user_accounts u join user_roles r on r.user_id = u.id
                    where r.role = 'INSTITUTION_ADMIN' and u.status = 'ACTIVE'""");
            if (admins == 0) return miss("No active institution administrator", "Console › Institutions › this college: set up its administrator");
            long noMfa = count("""
                    select count(distinct u.id) from user_accounts u join user_roles r on r.user_id = u.id
                    where r.role = 'INSTITUTION_ADMIN' and u.status = 'ACTIVE' and u.mfa_enabled_at is null""");
            return noMfa > 0 ? warn(admins + " active; " + noMfa + " without two-step sign-in", "Each administrator turns it on under My account › Security")
                    : ok(admins + " active, all with two-step sign-in");
        });
        check.add(c, "People", "roles", "Key staff", () -> {
            List<String> missing = new ArrayList<>();
            for (String role : KEY_ROLES) {
                if (count("select count(*) from user_accounts u join user_roles r on r.user_id = u.id where r.role = ? and u.status = 'ACTIVE'", role) == 0) {
                    missing.add(human(role));
                }
            }
            return missing.isEmpty() ? ok("Registrar, admissions, examinations and bursar each have someone")
                    : warn("Nobody yet as " + String.join(", ", missing), "Administration › Users & roles");
        });
        // academic set-up
        check.add(c, "Academic", "year", "Current academic year", () -> {
            List<Map<String, Object>> y = jdbc.queryForList("select id, code from academic_years where is_current");
            if (y.isEmpty()) return miss("No academic year is marked current", "Academic › Academic calendar");
            long sems = count("select count(*) from semesters where academic_year_id = ?", y.get(0).get("id"));
            return sems == 0 ? warn(y.get(0).get("code") + " has no semesters with dates yet", "Academic › Academic calendar")
                    : ok(y.get(0).get("code") + " with " + sems + " semester" + (sems == 1 ? "" : "s"));
        });
        check.add(c, "Academic", "intakes", "Intakes", () -> {
            long n = count("select count(*) from intakes where active");
            return n == 0 ? miss("No active intake (September or March)", "Academic › Academic calendar") : ok(n + " active");
        });
        check.add(c, "Academic", "programmes", "Programmes", () -> {
            long n = count("select count(*) from programmes where active");
            if (n == 0) return miss("No active programme", "Admissions › Programmes, or programmes from NACTVET in the console");
            if (school) return ok(n + " active");
            List<String> noNactvet = jdbc.queryForList(PROGRAMMES + " select name from prog where not has_id order by name", String.class);
            return noNactvet.isEmpty() ? ok(n + " active, each with its NACTVET programme ID")
                    : warn(n + " active; without a NACTVET programme ID: " + list(noNactvet) + " (needed for NACTVET registration and TAMISEMI)",
                    "Admissions › Programmes");
        });
        check.add(c, "Academic", "curricula", "Curricula", () -> {
            List<String> none = jdbc.queryForList(PROGRAMMES + """
                    select name from prog p
                    where not exists (select 1 from curricula c where c.programme_id = p.id and c.status = 'APPROVED') order by name""", String.class);
            if (school) return none.isEmpty() ? ok("Every class has its subjects")
                    : warn("No subjects yet: " + list(none) + " (term registration, marks and school reports need them)", "Enrolment › Classes › Subjects");
            return none.isEmpty() ? ok("Every active programme has an approved curriculum")
                    : warn("No approved curriculum: " + list(none) + " (modules, registration and marks need one)", "Teaching › Curricula (or fetch from NACTVET)");
        });
        // money
        check.add(c, "Fees and payments", "fees", "Fee structures", () -> {
            List<String> none = jdbc.queryForList(PROGRAMMES + """
                    select name from prog p where not exists (
                      select 1 from fee_structures f join academic_years y on y.id = f.academic_year_id
                      where f.programme_id = p.id and y.is_current and f.status = 'APPROVED') order by name""", String.class);
            return none.isEmpty() ? ok("Every active programme has approved fees for the current year")
                    : warn("No approved fees this year for " + list(none), "Finance › Fees › Fee structures");
        });
        check.add(c, "Fees and payments", "payments", "How people pay", () -> {
            if (t.usesGepg()) {
                Map<String, Object> s = jdbc.queryForList("select gepg_sp_code, gepg_sub_sp_code from integration_settings").stream().findFirst().orElse(Map.of());
                return s.get("gepg_sp_code") == null ? miss("Government college: GePG service provider code not given", "Administration › Integrations › Settings")
                        : ok("GePG, service provider " + s.get("gepg_sp_code"));
            }
            long channels = count("select count(*) from payment_channels where active");
            long collect = count("select count(*) from collection_accounts where active");
            if (channels == 0 && collect == 0) return miss("No payment channel or collection account", "Administration › Integrations › Mobile money, or Finance › Payment channels");
            return ok((collect > 0 ? "Collection account active" : "") + (collect > 0 && channels > 0 ? "; " : "") + (channels > 0 ? channels + " payment channel(s)" : ""));
        });
        // communication
        check.add(c, "Communication", "sms", "SMS credit", () -> {
            long left = messaging.balance();
            return left <= 0 ? miss("No SMS left: verification codes, admission news and portal links will not go out", "Communication › Messages › Buy SMS")
                    : left < 500 ? warn(left + " SMS left", "Communication › Messages › Buy SMS") : ok(left + " SMS left");
        });
        check.add(c, "Communication", "sender", "SMS sender name", () -> {
            List<String> approved = jdbc.queryForList("select sender_id from sms_sender_names where status = 'APPROVED' order by decided_at desc", String.class);
            if (!approved.isEmpty()) return ok(approved.get(0));
            long asked = count("select count(*) from sms_sender_names where status in ('REQUESTED', 'SUBMITTED')");
            return warn(asked > 0 ? "Asked for, not approved yet: SMS go out under Msingi's name" : "None asked for: SMS go out under Msingi's name",
                    "Communication › Messages › Sender name");
        });
        // b377 (security assessment M-1): the bursar, registrar, examinations officer and others with wide rights should need a
        // code from an authenticator app as well as a password
        check.add(c, "Security", "mfa", "Two-step sign-in", () -> {
            List<String> p = jdbc.queryForList("select mfa_policy from security_settings", String.class);
            String policy = p.isEmpty() ? "OPTIONAL" : p.get(0);
            String privileged = tz.co.msingi.cims.platform.security.mfa.MfaPolicy.PRIVILEGED.stream().map(r -> "'" + r.name() + "'")
                    .collect(java.util.stream.Collectors.joining(","));
            long staff = count("select count(distinct u.id) from user_accounts u join user_roles r on r.user_id = u.id where u.status = 'ACTIVE' and u.user_type = 'STAFF'"
                    + ("ALL_STAFF".equals(policy) ? "" : " and r.role in (" + privileged + ")"));
            long on = count("select count(distinct u.id) from user_accounts u join user_roles r on r.user_id = u.id where u.status = 'ACTIVE' and u.user_type = 'STAFF'"
                    + " and u.mfa_enabled_at is not null" + ("ALL_STAFF".equals(policy) ? "" : " and r.role in (" + privileged + ")"));
            if ("OPTIONAL".equals(policy)) {
                return warn("Optional: administrators, finance, registry and examinations staff can sign in with a password only ("
                        + on + " of " + staff + " use an authenticator app)", "Administration › Security & privacy › Two-step sign-in: required for administrators…");
            }
            return ok(("ALL_STAFF".equals(policy) ? "Required for all staff" : "Required for administrators and key offices") + " (" + on + " of " + staff + " set up)");
        });
        // NACTVET
        // b477: every class of a school has a class teacher for the current year, who takes the morning register
        if (school) check.add(c, "Academic", "classTeachers", "Class teachers", () -> {
            List<String> none = jdbc.queryForList("""
                    select p.name from programmes p where p.active and not exists (select 1 from school_class_teachers t join academic_years y
                      on y.id = t.academic_year_id where t.class_id = p.id and y.is_current) order by p.name""", String.class);
            return none.isEmpty() ? ok("Every class has a class teacher")
                    : warn("No class teacher yet: " + list(none) + " (the class teacher takes the morning register)", "Teaching › Class register › Class teachers");
        });
        if (school) check.add(c, "Schools register", "register", "Schools register", () -> {
            List<Map<String, Object>> r = jdbc.queryForList(
                    "select coalesce(centre_number, '-') as centre, coalesce(registration_no, '-') as reg from schools where tenant_id = cims_current_tenant()");
            return r.isEmpty() ? miss("Not tied to its entry in the national schools register (NECTA centre and Ministry registration numbers)",
                    "Console › Schools register › this school › On CIMS: Link")
                    : ok("NECTA centre " + r.get(0).get("centre") + ", Ministry registration " + r.get(0).get("reg"));
        });
        else check.add(c, "NACTVET", "nactvet", "NACTVET link", () -> {
            long linked = count("select count(*) from nactvet_institutions where tenant_id = cims_current_tenant()");
            if (linked == 0) return miss("Not linked to its NACTVET institution record", "Console › Institutions › this college › Programmes from NACTVET");
            String account = jdbc.queryForList("select nactvet_user_account from integration_settings", String.class).stream().findFirst().orElse(null);
            return account == null || account.isBlank() ? warn("Linked; NACTVET user account not given (needed to register students)",
                    "Administration › Integrations › NACTVET registration") : ok("Linked; user account " + account);
        });
        // students
        check.add(c, "Students", "students", "Students", () -> {
            long active = count("select count(*) from students where status = 'ACTIVE'");
            if (active == 0) return warn("No active students yet", school ? "Enrolment › Requests for places, or Administration › Data import"
                    : "Students › NACTVET numbers, or Administration › Data import");
            long noPhone = count("select count(*) from students where status = 'ACTIVE' and (phone is null or phone = '')");
            long signedIn = count("""
                    select count(*) from students s join user_accounts u on u.id = s.user_id where s.status = 'ACTIVE' and u.last_login_at is not null""");
            String d = active + " active; " + signedIn + " have signed in to the portal";
            if (school) return noPhone > 0 ? warn(active + " active; " + noPhone + " without a parent's phone", "Students › the pupil › Contact details")
                    : ok(active + " active, each with a parent's phone");
            return noPhone > 0 ? warn(d + "; " + noPhone + " without a phone", "Students › Portal sign-in › Download the list") : ok(d);
        });
        // the college's face
        check.add(c, "Appearance", "brand", "Logo and principal", () -> {
            List<String> missing = new ArrayList<>();
            if (count("select count(*) from institution_photos where kind = 'LOGO'") == 0) missing.add("logo");
            if (count("select count(*) from institution_photos where kind = 'CAMPUS'") == 0) missing.add("campus photo");
            if (t.getContactEmail() == null || t.getContactPhone() == null) missing.add("contact email or phone");
            return missing.isEmpty() ? ok("Logo, campus photo and contacts in place")
                    : warn("Missing: " + String.join(", ", missing) + " (letters, receipts and the portal show them)", "Administration › Institution");
        });
        check.add(c, "Appearance", "principal", "Principal's signature", () -> {
            List<Map<String, Object>> p = jdbc.queryForList("select name, signature is not null as sig from institution_signatories order by id desc limit 1");
            if (p.isEmpty()) return warn("No principal: letters and certificates go out unsigned", "Administration › Institution › Principal");
            return Boolean.TRUE.equals(p.get(0).get("sig")) ? ok(String.valueOf(p.get(0).get("name")))
                    : warn(p.get(0).get("name") + ", without a signature", "Administration › Institution › Principal");
        });
        return c;
    }

    // ------------------------------------------------------------------ Msingi's side

    private List<Check> msingiChecks(Long tenantId) {
        List<Check> c = new ArrayList<>();
        check(c, "Msingi", "contract", "Contract and menu plan", () -> tx.execute(x -> {
            List<Map<String, Object>> k = jdbc.queryForList("""
                    select c.start_date, (select m.name from menu_plans m where m.id = c.menu_plan_id) as plan from billing_contracts c
                    where c.tenant_id = ? and c.status = 'ACTIVE'""", tenantId);
            if (k.isEmpty()) return warn("No contract in force: nothing is invoiced", "Console › Billing › this college › Contract");
            return k.get(0).get("plan") == null ? warn("In force since " + k.get(0).get("start_date") + "; no menu plan, so every part of CIMS is on",
                    "Console › Billing › this college › Contract") : ok("In force since " + k.get(0).get("start_date") + ", plan " + k.get(0).get("plan"));
        }));
        check(c, "Msingi", "domains", "Web address", () -> tx.execute(x -> {
            List<String> hosts = jdbc.queryForList("select host from tenant_domains where tenant_id = ? order by id", String.class, tenantId);
            return hosts.isEmpty() ? miss("No web address", "Console › Institutions › this college") : ok(String.join(", ", hosts));
        }));
        return c;
    }

    /** From this server: each address answers over HTTPS with a certificate browsers trust. */
    private List<Check> httpsChecks(Long tenantId) {
        List<Check> c = new ArrayList<>();
        List<String> hosts = tx.execute(x -> jdbc.queryForList("select host from tenant_domains where tenant_id = ? order by id", String.class, tenantId));
        for (String host : hosts) {
            if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".test") || !host.contains(".")) continue;
            check(c, "Msingi", "https:" + host, "HTTPS for " + host, () -> {
                try {
                    HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create("https://" + host + "/actuator/health/liveness")).timeout(Duration.ofSeconds(8))
                            .GET().build(), HttpResponse.BodyHandlers.discarding());
                    return ok("Certificate trusted (answered " + r.statusCode() + ")");
                } catch (SSLException e) {
                    return miss("The certificate is not valid for " + host + " (" + e.getMessage() + "): browsers show Not secure",
                            "On the server: deploy/scripts/certs.sh add " + host);
                } catch (Exception e) {
                    if (e.getCause() instanceof SSLException s) {
                        return miss("The certificate is not valid for " + host + " (" + s.getMessage() + "): browsers show Not secure",
                                "On the server: deploy/scripts/certs.sh add " + host);
                    }
                    return warn("Could not reach " + host + " from the server (" + e.getClass().getSimpleName() + "); check it in a browser",
                            "DNS must point at the server; then deploy/scripts/certs.sh add " + host);
                }
            });
        }
        return c;
    }

    // ------------------------------------------------------------------ helpers

    private record Result(Status status, String detail, String fix) {
    }

    private interface Probe {
        Result run() throws Exception;
    }

    private interface Inside {
        void add(List<Check> out, String area, String key, String label, Probe p);
    }

    private static void check(List<Check> out, String area, String key, String label, Probe p) {
        Result r;
        try {
            r = p.run();
        } catch (Exception e) {
            log.warn("Go-live check {} could not be read: {}", key, e.getMessage());
            r = new Result(Status.WARNING, "Could not be checked (" + e.getClass().getSimpleName() + ")", null);
        }
        out.add(new Check(area, key, label, r.status(), r.detail(), r.status() == Status.OK ? null : r.fix()));
    }

    private static Result ok(String detail) {
        return new Result(Status.OK, detail, null);
    }

    private static Result warn(String detail, String fix) {
        return new Result(Status.WARNING, detail, fix);
    }

    private static Result miss(String detail, String fix) {
        return new Result(Status.MISSING, detail, fix);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    /**
     * The college's active programmes by the name NACTVET registered them under (its own name when NACTVET's catalogue does not
     * have it), and whether CIMS knows the NACTVET programme ID: given on the programme, or found in the catalogue from the code
     * an imported programme kept (as NactvetCurriculumImporter.nactvetIdOf finds it). Programme codes are not shown.
     */
    private static final String PROGRAMMES = """
            with prog as (
              select p.id, coalesce(np.name, p.name) as name,
                     (nullif(p.nactvet_programme_id, '') is not null or np.nactvet_programme_id is not null) as has_id
              from programmes p
              left join lateral (
                select n.name, n.nactvet_programme_id from nactvet_programmes n join nactvet_institutions ni on ni.id = n.institution_id
                where ni.tenant_id = cims_current_tenant() and n.nactvet_programme_id is not null
                  and (n.nactvet_programme_id = nullif(p.nactvet_programme_id, '')
                       or (nullif(p.nactvet_programme_id, '') is null and (n.nactvet_programme_id = p.nactvet_code
                           or (length(coalesce(p.nactvet_code, '')) >= 8 and n.nactvet_programme_id like p.nactvet_code || '%'))))
                order by n.active desc limit 1) np on true
              where p.active)
            """;

    private static String list(List<String> codes) {
        return codes.size() <= 4 ? String.join(", ", codes) : String.join(", ", codes.subList(0, 4)) + " and " + (codes.size() - 4) + " more";
    }

    private static String human(String role) {
        return switch (role) {
            case "REGISTRAR" -> "registrar";
            case "ADMISSIONS_OFFICER" -> "admissions officer";
            case "EXAMINATIONS_OFFICER" -> "examinations officer";
            case "BURSAR" -> "bursar";
            default -> role.toLowerCase().replace('_', ' ');
        };
    }

}
