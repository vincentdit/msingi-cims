// Part of the VerificationPage pages (split from VerificationPage.tsx in b419, review R-10).
import { Waiting } from '../../../components/Progress';
import DownloadIcon from '@mui/icons-material/Download';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, LinearProgress, MenuItem, Radio, RadioGroup, Stack, Table, TableCell, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { BalanceResult, useBalanceCheck } from '../NactvetUploadKey';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useState, type ReactNode } from 'react';
import { api, download, formatDate, uploadForm } from '../../../api/client';
import type { VerificationApplicantRow } from '../../../api/types';
import { ErrorAlert, Loading, humanise, statusColour } from '../../../components/common';
import { IndexNo } from '../../../components/IndexNo';
import { staff } from './shared';

// b385: how the applicant gave the office their answer
const ANSWERED_HOW: Record<string, string> = { PHONE: 'by phone', VISIT: 'in person at the office', LETTER: 'by letter', EMAIL: 'by email', OTHER: 'another way' };

type Column = 'ref' | 'name' | 'phone' | 'programme' | 'index' | 'reason' | 'verification' | 'expires' | 'status' | 'letter';

export function ApplicantTable({ rows, columns, action, actionInColumn }: {
  rows: VerificationApplicantRow[]; columns: Column[]; action?: (r: VerificationApplicantRow) => ReactNode; actionInColumn?: Column;
}) {
  const head: Record<Column, string> = {
    ref: 'Reference', name: 'Applicant', phone: 'Phone', programme: 'Programme', index: 'CSEE index / year', reason: 'NACTVET reason',
    verification: 'Verification no.', expires: 'Accept by', status: 'Status', letter: 'Admission letter',
  };
  const cell = (r: VerificationApplicantRow, c: Column): ReactNode => {
    switch (c) {
      case 'ref': return r.referenceNo;
      case 'name': return r.applicantName;
      case 'phone': return r.phone;
      case 'programme': return r.programmeName;
      case 'index': return <IndexNo value={r.indexNumber} />;
      case 'reason': return r.reason;
      case 'verification':
        return <>{r.verificationNo}{r.multipleAdmission && <Tooltip title="Also admitted by another institution: must confirm with NACTVET's code"><Chip size="small" sx={{ ml: 1 }} label="Multiple" color="info" variant="outlined" /></Tooltip>}</>;
      case 'expires':
        return r.status === 'OFFERED'
          ? <Typography variant="body2" color={r.offerExpired ? 'error' : undefined}>{formatDate(r.offerExpiresAt)}{r.offerExpired && ' (expired)'}</Typography>
          : r.offerRespondedAt ? <Typography variant="body2" color="text.secondary">Answered {formatDate(r.offerRespondedAt)}</Typography> : '—';
      case 'letter':
        return r.letterNo
          ? <><Typography variant="body2">{r.letterNo}{r.letterEdition && r.letterEdition > 1 ? ` (ed. ${r.letterEdition})` : ''}</Typography><Typography variant="caption" color="text.secondary">Issued {formatDate(r.letterIssuedAt)}</Typography></>
          : r.status === 'ACCEPTED' ? <Chip size="small" color="warning" variant="outlined" label="Not issued" /> : '—';
      case 'status':
        return <>
          <Chip size="small" color={statusColour(r.status)} label={humanise(r.status)} />
          {r.provisionallyAcceptedAt && ['SELECTED', 'PENDING_VERIFICATION', 'QUERIED', 'NACTVET_REJECTED'].includes(r.status) && (
            <Tooltip title={`Accepted the place on ${formatDate(r.provisionallyAcceptedAt)} while NACTVET verified, and may have paid fees.${['QUERIED', 'NACTVET_REJECTED'].includes(r.status) ? ' Correct and resubmit, or decide with Registry.' : ''}`}>
              <Chip size="small" sx={{ ml: 0.5 }} variant="outlined" color={['QUERIED', 'NACTVET_REJECTED'].includes(r.status) ? 'error' : 'success'} label="Accepted provisionally" />
            </Tooltip>
          )}
          {r.declineReason && <Typography variant="caption" display="block" color="text.secondary">{r.declineReason}</Typography>}
          {r.answeredByName && (
            <Tooltip title={r.answeredNote ?? ''}>
              <Typography variant="caption" display="block" color="text.secondary">
                {`Recorded by ${r.answeredByName}, ${ANSWERED_HOW[r.answeredHow ?? 'OTHER']}`}
              </Typography>
            </Tooltip>
          )}
        </>;
    }
  };
  return (
    <Table size="small">
      <TableHead><TableRow>{columns.map((c) => <TableCell key={c}>{head[c]}</TableCell>)}{action && !actionInColumn && <TableCell />}</TableRow></TableHead>
      <TableBody>
        {rows.map((r) => (
          <TableRow key={r.applicationId}>
            {columns.map((c) => <TableCell key={c}>{cell(r, c)}{action && actionInColumn === c && action(r)}</TableCell>)}
            {action && !actionInColumn && <TableCell align="right">{action(r)}</TableCell>}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

interface Contacts {
  applicantName: string; email?: string | null; address?: string | null; region?: string | null; district?: string | null;
  nextOfKinName?: string | null; nextOfKinAddress?: string | null; nextOfKinEmail?: string | null; nextOfKinPhone?: string | null;
  nextOfKinRegion?: string | null; nextOfKinRelation?: string | null;
}

const CONTACT_FIELDS: { key: keyof Omit<Contacts, 'applicantName'>; label: string; type?: string }[] = [
  { key: 'email', label: 'Email', type: 'email' }, { key: 'address', label: 'Address (e.g. P.O. Box 123)' },
  { key: 'region', label: 'Region' }, { key: 'district', label: 'District' },
  { key: 'nextOfKinName', label: "Next of kin's name" }, { key: 'nextOfKinRelation', label: 'Relationship' },
  { key: 'nextOfKinPhone', label: "Next of kin's phone" }, { key: 'nextOfKinEmail', label: "Next of kin's email (optional)", type: 'email' },
  { key: 'nextOfKinAddress', label: "Next of kin's address" }, { key: 'nextOfKinRegion', label: "Next of kin's region" },
];

const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

const RELATIONS = ['Father', 'Mother', 'Guardian', 'Spouse', 'Brother', 'Sister', 'Uncle', 'Aunt', 'Grandfather', 'Grandmother', 'Son', 'Daughter', 'Relative', 'Other'];

/** b151: the office completes the contacts and next of kin NACTVET's upload requires, from the applicant's form or a call. */
export function ContactsDialog({ applicationId, onClose, onSaved }: { applicationId: number; onClose: () => void; onSaved: (name: string) => void }) {
  const path = `/api/admission/applications/${applicationId}/nactvet-contacts`;
  const q = useQuery({ queryKey: ['staff', 'nactvet-contacts', applicationId], queryFn: () => api<Contacts>(path, staff) });
  const [v, setV] = useState<Partial<Contacts>>({});
  const value = (k: keyof Contacts) => (v[k] ?? q.data?.[k] ?? '') as string;
  const save = useMutation({ mutationFn: () => api<Contacts>(path, { ...staff, method: 'PUT', body: v }), onSuccess: (c) => onSaved(c.applicantName) });
  // b153: say at the field when an email box holds something else (a name typed in, or brought in by an import)
  const badEmail = (k: keyof Contacts) => (k === 'email' || k === 'nextOfKinEmail') && !!value(k).trim() && !EMAIL.test(value(k).trim());
  const sendingBad = (['email', 'nextOfKinEmail'] as const).some((k) => v[k] !== undefined && badEmail(k));
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{`Contacts for NACTVET${q.data ? `: ${q.data.applicantName}` : ''}`}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          NACTVET refuses an upload (405 &quot;Check mandatory field&quot;) unless the applicant&apos;s email, address and next of kin are given (the next of kin&apos;s email is optional). Fill in what is missing from the applicant&apos;s form, or call the applicant.
        </Typography>
        <ErrorAlert error={q.error ?? save.error} />
        {q.isLoading ? <Loading /> : (
          <Grid container spacing={1.5}>
            {CONTACT_FIELDS.map((f) => (
              <Grid key={f.key} size={{ xs: 12, sm: 6 }}>
                {f.key === 'nextOfKinRelation' ? (
                  <TextField select fullWidth size="small" label={f.label} value={value(f.key)} error={!value(f.key)}
                    onChange={(e) => setV({ ...v, [f.key]: e.target.value })}>
                    {RELATIONS.map((r) => <MenuItem key={r} value={r}>{r}</MenuItem>)}
                  </TextField>
                ) : (
                  <TextField fullWidth size="small" type={f.type === 'email' ? 'text' : f.type} label={f.label} value={value(f.key)}
                    error={(!value(f.key) && f.key !== 'nextOfKinEmail') || badEmail(f.key)}
                    helperText={badEmail(f.key) ? 'Not an email address. Enter one like name@example.com.' : f.key === 'nextOfKinEmail' ? 'Optional' : !value(f.key) ? 'Needed by NACTVET' : undefined}
                    onChange={(e) => setV({ ...v, [f.key]: e.target.value })} />
                )}
              </Grid>
            ))}
          </Grid>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !Object.keys(v).length || sendingBad} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

interface ContactsImport {
  rows: number; updated: number; unchanged: number; nowReady: number; stillMissing: number;
  problems: { rowNo: number; referenceNo?: string | null; applicantName?: string | null; problem: string }[];
}

/**
 * b157: the contacts NACTVET needs for all applicants at once: download a coloured workbook (empty cells NACTVET needs in red),
 * fill in the gaps, load it back. Rows with a wrong value are listed and left as they were.
 */
export function ContactsWorkbook({ windowId, missing, onLoaded }: { windowId: string; missing: number; onLoaded: () => void }) {
  const [error, setError] = useState<unknown>(null);
  const [result, setResult] = useState<ContactsImport | null>(null);
  const load = useMutation({
    mutationFn: (f: File) => { const form = new FormData(); form.append('file', f); return uploadForm<ContactsImport>(`/api/admission/windows/${windowId}/nactvet-contacts`, 'staff', form, 'POST'); },
    onSuccess: (r) => { setResult(r); onLoaded(); },
  });
  const get = (all: boolean) => {
    setError(null);
    download(`/api/admission/windows/${windowId}/nactvet-contacts.xlsx${all ? '?all=true' : ''}`, 'staff', all ? 'nactvet-contacts-all.xlsx' : 'nactvet-contacts-to-fill.xlsx').catch(setError);
  };
  return (
    <Card variant="outlined" sx={{ mb: 2, borderColor: missing ? 'warning.main' : undefined }}>
      <CardContent>
        <Typography fontWeight={700}>{missing ? `${missing} applicant(s) miss contacts NACTVET needs` : 'Contacts for NACTVET'}</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Fill them in for everyone at once: download the workbook (the empty cells NACTVET needs are red, and turn white once filled), complete it, and load it back. CIMS saves each row by its application reference.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
          <Button variant="contained" startIcon={<DownloadIcon />} onClick={() => get(false)} disabled={!missing}>Download workbook to fill</Button>
          <Button variant="outlined" component="label" startIcon={<UploadFileIcon />} disabled={load.isPending}>
            Load filled workbook
            <input hidden type="file" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
              onChange={(e) => { const f = e.target.files?.[0]; e.target.value = ''; if (f) { setResult(null); load.mutate(f); } }} />
          </Button>
          <Button size="small" onClick={() => get(true)}>All applicants waiting</Button>
        </Stack>
        {load.isPending && <LinearProgress sx={{ mt: 1.5 }} />}
        <ErrorAlert error={error ?? load.error} />
        {result && (
          <Alert severity={result.problems.length ? 'warning' : 'success'} sx={{ mt: 1.5 }} onClose={() => setResult(null)}>
            {`${result.rows} row(s) read: ${result.updated} updated, ${result.unchanged} unchanged. ${result.nowReady} now have all NACTVET needs`
              + `${result.stillMissing ? `, ${result.stillMissing} still miss something` : ''}.`}
            {result.problems.length > 0 && (
              <>
                <Typography variant="body2" sx={{ mt: 1, fontWeight: 600 }}>{`Not saved (${result.problems.length}): correct these rows and load the workbook again.`}</Typography>
                <Box component="ul" sx={{ m: 0, pl: 2.5, maxHeight: 240, overflowY: 'auto' }}>
                  {result.problems.map((p) => (
                    <li key={`${p.rowNo}-${p.referenceNo}`}><Typography variant="body2">{`Row ${p.rowNo}${p.referenceNo ? ` (${p.referenceNo}${p.applicantName ? `, ${p.applicantName}` : ''})` : ''}: ${p.problem}`}</Typography></li>
                  ))}
                </Box>
              </>
            )}
          </Alert>
        )}
      </CardContent>
    </Card>
  );
}

/** b163: what is left of the verification fee paid under the payment reference, as NACTVET says. */
export function PaymentBalance({ reference, sending }: { reference: string; sending: number }) {
  const check = useBalanceCheck(reference);
  useEffect(() => { check.reset(); }, [reference]); // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <Box sx={{ ml: 4, mb: 2 }}>
      <Button size="small" variant="outlined" disabled={!reference || check.isPending} onClick={() => check.mutate()}>
        {check.isPending ? 'Asking NACTVET…' : 'Check balance at NACTVET'}
      </Button>
      <Waiting active={check.isPending} message="Asking NACTVET for the balance" expected={10} />
      <ErrorAlert error={check.error} />
      {check.data && <BalanceResult b={check.data} sending={sending} />}
    </Box>
  );
}

type SubmitProgressInfo = { active: boolean; sent: number; total: number; percent: number; part: number; parts: number; programme: string | null; startedAt: string | null };

/** b169: how far the upload to NACTVET has got, in per cent, while CIMS sends one programme (in parts of up to 20) after another. */
export function SubmitProgressBar({ windowId, total }: { windowId: string; total: number }) {
  const p = useQuery({
    queryKey: ['nactvet-submit-progress', windowId],
    queryFn: () => api<SubmitProgressInfo>(`/api/admission/windows/${windowId}/nactvet-submit-progress`, staff),
    refetchInterval: 1000,
  });
  const d = p.data;
  const percent = d?.active ? d.percent : 0;
  return (
    <Box sx={{ mt: 2, mb: 1 }} aria-live="polite">
      <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 0.5 }}>
        <Typography variant="subtitle2">Sending to NACTVET… {percent}%</Typography>
        <Typography variant="body2" color="text.secondary">
          {d?.active ? `${d.sent} of ${d.total} applicant(s) sent · part ${d.part} of ${d.parts}` : `Preparing ${total} applicant(s)…`}
        </Typography>
      </Stack>
      <LinearProgress variant={d?.active ? 'determinate' : 'indeterminate'} value={percent} sx={{ height: 8, borderRadius: 4 }} />
      {d?.active && d.programme && <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>Now: {d.programme}</Typography>}
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5 }}>Keep this page open until it finishes.</Typography>
    </Box>
  );
}

/**
 * b385: the admissions office records the applicant's answer to the offer for them (given by phone, in person, by letter or email):
 * an acceptance works as in the portal (letter, fees, hand-over to Registry); NACTVET's confirmation code is still needed for an
 * applicant admitted by more than one institution, and the applicant is told by SMS that the office recorded it.
 */
export function AnswerForApplicantDialog({ row, onClose, onDone }: { row: VerificationApplicantRow; onClose: () => void; onDone: (message: string) => void }) {
  const [answer, setAnswer] = useState<'accept' | 'decline'>('accept');
  const [how, setHow] = useState('PHONE');
  const [note, setNote] = useState('');
  const [code, setCode] = useState('');
  const [reason, setReason] = useState('');
  const m = useMutation({
    mutationFn: () => api(`/api/admission/applications/${row.applicationId}/offer/${answer === 'accept' ? 'accept-for-applicant' : 'decline-for-applicant'}`, {
      ...staff, method: 'POST',
      body: answer === 'accept' ? { how, note: note.trim(), confirmationCode: code.trim() || undefined } : { how, note: note.trim(), reason: reason.trim() || undefined },
    }),
    onSuccess: () => onDone(answer === 'accept'
      ? `${row.applicantName}'s acceptance is recorded. The admission letter is issued, the first-year fees are billed and ${row.applicantName.split(' ')[0]} is told by SMS.`
      : `${row.applicantName} declined the place; the decline is recorded and the place is free for the next selection round.`),
  });
  const needsCode = answer === 'accept' && row.multipleAdmission;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Record the applicant&apos;s answer</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>
          {row.applicantName} ({row.referenceNo}) · {row.programmeName}. Use this when the applicant answered the office directly. They are told by SMS that the office recorded their answer.
        </Typography>
        <RadioGroup row value={answer} onChange={(e) => setAnswer(e.target.value as 'accept' | 'decline')} sx={{ mb: 1 }}>
          <FormControlLabel value="accept" control={<Radio />} label="Accepts the place" />
          <FormControlLabel value="decline" control={<Radio />} label="Declines the place" />
        </RadioGroup>
        <Stack spacing={2}>
          <TextField select size="small" label="How the applicant answered" value={how} onChange={(e) => setHow(e.target.value)}>
            {Object.entries(ANSWERED_HOW).map(([k, v]) => <MenuItem key={k} value={k}>{v.charAt(0).toUpperCase() + v.slice(1)}</MenuItem>)}
          </TextField>
          <TextField size="small" label="Note" required multiline minRows={2} value={note} onChange={(e) => setNote(e.target.value)} inputProps={{ maxLength: 500 }}
            helperText="For the record: when, and how you know it was the applicant (e.g. called on 16 Dec from the number on the application)." />
          {needsCode && (
            <TextField size="small" label="NACTVET confirmation code" required value={code} onChange={(e) => setCode(e.target.value)} inputProps={{ maxLength: 40 }}
              helperText="Admitted by more than one institution: ask the applicant to read out the code NACTVET sent them by SMS. It is checked with NACTVET." />
          )}
          {answer === 'decline' && (
            <TextField size="small" label="Reason (optional)" value={reason} onChange={(e) => setReason(e.target.value)} inputProps={{ maxLength: 300 }}
              helperText="E.g. joined another college." />
          )}
        </Stack>
        <Box sx={{ mt: 2 }}><ErrorAlert error={m.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={answer === 'decline' ? 'warning' : 'primary'} disabled={!note.trim() || (needsCode && !code.trim()) || m.isPending}
          onClick={() => m.mutate()}>{answer === 'accept' ? 'Record acceptance' : 'Record decline'}</Button>
      </DialogActions>
    </Dialog>
  );
}

/** b385: more days to answer the offer; a lapsed offer opens again. The applicant is told the new date by SMS. */
export function ExtendOfferDialog({ row, onClose, onDone }: { row: VerificationApplicantRow; onClose: () => void; onDone: (message: string) => void }) {
  const [days, setDays] = useState(7);
  const [reason, setReason] = useState('');
  const lapsed = row.status === 'OFFER_LAPSED' || row.offerExpired;
  const m = useMutation({
    mutationFn: () => api(`/api/admission/applications/${row.applicationId}/offer/extend`, { ...staff, method: 'POST', body: { days, reason: reason.trim() } }),
    onSuccess: () => onDone(`${row.applicantName} has ${days} more day(s) to answer the offer, and is told the new date by SMS.`),
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{lapsed ? 'Open the offer again' : 'Extend the offer'}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>
          {row.applicantName} ({row.referenceNo}){lapsed ? '. The offer lapsed and its place was released: make sure the programme still has a place before opening it again.' : `. Now open until ${formatDate(row.offerExpiresAt)}.`}
        </Typography>
        <Stack spacing={2}>
          <TextField size="small" type="number" label="More days" value={days} onChange={(e) => setDays(Math.max(1, Math.min(60, Number(e.target.value) || 1)))}
            inputProps={{ min: 1, max: 60 }} helperText={lapsed ? 'Counted from today' : 'Added to the current deadline'} />
          <TextField size="small" label="Reason" required value={reason} onChange={(e) => setReason(e.target.value)} inputProps={{ maxLength: 300 }}
            helperText="Kept in the audit trail (e.g. was in hospital and could not answer)." />
        </Stack>
        <Box sx={{ mt: 2 }}><ErrorAlert error={m.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!reason.trim() || m.isPending} onClick={() => m.mutate()}>{lapsed ? 'Open again' : 'Extend'}</Button>
      </DialogActions>
    </Dialog>
  );
}
