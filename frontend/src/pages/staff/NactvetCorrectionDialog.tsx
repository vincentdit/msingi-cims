import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';

const staff = { realm: 'staff' as const };

interface Sent { id: number; paymentReference?: string; reasonBefore?: string; note?: string; ok: boolean; answer?: string; sentByName: string; sentAt: string }
interface Draft {
  applicationId: number; referenceNo: string; applicantName: string; status: string; reason?: string; programme?: string; programmeId?: string;
  paymentReference?: string; issues: string[]; sent: Sent[];
}
const STATUS: Record<string, string> = {
  SELECTED: 'Waiting to be submitted', PENDING_VERIFICATION: 'Waiting for NACTVET', QUERIED: 'Queried by NACTVET', NACTVET_REJECTED: 'Not verified by NACTVET',
};

/**
 * b267: after NACTVET's feedback (not verified, not eligible, queried), the applicant's particulars as corrected in CIMS go to NACTVET's
 * error correction, in the upload's form, under the payment reference they were first paid with. NACTVET's answer is kept.
 */
export default function NactvetCorrectionDialog({ applicationId, onClose, onEditParticulars }: {
  applicationId: number; onClose: () => void; onEditParticulars?: () => void;
}) {
  const qc = useQueryClient();
  const path = `/api/admission/applications/${applicationId}/nactvet-correction`;
  const q = useQuery({ queryKey: ['staff', 'nactvet-correction', applicationId], queryFn: () => api<Draft>(path, staff) });
  const [payment, setPayment] = useState('');
  const [note, setNote] = useState('');
  useEffect(() => { if (q.data && !payment) setPayment(q.data.paymentReference ?? ''); }, [q.data]); // eslint-disable-line react-hooks/exhaustive-deps
  const send = useMutation({
    mutationFn: () => api<Draft>(path, { ...staff, method: 'POST', body: { paymentReference: payment.trim() || null, note: note.trim() || null } }),
    onSuccess: (d) => {
      qc.setQueryData(['staff', 'nactvet-correction', applicationId], d);
      setNote('');
      qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] });
      qc.invalidateQueries({ queryKey: ['staff', 'verification'] });
    },
  });
  const d = q.data;
  const last = send.isSuccess ? d?.sent[0] : undefined;
  // b273: the request this correction sends, to check it or try it in Postman (the college's key left out)
  const [showPayload, setShowPayload] = useState(false);
  const [copied, setCopied] = useState(false);
  const payload = useQuery({
    queryKey: ['staff', 'nactvet-correction', applicationId, 'payload', payment], enabled: showPayload,
    queryFn: () => api<{ url: string; body: unknown }>(`${path}/payload${payment.trim() ? `?paymentReference=${encodeURIComponent(payment.trim())}` : ''}`, staff),
  });
  const payloadText = payload.data ? JSON.stringify(payload.data.body, null, 2) : '';
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Send a correction to NACTVET</DialogTitle>
      <DialogContent>
        {(q.isLoading || send.isPending) && <LinearProgress sx={{ mb: 2 }} />}
        <ErrorAlert error={q.error ?? send.error} />
        {d && (
          <Stack spacing={2}>
            <Box>
              <Typography fontWeight={700}>{d.applicantName}</Typography>
              <Typography variant="body2" color="text.secondary">{[d.referenceNo, d.programme, STATUS[d.status] ?? d.status].filter(Boolean).join(' · ')}</Typography>
            </Box>
            {d.reason && <Alert severity="warning"><b>NACTVET said:</b> {d.reason}</Alert>}
            <Typography variant="body2" color="text.secondary">
              Correct the applicant's record in CIMS first (names, date of birth, Form Four or other results, contacts). The particulars go to
              NACTVET as CIMS has them now, in the same form as the upload, and NACTVET looks at the applicant again.
            </Typography>
            {onEditParticulars && <Box><Button size="small" variant="outlined" onClick={onEditParticulars}>Edit particulars and contacts</Button></Box>}
            {d.issues.length > 0 && (
              <Alert severity="error">
                <Typography variant="body2" fontWeight={600}>Correct these before sending</Typography>
                {d.issues.map((i) => <Typography key={i} variant="body2">• {i}</Typography>)}
              </Alert>
            )}
            <TextField size="small" label="Payment reference" value={payment} onChange={(e) => setPayment(e.target.value)}
              helperText={d.paymentReference ? 'The reference the applicant was first submitted under' : 'NACTVET needs the payment reference of the verification fee'}
              slotProps={{ htmlInput: { maxLength: 40 } }} />
            <TextField size="small" label="What was corrected" value={note} onChange={(e) => setNote(e.target.value)} multiline minRows={2}
              placeholder="e.g. Form Four index number corrected to the NECTA certificate" slotProps={{ htmlInput: { maxLength: 500 } }} />
            <Box>
              <Button size="small" onClick={() => { setShowPayload(!showPayload); setCopied(false); }}>
                {showPayload ? 'Hide the request' : 'Show the request'}
              </Button>
              {showPayload && (
                <Box sx={{ mt: 1 }}>
                  <ErrorAlert error={payload.error} />
                  {payload.data && (
                    <>
                      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 0.5 }}>
                        <Typography variant="caption" sx={{ flexGrow: 1, overflowWrap: 'anywhere' }}>POST {payload.data.url}</Typography>
                        <Button size="small" onClick={() => { navigator.clipboard?.writeText(payloadText).then(() => setCopied(true)).catch(() => setCopied(false)); }}>
                          {copied ? 'Copied' : 'Copy'}
                        </Button>
                      </Stack>
                      <Box component="pre" sx={{ m: 0, p: 1.5, maxHeight: 280, overflow: 'auto', fontSize: 12, bgcolor: 'action.hover', borderRadius: 1 }}>{payloadText}</Box>
                      <Typography variant="caption" color="text.secondary">
                        The college&apos;s upload key is left out: CIMS puts it in &quot;authorization&quot; when it sends. Paste it there yourself to try this in Postman.
                      </Typography>
                    </>
                  )}
                </Box>
              )}
            </Box>
            {last && (
              <Alert severity={last.ok ? 'success' : 'error'}>
                {last.ok ? 'NACTVET took the correction: ' : 'NACTVET did not take the correction: '}{last.answer}
              </Alert>
            )}
            {d.sent.length > 0 && (
              <Box>
                <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Corrections sent</Typography>
                {d.sent.map((x) => (
                  <Box key={x.id} sx={{ py: 0.75, borderTop: 1, borderColor: 'divider' }}>
                    <Stack direction="row" spacing={1} alignItems="center">
                      <Chip size="small" color={x.ok ? 'success' : 'error'} label={x.ok ? 'Taken' : 'Not taken'} />
                      <Typography variant="caption" color="text.secondary">{x.sentByName} · {formatDateTime(x.sentAt)}{x.paymentReference ? ` · ${x.paymentReference}` : ''}</Typography>
                    </Stack>
                    {x.note && <Typography variant="body2" sx={{ mt: 0.5 }}>{x.note}</Typography>}
                    {x.answer && <Typography variant="caption" color={x.ok ? 'text.secondary' : 'error'} display="block" sx={{ overflowWrap: 'anywhere' }}>NACTVET: {x.answer}</Typography>}
                  </Box>
                ))}
              </Box>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={!d || d.issues.length > 0 || !payment.trim() || send.isPending} onClick={() => send.mutate()}>
          Send correction
        </Button>
      </DialogActions>
    </Dialog>
  );
}

interface Candidate { applicationId: number; referenceNo: string; applicantName: string; reason?: string; paymentReference?: string; issues: string[] }
interface Outcome { c: Candidate; ok: boolean; answer: string }

/**
 * b268: sends the corrections of everyone of a year and intake whom NACTVET did not verify or found not eligible, one applicant
 * after another (each gets NACTVET's own answer), under the payment reference each was first submitted with. Those with something
 * missing are listed and left out; those corrected since NACTVET's latest decision are not sent again.
 */
export function BulkCorrectionDialog({ year, intake, onClose }: { year?: string; intake?: string; onClose: () => void }) {
  const qc = useQueryClient();
  const p = new URLSearchParams();
  if (year) p.set('year', year);
  if (intake) p.set('intake', intake);
  const q = useQuery({ queryKey: ['staff', 'nactvet-correction-candidates', p.toString()], queryFn: () => api<Candidate[]>(`/api/admission/nactvet-corrections/candidates?${p}`, staff) });
  const [note, setNote] = useState('');
  const [running, setRunning] = useState(false);
  const [stopping, setStopping] = useState(false);
  const [done, setDone] = useState<Outcome[]>([]);
  const stopRef = useState({ stop: false })[0];
  const all = q.data ?? [];
  const ready = all.filter((c) => !c.issues.length);
  const blocked = all.filter((c) => c.issues.length);
  const start = async () => {
    setRunning(true); setDone([]); stopRef.stop = false;
    for (const c of ready) {
      if (stopRef.stop) break;
      try {
        const d = await api<Draft>(`/api/admission/applications/${c.applicationId}/nactvet-correction`,
          { ...staff, method: 'POST', body: { paymentReference: null, note: note.trim() || null } });
        const s = d.sent[0];
        setDone((x) => [...x, { c, ok: !!s?.ok, answer: s?.answer ?? '' }]);
      } catch (e) {
        setDone((x) => [...x, { c, ok: false, answer: e instanceof Error ? e.message : String(e) }]);
      }
    }
    setRunning(false); setStopping(false);
    qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] });
    qc.invalidateQueries({ queryKey: ['staff', 'nactvet-correction-candidates'] });
  };
  const taken = done.filter((x) => x.ok).length;
  const failed = done.filter((x) => !x.ok);
  const scope = [year, intake === 'MARCH' ? 'March' : intake === 'SEPT' ? 'September' : intake].filter(Boolean).join(' · ') || 'all years and intakes';
  return (
    <Dialog open onClose={running ? undefined : onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Send corrections to NACTVET · {scope}</DialogTitle>
      <DialogContent>
        {q.isLoading && <LinearProgress sx={{ mb: 2 }} />}
        <ErrorAlert error={q.error} />
        {q.data && (
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              Everyone NACTVET did not verify or found not eligible, linked to an application here, and not corrected since NACTVET&apos;s latest
              decision. Each goes to NACTVET&apos;s error correction on its own, as CIMS has the record now, under the payment reference it was first
              submitted with, and NACTVET&apos;s answer is kept with it. Correct the records first: a correction sends what CIMS holds.
            </Typography>
            <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
              <Chip color="primary" label={`${ready.length} ready to send`} />
              {blocked.length > 0 && <Chip color="warning" variant="outlined" label={`${blocked.length} need something first`} />}
            </Stack>
            {!all.length && <Alert severity="info">Nobody to correct here: everyone is verified, already corrected, or not linked to an application in CIMS.</Alert>}
            {blocked.length > 0 && !running && !done.length && (
              <Box sx={{ maxHeight: 160, overflowY: 'auto', border: 1, borderColor: 'divider', borderRadius: 1, p: 1 }}>
                {blocked.slice(0, 50).map((c) => (
                  <Typography key={c.applicationId} variant="caption" display="block"><b>{c.referenceNo}</b> {c.applicantName}: {c.issues.join('; ')}</Typography>
                ))}
              </Box>
            )}
            {!done.length && !running && ready.length > 0 && (
              <TextField size="small" label="What was corrected (kept with each)" value={note} onChange={(e) => setNote(e.target.value)} multiline minRows={2}
                placeholder="e.g. Form Four index numbers checked against NECTA" slotProps={{ htmlInput: { maxLength: 500 } }} />
            )}
            {(running || done.length > 0) && (
              <Box>
                <LinearProgress variant="determinate" value={ready.length ? (100 * done.length) / ready.length : 100} sx={{ height: 6, borderRadius: 3 }} />
                <Typography variant="body2" sx={{ mt: 1 }}>
                  {done.length} of {ready.length} sent · <b>{taken}</b> taken by NACTVET{failed.length ? ` · ${failed.length} not taken` : ''}
                  {running && stopping ? ' · stopping after this one' : ''}
                </Typography>
              </Box>
            )}
            {failed.length > 0 && (
              <Box sx={{ maxHeight: 180, overflowY: 'auto' }}>
                {failed.map((x) => (
                  <Typography key={x.c.applicationId} variant="caption" color="error" display="block" sx={{ overflowWrap: 'anywhere' }}>
                    <b>{x.c.referenceNo}</b> {x.c.applicantName}: {x.answer}
                  </Typography>
                ))}
              </Box>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {running ? (
          <Button color="warning" disabled={stopping} onClick={() => { stopRef.stop = true; setStopping(true); }}>Stop</Button>
        ) : (
          <>
            <Button onClick={onClose}>Close</Button>
            {!done.length && (
              <Button variant="contained" disabled={!ready.length} onClick={() => { void start(); }}>
                Send {ready.length} correction{ready.length === 1 ? '' : 's'}
              </Button>
            )}
          </>
        )}
      </DialogActions>
    </Dialog>
  );
}
