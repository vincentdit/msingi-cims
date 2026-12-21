import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import DoneIcon from '@mui/icons-material/Check';
import PlaceIcon from '@mui/icons-material/PlaceOutlined';
import EventIcon from '@mui/icons-material/Event';
import PaymentsIcon from '@mui/icons-material/Payments';
import WhatsAppIcon from '@mui/icons-material/WhatsApp';
import PhoneIcon from '@mui/icons-material/PhoneOutlined';
import SmsIcon from '@mui/icons-material/SmsOutlined';
import EmailIcon from '@mui/icons-material/EmailOutlined';
import HelpIcon from '@mui/icons-material/HelpOutline';
import BlockIcon from '@mui/icons-material/RemoveCircleOutline';
import FactCheckIcon from '@mui/icons-material/FactCheckOutlined';
import { Alert, Box, Button, Card, Chip, Container, MenuItem, Paper, Stack, TextField, Tooltip, Typography, useTheme } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { alpha } from '@mui/material/styles';
import { useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link as RouterLink } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import DownloadIcon from '@mui/icons-material/Download';
import type { AdmissionWindow, Application, Profile, Qualification, WindowProgramme } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading } from '../../components/common';
import { CampusIllustration } from '../../components/CampusIllustration';
import { useInstitution } from '../../components/InstitutionContext';
import { usePublicImage } from '../../components/usePublicImage';
import { quickVerdict, whatsappNumber, type QuickAnswers, type QuickVerdict } from './quickCheck';
import SavingsIcon from '@mui/icons-material/SavingsOutlined';
import { loanText } from '../../components/heslb';
import { displayName, groupPaths, topLevel, years } from '../../components/diplomaPaths';

/** A woven-mat (mkeka) texture laid over the banner. */
const MKEKA = `url("data:image/svg+xml,${encodeURIComponent("<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32'><path d='M0 16L16 0L32 16L16 32Z' fill='none' stroke='white' stroke-opacity='0.07' stroke-width='1.5'/><path d='M8 16L16 8L24 16L16 24Z' fill='white' fill-opacity='0.025'/></svg>")}")`;

const HIGHEST: QuickAnswers['highest'][] = ['CSEE', 'ACSEE', 'NVA3', 'NTA4', 'NTA5', 'NTA6'];
const RANK: Record<QuickVerdict, number> = { YES: 0, MAYBE: 1, NO: 2 };

export default function HomePage() {
  const inst = useInstitution();
  const school = inst.kind === 'SCHOOL';
  const places = useQuery({ queryKey: ['public', 'enrolment'], enabled: school,
    queryFn: () => api<{ open: boolean; closesOn?: string }>('/api/public/enrolment') });
  const { t, i18n } = useTranslation();
  const { user } = useSession();
  const q = useQuery({ queryKey: ['public-windows'], queryFn: () => api<AdmissionWindow[]>('/api/public/windows') });
  const window = q.data?.[0];
  const upcoming = useQuery({ queryKey: ['public-windows', 'upcoming'], enabled: q.isSuccess && !window,
    queryFn: () => api<AdmissionWindow[]>('/api/public/windows/upcoming') }).data?.[0];
  const signedIn = !!user('applicant');
  const cta = signedIn ? '/application' : '/register';
  const theme = useTheme();
  const photo = usePublicImage(inst.campusPhoto?.url);
  const caption = inst.campusPhoto?.caption ?? inst.name;
  const chip = { bgcolor: 'rgba(255,255,255,0.16)', backdropFilter: 'blur(4px)', color: 'inherit', fontWeight: 600, '& .MuiChip-icon': { color: 'inherit' } };

  // the applicant's own progress, when signed in
  const realm = { realm: 'applicant' as const };
  const apps = useQuery({ queryKey: ['applicant', 'applications'], enabled: signedIn, queryFn: () => api<Application[]>('/api/applicant/applications', realm) });
  const profile = useQuery({ queryKey: ['applicant', 'profile'], enabled: signedIn, queryFn: () => api<Profile>('/api/applicant/profile', realm) });
  const quals = useQuery({ queryKey: ['applicant', 'qualifications'], enabled: signedIn, queryFn: () => api<Qualification[]>('/api/applicant/qualifications', realm) });
  const mine = window ? apps.data?.find((a) => a.windowId === window.id) : undefined;
  const submitted = !!mine && !['DRAFT', 'PAYMENT_PENDING'].includes(mine.status);
  const done = signedIn ? [
    true,
    true,
    !!profile.data && profile.data.missingFields.length === 0,
    !!mine?.feePaid,
    !!mine?.feePaid && (!!quals.data?.some((x) => !x.registration) || mine.choices.length > 0),
    submitted,
  ] : [];

  // the quick check: two questions, then the programmes they may qualify for come first
  const [highest, setHighest] = useState<QuickAnswers['highest'] | ''>('');
  const [passes, setPasses] = useState<number | ''>('');
  // b311: programmes on HESLB's loan list are marked, and can be shown alone
  const [loanOnly, setLoanOnly] = useState(false);
  const L = loanText(i18n.language);
  // b319: the window's instructions in the language the applicant chose, when the college wrote them in it
  const instructions = (i18n.language === 'sw' && window?.instructionsSw) || window?.instructions;
  // b313: NTA 4 to 6 of a field are one Ordinary Diploma
  const paths = useMemo(() => groupPaths(window?.programmes ?? []), [window]);
  const loans = paths.filter((g) => g.some((p) => p.heslbCluster)).length;
  const answers: QuickAnswers | null = highest !== '' && passes !== '' ? { highest, passes } : null;
  const programmes = useMemo(() => {
    const best = (g: WindowProgramme[]) => g.map((p) => quickVerdict(p.entryRules, answers!)).sort((a, b) => RANK[a] - RANK[b])[0];
    const list = paths.filter((g) => !loanOnly || g.some((p) => p.heslbCluster))
      .map((g) => ({ p: g[0], path: g, verdict: answers ? best(g) : undefined }));
    return answers ? [...list].sort((a, b) => RANK[a.verdict!] - RANK[b.verdict!]) : list;
  }, [paths, answers?.highest, answers?.passes, loanOnly]); // eslint-disable-line react-hooks/exhaustive-deps
  const fits = programmes.filter((x) => x.verdict === 'YES').length;
  const maybe = programmes.filter((x) => x.verdict === 'MAYBE').length;

  // contacts, as on the institution's own adverts: WhatsApp, call, SMS and email
  const wa = whatsappNumber(inst.contactPhone);
  const contacts = [
    wa && { key: 'wa', icon: <WhatsAppIcon />, label: 'WhatsApp', href: `https://wa.me/${wa}?text=${encodeURIComponent(t('home.waText', { name: inst.shortName ?? inst.name }))}` },
    inst.contactPhone && { key: 'call', icon: <PhoneIcon />, label: t('home.call'), href: `tel:${inst.contactPhone.replace(/\s/g, '')}` },
    inst.contactPhone && { key: 'sms', icon: <SmsIcon />, label: 'SMS', href: `sms:${inst.contactPhone.replace(/\s/g, '')}` },
    inst.contactEmail && { key: 'mail', icon: <EmailIcon />, label: t('home.email'), href: `mailto:${inst.contactEmail}` },
  ].filter(Boolean) as { key: string; icon: JSX.Element; label: string; href: string }[];

  const steps = window ? [t('home.how1s'), t('home.how2s'), t('home.how3s'), t('home.how4s', { fee: formatTzs(window.applicationFee) }), t('home.how5s'),
    t('home.how6s', { n: window.maxChoices })] : [];
  const stepsFull = window ? [t('home.how1'), t('home.how2'), t('home.how3'), t('home.how4', { fee: formatTzs(window.applicationFee) }), t('home.how5'),
    t('home.how6', { n: window.maxChoices })] : [];

  return (
    <>
      <Box component="section" aria-label={caption} sx={{ bgcolor: 'primary.dark', color: 'primary.contrastText', position: 'relative', overflow: 'hidden',
        minHeight: { xs: 400, md: 310 }, display: 'flex', alignItems: 'center' }}>
        {/* the institution's picture fills the banner */}
        <Box aria-hidden sx={{ position: 'absolute', inset: 0 }}>
          {photo
            ? <Box component="img" src={photo} alt="" sx={{ width: '100%', height: '100%', objectFit: 'cover', objectPosition: 'center', display: 'block' }} />
            : <>
                <Box sx={{ display: { xs: 'none', md: 'block' }, height: '100%' }}><CampusIllustration wide primary={theme.palette.primary.main} accent={theme.palette.warning.main} name={inst.name} /></Box>
                <Box sx={{ display: { xs: 'block', md: 'none' }, height: '100%' }}><CampusIllustration primary={theme.palette.primary.main} accent={theme.palette.warning.main} name={inst.name} /></Box>
              </>}
        </Box>
        {/* shade it in the institution's colour so the words stay readable */}
        <Box aria-hidden sx={{ position: 'absolute', inset: 0, background: {
          xs: `linear-gradient(180deg, ${alpha(theme.palette.primary.dark, 0.88)} 0%, ${alpha(theme.palette.primary.dark, 0.76)} 60%, ${alpha(theme.palette.primary.dark, 0.5)} 100%)`,
          md: `linear-gradient(90deg, ${alpha(theme.palette.primary.dark, 0.95)} 0%, ${alpha(theme.palette.primary.dark, 0.84)} 40%, ${alpha(theme.palette.primary.dark, 0.35)} 70%, ${alpha(theme.palette.primary.dark, 0.05)} 100%)`,
        } }} />
        <Box aria-hidden sx={{ position: 'absolute', inset: 0, backgroundImage: MKEKA, maskImage: { md: 'linear-gradient(90deg, #000 0%, #000 35%, transparent 65%)' } }} />
        <Container maxWidth="lg" sx={{ position: 'relative', pt: { xs: 4, md: 4 }, pb: { xs: 7, md: 7 } }}>
          <Box sx={{ maxWidth: 680, textShadow: '0 1px 12px rgba(0,0,0,0.25)' }}>
            <Typography sx={{ opacity: 0.9, fontWeight: 600, fontSize: 14, letterSpacing: 0.3 }}>{inst.branding.tagline ?? inst.name}</Typography>
            <Typography variant="h3" component="h1" sx={{ mt: 0.5, fontSize: { xs: 28, md: 38 }, lineHeight: 1.15 }}>
              {/* b446: with no window open there is no year: "Apply online", not "Apply online for" */}
              {t('home.heroTitle', { year: window?.academicYear ?? '' }).replace(/\s+(for|kwa)\s*$/, '')}
            </Typography>
            <Typography sx={{ mt: 1, maxWidth: 560, opacity: 0.92, fontSize: 16 }}>{t('home.heroText')}</Typography>
            {/* b447: a school takes parents' requests for places, not applications in a NACTVET window */}
            {school ? (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mt: 2.5, textShadow: 'none' }} alignItems={{ sm: 'center' }}>
                {places.data?.open ? <>
                  <Button size="large" variant="contained" component={RouterLink} to="/enrol"
                    sx={{ bgcolor: '#F2A900', color: '#0F1B2D', flexShrink: 0, fontWeight: 800, '&:hover': { bgcolor: '#FFBE1A' } }}>
                    {t('home.requestPlace')}
                  </Button>
                  {places.data.closesOn && <Typography variant="body2" sx={{ opacity: 0.9 }}>{t('home.placesOpenUntil', { date: formatDate(places.data.closesOn) })}</Typography>}
                </> : places.isSuccess && <Alert severity="info" sx={{ maxWidth: 560 }}>{t('home.noWindow')}</Alert>}
                <Button variant="text" color="inherit" component={RouterLink} to="/enrol" sx={{ flexShrink: 0, textDecoration: 'underline', textUnderlineOffset: 3 }}>
                  {t('home.checkRequest')}
                </Button>
              </Stack>
            ) : window ? (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mt: 2.5, textShadow: 'none' }} alignItems={{ sm: 'center' }}>
                <Button size="large" variant="contained" component={RouterLink} to={cta}
                  sx={{ bgcolor: '#F2A900', color: '#0F1B2D', flexShrink: 0, fontWeight: 800, '&:hover': { bgcolor: '#FFBE1A' } }}>
                  {submitted ? t('home.viewApplication') : mine ? t('home.continueApplication') : t('home.startApplication')}
                </Button>
                {!signedIn && <Button variant="outlined" color="inherit" component={RouterLink} to="/login" sx={{ flexShrink: 0, borderColor: 'rgba(255,255,255,0.5)' }}>
                  {t('home.resume')}
                </Button>}
                {/* b350: the admission brochure, written by CIMS from the window, programmes, fees and joining instructions */}
                <Button variant="text" color="inherit" startIcon={<DownloadIcon />} sx={{ flexShrink: 0, textDecoration: 'underline', textUnderlineOffset: 3 }}
                  onClick={() => { void download(`/api/public/brochure.pdf?lang=${i18n.language === 'sw' ? 'sw' : 'en'}`, 'applicant', 'brochure.pdf'); }}>
                  {t('manual.brochure')}
                </Button>
              </Stack>
            ) : (
              q.isSuccess && <Alert severity="info" sx={{ mt: 3, maxWidth: 560, textShadow: 'none' }}>
                {upcoming ? t('home.opensOn', { window: upcoming.name, date: formatDateTime(upcoming.opensAt) }) : t('home.noWindow')}
              </Alert>
            )}
            {window && <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap sx={{ mt: 1.5, textShadow: 'none' }}>
              <Chip size="small" icon={<EventIcon />} label={t('home.closes', { date: formatDate(window.closesAt) })} sx={chip} />
              <Chip size="small" icon={<PaymentsIcon />} label={`${t('home.fee')}: ${formatTzs(window.applicationFee)}`} sx={chip} />
              {loans > 0 && <Chip size="small" icon={<SavingsIcon />} label={L.homeChip.replace('{{n}}', String(loans))} onClick={() => setLoanOnly(true)}
                sx={{ ...chip, bgcolor: '#2E9E5B', '&:hover': { bgcolor: '#268a4f' } }} />}
            </Stack>}
            {contacts.length > 0 && <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap alignItems="center" sx={{ mt: 2, textShadow: 'none' }}>
              <Typography variant="body2" sx={{ opacity: 0.85, mr: 0.5 }}>{t('home.askUs')}</Typography>
              {contacts.map((c) => (
                <Button key={c.key} size="small" startIcon={c.icon} href={c.href} target={c.key === 'wa' ? '_blank' : undefined} rel="noopener noreferrer"
                  sx={{ color: 'inherit', bgcolor: c.key === 'wa' ? 'rgba(37,211,102,0.85)' : 'rgba(255,255,255,0.14)', borderRadius: 5, px: 1.5,
                    '&:hover': { bgcolor: c.key === 'wa' ? 'rgb(37,211,102)' : 'rgba(255,255,255,0.24)' } }}>
                  {c.label}
                </Button>
              ))}
            </Stack>}
          </Box>
        </Container>
        <Box sx={{ position: 'absolute', right: { xs: 12, md: 24 }, bottom: { xs: 44, md: 48 }, display: { xs: 'none', sm: 'flex' }, alignItems: 'center', gap: 0.75,
          px: 1.5, py: 0.5, borderRadius: 5, bgcolor: 'rgba(10,20,35,0.55)', backdropFilter: 'blur(6px)', color: '#fff', fontSize: 12, fontWeight: 600 }}>
          <PlaceIcon sx={{ fontSize: 16 }} />{caption}
        </Box>
      </Box>

      <Container maxWidth="lg" sx={{ pb: 4 }}>
        {q.isLoading && <Box sx={{ pt: 4 }}><Loading /></Box>}
        <ErrorAlert error={q.error} onRetry={() => q.refetch()} />
        {window && (
          <>
            {/* how to apply (or the applicant's progress), as one strip lifted onto the banner */}
            <Paper elevation={3} sx={{ mt: -4.5, position: 'relative', borderRadius: 3, px: { xs: 2, md: 2.5 }, py: 1.75 }}>
              <Typography variant="overline" color="text.secondary" sx={{ lineHeight: 1.6, fontWeight: 700 }}>
                {signedIn ? t('home.progressTitle') : t('home.howTitle')}
              </Typography>
              <Box component="ol" sx={{ listStyle: 'none', p: 0, m: 0, mt: 0.5, display: 'grid', gap: 1.5,
                gridTemplateColumns: { xs: '1fr 1fr', sm: 'repeat(3, 1fr)', md: 'repeat(6, 1fr)' } }}>
                {steps.map((step, i) => (
                  <Tooltip key={i} title={stepsFull[i]} placement="bottom" arrow>
                    <Stack component="li" direction="row" spacing={1} alignItems="flex-start">
                      <Box sx={{ width: 24, height: 24, borderRadius: '50%', display: 'grid', placeItems: 'center', fontWeight: 700, flexShrink: 0, fontSize: 12,
                        color: '#fff', bgcolor: done[i] ? 'success.main' : 'secondary.main' }}>
                        {done[i] ? <DoneIcon sx={{ fontSize: 16 }} aria-label={t('home.stepDone')} /> : i + 1}
                      </Box>
                      <Typography variant="body2" sx={{ fontSize: 13, lineHeight: 1.35, pt: 0.25, color: done[i] ? 'text.secondary' : 'text.primary' }}>{step}</Typography>
                    </Stack>
                  </Tooltip>
                ))}
              </Box>
            </Paper>

            <Grid container spacing={3} sx={{ mt: 2.5 }}>
              <Grid size={{ xs: 12, md: 4 }}>
                <Card variant="outlined" sx={{ p: 2, borderRadius: 3, borderColor: alpha(theme.palette.secondary.main, 0.4), bgcolor: alpha(theme.palette.secondary.main, 0.04) }}>
                  <Stack direction="row" spacing={1} alignItems="center">
                    <FactCheckIcon color="secondary" />
                    <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>{t('home.quickTitle')}</Typography>
                  </Stack>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>{t('home.quickText')}</Typography>
                  <Stack spacing={1.5} sx={{ mt: 1.5 }}>
                    <TextField select size="small" label={t('home.quickHighest')} value={highest} onChange={(e) => setHighest(e.target.value as QuickAnswers['highest'])}>
                      {HIGHEST.map((h) => <MenuItem key={h} value={h}>{t(`home.quickLevel_${h}`)}</MenuItem>)}
                    </TextField>
                    <TextField select size="small" label={t('home.quickPasses')} value={passes} onChange={(e) => setPasses(Number(e.target.value))}>
                      {Array.from({ length: 11 }, (_, n) => <MenuItem key={n} value={n}>{n}</MenuItem>)}
                    </TextField>
                  </Stack>
                  {answers && (
                    <Alert severity={fits ? 'success' : maybe ? 'info' : 'warning'} sx={{ mt: 1.5, py: 0.25 }}
                      action={<Button size="small" color="inherit" onClick={() => { setHighest(''); setPasses(''); }}>{t('home.quickClear')}</Button>}>
                      {t(fits && maybe ? 'home.quickResult' : fits ? 'home.quickResultYes' : maybe ? 'home.quickResultMaybe' : 'home.quickNone', { yes: fits, maybe, total: programmes.length })}
                    </Alert>
                  )}
                  <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>{t('home.quickNote')}</Typography>
                </Card>
                {submitted && mine && <Alert severity="success" sx={{ mt: 2 }}>{t('home.submittedNote', { ref: mine.referenceNo, date: formatDateTime(window.closesAt) })}</Alert>}
                {instructions && <Alert severity="info" sx={{ mt: 2 }}>{instructions}</Alert>}
                <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 2 }}>{t('home.levelsNote')}</Typography>
                {!submitted && <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 0.75 }}>{t('home.changeNote', { date: formatDateTime(window.closesAt) })}</Typography>}
              </Grid>
              <Grid size={{ xs: 12, md: 8 }}>
                <Stack direction="row" alignItems="baseline" justifyContent="space-between" sx={{ mb: 1.25 }}>
                  <Typography variant="h6">{t('home.programmes')}</Typography>
                  <Stack direction="row" spacing={1} alignItems="center">
                    {loans > 0 && <Chip size="small" icon={<SavingsIcon />} label={L.filter} clickable color={loanOnly ? 'success' : 'default'}
                      variant={loanOnly ? 'filled' : 'outlined'} onClick={() => setLoanOnly(!loanOnly)} />}
                    <Typography variant="body2" color="text.secondary">{t('home.programmeCount', { count: programmes.length })}</Typography>
                  </Stack>
                </Stack>
                <Box sx={{ display: 'grid', gap: 1.25, gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr' } }}>
                  {programmes.map(({ p, path, verdict }) => <ProgrammeTile key={p.id} p={p} path={path} verdict={verdict} />)}
                </Box>
              </Grid>
            </Grid>
          </>
        )}
      </Container>
    </>
  );
}

function ProgrammeTile({ p, path, verdict }: { p: WindowProgramme; path: WindowProgramme[]; verdict?: QuickVerdict }) {
  const { t, i18n } = useTranslation();
  const theme = useTheme();
  const nta = p.awardFamily === 'NTA';
  // b316: only levels offered together are one award: to NTA 6 an Ordinary Diploma, to NTA 5 a Technician Certificate
  const diploma = path.length > 1;
  const top = topLevel(path);
  const loan = path.some((x) => x.heslbCluster);
  const later = path.slice(1);
  const accent = nta ? theme.palette.primary.main : theme.palette.secondary.main;
  return (
    <Card variant="outlined" sx={{ p: 1.5, borderRadius: 2.5, display: 'flex', flexDirection: 'column', gap: 0.75, borderLeft: `4px solid ${accent}`,
      opacity: verdict === 'NO' ? 0.55 : 1, transition: 'box-shadow .15s, transform .15s',
      '&:hover': { boxShadow: theme.shadows[3], transform: 'translateY(-1px)' } }}>
      <Stack direction="row" justifyContent="space-between" spacing={1} alignItems="flex-start">
        <Box sx={{ minWidth: 0 }}>
          <Typography sx={{ fontWeight: 700, fontSize: 15, lineHeight: 1.3 }}>{displayName(path)}</Typography>
          <Typography variant="caption" color="text.secondary" noWrap component="div">{p.department}</Typography>
        </Box>
        <Chip size="small" sx={{ bgcolor: alpha(accent, 0.12), color: accent, fontWeight: 700, flexShrink: 0 }}
          label={diploma ? t(top >= 6 ? 'home.diplomaYears' : 'home.certificateYears', { count: years(p.awardLevel, top) }) : nta ? `NTA ${p.awardLevel}` : `NVA ${'I'.repeat(p.awardLevel)}`} />
      </Stack>
      {diploma && <Typography variant="caption" sx={{ color: 'secondary.main', fontWeight: 600, mt: -0.5 }}>
        {[p, ...later].map((x) => t('home.joinAt', { level: x.awardLevel, count: years(x.awardLevel, top) })).join(' · ')}
      </Typography>}
      {p.requirementSummary && <Tooltip title={p.requirementSummary} arrow>
        <Typography variant="body2" color="text.secondary" sx={{ fontSize: 12.5, display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden' }}>
          <strong>{t('home.requirements')}:</strong> {p.requirementSummary}
        </Typography>
      </Tooltip>}
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mt: 'auto' }}>
        <Stack direction="row" spacing={1} alignItems="center">
          <Typography variant="caption" color="text.secondary">{t('home.places', { n: p.capacity })}</Typography>
          {loan && <Chip size="small" icon={<SavingsIcon />} label={loanText(i18n.language).badge}
            sx={{ height: 22, bgcolor: '#2E9E5B', color: '#fff', fontWeight: 700, '& .MuiChip-icon': { color: 'inherit' } }} />}
          {verdict === 'YES' && <Chip size="small" color="success" icon={<CheckCircleIcon />} label={t('home.verdictYes')} sx={{ height: 22 }} />}
          {verdict === 'MAYBE' && <Chip size="small" color="info" variant="outlined" icon={<HelpIcon />} label={t('home.verdictMaybe')} sx={{ height: 22 }} />}
          {verdict === 'NO' && <Chip size="small" variant="outlined" icon={<BlockIcon />} label={t('home.verdictNo')} sx={{ height: 22 }} />}
        </Stack>
        <Button size="small" component={RouterLink} to={`/programmes/${p.id}`}>{t('programme.details')}</Button>
      </Stack>
    </Card>
  );
}
