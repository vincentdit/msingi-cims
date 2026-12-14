import { Alert, Box, Button, Card, CardContent, Checkbox, Container, Divider, FormControlLabel, InputAdornment, Link, Stack, TextField, Typography, alpha, useTheme } from '@mui/material';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import LockOutlinedIcon from '@mui/icons-material/LockOutlined';
import PersonAddAltIcon from '@mui/icons-material/PersonAddAlt';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import ReceiptLongOutlinedIcon from '@mui/icons-material/ReceiptLongOutlined';
import SchoolOutlinedIcon from '@mui/icons-material/SchoolOutlined';
import TimelineOutlinedIcon from '@mui/icons-material/TimelineOutlined';
import { InstitutionMark } from '../../components/InstitutionMark';
import { useInstitution } from '../../components/InstitutionContext';
import { usePublicImage } from '../../components/usePublicImage';
import { useMutation } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { PrivacyNoticeLink } from '../../components/PrivacyNoticeDialog';
import { Link as RouterLink, useLocation, useNavigate } from 'react-router-dom';
import { api } from '../../api/client';
import type { TokenResponse } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert } from '../../components/common';
import { NewPasswordFields, PasswordField, passwordOk } from '../../components/PasswordFields';
import { Busy, Waiting } from '../../components/Progress';
import { SignInMessage } from '../../components/SignInLook';

interface OtpSent {
  maskedPhone: string;
  message: string;
  devOtp?: string;
  maskedEmail?: string | null;
}

function AuthCard({ title, subtitle, children }: { title: string; subtitle?: ReactNode; children: ReactNode }) {
  const { t } = useTranslation();
  return (
    <Container maxWidth="sm" sx={{ py: { xs: 4, md: 8 } }}>
      <Card sx={{ borderRadius: 3 }}>
        <CardContent sx={{ p: { xs: 3, sm: 4 } }}>
          <Typography variant="h5" component="h1">{title}</Typography>
          {subtitle && <Typography color="text.secondary" sx={{ mt: 1 }}>{subtitle}</Typography>}
          <Box sx={{ mt: 3 }}>{children}</Box>
        </CardContent>
      </Card>
      <Typography variant="body2" color="text.secondary" textAlign="center" sx={{ mt: 2 }}>
        <Link component={RouterLink} to="/help">{t('auth.needHelp')}</Link>
      </Typography>
    </Container>
  );
}

function DevCode({ code }: { code?: string }) {
  const { t } = useTranslation();
  return code ? <Alert severity="warning" sx={{ mb: 2 }}>{t('auth.devCode', { code })}</Alert> : null;
}

interface NectaCandidate {
  indexNumber: string; examYear: number; firstName: string; middleName?: string; surname: string; fullName: string; sex?: 'M' | 'F';
  centreName?: string; division?: string; points?: number; subjects: { code: string; name: string; grade: string }[]; alreadyRegistered: boolean;
  premNumber?: string;
}

const YEARS = Array.from({ length: new Date().getFullYear() - 1987 }, (_, i) => new Date().getFullYear() - i);

/** Registration: the Form Four index number and year first; NECTA supplies the name and results, which the applicant confirms. */
export function RegisterPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [index, setIndex] = useState('');
  const [year, setYear] = useState(String(new Date().getFullYear() - 1));
  const [candidate, setCandidate] = useState<NectaCandidate | null>(null);
  const [confirmed, setConfirmed] = useState(false);
  const [f, setF] = useState({ phone: '', email: '', password: '', acceptPrivacyNotice: false });
  const [confirm, setConfirm] = useState('');
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) =>
    setF({ ...f, [k]: e.target.type === 'checkbox' ? e.target.checked : e.target.value });
  // "S0101/0001/2023" typed in one go fills in the year
  const onIndex = (v: string) => {
    const m = v.trim().toUpperCase().match(/^([SP]\d{4}[/-]\d{4})[/-](\d{4})$/);
    if (m) { setIndex(m[1].replace('-', '/')); setYear(m[2]); } else setIndex(v.toUpperCase());
  };
  const lookup = useMutation({
    mutationFn: () => api<NectaCandidate>('/api/applicant-auth/necta-lookup', { method: 'POST', body: { indexNumber: index, examYear: Number(year) } }),
    onSuccess: (c) => { setCandidate(c); setConfirmed(false); },
  });
  const m = useMutation({
    mutationFn: () => api<OtpSent & { userId: number }>('/api/applicant-auth/register', { method: 'POST',
      body: { indexNumber: candidate!.indexNumber, examYear: candidate!.examYear, phone: f.phone, email: f.email || null, password: f.password, acceptPrivacyNotice: f.acceptPrivacyNotice } }),
    onSuccess: (r) => navigate('/verify-phone', { state: { phone: f.phone, email: f.email, masked: r.maskedPhone, maskedEmail: r.maskedEmail, devOtp: r.devOtp } }),
  });
  const reset = () => { setCandidate(null); setConfirmed(false); lookup.reset(); m.reset(); };

  return (
    <AuthCard title={t('auth.registerTitle')} subtitle={!candidate ? t('auth.nectaIntro') : undefined}>
      {!candidate && (
        <form onSubmit={(e) => { e.preventDefault(); lookup.mutate(); }}>
          <Stack spacing={2}>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField label={t('auth.indexNumber')} value={index} onChange={(e) => onIndex(e.target.value)} required autoFocus
                placeholder="S0101/0001" helperText={t('auth.indexHelp')} sx={{ flex: 2 }} slotProps={{ htmlInput: { autoCapitalize: 'characters', spellCheck: false } }} />
              <TextField select label={t('auth.examYear')} value={year} onChange={(e) => setYear(e.target.value)} required sx={{ flex: 1 }}
                slotProps={{ select: { native: true } }}>
                {YEARS.map((y) => <option key={y} value={y}>{y}</option>)}
              </TextField>
            </Stack>
            <ErrorAlert error={lookup.error} />
            <Button type="submit" variant="contained" size="large" disabled={lookup.isPending || !index.trim()}>{lookup.isPending ? <Busy label={t('common.fetching')} /> : t('auth.find')}</Button>
            <Waiting active={lookup.isPending} message={t('auth.fetchingNecta')} />
            <Link component={RouterLink} to="/login" textAlign="center">{t('auth.haveAccount')}</Link>
          </Stack>
        </form>
      )}

      {candidate && !confirmed && (
        <Stack spacing={2}>
          <Typography variant="subtitle2" color="text.secondary">{t('auth.confirmTitle')}</Typography>
          <Card variant="outlined" sx={{ borderRadius: 2 }}>
            <CardContent>
              <Typography variant="h6">{candidate.fullName}</Typography>
              <Typography variant="body2" color="text.secondary">
                {[candidate.indexNumber + ' · ' + candidate.examYear, candidate.sex && t(`auth.sex${candidate.sex}`), candidate.centreName].filter(Boolean).join(' · ')}
              </Typography>
              {candidate.premNumber && <Typography variant="body2" color="text.secondary">{t('app.premNumber')}: <strong>{candidate.premNumber}</strong></Typography>}
              {(candidate.division || candidate.points != null) && (
                <Typography variant="body2" sx={{ mt: 1, fontWeight: 600 }}>
                  {[candidate.division && t('auth.division', { division: candidate.division }), candidate.points != null && t('auth.points', { points: candidate.points })].filter(Boolean).join(' · ')}
                </Typography>
              )}
              <Box sx={{ mt: 1.5, display: 'flex', flexWrap: 'wrap', gap: 0.75 }}>
                {candidate.subjects.map((s) => (
                  <Box key={s.code + s.name} sx={{ px: 1, py: 0.25, borderRadius: 1, bgcolor: 'action.hover', fontSize: 13 }}>{s.name} <b>{s.grade}</b></Box>
                ))}
              </Box>
            </CardContent>
          </Card>
          {candidate.alreadyRegistered ? (
            <>
              <Alert severity="info">{t('auth.alreadyRegistered')}</Alert>
              <Button variant="contained" component={RouterLink} to="/login">{t('auth.signIn')}</Button>
              <Button onClick={reset}>{t('auth.notMe')}</Button>
            </>
          ) : (
            <>
              <Button variant="contained" size="large" onClick={() => setConfirmed(true)}>{t('auth.isMe')}</Button>
              <Button onClick={reset}>{t('auth.notMe')}</Button>
            </>
          )}
        </Stack>
      )}

      {candidate && confirmed && (
        <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
          <Stack spacing={2}>
            <Alert severity="success" icon={false} action={<Button size="small" onClick={reset}>{t('auth.notMe').split(' — ')[0]}</Button>}>
              {t('auth.accountFor', { name: candidate.fullName, index: `${candidate.indexNumber}/${candidate.examYear}` })}
            </Alert>
            <TextField label={t('auth.phone')} value={f.phone} onChange={set('phone')} required placeholder="0712 345 678" inputMode="tel" autoComplete="tel" autoFocus />
            <TextField label={t('auth.email')} value={f.email} onChange={set('email')} type="email" autoComplete="email" />
            <NewPasswordFields password={f.password} confirm={confirm} onPassword={(v) => setF({ ...f, password: v })} onConfirm={setConfirm} />
            <FormControlLabel control={<Checkbox checked={f.acceptPrivacyNotice} onChange={set('acceptPrivacyNotice')} />}
              label={<Typography variant="body2">{t('auth.privacyBefore')}<PrivacyNoticeLink onAgree={() => setF((x) => ({ ...x, acceptPrivacyNotice: true }))}>{t('auth.privacyLink')}</PrivacyNoticeLink>{t('auth.privacyAfter')}</Typography>} />
            <ErrorAlert error={m.error} />
            <Button type="submit" variant="contained" size="large"
              disabled={m.isPending || !f.acceptPrivacyNotice || !passwordOk(f.password) || confirm !== f.password}>{t('auth.create')}</Button>
          </Stack>
        </form>
      )}
    </AuthCard>
  );
}

export function VerifyPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { signIn } = useSession();
  const state = (useLocation().state ?? {}) as { phone?: string; email?: string; masked?: string; maskedEmail?: string | null; devOtp?: string };
  const [phone, setPhone] = useState(state.phone ?? '');
  const [knownPhone, setKnownPhone] = useState(!!state.phone);
  const [sentTo, setSentTo] = useState({ phone: state.masked ?? state.phone ?? '', email: state.maskedEmail ?? null });
  const [code, setCode] = useState('');
  const [devOtp, setDevOtp] = useState(state.devOtp);
  const [notice, setNotice] = useState<string | null>(null);
  const [editing, setEditing] = useState(false);
  const [c, setC] = useState({ phone: state.phone ?? '', email: state.email ?? '', password: '' });
  const sent = (r: OtpSent) => { setDevOtp(r.devOtp); setSentTo({ phone: r.maskedPhone, email: r.maskedEmail ?? null }); setCode(''); };
  const verify = useMutation({
    mutationFn: () => api<TokenResponse>('/api/applicant-auth/verify', { method: 'POST', body: { phone, code } }),
    onSuccess: (tok) => { signIn('applicant', tok); navigate('/application'); },
  });
  const resend = useMutation({
    mutationFn: () => api<OtpSent>('/api/applicant-auth/resend-code', { method: 'POST', body: { phone } }),
    onSuccess: (r) => { sent(r); setNotice(t('auth.codeResent')); },
  });
  const change = useMutation({
    mutationFn: () => api<OtpSent>('/api/applicant-auth/change-contact', { method: 'POST',
      body: { phone, password: c.password, newPhone: c.phone, newEmail: c.email.trim() || null } }),
    onSuccess: (r) => {
      sent(r); setPhone(c.phone); setKnownPhone(true); setEditing(false); setC({ ...c, password: '' });
      setNotice(t('auth.contactChanged'));
    },
  });

  return (
    <AuthCard title={t('auth.verifyTitle')}
      subtitle={sentTo.email ? t('auth.verifyTextBoth', { phone: sentTo.phone, email: sentTo.email }) : t('auth.verifyText', { phone: sentTo.phone })}>
      {!editing ? (
        <form onSubmit={(e) => { e.preventDefault(); verify.mutate(); }}>
          <Stack spacing={2}>
            <DevCode code={devOtp} />
            {notice && <Alert severity="success" onClose={() => setNotice(null)}>{notice}</Alert>}
            {!knownPhone && <TextField label={t('auth.phone')} value={phone} onChange={(e) => setPhone(e.target.value)} required />}
            <TextField label={t('auth.code')} value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} required inputMode="numeric" autoComplete="one-time-code" slotProps={{ htmlInput: { maxLength: 8, style: { letterSpacing: 6, fontSize: 22 } } }} />
            <ErrorAlert error={verify.error ?? resend.error} />
            <Button type="submit" variant="contained" size="large" disabled={verify.isPending}>{t('auth.verify')}</Button>
            <Button onClick={() => resend.mutate()} disabled={resend.isPending || !phone}>{t('auth.resend')}</Button>
            {phone && (
              <Typography variant="body2" color="text.secondary" textAlign="center">
                {t('auth.wrongContact')}{' '}
                <Link component="button" type="button" onClick={() => { setC({ ...c, phone: c.phone || phone }); setEditing(true); setNotice(null); }}>{t('auth.correctIt')}</Link>
              </Typography>
            )}
          </Stack>
        </form>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); change.mutate(); }}>
          <Stack spacing={2}>
            <Typography variant="subtitle1" fontWeight={600}>{t('auth.correctTitle')}</Typography>
            <Typography variant="body2" color="text.secondary">{t('auth.correctText')}</Typography>
            <TextField label={t('auth.phone')} value={c.phone} onChange={(e) => setC({ ...c, phone: e.target.value })} required inputMode="tel" autoComplete="tel" />
            <TextField label={t('auth.email')} type="email" value={c.email} onChange={(e) => setC({ ...c, email: e.target.value })} autoComplete="email" />
            <PasswordField label={t('auth.passwordChosen')} value={c.password} onChange={(e) => setC({ ...c, password: e.target.value })} autoComplete="current-password" required />
            <ErrorAlert error={change.error} />
            <Button type="submit" variant="contained" size="large" disabled={change.isPending || !c.phone.trim() || !c.password}>{t('auth.saveAndSend')}</Button>
            <Button onClick={() => { setEditing(false); change.reset(); }}>{t('auth.back')}</Button>
          </Stack>
        </form>
      )}
    </AuthCard>
  );
}

export function LoginPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { signIn } = useSession();
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/application';
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const m = useMutation({
    mutationFn: () => api<TokenResponse>('/api/applicant-auth/login', { method: 'POST', body: { login, password } }),
    onSuccess: (tok) => { signIn('applicant', tok); navigate(from); },
    onError: (e: unknown) => {
      const code = (e as { problem?: { code?: string } }).problem?.code;
      if (code === 'ACCOUNT_NOT_VERIFIED') navigate('/verify-phone', { state: /^[SP]\d{4}/i.test(login.trim()) ? {} : { phone: login } });
    },
  });

  return (
    <Container maxWidth="md" sx={{ py: { xs: 3, md: 7 } }}>
      <Card sx={{ borderRadius: 4, overflow: 'hidden', boxShadow: '0 18px 50px rgba(15,27,45,.12)', display: 'grid', gridTemplateColumns: { xs: '1fr', md: '5fr 6fr' } }}>
        <LoginBrandPanel />
        <CardContent sx={{ p: { xs: 3, sm: 5 }, '&:last-child': { pb: { xs: 3, sm: 5 } } }}>
          <Typography variant="h4" component="h1" sx={{ fontWeight: 700, fontSize: { xs: 26, sm: 30 } }}>{t('auth.loginWelcome')}</Typography>
          <Typography color="text.secondary" sx={{ mt: 0.75, mb: 3 }}>{t('auth.loginSub')}</Typography>
          {new URLSearchParams(window.location.search).get('idle') === '1' && <Alert severity="info" sx={{ mb: 2 }}>{t('idle.signedOut')}</Alert>}
          <SignInMessage sx={{ mb: 2 }} />
          <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
            <Stack spacing={2.25} sx={{
              // the browser's autofill paints fields light blue: keep them white
              '& input:-webkit-autofill': { WebkitBoxShadow: '0 0 0 100px #fff inset', WebkitTextFillColor: 'inherit' },
              '& .MuiOutlinedInput-root': { borderRadius: 2.5 },
            }}>
              <TextField label={t('auth.login')} value={login} onChange={(e) => setLogin(e.target.value)} required autoComplete="username" autoFocus
                helperText={t('auth.loginHint')}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><PersonOutlineIcon color="action" /></InputAdornment> } }} />
              <Box>
                <PasswordField label={t('auth.password')} value={password} onChange={(e) => setPassword(e.target.value)} required autoComplete="current-password" fullWidth
                  slotProps={{ input: { startAdornment: <InputAdornment position="start"><LockOutlinedIcon color="action" /></InputAdornment> } }} />
                <Box sx={{ textAlign: 'right', mt: 0.75 }}>
                  <Link component={RouterLink} to="/forgot-password" underline="hover" variant="body2" sx={{ fontWeight: 600 }}>{t('auth.forgot')}</Link>
                </Box>
              </Box>
              <ErrorAlert error={m.error} />
              <Button type="submit" variant="contained" size="large" disabled={m.isPending} endIcon={!m.isPending && <ArrowForwardIcon />}
                sx={{ py: 1.4, borderRadius: 2.5, fontSize: 16, fontWeight: 700 }}>
                {m.isPending ? t('auth.signingIn') : t('auth.signIn')}
              </Button>
              <Divider sx={{ color: 'text.secondary', fontSize: 14 }}>{t('auth.newHere')}</Divider>
              <Button component={RouterLink} to="/register" variant="outlined" size="large" startIcon={<PersonAddAltIcon />}
                sx={{ py: 1.2, borderRadius: 2.5, fontWeight: 700 }}>{t('auth.createAccount')}</Button>
            </Stack>
          </form>
        </CardContent>
      </Card>
      <Typography variant="body2" color="text.secondary" textAlign="center" sx={{ mt: 2.5 }}>
        <Link component={RouterLink} to="/help">{t('auth.needHelp')}</Link>
      </Typography>
    </Container>
  );
}

/** b347: the institution's side of the sign-in card: its mark and name on its colour (or campus photo), and what the portal is for. */
function LoginBrandPanel() {
  const { t } = useTranslation();
  const inst = useInstitution();
  const photo = usePublicImage(inst.campusPhoto?.url);
  const theme = useTheme();
  const colour = inst.branding.primaryColor && /^#[0-9A-Fa-f]{6}$/.test(inst.branding.primaryColor) ? inst.branding.primaryColor : theme.palette.primary.main;
  const perks = [
    { icon: <SchoolOutlinedIcon fontSize="small" />, text: t('auth.perkApply') },
    { icon: <TimelineOutlinedIcon fontSize="small" />, text: t('auth.perkTrack') },
    { icon: <ReceiptLongOutlinedIcon fontSize="small" />, text: t('auth.perkLetter') },
  ];
  return (
    <Box sx={{ position: 'relative', color: '#fff', p: { xs: 3, sm: 4.5 }, display: 'flex', flexDirection: 'column', gap: 3, minHeight: { md: 480 },
      background: photo
        ? `linear-gradient(160deg, ${alpha(colour, 0.92)} 0%, ${alpha('#0F1B2D', 0.88)} 100%), url(${photo}) center / cover no-repeat`
        : `linear-gradient(160deg, ${colour} 0%, #0F1B2D 100%)` }}>
      {/* soft rings for depth */}
      <Box aria-hidden sx={{ position: 'absolute', width: 260, height: 260, borderRadius: '50%', border: '40px solid rgba(255,255,255,.06)', right: -90, bottom: -90 }} />
      <Box aria-hidden sx={{ position: 'absolute', width: 120, height: 120, borderRadius: '50%', bgcolor: 'rgba(255,255,255,.05)', right: 40, top: -40 }} />
      <Stack direction="row" spacing={1.5} alignItems="center" sx={{ position: 'relative' }}>
        <InstitutionMark size={56} framed />
        <Box sx={{ minWidth: 0 }}>
          <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 20, lineHeight: 1.2 }}>{inst.shortName ?? inst.name}</Typography>
          <Typography variant="caption" sx={{ opacity: 0.85, letterSpacing: 1, textTransform: 'uppercase' }}>{t('auth.portalName')}</Typography>
        </Box>
      </Stack>
      <Typography sx={{ position: 'relative', fontSize: { xs: 16, md: 19 }, fontWeight: 600, lineHeight: 1.4, opacity: 0.95, display: { xs: 'none', sm: 'block' } }}>
        {inst.branding.tagline || inst.name}
      </Typography>
      <Stack spacing={1.75} sx={{ position: 'relative', mt: { md: 'auto' }, display: { xs: 'none', md: 'flex' } }}>
        {perks.map((p) => (
          <Stack key={p.text} direction="row" spacing={1.5} alignItems="center">
            <Box sx={{ width: 36, height: 36, borderRadius: 2, bgcolor: 'rgba(255,255,255,.14)', display: 'grid', placeItems: 'center', flexShrink: 0 }}>{p.icon}</Box>
            <Typography variant="body2" sx={{ opacity: 0.95 }}>{p.text}</Typography>
          </Stack>
        ))}
      </Stack>
    </Box>
  );
}

export function ForgotPasswordPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [phone, setPhone] = useState('');
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [sent, setSent] = useState<OtpSent | null>(null);
  const send = useMutation({
    mutationFn: () => api<OtpSent>('/api/applicant-auth/forgot-password', { method: 'POST', body: { phone } }),
    onSuccess: setSent,
  });
  const reset = useMutation({
    mutationFn: () => api('/api/applicant-auth/reset-password', { method: 'POST', body: { phone, code, newPassword: password } }),
    onSuccess: () => navigate('/login'),
  });

  return (
    <AuthCard title={t('auth.forgotTitle')}>
      <Stack spacing={2}>
        <TextField label={t('auth.phone')} value={phone} onChange={(e) => setPhone(e.target.value)} disabled={!!sent} />
        {!sent ? (
          <Button variant="contained" onClick={() => send.mutate()} disabled={send.isPending || !phone}>{t('auth.sendCode')}</Button>
        ) : (
          <>
            <Alert severity="info">{sent.message}</Alert>
            <DevCode code={sent.devOtp} />
            <TextField label={t('auth.code')} value={code} onChange={(e) => setCode(e.target.value)} inputMode="numeric" />
            <NewPasswordFields label={t('auth.newPassword')} password={password} confirm={confirm} onPassword={setPassword} onConfirm={setConfirm} />
            <Button variant="contained" onClick={() => reset.mutate()} disabled={reset.isPending || !code || !passwordOk(password) || confirm !== password}>{t('auth.reset')}</Button>
          </>
        )}
        <ErrorAlert error={send.error ?? reset.error} />
      </Stack>
    </AuthCard>
  );
}
