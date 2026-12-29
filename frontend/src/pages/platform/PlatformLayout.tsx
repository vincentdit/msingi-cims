import TrendingUpIcon from '@mui/icons-material/TrendingUp';
import ApartmentIcon from '@mui/icons-material/Apartment';
import AccountBalanceIcon from '@mui/icons-material/AccountBalance';
import DashboardIcon from '@mui/icons-material/SpaceDashboard';
import HistoryIcon from '@mui/icons-material/History';
import KeyIcon from '@mui/icons-material/Key';
import LogoutIcon from '@mui/icons-material/Logout';
import MenuIcon from '@mui/icons-material/Menu';
import MonitorHeartIcon from '@mui/icons-material/MonitorHeart';
import PeopleIcon from '@mui/icons-material/SupervisorAccount';
import SupportAgentIcon from '@mui/icons-material/SupportAgent';
import SuggestionIcon from '@mui/icons-material/LightbulbOutlined';
import GroupIcon from '@mui/icons-material/AccountTreeOutlined';
import MenuBookIcon from '@mui/icons-material/MenuBook';
import ReceiptIcon from '@mui/icons-material/ReceiptLongOutlined';
import SmsIcon from '@mui/icons-material/SmsOutlined';
import InsightsIcon from '@mui/icons-material/InsightsOutlined';
import RuleIcon from '@mui/icons-material/RuleOutlined';
import {
  Alert, AppBar, Badge, Box, Divider, Drawer, IconButton, List, ListItemButton, ListItemIcon, ListItemText, Toolbar, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { useState, type ReactElement } from 'react';
import { Navigate, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { MSINGI_ACCENT } from '../../components/InstitutionContext';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import { PLATFORM_ROLE_LABEL, platform, platformCan, usePlatformSession, type PlatformArea } from './shared';
import PersonIcon from '@mui/icons-material/PersonOutline';
import SchoolIcon from '@mui/icons-material/SchoolOutlined';
import AttentionBell, { type AttentionItem } from '../../components/AttentionBell';

const WIDTH = 248;
const BG = '#0B2B2A';

// b430: each item shows only to the roles that may use it (the backend checks the same)
const NAV: { to: string; label: string; icon: ReactElement; end?: boolean; need: PlatformArea }[] = [
  { to: '/platform', label: 'Overview', icon: <DashboardIcon />, end: true, need: 'any' },
  { to: '/platform/executive', label: 'Executive', icon: <TrendingUpIcon />, need: 'any' },
  { to: '/platform/institutions', label: 'Institutions', icon: <ApartmentIcon />, need: 'staff' },
  { to: '/platform/groups', label: 'College groups', icon: <GroupIcon />, need: 'staff' },
  { to: '/platform/nactvet', label: 'NACTVET catalogue', icon: <AccountBalanceIcon />, need: 'support' },
  { to: '/platform/schools', label: 'Schools register', icon: <SchoolIcon />, need: 'staff' },
  { to: '/platform/billing', label: 'Billing', icon: <ReceiptIcon />, need: 'finance' },
  { to: '/platform/books', label: 'Cash book', icon: <MenuBookIcon />, need: 'finance' },
  { to: '/platform/usage', label: 'Usage', icon: <InsightsIcon />, need: 'staff' },
  { to: '/platform/standards', label: 'NACTVET standards', icon: <RuleIcon />, need: 'support' },
  { to: '/platform/sms', label: 'SMS', icon: <SmsIcon />, need: 'support' },
  { to: '/platform/support', label: 'Support', icon: <SupportAgentIcon />, need: 'support' },
  { to: '/platform/suggestions', label: 'Suggestions', icon: <SuggestionIcon />, need: 'support' },
  { to: '/platform/integrations', label: 'Integration health', icon: <MonitorHeartIcon />, need: 'staff' },
  { to: '/platform/users', label: 'Platform users', icon: <PeopleIcon />, need: 'admin' },
  { to: '/platform/audit', label: 'Audit trail', icon: <HistoryIcon />, need: 'admin' },
];

/** The Msingi platform console: for Msingi Technologies staff, across all institutions. */
export default function PlatformLayout() {
  const theme = useTheme();
  const desktop = useMediaQuery(theme.breakpoints.up('md'));
  const [open, setOpen] = useState(false);
  const { me, signOut } = usePlatformSession();
  // support tickets waiting for Msingi (not yet assigned, or assigned to this person)
  // b133: the server's disk, so it is freed before it fills (as on 26 November 2026)
  const disk = useQuery({ queryKey: ['platform', 'server', 'disk'], enabled: !!me && !me.mustChangePassword && !me.mfaSetupRequired, refetchInterval: 300_000,
    queryFn: () => api<{ totalGb: number; freeGb: number; usedPercent: number; warning: boolean }>('/api/platform/server/disk', platform) });
  const counts = useQuery({ queryKey: ['platform', 'support', 'counts'], enabled: !!me && !me.mustChangePassword && !me.mfaSetupRequired && platformCan(me, 'support'), refetchInterval: 60_000,
    queryFn: () => api<{ mine: number; unassigned: number }>('/api/platform/support/counts', platform) }).data;
  const waiting = (counts?.mine ?? 0) + (counts?.unassigned ?? 0);
  // b374: the bell: what waits for the Msingi team across all institutions
  const attention = useQuery({ queryKey: ['platform', 'attention'], enabled: !!me && !me.mustChangePassword && !me.mfaSetupRequired, refetchInterval: 60_000,
    queryFn: () => api<AttentionItem[]>('/api/platform/attention', platform) }).data ?? [];
  const navigate = useNavigate();
  const location = useLocation();
  const onPassword = location.pathname.startsWith('/platform/password');
  if ((me?.mustChangePassword || me?.mfaSetupRequired) && !onPassword) return <Navigate to="/platform/password" replace />;
  const nav = NAV.filter((n) => platformCan(me, n.need));
  // b430: a page outside the person's role (a bookmark, a link) says so instead of failing piece by piece
  const here = [...NAV].sort((a, b) => b.to.length - a.to.length).find((n) => n.end ? location.pathname === n.to : location.pathname.startsWith(n.to));
  const outside = !!here && !platformCan(me, here.need);

  const brand = (
    <Box>
      <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, letterSpacing: 0.2 }}>
        Msingi <Box component="span" sx={{ color: MSINGI_ACCENT }}>CIMS</Box>
      </Typography>
      <Typography variant="caption" sx={{ opacity: 0.7 }}>Platform console</Typography>
    </Box>
  );

  const drawer = (
    <Box sx={{ minHeight: '100%', display: 'flex', flexDirection: 'column', bgcolor: BG, color: '#E3EFEE' }}>
      <Box sx={{ p: 2.5 }}>{brand}</Box>
      <Divider sx={{ borderColor: 'rgba(255,255,255,0.08)' }} />
      <List component="nav" aria-label="Main menu" sx={{ px: 1, pt: 1, flexGrow: 1 }} dense>
        {nav.map((n) => (
          <ListItemButton key={n.to} component={NavLink} to={n.to} end={n.end} onClick={() => setOpen(false)}
            sx={{
              borderRadius: 2, my: 0.25, py: 0.75, color: 'inherit',
              '&.active': { bgcolor: 'rgba(255,255,255,0.10)', color: '#fff', boxShadow: `inset 3px 0 0 ${MSINGI_ACCENT}` },
              '& .MuiListItemIcon-root': { color: 'inherit', minWidth: 38, opacity: 0.85 },
            }}>
            <ListItemIcon>{n.icon}</ListItemIcon>
            <ListItemText primary={n.label} primaryTypographyProps={{ fontSize: 15 }} />
            {n.to === '/platform/support' && waiting > 0 && <Badge badgeContent={waiting} color="warning" sx={{ mr: 1.5 }} aria-label={`${waiting} waiting`} />}
          </ListItemButton>
        ))}
      </List>
      <Box sx={{ p: 2 }}>
        <Typography variant="body2" sx={{ fontWeight: 600 }}>{me?.fullName}</Typography>
        <Typography variant="caption" sx={{ opacity: 0.7 }}>Msingi Technologies · {me?.username}{me?.role ? ` · ${PLATFORM_ROLE_LABEL[me.role]}` : ''}</Typography>
        <ListItemButton component={NavLink} to="/platform/account" sx={{ mt: 1, borderRadius: 2, px: 1, color: 'inherit' }} onClick={() => setOpen(false)}>
          <ListItemIcon sx={{ color: 'inherit', minWidth: 34 }}><PersonIcon fontSize="small" /></ListItemIcon>
          <ListItemText primary="My account" />
        </ListItemButton>
        <ListItemButton component={NavLink} to="/platform/password" sx={{ borderRadius: 2, px: 1, color: 'inherit' }} onClick={() => setOpen(false)}>
          <ListItemIcon sx={{ color: 'inherit', minWidth: 34 }}><KeyIcon fontSize="small" /></ListItemIcon>
          <ListItemText primary="Password and sign-in" />
        </ListItemButton>
        <ListItemButton sx={{ borderRadius: 2, px: 1 }} onClick={() => { signOut(); navigate('/platform/login'); }}>
          <ListItemIcon sx={{ color: 'inherit', minWidth: 34 }}><LogoutIcon fontSize="small" /></ListItemIcon>
          <ListItemText primary="Sign out" />
        </ListItemButton>
      </Box>
    </Box>
  );

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }}>
      {!desktop && (
        <AppBar position="fixed" elevation={0} sx={{ bgcolor: BG }}>
          <Toolbar>
            <IconButton edge="start" color="inherit" onClick={() => setOpen(true)} aria-label="menu"><MenuIcon /></IconButton>
            <Box sx={{ ml: 1 }}>{brand}</Box>
            <Box sx={{ ml: 'auto' }}><AttentionBell items={attention} light /></Box>
          </Toolbar>
        </AppBar>
      )}
      <Drawer variant={desktop ? 'permanent' : 'temporary'} open={desktop || open} onClose={() => setOpen(false)}
        sx={{ width: WIDTH, flexShrink: 0, '& .MuiDrawer-paper': { width: WIDTH, border: 0, bgcolor: BG, color: '#E3EFEE' } }}>
        {drawer}
      </Drawer>
      <Box component="main" sx={{ flexGrow: 1, p: { xs: 2, md: 4 }, mt: { xs: 8, md: 0 }, minWidth: 0 }}>
        {desktop && <Box sx={{ position: 'fixed', top: 12, right: 20, zIndex: (t) => t.zIndex.appBar, bgcolor: 'background.paper', borderRadius: '50%', boxShadow: 2 }}><AttentionBell items={attention} /></Box>}
        {disk.data?.warning && (
          <Alert severity={disk.data.usedPercent >= 90 ? 'error' : 'warning'} sx={{ mb: 2 }}>
            {`The server's disk is ${disk.data.usedPercent}% full (${disk.data.freeGb} GB free of ${disk.data.totalGb} GB). Free space before it fills: run free-space.sh on the server.`}
          </Alert>
        )}
        {outside
          ? <Alert severity="info">{`${here?.label} is not part of your role (${me?.role ? PLATFORM_ROLE_LABEL[me.role] : ''}). A platform administrator can change your role under Platform users.`}</Alert>
          : <Outlet />}
      </Box>
    </Box>
  );
}
