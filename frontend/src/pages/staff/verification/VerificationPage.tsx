// Part of the VerificationPage pages (split from VerificationPage.tsx in b419, review R-10).
import { AdmissionsWaiting } from '../../../components/WaitingFor';
import { Waiting } from '../../../components/Progress';
import { useJobAction } from '../../../components/JobProgress';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import AutorenewIcon from '@mui/icons-material/Autorenew';
import BlockIcon from '@mui/icons-material/Block';
import CloudSyncIcon from '@mui/icons-material/CloudSync';
import DownloadIcon from '@mui/icons-material/Download';
import SendIcon from '@mui/icons-material/Send';
import UndoIcon from '@mui/icons-material/Undo';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import { Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, Radio, RadioGroup, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { LettersBatch } from '../LettersBatch';
import { NactvetPaymentKeyCard, NactvetUploadKeyCard, PaymentBalanceCard, useUploadKey } from '../NactvetUploadKey';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Fragment, useState, type ReactNode } from 'react';
import { useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime } from '../../../api/client';
import type { AdmissionWindow, NactvetSubmission, OutcomeResult, VerificationApplicantRow, VerificationOverview } from '../../../api/types';
import { ErrorAlert, Loading, PageTitle } from '../../../components/common';
import { ROLES } from '../../../auth/access';
import { useSession } from '../../../auth/session';
import { StaffLink } from '../../../components/StaffLink';
import { IndexNo, IssueNote } from '../../../components/IndexNo';
import { RemarkField } from '../../../components/RemarkField';
import NactvetCorrectionDialog from '../NactvetCorrectionDialog';
import { staff } from './shared';
import { AnswerForApplicantDialog, ApplicantTable, ContactsDialog, ContactsWorkbook, ExtendOfferDialog, PaymentBalance, SubmitProgressBar } from './ContactsDialog';

const OFFER_STATUSES = ['OFFERED', 'ACCEPTED', 'DECLINED', 'OFFER_LAPSED'];

const MAX_FILE_BYTES = 2_000_000;

type TabKey = 'ready' | 'submissions' | 'queries' | 'offers' | 'rejected';

/** BP-04: submit selected applicants to NACTVET, record outcomes, resolve queries and follow offers to acceptance. */
export default function VerificationPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  // the API decides; these keep read-only roles (Deputy Principal, Registrar, Principal) away from actions they cannot take
  const roles = useSession().user('staff')?.roles ?? [];
  const office = roles.some((r) => r === ROLES.ADMIN || r === ROLES.ADMISSIONS);          // submit, outcomes, queries, letters
  const revoker = roles.some((r) => r === ROLES.ADMIN || r === ROLES.ACADEMIC);           // revoke a letter
  const answerer = roles.some((r) => r === ROLES.ADMIN || r === ROLES.ADMISSIONS || r === ROLES.REGISTRAR);   // b385: answer an offer for the applicant
  const uploadKey = useUploadKey();
  const win = useQuery({ queryKey: ['staff', 'window', id], queryFn: () => api<AdmissionWindow>(`/api/admission/windows/${id}`, staff) });
  const ov = useQuery({ queryKey: ['staff', 'verification', id], queryFn: () => api<VerificationOverview>(`/api/admission/windows/${id}/verification`, staff) });
  const [tab, setTab] = useState<TabKey>('ready');
  const [showWithdrawn, setShowWithdrawn] = useState(false);   // b124: withdrawn batches are history
  const [notice, setNotice] = useState<string | null>(null);
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ['staff', 'verification', id] });
    qc.invalidateQueries({ queryKey: ['staff', 'applications'] });
  };
  const outcomeNotice = (r: OutcomeResult) => {
    setNotice(r.applied === 0
      ? `No new outcomes yet for batch ${r.submission.batchNo}. NACTVET is still processing ${r.submission.pending} applicant(s).`
      : `Batch ${r.submission.batchNo}: ${r.verified} verified, ${r.queried} queried, ${r.rejected} not verified.`
        + (r.submission.pending ? ` ${r.submission.pending} still at NACTVET.` : ''));
    refresh();
  };

  const [submitOpen, setSubmitOpen] = useState(false);
  const [channel, setChannel] = useState<'API' | 'FILE'>('API');
  const [paymentRef, setPaymentRef] = useState('');
  // b150: one applicant, those ticked, or (null) every applicant who is ready
  const [ticked, setTicked] = useState<number[]>([]);
  const [correcting, setCorrecting] = useState<number | null>(null);   // b267: a correction sent to NACTVET
  const [answering, setAnswering] = useState<VerificationApplicantRow | null>(null);   // b385: the office records the answer
  const [extending, setExtending] = useState<VerificationApplicantRow | null>(null);
  const [filling, setFilling] = useState<number | null>(null);   // b151: completing the contacts NACTVET needs
  const [chosen, setChosen] = useState<number[] | null>(null);
  const openSubmit = (ids: number[] | null) => { submit.reset(); setChosen(ids); setSubmitOpen(true); };
  const submit = useMutation({
    mutationFn: () => api<NactvetSubmission>(`/api/admission/windows/${id}/nactvet-submissions`, { method: 'POST', ...staff,
      body: { channel, paymentReference: channel === 'API' ? paymentRef.trim() : undefined, applicationIds: chosen ?? undefined } }),
    onSuccess: (s) => {
      setSubmitOpen(false);
      setTicked([]);
      setNotice(`Batch ${s.batchNo} submitted with ${s.total} applicant(s)` + (s.channel === 'FILE'
        ? '. Download the file and upload it to NACTVET, then import their outcome file here.'
        : `. Uploaded to NACTVET for the ${intakeLabel(s.externalRef)} intake. Fetch outcomes when NACTVET has processed it.`)
        + (s.notSent?.length ? ` Not sent, still selected: ${s.notSent.join('; ')}` : ''));
      setTab('submissions');
      refresh();
    },
  });
  const fetchOutcomes = useJobAction<OutcomeResult, number>((sid) => `/api/admission/nactvet-submissions/${sid}/fetch-outcomes`, {
    onDone: outcomeNotice,
  });
  // b380: the batch whose outcomes are being fetched, so its bar shows under its own row
  const [fetchingId, setFetchingId] = useState<number | null>(null);
  const pct = (j: { job: { state: string; percent: number } | null }) => j.job?.state === 'RUNNING' ? `${Math.round(j.job.percent)}%` : '';
  const [importing, setImporting] = useState<NactvetSubmission | null>(null);
  const [csv, setCsv] = useState<{ name: string; text: string } | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);
  const importOutcomes = useJobAction<OutcomeResult>(() => `/api/admission/nactvet-submissions/${importing!.id}/outcomes`, { body: () => ({ csv: csv!.text }),
    onDone: (r) => { setImporting(null); setCsv(null); outcomeNotice(r); },
  });
  const [resolving, setResolving] = useState<VerificationApplicantRow | null>(null);
  const [remarks, setRemarks] = useState('');
  const resolve = useMutation({
    mutationFn: () => api(`/api/admission/applications/${resolving!.applicationId}/resolve-query`, { method: 'POST', ...staff, body: { remarks } }),
    onSuccess: () => { setResolving(null); setRemarks(''); setNotice('Query resolved. The applicant will be included in the next submission.'); refresh(); },
  });
  const [dlError, setDlError] = useState<unknown>(null);
  // b168: applicants NACTVET has already verified and approved are taken, not submitted (and paid for) again
  const taken = useJobAction<{ offered: number }>(() => `/api/admission/windows/${id}/nactvet-verification-taken`, {
    onDone: (r) => { setNotice(`NACTVET's verification taken for ${r.offered} applicant(s): each is verified with its SVID and offered a place (SMS sent). See the Offers tab.`); refresh(); },
  });
  // b269: NACTVET's decisions for those sent and still waiting, from its lists (NACTVET verification › Pull), without reading its feedback again
  const listOutcomes = useQuery({
    queryKey: ['staff', 'verification', id, 'list-outcomes'], enabled: office,
    queryFn: () => api<{ verified: number; queried: number; rejected: number; stillWaiting: number; waiting: number; alreadyStudents: number }>(`/api/admission/windows/${id}/nactvet-list-outcomes`, staff),
  });
  const [confirmList, setConfirmList] = useState(false);
  const takeList = useJobAction<{ verified: number; queried: number; rejected: number; stillWaiting: number }>(() => `/api/admission/windows/${id}/nactvet-list-outcomes`, {
    onDone: (r) => {
      setConfirmList(false);
      setNotice(`NACTVET's decisions recorded: ${r.verified} verified and offered a place, ${r.queried} queried, ${r.rejected} not verified. ${r.stillWaiting} still wait for NACTVET.`);
      refresh(); listOutcomes.refetch();
    },
  });
  const issueLetters = useJobAction<{ issued: number }>(() => `/api/admission/windows/${id}/admission-letters`, {
    onDone: (r) => { setNotice(`${r.issued} admission letter(s) issued. Applicants were told by SMS that their letter is ready.`); refresh(); },
  });
  const [letterAction, setLetterAction] = useState<{ kind: 'reissue' | 'revoke'; row: VerificationApplicantRow } | null>(null);
  const [letterReason, setLetterReason] = useState('');
  const changeLetter = useMutation({
    mutationFn: () => api<{ letterNo: string; edition: number }>(
      `/api/admission/applications/${letterAction!.row.applicationId}/admission-letter/${letterAction!.kind}`, { method: 'POST', ...staff, body: { reason: letterReason } }),
    onSuccess: (r) => {
      setNotice(letterAction!.kind === 'reissue'
        ? `Letter ${r.letterNo} reissued as edition ${r.edition}. The previous edition now verifies as superseded.`
        : `Letter ${r.letterNo} revoked. Verification now reports it as revoked.`);
      setLetterAction(null); setLetterReason(''); refresh();
    },
  });

  // a batch NACTVET has answered for none of its applicants can be withdrawn, to send them again by the other method
  const [withdrawing, setWithdrawing] = useState<NactvetSubmission | null>(null);
  const [withdrawReason, setWithdrawReason] = useState('');
  const other = (c: string) => (c === 'FILE' ? 'API' : 'FILE') as 'API' | 'FILE';
  const withdraw = useMutation({
    mutationFn: () => api<NactvetSubmission>(`/api/admission/nactvet-submissions/${withdrawing!.id}/withdraw`, { method: 'POST', ...staff,
      body: { reason: withdrawReason.trim() } }),
    onSuccess: (s) => {
      setWithdrawing(null);
      setNotice(`Batch ${s.batchNo} withdrawn: its ${s.total} applicant(s) are back in Ready to submit. Submit them ${other(s.channel) === 'API' ? 'by API' : 'as a file'} now.`);
      setChannel(other(s.channel));
      setTab('ready');
      refresh();
    },
  });
  if (win.isLoading || ov.isLoading) return <Loading />;
  const d = ov.data;
  const withdrawn = d?.submissions.filter((s) => s.status === 'WITHDRAWN').length ?? 0;
  if (!d) return <ErrorAlert error={ov.error ?? win.error} />;

  const readyCount = d.ready.filter((r) => r.issues.length === 0).length;
  const blockedCount = d.ready.length - readyCount;
  // b170: why those waiting are not sent, as the waiting strip sorts them
  const alreadyCount = d.ready.filter((r) => r.issues.some((i) => i.startsWith('Already verified by NACTVET'))).length;
  const notEligibleCount = d.ready.filter((r) => !r.issues.some((i) => i.startsWith('Already verified by NACTVET')) && r.issues.some((i) => i.startsWith('Not eligible'))).length;
  const toFixCount = blockedCount - alreadyCount - notEligibleCount;
  const waitingHint = [readyCount ? `${readyCount} ready` : '', alreadyCount ? `${alreadyCount} already verified by NACTVET` : '',
    notEligibleCount ? `${notEligibleCount} not eligible` : '', toFixCount ? `${toFixCount} to fix` : ''].filter(Boolean).join(' · ');
  const readyIds = d.ready.filter((r) => r.issues.length === 0).map((r) => r.applicationId);
  const tickedNow = ticked.filter((t) => readyIds.includes(t));
  const sending = chosen ? chosen.length : readyCount;
  const previewUrl = () => `/api/admission/windows/${id}/nactvet-upload-preview?paymentReference=${encodeURIComponent(paymentRef.trim())}`
    + (chosen ? `&applicationIds=${chosen.join(',')}` : '');
  const queries = d.applicants.filter((a) => a.status === 'QUERIED');
  const offers = d.applicants.filter((a) => OFFER_STATUSES.includes(a.status));
  const rejected = d.applicants.filter((a) => a.status === 'NACTVET_REJECTED');
  const atNactvet = d.applicants.filter((a) => a.status === 'PENDING_VERIFICATION');
  const busy = withdraw.isPending || submit.isPending || fetchOutcomes.isPending || importOutcomes.isPending || resolve.isPending || issueLetters.isPending;

  const onFile = (f?: File) => {
    setFileError(null);
    setCsv(null);
    if (!f) return;
    if (f.size > MAX_FILE_BYTES) { setFileError('The file is larger than 2 MB.'); return; }
    f.text().then((text) => setCsv({ name: f.name, text })).catch(() => setFileError('The file could not be read.'));
  };
  const dl = (path: string, name: string) => download(path, 'staff', name).catch(setDlError);

  return (
    <Container maxWidth="lg" disableGutters>
      <Button component={StaffLink} to={`/staff/windows/${id}`} startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>{win.data?.name}</Button>
      <PageTitle
        title="NACTVET verification & offers"
        subtitle={<>Submit approved selections to NACTVET, record outcomes, and follow offers to acceptance. Offers stay open for <strong>{d.offerAcceptanceDays} days</strong> after verification.</>}
        action={office ? (
          <Tooltip title={readyCount ? '' : 'No selected applicant is ready to submit'}>
            <span>
              <Button variant="contained" startIcon={<SendIcon />} disabled={!readyCount || busy} sx={{ whiteSpace: 'nowrap' }}
                onClick={() => openSubmit(tickedNow.length ? tickedNow : null)}>
                {tickedNow.length ? `Submit ticked (${tickedNow.length})` : `Submit all to NACTVET${readyCount ? ` (${readyCount})` : ''}`}
              </Button>
            </span>
          </Tooltip>
        ) : <Chip label="View only: the admissions office submits to NACTVET" variant="outlined" />}
      />
      <AdmissionsWaiting windowId={id} />
      {/* b380: every wait on this page shows a bar with its percentage (fetching outcomes shows it under its batch) */}
      <Waiting active={submit.isPending} message="Sending the applicants to NACTVET" expected={25} />
      <Waiting active={withdraw.isPending || resolve.isPending} message="Saving" expected={5} />
      <ErrorAlert error={submit.error ?? fetchOutcomes.error ?? resolve.error ?? issueLetters.error ?? taken.error ?? dlError ?? ov.error} />
      {taken.bar}
      {issueLetters.bar}
      {notice && <Alert severity="success" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}
      {(() => {
        const l = listOutcomes.data;
        const decided = l ? l.verified + l.queried + l.rejected : 0;
        return office && l && decided > 0 && (
          <Alert severity="info" sx={{ mb: 2 }}
            action={<Button color="inherit" size="small" onClick={() => setConfirmList(true)}>Record them ({decided})</Button>}>
            NACTVET&apos;s lists (as last pulled on the NACTVET verification page) already decide {decided} of the {l.waiting} applicants sent and still
            waiting: {l.verified} verified, {l.queried} queried, {l.rejected} not verified.
          </Alert>
        );
      })()}
      <Dialog open={confirmList} onClose={() => setConfirmList(false)} maxWidth="xs" fullWidth>
        <DialogTitle>Record NACTVET&apos;s decisions</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 1.5 }}>Each is recorded as if its outcome had come back from the upload:</Typography>
          <Typography variant="body2">• <b>{listOutcomes.data?.verified ?? 0} verified</b>: offered a place, and told by SMS.</Typography>
          <Typography variant="body2">• <b>{listOutcomes.data?.queried ?? 0} queried</b>: moved to Queries with NACTVET&apos;s reason.</Typography>
          <Typography variant="body2">• <b>{listOutcomes.data?.rejected ?? 0} not verified</b>: moved to Not verified with NACTVET&apos;s reason, and told by SMS.</Typography>
          {!!listOutcomes.data?.alreadyStudents && (
            <Typography variant="body2" sx={{ mt: 1 }}>
              • <b>{listOutcomes.data.alreadyStudents} already students here</b>: recorded without any message (the verified count as having taken their place).
            </Typography>
          )}
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1.5 }}>
            {listOutcomes.data?.stillWaiting ?? 0} that NACTVET has not decided yet stay waiting. Messages cannot be called back once sent.
          </Typography>
          <ErrorAlert error={takeList.error} />
          {takeList.bar}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmList(false)}>Cancel</Button>
          <Button variant="contained" disabled={takeList.isPending} onClick={() => takeList.mutate()}>Record them</Button>
        </DialogActions>
      </Dialog>
      {!d.institutionNactvetNo && <Alert severity="warning" sx={{ mb: 2 }}>The institution's NACTVET registration number is not set, so nothing can be submitted. Ask the system administrator to set it.</Alert>}

      <Grid container spacing={1} sx={{ mb: 2 }}>
        <Stat label="Awaiting submission" value={d.counts.SELECTED} hint={waitingHint || undefined} />
        <Stat label="At NACTVET" value={d.counts.PENDING_VERIFICATION} />
        <Stat label="Queried" value={d.counts.QUERIED} tone={d.counts.QUERIED ? 'warning' : undefined} />
        <Stat label="Not verified" value={d.counts.NACTVET_REJECTED} />
        <Stat label="Offers open" value={d.counts.OFFERED} />
        <Stat label="Accepted" value={d.counts.ACCEPTED + (d.counts.PROVISIONALLY_ACCEPTED ?? 0)} tone="success"
          hint={d.counts.PROVISIONALLY_ACCEPTED ? `${d.counts.PROVISIONALLY_ACCEPTED} while NACTVET verifies` : undefined} />
        <Stat label="Declined / lapsed" value={d.counts.DECLINED + d.counts.OFFER_LAPSED} />
        <Stat label="Acceptance rate" value={d.acceptanceRate == null ? '—' : `${d.acceptanceRate}%`} hint="of answered offers" />
      </Grid>

      {/* b184: admission letters on every tab, for offers accepted and places accepted while NACTVET verifies */}
      {office && d.joiningInstructionsSet && <Box sx={{ mb: 2 }}><LettersBatch windowId={id!} quiet onDone={refresh} /></Box>}
      {office && d.lettersPending > 0 && !d.joiningInstructionsSet && (
        <Alert severity="warning" sx={{ mb: 2 }} action={<Button color="inherit" size="small" component={StaffLink} to={`/staff/windows/${id}`}>Set up</Button>}>
          {d.lettersPending} applicant(s) who accepted their place are waiting for their admission letter. Set the joining instructions for this window first (Admission window › Joining instructions), then issue the letters here.
        </Alert>
      )}

      <Tabs value={tab} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ mb: 2 }}>
        <Tab value="ready" label={`Ready to submit (${d.ready.length})`} />
        <Tab value="submissions" label={`Submissions (${d.submissions.length - withdrawn})`} />
        <Tab value="queries" label={<Stack direction="row" spacing={1} alignItems="center"><span>Queries</span>{!!queries.length && <Chip size="small" color="warning" label={queries.length} />}</Stack>} />
        <Tab value="offers" label={`Offers (${offers.length})`} />
        <Tab value="rejected" label={`Not verified (${rejected.length})`} />
      </Tabs>

      {tab === 'ready' && (
        <Section empty={!d.ready.length} emptyText="No approved selections are waiting. Applicants appear here after the Admissions Committee approves a selection round."
          intro={`Records are checked before submission for what NACTVET would query. Applicants with issues are held back until they are fixed.${office ? ' Submit all who are ready, one applicant with Submit on its row, or tick some and press Submit ticked.' : ''}`}>
          {office && <ContactsWorkbook windowId={id!} missing={d.ready.filter((r) => r.issues.some((i) => i.startsWith('Missing for NACTVET:'))).length} onLoaded={refresh} />}
          {(() => {
            const already = d.ready.filter((r) => r.issues.some((i) => i.startsWith('Already verified by NACTVET'))).length;
            return already > 0 && (
              <Alert severity="info" sx={{ mb: 2 }}
                action={office ? <Button color="inherit" size="small" disabled={taken.isPending} onClick={() => taken.mutate()}>Take NACTVET&apos;s verification ({already})</Button> : undefined}>
                {already} of these applicants are already verified and approved by NACTVET for this year and intake (in the results read with Pull from NACTVET).
                Submitting them again would be paid for twice and could read as a second admission: take NACTVET&apos;s verification instead.
                Each is verified with its SVID and offered a place.
              </Alert>
            );
          })()}
          <Table size="small">
            <TableHead><TableRow>
              {office && (
                <TableCell padding="checkbox">
                  <Checkbox size="small" disabled={!readyIds.length} checked={!!readyIds.length && tickedNow.length === readyIds.length}
                    indeterminate={tickedNow.length > 0 && tickedNow.length < readyIds.length}
                    onChange={(e) => setTicked(e.target.checked ? readyIds : [])} inputProps={{ 'aria-label': 'Tick all who are ready' }} />
                </TableCell>
              )}
              <TableCell>Reference</TableCell><TableCell>Applicant</TableCell><TableCell>Programme</TableCell><TableCell>CSEE index / year</TableCell><TableCell sx={{ minWidth: 320 }}>Check</TableCell>
              {office && <TableCell />}
            </TableRow></TableHead>
            <TableBody>
              {[...d.ready].sort((x, y) => readyOrder(x.issues) - readyOrder(y.issues)).map((r) => (
                <TableRow key={r.applicationId} selected={tickedNow.includes(r.applicationId)}>
                  {office && (
                    <TableCell padding="checkbox">
                      <Checkbox size="small" disabled={r.issues.length > 0} checked={tickedNow.includes(r.applicationId)}
                        onChange={(e) => setTicked(e.target.checked ? [...tickedNow, r.applicationId] : tickedNow.filter((t) => t !== r.applicationId))}
                        inputProps={{ 'aria-label': `Tick ${r.referenceNo}` }} />
                    </TableCell>
                  )}
                  <TableCell>{r.referenceNo}</TableCell>
                  <TableCell>{r.applicantName}{r.remarks && <Typography variant="caption" display="block" color="text.secondary">Resubmission: {r.remarks}</Typography>}
                    {r.provisionallyAcceptedAt && <Chip size="small" variant="outlined" color="success" sx={{ mt: 0.5 }} label={`Accepted provisionally ${formatDate(r.provisionallyAcceptedAt)}`} />}</TableCell>
                  <TableCell>{r.programmeName}</TableCell>
                  <TableCell><IndexNo value={r.indexNumber} year={r.examYear} /></TableCell>
                  <TableCell>
                    {r.issues.length === 0
                      ? <Chip size="small" color="success" label="Ready" />
                      : <Stack spacing={0.75}>{r.issues.map((i) => <IssueNote key={i} text={i} />)}</Stack>}
                    {office && r.issues.some((i) => i.startsWith('Missing for NACTVET:')) && (
                      <Button size="small" variant="outlined" sx={{ mt: 1 }} onClick={() => setFilling(r.applicationId)}>Fill in</Button>
                    )}
                  </TableCell>
                  {office && (
                    <TableCell align="right">
                      {r.issues.length === 0 && (
                        <Button size="small" startIcon={<SendIcon />} disabled={busy} onClick={() => openSubmit([r.applicationId])}>Submit</Button>
                      )}
                    </TableCell>
                  )}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Section>
      )}

      {tab === 'submissions' && (
        <Stack spacing={3}>
          <NactvetUploadKeyCard canEdit={roles.includes(ROLES.ADMIN)} />
          <NactvetPaymentKeyCard canEdit={roles.includes(ROLES.ADMIN)} />
          <PaymentBalanceCard />
          <Section empty={!d.submissions.length} emptyText="Nothing has been submitted to NACTVET for this window yet.">
            <Table size="small">
              <TableHead><TableRow><TableCell>Batch</TableCell><TableCell>Submitted</TableCell><TableCell>Outcomes</TableCell><TableCell>Status</TableCell><TableCell align="right">Actions</TableCell></TableRow></TableHead>
              <TableBody>
                {d.submissions.filter((s) => showWithdrawn || s.status !== 'WITHDRAWN').map((s) => (
                  <Fragment key={s.id}>
                  <TableRow>
                    <TableCell>
                      <strong>#{s.batchNo}</strong> · {s.channel === 'API' ? 'API' : 'File'}
                      {s.externalRef && <Typography variant="caption" display="block" color="text.secondary">{isIntakeRef(s.externalRef) ? `${intakeLabel(s.externalRef)} intake` : s.externalRef}</Typography>}
                      {s.paymentReference && <Typography variant="caption" display="block" color="text.secondary">{`Payment ref. ${s.paymentReference}`}</Typography>}
                    </TableCell>
                    <TableCell>{formatDateTime(s.submittedAt)}<Typography variant="caption" display="block" color="text.secondary">{s.submittedByName}</Typography></TableCell>
                    <TableCell>
                      <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                        <Chip size="small" label={`${s.total} sent`} variant="outlined" />
                        {!!s.verified && <Chip size="small" color="success" label={`${s.verified} verified`} />}
                        {!!s.queried && <Chip size="small" color="warning" label={`${s.queried} queried`} />}
                        {!!s.rejected && <Chip size="small" color="error" label={`${s.rejected} not verified`} />}
                        {!!s.pending && <Chip size="small" color="info" label={`${s.pending} pending`} />}
                      </Stack>
                    </TableCell>
                    <TableCell>
                      <Chip size="small" color={s.status === 'COMPLETED' ? 'success' : s.status === 'WITHDRAWN' ? 'default' : 'info'}
                        label={s.status === 'COMPLETED' ? 'Completed' : s.status === 'WITHDRAWN' ? 'Withdrawn' : 'Awaiting NACTVET'} />
                      {s.status === 'WITHDRAWN' && s.withdrawnAt && (
                        <Typography variant="caption" display="block" color="text.secondary">
                          {formatDateTime(s.withdrawnAt)} · {s.withdrawnByName}{s.withdrawReason ? ` · ${s.withdrawReason}` : ''}
                        </Typography>
                      )}
                    </TableCell>
                    <TableCell align="right">
                      <Stack direction="row" spacing={0.5} justifyContent="flex-end" useFlexGap flexWrap="wrap">
                        {office && s.channel === 'API' && s.pending > 0 && <Button size="small" startIcon={<CloudSyncIcon />} disabled={busy} onClick={() => { setFetchingId(s.id); fetchOutcomes.mutate(s.id); }}>
                          {fetchOutcomes.isPending && fetchingId === s.id ? `Fetching… ${pct(fetchOutcomes)}` : 'Fetch outcomes'}</Button>}
                        {office && s.pending > 0 && <Button size="small" startIcon={<UploadFileIcon />} disabled={busy} onClick={() => { setImporting(s); setCsv(null); setFileError(null); }}>Import outcomes</Button>}
                        {office && s.status === 'SUBMITTED' && s.total > 0 && s.pending === s.total && (
                          <Tooltip title={`NACTVET has not answered for anyone in this batch yet: withdraw it to send them ${other(s.channel) === 'API' ? 'by API' : 'as a file'} instead`}>
                            <Button size="small" color="warning" startIcon={<UndoIcon />} disabled={busy}
                              onClick={() => { setWithdrawing(s); setWithdrawReason(`To send ${other(s.channel) === 'API' ? 'by API' : 'as a file'} instead`); }}>Withdraw</Button>
                          </Tooltip>
                        )}
                        <Button size="small" startIcon={<DownloadIcon />} onClick={() => dl(`/api/admission/nactvet-submissions/${s.id}/file`, `nactvet-batch-${s.batchNo}.csv`)}>File</Button>
                      </Stack>
                    </TableCell>
                  </TableRow>
                  {fetchingId === s.id && fetchOutcomes.job && (
                    <TableRow>
                      <TableCell colSpan={5} sx={{ pt: 0 }}>{fetchOutcomes.bar}</TableCell>
                    </TableRow>
                  )}
                  </Fragment>
                ))}
              </TableBody>
            </Table>
            {withdrawn > 0 && (
              <Box sx={{ pt: 1, display: 'flex', alignItems: 'center', gap: 1 }}>
                <Typography variant="caption" color="text.secondary" sx={{ flexGrow: 1 }}>
                  {showWithdrawn ? 'Showing withdrawn batches too.' : `${withdrawn} withdrawn batch(es) hidden: NACTVET never answered for them. They stay in the audit trail.`}
                </Typography>
                <Button size="small" onClick={() => setShowWithdrawn(!showWithdrawn)}>{showWithdrawn ? 'Hide them' : 'Show them'}</Button>
              </Box>
            )}
          </Section>
          {!!atNactvet.length && (
            <Section title={`At NACTVET (${atNactvet.length})`}>
              <ApplicantTable rows={atNactvet} columns={['ref', 'name', 'programme', 'index']} />
            </Section>
          )}
        </Stack>
      )}

      {tab === 'queries' && (
        <Section empty={!queries.length} emptyText="No open NACTVET queries."
          intro="Correct the record (for example the applicant's name or index number), then mark the query resolved with a note. The applicant goes into the next submission with your note.">
          <ApplicantTable rows={queries} columns={['ref', 'name', 'programme', 'index', 'reason']}
            action={office ? (r) => (
              <Stack direction="row" spacing={0.5}>
                <Button size="small" onClick={() => { setResolving(r); setRemarks(''); }}>Resolve</Button>
                <Tooltip title="Send the corrected particulars to NACTVET now (error correction), without waiting for the next submission">
                  <Button size="small" onClick={() => setCorrecting(r.applicationId)}>Send correction</Button>
                </Tooltip>
              </Stack>
            ) : undefined} />
        </Section>
      )}

      {tab === 'offers' && (
        <Stack spacing={2}>
          <Section empty={!offers.length} emptyText="No offers yet. Offers are issued automatically when NACTVET verifies an applicant.">
            <ApplicantTable rows={offers} columns={['ref', 'name', 'programme', 'verification', 'expires', 'status', 'letter']} actionInColumn="letter"
              action={(r) => r.letterNo ? (
                <Stack direction="row" spacing={0} sx={{ ml: -0.75 }}>
                  <Tooltip title="Download letter (PDF)"><IconButton size="small" aria-label="Download letter"
                    onClick={() => dl(`/api/admission/applications/${r.applicationId}/admission-letter`, `admission-letter-${r.referenceNo.replace(/\W+/g, '-')}.pdf`)}><DownloadIcon fontSize="small" /></IconButton></Tooltip>
                  {office && <Tooltip title="Reissue (corrected edition)"><IconButton size="small" aria-label="Reissue letter"
                    onClick={() => { setLetterAction({ kind: 'reissue', row: r }); setLetterReason(''); }}><AutorenewIcon fontSize="small" /></IconButton></Tooltip>}
                  {revoker && <Tooltip title="Revoke"><IconButton size="small" color="error" aria-label="Revoke letter"
                    onClick={() => { setLetterAction({ kind: 'revoke', row: r }); setLetterReason(''); }}><BlockIcon fontSize="small" /></IconButton></Tooltip>}
                </Stack>
              ) : office && r.status === 'ACCEPTED' && d.joiningInstructionsSet ? (
                <Button size="small" onClick={() => setLetterAction({ kind: 'reissue', row: r })}>Issue letter</Button>
              ) : answerer && r.status === 'OFFERED' && !r.offerExpired ? (
                <Stack direction="row" spacing={0.5} sx={{ ml: -0.75 }} flexWrap="wrap" useFlexGap>
                  <Button size="small" onClick={() => setAnswering(r)}>Record answer</Button>
                  <Button size="small" color="inherit" onClick={() => setExtending(r)}>Extend</Button>
                </Stack>
              ) : answerer && (r.status === 'OFFER_LAPSED' || (r.status === 'OFFERED' && r.offerExpired)) ? (
                <Button size="small" onClick={() => setExtending(r)}>Extend offer</Button>
              ) : null} />
          </Section>
          {answering && <AnswerForApplicantDialog row={answering} onClose={() => setAnswering(null)}
            onDone={(m) => { setAnswering(null); setNotice(m); refresh(); }} />}
          {extending && <ExtendOfferDialog row={extending} onClose={() => setExtending(null)}
            onDone={(m) => { setExtending(null); setNotice(m); refresh(); }} />}

        </Stack>
      )}

      {tab === 'rejected' && (
        <Section empty={!rejected.length} emptyText="No applicant has been rejected by NACTVET."
          intro="NACTVET did not verify these applicants, and they were told the reason by SMS. Where the reason is a mistake in the record (a wrong index number, name or result), correct it and send the correction to NACTVET: NACTVET looks at the applicant again.">
          <ApplicantTable rows={rejected} columns={['ref', 'name', 'programme', 'index', 'reason']}
            action={office ? (r) => <Button size="small" onClick={() => setCorrecting(r.applicationId)}>Correct and resend</Button> : undefined} />
        </Section>
      )}

      {correcting != null && <NactvetCorrectionDialog applicationId={correcting} onClose={() => { setCorrecting(null); refresh(); }}
        onEditParticulars={() => setFilling(correcting)} />}
      {filling != null && <ContactsDialog applicationId={filling} onClose={() => setFilling(null)}
        onSaved={(name) => { setFilling(null); setNotice(`${name}'s contacts saved.`); refresh(); }} />}

      {/* submit */}
      <Dialog open={submitOpen} onClose={() => setSubmitOpen(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Submit to NACTVET</DialogTitle>
        <DialogContent>
          <Typography sx={{ mb: 2 }}>
            {chosen?.length === 1
              ? <>{d.ready.find((r) => r.applicationId === chosen[0])?.applicantName} ({d.ready.find((r) => r.applicationId === chosen[0])?.referenceNo}) will be submitted under {d.institutionNactvetNo}.</>
              : <><strong>{sending}</strong> applicant(s) will be submitted under {d.institutionNactvetNo}.</>}
            {!chosen && blockedCount > 0 && <> {blockedCount} with issues will be held back.</>}
            {chosen && readyCount > chosen.length && <> The other {readyCount - chosen.length} ready applicant(s) wait for a later submission.</>}
          </Typography>
          <RadioGroup value={channel} onChange={(e) => setChannel(e.target.value as 'API' | 'FILE')}>
            <FormControlLabel value="API" control={<Radio />} label={<Box><Typography>Send through the NACTVET API</Typography><Typography variant="body2" color="text.secondary">Uploaded one programme at a time, in parts of up to 20, with the progress shown in per cent. Outcomes are fetched from NACTVET from the Submissions tab.</Typography></Box>} sx={{ mb: 1, alignItems: 'flex-start' }} />
            {channel === 'API' && (
              <TextField label="Payment reference of the NACTVET verification fee" required size="small" sx={{ ml: 4, mb: 2, width: 'calc(100% - 32px)' }} value={paymentRef}
                onChange={(e) => setPaymentRef(e.target.value)} inputProps={{ maxLength: 60 }}
                helperText="The payment reference of NACTVET's verification fee. NACTVET needs it with every upload." />
            )}
            {channel === 'API' && <PaymentBalance reference={paymentRef.trim()} sending={sending} />}
            {channel === 'API' && uploadKey.data && (uploadKey.data.set
              ? <Typography variant="body2" color="text.secondary" sx={{ ml: 4, mb: 2 }}>{`Sent with the college's NACTVET upload key ending in ${uploadKey.data.last4}.`}</Typography>
              : <Alert severity="warning" sx={{ ml: 4, mb: 2 }}>The college&apos;s NACTVET upload key is not set, so NACTVET will refuse the upload. The administrator enters it under the Submissions tab.</Alert>)}
            <FormControlLabel value="FILE" control={<Radio />} label={<Box><Typography>Prepare a file to upload to NACTVET</Typography><Typography variant="body2" color="text.secondary">Download the file in NACTVET's template, upload it on the NACTVET portal, then import their outcome file.</Typography></Box>} sx={{ alignItems: 'flex-start' }} />
          </RadioGroup>
          {submit.isPending && channel === 'API' && <SubmitProgressBar windowId={id!} total={sending} />}
          <ErrorAlert error={submit.error} />
          {channel === 'API' && !!submit.error && (
            <Typography variant="body2" sx={{ mt: 1.5 }}>
              To find what NACTVET refuses, {' '}
              <Button size="small" startIcon={<DownloadIcon />} sx={{ verticalAlign: 'baseline' }}
                onClick={() => download(previewUrl(), 'staff', 'nactvet-upload.json')}>
                download what CIMS sends</Button>
              {' '}(one entry per programme, without the key) and try one programme or one applicant in Postman.
            </Typography>
          )}
        </DialogContent>
        <DialogActions>
          <Button disabled={submit.isPending} onClick={() => setSubmitOpen(false)}>Cancel</Button>
          <Button variant="contained" startIcon={<SendIcon />} disabled={submit.isPending || (channel === 'API' && !paymentRef.trim())} onClick={() => submit.mutate()}>
            {submit.isPending ? 'Submitting…' : `Submit ${sending}`}</Button>
        </DialogActions>
      </Dialog>

      {/* import outcomes */}
      <Dialog open={!!withdrawing} onClose={() => setWithdrawing(null)} maxWidth="sm" fullWidth>
        <DialogTitle>Withdraw batch #{withdrawing?.batchNo}?</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>
            Its {withdrawing?.total} applicant(s) go back to Ready to submit, so you can send them {withdrawing && other(withdrawing.channel) === 'API' ? 'by API' : 'as a file'}.
            The batch stays in the list, marked withdrawn.
          </Typography>
          <Alert severity="warning" sx={{ mb: 2 }}>
            {withdrawing?.channel === 'FILE'
              ? 'If you already uploaded this file on NACTVET\'s site, remove it there too, or NACTVET will see the applicants twice.'
              : 'NACTVET already received this upload. Ask NACTVET to remove it before sending the applicants again, or they will be there twice.'}
          </Alert>
          <RemarkField field="admission.withdraw" fullWidth required label="Reason" value={withdrawReason} onChange={(e) => setWithdrawReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 300 } }} />
          <ErrorAlert error={withdraw.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setWithdrawing(null)}>Cancel</Button>
          <Button variant="contained" color="warning" startIcon={<UndoIcon />} disabled={!withdrawReason.trim() || withdraw.isPending} onClick={() => withdraw.mutate()}>Withdraw</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={!!importing} onClose={() => setImporting(null)} maxWidth="sm" fullWidth>
        <DialogTitle>Import NACTVET outcomes — batch {importing?.batchNo}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            A CSV file with the columns <code>reference, outcome, reason, verification_no, multiple_admission</code>. Outcome is VERIFIED, QUERIED or
            REJECTED; leave it empty for applicants NACTVET has not decided yet. A verification number is required for VERIFIED and a reason for the others.
            The file is checked in full first — nothing is recorded if any row is wrong.
          </Typography>
          <Button size="small" startIcon={<DownloadIcon />} sx={{ mb: 2 }}
            onClick={() => importing && dl(`/api/admission/nactvet-submissions/${importing.id}/file?kind=outcomes`, `nactvet-outcomes-batch-${importing.batchNo}.csv`)}>
            Download a pre-filled outcome template
          </Button>
          <Box>
            <Button variant="outlined" component="label" startIcon={<UploadFileIcon />}>
              Choose CSV file
              <input hidden type="file" accept=".csv,text/csv" onChange={(e) => onFile(e.target.files?.[0])} />
            </Button>
            {csv && <Typography variant="body2" sx={{ mt: 1 }}>{csv.name} · {csv.text.split(/\r?\n/).filter((l) => l.trim()).length - 1} row(s)</Typography>}
            {fileError && <Alert severity="error" sx={{ mt: 1 }}>{fileError}</Alert>}
          </Box>
          <Box sx={{ mt: 2 }}><ErrorAlert error={importOutcomes.error} /></Box>
          {importOutcomes.bar}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setImporting(null)}>Cancel</Button>
          <Button variant="contained" disabled={!csv || importOutcomes.isPending} onClick={() => importOutcomes.mutate()}>
            {importOutcomes.isPending ? `Recording… ${pct(importOutcomes)}` : 'Record outcomes'}</Button>
        </DialogActions>
      </Dialog>

      {/* reissue / revoke letter */}
      <Dialog open={!!letterAction} onClose={() => setLetterAction(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{letterAction?.kind === 'revoke' ? 'Revoke admission letter' : letterAction?.row.letterNo ? 'Reissue admission letter' : 'Issue admission letter'}</DialogTitle>
        <DialogContent>
          <Typography sx={{ mb: 1 }}><strong>{letterAction?.row.applicantName}</strong> · {letterAction?.row.referenceNo}{letterAction?.row.letterNo && <> · {letterAction.row.letterNo}</>}</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {letterAction?.kind === 'revoke'
              ? 'The letter will verify as revoked and the applicant will no longer be able to download it. Only the Principal or Deputy Principal (Academic) can revoke.'
              : letterAction?.row.letterNo
                ? 'A new edition with a new verification code is issued from the current applicant record and joining instructions. The current edition will verify as superseded.'
                : 'The letter is issued from the current applicant record and joining instructions.'}
          </Typography>
          <RemarkField field="admission.letter" label="Reason (recorded in the audit trail)" fullWidth multiline minRows={2} value={letterReason}
            onChange={(e) => setLetterReason(e.target.value)} inputProps={{ maxLength: 300 }} autoFocus />
          <ErrorAlert error={changeLetter.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setLetterAction(null)}>Cancel</Button>
          <Button variant="contained" color={letterAction?.kind === 'revoke' ? 'error' : 'primary'} disabled={!letterReason.trim() || changeLetter.isPending}
            onClick={() => changeLetter.mutate()}>{letterAction?.kind === 'revoke' ? 'Revoke' : 'Issue'}</Button>
        </DialogActions>
      </Dialog>

      {/* resolve query */}
      <Dialog open={!!resolving} onClose={() => setResolving(null)} maxWidth="sm" fullWidth>
        <DialogTitle>Resolve NACTVET query</DialogTitle>
        <DialogContent>
          <Typography sx={{ mb: 1 }}><strong>{resolving?.applicantName}</strong> · {resolving?.referenceNo}</Typography>
          <Alert severity="warning" sx={{ mb: 2 }}>{resolving?.reason}</Alert>
          <RemarkField field="admission.query-resolve" label="What was corrected (recorded with the resubmission; correct the record itself before resubmitting)" fullWidth multiline minRows={2} value={remarks}
            onChange={(e) => setRemarks(e.target.value)} inputProps={{ maxLength: 300 }} helperText={`${remarks.length}/300`} autoFocus />
          <ErrorAlert error={resolve.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setResolving(null)}>Cancel</Button>
          <Button variant="contained" disabled={!remarks.trim() || resolve.isPending} onClick={() => resolve.mutate()}>Mark resolved</Button>
        </DialogActions>
      </Dialog>
    </Container>
  );
}

function Stat({ label, value, hint, tone }: { label: string; value: number | string; hint?: string; tone?: 'success' | 'warning' }) {
  return (
    // b184: eight small tiles in one row on a wide screen
    <Grid size={{ xs: 6, sm: 3, lg: 1.5 }}>
      <Card sx={{ height: '100%' }}>
        <CardContent sx={{ px: 1.5, py: 1, '&:last-child': { pb: 1 } }}>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{label}</Typography>
          <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 22, lineHeight: 1.3, color: tone ? `${tone}.main` : undefined }}>{value}</Typography>
          {hint && <Typography variant="caption" color="text.secondary" title={hint} sx={{ display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden', lineHeight: 1.35 }}>{hint}</Typography>}
        </CardContent>
      </Card>
    </Grid>
  );
}

function Section({ title, intro, empty, emptyText, children }: { title?: string; intro?: string; empty?: boolean; emptyText?: string; children: ReactNode }) {
  return (
    <Card>
      <CardContent>
        {title && <Typography variant="h6" sx={{ mb: 1 }}>{title}</Typography>}
        {intro && !empty && <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>{intro}</Typography>}
        {empty ? <Typography color="text.secondary">{emptyText}</Typography> : <TableContainer>{children}</TableContainer>}
      </CardContent>
    </Card>
  );
}

const INTAKE_REF = /^(\d{4})\/([A-Z]+)$/;

/** Whether a batch's reference is the NACTVET application year and intake of its feedback (API batches since uploads by programme). */
function isIntakeRef(ref?: string): boolean {
  return INTAKE_REF.test(ref ?? '');
}

/** "2026/SEPTEMBER" (the NACTVET feedback a batch's outcomes come from) as "September 2026". */
function intakeLabel(ref?: string): string {
  const m = INTAKE_REF.exec(ref ?? '');
  if (!m) return ref ?? '';
  return `${m[2].charAt(0)}${m[2].slice(1).toLowerCase()} ${m[1]}`;
}

/** b170: ready first, then those to fix, then those not eligible, then those NACTVET has already verified. */
function readyOrder(issues: string[]): number {
  if (issues.length === 0) return 0;
  if (issues.some((i) => i.startsWith('Already verified by NACTVET'))) return 3;
  if (issues.some((i) => i.startsWith('Not eligible'))) return 2;
  return 1;
}
