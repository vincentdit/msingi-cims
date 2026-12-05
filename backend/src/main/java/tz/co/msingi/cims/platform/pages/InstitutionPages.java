package tz.co.msingi.cims.platform.pages;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The parts of CIMS an institution's staff see as menu items, as Msingi can turn them on and off per institution. Each names the API
 * paths only it uses (staff and student portal): when the part is off those are refused too. Parts whose data other pages share
 * (students, programmes, marks …) only leave the menu, so the rest of CIMS keeps working. A few are always on, so an institution can
 * always run its users and reach Msingi.
 */
public final class InstitutionPages {

    private InstitutionPages() {
    }

    public record Page(String key, String group, String label, boolean alwaysOn, List<String> apiPaths) {
    }

    public static final List<Page> ALL = List.of(
            p("dashboard", "", "Dashboard", true),
            p("approvals", "", "Approvals", false, "/api/approvals"),
            p("reports", "", "Reports", false, "/api/reports"),
            p("almanac", "Institution", "Almanac", false),
            p("organisation", "Institution", "Organisation structure", false),
            p("windows", "Admissions", "Admission windows", false),
            p("applications", "Admissions", "Applicants", false, "/api/admission/applications"),
            p("programmes", "Admissions", "Programmes", false),
            p("nactvetVerified", "Admissions", "NACTVET verification results", false, "/api/admission/nactvet-verified"),
            p("externalSelections", "Admissions", "Selected by other bodies", false, "/api/admission/external-eligibility"),
            p("students", "Registry", "Students", false),
            p("statusChanges", "Registry", "Status changes", false),
            p("transfers", "Registry", "Transfers", false, "/api/registry/transfers", "/api/student/transfers", "/api/student/transfer-options"),
            p("semesterRegistrations", "Registry", "Semester registration", false, "/api/registry/semester-registrations"),
            p("healthInsurance", "Registry", "Health insurance", false, "/api/health-covers", "/api/nhif-setup", "/api/student/health-cover"),
            p("graduations", "Registry", "Graduation", false, "/api/graduations"),
            p("alumni", "Registry", "Alumni", false, "/api/alumni", "/api/tracer-surveys", "/api/student/alumni"),
            p("nactvetReturns", "Registry", "NACTVET returns", false, "/api/nactvet-returns", "/api/nactvet-registration", "/api/nactvet-students"),
            p("verifications", "Registry", "Document checks", false, "/api/document-verifications"),
            p("myTeaching", "Teaching", "My teaching", false, "/api/teaching/mine"),
            p("timetable", "Teaching", "Timetable", false, "/api/timetable/semesters", "/api/timetable/slots", "/api/timetable/venues"),
            p("calendar", "Teaching", "Academic calendar", false),
            p("curricula", "Teaching", "Curricula", false),
            p("teaching", "Teaching", "Teaching & attendance", false),
            p("marks", "Teaching", "Marks", false),
            p("competence", "Teaching", "Competence (NVA)", false, "/api/competence", "/api/student/competence"),
            p("quality", "Teaching", "Quality assurance", false, "/api/qa", "/api/student/evaluations"),
            p("examsOffice", "Examinations", "Examinations office", false, "/api/exams/office"),
            p("examTimetable", "Examinations", "Exam timetable", false, "/api/timetable/exams"),
            p("eligibility", "Examinations", "Exam eligibility", false, "/api/exams/eligibility", "/api/exams/exemptions"),
            p("results", "Examinations", "Results", false),
            p("nactvetMarks", "Examinations", "Marks at NACTVET", false, "/api/exams/nactvet-marks/checks", "/api/exams/nactvet-marks/comparison",
                    "/api/exams/nactvet-marks/workbook"),
            p("appeals", "Examinations", "Remarks & appeals", false, "/api/exams/appeals", "/api/student/appeals"),
            p("amendments", "Examinations", "Result amendments", false, "/api/exams/amendments"),
            p("regulations", "Examinations", "Exam regulations", false),
            p("clearance", "Student services", "Clearance", false, "/api/clearance", "/api/student/clearance"),
            p("hostels", "Student services", "Hostels", false, "/api/hostel", "/api/student/hostel"),
            p("ipt", "Student services", "Industrial training", false, "/api/ipt", "/api/student/ipt", "/api/public/ipt-assessment"),
            p("library", "Student services", "Library", false, "/api/library", "/api/student/library"),
            p("welfare", "Student services", "Discipline and welfare", false, "/api/welfare", "/api/discipline", "/api/student/welfare", "/api/student/discipline"),
            p("leave", "Staff and property", "Leave", false, "/api/leave", "/api/my/leave"),
            p("payslips", "Staff and property", "My payslips", false, "/api/my/payslips"),
            p("hr", "Staff and property", "Human resources", false, "/api/hr"),
            p("payroll", "Staff and property", "Payroll", false, "/api/payroll"),
            p("procurement", "Staff and property", "Procurement", false, "/api/procurement"),
            p("assets", "Staff and property", "Assets and stores", false, "/api/assets", "/api/asset-verifications", "/api/asset-verification-lines", "/api/stores"),
            p("financeOverview", "Finance", "Finance overview", false, "/api/finance/dashboard"),
            p("finance", "Finance", "Fee setup and collections", false),
            p("sponsors", "Finance", "Sponsors", false, "/api/finance/sponsors", "/api/finance/sponsor-invoices", "/api/finance/sponsorships"),
            p("waivers", "Finance", "Waivers, refunds & transfers", false, "/api/finance/adjustments"),
            p("notices", "Communication", "Notices", false, "/api/notices", "/api/student/notices"),
            p("messages", "Communication", "Messages", false, "/api/messaging"),
            p("helpdesk", "Help", "Helpdesk", false, "/api/helpdesk"),
            p("help", "Help", "Ask for help", true),
            p("users", "Administration", "Users & roles", true),
            p("audit", "Administration", "Audit trail", false, "/api/audit"),
            p("imports", "Administration", "Data import", false, "/api/imports"),
            p("letters", "Administration", "Letter wording", false, "/api/letter-templates"),
            p("integrations", "Administration", "Integrations", false),
            p("security", "Administration", "Security & privacy", true),
            p("institution", "Administration", "Institution", true),
            p("subscription", "Administration", "Msingi subscription", true));

    public static final Map<String, Page> BY_KEY;

    static {
        Map<String, Page> m = new LinkedHashMap<>();
        ALL.forEach(x -> m.put(x.key(), x));
        BY_KEY = Map.copyOf(m);
    }

    /** Why a part is off, as the institution's staff read it. */
    public static final Map<String, String> REASONS = Map.of(
            "NOT_SUBSCRIBED", "Not part of the college's subscription",
            "NOT_PAID", "Turned off until the Msingi invoice is paid",
            "NOT_READY", "Not set up for the college yet",
            "NOT_USED", "Not used by the college",
            "COLLEGE_ASKED", "Turned off at the college's request",
            "OTHER", "Turned off by Msingi");

    private static Page p(String key, String group, String label, boolean alwaysOn, String... api) {
        return new Page(key, group, label, alwaysOn, List.of(api));
    }

    /** The part an API path belongs to, if only one part uses it. */
    public static Page owning(String path) {
        for (Page page : ALL) {
            for (String p : page.apiPaths()) {
                if (path.equals(p) || path.startsWith(p + "/")) return page;
            }
        }
        return null;
    }
}
