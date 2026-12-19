import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import DownloadIcon from '@mui/icons-material/Download';
import EditIcon from '@mui/icons-material/EditOutlined';
import InfoOutlinedIcon from '@mui/icons-material/InfoOutlined';
import SchoolIcon from '@mui/icons-material/School';
import {
  Alert, AlertTitle, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Step, StepButton,
  StepContent, Stepper, TextField, Typography, useMediaQuery, useTheme,
  Link,
} from '@mui/material';
import { alpha } from '@mui/material/styles';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link as RouterLink } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import { useSimulatePayments } from '../../components/InstitutionContext';
import type { AdmissionWindow, Application, Profile, Qualification, Statement } from '../../api/types';
import { ErrorAlert, Loading, humanise, statusColour } from '../../components/common';
import { DetailsStep, FeeStep, ProgrammesStep, ResultsStep, ReviewStep } from './steps';
import { OtherQualificationsStep } from './OtherQualificationsStep';
import { DocumentsStep, useAppDocuments } from './DocumentsStep';
import { HowToPay, usePayWords } from '../../components/HowToPay';
import EmailCard from '../../components/EmailCard';
import PrivacyCard from '../../components/PrivacyCard';
import { NactvetDetailsCard } from '../../components/NactvetDetails';

/** After submitting: the documents, so one the office did not accept can be uploaded again. */
function SubmittedDocuments({ appId }: { appId: number }) {
  const { t } = useTranslation();
  const docs = useAppDocuments(appId).data ?? [];
  if (!docs.length) return null;
  return (
    <Card sx={{ borderRadius: 3, mt: 3 }}>
      <CardContent>
        <Typography variant="h6" sx={{ mb: 1 }}>{t('docs.title')}</Typography>
        <DocumentsStep appId={appId} />
      </CardContent>
    </Card>
  );
}

/** The applicant's home: start an application, then complete it step by step (BP-02). */
export default function ApplicationPage() {
  const { t } = useTranslation();
  const qc = useQueryClient();
  const apps = useQuery({ queryKey: ['applicant', 'applications'], queryFn: () => api<Application[]>('/api/applicant/applications', { realm: 'applicant' }) });
  const windows = useQuery({ queryKey: ['public-windows'], queryFn: () => api<AdmissionWindow[]>('/api/public/windows') });
  const upcoming = useQuery({ queryKey: ['public-windows', 'upcoming'], enabled: windows.isSuccess && !windows.data?.length,
    queryFn: () => api<AdmissionWindow[]>('/api/public/windows/upcoming') }).data?.[0];
  const start = useMutation({
    mutationFn: (windowId: number) => api<Application>('/api/applicant/applications', { method: 'POST', realm: 'applicant', body: { windowId } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['applicant'] }),
  });

  // b349: editing opens at a step (the award to correct, or the programmes)
  const [editing, setEditing] = useState<number | false>(false);
  if (apps.isLoading || windows.isLoading) return <Loading />;
  const current = apps.data?.[0];
  const amending = !!current && editing !== false && current.amendable;

  return (
    <Container maxWidth="md" sx={{ py: { xs: 3, md: 5 } }}>
      <ErrorAlert error={apps.error ?? windows.error ?? start.error} />
      <NactvetDetailsCard realm="applicant" />
      {!current && (
        <>
          <Typography variant="h5" component="h1" sx={{ mb: 2 }}>{t('app.title')}</Typography>
          {windows.data?.length ? windows.data.map((w) => (
            <Card key={w.id} sx={{ mb: 2 }}>
              <CardContent>
                <Typography variant="h6">{w.name}</Typography>
                <Typography color="text.secondary">{t('home.closes', { date: formatDate(w.closesAt) })} · {t('home.fee')}: {formatTzs(w.applicationFee)}</Typography>
                <Button sx={{ mt: 2 }} variant="contained" onClick={() => start.mutate(w.id)} disabled={start.isPending}>{t('home.startApplication')}</Button>
              </CardContent>
            </Card>
          )) : <Alert severity="info">{upcoming ? t('home.opensOn', { window: upcoming.name, date: formatDateTime(upcoming.opensAt) }) : t('home.noWindow')}</Alert>}
        </>
      )}
      {current && (current.status === 'DRAFT' || current.status === 'PAYMENT_PENDING' || amending
        ? <Wizard app={current} onDone={amending ? () => setEditing(false) : undefined} startAt={amending ? (editing as number) : undefined} />
        : <><Submitted app={current} onEdit={(step) => setEditing(step ?? 1)} /><SubmittedDocuments appId={current.id} /></>)}
    </Container>
  );
}

function Wizard({ app, onDone, startAt }: { app: Application; onDone?: () => void; startAt?: number }) {
  const { t } = useTranslation();
  const theme = useTheme();
  const mobile = useMediaQuery(theme.breakpoints.down('sm'));
  const quals = useQuery({ queryKey: ['applicant', 'qualifications'], queryFn: () => api<Qualification[]>('/api/applicant/qualifications', { realm: 'applicant' }) });
  const profile = useQuery({ queryKey: ['applicant', 'profile'], queryFn: () => api<Profile>('/api/applicant/profile', { realm: 'applicant' }) });

  const docs = useAppDocuments(app.id).data ?? [];
  const hasDocs = docs.length > 0;
  const docsDone = docs.every((d) => !d.required || (d.documentId && d.status !== 'REJECTED'));
  const done = [
    !!quals.data?.some((q) => q.verified),
    profile.data ? profile.data.missingFields.length === 0 : false,
    app.feePaid,
    app.feePaid && (!!quals.data?.some((q) => !q.registration) || app.choices.length > 0),
    app.choices.length > 0,
    ...(hasDocs ? [docsDone] : []),
    false,
  ];
  const firstOpen = startAt ?? (onDone ? 1 : Math.max(0, done.findIndex((d) => !d))); // amending: start at the personal details (or the step asked)
  const [active, setActive] = useState(firstOpen);
  useEffect(() => { setActive(firstOpen); }, [quals.isSuccess, profile.isSuccess, hasDocs]); // jump to first incomplete step on load

  const steps = [
    { label: t('app.steps.results'), body: <ResultsStep onNext={() => setActive(1)} /> },
    { label: t('app.steps.details'), body: <DetailsStep onNext={() => setActive(2)} /> },
    { label: t('app.steps.fee'), body: <FeeStep app={app} onNext={() => setActive(3)} /> },
    { label: t('app.steps.other'), body: <OtherQualificationsStep app={app} onNext={() => setActive(4)} /> },
    { label: t('app.steps.programmes'), body: <ProgrammesStep app={app} onNext={() => setActive(5)} onCheckQualifications={() => setActive(3)} /> },
    ...(hasDocs ? [{ label: t('app.steps.documents'), body: <DocumentsStep appId={app.id} onNext={() => setActive(6)} /> }] : []),
    // the last step is the applicant profile, with Edit buttons for each part; the email address and the personal-data rights
    // are offered once, there, before submitting
    { label: t('app.steps.review'), body: (
      <>
        <ReviewStep app={app} onDone={onDone} goTo={setActive}
          stepsOf={{ results: 0, details: 1, fee: 2, other: 3, programmes: 4, documents: hasDocs ? 5 : undefined }} />
        <Box sx={{ mt: 3 }}><EmailCard realm="applicant" /></Box>
        <Box sx={{ mt: 3 }}><PrivacyCard realm="applicant" /></Box>
      </>
    ) },
  ];

  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="flex-start" sx={{ mb: 3 }} spacing={2}>
        <Box>
          <Typography variant="h5" component="h1">{t('app.title')}</Typography>
          <Typography color="text.secondary">{app.windowName} · {t('home.closes', { date: formatDateTime(app.windowClosesAt) })}</Typography>
        </Box>
        <Chip color={statusColour(app.status)} label={humanise(app.status)} />
      </Stack>
      {onDone && (
        <Alert severity="info" sx={{ mb: 2 }} action={<Button color="inherit" size="small" variant="outlined" onClick={onDone}>{t('amend.done')}</Button>}>
          {t('amend.editing', { ref: app.referenceNo, date: formatDateTime(app.windowClosesAt) })}
        </Alert>
      )}
      {onDone && <ActionNeeded app={app} onFix={setActive} />}
      {(app.status === 'DRAFT' || app.status === 'PAYMENT_PENDING') && new Date(app.windowClosesAt) <= new Date() && (
        <Alert severity="warning" sx={{ mb: 2 }}>{t('home.windowClosed', { window: app.windowName, date: formatDateTime(app.windowClosesAt) })}</Alert>
      )}
      <Card sx={{ borderRadius: 3 }}>
        <CardContent sx={{ p: { xs: 2, sm: 3 } }}>
          <Stepper nonLinear activeStep={active} orientation={mobile ? 'vertical' : 'horizontal'} alternativeLabel={!mobile}>
            {steps.map((s, i) => (
              <Step key={s.label} completed={done[i]}>
                <StepButton onClick={() => setActive(i)}>{s.label}</StepButton>
                {mobile && <StepContent>{active === i && s.body}</StepContent>}
              </Step>
            ))}
          </Stepper>
          {!mobile && <Box sx={{ mt: 4 }}>{steps[active].body}</Box>}
        </CardContent>
      </Card>
    </>
  );
}

const AWAITING_NACTVET = ['SELECTED', 'PENDING_VERIFICATION', 'QUERIED'];

function Submitted({ app, onEdit }: { app: Application; onEdit: (step?: number) => void }) {
  const { t } = useTranslation();
  const s = app.status;
  const icon = s === 'NACTVET_REJECTED' || s === 'OFFER_LAPSED' || s === 'DECLINED'
    ? <InfoOutlinedIcon color="action" sx={{ fontSize: 64 }} />
    : s === 'OFFERED' ? <SchoolIcon color="primary" sx={{ fontSize: 64 }} /> : <CheckCircleIcon color="success" sx={{ fontSize: 64 }} />;
  // b179: NACTVET's verification is the offices' matter: the applicant sees "Selected", then "Accepted"
  const placeTaken = !!app.provisionallyAcceptedAt && (AWAITING_NACTVET.includes(s) || s === 'NACTVET_REJECTED');
  const chipLabel = placeTaken ? t('provisional.chipAccepted') : AWAITING_NACTVET.includes(s) ? t('provisional.chipSelected') : humanise(s);
  // b352: the choices the applicant must act on (an award not accepted, or qualifications that changed) are marked in the list
  const out = new Set((app.todo ?? []).filter((x) => x.code === 'CHANGE_CHOICE').map((x) => x.items[0].toLowerCase()));
  const needsAction = (c: Application['choices'][number]) => out.has(c.programmeName.toLowerCase()) || out.has((c.displayName ?? '').toLowerCase());
  const chipColour = AWAITING_NACTVET.includes(s) || placeTaken ? 'success' : statusColour(s);
  return (
    <Card sx={{ borderRadius: 4, overflow: 'hidden', boxShadow: '0 12px 40px rgba(15,27,45,.08)' }}>
      <Box sx={{ textAlign: 'center', px: { xs: 3, sm: 5 }, pt: { xs: 4, sm: 5 }, pb: 3,
        background: (th) => `linear-gradient(180deg, ${alpha(th.palette.success.main, 0.07)} 0%, transparent 100%)` }}>
        {icon}
        {s === 'OFFERED' && app.offer ? <OfferPanel app={app} /> : <Outcome app={app} />}
      </Box>
      <CardContent sx={{ px: { xs: 2.5, sm: 5 }, pb: { xs: 3, sm: 5 }, pt: 0 }}>
        {/* the reference, the day and the status in one band */}
        <Stack direction={{ xs: 'column', sm: 'row' }} alignItems="center" justifyContent="space-between" spacing={1.5}
          sx={{ p: 2, px: { sm: 3 }, borderRadius: 3, bgcolor: 'action.hover', border: 1, borderColor: 'divider', textAlign: { xs: 'center', sm: 'left' } }}>
          <Box>
            <Typography variant="overline" color="text.secondary" sx={{ lineHeight: 1.4 }}>{t('app.reference')}</Typography>
            <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: { xs: 20, sm: 24 }, letterSpacing: 0.3, lineHeight: 1.2 }}>{app.referenceNo}</Typography>
            <Typography variant="caption" color="text.secondary">{t('app.submittedOn', { date: formatDateTime(app.submittedAt) })}</Typography>
          </Box>
          <Chip color={chipColour} label={chipLabel} sx={{ fontWeight: 700, px: 1 }} />
        </Stack>

        {/* the choices, in order */}
        <Typography variant="subtitle2" sx={{ mt: 3, mb: 1, fontWeight: 700 }}>
          {t('app.yourChoices')} <Typography component="span" variant="caption" color="text.secondary">({app.choices.length})</Typography>
        </Typography>
        <Stack spacing={1}>
          {app.choices.map((c) => {
            const act = needsAction(c);
            return (
              <Stack key={c.id} direction="row" spacing={1.5} alignItems="center"
                sx={{ p: 1.25, pr: 1.5, borderRadius: 2, border: 1, borderColor: act ? 'error.light' : 'divider', bgcolor: act ? (th) => alpha(th.palette.error.main, 0.04) : 'background.paper' }}>
                <Box sx={{ width: 30, height: 30, borderRadius: '50%', display: 'grid', placeItems: 'center', flexShrink: 0, fontWeight: 700, fontSize: 14,
                  bgcolor: act ? 'error.main' : 'primary.main', color: '#fff' }}>{c.order}</Box>
                <Box sx={{ flex: 1, minWidth: 0 }}>
                  <Typography variant="body2" sx={{ fontWeight: 600, lineHeight: 1.35 }}>{c.displayName ?? c.programmeName}</Typography>
                  {!!c.years && <Typography variant="caption" color="text.secondary">{t('app.diplomaYears', { level: c.joinsAtLevel, count: c.years })}</Typography>}
                </Box>
                {act && <Chip size="small" color="error" variant="outlined" label={t('action.needsAction')} sx={{ flexShrink: 0, fontWeight: 600 }} />}
              </Stack>
            );
          })}
        </Stack>

        <Box sx={{ mt: 3 }}><ActionNeeded app={app} onFix={app.amendable ? onEdit : undefined} compact /></Box>
        {app.amendable && (
          <Alert severity="info" sx={{ mt: 1, borderRadius: 2 }}
            action={<Button color="inherit" size="small" variant="outlined" startIcon={<EditIcon />} onClick={() => onEdit()} sx={{ whiteSpace: 'nowrap' }}>{t('amend.edit')}</Button>}>
            {t('amend.canEdit', { date: formatDateTime(app.windowClosesAt) })}
            {app.amendedAt && <Typography variant="caption" sx={{ display: 'block' }}>{t('amend.lastChanged', { date: formatDateTime(app.amendedAt) })}</Typography>}
          </Alert>
        )}
      </CardContent>
    </Card>
  );
}

type EntryLevel = { rule: 'NTA_NEXT_LEVEL' | 'ACSEE' | 'CSEE' | 'ANY'; ntaLevel?: number; label: string; basis: string };

/** The level the applicant may apply at, in their language. */
function useEntryLevelWords() {
  const { t } = useTranslation();
  const level = useQuery({ queryKey: ['applicant', 'entry-level'], queryFn: () => api<EntryLevel>('/api/applicant/entry-level', { realm: 'applicant' }) }).data;
  if (!level) return null;
  return {
    label: t(`level.label.${level.rule}`, { n: level.ntaLevel, defaultValue: level.label }),
    basis: level.rule === 'CSEE' || level.rule === 'ACSEE' ? t(`level.basis.${level.rule}`) : level.basis,
  };
}

/**
 * b349 (b329): what the applicant has to do after submitting: an award the Admissions Office did not accept (its reason, and the two ways
 * on: correct it so it is checked again, or choose programmes the other results allow), and the choices that are out of reach.
 */
function ActionNeeded({ app, onFix, compact }: { app: Application; onFix?: (step: number) => void; compact?: boolean }) {
  const { t } = useTranslation();
  const words = useEntryLevelWords();
  const rejected = (app.todo ?? []).filter((x) => x.code === 'AWARD_NOT_ACCEPTED');
  const out = (app.todo ?? []).filter((x) => x.code === 'CHANGE_CHOICE');
  if (!['SUBMITTED', 'UNDER_REVIEW', 'DRAFT', 'PAYMENT_PENDING'].includes(app.status) || (rejected.length === 0 && out.length === 0)) return null;
  const programmes = out.map((x) => x.items[0]);
  const canApply = words ? t('action.canApply', { basis: words.basis, label: words.label }) : '';
  const deadline = formatDateTime(app.windowClosesAt);
  return (
    <Stack spacing={2} sx={{ mb: 2 }}>
      {rejected.map((x) => (
        <Alert key={x.items[0]} severity="error" variant="outlined" sx={{ bgcolor: 'background.paper', '& .MuiAlert-message': { width: '100%' } }}>
          <AlertTitle sx={{ fontWeight: 700 }}>{t('action.awardTitle', { award: x.items[1] })}</AlertTitle>
          {x.items[2] && (
            <Box sx={{ borderLeft: 3, borderColor: 'error.light', pl: 1.5, py: 0.5, my: 1, bgcolor: 'action.hover', borderRadius: 1 }}>
              <Typography variant="caption" color="text.secondary" display="block">{t('action.reason')}</Typography>
              <Typography variant="body2" sx={{ fontStyle: 'italic' }}>{x.items[2]}</Typography>
            </Box>
          )}
          {programmes.length > 0 && (compact ? (
            <Typography variant="body2" sx={{ mt: 1 }}>{t('action.choicesMarked', { count: programmes.length })}</Typography>
          ) : (
            <>
              <Typography variant="body2" sx={{ mt: 1 }}>{t('action.choicesListed', { count: programmes.length })}</Typography>
              <Stack direction="row" useFlexGap flexWrap="wrap" spacing={0.75} sx={{ mt: 0.75 }}>
                {programmes.map((p) => <Chip key={p} size="small" variant="outlined" color="error" label={p} />)}
              </Stack>
            </>
          ))}
          {onFix ? (
            <>
              <Typography variant="body2" sx={{ mt: 1.5, fontWeight: 700 }}>{t('action.whatToDo', { date: deadline })}</Typography>
              <Stack spacing={1.25} sx={{ mt: 1 }}>
                <Option n={1} title={t('action.fixTitle')} text={t('action.fixText')} button={t('action.fixButton')} onClick={() => onFix(3)} primary />
                <Option n={2} title={t('action.chooseTitle')} text={canApply} button={t('action.chooseButton')} onClick={() => onFix(4)} />
              </Stack>
            </>
          ) : (
            <Typography variant="body2" sx={{ mt: 1 }}>{t('action.closed')}</Typography>
          )}
        </Alert>
      ))}
      {rejected.length === 0 && out.length > 0 && (
        <Alert severity="warning" sx={{ '& .MuiAlert-message': { width: '100%' } }}>
          <AlertTitle sx={{ fontWeight: 700 }}>{t('action.outTitle')}</AlertTitle>
          <Typography variant="body2">{t('action.choicesOut', { count: programmes.length, programmes: programmes.join(', ') })}</Typography>
          {canApply && <Typography variant="body2" sx={{ mt: 0.5 }}>{canApply}</Typography>}
          {onFix
            ? <Button size="small" variant="contained" color="warning" sx={{ mt: 1.5 }} onClick={() => onFix(4)}>{t('action.chooseButton')}</Button>
            : <Typography variant="body2" sx={{ mt: 1 }}>{t('action.closed')}</Typography>}
        </Alert>
      )}
    </Stack>
  );
}

function Option({ n, title, text, button, onClick, primary }: { n: number; title: string; text: string; button: string; onClick: () => void; primary?: boolean }) {
  return (
    <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }}
      sx={{ p: 1.5, borderRadius: 2, border: 1, borderColor: 'divider', bgcolor: 'background.default' }}>
      <Box sx={{ width: 28, height: 28, borderRadius: '50%', bgcolor: primary ? 'primary.main' : 'grey.500', color: '#fff', display: 'grid', placeItems: 'center',
        fontWeight: 700, fontSize: 14, flexShrink: 0 }}>{n}</Box>
      <Box sx={{ flex: 1, minWidth: 0 }}>
        <Typography variant="body2" fontWeight={700}>{title}</Typography>
        <Typography variant="body2" color="text.secondary">{text}</Typography>
      </Box>
      <Button size="small" variant={primary ? 'contained' : 'outlined'} onClick={onClick} sx={{ flexShrink: 0, whiteSpace: 'nowrap' }}>{button}</Button>
    </Stack>
  );
}

/** The message for every status except an open offer. */
function Outcome({ app }: { app: Application }) {
  const { t } = useTranslation();
  const programme = app.selectedProgramme;
  const block = (title: string, text: string, bold?: string) => (
    <>
      <Typography variant="h5" sx={{ mt: 1 }}>{title}</Typography>
      {bold && <Typography sx={{ mt: 1, fontWeight: 700 }}>{bold}</Typography>}
      <Typography color="text.secondary" sx={{ mt: 1 }}>{text}</Typography>
    </>
  );
  const accepted = <>
        {block(t('offer.acceptedTitle'), t('offer.acceptedText'), programme)}
        {app.offer?.verificationNo && <Typography variant="body2" sx={{ mt: 2 }}>{t('offer.verificationNo')}: <strong>{app.offer.verificationNo}</strong></Typography>}
        {app.student && (
          <Alert severity={app.student.status === 'ACTIVE' ? 'success' : 'info'} icon={false} sx={{ mt: 3, textAlign: 'left' }}>
            <Typography variant="body2">{t('offer.registrationNo')}</Typography>
            <Typography sx={{ fontFamily: 'monospace', fontWeight: 700, fontSize: 20 }}>{app.student.registrationNo}</Typography>
            <Typography variant="body2">{app.student.status === 'ACTIVE' ? t('offer.registered') : t('offer.notYetRegistered')}</Typography>
            <Button component={RouterLink} to="/student/login" variant="contained" size="small" sx={{ mt: 1.5 }}>{t('student.admissionLink')}</Button>
          </Alert>
        )}
        <LetterDownload app={app} />
        <FeesCard />
      </>;
  // b179: a place accepted while NACTVET verifies is an accepted place for the applicant; NACTVET stays with the offices
  if (app.provisionallyAcceptedAt && ['SELECTED', 'PENDING_VERIFICATION', 'QUERIED', 'NACTVET_REJECTED'].includes(app.status)) return accepted;
  switch (app.status) {
    case 'SELECTED': case 'PENDING_VERIFICATION': case 'QUERIED':
      return <>
        {block(t('provisional.selectedTitle'), t('provisional.selectedText'), programme)}
        <ProvisionalAcceptance app={app} />
      </>;
    case 'ACCEPTED':
      return accepted;
    case 'DECLINED':
      return block(t('offer.declinedTitle'), t('offer.declinedText'), programme);
    case 'OFFER_LAPSED':
      return block(t('offer.lapsedTitle'), t('offer.lapsedText', { programme }));
    case 'NACTVET_REJECTED':
      return <>
        {block(t('offer.rejectedTitle'), t('offer.rejectedText'), programme)}
        {app.offer?.rejectionReason && <Alert severity="warning" sx={{ mt: 2, textAlign: 'left' }}>{app.offer.rejectionReason}</Alert>}
      </>;
    default:
      return block(t('app.submitted'), t('app.submittedText'));
  }
}


/**
 * b178: while NACTVET verifies, the applicant may accept the place and pay the first-year fees; the admission letter and
 * registration wait for NACTVET's verification, after which the offer counts as accepted.
 */
function ProvisionalAcceptance({ app }: { app: Application }) {
  const { t } = useTranslation();
  const qc = useQueryClient();
  const [asking, setAsking] = useState(false);
  const accept = useMutation({
    mutationFn: () => api<Application>(`/api/applicant/applications/${app.id}/accept-provisionally`, { method: 'POST', realm: 'applicant' }),
    onSuccess: (a) => { setAsking(false); qc.setQueryData(['applicant', 'applications'], [a]); qc.invalidateQueries({ queryKey: ['applicant'] }); },
  });
  return (
    <Card variant="outlined" sx={{ mt: 3, textAlign: 'left', borderRadius: 2 }}>
      <CardContent>
        <Typography variant="h6">{t('provisional.title')}</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 1.5 }}>{t('provisional.text')}</Typography>
        {!asking ? <Button variant="contained" onClick={() => setAsking(true)}>{t('provisional.button')}</Button> : (
          <Alert severity="warning" action={<Stack direction="row" spacing={1}>
            <Button color="inherit" size="small" onClick={() => setAsking(false)}>{t('offer.cancel')}</Button>
            <Button color="inherit" size="small" variant="outlined" disabled={accept.isPending} onClick={() => accept.mutate()}>{t('provisional.confirm')}</Button>
          </Stack>}>{t('provisional.warning', { programme: app.selectedProgramme })}</Alert>
        )}
        <ErrorAlert error={accept.error} />
      </CardContent>
    </Card>
  );
}

/** BP-06: the year's fees with the control number or payment reference; the first instalment is needed for registration. */
function FeesCard() {
  const SHOW_DEV_TOOLS = useSimulatePayments();
  const { t } = useTranslation();
  const words = usePayWords();
  const qc = useQueryClient();
  const [asked, setAsked] = useState(false);
  const account = useQuery({
    queryKey: ['applicant', 'account'], queryFn: () => api<Statement>('/api/applicant/account', { realm: 'applicant' }),
    // live GePG sends the control number a moment after the bill: look again until every unpaid invoice has one
    refetchInterval: (q) => (asked && q.state.data?.invoices.some((i) => i.balance > 0 && !i.controlNo) ? 3000 : false),
  });
  const refresh = (st: Statement) => qc.setQueryData(['applicant', 'account'], st);
  const getCn = useMutation({ mutationFn: (id: number) => api<Statement>(`/api/applicant/invoices/${id}/control-number`, { method: 'POST', realm: 'applicant' }), onSuccess: (st) => { setAsked(true); refresh(st); } });
  const simulate = useMutation({
    mutationFn: ({ id, amount }: { id: number; amount?: number }) => api<Statement>(`/api/applicant/invoices/${id}/simulate-payment`, { method: 'POST', realm: 'applicant', body: amount ? { amount } : {} }),
    onSuccess: refresh,
  });
  if (account.isLoading) return null;
  const inv = account.data?.invoices.find((i) => i.purpose === 'ANNUAL_FEES');
  if (!inv) return <Alert severity="info" sx={{ mt: 3, textAlign: 'left' }}>{t('fees.preparing')}</Alert>;
  const year = inv.description.match(/\d{4}\/\d{4}/)?.[0] ?? '';
  const firstDue = inv.lines.filter((l) => l.instalment === 1).reduce((x, l) => x + l.balance, 0);
  const firstTotal = inv.lines.filter((l) => l.instalment === 1).reduce((x, l) => x + l.amount, 0);
  return (
    <Card variant="outlined" sx={{ mt: 3, textAlign: 'left', borderRadius: 2 }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="h6">{t('fees.title', { year })}</Typography>
          <Chip size="small" color={statusColour(inv.status)} label={humanise(inv.status)} />
        </Stack>
        <Stack direction="row" spacing={3} sx={{ mb: 1.5 }} useFlexGap flexWrap="wrap">
          <Box><Typography variant="caption" color="text.secondary">{t('fees.total')}</Typography><Typography sx={{ fontWeight: 700 }}>{formatTzs(inv.total)}</Typography></Box>
          <Box><Typography variant="caption" color="text.secondary">{t('fees.paid')}</Typography><Typography sx={{ fontWeight: 700 }}>{formatTzs(inv.paid)}</Typography></Box>
          <Box><Typography variant="caption" color="text.secondary">{t('fees.balance')}</Typography><Typography sx={{ fontWeight: 700 }}>{formatTzs(inv.balance)}</Typography></Box>
        </Stack>
        {inv.balance <= 0 ? <Alert severity="success">{t('fees.paidInFull')}</Alert> : (
          <>
            {firstDue > 0 && <Alert severity="warning" sx={{ mb: 1.5 }}>{t('fees.firstInstalment', { amount: formatTzs(firstTotal) })}{inv.dueDate && <> {t('fees.due', { date: formatDate(inv.dueDate) })}.</>}</Alert>}
            {inv.controlNo ? (
              <Box>
                <Typography variant="caption" color="text.secondary">{words.number}</Typography>
                <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 24, letterSpacing: 1 }}>{inv.controlNo}</Typography>
                <HowToPay reference={inv.controlNo} amount={inv.balance} payByPhone={{ realm: 'applicant', invoiceId: inv.id, onPaid: () => qc.invalidateQueries() }} />
              </Box>
            ) : asked ? <Alert severity="info">{t(words.gepg ? 'pay.pending' : 'pay.pendingRef')}</Alert>
              : <Button variant="contained" disabled={getCn.isPending} onClick={() => getCn.mutate(inv.id)}>{words.getNumber}</Button>}
            {SHOW_DEV_TOOLS && (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ mt: 1.5 }}>
                {firstDue > 0 && <Button size="small" color="warning" variant="outlined" disabled={simulate.isPending} onClick={() => simulate.mutate({ id: inv.id, amount: firstDue })}>{t('fees.simulateFirst')}</Button>}
                <Button size="small" color="warning" variant="outlined" disabled={simulate.isPending} onClick={() => simulate.mutate({ id: inv.id })}>{t('fees.simulateAll')}</Button>
              </Stack>
            )}
          </>
        )}
        {(account.data?.credit ?? 0) > 0 && <Typography variant="body2" sx={{ mt: 1 }}>{t('fees.credit', { amount: formatTzs(account.data!.credit) })}</Typography>}
        {!!account.data?.payments.length && (
          <Box sx={{ mt: 1.5 }}>
            <Typography variant="subtitle2">{t('fees.receipts')}</Typography>
            {account.data.payments.filter((p) => p.invoiceNo === inv.invoiceNo).map((p) => (
              <Typography key={p.receiptNo} variant="body2" color="text.secondary">{formatDate(p.paidAt)} · {formatTzs(p.amount)} · {t('fees.receipt')}{' '}
                <Link component="button" variant="body2" onClick={() => download(`/api/applicant/receipt.pdf?no=${encodeURIComponent(p.receiptNo)}`, 'applicant', `receipt-${p.receiptNo.replace(/\W+/g, '-')}.pdf`)}>{p.receiptNo}</Link>
              </Typography>
            ))}
          </Box>
        )}
        <ErrorAlert error={getCn.error ?? simulate.error} />
      </CardContent>
    </Card>
  );
}

/** FR-ADM-13: the admission letter with joining instructions, once issued. */
function LetterDownload({ app }: { app: Application }) {
  const { t } = useTranslation();
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  if (!app.letter) return <Alert severity="info" sx={{ mt: 3, textAlign: 'left' }}>{t('offer.letterPreparing')}</Alert>;
  const get = () => {
    setBusy(true); setError(null);
    download(`/api/applicant/applications/${app.id}/admission-letter`, 'applicant', `admission-letter-${app.letter!.letterNo.replace(/\W+/g, '-')}.pdf`)
      .catch(setError).finally(() => setBusy(false));
  };
  return (
    <Box sx={{ mt: 3 }}>
      <Button variant="contained" size="large" startIcon={<DownloadIcon />} onClick={get} disabled={busy}>{t('offer.downloadLetter')}</Button>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
        {app.letter.letterNo} · {t('offer.letterCode')}: <strong style={{ fontFamily: 'monospace' }}>{app.letter.verificationCode}</strong>
      </Typography>
      <Box sx={{ mt: 1 }}><ErrorAlert error={error} /></Box>
    </Box>
  );
}

/** BP-04 step 5: accept (with NACTVET's confirmation code if admitted elsewhere) or decline before the deadline. */
export function OfferPanel({ app }: { app: Application }) {   // exported for its component test (R-11)
  const { t } = useTranslation();
  const qc = useQueryClient();
  const offer = app.offer!;
  const [code, setCode] = useState('');
  const [declining, setDeclining] = useState(false);
  const [reason, setReason] = useState('');
  const done = (a: Application) => {
    qc.setQueryData(['applicant', 'applications'], [a]);
    qc.invalidateQueries({ queryKey: ['applicant'] });
  };
  const accept = useMutation({
    mutationFn: () => api<Application>(`/api/applicant/applications/${app.id}/offer/accept`, { method: 'POST', realm: 'applicant', body: { confirmationCode: code || undefined } }),
    onSuccess: done,
    onError: () => qc.invalidateQueries({ queryKey: ['applicant', 'applications'] }), // refresh attempts left
  });
  const decline = useMutation({
    mutationFn: () => api<Application>(`/api/applicant/applications/${app.id}/offer/decline`, { method: 'POST', realm: 'applicant', body: { reason: reason || undefined } }),
    onSuccess: (a) => { setDeclining(false); done(a); },
  });
  const locked = offer.multipleAdmission && offer.confirmationAttemptsLeft === 0;

  return (
    <Box>
      <Typography variant="h5" sx={{ mt: 1 }}>{t('offer.title')}</Typography>
      <Typography color="text.secondary" sx={{ mt: 1 }}>{t('offer.text')}</Typography>
      <Typography sx={{ mt: 0.5, fontWeight: 700 }}>{app.selectedProgramme}</Typography>
      <Typography variant="body2" sx={{ mt: 1 }}>{t('offer.verificationNo')}: <strong>{offer.verificationNo}</strong></Typography>
      {offer.open
        ? <Chip sx={{ mt: 2 }} color="warning" variant="outlined" label={t('offer.acceptBy', { date: formatDate(offer.expiresAt) })} />
        : <Alert severity="error" sx={{ mt: 2, textAlign: 'left' }}>{t('offer.expiredText')}</Alert>}

      {offer.open && (
        <Box sx={{ maxWidth: 440, mx: 'auto', mt: 3, textAlign: 'left' }}>
          {offer.multipleAdmission && (
            <Alert severity="info" sx={{ mb: 2 }}>
              <strong>{t('offer.multipleTitle')}</strong>
              <Box>{t('offer.multipleText')}</Box>
            </Alert>
          )}
          {offer.multipleAdmission && (
            <TextField label={t('offer.confirmationCode')} fullWidth value={code} disabled={locked}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
              inputProps={{ inputMode: 'numeric', autoComplete: 'one-time-code' }}
              helperText={offer.confirmationAttemptsLeft < 5 ? t('offer.attemptsLeft', { n: offer.confirmationAttemptsLeft }) : ' '} sx={{ mb: 1 }} />
          )}
          {offer.devConfirmationCode && <Alert severity="warning" sx={{ mb: 2 }}>{t('offer.devCode', { code: offer.devConfirmationCode })}</Alert>}
          <ErrorAlert error={accept.error ?? decline.error} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
            <Button variant="contained" size="large" fullWidth disabled={accept.isPending || locked || (offer.multipleAdmission && code.length !== 6)}
              onClick={() => accept.mutate()}>{t('offer.accept')}</Button>
            <Button variant="outlined" color="inherit" size="large" fullWidth disabled={decline.isPending} onClick={() => setDeclining(true)}>{t('offer.decline')}</Button>
          </Stack>
        </Box>
      )}

      <Dialog open={declining} onClose={() => setDeclining(false)} maxWidth="xs" fullWidth>
        <DialogTitle>{t('offer.declineTitle')}</DialogTitle>
        <DialogContent>
          <Typography sx={{ mb: 2 }}>{t('offer.declineText')}</Typography>
          <TextField label={t('offer.declineReason')} fullWidth multiline minRows={2} value={reason} onChange={(e) => setReason(e.target.value)} inputProps={{ maxLength: 300 }} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setDeclining(false)}>{t('offer.cancel')}</Button>
          <Button color="error" variant="contained" disabled={decline.isPending} onClick={() => decline.mutate()}>{t('offer.confirmDecline')}</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
