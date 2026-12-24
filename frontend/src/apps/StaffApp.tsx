/** The staff part of CIMS, loaded only when someone opens it (keeps the admission portal small on phones). */
import { useInstitution } from '../components/InstitutionContext';
import { Navigate, Route, Routes } from 'react-router-dom';
import { RequireAuth } from '../auth/session';
import StaffLayout from '../components/StaffLayout';
import { lazy, type ComponentType } from 'react';

/**
 * b418: each page is downloaded when it is first opened, not all with the back-office: a lecturer's first screen no longer waits
 * for the bursary's, the registry's and the rest (1.6 MB before). StaffLayout shows a progress bar while a page arrives.
 */
/* eslint-disable @typescript-eslint/no-explicit-any */
function page(load: () => Promise<any>, name = 'default'): ComponentType<any> {
  return lazy(() => load().then((m) => ({ default: m[name] as ComponentType<any> })));
}
/* eslint-enable @typescript-eslint/no-explicit-any */


const HelpdeskPage = page(() => import('../pages/staff/HelpdeskPages'), 'HelpdeskPage');
const HelpdeskTicketPage = page(() => import('../pages/staff/HelpdeskPages'), 'HelpdeskTicketPage');
const StaffHelpPage = page(() => import('../pages/staff/HelpdeskPages'), 'StaffHelpPage');
const InstitutionPage = page(() => import('../pages/staff/InstitutionPage'));
const UsersPage = page(() => import('../pages/staff/UsersPage'));
const MsingiSubscriptionPage = page(() => import('../pages/staff/MsingiSubscriptionPage'));
const AuditPage = page(() => import('../pages/staff/AuditPage'));
const ApprovalsPage = page(() => import('../pages/staff/ApprovalsPage'));
const SecurityPage = page(() => import('../pages/staff/SecurityPages'));
const LetterTemplatesPage = page(() => import('../pages/staff/LetterTemplatesPage'));
const ImportsPage = page(() => import('../pages/staff/ImportsPage'));
const StaffIntegrationsPage = page(() => import('../pages/staff/IntegrationsPage'));
const AlumniPage = page(() => import('../pages/staff/AlumniPage'));
const NactvetReturnsPage = page(() => import('../pages/staff/NactvetReturnsPage'));
const NactvetVerifiedPage = page(() => import('../pages/staff/NactvetVerifiedPage'));
const ExternalSelectionsPage = page(() => import('../pages/staff/ExternalSelectionsPage'));
const VerificationsPage = page(() => import('../pages/staff/VerificationsPage'));
const ResultTrendsPage = page(() => import('../pages/staff/ResultTrendsPage'));
const NactvetMarksPage = page(() => import('../pages/staff/NactvetMarksPage'));
const ChangePasswordPage = page(() => import('../pages/staff/ChangePasswordPage'));
const MarksPage = page(() => import('../pages/staff/MarksPages'), 'MarksPage');
const OfferingPage = page(() => import('../pages/staff/MarksPages'), 'OfferingPage');
const RegulationsPage = page(() => import('../pages/staff/ResultsPages'), 'RegulationsPage');
const ResultSheetPage = page(() => import('../pages/staff/ResultsPages'), 'ResultSheetPage');
const ResultSheetsPage = page(() => import('../pages/staff/ResultsPages'), 'ResultSheetsPage');
const AmendmentsPage = page(() => import('../pages/staff/ExamRecordsPages'), 'AmendmentsPage');
const AttendancePage = page(() => import('../pages/staff/TeachingPages'), 'AttendancePage');
const TeachingPage = page(() => import('../pages/staff/TeachingPages'), 'TeachingPage');
const CheckInScreenPage = page(() => import('../pages/staff/MyTeachingPages'), 'CheckInScreenPage');
const MyTeachingPage = page(() => import('../pages/staff/MyTeachingPages'), 'MyTeachingPage');
const CompetencePage = page(() => import('../pages/staff/CompetencePages'), 'CompetencePage');
const CompetenceUnitPage = page(() => import('../pages/staff/CompetencePages'), 'CompetenceUnitPage');
const FinanceOverviewPage = page(() => import('../pages/staff/FinanceOverviewPages'), 'FinanceOverviewPage');
const SponsorDetailPage = page(() => import('../pages/staff/FinanceOverviewPages'), 'SponsorDetailPage');
const SponsorsPage = page(() => import('../pages/staff/FinanceOverviewPages'), 'SponsorsPage');
const EligibilityPage = page(() => import('../pages/staff/EligibilityPages'), 'EligibilityPage');
const OfferingEligibilityPage = page(() => import('../pages/staff/EligibilityPages'), 'OfferingEligibilityPage');
const ClearancePage = page(() => import('../pages/staff/ClearancePages'), 'ClearancePage');
const GraduationPage = page(() => import('../pages/staff/GraduationPages'), 'GraduationPage');
const GraduationsPage = page(() => import('../pages/staff/GraduationPages'), 'GraduationsPage');
const HostelPage = page(() => import('../pages/staff/HostelPages'), 'HostelPage');
const IptPage = page(() => import('../pages/staff/IptPages'), 'IptPage');
const QualificationChecksPage = page(() => import('../pages/staff/QualificationChecks'), 'QualificationChecksPage');
const EntryTestPage = page(() => import('../pages/staff/EntryTestPage'));
const ExamTimetablePage = page(() => import('../pages/staff/TimetablePages'), 'ExamTimetablePage');
const TimetablePage = page(() => import('../pages/staff/TimetablePages'), 'TimetablePage');
const NoticesPage = page(() => import('../pages/staff/NoticesPage'));
const MessagingPage = page(() => import('../pages/staff/MessagingPage'));
const ExecutivePage = page(() => import('../pages/staff/ExecutivePage'));
const SuggestionsPage = page(() => import('../pages/staff/SuggestionsPage'));
const GroupPage = page(() => import('../pages/staff/GroupPage'));
const DashboardPage = page(() => import('../pages/staff/DashboardPage'));
const ReportsPage = page(() => import('../pages/staff/ReportsPage'));
const AlmanacPage = page(() => import('../pages/staff/AlmanacPage'));
const OrganisationPage = page(() => import('../pages/staff/OrganisationPage'));
const CalendarPage = page(() => import('../pages/staff/AcademicPages'), 'CalendarPage');
const CurriculaPage = page(() => import('../pages/staff/AcademicPages'), 'CurriculaPage');
const CurriculumEditorPage = page(() => import('../pages/staff/AcademicPages'), 'CurriculumEditorPage');
const SemesterRegistrationsPage = page(() => import('../pages/staff/SemesterRegistrationsPage'));
const HealthInsurancePage = page(() => import('../pages/staff/HealthInsurancePage'));
const SelectionPage = page(() => import('../pages/staff/SelectionPage'));
const VerificationPage = page(() => import('../pages/staff/VerificationPage'));
const HandoverPage = page(() => import('../pages/staff/RegistryPages'), 'HandoverPage');
const StudentDetailPage = page(() => import('../pages/staff/RegistryPages'), 'StudentDetailPage');
const StudentsPage = page(() => import('../pages/staff/RegistryPages'), 'StudentsPage');
const StatusChangesPage = page(() => import('../pages/staff/StatusAndCards'), 'StatusChangesPage');
const TransfersPage = page(() => import('../pages/staff/TransferPages'), 'TransfersPage');
const AppealsPage = page(() => import('../pages/staff/ExamsOfficePages'), 'AppealsPage');
const ExamsOfficePage = page(() => import('../pages/staff/ExamsOfficePages'), 'ExamsOfficePage');
const FinancePage = page(() => import('../pages/staff/FinancePages'));
const ApplicationsPage = page(() => import('../pages/staff/StaffPages'), 'ApplicationsPage');
const ProgrammesPage = page(() => import('../pages/staff/StaffPages'), 'ProgrammesPage');
const SchoolClassesPage = page(() => import('../pages/staff/SchoolClassesPage'));
const StaffLoginPage = page(() => import('../pages/staff/StaffPages'), 'StaffLoginPage');
const WindowDetailPage = page(() => import('../pages/staff/StaffPages'), 'WindowDetailPage');
const WindowsPage = page(() => import('../pages/staff/StaffPages'), 'WindowsPage');
const EnrolmentRequestsPage = page(() => import('../pages/staff/EnrolmentRequestsPage'));
const SchoolReportsPage = page(() => import('../pages/staff/SchoolReportsPage'));
const ClassRegisterPage = page(() => import('../pages/staff/ClassRegisterPage'));
const LeavingCertificatesPage = page(() => import('../pages/staff/LeavingCertificatesPage'));
const MaterialsPage = page(() => import('../pages/staff/MaterialsPage'));
const LibraryPage = page(() => import('../pages/staff/LibraryPage'));
const HrPage = page(() => import('../pages/staff/HrPages'), 'HrPage');
const StaffMemberPage = page(() => import('../pages/staff/HrPages'), 'StaffMemberPage');
const LeavePage = page(() => import('../pages/staff/LeavePage'));
const PayrollPage = page(() => import('../pages/staff/PayrollPages'));
const MyPayslipsPage = page(() => import('../pages/staff/PayrollPages'), 'MyPayslipsPage');
const PayrollRunPage = page(() => import('../pages/staff/PayrollPages'), 'PayrollRunPage');
const QualityPage = page(() => import('../pages/staff/QualityPages'));
const QualityRoundPage = page(() => import('../pages/staff/QualityPages'), 'QualityRoundPage');
const StandardsPage = page(() => import('../pages/staff/StandardsPage'));
const BiometricPage = page(() => import('../pages/staff/BiometricPage'));
const StaffAttendancePage = page(() => import('../pages/staff/StaffAttendancePage'));
const WelfarePage = page(() => import('../pages/staff/WelfarePages'));
const DisciplineCasePage = page(() => import('../pages/staff/WelfarePages'), 'DisciplineCasePage');
const ProcurementPage = page(() => import('../pages/staff/ProcurementPages'));
const PurchaseOrderPage = page(() => import('../pages/staff/ProcurementPages'), 'PurchaseOrderPage');
const RequisitionPage = page(() => import('../pages/staff/ProcurementPages'), 'RequisitionPage');
const AssetsPage = page(() => import('../pages/staff/AssetsPage'));

export default function StaffApp() {
  return (
    <Routes>
      <Route path="login" element={<StaffLoginPage />} />
      <Route element={<RequireAuth realm="staff"><StaffLayout /></RequireAuth>}>
        <Route index element={<DashboardPage />} />
        <Route path="applications" element={<ApplicationsPage />} />
        <Route path="enrolment-requests" element={<EnrolmentRequestsPage />} />
        <Route path="term-reports" element={<SchoolReportsPage />} />
        <Route path="class-register" element={<ClassRegisterPage />} />
        <Route path="leaving-certificates" element={<LeavingCertificatesPage />} />
        <Route path="windows" element={<WindowsPage />} />
        <Route path="windows/:id" element={<WindowDetailPage />} />
        <Route path="windows/:id/selection" element={<SelectionPage />} />
        <Route path="windows/:id/qualification-checks" element={<QualificationChecksPage />} />
        <Route path="windows/:id/verification" element={<VerificationPage />} />
        <Route path="windows/:id/handover" element={<HandoverPage />} />
        <Route path="windows/:id/entry-test" element={<EntryTestPage />} />
        <Route path="students" element={<StudentsPage />} />
        <Route path="students/:id" element={<StudentDetailPage />} />
        <Route path="status-changes" element={<StatusChangesPage />} />
        <Route path="transfers" element={<TransfersPage />} />
        <Route path="semester-registrations" element={<SemesterRegistrationsPage />} />
        <Route path="health-insurance" element={<HealthInsurancePage />} />
        <Route path="helpdesk" element={<HelpdeskPage />} />
        <Route path="helpdesk/:id" element={<HelpdeskTicketPage />} />
        <Route path="help" element={<StaffHelpPage />} />
        <Route path="calendar" element={<CalendarPage />} />
        <Route path="almanac" element={<AlmanacPage />} />
        <Route path="organisation" element={<OrganisationPage />} />
        <Route path="marks" element={<MarksPage />} />
        <Route path="marks/:id" element={<OfferingPage />} />
        <Route path="teaching" element={<TeachingPage />} />
        <Route path="teaching/:id" element={<AttendancePage />} />
        <Route path="teaching/check-in/:sessionId" element={<CheckInScreenPage />} />
        <Route path="my-teaching" element={<MyTeachingPage />} />
        <Route path="timetable" element={<TimetablePage />} />
        <Route path="exam-timetable" element={<ExamTimetablePage />} />
        <Route path="competence" element={<CompetencePage />} />
        <Route path="competence/:id" element={<CompetenceUnitPage />} />
        <Route path="eligibility" element={<EligibilityPage />} />
        <Route path="eligibility/:id" element={<OfferingEligibilityPage />} />
        <Route path="clearance" element={<ClearancePage />} />
        <Route path="hostels" element={<HostelPage />} />
        <Route path="ipt" element={<IptPage />} />
        <Route path="graduations" element={<GraduationsPage />} />
        <Route path="graduations/:id" element={<GraduationPage />} />
        <Route path="results" element={<ResultSheetsPage />} />
        <Route path="results/:id" element={<ResultSheetPage />} />
        <Route path="results-trends" element={<ResultTrendsPage />} />
        <Route path="nactvet-marks" element={<NactvetMarksPage />} />
        <Route path="exams-office" element={<ExamsOfficePage />} />
        <Route path="appeals" element={<AppealsPage />} />
        <Route path="regulations" element={<RegulationsPage />} />
        <Route path="amendments" element={<AmendmentsPage />} />
        <Route path="curricula" element={<CurriculaPage />} />
        <Route path="curricula/:id" element={<CurriculumEditorPage />} />
        <Route path="finance" element={<FinancePage section="setup" />} />
        <Route path="collections" element={<FinancePage key="collections" section="collections" />} />
        <Route path="finance-overview" element={<FinanceOverviewPage />} />
        <Route path="sponsors" element={<SponsorsPage />} />
        <Route path="sponsors/:id" element={<SponsorDetailPage />} />
        <Route path="waivers" element={<Navigate to="/staff/collections?tab=waivers" replace />} />
        <Route path="notices" element={<NoticesPage />} />
        <Route path="messages" element={<MessagingPage />} />
        <Route path="reports" element={<ReportsPage />} />
        <Route path="programmes" element={<ClassesOrProgrammes />} />
        <Route path="institution" element={<InstitutionPage />} />
        <Route path="users" element={<UsersPage />} />
        <Route path="msingi-subscription" element={<MsingiSubscriptionPage />} />
        <Route path="audit" element={<AuditPage />} />
        <Route path="approvals" element={<ApprovalsPage />} />
        <Route path="executive" element={<ExecutivePage />} />
        <Route path="suggestions" element={<SuggestionsPage />} />
        <Route path="group" element={<GroupPage />} />
        <Route path="password" element={<ChangePasswordPage />} />
        <Route path="security" element={<SecurityPage />} />
        <Route path="letters" element={<LetterTemplatesPage />} />
        <Route path="imports" element={<ImportsPage />} />
        <Route path="integrations" element={<StaffIntegrationsPage />} />
        <Route path="alumni" element={<AlumniPage />} />
        <Route path="nactvet-returns" element={<NactvetReturnsPage />} />
        <Route path="nactvet-verified" element={<NactvetVerifiedPage />} />
        <Route path="external-selections" element={<ExternalSelectionsPage />} />
        <Route path="verifications" element={<VerificationsPage />} />
        <Route path="my-teaching/materials/:offeringId" element={<MaterialsPage />} />
        <Route path="library" element={<LibraryPage />} />
        <Route path="hr" element={<HrPage />} />
        <Route path="hr/:id" element={<StaffMemberPage />} />
        <Route path="leave" element={<LeavePage />} />
        <Route path="assets" element={<AssetsPage />} />
        <Route path="payroll" element={<PayrollPage />} />
        <Route path="payroll/runs/:id" element={<PayrollRunPage />} />
        <Route path="payslips" element={<MyPayslipsPage />} />
        <Route path="quality" element={<QualityPage />} />
        <Route path="standards" element={<StandardsPage />} />
        <Route path="biometric" element={<BiometricPage />} />
        <Route path="staff-attendance" element={<StaffAttendancePage />} />
        <Route path="quality/rounds/:id" element={<QualityRoundPage />} />
        <Route path="welfare" element={<WelfarePage />} />
        <Route path="welfare/cases/:id" element={<DisciplineCasePage />} />
        <Route path="procurement" element={<ProcurementPage />} />
        <Route path="procurement/requisitions/:id" element={<RequisitionPage />} />
        <Route path="procurement/orders/:id" element={<PurchaseOrderPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/staff" replace />} />
    </Routes>
  );
}

/** b450: a school sets up its classes (name, code, places); a college its NACTVET programmes. */
function ClassesOrProgrammes() {
  return useInstitution().kind === 'SCHOOL' ? <SchoolClassesPage /> : <ProgrammesPage />;
}
