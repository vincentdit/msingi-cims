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
