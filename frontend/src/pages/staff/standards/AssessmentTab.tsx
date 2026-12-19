// Part of the StandardsPage pages (split from StandardsPage.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import DownloadIcon from '@mui/icons-material/Download';
import EditIcon from '@mui/icons-material/EditOutlined';
import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDate, formatTzs, uploadForm } from '../../../api/client';
import { ErrorAlert, Loading } from '../../../components/common';
import { useRoles } from '../MarksPages';
import { RemarkField } from '../../../components/RemarkField';
import { COLOR, Check, QA, num, staff, str } from './shared';

const ATTACHMENT = [...QA, 'IPT_COORDINATOR'];

interface Organisation { id: number; name: string; region: string | null; places: number | null; mouSignedOn: string | null; mouExpiresOn: string | null; active: boolean; mou: Check }

interface Placement { id: number; student: string; registrationNo: string; programme: string | null; organisation: string; startsOn: string | null; insured: boolean; insuranceRef: string | null }

interface Attachment { periodId: number | null; period: string | null; guaranteedPlaces: number; studentsInPeriod: number; organisations: Organisation[]; placements: Placement[]; insured: number }

interface Settings {
  practicalRatio: number; otherRatio: number; technicianPracticalRatio: number; technicianOtherRatio: number; trainerRule: 'TIMES' | 'DIVIDED';
  licenceYears: number; licenceAlertDays: number; cpdDaysRequired: number; cpdWindowYears: number; attachmentDaysRequired: number;
  industryMonthsRequired: number; mouMinYears: number; examinerTermYears: number; examinerMaxTerms: number; qaFeePerTrainee: number | null; updatedByName: string | null;
}

interface QaFee { academicYear: string | null; trainees: number; perTrainee: number | null; total: number | null; byProgramme: { code: string; name: string; trainees: number }[] }

// ------------------------------------------------------------------ Std 3 Part II: attachment

export function AttachmentTab() {
  const allowed = useRoles();
  const edit = allowed(ATTACHMENT);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['standards', 'attachment'], queryFn: () => api<Attachment>('/api/standards/attachment', staff) });
  const [open, setOpen] = useState<Organisation | null>(null);
  const insure = useMutation({
    mutationFn: (x: { id: number; insured: boolean; ref: string }) => api<Attachment>(`/api/standards/attachment/placements/${x.id}`, { ...staff, method: 'PUT',
      body: { insured: x.insured, insuranceRef: x.ref } }),
    onSuccess: (a) => { qc.setQueryData(['standards', 'attachment'], a); qc.invalidateQueries({ queryKey: ['standards', 'summary'] }); },
  });
  if (q.isLoading) return <Loading />;
  const a = q.data;
  return (
    <Stack spacing={2.5}>
      <ErrorAlert error={q.error ?? insure.error} />
      {a && (
        <>
          <Alert severity={a.period && a.studentsInPeriod > a.guaranteedPlaces ? 'warning' : 'info'}>
            {`${a.guaranteedPlaces} guaranteed place(s) with organisations holding an MoU`}
            {a.period ? `; ${a.studentsInPeriod} student(s) placed in ${a.period}.` : '.'}
            {' NACTVET asks for MoUs of at least five years, places for every student, and workplace compensation insurance for each.'}
          </Alert>
          <Card>
            <CardContent sx={{ pb: 0 }}><Typography variant="subtitle1" fontWeight={600}>Placement organisations</Typography></CardContent>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Organisation</TableCell><TableCell align="right">Places</TableCell><TableCell>MoU</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {a.organisations.map((o) => (
                    <TableRow key={o.id} sx={{ opacity: o.active ? 1 : 0.6 }}>
                      <TableCell>{o.name}{o.region ? ` · ${o.region}` : ''}</TableCell>
                      <TableCell align="right">{o.places ?? '-'}</TableCell>
                      <TableCell><Chip size="small" color={COLOR[o.mou.state]} variant={o.mou.state === 'OK' ? 'outlined' : 'filled'} label={o.mou.detail} /></TableCell>
                      <TableCell align="right">{edit && <IconButton size="small" aria-label="Change" onClick={() => setOpen(o)}><EditIcon fontSize="small" /></IconButton>}</TableCell>
                    </TableRow>
                  ))}
                  {!a.organisations.length && <TableRow><TableCell colSpan={4}>No placement organisations yet (Industrial practical training).</TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
          {a.period && (
            <Card>
              <CardContent sx={{ pb: 0 }}>
                <Typography variant="subtitle1" fontWeight={600}>{`Insurance: ${a.period}`}</Typography>
                <Typography variant="body2" color="text.secondary">{`${a.insured} of ${a.placements.length} placement(s) insured.`}</Typography>
              </CardContent>
              <TableContainer>
                <Table size="small">
                  <TableHead><TableRow><TableCell>Student</TableCell><TableCell>Organisation</TableCell><TableCell>Insurance</TableCell></TableRow></TableHead>
                  <TableBody>
                    {a.placements.map((p) => <InsuranceRow key={p.id} p={p} edit={edit} busy={insure.isPending} onSave={(insured, ref) => insure.mutate({ id: p.id, insured, ref })} />)}
                  </TableBody>
                </Table>
              </TableContainer>
            </Card>
          )}
        </>
      )}
      {open && <MouDialog o={open} onClose={() => setOpen(null)} onSaved={(x) => { qc.setQueryData(['standards', 'attachment'], x); qc.invalidateQueries({ queryKey: ['standards', 'summary'] }); setOpen(null); }} />}
    </Stack>
  );
}

function InsuranceRow({ p, edit, busy, onSave }: { p: Placement; edit: boolean; busy: boolean; onSave: (insured: boolean, ref: string) => void }) {
  const [ref, setRef] = useState(p.insuranceRef ?? '');
  useEffect(() => setRef(p.insuranceRef ?? ''), [p.insuranceRef]);
  return (
    <TableRow>
      <TableCell>
        <Typography variant="body2">{p.student}</Typography>
        <Typography variant="caption" color="text.secondary">{p.registrationNo}{p.programme ? ` · ${p.programme}` : ''}</Typography>
      </TableCell>
      <TableCell>{p.organisation}</TableCell>
      <TableCell>
        <Stack direction="row" spacing={1} alignItems="center">
          <Switch size="small" checked={p.insured} disabled={!edit || busy} onChange={(e) => onSave(e.target.checked, ref)} />
          {edit && p.insured
            ? <TextField size="small" placeholder="Policy or certificate number" value={ref} onChange={(e) => setRef(e.target.value)} onBlur={() => ref !== (p.insuranceRef ?? '') && onSave(true, ref)} />
            : <Typography variant="body2" color={p.insured ? 'text.primary' : 'warning.main'}>{p.insured ? (p.insuranceRef ?? 'Insured') : 'Not insured'}</Typography>}
        </Stack>
      </TableCell>
    </TableRow>
  );
}

function MouDialog({ o, onClose, onSaved }: { o: Organisation; onClose: () => void; onSaved: (a: Attachment) => void }) {
  const [f, setF] = useState({ mouSignedOn: o.mouSignedOn ?? '', mouExpiresOn: o.mouExpiresOn ?? '', places: str(o.places) });
  const save = useMutation({
    mutationFn: () => api<Attachment>(`/api/standards/attachment/organisations/${o.id}`, { ...staff, method: 'PUT', body: {
      mouSignedOn: f.mouSignedOn || null, mouExpiresOn: f.mouExpiresOn || null, places: num(f.places) } }),
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>{o.name}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 0.5 }}>
          <TextField size="small" type="date" label="MoU signed on" slotProps={{ inputLabel: { shrink: true } }} value={f.mouSignedOn} onChange={(e) => setF({ ...f, mouSignedOn: e.target.value })} />
          <TextField size="small" type="date" label="MoU expires on" slotProps={{ inputLabel: { shrink: true } }} value={f.mouExpiresOn} onChange={(e) => setF({ ...f, mouExpiresOn: e.target.value })} />
          <TextField size="small" type="number" label="Places guaranteed a year" value={f.places} onChange={(e) => setF({ ...f, places: e.target.value })} />
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ section 1.2.13 and the settings

export function SettingsTab() {
  const allowed = useRoles();
  const edit = allowed(QA);
  const qc = useQueryClient();
  const s = useQuery({ queryKey: ['standards', 'settings'], queryFn: () => api<Settings>('/api/standards/settings', staff) });
  const fee = useQuery({ queryKey: ['standards', 'qa-fee'], queryFn: () => api<QaFee>('/api/standards/qa-fee', staff) });
  const [f, setF] = useState<Settings | null>(null);
  useEffect(() => { if (s.data) setF(s.data); }, [s.data]);
  const save = useMutation({
    mutationFn: () => api<Settings>('/api/standards/settings', { ...staff, method: 'PUT', body: f }),
    onSuccess: (x) => { qc.setQueryData(['standards', 'settings'], x); qc.invalidateQueries({ queryKey: ['standards'] }); },
  });
  if (s.isLoading || !f) return <Loading />;
  const n = (k: keyof Settings, label: string) => (
    <TextField fullWidth size="small" type="number" label={label} disabled={!edit} value={f[k] == null ? '' : String(f[k])}
      onChange={(e) => setF({ ...f, [k]: e.target.value === '' ? (k === 'qaFeePerTrainee' ? null : 0) : Number(e.target.value) })} />
  );
  return (
    <Stack spacing={2.5}>
      <Card>
        <CardContent>
          <Typography variant="subtitle1" fontWeight={600}>{`NACTVET quality assurance fee${fee.data?.academicYear ? `, ${fee.data.academicYear}` : ''}`}</Typography>
          {fee.data && (
            <Typography variant="body2" sx={{ mt: 0.5 }}>
              {fee.data.perTrainee == null
                ? `${fee.data.trainees} trainee(s) enrolled. Give the fee per trainee below once NACTVET sets it.`
                : `${fee.data.trainees} trainee(s) × ${formatTzs(fee.data.perTrainee)} = ${formatTzs(fee.data.total ?? 0)}`}
            </Typography>
          )}
          <ErrorAlert error={fee.error} />
        </CardContent>
      </Card>
      <Card>
        <CardContent>
          <Typography variant="subtitle1" fontWeight={600}>The figures the standards give</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Change them when NACTVET says otherwise; every check uses them.</Typography>
          <Grid container spacing={2}>
            <Grid size={{ xs: 6, sm: 3 }}>{n('practicalRatio', 'Trainees per trainer, practical')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('otherRatio', 'Trainees per trainer, other')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('technicianPracticalRatio', 'Per technician, practical')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('technicianOtherRatio', 'Per technician, other')}</Grid>
            <Grid size={{ xs: 12, sm: 6 }}>
              <TextField select fullWidth size="small" label="Trainer limit in Appendix 3" disabled={!edit} value={f.trainerRule}
                onChange={(e) => setF({ ...f, trainerRule: e.target.value as Settings['trainerRule'] })}>
                <MenuItem value="TIMES">Trainers × trainees per trainer (a ratio)</MenuItem>
                <MenuItem value="DIVIDED">Trainers ÷ ratio (as the worked example reads)</MenuItem>
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('qaFeePerTrainee', 'QA fee per trainee (TZS)')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('licenceAlertDays', 'Warn of licence expiry (days)')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('cpdDaysRequired', 'Training days needed')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('cpdWindowYears', '… within years')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('attachmentDaysRequired', 'Attachment days a year')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('industryMonthsRequired', 'Industry months needed')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('mouMinYears', 'MoU at least (years)')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('examinerTermYears', 'Examiner term (years)')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('examinerMaxTerms', 'Examiner terms at most')}</Grid>
            <Grid size={{ xs: 6, sm: 3 }}>{n('licenceYears', 'Trainer licence (years)')}</Grid>
          </Grid>
          {edit && <Box sx={{ mt: 2, textAlign: 'right' }}><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button></Box>}
          {f.updatedByName && <Typography variant="caption" color="text.secondary">{`Last changed by ${f.updatedByName}`}</Typography>}
          <ErrorAlert error={save.error ?? s.error} />
        </CardContent>
      </Card>
    </Stack>
  );
}

// ------------------------------------------------------------------ b133: the self-assessment (phase 3)

interface AItem {
  id: number; criterion: number; code: string; statement: string; reference: string | null; auto: boolean; state: 'MET' | 'PARTLY' | 'NOT_MET' | 'NA' | null;
  detail: string | null; responsible: string | null; fileName: string | null; updatedByName: string | null;
}

interface AAction { id: number; criterion: number; itemCode: string | null; action: string; owner: string; dueOn: string; status: 'OPEN' | 'DONE'; doneOn: string | null; note: string | null; overdue: boolean }

interface ACriterion { no: number; name: string; percent: number | null; met: number; partly: number; notMet: number; open: number; below: boolean; actions: number; actionNeeded: boolean }

interface AssessmentData {
  id: number; title: string; status: 'OPEN' | 'CLOSED'; createdByName: string; createdAt: string; refreshedAt: string | null; closedByName: string | null;
  closedAt: string | null; overall: number | null; criteria: ACriterion[]; items: AItem[]; actions: AAction[];
}

interface RoundRow { id: number; title: string; status: string; createdAt: string; closedAt: string | null; overall: number | null; below: number }

const STATES: { v: AItem['state']; l: string; c: 'success' | 'warning' | 'error' | 'default' }[] = [
  { v: 'MET', l: 'Met', c: 'success' }, { v: 'PARTLY', l: 'Partly met', c: 'warning' }, { v: 'NOT_MET', l: 'Not met', c: 'error' }, { v: 'NA', l: 'Not applicable', c: 'default' },
];

const stateOf = (v: AItem['state']) => STATES.find((x) => x.v === v);

export function AssessmentTab() {
  const allowed = useRoles();
  const edit = allowed(QA);
  const qc = useQueryClient();
  const rounds = useQuery({ queryKey: ['standards', 'rounds'], queryFn: () => api<RoundRow[]>('/api/standards/assessments', staff) });
  const [id, setId] = useState<number | null>(null);
  const current = id ?? rounds.data?.[0]?.id ?? null;
  const a = useQuery({ queryKey: ['standards', 'assessment', current], enabled: !!current,
    queryFn: () => api<AssessmentData>(`/api/standards/assessments/${current}`, staff) });
  const set = (x: AssessmentData) => { qc.setQueryData(['standards', 'assessment', x.id], x); qc.invalidateQueries({ queryKey: ['standards', 'rounds'] }); };
  const start = useMutation({ mutationFn: () => api<AssessmentData>('/api/standards/assessments', { ...staff, method: 'POST', body: {} }),
    onSuccess: (x) => { set(x); setId(x.id); } });
  const refresh = useMutation({ mutationFn: () => api<AssessmentData>(`/api/standards/assessments/${current}/refresh`, { ...staff, method: 'POST' }), onSuccess: set });
  const close = useMutation({ mutationFn: () => api<AssessmentData>(`/api/standards/assessments/${current}/close`, { ...staff, method: 'POST' }), onSuccess: set });
  const [crit, setCrit] = useState(1);
  const [item, setItem] = useState<AItem | null>(null);
  const [action, setAction] = useState<{ criterion: number; a?: AAction } | null>(null);
  const [packing, setPacking] = useState(false);
  const [packError, setPackError] = useState<unknown>(null);
  if (rounds.isLoading) return <Loading />;
  const d = a.data;
  const open = d?.status === 'OPEN';
  return (
    <Box>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }} sx={{ mb: 2 }}>
        {!!rounds.data?.length && (
          <TextField select size="small" label="Round" value={current ?? ''} onChange={(e) => setId(Number(e.target.value))} sx={{ minWidth: 280 }}>
            {rounds.data.map((r) => <MenuItem key={r.id} value={r.id}>{`${r.title}${r.status === 'OPEN' ? ' (open)' : ''}${r.overall != null ? ` · ${r.overall}%` : ''}`}</MenuItem>)}
          </TextField>
        )}
        <Box sx={{ flexGrow: 1 }} />
        {edit && d && (
          <Button onClick={() => download(`/api/standards/assessments/${d.id}/report.pdf`, 'staff', `${d.title}.pdf`).catch(setPackError)}>Report (PDF)</Button>
        )}
        {edit && d && (
          <Button disabled={packing} onClick={() => { setPacking(true); setPackError(null);
            download(`/api/standards/assessments/${d.id}/evidence.zip`, 'staff', `${d.title} evidence.zip`).catch(setPackError).finally(() => setPacking(false)); }}>
            {packing ? 'Preparing the evidence pack…' : 'Evidence pack (ZIP)'}
          </Button>
        )}
        {edit && open && <Button disabled={refresh.isPending} onClick={() => refresh.mutate()}>Measure again</Button>}
        {edit && open && <Button variant="contained" disabled={close.isPending} onClick={() => close.mutate()}>Close the round</Button>}
        {edit && !rounds.data?.some((r) => r.status === 'OPEN') && (
          <Button variant="contained" startIcon={<AddIcon />} disabled={start.isPending} onClick={() => start.mutate()}>Start a self-assessment</Button>
        )}
      </Stack>
      <ErrorAlert error={rounds.error ?? a.error ?? start.error ?? refresh.error ?? close.error ?? packError} />
      {!rounds.data?.length && (
        <Alert severity="info">
          A self-assessment checks the college against NACTVET's 8 audit criteria before NACTVET does. CIMS measures what its records show (licences,
          ratios, MoUs, results sent, verification); the QA office assesses the rest with evidence. A criterion below 75% needs an action plan, due within a month.
        </Alert>
      )}
      {d && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
            {`Started by ${d.createdByName} on ${formatDate(d.createdAt)}${d.refreshedAt ? `; measured ${formatDate(d.refreshedAt)}` : ''}${d.closedAt ? `; closed by ${d.closedByName} on ${formatDate(d.closedAt)}` : ''}.`}
            {d.overall != null && ` Overall ${d.overall}%.`}
          </Typography>
          <Grid container spacing={1.5} sx={{ mb: 2 }}>
            {d.criteria.map((c) => (
              <Grid key={c.no} size={{ xs: 6, sm: 3 }}>
                <Card variant="outlined" sx={{ cursor: 'pointer', borderColor: crit === c.no ? 'primary.main' : undefined, borderWidth: crit === c.no ? 2 : 1 }} onClick={() => setCrit(c.no)}>
                  <CardContent sx={{ p: 1.5, '&:last-child': { pb: 1.5 } }}>
                    <Typography variant="caption" color="text.secondary">{`${c.no}. ${c.name}`}</Typography>
                    <Typography variant="h6" fontWeight={700} color={c.percent == null ? 'text.secondary' : c.below ? 'error.main' : 'success.main'}>
                      {c.percent == null ? '-' : `${c.percent}%`}
                    </Typography>
                    <Typography variant="caption" color={c.actionNeeded ? 'error.main' : 'text.secondary'}>
                      {c.actionNeeded ? 'Below 75%: action plan needed' : c.open ? `${c.open} to assess` : c.actions ? `${c.actions} action(s)` : 'Assessed'}
                    </Typography>
                  </CardContent>
                </Card>
              </Grid>
            ))}
          </Grid>
          <Card>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Assessment</TableCell><TableCell>Evidence</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {d.items.filter((i) => i.criterion === crit).map((i) => {
                    const s = stateOf(i.state);
                    return (
                      <TableRow key={i.id}>
                        <TableCell sx={{ maxWidth: 420 }}>
                          <Typography variant="body2">{`${i.code} ${i.statement}`}</Typography>
                          <Typography variant="caption" color="text.secondary">{i.reference}{i.auto ? ' · measured by CIMS' : ''}</Typography>
                        </TableCell>
                        <TableCell>{s ? <Chip size="small" color={s.c} label={s.l} /> : <Chip size="small" variant="outlined" label="To assess" />}</TableCell>
                        <TableCell sx={{ maxWidth: 320 }}>
                          <Typography variant="body2">{i.detail ?? ''}</Typography>
                          {i.responsible && <Typography variant="caption" color="text.secondary">{`Person responsible: ${i.responsible}`}</Typography>}
                          {i.fileName && <Box><Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/standards/assessment-items/${i.id}/evidence`, 'staff', i.fileName!)}>{i.fileName}</Button></Box>}
                        </TableCell>
                        <TableCell align="right">{edit && open && <Button size="small" onClick={() => setItem(i)}>{i.auto ? 'Evidence' : 'Assess'}</Button>}</TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
          <Card sx={{ mt: 2 }}>
            <CardContent sx={{ pb: 0 }}>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography variant="subtitle1" fontWeight={600}>{`Action plan: ${d.criteria.find((c) => c.no === crit)?.name ?? ''}`}</Typography>
                {edit && open && <Button size="small" startIcon={<AddIcon />} onClick={() => setAction({ criterion: crit })}>Add action</Button>}
              </Stack>
            </CardContent>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Action</TableCell><TableCell>Owner</TableCell><TableCell>Due on</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {d.actions.filter((x) => x.criterion === crit).map((x) => (
                    <TableRow key={x.id}>
                      <TableCell>{x.action}{x.note ? <Typography variant="caption" display="block" color="text.secondary">{x.note}</Typography> : null}</TableCell>
                      <TableCell>{x.owner}</TableCell>
                      <TableCell><Typography variant="body2" color={x.overdue ? 'error.main' : undefined}>{formatDate(x.dueOn)}</Typography></TableCell>
                      <TableCell><Chip size="small" color={x.status === 'DONE' ? 'success' : x.overdue ? 'error' : 'default'} label={x.status === 'DONE' ? `Done ${formatDate(x.doneOn ?? '')}` : x.overdue ? 'Overdue' : 'Not done yet'} /></TableCell>
                      <TableCell align="right">{edit && <Button size="small" onClick={() => setAction({ criterion: crit, a: x })}>Update</Button>}</TableCell>
                    </TableRow>
                  ))}
                  {!d.actions.some((x) => x.criterion === crit) && <TableRow><TableCell colSpan={5}>No actions for this criterion.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
        </>
      )}
      {item && <ItemDialog i={item} onClose={() => setItem(null)} onSaved={(x) => { set(x); setItem(null); }} />}
      {action && current && <ActionDialog assessmentId={current} criterion={action.criterion} a={action.a} onClose={() => setAction(null)} onSaved={(x) => { set(x); setAction(null); }} />}
    </Box>
  );
}

function ItemDialog({ i, onClose, onSaved }: { i: AItem; onClose: () => void; onSaved: (a: AssessmentData) => void }) {
  const [f, setF] = useState({ state: i.state ?? '', detail: i.detail ?? '', responsible: i.responsible ?? '' });
  const [file, setFile] = useState<File | null>(null);
  const save = useMutation({
    mutationFn: async () => {
      let r = await api<AssessmentData>(`/api/standards/assessment-items/${i.id}`, { ...staff, method: 'PUT',
        body: { state: i.auto ? i.state : (f.state || null), detail: f.detail, responsible: f.responsible } });
      if (file) {
        const form = new FormData();
        form.append('file', file);
        r = await uploadForm<AssessmentData>(`/api/standards/assessment-items/${i.id}/evidence`, 'staff', form, 'POST');
      }
      return r;
    },
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{`${i.code} ${i.statement}`}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 0.5 }}>
          {i.auto
            ? <Alert severity="info">{`Measured by CIMS: ${i.detail ?? ''}. Correct the records it reads, then measure again.`}</Alert>
            : (
              <TextField select size="small" label="Assessment" value={f.state} onChange={(e) => setF({ ...f, state: e.target.value })}>
                {STATES.map((x) => <MenuItem key={x.v} value={x.v ?? ''}>{x.l}</MenuItem>)}
              </TextField>
            )}
          {!i.auto && <TextField size="small" multiline minRows={2} label="Evidence (what was seen, where it is kept)" value={f.detail} onChange={(e) => setF({ ...f, detail: e.target.value })} />}
          <TextField size="small" label="Person responsible" value={f.responsible} onChange={(e) => setF({ ...f, responsible: e.target.value })} />
          <Button component="label" variant="outlined" startIcon={<DownloadIcon sx={{ transform: 'rotate(180deg)' }} />}>
            {file ? file.name : i.fileName ? `Replace ${i.fileName}` : 'Attach evidence'}
            <input type="file" style={{ position: 'absolute', width: 1, height: 1, opacity: 0 }} onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ActionDialog({ assessmentId, criterion, a, onClose, onSaved }: { assessmentId: number; criterion: number; a?: AAction; onClose: () => void; onSaved: (x: AssessmentData) => void }) {
  const month = new Date(Date.now() + 30 * 864e5).toISOString().slice(0, 10);
  const [f, setF] = useState({ action: a?.action ?? '', owner: a?.owner ?? '', dueOn: a?.dueOn ?? month, done: a?.status === 'DONE', note: a?.note ?? '' });
  const save = useMutation({
    mutationFn: () => a
      ? api<AssessmentData>(`/api/standards/actions/${a.id}`, { ...staff, method: 'PUT', body: { action: f.action, owner: f.owner, dueOn: f.dueOn, status: f.done ? 'DONE' : 'OPEN', note: f.note } })
      : api<AssessmentData>(`/api/standards/assessments/${assessmentId}/actions`, { ...staff, method: 'POST', body: { criterion, action: f.action, owner: f.owner, dueOn: f.dueOn, note: f.note } }),
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{a ? 'Update the action' : 'Add an action'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 0.5 }}>
          <TextField size="small" multiline minRows={2} label="Action" value={f.action} onChange={(e) => setF({ ...f, action: e.target.value })} />
          <TextField size="small" label="Owner" value={f.owner} onChange={(e) => setF({ ...f, owner: e.target.value })} />
          <TextField size="small" type="date" label="Due on" slotProps={{ inputLabel: { shrink: true } }} value={f.dueOn} onChange={(e) => setF({ ...f, dueOn: e.target.value })}
            helperText="NACTVET expects the plan within one month of the assessment" />
          <RemarkField field="quality.action" size="small" label="Note" value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} />
          {a && <FormControlLabel control={<Switch checked={f.done} onChange={(e) => setF({ ...f, done: e.target.checked })} />} label="Done" />}
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ b133: annual returns (section 1.2.7)

export function ReturnsTab() {
  const years = useQuery({ queryKey: ['standards', 'return-years'], queryFn: () => api<{ id: number; code: string; current: boolean }[]>('/api/standards/annual-returns/years', staff) });
  const [year, setYear] = useState<number | ''>('');
  const y = year || years.data?.find((x) => x.current)?.id || years.data?.[0]?.id;
  const code = years.data?.find((x) => x.id === y)?.code ?? '';
  const get = useMutation({ mutationFn: () => download(`/api/standards/annual-returns.xlsx?academicYearId=${y}`, 'staff', `nactvet-annual-returns-${code.replace('/', '-')}.xlsx`) });
  return (
    <Card>
      <CardContent>
        <Typography variant="subtitle1" fontWeight={600}>Annual returns to NACTVET</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 2 }}>
          One workbook for the year, a sheet for each item NACTVET's standards list: admissions, staff, programmes and enrolment, industry links,
          graduation and employment, infrastructure, examination results and quality assurance. Attach the year's timetable separately.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
          <TextField select size="small" label="Academic year" value={y ?? ''} onChange={(e) => setYear(Number(e.target.value))} sx={{ minWidth: 200 }}>
            {(years.data ?? []).map((x) => <MenuItem key={x.id} value={x.id}>{x.code}</MenuItem>)}
          </TextField>
          <Button variant="contained" startIcon={<DownloadIcon />} disabled={!y || get.isPending} onClick={() => get.mutate()}>Download the workbook</Button>
        </Stack>
        <Box sx={{ mt: 1.5 }}><ErrorAlert error={years.error ?? get.error} /></Box>
      </CardContent>
    </Card>
  );
}
