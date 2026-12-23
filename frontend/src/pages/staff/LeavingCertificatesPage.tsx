import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import {
  Alert, Button, Card, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import DownloadIcon from '@mui/icons-material/Download';
import { api, download, formatDate } from '../../api/client';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';

// b461: the school leaving certificate of a pupil who finished or left the school: numbered, signed and verifiable
const staff = { realm: 'staff' as const };
interface Leaver { studentId: number; registrationNo: string; name: string; status: string; className: string; leftOn?: string; certificateId?: number; certificateNo?: string }
interface Certificate { id: number; certificateNo: string }
const CONDUCT: [string, string][] = [['EXCELLENT', 'Excellent'], ['VERY_GOOD', 'Very good'], ['GOOD', 'Good'], ['FAIR', 'Fair'], ['POOR', 'Poor']];
const REASON: [string, string][] = [['COMPLETED', 'Completed the school'], ['TRANSFER', 'Transferred to another school'], ['WITHDRAWN', 'Withdrawn']];
const STATUS: Record<string, string> = { COMPLETED: 'Finished', GRADUATED: 'Finished', WITHDRAWN: 'Left' };

export default function LeavingCertificatesPage() {
  const { user } = useSession();
  const canRevoke = (user('staff')?.roles ?? []).some((r) => r === 'INSTITUTION_ADMIN' || r === 'PRINCIPAL');
  const q = useQuery({ queryKey: ['school', 'leavers'], queryFn: () => api<Leaver[]>('/api/school/leaving', staff) });
  const [issuing, setIssuing] = useState<Leaver | null>(null);
  const [revoking, setRevoking] = useState<Leaver | null>(null);
  const pdf = (l: Leaver) => download(`/api/school/leaving/certificates/${l.certificateId}/pdf`, 'staff', `leaving-certificate-${l.registrationNo}.pdf`);
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Leaving certificates" subtitle="Pupils who finished the school (the top class leaves at Year-end promotion) or left it. Each gets one leaving certificate, numbered, signed by the Head Teacher and verifiable by its code. A certificate issued in error is revoked, then issued again." />
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {q.data && !q.data.length && <Alert severity="info">No pupil has finished or left the school yet. The top class leaves at Year-end promotion; a pupil who leaves during the year is recorded with a status change (withdrawal).</Alert>}
      {!!q.data?.length && (
        <TableContainer component={Card}>
          <Table size="small">
            <TableHead><TableRow><TableCell>Pupil</TableCell><TableCell>Last class</TableCell><TableCell>Left</TableCell><TableCell>Certificate</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {q.data.map((l) => (
                <TableRow key={l.studentId}>
                  <TableCell><Typography fontWeight={600}>{l.name}</Typography><Typography variant="caption" color="text.secondary">{l.registrationNo}</Typography></TableCell>
                  <TableCell>{l.className}</TableCell>
                  <TableCell><Chip size="small" label={STATUS[l.status] ?? l.status} />{l.leftOn && <Typography variant="caption" display="block">{formatDate(l.leftOn)}</Typography>}</TableCell>
                  <TableCell>{l.certificateNo ?? <Typography variant="body2" color="text.secondary">Not issued</Typography>}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    {l.certificateId ? <>
                      <Button size="small" startIcon={<DownloadIcon />} onClick={() => pdf(l)}>PDF</Button>
                      {canRevoke && <Button size="small" color="error" onClick={() => setRevoking(l)}>Revoke</Button>}
                    </> : <Button size="small" variant="outlined" onClick={() => setIssuing(l)}>Issue</Button>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {issuing && <IssueDialog leaver={issuing} onClose={() => setIssuing(null)} />}
      {revoking && <RevokeDialog leaver={revoking} onClose={() => setRevoking(null)} />}
    </Container>
  );
}

function IssueDialog({ leaver, onClose }: { leaver: Leaver; onClose: () => void }) {
  const qc = useQueryClient();
  const [conduct, setConduct] = useState('GOOD');
  const [reason, setReason] = useState(leaver.status === 'WITHDRAWN' ? 'TRANSFER' : 'COMPLETED');
  const [leftOn, setLeftOn] = useState(leaver.leftOn ?? '');
  const [remarks, setRemarks] = useState('');
  const issue = useMutation({
    mutationFn: () => api<Certificate>(`/api/school/leaving/${leaver.studentId}`, { ...staff, method: 'POST', body: { conduct, reason, leftOn: leftOn || null, remarks } }),
    onSuccess: (c) => {
      qc.invalidateQueries({ queryKey: ['school', 'leavers'] });
      download(`/api/school/leaving/certificates/${c.id}/pdf`, 'staff', `leaving-certificate-${leaver.registrationNo}.pdf`);
      onClose();
    },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{`Leaving certificate for ${leaver.name}`}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField select label="Reason for leaving" value={reason} onChange={(e) => setReason(e.target.value)}>
            {REASON.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
          </TextField>
          <TextField type="date" label="Left the school on" value={leftOn} onChange={(e) => setLeftOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
            helperText="Empty: the day of the year-end promotion, or today" />
          <TextField select label="Conduct" value={conduct} onChange={(e) => setConduct(e.target.value)}>
            {CONDUCT.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
          </TextField>
          <TextField label="Remarks" multiline minRows={2} value={remarks} onChange={(e) => setRemarks(e.target.value)} slotProps={{ htmlInput: { maxLength: 400 } }} />
          <ErrorAlert error={issue.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={issue.isPending} onClick={() => issue.mutate()}>Issue and download</Button>
      </DialogActions>
    </Dialog>
  );
}

function RevokeDialog({ leaver, onClose }: { leaver: Leaver; onClose: () => void }) {
  const qc = useQueryClient();
  const [reason, setReason] = useState('');
  const revoke = useMutation({
    mutationFn: () => api(`/api/school/leaving/certificates/${leaver.certificateId}/revoke`, { ...staff, method: 'POST', body: { reason } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['school', 'leavers'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Revoke {leaver.certificateNo}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Its code will answer &quot;revoked&quot; on the verification page. You can then issue a new certificate.</Typography>
        <TextField label="Reason" fullWidth value={reason} onChange={(e) => setReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 300 } }} />
        <ErrorAlert error={revoke.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button color="error" variant="contained" disabled={!reason.trim() || revoke.isPending} onClick={() => revoke.mutate()}>Revoke</Button>
      </DialogActions>
    </Dialog>
  );
}
