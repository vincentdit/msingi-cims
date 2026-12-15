import SuggestionIcon from '@mui/icons-material/LightbulbOutlined';
import HelpIcon from '@mui/icons-material/HelpOutline';
import AlmanacIcon from '@mui/icons-material/CalendarMonthOutlined';
import DocumentsIcon from '@mui/icons-material/DescriptionOutlined';
import NotificationsIcon from '@mui/icons-material/NotificationsOutlined';
import ResultsIcon from '@mui/icons-material/GradingOutlined';
import TimetableIcon from '@mui/icons-material/CalendarViewWeekOutlined';
import HomeIcon from '@mui/icons-material/HomeOutlined';
import RegisterIcon from '@mui/icons-material/HowToRegOutlined';
import LogoutIcon from '@mui/icons-material/Logout';
import PaymentsIcon from '@mui/icons-material/PaymentsOutlined';
import PersonIcon from '@mui/icons-material/PersonOutline';
import MoreIcon from '@mui/icons-material/MoreVert';
import LanguageIcon from '@mui/icons-material/Translate';
import {
  AppBar, Badge, BottomNavigation, BottomNavigationAction, Box, Button, Container, IconButton, Paper, Stack, Tab, Tabs,
  Divider, ListItemIcon, Menu, MenuItem, ToggleButton, ToggleButtonGroup, Toolbar, Tooltip, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';
import { api } from '../api/client';
import type { StudentDashboard } from '../api/types';
import { useSession } from '../auth/session';
import { setLanguage } from '../i18n';
import { InstitutionMark } from './InstitutionMark';
import { useInstitution } from './InstitutionContext';
import IdleSignOut from './IdleSignOut';
import { OfflineBanner, canInstall, useInstallApp } from './AppInstall';
import InstallIcon from '@mui/icons-material/InstallMobileOutlined';
import { endOfflineView, inOfflineView } from '../api/offline';
import { useCallback, useState } from 'react';

const TABS = [
  { to: '/student', key: 'navHome', icon: <HomeIcon /> },
  { to: '/student/register', key: 'navRegister', icon: <RegisterIcon /> },
  { to: '/student/timetable', key: 'navTimetable', icon: <TimetableIcon /> },
  { to: '/student/results', key: 'navResults', icon: <ResultsIcon /> },
  { to: '/student/fees', key: 'navFees', icon: <PaymentsIcon /> },
  { to: '/student/profile', key: 'navProfile', icon: <PersonIcon /> },
];

/** Student portal shell (FR-STU-01): mobile-first with a bottom navigation bar, top tabs on wide screens. */
export default function StudentLayout() {
  const inst = useInstitution();
  const { t, i18n } = useTranslation();
  const theme = useTheme();
  const wide = useMediaQuery(theme.breakpoints.up('md'));
  const { signOut, user } = useSession();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const dash = useQuery({ queryKey: ['student', 'dashboard'], queryFn: () => api<StudentDashboard>('/api/student/dashboard', { realm: 'student' }) });
  const current = ['/student/notices', '/student/help', '/student/suggestions', '/student/almanac', '/student/documents', '/student/modules', '/student/library', '/student/evaluations', '/student/welfare', '/student/check-in'].some((p) => pathname.startsWith(p)) ? false
    : [...TABS].reverse().find((x) => pathname === x.to || pathname.startsWith(`${x.to}/`))?.to ?? '/student';
  const unread = dash.data?.unreadNotices ?? 0;
  const [menu, setMenu] = useState<HTMLElement | null>(null);
  // b388: installing the app stays possible from the menu, also after Not now on the home card
  const installApp = useInstallApp();
  const installable = canInstall();
  const label = (key: string) => t(`student.${key}`);
  // signing out for being idle keeps the installed app's saved copy; signing out by hand deletes it
  const idleOut = useCallback(() => { signOut('student', true); navigate('/student/login?idle=1'); }, [signOut, navigate]);

  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', pb: wide ? 4 : 9 }}>
      {user('student') && <IdleSignOut kind="student" onSignOut={idleOut} />}
      <AppBar position="sticky" color="inherit" elevation={0} sx={{ borderBottom: '1px solid', borderColor: 'divider' }}>
        <Toolbar sx={{ gap: 1.5 }}>
          <InstitutionMark size={36} />
          <Box sx={{ minWidth: 0, flexGrow: 1 }}>
            <Typography variant="subtitle1" noWrap sx={{ fontFamily: 'Sora', fontWeight: 700, lineHeight: 1.2 }}>{inst.shortName ?? inst.name}</Typography>
            <Typography variant="caption" color="text.secondary" noWrap display="block">{wide || !inst.shortName ? t('student.portal') : inst.name}</Typography>
          </Box>
          <Tooltip title={t('student.navNotices')}>
            <IconButton aria-label={t('student.navNotices')} onClick={() => navigate('/student/notices')}
              color={pathname.startsWith('/student/notices') ? 'primary' : 'default'}>
              <Badge color="error" badgeContent={unread}><NotificationsIcon /></Badge>
            </IconButton>
          </Tooltip>
          {wide ? (
            <>
              <Tooltip title="Almanac">
                <IconButton aria-label="Almanac" onClick={() => navigate('/student/almanac')} color={pathname.startsWith('/student/almanac') ? 'primary' : 'default'}>
                  <AlmanacIcon />
                </IconButton>
              </Tooltip>
              <Tooltip title={t('student.navDocuments')}>
                <IconButton aria-label={t('student.navDocuments')} onClick={() => navigate('/student/documents')} color={pathname.startsWith('/student/documents') ? 'primary' : 'default'}>
                  <DocumentsIcon />
                </IconButton>
              </Tooltip>
              <Tooltip title="Suggestions">
                <IconButton aria-label="Suggestions" onClick={() => navigate('/student/suggestions')} color={pathname.startsWith('/student/suggestions') ? 'primary' : 'default'}>
                  <SuggestionIcon />
                </IconButton>
              </Tooltip>
              <Tooltip title={t('student.navHelp')}>
                <IconButton aria-label={t('student.navHelp')} onClick={() => navigate('/student/help')} color={pathname.startsWith('/student/help') ? 'primary' : 'default'}>
                  <HelpIcon />
                </IconButton>
              </Tooltip>
              {installable && (
                <Tooltip title={t('student.installApp')}>
                  <IconButton aria-label={t('student.installApp')} onClick={installApp.start}><InstallIcon /></IconButton>
                </Tooltip>
              )}
              <ToggleButtonGroup size="small" exclusive value={i18n.language} onChange={(_, v) => v && setLanguage(v)} aria-label="language">
                <ToggleButton value="en" sx={{ px: 1, py: 0.25 }}>EN</ToggleButton>
                <ToggleButton value="sw" sx={{ px: 1, py: 0.25 }}>SW</ToggleButton>
              </ToggleButtonGroup>
              {inOfflineView() && !user('student') ? (
                <Button variant="outlined" onClick={() => { endOfflineView(); navigate('/student/login'); }}>{t('student.signInAgain')}</Button>
              ) : (
                <Button variant="outlined" onClick={() => { signOut('student'); navigate('/student/login'); }}>{t('nav.signOut')}</Button>
              )}
            </>
          ) : (
            <>
              {/* on a phone the college name keeps the room: the almanac, help, language and signing out are in one menu */}
              <IconButton aria-label={t('student.more')} onClick={(e) => setMenu(e.currentTarget)}><MoreIcon /></IconButton>
              <Menu anchorEl={menu} open={!!menu} onClose={() => setMenu(null)} anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
                transformOrigin={{ vertical: 'top', horizontal: 'right' }}>
                <MenuItem onClick={() => { setMenu(null); navigate('/student/almanac'); }}><ListItemIcon><AlmanacIcon fontSize="small" /></ListItemIcon>{t('student.navAlmanac')}</MenuItem>
                <MenuItem onClick={() => { setMenu(null); navigate('/student/documents'); }}><ListItemIcon><DocumentsIcon fontSize="small" /></ListItemIcon>{t('student.navDocuments')}</MenuItem>
                <MenuItem onClick={() => { setMenu(null); navigate('/student/suggestions'); }}><ListItemIcon><SuggestionIcon fontSize="small" /></ListItemIcon>Suggestions</MenuItem>
                <MenuItem onClick={() => { setMenu(null); navigate('/student/help'); }}><ListItemIcon><HelpIcon fontSize="small" /></ListItemIcon>{t('student.navHelp')}</MenuItem>
                {installable && (
                  <MenuItem onClick={() => { setMenu(null); installApp.start(); }}><ListItemIcon><InstallIcon fontSize="small" /></ListItemIcon>{t('student.installApp')}</MenuItem>
                )}
                <MenuItem onClick={() => { setMenu(null); setLanguage(i18n.language === 'sw' ? 'en' : 'sw'); }}>
                  <ListItemIcon><LanguageIcon fontSize="small" /></ListItemIcon>{i18n.language === 'sw' ? 'English' : 'Kiswahili'}
                </MenuItem>
                <Divider />
                {inOfflineView() && !user('student') ? (
                  <MenuItem onClick={() => { setMenu(null); endOfflineView(); navigate('/student/login'); }}><ListItemIcon><LogoutIcon fontSize="small" /></ListItemIcon>{t('student.signInAgain')}</MenuItem>
                ) : (
                  <MenuItem onClick={() => { setMenu(null); signOut('student'); navigate('/student/login'); }}><ListItemIcon><LogoutIcon fontSize="small" /></ListItemIcon>{t('nav.signOut')}</MenuItem>
                )}
              </Menu>
            </>
          )}
        </Toolbar>
        {installApp.dialog}
        {wide && (
          <Container maxWidth="md">
            <Tabs value={current} onChange={(_, v) => navigate(v)}>
              {TABS.map((x) => <Tab key={x.to} value={x.to} label={label(x.key)} icon={x.icon} iconPosition="start" sx={{ minHeight: 48 }} />)}
            </Tabs>
          </Container>
        )}
      </AppBar>
      <Container maxWidth="md" sx={{ pt: { xs: 2, md: 3 }, '& .MuiButton-sizeSmall': { minHeight: { xs: 40, md: 'auto' } } }}>
        <OfflineBanner />
        <Outlet />
      </Container>
      {!wide && (
        <Paper elevation={0} sx={{ position: 'fixed', bottom: 0, left: 0, right: 0, borderTop: '1px solid', borderColor: 'divider', zIndex: 10,
          pb: 'env(safe-area-inset-bottom)' }}>
          <BottomNavigation showLabels value={current} onChange={(_, v) => navigate(v)}>
            {TABS.map((x) => (
              <BottomNavigationAction key={x.to} value={x.to} label={t(`student.${x.key}`)}
                icon={x.icon} sx={{ minWidth: 0, px: 0.5, '& .MuiBottomNavigationAction-label': { fontSize: 11 } }} />
            ))}
          </BottomNavigation>
        </Paper>
      )}
      <Stack sx={{ display: 'none' }} />
    </Box>
  );
}
