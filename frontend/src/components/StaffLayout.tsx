import ExecutiveIcon from '@mui/icons-material/InsightsOutlined';
import TwoStepNudge from './TwoStepNudge';
import SuggestionIcon from '@mui/icons-material/LightbulbOutlined';
import GroupIcon from '@mui/icons-material/AccountTreeOutlined';
import AccessTimeIcon from '@mui/icons-material/AccessTime';
import FingerprintIcon from '@mui/icons-material/Fingerprint';
import SubscriptionIcon from '@mui/icons-material/ReceiptLongOutlined';
import SupportAgentIcon from '@mui/icons-material/SupportAgent';
import HelpIcon from '@mui/icons-material/HelpOutline';
import AssignmentIcon from '@mui/icons-material/AssignmentInd';
import BadgeIcon from '@mui/icons-material/Badge';
import CampaignIcon from '@mui/icons-material/Campaign';
import SwapHorizIcon from '@mui/icons-material/SwapHoriz';
import MoveUpIcon from '@mui/icons-material/MoveUp';
import SmsIcon from '@mui/icons-material/Sms';
import AssessmentIcon from '@mui/icons-material/Assessment';
import PaymentsIcon from '@mui/icons-material/Payments';
import DashboardIcon from '@mui/icons-material/SpaceDashboard';
import EventIcon from '@mui/icons-material/EventAvailable';
import LogoutIcon from '@mui/icons-material/Logout';
import MenuIcon from '@mui/icons-material/Menu';
import SchoolIcon from '@mui/icons-material/School';
import MarksIcon from '@mui/icons-material/EditNote';
import ResultsIcon from '@mui/icons-material/FactCheck';
import RulesIcon from '@mui/icons-material/Rule';
import NactvetMarksIcon from '@mui/icons-material/CompareArrows';
import AmendIcon from '@mui/icons-material/PublishedWithChanges';
import CalendarIcon from '@mui/icons-material/CalendarMonth';
import CurriculumIcon from '@mui/icons-material/MenuBook';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import HealthIcon from '@mui/icons-material/HealthAndSafety';
import TeachingIcon from '@mui/icons-material/CoPresent';
import MyTeachingIcon from '@mui/icons-material/LocalLibrary';
import CompetenceIcon from '@mui/icons-material/Construction';
import FinanceIcon from '@mui/icons-material/QueryStats';
import SponsorIcon from '@mui/icons-material/VolunteerActivism';
import WaiverIcon from '@mui/icons-material/ReceiptLong';
import EligibleIcon from '@mui/icons-material/VerifiedUser';
import ClearanceIcon from '@mui/icons-material/TaskAlt';
import GraduationIcon from '@mui/icons-material/WorkspacePremium';
import HostelIcon from '@mui/icons-material/Bed';
import IptIcon from '@mui/icons-material/Engineering';
import InstitutionIcon from '@mui/icons-material/AccountBalance';
import UsersIcon from '@mui/icons-material/ManageAccounts';
import AuditIcon from '@mui/icons-material/Policy';
import ApprovalsIcon from '@mui/icons-material/Inbox';
import OfficeIcon from '@mui/icons-material/FactCheck';
import AppealIcon from '@mui/icons-material/Gavel';
import LibraryIcon from '@mui/icons-material/LocalLibraryOutlined';
import LeaveIcon from '@mui/icons-material/BeachAccessOutlined';
import HrIcon from '@mui/icons-material/BadgeOutlined';
import AssetsIcon from '@mui/icons-material/Inventory2Outlined';
import { Badge } from '@mui/material';
import AttentionBell, { type AttentionItem } from './AttentionBell';
import KeyIcon from '@mui/icons-material/Key';
import SecurityIcon from '@mui/icons-material/Security';
import LetterIcon from '@mui/icons-material/HistoryEdu';
import IntegrationIcon from '@mui/icons-material/Hub';
import AlumniIcon from '@mui/icons-material/Diversity3';
import ReturnsIcon from '@mui/icons-material/Outbox';
import VerifiedIcon from '@mui/icons-material/VerifiedUser';
import NactvetVerifiedIcon from '@mui/icons-material/PlaylistAddCheck';
import ExternalSelectionsIcon from '@mui/icons-material/GroupAdd';
import ImportIcon from '@mui/icons-material/DriveFolderUpload';
import TimetableIcon from '@mui/icons-material/ViewWeek';
import ExamTimetableIcon from '@mui/icons-material/EventNote';
import AlmanacIcon from '@mui/icons-material/CalendarMonth';
import OrganisationIcon from '@mui/icons-material/AccountTree';
import PayrollIcon from '@mui/icons-material/AccountBalanceWalletOutlined';
import PayslipIcon from '@mui/icons-material/ReceiptLongOutlined';
import QualityIcon from '@mui/icons-material/ThumbsUpDownOutlined';
import StandardsIcon from '@mui/icons-material/RuleOutlined';
import WelfareIcon from '@mui/icons-material/VolunteerActivismOutlined';
import ProcurementIcon from '@mui/icons-material/ShoppingCartOutlined';
import IdleSignOut from './IdleSignOut';
import { disabledLinkStyles } from './StaffLink';
import { Alert, Button, Collapse, LinearProgress, ToggleButton, ToggleButtonGroup } from '@mui/material';
import ExpandLessIcon from '@mui/icons-material/ExpandLess';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import { useProgrammeCodes } from './programmeCodes';
import { useTranslation } from 'react-i18next';
import { setLanguage } from '../i18n';
import {
  AppBar, Box, Divider, Drawer, IconButton, List, ListItemButton, ListItemIcon, ListItemText, Toolbar, Tooltip, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { useCallback, useEffect, useRef, useState, Suspense } from 'react';
import NextIcon from '@mui/icons-material/NavigateNext';
import { Breadcrumbs, Link as MuiLink, Stack } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api/client';
import { Navigate, NavLink, Outlet, Link as RouterLink, useLocation, useNavigate } from 'react-router-dom';
import { can, canOpen, pageOf, ROLE_LABEL, type PageKey } from '../auth/access';
import { useSession } from '../auth/session';
import { InstitutionMark } from './InstitutionMark';
import { useInstitution } from './InstitutionContext';

const WIDTH = 248;
/** The bright mark of the page that is open: readable on the dark menu whatever the institution's colours. */
const MARK = '#7CC4FF';

/** The menu entry of a path: the longest menu link the path is on or below ("/staff/hr/12" is under Human resources). */
function entryFor(groups: { title?: string; items: Item[] }[], path: string) {
  let best: { group?: string; item: Item } | undefined;
  for (const g of groups) for (const i of g.items) {
    const on = path === i.to || (!i.end && path.startsWith(`${i.to}/`));
    if (on && (!best || i.to.length > best.item.to.length)) best = { group: g.title, item: i };
  }
  return best;
}

/** One look for every menu link: the open page gets a lighter band, a coloured bar on its left, bold text and a coloured icon. */
const linkSx = {
  borderRadius: 2, my: 0.25, py: 0.75, color: 'inherit', position: 'relative',
  '&:hover': { bgcolor: 'rgba(255,255,255,0.06)' },
  '&.active': {
    bgcolor: 'rgba(124,196,255,0.18)', color: '#fff',
    '&::before': { content: '""', position: 'absolute', left: -8, top: 6, bottom: 6, width: 4, borderRadius: 2, bgcolor: MARK },
    '& .MuiListItemIcon-root': { color: MARK, opacity: 1 },
    '& .MuiListItemText-primary': { fontWeight: 700 },
  },
  '&.active:hover': { bgcolor: 'rgba(124,196,255,0.24)' },
  '&:focus-visible': { outline: `2px solid ${MARK}`, outlineOffset: -2 },
} as const;

type Item = { page: PageKey; to: string; label: string; icon: JSX.Element; end?: boolean };
const GROUPS: { title?: string; items: Item[] }[] = [
  { items: [
    { page: 'executive', to: '/staff/executive', label: 'Executive', icon: <ExecutiveIcon /> },
    { page: 'group', to: '/staff/group', label: 'Group of colleges', icon: <GroupIcon /> },
    { page: 'dashboard', to: '/staff', label: 'Dashboard', icon: <DashboardIcon />, end: true },
    { page: 'approvals', to: '/staff/approvals', label: 'Approvals', icon: <ApprovalsIcon /> },
    { page: 'reports', to: '/staff/reports', label: 'Reports', icon: <AssessmentIcon /> },
  ] },
  { title: 'My work', items: [
    { page: 'myTeaching', to: '/staff/my-teaching', label: 'My teaching', icon: <MyTeachingIcon /> },
    { page: 'leave', to: '/staff/leave', label: 'Leave', icon: <LeaveIcon /> },
    { page: 'payslips', to: '/staff/payslips', label: 'My payslips', icon: <PayslipIcon /> },
    { page: 'suggestions', to: '/staff/suggestions', label: 'Suggestions', icon: <SuggestionIcon /> },
  ] },
  { title: 'Admissions', items: [
    { page: 'enrolmentRequests', to: '/staff/enrolment-requests', label: 'Requests for places', icon: <AssignmentIcon /> },
    { page: 'windows', to: '/staff/windows', label: 'Admission windows', icon: <EventIcon /> },
    { page: 'applications', to: '/staff/applications', label: 'Applicants', icon: <AssignmentIcon /> },
    { page: 'externalSelections', to: '/staff/external-selections', label: 'Selected by other bodies', icon: <ExternalSelectionsIcon /> },
    { page: 'nactvetVerified', to: '/staff/nactvet-verified', label: 'NACTVET verification', icon: <NactvetVerifiedIcon /> },
    { page: 'programmes', to: '/staff/programmes', label: 'Programmes', icon: <SchoolIcon /> },
  ] },
  { title: 'Students', items: [
    { page: 'students', to: '/staff/students', label: 'Students', icon: <BadgeIcon /> },
    { page: 'semesterRegistrations', to: '/staff/semester-registrations', label: 'Semester registration', icon: <HowToRegIcon /> },
    { page: 'statusChanges', to: '/staff/status-changes', label: 'Status changes', icon: <SwapHorizIcon /> },
    { page: 'transfers', to: '/staff/transfers', label: 'Transfers', icon: <MoveUpIcon /> },
    { page: 'verifications', to: '/staff/verifications', label: 'Document checks', icon: <VerifiedIcon /> },
    { page: 'healthInsurance', to: '/staff/health-insurance', label: 'Health insurance', icon: <HealthIcon /> },
    { page: 'nactvetReturns', to: '/staff/nactvet-returns', label: 'NACTVET returns', icon: <ReturnsIcon /> },
  ] },
  { title: 'Teaching', items: [
    { page: 'calendar', to: '/staff/calendar', label: 'Academic calendar', icon: <CalendarIcon /> },
    { page: 'curricula', to: '/staff/curricula', label: 'Curricula', icon: <CurriculumIcon /> },
    { page: 'timetable', to: '/staff/timetable', label: 'Timetable', icon: <TimetableIcon /> },
    { page: 'teaching', to: '/staff/teaching', label: 'Teaching & attendance', icon: <TeachingIcon /> },
    { page: 'classRegister', to: '/staff/class-register', label: 'Class register', icon: <HowToRegIcon /> },
    { page: 'biometric', to: '/staff/biometric', label: 'Biometric attendance', icon: <FingerprintIcon /> },
    { page: 'marks', to: '/staff/marks', label: 'Marks', icon: <MarksIcon /> },
    { page: 'competence', to: '/staff/competence', label: 'Competence (NVA)', icon: <CompetenceIcon /> },
    { page: 'quality', to: '/staff/quality', label: 'Quality assurance', icon: <QualityIcon /> },
    { page: 'standards', to: '/staff/standards', label: 'NACTVET standards', icon: <StandardsIcon /> },
  ] },
  { title: 'Examinations', items: [
    { page: 'examsOffice', to: '/staff/exams-office', label: 'Examinations office', icon: <OfficeIcon /> },
    { page: 'examTimetable', to: '/staff/exam-timetable', label: 'Exam timetable', icon: <ExamTimetableIcon /> },
    { page: 'eligibility', to: '/staff/eligibility', label: 'Exam eligibility', icon: <EligibleIcon /> },
    { page: 'results', to: '/staff/results', label: 'Results', icon: <ResultsIcon /> },
    { page: 'schoolReports', to: '/staff/term-reports', label: 'Term reports', icon: <ResultsIcon /> },
    { page: 'nactvetMarks', to: '/staff/nactvet-marks', label: 'Marks at NACTVET', icon: <NactvetMarksIcon /> },
    { page: 'appeals', to: '/staff/appeals', label: 'Remarks & appeals', icon: <AppealIcon /> },
    { page: 'amendments', to: '/staff/amendments', label: 'Result amendments', icon: <AmendIcon /> },
    { page: 'regulations', to: '/staff/regulations', label: 'Exam regulations', icon: <RulesIcon /> },
  ] },
  { title: 'Completion', items: [
    { page: 'clearance', to: '/staff/clearance', label: 'Clearance', icon: <ClearanceIcon /> },
    { page: 'graduations', to: '/staff/graduations', label: 'Graduation', icon: <GraduationIcon /> },
    { page: 'leavingCertificates', to: '/staff/leaving-certificates', label: 'Leaving certificates', icon: <GraduationIcon /> },
    { page: 'alumni', to: '/staff/alumni', label: 'Alumni', icon: <AlumniIcon /> },
  ] },
  { title: 'Student services', items: [
    { page: 'hostels', to: '/staff/hostels', label: 'Hostels', icon: <HostelIcon /> },
    { page: 'ipt', to: '/staff/ipt', label: 'Industrial training', icon: <IptIcon /> },
    { page: 'library', to: '/staff/library', label: 'Library', icon: <LibraryIcon /> },
    { page: 'welfare', to: '/staff/welfare', label: 'Discipline and welfare', icon: <WelfareIcon /> },
  ] },
  { title: 'Finance', items: [
    { page: 'financeOverview', to: '/staff/finance-overview', label: 'Finance overview', icon: <FinanceIcon /> },
    { page: 'finance', to: '/staff/finance', label: 'Fee setup', icon: <PaymentsIcon /> },
    { page: 'finance', to: '/staff/collections', label: 'Collections', icon: <WaiverIcon /> },
    { page: 'sponsors', to: '/staff/sponsors', label: 'Sponsors', icon: <SponsorIcon /> },
  ] },
  { title: 'Staff and property', items: [
    { page: 'hr', to: '/staff/hr', label: 'Human resources', icon: <HrIcon /> },
    { page: 'staffAttendance', to: '/staff/staff-attendance', label: 'Staff attendance', icon: <AccessTimeIcon /> },
    { page: 'payroll', to: '/staff/payroll', label: 'Payroll', icon: <PayrollIcon /> },
    { page: 'procurement', to: '/staff/procurement', label: 'Procurement', icon: <ProcurementIcon /> },
    { page: 'assets', to: '/staff/assets', label: 'Assets and stores', icon: <AssetsIcon /> },
  ] },
  { title: 'Communication', items: [
    { page: 'notices', to: '/staff/notices', label: 'Notices', icon: <CampaignIcon /> },
    { page: 'messages', to: '/staff/messages', label: 'Messages', icon: <SmsIcon /> },
    { page: 'almanac', to: '/staff/almanac', label: 'Almanac', icon: <AlmanacIcon /> },
  ] },
  { title: 'Administration', items: [
    { page: 'institution', to: '/staff/institution', label: 'Institution', icon: <InstitutionIcon /> },
    { page: 'organisation', to: '/staff/organisation', label: 'Organisation structure', icon: <OrganisationIcon /> },
    { page: 'users', to: '/staff/users', label: 'Users & roles', icon: <UsersIcon /> },
    { page: 'integrations', to: '/staff/integrations', label: 'Integrations', icon: <IntegrationIcon /> },
    { page: 'imports', to: '/staff/imports', label: 'Data import', icon: <ImportIcon /> },
    { page: 'letters', to: '/staff/letters', label: 'Letter wording', icon: <LetterIcon /> },
    { page: 'security', to: '/staff/security', label: 'Security & privacy', icon: <SecurityIcon /> },
    { page: 'audit', to: '/staff/audit', label: 'Audit trail', icon: <AuditIcon /> },
    { page: 'subscription', to: '/staff/msingi-subscription', label: 'Msingi subscription', icon: <SubscriptionIcon /> },
  ] },
  { title: 'Help', items: [
    { page: 'helpdesk', to: '/staff/helpdesk', label: 'Helpdesk', icon: <SupportAgentIcon /> },
    { page: 'help', to: '/staff/help', label: 'Ask for help', icon: <HelpIcon /> },
  ] },
];

/** b440: pages a school never uses (NACTVET's, competence-based NVA, industrial training, other bodies' selections). */
const COLLEGE_ONLY = new Set<PageKey>(['nactvetVerified', 'nactvetReturns', 'nactvetMarks', 'standards', 'competence', 'externalSelections', 'ipt']);
/** b447: a school takes parents' requests for places, not NACTVET applications in admission windows. */
const SCHOOL_ONLY = new Set<PageKey>(['enrolmentRequests', 'schoolReports', 'leavingCertificates', 'classRegister']);
/** b444: pages a school does not use beyond the NACTVET ones: curricula are NACTVET's module plans. */
const NOT_AT_SCHOOL = new Set<PageKey>(['curricula', 'windows', 'applications']);
/** b444: a school's names for the menu's groups. */
const SCHOOL_GROUP: Record<string, string> = { Admissions: 'Enrolment', Completion: 'Leaving school' };
/** b440: a school's names for the college pages it does use. */
const SCHOOL_LABEL: Record<string, string> = {
  '/staff/programmes': 'Classes', '/staff/students': 'Students', '/staff/semester-registrations': 'Term registration',
  '/staff/calendar': 'School calendar', '/staff/windows': 'Enrolment windows', '/staff/applications': 'Enrolment applications',
  '/staff/graduations': 'Leavers', '/staff/alumni': 'Former pupils', '/staff/institution': 'School',
};

/** Where each person lands: their first page (the dashboard when they have one). */
export function homeFor(roles: readonly string[] | undefined) {
  // the Examinations Officer starts from the Examinations Office board
  if (roles?.includes('EXAMINATIONS_OFFICER') && !roles.includes('INSTITUTION_ADMIN')) return '/staff/exams-office';
  // lecturers and assessors start from their own modules; the bursary from the finance overview; a sponsor's officer from their sponsor
  if (roles?.length && roles.every((r) => r === 'LECTURER' || r === 'ASSESSOR')) return '/staff/my-teaching';
  if (roles?.length && roles.every((r) => r === 'BURSAR' || r === 'ACCOUNTANT')) return '/staff/finance-overview';
  if (roles?.length && roles.every((r) => r === 'SPONSOR_OFFICER')) return '/staff/sponsors';
  // officers of one service start from that service
  const only = (r: string) => !!roles?.length && roles.every((x) => x === r);
  if (only('DEAN_OF_STUDENTS')) return '/staff/welfare';
  if (only('QUALITY_ASSURANCE_OFFICER')) return '/staff/quality';
  if (only('PROCUREMENT_OFFICER')) return '/staff/procurement';
  if (only('LIBRARIAN')) return '/staff/library';
  if (only('HR_OFFICER')) return '/staff/hr';
  if (only('STORES_OFFICER')) return '/staff/assets';
  if (roles?.length && roles.every((r) => r === 'CLEARANCE_OFFICER' || r === 'HOSTEL_WARDEN' || r === 'IPT_COORDINATOR')) {
    return roles.includes('IPT_COORDINATOR') ? '/staff/ipt' : roles.includes('HOSTEL_WARDEN') ? '/staff/hostels' : '/staff/clearance';
  }
  for (const g of GROUPS) for (const i of g.items) if (can(roles, i.page)) return i.to;
  return '/staff/password';
}

/** Back-office layout for institution staff. */
export default function StaffLayout() {
  const inst = useInstitution();
  const theme = useTheme();
  const desktop = useMediaQuery(theme.breakpoints.up('md'));
  const [open, setOpen] = useState(false);
  const { user, signOut } = useSession();
  const navigate = useNavigate();
  const me = user('staff');
  // English or Kiswahili (BR-40): kept with the account, so it follows the person to another device
  const { i18n } = useTranslation();
  const lang = i18n.language === 'sw' ? 'sw' : 'en';
  const chooseLanguage = (v: 'en' | 'sw' | null) => {
    if (!v || v === lang) return;
    setLanguage(v);
    api('/api/account/language', { realm: 'staff', method: 'PUT', body: { language: v } }).catch(() => { /* kept on this device anyway */ });
  };
  // a Head of Department or Programme Coordinator limited to part of the institution sees it named under their roles
  const scope = useQuery({ queryKey: ['staff', 'scope', me?.id], enabled: !!me && !me.mustChangePassword, staleTime: 300_000,
    queryFn: () => api<{ all: boolean; departments: string[]; programmes: string[] }>('/api/auth/scope', { realm: 'staff' }) }).data;
  const roles = me?.roles ?? [];
  // programme codes as people see them (NACTVET's category codes), loaded once before the page (b95)
  const codesReady = useProgrammeCodes(!!me && !me.mustChangePassword && !me.mfaSetupRequired);
  const location = useLocation();
  // how many decisions wait for this person, shown on the Approvals menu item
  const waiting = useQuery({ queryKey: ['staff', 'approvals', 'count'], enabled: can(roles, 'approvals') && !me?.mustChangePassword,
    refetchInterval: 60_000, queryFn: () => api<{ actionable: number }>('/api/approvals/count', { realm: 'staff' }) }).data?.actionable ?? 0;
  // requests waiting in the person's offices (not yet assigned, or assigned to them), on the Helpdesk menu item
  const helpdesk = useQuery({ queryKey: ['helpdesk', 'counts'], enabled: can(roles, 'helpdesk') && !me?.mustChangePassword,
    refetchInterval: 60_000, queryFn: () => api<{ mine: number; unassigned: number }>('/api/helpdesk/counts', { realm: 'staff' }) }).data;
  const helpdeskWaiting = (helpdesk?.mine ?? 0) + (helpdesk?.unassigned ?? 0);
  // what waits for this person on the other menu items: decisions where they are made, files to sign off, work queues (b112)
  const pending = useQuery({ queryKey: ['staff', 'pending', location.pathname], staleTime: 15_000, placeholderData: (prev) => prev, enabled: !!me && !me.mustChangePassword, refetchInterval: 60_000,
    queryFn: () => api<Record<string, { count: number; hint: string; link?: string }>>('/api/staff/pending', { realm: 'staff' }) }).data ?? {};
  const countOf = (page: PageKey) => (page === 'approvals' ? waiting : page === 'helpdesk' ? helpdeskWaiting : pending[page]?.count ?? 0);
  // parts of CIMS Msingi has turned off for the college leave the menu; their pages say why (FR-ADM-S10)
  const pagesOff = useQuery({ queryKey: ['staff', 'pages-off'], enabled: !!me && !me.mustChangePassword, staleTime: 120_000,
    queryFn: () => api<{ page: PageKey; label: string; reasonText: string; note?: string }[]>('/api/auth/pages-off', { realm: 'staff' }) }).data ?? [];
  const off = new Map(pagesOff.map((p) => [p.page, p]));
  // b440: a school has no NACTVET pages and uses a school's words (classes, terms, pupils)
  const school = inst.kind === 'SCHOOL';
  const groups = GROUPS.map((g) => ({ ...g, title: school && g.title ? SCHOOL_GROUP[g.title] ?? g.title : g.title, items: g.items.filter((i) => can(roles, i.page) && !off.has(i.page) && !(school && (COLLEGE_ONLY.has(i.page) || NOT_AT_SCHOOL.has(i.page))) && !(!school && SCHOOL_ONLY.has(i.page)))
    .map((i) => (school && SCHOOL_LABEL[i.to] ? { ...i, label: SCHOOL_LABEL[i.to] } : i)) })).filter((g) => g.items.length);
  // b349: the bell lists all of it, each item opening the page where it is done
  const pathOf = (page: string) => groups.flatMap((g) => g.items).find((i) => i.page === page)?.to;
  const attention: AttentionItem[] = [
    ...(waiting > 0 && pathOf('approvals') ? [{ key: 'approvals', count: waiting, text: `${waiting} decision(s) waiting for you`, to: pathOf('approvals')! }] : []),
    ...(helpdeskWaiting > 0 && pathOf('helpdesk') ? [{ key: 'helpdesk', count: helpdeskWaiting, text: `${helpdeskWaiting} help request(s) waiting`, to: pathOf('helpdesk')! }] : []),
    ...Object.entries(pending).flatMap(([k, p]) => {
      const to = p.link ?? pathOf(k);
      return p.count > 0 && to ? [{ key: k, count: p.count, text: p.hint || `${p.count} waiting`, to }] : [];
    }),
  ];
  const idleOut = useCallback(() => { signOut('staff'); navigate('/staff/login?idle=1'); }, [signOut, navigate]);
  const onPassword = location.pathname.startsWith('/staff/password');
  const here = onPassword ? { group: undefined, item: { page: 'dashboard' as PageKey, to: '/staff/password', label: 'My account', icon: <KeyIcon /> } }
    : entryFor(groups, location.pathname);
  // menu groups fold away (b101); b236: only the group of the open page is open. Another group opened to look at closes the one
  // opened before, and all of them fold again when a page is chosen
  const [unfolded, setUnfolded] = useState<string | null>(null);
  useEffect(() => { setUnfolded(null); }, [location.pathname]);
  const toggleGroup = (title: string) => setUnfolded((cur) => (cur === title ? null : title));
  const deeper = !!here && location.pathname !== here.item.to;
  // the open page stays in sight in a long menu, and the browser tab is named after it
  const navRef = useRef<HTMLElement>(null);
  useEffect(() => {
    // the phone menu is drawn only as it slides open, so look for the link a moment later
    const t = window.setTimeout(() => {
      const el = navRef.current?.querySelector<HTMLElement>('a.active');
      el?.scrollIntoView?.({ block: 'center' });
    }, desktop ? 0 : 300);
    return () => window.clearTimeout(t);
  }, [location.pathname, open, desktop]);
  useEffect(() => {
    document.title = here ? `${here.item.label} · ${inst.shortName ?? inst.name}` : (inst.shortName ?? inst.name);
  }, [here?.item.label, inst.shortName, inst.name]);
  if ((me?.mustChangePassword || me?.mfaSetupRequired) && !onPassword) return <Navigate to="/staff/password" replace />;
  if (location.pathname === '/staff' && !can(roles, 'dashboard')) return <Navigate to={homeFor(roles)} replace />;
  const allowed = onPassword || canOpen(roles, location.pathname);
  const turnedOff = onPassword ? undefined : off.get(pageOf(location.pathname) as PageKey);

  const drawer = (
    <Box sx={{ minHeight: '100%', display: 'flex', flexDirection: 'column', bgcolor: '#0F1B2D', color: '#E6EBF2' }}>
      <Stack direction="row" spacing={1.5} alignItems="center" sx={{ p: 2.5 }}>
        <InstitutionMark size={38} framed />
        <Box sx={{ minWidth: 0 }}>
          <Typography sx={{ fontFamily: 'Sora', fontWeight: 700 }} noWrap>{inst.shortName ?? inst.name}</Typography>
          <Typography variant="caption" sx={{ opacity: 0.7 }}>CIMS · Back-office</Typography>
        </Box>
      </Stack>
      <Divider sx={{ borderColor: 'rgba(255,255,255,0.08)' }} />
      <List component="nav" ref={navRef} aria-label="Main menu" sx={{ px: 1, flexGrow: 1 }} dense>
        {groups.map((g, gi) => {
          const openGroup = !!g.title && here?.group === g.title;
          const shown = !g.title || openGroup || unfolded === g.title || groups.length <= 3;
          const waitingHere = g.items.some((n) => countOf(n.page) > 0);
          return (
          <Box key={g.title ?? gi} role="group" aria-label={g.title ?? undefined} sx={{ mt: gi ? 0.75 : 0.5 }}>
            {g.title && (
              <ListItemButton onClick={() => !openGroup && toggleGroup(g.title!)} aria-expanded={shown} disableRipple={openGroup}
                sx={{ borderRadius: 2, px: 1.5, py: 0.5, minHeight: 32, cursor: openGroup ? 'default' : 'pointer',
                  '&:hover': { bgcolor: openGroup ? 'transparent' : 'rgba(255,255,255,0.05)' } }}>
                <Typography component="span" sx={{ flex: 1, fontSize: 12, fontWeight: 700, letterSpacing: 0.6, textTransform: 'uppercase',
                  display: 'flex', alignItems: 'center', gap: 0.75, color: openGroup ? MARK : 'rgba(230,235,242,0.6)' }}>
                  {openGroup && <Box component="span" aria-hidden sx={{ width: 6, height: 6, borderRadius: '50%', bgcolor: MARK }} />}
                  {g.title}
                  {!shown && waitingHere && <Box component="span" aria-label="Something waits here" sx={{ width: 7, height: 7, borderRadius: '50%', bgcolor: 'warning.light' }} />}
                </Typography>
                {!openGroup && (shown ? <ExpandLessIcon sx={{ fontSize: 18, opacity: 0.6 }} /> : <ExpandMoreIcon sx={{ fontSize: 18, opacity: 0.6 }} />)}
              </ListItemButton>
            )}
            <Collapse in={shown} timeout="auto" unmountOnExit={false}>
              {g.items.map((n) => (
                <ListItemButton
                  key={n.to}
                  component={NavLink}
                  to={n.to}
                  end={n.end}
                  onClick={() => setOpen(false)}
                  sx={{ ...linkSx, '& .MuiListItemIcon-root': { color: 'inherit', minWidth: 38, opacity: 0.85 } }}
                >
                  <ListItemIcon>{n.icon}</ListItemIcon>
                  <ListItemText primary={n.label} primaryTypographyProps={{ fontSize: 14.5, fontWeight: countOf(n.page) > 0 ? 700 : undefined }} />
                  {countOf(n.page) > 0 && (
                    <Tooltip title={pending[n.page]?.hint ?? `${countOf(n.page)} waiting`} placement="right">
                      <Badge badgeContent={countOf(n.page)} max={99} color="warning" sx={{ mr: 1.5 }} aria-label={pending[n.page]?.hint ?? `${countOf(n.page)} waiting`} />
                    </Tooltip>
                  )}
                </ListItemButton>
              ))}
            </Collapse>
          </Box>
          );
        })}
      </List>
      <Box sx={{ p: 2 }}>
        <ToggleButtonGroup size="small" exclusive value={lang} onChange={(_, v) => chooseLanguage(v)} aria-label="Language"
          sx={{ mb: 1.5, '& .MuiToggleButton-root': { color: 'rgba(230,235,242,0.75)', borderColor: 'rgba(255,255,255,0.2)', px: 1.5, py: 0.25, textTransform: 'none' },
            '& .Mui-selected': { color: '#fff !important', bgcolor: 'rgba(255,255,255,0.16) !important' } }}>
          <ToggleButton value="en" lang="en">English</ToggleButton>
          <ToggleButton value="sw" lang="sw">Kiswahili</ToggleButton>
        </ToggleButtonGroup>
        <Typography variant="body2" sx={{ fontWeight: 600 }}>{me?.fullName}</Typography>
        <Typography variant="caption" sx={{ opacity: 0.7 }}>{me?.roles.map((r) => ROLE_LABEL[r] ?? r).join(', ')}</Typography>
        {scope && !scope.all && (
          <Typography variant="caption" component="div" sx={{ mt: 0.5, px: 1, py: 0.5, borderRadius: 1, bgcolor: 'rgba(255,255,255,0.08)' }}>
            {scope.departments.length ? `Department: ${scope.departments.join(', ')}` : `Programme: ${scope.programmes.join(', ')}`}
          </Typography>
        )}
        <ListItemButton component={NavLink} to="/staff/password" sx={{ ...linkSx, mt: 1, px: 1 }} onClick={() => setOpen(false)}>
          <ListItemIcon sx={{ color: 'inherit', minWidth: 34 }}><KeyIcon fontSize="small" /></ListItemIcon>
          <ListItemText primary="My account" />
        </ListItemButton>
        <ListItemButton sx={{ borderRadius: 2, px: 1 }} onClick={() => { signOut('staff'); navigate('/staff/login'); }}>
          <ListItemIcon sx={{ color: 'inherit', minWidth: 34 }}><LogoutIcon fontSize="small" /></ListItemIcon>
          <ListItemText primary="Sign out" />
        </ListItemButton>
      </Box>
    </Box>
  );

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }}>
      {disabledLinkStyles}
      <IdleSignOut kind="staff" onSignOut={idleOut} />
      {!desktop && (
        <AppBar position="fixed" color="inherit" elevation={0} sx={{ borderBottom: '1px solid', borderColor: 'divider' }}>
          <Toolbar>
            <IconButton edge="start" onClick={() => setOpen(true)} aria-label="menu"><MenuIcon /></IconButton>
            <Box sx={{ ml: 1, minWidth: 0 }}>
              <Typography noWrap sx={{ fontFamily: 'Sora', fontWeight: 700, lineHeight: 1.2 }}>{here?.item.label ?? inst.shortName ?? inst.name}</Typography>
              {here && <Typography noWrap variant="caption" color="text.secondary" display="block">{here.group ?? (inst.shortName ?? inst.name)}</Typography>}
            </Box>
            <Box sx={{ ml: 'auto' }}><AttentionBell items={attention} /></Box>
          </Toolbar>
        </AppBar>
      )}
      <Drawer
        variant={desktop ? 'permanent' : 'temporary'}
        open={desktop || open}
        onClose={() => setOpen(false)}
        sx={{ width: WIDTH, flexShrink: 0, '& .MuiDrawer-paper': { width: WIDTH, border: 0, bgcolor: '#0F1B2D', color: '#E6EBF2', scrollbarWidth: 'thin', scrollbarColor: 'rgba(255,255,255,0.25) transparent' } }}
      >
        {drawer}
      </Drawer>
      <Box component="main" sx={{ flexGrow: 1, p: { xs: 2, md: 4 }, mt: { xs: 8, md: 0 }, minWidth: 0 }}>
        {/* a new language redraws the page in it (keyed), without reloading data */}
        {/* where you are: the menu section and page, with a way back to the list page from a record opened from it */}
        {/* b349: the bell on the right of the breadcrumbs */}
        {desktop && (
          <Box sx={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 2, mb: 2, mt: -1.5 }}>
            {allowed && here ? <Breadcrumbs separator={<NextIcon fontSize="small" />} aria-label="You are here" sx={{ fontSize: 14, color: 'text.secondary' }}>
            {here.group && <span>{here.group}</span>}
            {deeper ? (
              <MuiLink component={RouterLink} to={here.item.to} underline="hover" color="inherit" sx={{ display: 'flex', alignItems: 'center', gap: 0.5 }}>
                <span>{here.item.label}</span>
              </MuiLink>
            ) : (
              <Typography component="span" aria-current="page" sx={{ fontSize: 14, fontWeight: 600, color: 'text.primary' }}>{here.item.label}</Typography>
            )}
          </Breadcrumbs> : <span />}
            <AttentionBell items={attention} />
          </Box>
        )}
        {allowed && turnedOff ? (
          <Alert severity="warning" sx={{ maxWidth: 640 }} action={<Button color="inherit" onClick={() => navigate('/staff')}>Dashboard</Button>}>
            <strong>{turnedOff.label}</strong> is turned off for the college: {turnedOff.reasonText.toLowerCase()}{turnedOff.note ? ` (${turnedOff.note})` : ''}.
            {' '}Ask the institution administrator, who can contact Msingi through Ask for help.
          </Alert>
        ) : allowed ? (codesReady ? <Box key={lang}>{!onPassword && <TwoStepNudge roles={roles} />}<Suspense fallback={<LinearProgress />}><Outlet /></Suspense></Box> : <LinearProgress />) : (
          <Alert severity="info" sx={{ maxWidth: 640 }} action={<Button color="inherit" onClick={() => navigate(homeFor(roles))}>Go to my pages</Button>}>
            This page is not part of your role. Ask the institution administrator if you need it.
          </Alert>
        )}
      </Box>
    </Box>
  );
}
