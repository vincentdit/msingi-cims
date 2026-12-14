import {
  Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Tab, Table, TableBody,
  TableCell, TableHead, TableRow, Tabs, Tooltip, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useParams } from 'react-router-dom';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import { api, formatDateTime, privateImageUrl } from '../../api/client';
import type { AdmissionWindow, Qualification } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle, humanise, statusColour } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';
import { isTeacher, teacherDetails, teacherLabel } from '../../components/teacherQualifications';
import { RemarkField } from '../../components/RemarkField';
import { OtherAwardVerifyDialog } from './OtherAwardVerifyDialog';

const staff = { realm: 'staff' as const };
const DECIDE = ['INSTITUTION_ADMIN', 'ADMISSIONS_OFFICER'];

export interface QualificationCheck {
  qualification: Qualification; applicantId: number; applicantName: string; phone: string;
  applicationId?: number; referenceNo?: string; applicationStatus?: string;
  /** b343: who recorded another award and who signed it off */
  gradingScale?: 4 | 5; recordedByName?: string; recordedAt?: string; recordedByMe?: boolean; signedOffByName?: string; signedOffAt?: string;
}

export const CHECK_COLOUR = { PENDING: 'warning', RECORDED: 'info', VERIFIED: 'success', REJECTED: 'error' } as const;
export const CHECK_LABEL = { PENDING: 'Waiting for check', RECORDED: 'Waiting for sign-off', VERIFIED: 'Verified', REJECTED: 'Not accepted' } as const;

/** One line describing a qualification: type, level, award, number, institution, year. */
export function describe(q: Qualification) {
  if (isTeacher(q.type)) return { head: teacherLabel(q.type), rest: teacherDetails(q) };
  const head = q.type === 'OTHER' ? `${q.awardName} (${humanise(q.otherLevel ?? 'OTHER')})`
    : q.type === 'NTA' || q.type === 'NVA' ? `${q.type} Level ${q.awardLevel}${q.awardName ? ` · ${q.awardName}` : ''}` : `${q.type} · ${q.indexNumber}`;
  const rest = [q.indexNumber.startsWith('OTH-') || q.type === 'CSEE' || q.type === 'ACSEE' ? null : q.indexNumber, q.institution ?? q.centreName,
    q.country, q.examYear].filter(Boolean).join(' · ');
  return { head, rest };
}

/** Verify a declared qualification, or turn it down with the reason the applicant will see. */
export function CheckButtons({ q, onDone, check }: { q: Qualification; onDone: () => void; check?: QualificationCheck }) {
  const { user } = useSession();
  const can = !!user('staff')?.roles.some((r) => DECIDE.includes(r));
  const [rejecting, setRejecting] = useState(false);
  const [verifying, setVerifying] = useState(false);
  const [signing, setSigning] = useState(false);
  const [note, setNote] = useState('');
  const m = useMutation({
    mutationFn: (verified: boolean) => api(`/api/admission/qualifications/${q.id}/check`, { ...staff, method: 'POST', body: { verified, note: note.trim() || null } }),
    onSuccess: () => { setRejecting(false); setNote(''); onDone(); },
  });
  if (!can || q.source !== 'MANUAL') return null;
  return (
    <>
      <Stack direction="row" spacing={1}>
        {q.checkStatus === 'RECORDED' ? (
          !check ? <Chip size="small" color="info" label="Waiting for sign-off (Qualification checks)" />
          : check.recordedByMe
            ? <Tooltip title="You recorded this award: another officer signs it off"><span><Button size="small" variant="contained" disabled>Sign off</Button></span></Tooltip>
            : <Button size="small" variant="contained" color="success" onClick={() => setSigning(true)}>Sign off</Button>
        ) : q.checkStatus !== 'VERIFIED' && <Button size="small" variant="contained" color="success" disabled={m.isPending}
          onClick={() => (q.type === 'OTHER' ? setVerifying(true) : m.mutate(true))}>{q.type === 'OTHER' ? 'Record' : 'Verify'}</Button>}
        {q.checkStatus !== 'REJECTED' && <Button size="small" color="error" disabled={m.isPending} onClick={() => setRejecting(true)}>Not accepted</Button>}
      </Stack>
      <ErrorAlert error={m.error} />
      {verifying && <OtherAwardVerifyDialog q={q} onClose={() => setVerifying(false)} onDone={onDone} />}
      {signing && check && <SignOffDialog c={check} onClose={() => setSigning(false)} onDone={onDone} />}
      <Dialog open={rejecting} onClose={() => setRejecting(false)} fullWidth maxWidth="sm">
        <DialogTitle>Not accepted · {describe(q).head}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>The applicant sees this reason on their application and gets it by SMS. The qualification will not count for eligibility.</Typography>
          <RemarkField field="admission.qualification" autoFocus fullWidth multiline minRows={2} label="Reason" value={note} onChange={(e) => setNote(e.target.value)}
            placeholder="e.g. The certificate number does not match the awarding body's records" />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setRejecting(false)}>Back</Button>
          <Button variant="contained" color="error" disabled={!note.trim() || m.isPending} onClick={() => m.mutate(false)}>Not accepted</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}

/** The Admissions Office's queue of declared qualifications (NVA, other awards, typed-in NTA awards) for a window. */
export function QualificationChecksPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const [tab, setTab] = useState<'PENDING' | 'RECORDED' | 'VERIFIED' | 'REJECTED'>('PENDING');
  const win = useQuery({ queryKey: ['staff', 'window', id], queryFn: () => api<AdmissionWindow>(`/api/admission/windows/${id}`, staff) });
  const list = useQuery({ queryKey: ['staff', 'qualification-checks', id, tab],
    queryFn: () => api<QualificationCheck[]>(`/api/admission/windows/${id}/qualification-checks?status=${tab}`, staff) });
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'qualification-checks', id] });
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Qualification checks" subtitle={`${win.data?.name ?? ''} · awards applicants declared, checked against their certificates. Results from NECTA and NACTVET are verified at source.`}
        action={<Button component={StaffLink} to={`/staff/windows/${id}`}>Back to window</Button>} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab value="PENDING" label="Waiting" />
        <Tab value="RECORDED" label="To sign off" />
        <Tab value="VERIFIED" label="Verified" />
        <Tab value="REJECTED" label="Not accepted" />
      </Tabs>
      <ErrorAlert error={list.error} />
      {list.isLoading && <Loading />}
      {list.data && !list.data.length && <Alert severity="info">{tab === 'PENDING' ? 'Nothing is waiting to be checked.' : 'None.'}</Alert>}
      <Stack spacing={1.5}>
        {list.data?.map((c) => {
          const q = c.qualification;
          const d = describe(q);
          return (
            <Card key={q.id}>
              <CardContent>
                <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} justifyContent="space-between" alignItems={{ md: 'center' }}>
                  <Box>
                    <Typography sx={{ fontWeight: 700 }}>{d.head}</Typography>
                    <Typography variant="body2" color="text.secondary">{d.rest}</Typography>
                    <Typography variant="body2" component="div" sx={{ mt: 0.5 }}>
                      {c.applicantName} · {c.phone}{c.referenceNo ? ` · ${c.referenceNo}` : ''}
                      {c.applicationStatus && <Chip size="small" sx={{ ml: 1 }} color={statusColour(c.applicationStatus)} label={humanise(c.applicationStatus)} />}
                    </Typography>
                    {q.type === 'OTHER' && (
                      <Stack direction="row" spacing={1} useFlexGap sx={{ mt: 0.75, flexWrap: 'wrap' }}>
                        <Chip size="small" variant="outlined" color={q.hasCertificate ? 'success' : 'warning'} label={q.hasCertificate ? 'Certificate scan' : 'No certificate scan'} />
                        <Chip size="small" variant="outlined" color={q.hasTranscript ? 'success' : 'warning'} label={q.hasTranscript ? 'Transcript scan' : 'No transcript scan'} />
                        {q.provisional && <Chip size="small" color="info" label="Chose programmes provisionally" />}
                        {q.equivalentLevel != null && <Chip size="small" label={`As ${q.equivalentFamily} Level ${q.equivalentLevel}${q.awardCode ? ` · ${q.awardCode}` : ''}${q.gpa != null ? ` · GPA ${q.gpa}` : ''} · ${q.subjects.length} modules`} />}
                      </Stack>
                    )}
                    {q.checkStatus === 'RECORDED' && (
                      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5 }}>
                        Recorded by {c.recordedByName} · {formatDateTime(c.recordedAt)} — waiting for another officer&apos;s sign-off
                      </Typography>
                    )}
                    {q.checkStatus === 'PENDING' && q.checkNote && (
                      <Typography variant="caption" color="warning.main" sx={{ display: 'block', mt: 0.5 }}>Returned at sign-off: {q.checkNote}</Typography>
                    )}
                    {q.checkStatus === 'VERIFIED' && c.signedOffByName && (
                      <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>Recorded by {c.recordedByName}, signed off by {c.signedOffByName} · {formatDateTime(c.signedOffAt)}</Typography>
                    )}
                    {q.checkStatus !== 'PENDING' && q.checkStatus !== 'RECORDED' && (
                      <Typography variant="caption" color="text.secondary">
                        {CHECK_LABEL[q.checkStatus]} by {q.checkedByName} · {formatDateTime(q.checkedAt)}{q.checkNote ? ` — ${q.checkNote}` : ''}
                      </Typography>
                    )}
                  </Box>
                  <CheckButtons q={q} check={c} onDone={refresh} />
                </Stack>
              </CardContent>
            </Card>
          );
        })}
      </Stack>
    </Container>
  );
}

/**
 * b343: the second officer's sign-off of an award another officer recorded: the record as entered (level, award code, grading system,
 * modules, GPA) beside the scans; approve it (it counts, the applicant is told) or return it with what is to be corrected.
 */
function SignOffDialog({ c, onClose, onDone }: { c: QualificationCheck; onClose: () => void; onDone: () => void }) {
  const q = c.qualification;
  const [returning, setReturning] = useState(false);
  const [note, setNote] = useState('');
  const m = useMutation({
    mutationFn: (approve: boolean) => api(`/api/admission/qualifications/${q.id}/sign-off`, { ...staff, method: 'POST', body: { approve, note: note.trim() || null } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  const open = async (kind: 'certificate' | 'transcript') => {
    const w = window.open('', '_blank');
    const url = await privateImageUrl(`/api/admission/qualifications/${q.id}/files/${kind}`, 'staff');
    if (w) w.location.href = url; else window.location.href = url;
  };
  const row = (k: string, v?: string | number | null) => (
    <Box sx={{ minWidth: 140 }}>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{k}</Typography>
      <Typography variant="body2" sx={{ fontWeight: 600 }}>{v ?? '—'}</Typography>
    </Box>
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Sign off · {q.awardName}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          {c.recordedByName} recorded this award from its certificate and transcript. Check the record against the scans: approved, it counts for
          eligibility, the applicant&apos;s choices are checked against it and the applicant is told by SMS; returned, it goes back to be recorded again.
        </Typography>
        <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap', mb: 2 }}>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasCertificate} onClick={() => open('certificate')}>Certificate</Button>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasTranscript} onClick={() => open('transcript')}>Transcript</Button>
          <Chip size="small" label={`${c.applicantName}${c.referenceNo ? ` · ${c.referenceNo}` : ''}`} />
        </Stack>
        <Stack direction="row" spacing={3} useFlexGap sx={{ flexWrap: 'wrap', mb: 2 }}>
          {row('Award', q.awardName)}
          {row('Stands for', q.equivalentFamily && q.equivalentLevel ? `${q.equivalentFamily} Level ${q.equivalentLevel}` : null)}
          {row('NACTVET award code', q.awardCode)}
          {row('Grading system', c.gradingScale ? `${c.gradingScale}-point` : null)}
          {row('GPA', q.gpa)}
          {row('Institution', [q.institution, q.country].filter(Boolean).join(', '))}
        </Stack>
        <Table size="small">
          <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Module / subject</TableCell><TableCell align="right">Credits</TableCell>
            <TableCell>Grade</TableCell><TableCell align="right">Points</TableCell></TableRow></TableHead>
          <TableBody>
            {q.subjects.map((x, i) => (
              <TableRow key={i}><TableCell sx={{ fontFamily: 'monospace' }}>{x.code}</TableCell><TableCell>{x.name}</TableCell>
                <TableCell align="right">{x.credits ?? 1}</TableCell><TableCell>{x.grade}</TableCell><TableCell align="right">{x.points ?? '—'}</TableCell></TableRow>
            ))}
          </TableBody>
        </Table>
        {returning && (
          <RemarkField field="admission.qualification.return" autoFocus fullWidth multiline minRows={2} sx={{ mt: 2 }} label="What is to be corrected"
            value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Module 3's grade is B on the transcript, not C" />
        )}
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Back</Button>
        {returning
          ? <Button color="warning" variant="contained" disabled={!note.trim() || m.isPending} onClick={() => m.mutate(false)}>Return for correction</Button>
          : <Button color="warning" onClick={() => setReturning(true)}>Return…</Button>}
        {!returning && <Button variant="contained" color="success" disabled={m.isPending} onClick={() => m.mutate(true)}>Approve and verify</Button>}
      </DialogActions>
    </Dialog>
  );
}
