import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import CheckCircleIcon from '@mui/icons-material/CheckCircleOutline';
import EventIcon from '@mui/icons-material/Event';
import ShareIcon from '@mui/icons-material/Share';
import StarIcon from '@mui/icons-material/AutoAwesome';
import ScheduleIcon from '@mui/icons-material/Schedule';
import GroupsIcon from '@mui/icons-material/Groups';
import SchoolIcon from '@mui/icons-material/School';
import PaymentsIcon from '@mui/icons-material/Payments';
import EventAvailableIcon from '@mui/icons-material/EventAvailable';
import EventBusyIcon from '@mui/icons-material/EventBusy';
import FactCheckIcon from '@mui/icons-material/FactCheckOutlined';
import { Alert, Box, Button, Card, CardContent, Chip, Container, Divider, Snackbar, Stack, Typography } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, formatDate, formatTzs } from '../../api/client';
import type { ProgrammeAdvert } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading } from '../../components/common';
import { useInstitution } from '../../components/InstitutionContext';
import { InstitutionMark } from '../../components/InstitutionMark';
import { ProgrammeArt, artKind } from '../../components/ProgrammeArt';
import { usePublicImage } from '../../components/usePublicImage';
import { LoanCard } from '../../components/LoanCard';
import SavingsIcon from '@mui/icons-material/SavingsOutlined';
import { loanText } from '../../components/heslb';
import { setLanguage } from '../../i18n';
import { rememberChoice } from './applyFor';

/** The woven-mat (mkeka) texture of the banners. */
const MKEKA = `url("data:image/svg+xml,${encodeURIComponent("<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32'><path d='M0 16L16 0L32 16L16 32Z' fill='none' stroke='white' stroke-opacity='0.06' stroke-width='1.5'/></svg>")}")`;

/**
 * A programme's own page, which the links shared on Facebook and WhatsApp open: the year's fee and its instalments, the entry
 * requirements in the language on screen, the selling points, the dates, and Apply now (which keeps the programme ready to choose).
 */
export default function ProgrammePage() {
  const { code = '' } = useParams();
  const [params] = useSearchParams();
  const { t, i18n } = useTranslation();
  const inst = useInstitution();
  const navigate = useNavigate();
  const { user } = useSession();
  const [copied, setCopied] = useState(false);
  const lang = params.get('lang');

  useEffect(() => {
    if ((lang === 'sw' || lang === 'en') && i18n.language !== lang) void setLanguage(lang);
  }, [lang]);

  const q = useQuery({ queryKey: ['public-programme', code], retry: false,
    queryFn: () => api<ProgrammeAdvert>(`/api/public/programmes/${encodeURIComponent(code)}`) });
  const a = q.data;
  const photo = usePublicImage(a?.photoUrl); // b310: the college's own photo, when uploaded
  const sw = i18n.language === 'sw';

  useEffect(() => {
    if (a) document.title = `${a.name} — ${inst.name}`;
  }, [a, inst.name]);

  if (q.isLoading) return <Container sx={{ py: 6 }}><Loading /></Container>;
  if (!a) {
    return (
      <Container maxWidth="md" sx={{ py: 6 }}>
        {(q.error as { status?: number } | null)?.status === 404 || q.isError
          ? <Alert severity="info" action={<Button component={RouterLink} to="/">{t('programme.back')}</Button>}>{t('programme.notFound')}</Alert>
          : <ErrorAlert error={q.error} onRetry={() => q.refetch()} />}
      </Container>
    );
  }

  const routes = sw ? a.routesSw : a.routesEn;
  const entries = a.entries ?? [];
  const years = a.durationSemesters % 2 === 0 ? a.durationSemesters / 2 : null;
  const share = `${window.location.origin}${a.path}${sw ? '?lang=sw' : ''}`;
  const apply = () => {
    rememberChoice({ code: a.code, windowProgrammeId: a.windowProgrammeId, windowId: a.windowId });
    navigate(user('applicant') ? '/application' : '/register');
  };
  const doShare = async () => {
    const nav = window.navigator as Navigator & { share?: (d: ShareData) => Promise<void> };
    if (nav.share) {
      try {
        await nav.share({ title: a.name, url: share });
        return;
      } catch {
        /* cancelled: copy instead */
      }
    }
    try {
      await nav.clipboard.writeText(share);
      setCopied(true);
    } catch {
      /* clipboard unavailable */
    }
  };

  const kind = artKind(a.name, a.department);
  const facts: [JSX.Element, string, string][] = [
    [<ScheduleIcon key="d" />, t('programme.duration'), years ? t('programme.years', { count: years }) : t('programme.semesters', { n: a.durationSemesters })],
    [<GroupsIcon key="p" />, t('programme.places'), String(a.capacity)],
    [<SchoolIcon key="i" />, t('programme.intake'), a.intake.includes(a.academicYear) ? a.intake : `${a.intake} · ${a.academicYear}`],
    [<PaymentsIcon key="f" />, t('programme.applicationFee'), formatTzs(a.applicationFee)],
    [<EventAvailableIcon key="o" />, t('programme.opens'), formatDate(a.opensAt)],
    [<EventBusyIcon key="c" />, t('programme.closes'), formatDate(a.closesAt)],
  ];

  // b309: one screen: the banner with the picture, then who can apply beside the key facts
  return (
    <>
      <Box sx={{ bgcolor: 'primary.dark', color: 'primary.contrastText', py: { xs: 3, md: 3.5 }, backgroundImage: MKEKA }}>
        <Container maxWidth="lg">
          <Grid container spacing={{ xs: 2.5, md: 4 }} alignItems="center">
            <Grid size={{ xs: 12, md: 7 }}>
              <Button component={RouterLink} to="/" size="small" startIcon={<ArrowBackIcon />} sx={{ color: 'inherit', opacity: 0.85, mb: 1, ml: -1 }}>{t('programme.back')}</Button>
              <Stack direction="row" spacing={1} sx={{ mb: 1.25 }} flexWrap="wrap" useFlexGap>
                <Chip size="small" color="warning" label={entries.length ? `${a.awardName.replace(/ \(.*\)$/, '')} · NTA Level ${entries[0].level}–${a.awardLevel}` : a.awardFamily === 'NTA' ? `NTA Level ${a.awardLevel}` : `NVA Level ${'I'.repeat(a.awardLevel)}`} sx={{ color: '#0F1B2D', fontWeight: 700 }} />
                {!!a.heslbCluster && <Chip size="small" icon={<SavingsIcon />} label={loanText(i18n.language).badge}
                  sx={{ bgcolor: '#2E9E5B', color: '#fff', fontWeight: 700, '& .MuiChip-icon': { color: 'inherit' } }} />}
                <Chip size="small" icon={<EventIcon />} label={a.open ? `${t('programme.closes')}: ${formatDate(a.closesAt)}` : t('programme.notOpenYet', { date: formatDate(a.opensAt) })}
                  sx={{ bgcolor: 'rgba(255,255,255,0.16)', color: 'inherit', fontWeight: 600, '& .MuiChip-icon': { color: 'inherit' } }} />
              </Stack>
              <Typography variant="h3" component="h1" sx={{ fontSize: { xs: 26, md: 34 }, lineHeight: 1.15 }}>{a.name}</Typography>
              <Typography sx={{ mt: 0.75, opacity: 0.9 }}>{a.awardName} · {a.department}</Typography>
              <Box sx={{ mt: 1.75 }}>
                {a.fee?.total ? (
                  <>
                    <Typography sx={{ fontSize: { xs: 20, md: 24 }, fontWeight: 800 }}>{t('programme.feeYear', { amount: formatTzs(a.fee.total) })}</Typography>
                    {a.fee.instalments > 1 && <Typography variant="body2" sx={{ opacity: 0.9 }}>
                      {t('programme.instalments', { n: a.fee.instalments })}{a.fee.firstInstalment ? ` — ${t('programme.firstInstalment', { amount: formatTzs(a.fee.firstInstalment) })}` : ''}
                    </Typography>}
                  </>
                ) : <Typography variant="body2" sx={{ opacity: 0.85 }}>{t('programme.noFee')}</Typography>}
              </Box>
              <Stack direction="row" spacing={1.5} sx={{ mt: 2 }} flexWrap="wrap" useFlexGap>
                <Button size="large" variant="contained" onClick={apply} disabled={!a.open}
                  sx={{ bgcolor: '#F2A900', color: '#0F1B2D', fontWeight: 800, px: 3.5, '&:hover': { bgcolor: '#FFBE1A' } }}>{t('programme.apply')}</Button>
                <Button size="large" variant="outlined" startIcon={<ShareIcon />} onClick={doShare} sx={{ color: 'inherit', borderColor: 'rgba(255,255,255,0.5)' }}>{t('programme.share')}</Button>
              </Stack>
              {a.open && <Typography variant="caption" component="p" sx={{ mt: 1, opacity: 0.8, maxWidth: 520 }}>{t('programme.applyNote')}</Typography>}
            </Grid>
            <Grid size={{ xs: 12, md: 5 }}>
              <Box sx={{ position: 'relative', aspectRatio: '8 / 5', borderRadius: 3, overflow: 'hidden', boxShadow: '0 12px 32px rgba(0,0,0,0.35)', border: '3px solid rgba(255,255,255,0.85)' }}>
                {photo ? <Box component="img" src={photo} alt={a.name} sx={{ width: '100%', height: '100%', objectFit: 'cover', display: 'block' }} />
                  : <ProgrammeArt kind={kind} />}
                <Stack direction="row" spacing={1} alignItems="center" sx={{ position: 'absolute', left: 10, top: 10, bgcolor: 'rgba(255,255,255,0.94)', color: 'text.primary',
                  borderRadius: 2, pl: 0.5, pr: 1.25, py: 0.5, maxWidth: 'calc(100% - 20px)', boxShadow: 2 }}>
                  <InstitutionMark size={34} />
                  <Box sx={{ minWidth: 0 }}>
                    <Typography sx={{ fontWeight: 700, fontSize: 13, lineHeight: 1.2 }} noWrap>{inst.shortName ?? inst.name}</Typography>
                    <Typography sx={{ fontSize: 11, lineHeight: 1.2 }} color="text.secondary" noWrap>{inst.name}</Typography>
                  </Box>
                </Stack>
              </Box>
            </Grid>
          </Grid>
        </Container>
      </Box>

      <Container maxWidth="lg" sx={{ py: { xs: 2.5, md: 3 } }}>
        <Grid container spacing={3}>
          <Grid size={{ xs: 12, md: 7 }}>
            {!!a.heslbCluster && <Box sx={{ mb: 2 }}><LoanCard cluster={a.heslbCluster} /></Box>}
            <Card variant="outlined" sx={{ borderRadius: 3 }}>
              <CardContent>
                <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1.5 }}>
                  <FactCheckIcon color="secondary" />
                  <Typography variant="h6" sx={{ fontSize: 18 }}>{t('programme.requirements')}</Typography>
                </Stack>
                {/* b313: an Ordinary Diploma: the first way in, then the shorter ones */}
                {!!entries.length && <Chip size="small" color="secondary" sx={{ mb: 1.5, fontWeight: 700 }}
                  label={t('programme.joinAt', { level: entries[0].level, count: entries[0].years, award: a.awardName.replace(/ \(.*\)$/, '') })} />}
                {routes.length === 0 ? <Typography>{a.requirementSummary || t('programme.openEntry')}</Typography> : (
                  <Stack spacing={1}>
                    {routes.map((r, i) => (
                      <Box key={i}>
                        {i > 0 && <Divider sx={{ my: 1 }}><Typography variant="caption" color="text.secondary" sx={{ fontWeight: 700, textTransform: 'uppercase' }}>{t('programme.or')}</Typography></Divider>}
                        <Stack direction="row" spacing={1.25} alignItems="flex-start">
                          {routes.length > 1
                            ? <Chip size="small" label={t('programme.option', { n: i + 1 })} color="secondary" variant="outlined" sx={{ fontWeight: 700, flexShrink: 0, mt: '1px' }} />
                            : <CheckCircleIcon color="secondary" fontSize="small" sx={{ mt: '3px' }} />}
                          <Typography sx={{ fontSize: 15 }}>{r.charAt(0).toUpperCase() + r.slice(1)}</Typography>
                        </Stack>
                      </Box>
                    ))}
                  </Stack>
                )}
                {entries.slice(1).map((e) => {
                  const r = sw ? e.routesSw : e.routesEn;
                  return (
                    <Box key={e.windowProgrammeId} sx={{ mt: 2, p: 1.5, borderRadius: 2, bgcolor: 'action.hover' }}>
                      <Chip size="small" color="secondary" variant="outlined" sx={{ fontWeight: 700, mb: 1 }} label={t('programme.joinAt', { level: e.level, count: e.years, award: a.awardName.replace(/ \(.*\)$/, '') })} />
                      {r.length ? r.map((x, i) => (
                        <Typography key={i} variant="body2">{i > 0 ? `${t('programme.or')}: ` : ''}{x.charAt(0).toUpperCase() + x.slice(1)}</Typography>
                      )) : <Typography variant="body2">{e.requirementSummary}</Typography>}
                      {!!e.fee?.total && <Typography variant="body2" sx={{ mt: 0.5, fontWeight: 600 }}>{t('programme.feeYear', { amount: formatTzs(e.fee.total) })}</Typography>}
                    </Box>
                  );
                })}
                {/* b312: NACTVET's own words, as it publishes them */}
                {routes.length > 0 && a.requirementSummary && a.requirementSummary !== 'As NACTVET publishes' && (
                  <Box sx={{ mt: 2, pl: 1.5, borderLeft: '3px solid', borderColor: 'divider' }}>
                    <Typography variant="caption" color="text.secondary" sx={{ fontWeight: 700 }}>{t('programme.nactvetWords')}</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>{a.requirementSummary}</Typography>
                  </Box>
                )}
              </CardContent>
            </Card>
            {a.highlights.length > 0 && (
              <Card variant="outlined" sx={{ borderRadius: 3, mt: 2 }}>
                <CardContent>
                  <Typography variant="h6" sx={{ fontSize: 18, mb: 1 }}>{t('programme.why')}</Typography>
                  <Stack spacing={0.75}>
                    {a.highlights.map((h) => (
                      <Stack key={h} direction="row" spacing={1.25} alignItems="center">
                        <StarIcon color="warning" fontSize="small" />
                        <Typography variant="body2">{h}</Typography>
                      </Stack>
                    ))}
                  </Stack>
                </CardContent>
              </Card>
            )}
          </Grid>
          <Grid size={{ xs: 12, md: 5 }}>
            <Card variant="outlined" sx={{ borderRadius: 3 }}>
              <CardContent>
                <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 1.25 }}>
                  {facts.map(([icon, k, v]) => (
                    <Stack key={k} direction="row" spacing={1} alignItems="flex-start" sx={{ p: 1, borderRadius: 2, bgcolor: 'action.hover' }}>
                      <Box sx={{ color: 'secondary.main', display: 'flex', mt: '2px', '& svg': { fontSize: 20 } }}>{icon}</Box>
                      <Box sx={{ minWidth: 0 }}>
                        <Typography variant="caption" color="text.secondary" display="block" sx={{ lineHeight: 1.3 }}>{k}</Typography>
                        <Typography sx={{ fontWeight: 700, fontSize: 14, lineHeight: 1.3 }}>{v}</Typography>
                      </Box>
                    </Stack>
                  ))}
                </Box>
                <Button fullWidth size="large" variant="contained" sx={{ mt: 2, fontWeight: 700 }} onClick={apply} disabled={!a.open}>{t('programme.apply')}</Button>
              </CardContent>
            </Card>
          </Grid>
        </Grid>
      </Container>
      <Snackbar open={copied} autoHideDuration={2500} onClose={() => setCopied(false)} message={t('programme.copied')} />
    </>
  );
}
