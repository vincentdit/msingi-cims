import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Stack, Tab, Table, TableBody,
  TableCell, TableHead, TableRow, Tabs, Tooltip, Typography,
} from '@mui/material';
import { useFilePreview } from '../../components/FilePreview';
import { useJobAction } from '../../components/JobProgress';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import { api, formatDateTime, uploadForm } from '../../api/client';
import UploadFileIcon from '@mui/icons-material/UploadFileOutlined';
import TravelExploreIcon from '@mui/icons-material/TravelExploreOutlined';
import UndoIcon from '@mui/icons-material/Undo';
import BlockIcon from '@mui/icons-material/Block';
import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import TeacherRecordDialog, { DIVISIONS } from './TeacherRecordDialog';
import type { AdmissionWindow, Qualification } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle, humanise, statusColour } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';
import { isTeacher, teacherDetails, teacherLabel } from '../../components/teacherQualifications';
import { RemarkField } from '../../components/RemarkField';
import { NameReading, OTHER_LEVEL_LABEL, OtherAwardVerifyDialog, Suggest, useAwardCodeName, useReading } from './OtherAwardVerifyDialog';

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
  const head = q.type === 'OTHER' ? `${q.awardName} (${OTHER_LEVEL_LABEL[q.otherLevel ?? 'OTHER'] ?? humanise(q.otherLevel ?? 'OTHER')})`
    : q.type === 'NTA' || q.type === 'NVA' ? `${q.type} Level ${q.awardLevel}${q.awardName ? ` · ${q.awardName}` : ''}` : `${q.type} · ${q.indexNumber}`;
  const rest = [q.indexNumber.startsWith('OTH-') || q.type === 'CSEE' || q.type === 'ACSEE' ? null : q.indexNumber, q.institution ?? q.centreName,
    q.country, q.examYear].filter(Boolean).join(' · ');
  return { head, rest };
}

/** Verify a declared qualification, or turn it down with the reason the applicant will see. */
export function CheckButtons({ q, onDone, check, applicantName }: { q: Qualification; onDone: () => void; check?: QualificationCheck; applicantName?: string }) {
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
  const teacher = isTeacher(q.type);
  const [recording, setRecording] = useState(false);
  const upload = useMutation({
    mutationFn: (f: File) => { const form = new FormData(); form.append('file', f); return uploadForm(`/api/admission/qualifications/${q.id}/files/certificate`, 'staff', form, 'PUT'); },
    onSuccess: onDone,
  });
  if (!can || q.source !== 'MANUAL') return null;
  const verified = q.checkStatus === 'VERIFIED';
  return (
    <>
      <Stack direction="row" spacing={1}>
        {q.checkStatus === 'RECORDED' ? (
          !check ? <Chip size="small" color="info" label="Waiting for sign-off (Qualification checks)" />
          : check.recordedByMe
            ? <Tooltip title="You recorded this award: another officer signs it off"><span><Button size="small" variant="contained" disabled>Sign off</Button></span></Tooltip>
            : <Button size="small" variant="contained" color="success" onClick={() => setSigning(true)}>Sign off</Button>
        ) : q.checkStatus !== 'VERIFIED' && (teacher ? (
          // b363: a teacher certificate NECTA does not have: its certificate uploaded, recorded from it, signed off by another officer
          <>
            <Button size="small" variant={q.hasCertificate ? 'outlined' : 'contained'} component="label" startIcon={<UploadFileIcon />} disabled={upload.isPending}>
              {upload.isPending ? 'Uploading…' : q.hasCertificate ? 'Replace certificate' : 'Upload certificate'}
              <input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ''; }} />
            </Button>
            {q.hasCertificate && <Button size="small" variant="contained" color="success" onClick={() => setRecording(true)}>Record</Button>}
          </>
        ) : <Button size="small" variant="contained" color="success" disabled={m.isPending}
          onClick={() => (q.type === 'OTHER' ? setVerifying(true) : m.mutate(true))}>{q.type === 'OTHER' ? 'Record' : 'Verify'}</Button>)}
        {/* b368: a verified certificate verified before certificates were required has its certificate filed; the verification stays */}
        {q.checkStatus === 'VERIFIED' && teacher && !q.hasCertificate && (
          <Button size="small" variant="outlined" component="label" startIcon={<UploadFileIcon />} disabled={upload.isPending}>
            {upload.isPending ? 'Uploading…' : 'File certificate'}
            <input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ''; }} />
          </Button>
        )}
        {/* b368: an action (outlined, with its icon), not the status: the status is the chip beside it */}
        {q.checkStatus !== 'REJECTED' && (
          <Button size="small" variant="outlined" color="error" startIcon={verified ? <UndoIcon /> : <BlockIcon />} disabled={m.isPending}
            onClick={() => setRejecting(true)} sx={{ whiteSpace: 'nowrap' }}>{verified ? 'Withdraw…' : 'Turn down…'}</Button>
        )}
      </Stack>
      <ErrorAlert error={m.error ?? upload.error} />
      {recording && <TeacherRecordDialog q={q} applicant={check?.applicantName ?? applicantName} onClose={() => setRecording(false)} onDone={onDone} />}
      {verifying && <OtherAwardVerifyDialog q={q} applicant={check?.applicantName ?? applicantName} onClose={() => setVerifying(false)} onDone={onDone} />}
      {signing && check && <SignOffDialog c={check} onClose={() => setSigning(false)} onDone={onDone} />}
      <Dialog open={rejecting} onClose={() => setRejecting(false)} fullWidth maxWidth="sm">
        <DialogTitle>{verified ? 'Withdraw the verification' : 'Turn down'} · {describe(q).head}</DialogTitle>
        <DialogContent>
          {verified && <Alert severity="warning" sx={{ mb: 1.5 }}>This qualification is verified. Withdrawing it marks it Not accepted: it stops counting for eligibility.</Alert>}
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>The applicant sees this reason on their application and gets it by SMS. The qualification will not count for eligibility.</Typography>
          <RemarkField field="admission.qualification" autoFocus fullWidth multiline minRows={2} label="Reason" value={note} onChange={(e) => setNote(e.target.value)}
            placeholder="e.g. The certificate number does not match the awarding body's records" />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setRejecting(false)}>Back</Button>
          <Button variant="contained" color="error" disabled={!note.trim() || m.isPending} onClick={() => m.mutate(false)}>{verified ? 'Withdraw: not accepted' : 'Not accepted'}</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}

/** The Admissions Office's queue of declared qualifications (NVA, other awards, typed-in NTA awards) for a window. */
export function QualificationChecksPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  // b349: the bell opens the tab to act on (?tab=RECORDED for the awards to sign off)
  const [params] = useSearchParams();
  const asked = params.get('tab');
  const [tab, setTab] = useState<'PENDING' | 'RECORDED' | 'VERIFIED' | 'REJECTED'>(
    asked === 'RECORDED' || asked === 'VERIFIED' || asked === 'REJECTED' ? asked : 'PENDING');
  useEffect(() => { if (asked === 'RECORDED' || asked === 'PENDING') setTab(asked); }, [asked]);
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
      {(tab === 'PENDING' || tab === 'RECORDED') && <NectaRecheck windowId={Number(id)} onDone={refresh}
        waiting={(list.data ?? []).filter((c) => isTeacher(c.qualification.type) && c.qualification.source === 'MANUAL').length} />}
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
                    {isTeacher(q.type) && q.source === 'MANUAL' && (
                      <Stack direction="row" spacing={1} useFlexGap sx={{ mt: 0.75, flexWrap: 'wrap' }}>
                        <Chip size="small" variant="outlined" color={q.hasCertificate ? 'success' : 'warning'} label={q.hasCertificate ? 'Certificate scan' : q.checkStatus === 'VERIFIED' ? 'No certificate on file' : q.checkNote?.startsWith('NECTA has') ? 'No certificate yet' : 'Not at NECTA · no certificate yet'} />
                        {q.checkNote && q.checkStatus === 'PENDING' && q.checkNote.startsWith('NECTA has') && <Chip size="small" color="error" variant="outlined" label={q.checkNote} />}
                      </Stack>
                    )}
                    {q.checkStatus === 'RECORDED' && (
                      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5 }}>
                        Recorded by {c.recordedByName} · {formatDateTime(c.recordedAt)} — waiting for another officer&apos;s sign-off
                      </Typography>
                    )}
                    {q.checkStatus === 'PENDING' && q.checkNote && !q.checkNote.startsWith('NECTA has') && (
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
                  <Stack spacing={1} alignItems={{ md: 'flex-end' }} sx={{ flexShrink: 0 }}>
                    {/* b368: the status, so the action beside it is not read as one */}
                    <Chip size="small" color={CHECK_COLOUR[q.checkStatus]} label={CHECK_LABEL[q.checkStatus]}
                      icon={q.checkStatus === 'VERIFIED' ? <CheckCircleIcon /> : undefined} />
                    <CheckButtons q={q} check={c} onDone={refresh} />
                  </Stack>
                </Stack>
              </CardContent>
            </Card>
          );
        })}
      </Stack>
    </Container>
  );
}

type RecheckResult = { asked: number; verified: number; notAtNecta: number; otherName: number; remaining: number; nectaUnavailable: boolean; otherNames: string[] };

/** b363: teacher certificates NECTA did not return, asked of NECTA again; those it now has under the applicant's name are verified. */
function NectaRecheck({ windowId, waiting, onDone }: { windowId: number; waiting: number; onDone: () => void }) {
  // b367: every certificate asked in the background, with a progress bar and its percentage
  const run = useJobAction<RecheckResult>(() => `/api/admission/windows/${windowId}/qualification-checks/necta-recheck`, { onDone,
    note: 'You can leave this page: NECTA is asked in the background.' });
  const r = run.data;
  if (!waiting && !r) return null;
  return (
    <Card variant="outlined" sx={{ mb: 2, borderRadius: 3 }}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }} justifyContent="space-between">
          <Box>
            <Typography fontWeight={700}>Teacher certificates NECTA did not return: {waiting}</Typography>
            <Typography variant="body2" color="text.secondary">
              Ask NECTA again: those it now has under the applicant&apos;s name are verified with NECTA&apos;s results. For the rest, upload the
              certificate (it carries the results), record it from it, and another officer signs it off.
            </Typography>
          </Box>
          <Button variant="contained" startIcon={<TravelExploreIcon />} disabled={run.isPending || !waiting} onClick={() => run.mutate()} sx={{ flexShrink: 0 }}>
            {run.isPending ? 'Asking NECTA…' : 'Check at NECTA again'}
          </Button>
        </Stack>
        <ErrorAlert error={run.error} />
        {run.bar}
        {r && (
          <Alert severity={r.nectaUnavailable ? 'warning' : r.verified ? 'success' : 'info'} sx={{ mt: 1.5 }}>
            {`Asked NECTA for ${r.asked}: ${r.verified} verified, ${r.notAtNecta} not at NECTA${r.otherName ? `, ${r.otherName} under another name` : ''}.`}
            {r.remaining > 0 && ` ${r.remaining} not asked yet: click again.`}
            {r.nectaUnavailable && ' NECTA did not answer: try again later.'}
            {r.otherNames.map((n) => <Typography key={n} variant="caption" display="block">{n}</Typography>)}
          </Alert>
        )}
      </CardContent>
    </Card>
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
  // b345: the name on the certificate first, then every detail ticked against the scans; the scans' reading suggests where they differ
  const reading = useReading(q.id);
  const r = reading.data;
  const [nameOk, setNameOk] = useState(false);
  const [ticked, setTicked] = useState<Record<string, boolean>>({});
  // b356: the award code with its NACTVET name and the programmes it stands for
  const codeName = useAwardCodeName(q.awardCode);
  // b363: a teacher certificate recorded from its certificate: the examination, number, year, division and college
  const teacher = isTeacher(q.type);
  const divisionName = (v?: string | null) => DIVISIONS.find((x) => x.value === (v ?? '').toUpperCase())?.label ?? v ?? null;
  const details: { key: string; label: string; value?: string | number | null; read?: string | null; sub?: string | null }[] = teacher ? [
    { key: 'award', label: 'Examination', value: teacherLabel(q.type) },
    { key: 'number', label: 'Number', value: q.indexNumber, read: r?.available && !r.numberFound ? 'not read on the certificate' : null },
    { key: 'year', label: 'Year', value: q.examYear },
    { key: 'division', label: 'Division', value: divisionName(q.division), read: divisionName(r?.division) },
    { key: 'institution', label: 'College', value: q.institution ?? q.centreName, read: r?.institution },
  ] : [
    { key: 'award', label: 'Award', value: q.awardName, read: r?.award },
    { key: 'institution', label: 'Institution', value: q.institution, read: r?.institution },
    { key: 'country', label: 'Country', value: q.country, read: r?.country },
    { key: 'number', label: 'Certificate number', value: q.indexNumber, read: r?.available && !r.numberFound ? 'not found on the scans' : null },
    { key: 'level', label: 'Stands for', value: q.equivalentFamily && q.equivalentLevel ? `${q.equivalentFamily} Level ${q.equivalentLevel}` : null },
    { key: 'code', label: 'NACTVET award code', value: q.awardCode && codeName?.category ? `${q.awardCode} · ${codeName.category}` : q.awardCode,
      sub: codeName ? [codeName.level ? `NTA Level ${codeName.level}` : null, (codeName.programmes ?? []).join(' · ') || codeName.name].filter(Boolean).join(' · ') : null },
    { key: 'scale', label: 'Grading system', value: c.gradingScale ? `${c.gradingScale}-point` : null },
    { key: 'gpa', label: 'GPA', value: q.gpa },
  ];
  const keys = [...details.map((d) => d.key), ...q.subjects.map((_, i) => `m${i}`)];
  const allTicked = nameOk && keys.every((k) => ticked[k]);
  const tick = (k: string, v: boolean) => setTicked((t) => ({ ...t, [k]: v }));
  const readModule = (i: number) => {
    const x = q.subjects[i]; const hit = r?.modules.find((y) => (y.code && x.code && y.code.toUpperCase() === x.code.toUpperCase()) || y.name.toLowerCase() === x.name.toLowerCase());
    if (!r?.modules.length) return null;
    if (!hit) return 'not read on the transcript';
    if (!hit.grade) return hit.credits != null && hit.credits !== (x.credits ?? 1) ? `transcript: ${hit.credits} credits (grade not read)` : null;
    return hit.grade.toUpperCase() !== (x.grade ?? '').toUpperCase() || (hit.credits != null && hit.credits !== (x.credits ?? 1)) ? `transcript: ${hit.grade}${hit.credits != null ? `, ${hit.credits} credits` : ''}` : null;
  };
  const m = useMutation({
    mutationFn: (approve: boolean) => api(`/api/admission/qualifications/${q.id}/sign-off`, { ...staff, method: 'POST',
      body: { approve, note: note.trim() || null, nameConfirmed: nameOk, detailsConfirmed: allTicked } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  // b357: the scan is shown beside the record, with Download for whoever needs the file
  const [preview, showFile] = useFilePreview();
  const open = (kind: 'certificate' | 'transcript') => showFile(`${kind === 'certificate' ? 'Certificate' : 'Transcript'} · ${teacher ? teacherLabel(q.type) : q.awardName ?? ''}`,
    `/api/admission/qualifications/${q.id}/files/${kind}`, 'staff');
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      {preview}
      <DialogTitle>Sign off · {teacher ? teacherLabel(q.type) : q.awardName}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          {c.recordedByName} recorded this award from its certificate{teacher ? '' : ' and transcript'}. Tick the applicant&apos;s name and then every detail as you check it
          against the scans: approved, it counts for eligibility, the applicant&apos;s choices are checked against it and the applicant is told by SMS;
          returned, it goes back to be recorded again.
        </Typography>
        <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap', mb: 2 }}>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasCertificate} onClick={() => open('certificate')}>Certificate</Button>
          {!teacher && <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasTranscript} onClick={() => open('transcript')}>Transcript</Button>}
          {c.referenceNo && <Chip size="small" label={c.referenceNo} />}
        </Stack>
        <Box sx={{ p: 1.5, mb: 2, borderRadius: 2, border: 1, borderColor: nameOk ? 'success.main' : 'divider', bgcolor: 'action.hover' }}>
          <FormControlLabel control={<Checkbox checked={nameOk} onChange={(e) => setNameOk(e.target.checked)} />}
            label={<span>The name on the certificate is the applicant&apos;s: <strong>{c.applicantName}</strong></span>} />
          <Box sx={{ pl: 4 }}><NameReading r={r} loading={reading.isLoading} /></Box>
        </Box>
        <Box sx={{ opacity: nameOk ? 1 : 0.45, pointerEvents: nameOk ? 'auto' : 'none', transition: 'opacity .2s' }} aria-disabled={!nameOk}>
          <Stack direction="row" justifyContent="space-between" alignItems="center">
            <Typography variant="subtitle2">Details as recorded</Typography>
            <Button size="small" onClick={() => setTicked(Object.fromEntries(keys.map((k) => [k, true])))}>Tick all</Button>
          </Stack>
          <Table size="small" sx={{ mb: 2 }}>
            <TableBody>
              {details.map((d) => (
                <TableRow key={d.key}>
                  <TableCell padding="checkbox"><Checkbox size="small" checked={!!ticked[d.key]} onChange={(e) => tick(d.key, e.target.checked)} /></TableCell>
                  <TableCell sx={{ color: 'text.secondary', width: 180 }}>{d.label}</TableCell>
                  <TableCell sx={{ fontWeight: 600 }}>{d.value ?? '—'}
                    {d.sub && <Typography variant="caption" color="text.secondary" sx={{ display: 'block', fontWeight: 400 }}>{d.sub}</Typography>}
                    {d.read && <Box>{d.key === 'number' ? <Typography variant="caption" color="warning.main" sx={{ fontWeight: 600 }}>The number was {d.read}.</Typography>
                      : <Suggest read={d.read} current={d.value == null ? null : String(d.value)} />}</Box>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          {(!teacher || q.subjects.length > 0) && <Table size="small">
            <TableHead><TableRow><TableCell padding="checkbox" />{!teacher && <TableCell>Code</TableCell>}<TableCell>{teacher ? 'Subject' : 'Module / subject'}</TableCell>
              {!teacher && <TableCell align="right">Credits</TableCell>}<TableCell>Grade</TableCell>{!teacher && <TableCell align="right">Points</TableCell>}</TableRow></TableHead>
            <TableBody>
              {q.subjects.map((x, i) => {
                const diff = readModule(i);
                return (
                  <TableRow key={i}>
                    <TableCell padding="checkbox"><Checkbox size="small" checked={!!ticked[`m${i}`]} onChange={(e) => tick(`m${i}`, e.target.checked)} /></TableCell>
                    {!teacher && <TableCell sx={{ fontFamily: 'monospace' }}>{x.code}</TableCell>}
                    <TableCell>{x.name}{diff && !teacher && <Typography variant="caption" color="warning.main" sx={{ display: 'block', fontWeight: 600 }}>{diff}</Typography>}</TableCell>
                    {!teacher && <TableCell align="right">{x.credits ?? 1}</TableCell>}<TableCell>{x.grade}</TableCell>{!teacher && <TableCell align="right">{x.points ?? '—'}</TableCell>}
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>}
        </Box>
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
        {!returning && <Button variant="contained" color="success" disabled={m.isPending || !allTicked} onClick={() => m.mutate(true)}>Approve and verify</Button>}
      </DialogActions>
    </Dialog>
  );
}
