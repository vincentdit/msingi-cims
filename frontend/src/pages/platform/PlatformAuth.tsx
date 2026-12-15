import { Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, InputAdornment, Stack, TextField, Typography } from '@mui/material';
import ShieldIcon from '@mui/icons-material/VerifiedUser';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import LockOutlinedIcon from '@mui/icons-material/LockOutlined';
import MonitorHeartOutlinedIcon from '@mui/icons-material/MonitorHeartOutlined';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import ReceiptLongOutlinedIcon from '@mui/icons-material/ReceiptLongOutlined';
import { BrandPanel, SignInCard, SignInPage, signInButtonSx, signInFieldsSx, type Perk } from '../../components/SignInShell';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { api } from '../../api/client';
import { ErrorAlert, PageTitle } from '../../components/common';
import { MSINGI_ACCENT, MSINGI_PRIMARY } from '../../components/InstitutionContext';
import { NewPasswordFields, PasswordField, passwordOk } from '../../components/PasswordFields';
import { platform, usePlatformSession, type PlatformSignIn, type PlatformToken } from './shared';

/** Sign-in for Msingi Technologies staff. Institution staff sign in at their institution's address instead. */
export function PlatformLoginPage() {
  const { me, signIn } = usePlatformSession();
  const navigate = useNavigate();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  // b376 (H-2): the second step, a code from the authenticator app (or a recovery code)
  const [challenge, setChallenge] = useState<string | null>(null);
  const [code, setCode] = useState('');
  const done = (t: PlatformSignIn) => {
    if (t.mfa) { setChallenge(t.mfa.challenge); setCode(''); return; }
    const token = t as PlatformToken;
    signIn(token);
    navigate(token.user.mustChangePassword || token.user.mfaSetupRequired ? '/platform/password' : '/platform', { replace: true });
  };
  const m = useMutation({
    mutationFn: () => api<PlatformSignIn>('/api/platform/auth/login', { method: 'POST', body: { username, password } }),
    onSuccess: done,
  });
  const verify = useMutation({
    mutationFn: () => api<PlatformSignIn>('/api/platform/auth/mfa/verify', { method: 'POST', body: { challenge, code: code.trim() } }),
    onSuccess: done,
  });
  if (me) return <Navigate to="/platform" replace />;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (challenge) { if (code.trim()) verify.mutate(); return; }
    if (username && password) m.mutate();
  };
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
        title={challenge ? 'Two-step sign-in' : 'Sign in'}
        subtitle={challenge ? 'Open your authenticator app and type the 6-digit code for the Msingi CIMS console.' : 'Use your Msingi platform username and password.'}>
        {challenge ? (
          <Box component="form" onSubmit={submit}>
            <Stack spacing={2.25} sx={signInFieldsSx}>
              <TextField label="Code" value={code} onChange={(e) => setCode(e.target.value)} autoComplete="one-time-code" autoFocus required fullWidth
                helperText="Lost your phone? Type one of your recovery codes instead (e.g. ABCD-2345)."
                slotProps={{ htmlInput: { inputMode: 'text', maxLength: 9 } }} />
              <ErrorAlert error={verify.error} />
              <Button type="submit" variant="contained" size="large" disabled={!code.trim() || verify.isPending} sx={signInButtonSx}>
                {verify.isPending ? 'Checking…' : 'Continue'}
              </Button>
              <Button onClick={() => { setChallenge(null); setPassword(''); }}>Back</Button>
            </Stack>
          </Box>
        ) : (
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
        )}
      </SignInCard>
    </SignInPage>
  );
}

/**
 * The platform user's password and authenticator app. A temporary password is replaced first; then (b376, H-2) an account
 * without an authenticator app sets one up before it can use the console.
 */
export function PlatformPasswordPage() {
  const { me } = usePlatformSession();
  const setupFirst = !!me?.mfaSetupRequired && !me?.mustChangePassword;
  return (
    <Container maxWidth="sm" disableGutters>
      <PageTitle title={me?.mustChangePassword ? 'Choose your password' : setupFirst ? 'Set up two-step sign-in' : 'Password and sign-in'}
        subtitle={me?.mustChangePassword ? 'You signed in with a temporary password. Choose your own to continue.'
          : setupFirst ? 'The platform console manages every college, so it needs a code from an authenticator app as well as your password.'
            : 'Your other sessions are signed out when you change your password.'} />
      <Stack spacing={2}>
        {!setupFirst && <PasswordCard />}
        {!me?.mustChangePassword && <PlatformMfaCard />}
      </Stack>
    </Container>
  );
}

function PasswordCard() {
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
      if (forced && !t.user.mfaSetupRequired) navigate('/platform', { replace: true });
      else { setDone(true); setCurrent(''); setNext(''); setConfirm(''); }
    },
  });
  return (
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
  );
}

interface MfaStatus { enabled: boolean; enabledAt?: string; required: boolean; recoveryCodesLeft: number }
interface MfaSetup { secret: string; otpauthUri: string; qrPng: string }

/** b376 (H-2): the platform account's authenticator app. Compulsory: it can be renewed or reset by a colleague, not turned off. */
function PlatformMfaCard() {
  const qc = useQueryClient();
  const navigate = useNavigate();
  const { me, signIn } = usePlatformSession();
  const status = useQuery({ queryKey: ['platform', 'mfa'], queryFn: () => api<MfaStatus>('/api/platform/auth/mfa', platform) });
  const [setup, setSetup] = useState<MfaSetup | null>(null);
  const [code, setCode] = useState('');
  const [codes, setCodes] = useState<string[] | null>(null);
  const [renew, setRenew] = useState(false);
  const [password, setPassword] = useState('');
  const [wasRequired] = useState(!!me?.mfaSetupRequired);   // the first set-up returns to the console once the codes are saved
  const start = useMutation({ mutationFn: () => api<MfaSetup>('/api/platform/auth/mfa/setup', { ...platform, method: 'POST' }), onSuccess: (r) => { setSetup(r); setCode(''); } });
  const enable = useMutation({
    mutationFn: () => api<{ recoveryCodes: string[]; token: PlatformToken }>('/api/platform/auth/mfa/enable', { ...platform, method: 'POST', body: { code: code.trim() } }),
    onSuccess: (r) => { setCodes(r.recoveryCodes); setSetup(null); signIn(r.token); qc.invalidateQueries({ queryKey: ['platform', 'mfa'] }); },
  });
  const renewCodes = useMutation({
    mutationFn: () => api<string[]>('/api/platform/auth/mfa/recovery-codes', { ...platform, method: 'POST', body: { password } }),
    onSuccess: (r) => { setCodes(r); setRenew(false); setPassword(''); qc.invalidateQueries({ queryKey: ['platform', 'mfa'] }); },
  });
  const s = status.data;
  if (!s) return <ErrorAlert error={status.error} />;
  return (
    <Card>
      <CardContent>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 0.5 }}>
          <ShieldIcon color={s.enabled ? 'success' : 'disabled'} />
          <Typography variant="h6">Two-step sign-in</Typography>
          {s.enabled ? <Chip size="small" color="success" label="On" /> : <Chip size="small" color="warning" label="Not set up" />}
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          After your password, the console asks for a 6-digit code from an authenticator app on your phone (Google Authenticator, Microsoft Authenticator, Authy…), so a stolen password alone cannot open it.
        </Typography>
        {!s.enabled && !setup && <Button variant="contained" onClick={() => start.mutate()} disabled={start.isPending}>Set up</Button>}
        {setup && (
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2.5} alignItems={{ sm: 'flex-start' }}>
            <Box component="img" src={setup.qrPng} alt="QR code for the authenticator app" sx={{ width: 180, height: 180, border: 1, borderColor: 'divider', borderRadius: 1 }} />
            <Stack spacing={1.25} sx={{ flex: 1 }}>
              <Typography variant="body2">1. Open your authenticator app and scan this code.</Typography>
              <Typography variant="body2" color="text.secondary">Cannot scan? Enter this key: <Box component="span" sx={{ fontFamily: 'monospace', wordBreak: 'break-all' }}>{setup.secret}</Box></Typography>
              <Typography variant="body2">2. Type the 6-digit code the app shows.</Typography>
              <Stack direction="row" spacing={1}>
                <TextField size="small" label="Code" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))}
                  slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 6 } }} autoFocus />
                <Button variant="contained" disabled={code.length !== 6 || enable.isPending} onClick={() => enable.mutate()}>Turn on</Button>
              </Stack>
            </Stack>
          </Stack>
        )}
        {s.enabled && (
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
            <Typography variant="body2" sx={{ flex: 1 }}>{s.recoveryCodesLeft} recovery codes left. Lost your phone? Another platform administrator can reset your authenticator.</Typography>
            <Button onClick={() => setRenew(true)}>New recovery codes</Button>
          </Stack>
        )}
        <ErrorAlert error={start.error ?? enable.error} />
      </CardContent>
      <Dialog open={!!codes} onClose={() => undefined} maxWidth="xs" fullWidth>
        <DialogTitle>Your recovery codes</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 1.5 }}>If you lose your phone, sign in with one of these instead of a code. Each works once. Keep them somewhere safe; they are not shown again.</Typography>
          <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 1, fontFamily: 'monospace', fontSize: 16, p: 1.5, bgcolor: 'action.hover', borderRadius: 1 }}>
            {codes?.map((c) => <span key={c}>{c}</span>)}
          </Box>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => navigator.clipboard?.writeText(codes?.join('\n') ?? '')}>Copy</Button>
          <Button variant="contained" onClick={() => { setCodes(null); if (wasRequired) navigate('/platform', { replace: true }); }}>I have saved them</Button>
        </DialogActions>
      </Dialog>
      <Dialog open={renew} onClose={() => setRenew(false)} maxWidth="xs" fullWidth>
        <DialogTitle>New recovery codes</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 1.5 }}>Your old recovery codes stop working. Confirm with your password.</Typography>
          <PasswordField fullWidth label="Password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" />
          <ErrorAlert error={renewCodes.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setRenew(false)}>Cancel</Button>
          <Button variant="contained" disabled={!password || renewCodes.isPending} onClick={() => renewCodes.mutate()}>Confirm</Button>
        </DialogActions>
      </Dialog>
    </Card>
  );
}
