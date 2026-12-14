import { usePublishedLinks } from './publishedLinks';
import HelpIcon from '@mui/icons-material/HelpOutline';
import LogoutIcon from '@mui/icons-material/Logout';
import { AppBar, Box, Button, Container, IconButton, Stack, ToggleButton, ToggleButtonGroup, Toolbar, Tooltip, Typography } from '@mui/material';
import { useTranslation } from 'react-i18next';
import { Link as RouterLink, Outlet, useNavigate } from 'react-router-dom';
import { useSession } from '../auth/session';
import { setLanguage } from '../i18n';
import { InstitutionMark } from './InstitutionMark';
import { useInstitution } from './InstitutionContext';
import IdleSignOut from './IdleSignOut';
import ApplicantBell from './ApplicantBell';
import { useCallback } from 'react';


/** Public, institution-branded layout for applicants. Mobile first. */
export default function PortalLayout() {
  const published = usePublishedLinks();
  const inst = useInstitution();
  const { t, i18n } = useTranslation();
  const { user, signOut } = useSession();
  const navigate = useNavigate();
  const applicant = user('applicant');
  const idleOut = useCallback(() => { signOut('applicant'); navigate('/login?idle=1'); }, [signOut, navigate]);

  return (
    <Box sx={{ minHeight: '100vh', display: 'flex', flexDirection: 'column' }}>
      {applicant && <IdleSignOut kind="applicant" onSignOut={idleOut} />}
      <AppBar position="sticky" color="inherit" elevation={0} sx={{ borderBottom: '1px solid', borderColor: 'divider' }}>
        <Toolbar sx={{ gap: { xs: 1, sm: 1.5 } }}>
          <Stack direction="row" spacing={{ xs: 1, sm: 1.5 }} alignItems="center" component={RouterLink} to="/" sx={{ textDecoration: 'none', color: 'inherit', flexGrow: 1, minWidth: 0 }}>
            <InstitutionMark size={42} />
            <Box sx={{ minWidth: 0 }}>
              <Typography variant="subtitle1" noWrap sx={{ fontFamily: 'Sora', fontWeight: 700, lineHeight: 1.2 }}>
                {inst.shortName ?? inst.name}
              </Typography>
              <Typography variant="caption" color="text.secondary" noWrap sx={{ display: { xs: 'none', sm: 'block' } }}>
                {inst.name}
              </Typography>
            </Box>
          </Stack>
          <ToggleButtonGroup size="small" exclusive value={i18n.language} onChange={(_, v) => v && setLanguage(v)} aria-label="language">
            <ToggleButton value="en" sx={{ px: 1, py: 0.25 }}>EN</ToggleButton>
            <ToggleButton value="sw" sx={{ px: 1, py: 0.25 }}>SW</ToggleButton>
          </ToggleButtonGroup>
          <Tooltip title={t('nav.help')}>
            <IconButton component={RouterLink} to="/help" aria-label={t('nav.help')} sx={{ display: { xs: 'inline-flex', sm: 'none' } }}><HelpIcon /></IconButton>
          </Tooltip>
          <Button component={RouterLink} to="/help" sx={{ display: { xs: 'none', sm: 'inline-flex' } }}>{t('nav.help')}</Button>
          {applicant ? (
            <>
              <ApplicantBell />
              <Button component={RouterLink} to="/application" sx={{ display: { xs: 'none', sm: 'inline-flex' } }}>{t('nav.myApplication')}</Button>
              {/* b318: on a phone sign-out is an icon, so the college's name keeps room in the bar */}
              <Tooltip title={t('nav.signOut')}>
                <IconButton onClick={() => { signOut('applicant'); navigate('/'); }} aria-label={t('nav.signOut')} sx={{ display: { xs: 'inline-flex', sm: 'none' } }}><LogoutIcon /></IconButton>
              </Tooltip>
              <Button variant="outlined" onClick={() => { signOut('applicant'); navigate('/'); }} sx={{ display: { xs: 'none', sm: 'inline-flex' } }}>{t('nav.signOut')}</Button>
            </>
          ) : (
            <Button variant="contained" component={RouterLink} to="/login">{t('nav.signIn')}</Button>
          )}
        </Toolbar>
      </AppBar>
      <Box component="main" sx={{ flexGrow: 1 }}>
        <Outlet />
      </Box>
      <Box component="footer" sx={{ borderTop: '1px solid', borderColor: 'divider', py: 3, bgcolor: 'background.paper' }}>
        <Container maxWidth="lg">
          <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1}>
            <Typography variant="body2" color="text.secondary">
              {inst.name}{inst.nactvetRegNo ? ` · NACTVET ${inst.nactvetRegNo}` : ''}
              {inst.contactPhone ? ` · ${inst.contactPhone}` : ''}{inst.contactEmail ? ` · ${inst.contactEmail}` : ''}
            </Typography>
            <Stack direction="row" spacing={2} useFlexGap flexWrap="wrap" rowGap={0.5} sx={{ '& > *': { whiteSpace: 'nowrap' } }}>
              {published.almanac && <Typography variant="body2" color="text.secondary" component={RouterLink} to="/almanac" sx={{ textDecoration: 'none' }}>Almanac</Typography>}
              {published.organisation && <Typography variant="body2" color="text.secondary" component={RouterLink} to="/organisation" sx={{ textDecoration: 'none' }}>
                Organisation structure</Typography>}
              {published.documents && <Typography variant="body2" color="text.secondary" component={RouterLink} to="/documents" sx={{ textDecoration: 'none' }}>
                Documents</Typography>}
              <Typography variant="body2" color="text.secondary" component={RouterLink} to="/verify" sx={{ textDecoration: 'none' }}>
                {t('verify.title')}
              </Typography>
              <Typography variant="body2" color="text.secondary" component={RouterLink} to="/student/login" sx={{ textDecoration: 'none' }}>
                {t('student.portal')}
              </Typography>
              <Typography variant="body2" color="text.secondary" component={RouterLink} to="/family/login" sx={{ textDecoration: 'none' }}>
                {t('family.title')}
              </Typography>
              <Typography variant="body2" color="text.secondary" component={RouterLink} to="/staff" sx={{ textDecoration: 'none' }}>
                {t('nav.staff')}
              </Typography>
              <Typography variant="body2" color="text.secondary">{t('common.poweredBy')}</Typography>
            </Stack>
          </Stack>
        </Container>
      </Box>
    </Box>
  );
}
