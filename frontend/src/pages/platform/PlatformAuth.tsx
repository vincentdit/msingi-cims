import { Alert, Box, Button, Card, CardContent, Container, InputAdornment, Stack, TextField, Typography } from '@mui/material';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import LockOutlinedIcon from '@mui/icons-material/LockOutlined';
import MonitorHeartOutlinedIcon from '@mui/icons-material/MonitorHeartOutlined';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import ReceiptLongOutlinedIcon from '@mui/icons-material/ReceiptLongOutlined';
import { BrandPanel, SignInCard, SignInPage, signInButtonSx, signInFieldsSx, type Perk } from '../../components/SignInShell';
import { useMutation } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { api } from '../../api/client';
import { ErrorAlert, PageTitle } from '../../components/common';
import { MSINGI_ACCENT, MSINGI_PRIMARY } from '../../components/InstitutionContext';
import { NewPasswordFields, PasswordField, passwordOk } from '../../components/PasswordFields';
import { platform, usePlatformSession, type PlatformToken } from './shared';

/** Sign-in for Msingi Technologies staff. Institution staff sign in at their institution's address instead. */
export function PlatformLoginPage() {
  const { me, signIn } = usePlatformSession();
  const navigate = useNavigate();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const m = useMutation({
    mutationFn: () => api<PlatformToken>('/api/platform/auth/login', { method: 'POST', body: { username, password } }),
    onSuccess: (t) => { signIn(t); navigate(t.user.mustChangePassword ? '/platform/password' : '/platform', { replace: true }); },
  });
  if (me) return <Navigate to="/platform" replace />;
  const submit = (e: FormEvent) => { e.preventDefault(); if (username && password) m.mutate(); };
  const perks: Perk[] = [
    { icon: <ApartmentOutlinedIcon fontSize="small" />, text: 'Every college on CIMS, from one console' },
    { icon: <ReceiptLongOutlinedIcon fontSize="small" />, text: 'Billing, SMS and the integrations of each college' },
    { icon: <MonitorHeartOutlinedIcon fontSize="small" />, text: 'Health, backups and support at a glance' },
  ];
  const mark = (
    <Box sx={{ width: 56, height: 56, borderRadius: 2, bgcolor: '#fff', color: MSINGI_PRIMARY, display: 'grid', placeItems: 'center', boxShadow: 1,
      fontFamily: 'Sora', fontWeight: 800, fontSize: 26, flexShrink: 0 }}>M</Box>
  );
  return (
    <SignInPage colour={MSINGI_PRIMARY} accent={MSINGI_ACCENT}
      below={<Typography variant="body2" color="inherit">College staff: sign in at your college's own CIMS address.</Typography>}>
      <SignInCard panel={<BrandPanel mark={mark} name="Msingi CIMS" portal="Platform console" tagline="For Msingi Technologies staff" colour={MSINGI_PRIMARY} perks={perks} />}
        title="Sign in" subtitle="Use your Msingi platform username and password.">
        <Box component="form" onSubmit={submit}>
          <Stack spacing={2.25} sx={signInFieldsSx}>
            <TextField label="Username" value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" autoFocus required fullWidth
              slotProps={{ input: { startAdornment: <InputAdornment position="start"><PersonOutlineIcon color="action" /></InputAdornment> } }} />
            <PasswordField label="Password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required fullWidth
              slotProps={{ input: { startAdornment: <InputAdornment position="start"><LockOutlinedIcon color="action" /></InputAdornment> } }} />
            <ErrorAlert error={m.error} />
            <Button type="submit" variant="contained" size="large" disabled={!username || !password || m.isPending} endIcon={!m.isPending && <ArrowForwardIcon />}
              sx={signInButtonSx}>{m.isPending ? 'Signing in…' : 'Sign in'}</Button>
          </Stack>
        </Box>
      </SignInCard>
    </SignInPage>
  );
}

/** A platform user chooses their own password: required after a temporary one. */
export function PlatformPasswordPage() {
  const { me, signIn } = usePlatformSession();
  const navigate = useNavigate();
  const forced = !!me?.mustChangePassword;
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [done, setDone] = useState(false);
  const m = useMutation({
    mutationFn: () => api<PlatformToken>('/api/platform/auth/password', { ...platform, method: 'POST', body: { currentPassword: current, newPassword: next } }),
    onSuccess: (t) => {
      signIn(t);
      if (forced) navigate('/platform', { replace: true });
      else { setDone(true); setCurrent(''); setNext(''); setConfirm(''); }
    },
  });
  return (
    <Container maxWidth="sm" disableGutters>
      <PageTitle title={forced ? 'Choose your password' : 'Change password'}
        subtitle={forced ? 'You signed in with a temporary password. Choose your own to continue.' : 'Your other sessions are signed out when you change it.'} />
      <Card>
        <CardContent>
          <Stack spacing={2}>
            {done && <Alert severity="success">Your password has been changed.</Alert>}
            <PasswordField label={forced ? 'Temporary password' : 'Current password'} value={current} onChange={(e) => setCurrent(e.target.value)}
              autoComplete="current-password" required fullWidth />
            <NewPasswordFields password={next} confirm={confirm} onPassword={setNext} onConfirm={setConfirm} label="New password" />
            <ErrorAlert error={m.error} />
            <Box>
              <Button variant="contained" disabled={!current || !passwordOk(next) || next !== confirm || m.isPending} onClick={() => m.mutate()}>
                {forced ? 'Save and continue' : 'Change password'}
              </Button>
            </Box>
          </Stack>
        </CardContent>
      </Card>
    </Container>
  );
}
