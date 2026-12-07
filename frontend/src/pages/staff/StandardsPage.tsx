import AddIcon from '@mui/icons-material/Add';
import DownloadIcon from '@mui/icons-material/Download';
import EditIcon from '@mui/icons-material/EditOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem,
  Stack, Switch, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDate, formatTzs, uploadForm } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { useRoles } from './MarksPages';
import {
  AppraisalTab, EvidenceTab, FacilitiesTab, GovernanceTab, IncomeTab, OnlineInfoTab, QaCommitteeTab, ResearchTab,
} from './StandardsRegisters';
import { RemarkField } from '../../components/RemarkField';

/**
 * NACTVET's Standards for TVET in Tanzania (2025), phases 1 and 2 (b132): admission capacity by Appendix 3, trainer and technician
 * ratios, the trainer compliance register, external examiners, attachment MoUs and insurance, and NACTVET's quality assurance fee.
 */
const staff = { realm: 'staff' as const };
const QA = ['INSTITUTION_ADMIN', 'QUALITY_ASSURANCE_OFFICER'];
const CAPACITY = [...QA, 'DEPUTY_PRINCIPAL_ACADEMIC'];
const TRAINERS = [...QA, 'HR_OFFICER'];
const EXAMINERS = [...QA, 'EXAMINATIONS_OFFICER', 'DEPUTY_PRINCIPAL_ACADEMIC'];
const ATTACHMENT = [...QA, 'IPT_COORDINATOR'];

interface Check { state: 'OK' | 'WARNING' | 'MISSING'; detail: string }
interface Limit { name: string; value: number | null; working: string }
interface CapacityRow {
  programmeId: number; code: string; name: string; awardFamily: string; level: number; department: string; practical: boolean;
  seats: number | null; spacePerStudent: number | null; equipment: number | null; equipmentPerStudent: number | null; trainersGiven: number | null;
  trainersInCims: number; placements: number | null; ratio: number; limits: Limit[]; capacity: number | null; limitedBy: string | null;
  windowCapacity: number | null; window: string | null; enrolled: number; note: string | null;
}
interface Trainer {
  staffId: number; staffNo: string; name: string; department: string | null; highestQualification: string | null; levelTaught: number | null;
  licenceNo: string | null; licenceExpiresOn: string | null; industryMonths: number | null; trainingDays: number; attachmentDays: number;
  licence: Check; qualification: Check; industry: Check; training: Check; attachment: Check; compliant: boolean;
}
interface Development { id: number; kind: string; title: string; provider: string | null; startsOn: string; endsOn: string; days: number }
interface Report { id: number; academicYear: string; receivedOn: string; sentToNactvetOn: string | null; note: string | null; fileName: string | null }
interface Examiner {
  id: number; fullName: string; institution: string; specialisation: string | null; phone: string | null; email: string | null; departmentId: number | null;
  department: string | null; programmes: string | null; nactvetApproval: string | null; approvedOn: string | null; termNo: number; termStartsOn: string;
  termEndsOn: string; active: boolean; reports: Report[]; problems: string[];
}
interface Organisation { id: number; name: string; region: string | null; places: number | null; mouSignedOn: string | null; mouExpiresOn: string | null; active: boolean; mou: Check }
interface Placement { id: number; student: string; registrationNo: string; programme: string | null; organisation: string; startsOn: string | null; insured: boolean; insuranceRef: string | null }
interface Attachment { periodId: number | null; period: string | null; guaranteedPlaces: number; studentsInPeriod: number; organisations: Organisation[]; placements: Placement[]; insured: number }
interface Settings {
  practicalRatio: number; otherRatio: number; technicianPracticalRatio: number; technicianOtherRatio: number; trainerRule: 'TIMES' | 'DIVIDED';
  licenceYears: number; licenceAlertDays: number; cpdDaysRequired: number; cpdWindowYears: number; attachmentDaysRequired: number;
  industryMonthsRequired: number; mouMinYears: number; examinerTermYears: number; examinerMaxTerms: number; qaFeePerTrainee: number | null; updatedByName: string | null;
}
interface Summary {
  semester: string | null; programmes: number; programmesOverCapacity: number; programmesWithoutFigures: number; trainers: number; trainersCompliant: number;
  licencesToRenew: number; ratiosOver: number; examiners: number; examinersWithProblems: number; organisationsWithoutMou: number; placementsUninsured: number;
  qaFee: number | null;
}
interface Ratios {
  semester: string | null;
  programmes: { programmeId: number; code: string; name: string; practical: boolean; students: number; trainers: number; limit: number; ok: boolean }[];
  departments: { departmentId: number; department: string; students: number; technicians: number; limit: number; practical: boolean; ok: boolean }[];
}
interface QaFee { academicYear: string | null; trainees: number; perTrainee: number | null; total: number | null; byProgramme: { code: string; name: string; trainees: number }[] }

const COLOR: Record<string, 'success' | 'warning' | 'error'> = { OK: 'success', WARNING: 'warning', MISSING: 'error' };
const num = (v: string) => (v.trim() === '' ? null : Number(v));
const str = (v: number | null | undefined) => (v == null ? '' : String(v));

function CheckChip({ c, label }: { c: Check; label: string }) {
  return (
    <Tooltip title={c.detail}>
      <Chip size="small" variant={c.state === 'OK' ? 'outlined' : 'filled'} color={COLOR[c.state]} label={label} />
    </Tooltip>
  );
}

export default function StandardsPage() {
  const [tab, setTab] = useState(0);
  return (
    <Box>
      <PageTitle title="NACTVET standards"
        subtitle="Where the college stands on NACTVET's Standards for TVET in Tanzania (2025): what CIMS can measure from its own records." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ mb: 2.5 }}>
        <Tab label="Overview" /><Tab label="Admission capacity" /><Tab label="Ratios" /><Tab label="Trainers" />
        <Tab label="External examiners" /><Tab label="Industrial attachment" /><Tab label="QA fee and settings" />
        <Tab label="Self-assessment" /><Tab label="Annual returns" />
        <Tab label="Governance" /><Tab label="QA committee" /><Tab label="Employers and curricula" />
        <Tab label="Facilities" /><Tab label="Staff appraisal" /><Tab label="Information online" /><Tab label="Research and links" />
        <Tab label="Income and QA fee" />
      </Tabs>
      {tab === 0 && <Overview go={setTab} />}
      {tab === 1 && <CapacityTab />}
      {tab === 2 && <RatiosTab />}
      {tab === 3 && <TrainersTab />}
      {tab === 4 && <ExaminersTab />}
      {tab === 5 && <AttachmentTab />}
      {tab === 6 && <SettingsTab />}
      {tab === 7 && <AssessmentTab />}
      {tab === 8 && <ReturnsTab />}
      {tab === 9 && <GovernanceTab />}
      {tab === 10 && <QaCommitteeTab />}
      {tab === 11 && <EvidenceTab />}
      {tab === 12 && <FacilitiesTab />}
      {tab === 13 && <AppraisalTab />}
      {tab === 14 && <OnlineInfoTab />}
      {tab === 15 && <ResearchTab />}
      {tab === 16 && <IncomeTab />}
    </Box>
  );
}

function Overview({ go }: { go: (t: number) => void }) {
  const q = useQuery({ queryKey: ['standards', 'summary'], queryFn: () => api<Summary>('/api/standards/summary', staff) });
  if (q.isLoading) return <Loading />;
  const s = q.data;
  if (!s) return <ErrorAlert error={q.error} />;
  const tiles: { label: string; value: string; bad: boolean; tab: number; hint: string }[] = [
    { label: 'Programmes over capacity', value: String(s.programmesOverCapacity), bad: s.programmesOverCapacity > 0, tab: 1,
      hint: `${s.programmesWithoutFigures} of ${s.programmes} programme(s) still need their figures` },
    { label: 'Ratios over the limit', value: String(s.ratiosOver), bad: s.ratiosOver > 0, tab: 2, hint: s.semester ? `For ${s.semester}` : 'No semester yet' },
    { label: 'Trainers compliant', value: `${s.trainersCompliant} of ${s.trainers}`, bad: s.trainersCompliant < s.trainers, tab: 3,
      hint: `${s.licencesToRenew} licence(s) missing, expired or due` },
    { label: 'External examiners to see to', value: String(s.examinersWithProblems), bad: s.examinersWithProblems > 0, tab: 4, hint: `${s.examiners} active` },
    { label: 'Organisations without a valid MoU', value: String(s.organisationsWithoutMou), bad: s.organisationsWithoutMou > 0, tab: 5,
      hint: `${s.placementsUninsured} placement(s) not insured` },
    { label: 'NACTVET QA fee this year', value: s.qaFee == null ? 'Rate not set' : formatTzs(s.qaFee), bad: s.qaFee == null, tab: 6, hint: 'Per enrolled trainee' },
  ];
  return (
    <Grid container spacing={2}>
      {tiles.map((t) => (
        <Grid key={t.label} size={{ xs: 12, sm: 6, md: 4 }}>
          <Card sx={{ cursor: 'pointer', height: '100%' }} onClick={() => go(t.tab)}>
            <CardContent>
              <Typography variant="body2" color="text.secondary">{t.label}</Typography>
              <Typography variant="h5" fontWeight={700} color={t.bad ? 'warning.main' : 'success.main'} sx={{ my: 0.5 }}>{t.value}</Typography>
              <Typography variant="caption" color="text.secondary">{t.hint}</Typography>
            </CardContent>
          </Card>
        </Grid>
      ))}
    </Grid>
  );
}

// ------------------------------------------------------------------ Appendix 3

function CapacityTab() {
  const allowed = useRoles();
  const edit = allowed(CAPACITY);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['standards', 'capacity'], queryFn: () => api<CapacityRow[]>('/api/standards/capacity', staff) });
  const [open, setOpen] = useState<CapacityRow | null>(null);
  if (q.isLoading) return <Loading />;
  return (
    <Box>
      <Alert severity="info" sx={{ mb: 2 }}>
        Appendix 3: a programme can admit the smallest of what its rooms (seats ÷ space per student), trainers (trainers and the trainer-to-trainee
        ratio), equipment (equipment ÷ equipment per student) and attachment places allow. CIMS counts the trainers teaching the programme this
        semester; give a number to replace it.
      </Alert>
      <ErrorAlert error={q.error} />
      <Card>
        <TableContainer>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>Programme</TableCell><TableCell>Limits</TableCell><TableCell align="right">Capacity</TableCell>
                <TableCell align="right">Admission window</TableCell><TableCell align="right">Enrolled now</TableCell><TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {(q.data ?? []).map((r) => {
                const over = r.capacity != null && r.windowCapacity != null && r.windowCapacity > r.capacity;
                return (
                  <TableRow key={r.programmeId}>
                    <TableCell>
                      <Typography variant="body2" fontWeight={600}>{r.code ? `${r.code} · ` : ''}{r.name}</Typography>
                      <Typography variant="caption" color="text.secondary">{r.department} · {r.practical ? 'with practicals' : 'no practicals'}</Typography>
                    </TableCell>
                    <TableCell>
                      <Stack direction="row" spacing={0.5} flexWrap="wrap" useFlexGap>
                        {r.limits.map((l) => (
                          <Tooltip key={l.name} title={l.working}>
                            <Chip size="small" variant={l.name === r.limitedBy ? 'filled' : 'outlined'} color={l.value == null ? 'default' : l.name === r.limitedBy ? 'primary' : 'default'}
                              label={`${l.name}: ${l.value ?? '?'}`} />
                          </Tooltip>
                        ))}
                      </Stack>
                    </TableCell>
                    <TableCell align="right">
                      <Typography variant="body2" fontWeight={700}>{r.capacity ?? '-'}</Typography>
                      {r.limitedBy && <Typography variant="caption" color="text.secondary">{`by ${r.limitedBy.toLowerCase()}`}</Typography>}
                    </TableCell>
                    <TableCell align="right">
                      {r.windowCapacity != null ? (
                        <Tooltip title={r.window ?? ''}>
                          <Chip size="small" color={over ? 'error' : 'default'} label={over ? `${r.windowCapacity}: over by ${r.windowCapacity - (r.capacity ?? 0)}` : String(r.windowCapacity)} />
                        </Tooltip>
                      ) : '-'}
                    </TableCell>
                    <TableCell align="right">{r.enrolled}</TableCell>
                    <TableCell align="right">{edit && <IconButton size="small" aria-label="Change" onClick={() => setOpen(r)}><EditIcon fontSize="small" /></IconButton>}</TableCell>
                  </TableRow>
                );
              })}
              {!q.data?.length && <TableRow><TableCell colSpan={6}>No programmes yet.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </Card>
      {open && <CapacityDialog row={open} onClose={() => setOpen(null)} onSaved={(rows) => { qc.setQueryData(['standards', 'capacity'], rows); qc.invalidateQueries({ queryKey: ['standards', 'summary'] }); setOpen(null); }} />}
    </Box>
  );
}

function CapacityDialog({ row, onClose, onSaved }: { row: CapacityRow; onClose: () => void; onSaved: (rows: CapacityRow[]) => void }) {
  const [f, setF] = useState({
    practical: row.practical, seats: str(row.seats), spacePerStudent: str(row.spacePerStudent), equipment: str(row.equipment),
    equipmentPerStudent: str(row.equipmentPerStudent), trainers: str(row.trainersGiven), placements: str(row.placements), note: row.note ?? '',
  });
  const save = useMutation({
    mutationFn: () => api<CapacityRow[]>(`/api/standards/capacity/${row.programmeId}`, { ...staff, method: 'PUT', body: {
      practical: f.practical, seats: num(f.seats), spacePerStudent: num(f.spacePerStudent), equipment: num(f.equipment),
      equipmentPerStudent: num(f.equipmentPerStudent), trainers: num(f.trainers), placements: num(f.placements), note: f.note } }),
    onSuccess: onSaved,
  });
  const field = (k: keyof typeof f, label: string, help?: string) => (
    <TextField fullWidth size="small" type="number" label={label} helperText={help} value={f[k] as string} onChange={(e) => setF({ ...f, [k]: e.target.value })} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{`Admission capacity: ${row.name}`}</DialogTitle>
      <DialogContent>
        <FormControlLabel sx={{ mb: 1 }} control={<Switch checked={f.practical} onChange={(e) => setF({ ...f, practical: e.target.checked })} />}
          label="Programme with practical components (trainer ratio 1:20; otherwise 1:45)" />
        <Grid container spacing={2}>
          <Grid size={6}>{field('seats', 'Seats or workstations (I)')}</Grid>
          <Grid size={6}>{field('spacePerStudent', 'Space per student (S)')}</Grid>
          <Grid size={6}>{field('equipment', 'Equipment available (M)')}</Grid>
          <Grid size={6}>{field('equipmentPerStudent', 'Equipment per student (Ms)')}</Grid>
          <Grid size={6}>{field('trainers', 'Trainers (T)', `Empty: ${row.trainersInCims} teaching this semester, as CIMS counts`)}</Grid>
          <Grid size={6}>{field('placements', 'Guaranteed attachment places (P)')}</Grid>
          <Grid size={12}><RemarkField field="quality.capacity" fullWidth size="small" label="Note" value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></Grid>
        </Grid>
        <Box sx={{ mt: 1.5 }}><ErrorAlert error={save.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ ratios

function RatiosTab() {
  const q = useQuery({ queryKey: ['standards', 'ratios'], queryFn: () => api<Ratios>('/api/standards/ratios', staff) });
  if (q.isLoading) return <Loading />;
  const r = q.data;
  return (
    <Stack spacing={2.5}>
      <ErrorAlert error={q.error} />
      {r && (
        <>
          <Typography variant="body2" color="text.secondary">
            {r.semester ? `Approved registrations of ${r.semester}. Trainers are the lecturers of the modules the programme's students take; a lecturer who teaches several programmes counts in each.` : 'No semester with registrations yet.'}
          </Typography>
          <Card>
            <CardContent sx={{ pb: 0 }}><Typography variant="subtitle1" fontWeight={600}>Trainees per trainer</Typography></CardContent>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Programme</TableCell><TableCell align="right">Trainees</TableCell><TableCell align="right">Trainers</TableCell><TableCell align="right">Limit</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {r.programmes.map((p) => (
                    <TableRow key={p.programmeId}>
                      <TableCell>{p.code ? `${p.code} · ` : ''}{p.name}</TableCell>
                      <TableCell align="right">{p.students}</TableCell><TableCell align="right">{p.trainers}</TableCell>
                      <TableCell align="right">{`1:${p.limit}`}</TableCell>
                      <TableCell align="right"><Chip size="small" color={p.ok ? 'success' : 'error'} variant={p.ok ? 'outlined' : 'filled'}
                        label={p.trainers ? `1:${Math.ceil(p.students / p.trainers)}` : 'No trainer'} /></TableCell>
                    </TableRow>
                  ))}
                  {!r.programmes.length && <TableRow><TableCell colSpan={5}>No registrations this semester.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
          <Card>
            <CardContent sx={{ pb: 0 }}><Typography variant="subtitle1" fontWeight={600}>Trainees per technician</Typography></CardContent>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Department</TableCell><TableCell align="right">Trainees</TableCell><TableCell align="right">Technicians</TableCell><TableCell align="right">Limit</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {r.departments.map((d) => (
                    <TableRow key={d.departmentId}>
                      <TableCell>{d.department}</TableCell>
                      <TableCell align="right">{d.students}</TableCell><TableCell align="right">{d.technicians}</TableCell>
                      <TableCell align="right">{`1:${d.limit}`}</TableCell>
                      <TableCell align="right"><Chip size="small" color={d.ok ? 'success' : 'error'} variant={d.ok ? 'outlined' : 'filled'}
                        label={d.technicians ? `1:${Math.ceil(d.students / d.technicians)}` : 'No technician'} /></TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
        </>
      )}
    </Stack>
  );
}

// ------------------------------------------------------------------ Std 2: trainers

function TrainersTab() {
  const allowed = useRoles();
  const edit = allowed(TRAINERS);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['standards', 'trainers'], queryFn: () => api<Trainer[]>('/api/standards/trainers', staff) });
  const [open, setOpen] = useState<Trainer | null>(null);
  const [only, setOnly] = useState(false);
  if (q.isLoading) return <Loading />;
  const rows = (q.data ?? []).filter((t) => !only || !t.compliant);
  return (
    <Box>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">
          Academic staff against Std 2: a NACTVET trainer licence, a qualification one level above the level taught, industry experience,
          continuous training and a yearly industrial attachment. Point at a chip for the detail.
        </Typography>
        <FormControlLabel control={<Switch checked={only} onChange={(e) => setOnly(e.target.checked)} />} label="Only those to see to" sx={{ flexShrink: 0 }} />
      </Stack>
      <ErrorAlert error={q.error} />
      <Card>
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Trainer</TableCell><TableCell>Licence</TableCell><TableCell>Checks</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {rows.map((t) => (
                <TableRow key={t.staffId}>
                  <TableCell>
                    <Typography variant="body2" fontWeight={600}>{t.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{t.staffNo}{t.department ? ` · ${t.department}` : ''}{t.levelTaught ? ` · teaches NTA Level ${t.levelTaught}` : ''}</Typography>
                  </TableCell>
                  <TableCell>
                    <Typography variant="body2">{t.licenceNo ?? '-'}</Typography>
                    {t.licenceExpiresOn && <Typography variant="caption" color="text.secondary">{`to ${formatDate(t.licenceExpiresOn)}`}</Typography>}
                  </TableCell>
                  <TableCell>
                    <Stack direction="row" spacing={0.5} flexWrap="wrap" useFlexGap>
                      <CheckChip c={t.licence} label="Licence" /><CheckChip c={t.qualification} label="Qualification" />
                      <CheckChip c={t.industry} label="Industry" /><CheckChip c={t.training} label="Training" /><CheckChip c={t.attachment} label="Industrial attachment" />
                    </Stack>
                  </TableCell>
                  <TableCell align="right"><Button size="small" onClick={() => setOpen(t)}>{edit ? 'Update' : 'View'}</Button></TableCell>
                </TableRow>
              ))}
              {!rows.length && <TableRow><TableCell colSpan={4}>{only ? 'Every trainer meets the standard.' : 'No academic staff in HR records yet.'}</TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </Card>
      {open && <TrainerDialog t={open} edit={edit} onClose={() => setOpen(null)}
        onSaved={(rows) => { qc.setQueryData(['standards', 'trainers'], rows); qc.invalidateQueries({ queryKey: ['standards', 'summary'] }); setOpen(rows.find((x) => x.staffId === open.staffId) ?? null); }} />}
    </Box>
  );
}

function TrainerDialog({ t, edit, onClose, onSaved }: { t: Trainer; edit: boolean; onClose: () => void; onSaved: (rows: Trainer[]) => void }) {
  const qc = useQueryClient();
  const [f, setF] = useState({ licenceNo: t.licenceNo ?? '', licenceExpiresOn: t.licenceExpiresOn ?? '', months: str(t.industryMonths) });
  const [d, setD] = useState({ kind: 'TRAINING', title: '', provider: '', startsOn: '', endsOn: '', days: '' });
  const dev = useQuery({ queryKey: ['standards', 'development', t.staffId], queryFn: () => api<Development[]>(`/api/standards/trainers/${t.staffId}/development`, staff) });
  const refresh = () => { qc.invalidateQueries({ queryKey: ['standards', 'development', t.staffId] }); api<Trainer[]>('/api/standards/trainers', staff).then(onSaved); };
  const save = useMutation({
    mutationFn: () => api<Trainer[]>(`/api/standards/trainers/${t.staffId}`, { ...staff, method: 'PUT', body: {
      licenceNo: f.licenceNo, licenceExpiresOn: f.licenceExpiresOn || null, industryExperienceMonths: num(f.months) } }),
    onSuccess: onSaved,
  });
  const add = useMutation({
    mutationFn: () => api<Development[]>(`/api/standards/trainers/${t.staffId}/development`, { ...staff, method: 'POST', body: {
      kind: d.kind, title: d.title, provider: d.provider, startsOn: d.startsOn || null, endsOn: d.endsOn || null, days: num(d.days) } }),
    onSuccess: () => { setD({ kind: d.kind, title: '', provider: '', startsOn: '', endsOn: '', days: '' }); refresh(); },
  });
  const remove = useMutation({ mutationFn: (id: number) => api(`/api/standards/development/${id}`, { ...staff, method: 'DELETE' }), onSuccess: refresh });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{t.name}</DialogTitle>
      <DialogContent>
        <Stack direction="row" spacing={0.5} flexWrap="wrap" useFlexGap sx={{ mb: 2 }}>
          {[t.licence, t.qualification, t.industry, t.training, t.attachment].map((c) => (
            <Chip key={c.detail} size="small" color={COLOR[c.state]} variant={c.state === 'OK' ? 'outlined' : 'filled'} label={c.detail} />
          ))}
        </Stack>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" label="NACTVET trainer licence number" disabled={!edit} value={f.licenceNo} onChange={(e) => setF({ ...f, licenceNo: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" type="date" label="Licence expires on" slotProps={{ inputLabel: { shrink: true } }} disabled={!edit} value={f.licenceExpiresOn} onChange={(e) => setF({ ...f, licenceExpiresOn: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" type="number" label="Months of industry experience" disabled={!edit} value={f.months} onChange={(e) => setF({ ...f, months: e.target.value })} /></Grid>
        </Grid>
        {edit && <Box sx={{ mt: 1.5, textAlign: 'right' }}><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save licence and experience</Button></Box>}
        <ErrorAlert error={save.error} />
        <Typography variant="subtitle2" sx={{ mt: 3, mb: 1 }}>Training and industrial attachment</Typography>
        <Table size="small">
          <TableHead><TableRow><TableCell>Kind</TableCell><TableCell>Title</TableCell><TableCell>Dates</TableCell><TableCell align="right">Days</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(dev.data ?? []).map((x) => (
              <TableRow key={x.id}>
                <TableCell>{x.kind === 'TRAINING' ? 'Training' : 'Industrial attachment'}</TableCell>
                <TableCell>{x.title}{x.provider ? ` (${x.provider})` : ''}</TableCell>
                <TableCell>{`${formatDate(x.startsOn)} to ${formatDate(x.endsOn)}`}</TableCell>
                <TableCell align="right">{x.days}</TableCell>
                <TableCell align="right">{edit && <Button size="small" color="error" disabled={remove.isPending} onClick={() => remove.mutate(x.id)}>Remove</Button>}</TableCell>
              </TableRow>
            ))}
            {!dev.data?.length && <TableRow><TableCell colSpan={5}>None recorded.</TableCell></TableRow>}
          </TableBody>
        </Table>
        {edit && (
          <Grid container spacing={1.5} sx={{ mt: 1 }}>
            <Grid size={{ xs: 12, sm: 2 }}>
              <TextField select fullWidth size="small" label="Kind" value={d.kind} onChange={(e) => setD({ ...d, kind: e.target.value })}>
                <MenuItem value="TRAINING">Training</MenuItem><MenuItem value="ATTACHMENT">Industrial attachment</MenuItem>
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" label="Title" value={d.title} onChange={(e) => setD({ ...d, title: e.target.value })} /></Grid>
            <Grid size={{ xs: 12, sm: 3 }}><TextField fullWidth size="small" label="Provider or company" value={d.provider} onChange={(e) => setD({ ...d, provider: e.target.value })} /></Grid>
            <Grid size={{ xs: 6, sm: 3 }}><TextField fullWidth size="small" type="number" label="Days (empty: the dates)" value={d.days} onChange={(e) => setD({ ...d, days: e.target.value })} /></Grid>
            <Grid size={{ xs: 6, sm: 4 }}><TextField fullWidth size="small" type="date" label="From" slotProps={{ inputLabel: { shrink: true } }} value={d.startsOn} onChange={(e) => setD({ ...d, startsOn: e.target.value })} /></Grid>
            <Grid size={{ xs: 6, sm: 4 }}><TextField fullWidth size="small" type="date" label="To" slotProps={{ inputLabel: { shrink: true } }} value={d.endsOn} onChange={(e) => setD({ ...d, endsOn: e.target.value })} /></Grid>
            <Grid size={{ xs: 6, sm: 4 }}><Button fullWidth startIcon={<AddIcon />} variant="outlined" disabled={add.isPending} onClick={() => add.mutate()}>Add</Button></Grid>
          </Grid>
        )}
        <ErrorAlert error={add.error ?? remove.error ?? dev.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ Std 3 Part III: external examiners

const EMPTY_EXAMINER = { fullName: '', institution: '', specialisation: '', phone: '', email: '', programmes: '', nactvetApproval: '', approvedOn: '', termNo: '1', termStartsOn: '', termEndsOn: '', active: true };

function ExaminersTab() {
  const allowed = useRoles();
  const edit = allowed(EXAMINERS);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['standards', 'examiners'], queryFn: () => api<Examiner[]>('/api/standards/examiners', staff) });
  const [open, setOpen] = useState<Examiner | 'new' | null>(null);
  const [reportFor, setReportFor] = useState<Examiner | null>(null);
  const [dlError, setDlError] = useState<unknown>(null);
  const saved = (rows: Examiner[]) => { qc.setQueryData(['standards', 'examiners'], rows); qc.invalidateQueries({ queryKey: ['standards', 'summary'] }); };
  if (q.isLoading) return <Loading />;
  return (
    <Box>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">
          External examiners approved by NACTVET, appointed for three years and at most two terms; their yearly reports go to NACTVET.
        </Typography>
        {edit && <Button startIcon={<AddIcon />} variant="contained" sx={{ flexShrink: 0 }} onClick={() => setOpen('new')}>Add examiner</Button>}
      </Stack>
      <ErrorAlert error={q.error ?? dlError} />
      <Card>
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Examiner</TableCell><TableCell>Term</TableCell><TableCell>Reports</TableCell><TableCell>To see to</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {(q.data ?? []).map((e) => (
                <TableRow key={e.id} sx={{ opacity: e.active ? 1 : 0.6 }}>
                  <TableCell>
                    <Typography variant="body2" fontWeight={600}>{e.fullName}</Typography>
                    <Typography variant="caption" color="text.secondary">{e.institution}{e.programmes ? ` · ${e.programmes}` : ''}</Typography>
                  </TableCell>
                  <TableCell>{`Term ${e.termNo}: ${formatDate(e.termStartsOn)} to ${formatDate(e.termEndsOn)}`}</TableCell>
                  <TableCell>
                    {e.reports.map((r) => (
                      <Chip key={r.id} size="small" sx={{ mr: 0.5, mb: 0.5 }} variant="outlined" color={r.sentToNactvetOn ? 'success' : 'warning'}
                        label={r.academicYear} onClick={r.fileName ? () => download(`/api/standards/examiner-reports/${r.id}/file`, 'staff', r.fileName!).catch(setDlError) : undefined} />
                    ))}
                    {edit && <Button size="small" onClick={() => setReportFor(e)}>Add report</Button>}
                  </TableCell>
                  <TableCell>
                    {e.problems.length ? e.problems.map((p) => <Typography key={p} variant="body2" color="warning.main">{p}</Typography>) : <Typography variant="body2" color="success.main">Nothing</Typography>}
                  </TableCell>
                  <TableCell align="right">{edit && <IconButton size="small" aria-label="Change" onClick={() => setOpen(e)}><EditIcon fontSize="small" /></IconButton>}</TableCell>
                </TableRow>
              ))}
              {!q.data?.length && <TableRow><TableCell colSpan={5}>No external examiners recorded yet.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </Card>
      {open && <ExaminerDialog e={open === 'new' ? null : open} onClose={() => setOpen(null)} onSaved={(rows) => { saved(rows); setOpen(null); }} />}
      {reportFor && <ReportDialog e={reportFor} onClose={() => setReportFor(null)} onSaved={(rows) => { saved(rows); setReportFor(null); }} />}
    </Box>
  );
}

function ExaminerDialog({ e, onClose, onSaved }: { e: Examiner | null; onClose: () => void; onSaved: (rows: Examiner[]) => void }) {
  const [f, setF] = useState(e ? {
    fullName: e.fullName, institution: e.institution, specialisation: e.specialisation ?? '', phone: e.phone ?? '', email: e.email ?? '',
    programmes: e.programmes ?? '', nactvetApproval: e.nactvetApproval ?? '', approvedOn: e.approvedOn ?? '', termNo: String(e.termNo),
    termStartsOn: e.termStartsOn, termEndsOn: e.termEndsOn, active: e.active,
  } : EMPTY_EXAMINER);
  const save = useMutation({
    mutationFn: () => api<Examiner[]>(e ? `/api/standards/examiners/${e.id}` : '/api/standards/examiners', { ...staff, method: e ? 'PUT' : 'POST', body: {
      ...f, approvedOn: f.approvedOn || null, termStartsOn: f.termStartsOn || null, termEndsOn: f.termEndsOn || null, termNo: Number(f.termNo) } }),
    onSuccess: onSaved,
  });
  const t = (k: keyof typeof f, label: string, type = 'text') => (
    <TextField fullWidth size="small" type={type} label={label} slotProps={type === 'date' ? { inputLabel: { shrink: true } } : undefined}
      value={f[k] as string} onChange={(x) => setF({ ...f, [k]: x.target.value })} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{e ? e.fullName : 'Add external examiner'}</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid size={{ xs: 12, sm: 6 }}>{t('fullName', 'Full name')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('institution', 'Institution')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('specialisation', 'Specialisation')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('programmes', 'Programmes examined')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('phone', 'Phone')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('email', 'Email')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('nactvetApproval', 'NACTVET approval reference')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{t('approvedOn', 'Approved on', 'date')}</Grid>
          <Grid size={{ xs: 12, sm: 4 }}>
            <TextField select fullWidth size="small" label="Term" value={f.termNo} onChange={(x) => setF({ ...f, termNo: x.target.value })}>
              <MenuItem value="1">First term</MenuItem><MenuItem value="2">Second term</MenuItem>
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, sm: 4 }}>{t('termStartsOn', 'Term starts', 'date')}</Grid>
          <Grid size={{ xs: 6, sm: 4 }}>{t('termEndsOn', 'Term ends', 'date')}</Grid>
        </Grid>
        {e && <FormControlLabel sx={{ mt: 1 }} control={<Switch checked={f.active} onChange={(x) => setF({ ...f, active: x.target.checked })} />} label="Serving" />}
        <Box sx={{ mt: 1.5 }}><ErrorAlert error={save.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ReportDialog({ e, onClose, onSaved }: { e: Examiner; onClose: () => void; onSaved: (rows: Examiner[]) => void }) {
  const [f, setF] = useState({ academicYear: '', receivedOn: '', sentToNactvetOn: '', note: '' });
  const [file, setFile] = useState<File | null>(null);
  const save = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.append('academicYear', f.academicYear.trim());
      if (f.receivedOn) form.append('receivedOn', f.receivedOn);
      if (f.sentToNactvetOn) form.append('sentToNactvetOn', f.sentToNactvetOn);
      if (f.note) form.append('note', f.note);
      if (file) form.append('file', file);
      return uploadForm<Examiner[]>(`/api/standards/examiners/${e.id}/reports`, 'staff', form, 'POST');
    },
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{`Yearly report: ${e.fullName}`}</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" label="Academic year" placeholder="2025/2026" value={f.academicYear} onChange={(x) => setF({ ...f, academicYear: x.target.value })} /></Grid>
          <Grid size={{ xs: 6, sm: 4 }}><TextField fullWidth size="small" type="date" label="Received on" slotProps={{ inputLabel: { shrink: true } }} value={f.receivedOn} onChange={(x) => setF({ ...f, receivedOn: x.target.value })} /></Grid>
          <Grid size={{ xs: 6, sm: 4 }}><TextField fullWidth size="small" type="date" label="Sent to NACTVET on" slotProps={{ inputLabel: { shrink: true } }} value={f.sentToNactvetOn} onChange={(x) => setF({ ...f, sentToNactvetOn: x.target.value })} /></Grid>
          <Grid size={12}><RemarkField field="quality.yearly-report" fullWidth size="small" multiline minRows={2} label="Note" value={f.note} onChange={(x) => setF({ ...f, note: x.target.value })} /></Grid>
          <Grid size={12}>
            <Button component="label" variant="outlined" startIcon={<DownloadIcon sx={{ transform: 'rotate(180deg)' }} />}>
              {file ? file.name : 'Attach the report (PDF, Word)'}
              <input type="file" style={{ position: 'absolute', width: 1, height: 1, opacity: 0 }} onChange={(x) => setFile(x.target.files?.[0] ?? null)} />
            </Button>
          </Grid>
        </Grid>
        <Box sx={{ mt: 1.5 }}><ErrorAlert error={save.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ Std 3 Part II: attachment

function AttachmentTab() {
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

function SettingsTab() {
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

function AssessmentTab() {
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

function ReturnsTab() {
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
