import { AdmissionsWaiting } from '../../components/WaitingFor';
import { PercentBar } from '../../components/JobProgress';
import { IndexNo, IssueNote } from '../../components/IndexNo';
import CheckCircleIcon from '@mui/icons-material/CheckCircleOutline';
import DownloadIcon from '@mui/icons-material/Download';
import CancelIcon from '@mui/icons-material/HighlightOff';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import FactCheckIcon from '@mui/icons-material/FactCheck';
import SearchIcon from '@mui/icons-material/Search';
import {
  Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, Divider, IconButton, InputAdornment,
  LinearProgress, MenuItem, Stack, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDateTime } from '../../api/client';
import type { AdmissionWindow, EligibilityResult, Qualification } from '../../api/types';
import { ROLES } from '../../auth/access';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { NoPublishedWindow, windowItems } from './selectionWindows';
import { TEACHER_EXAMS, isTeacher } from '../../components/teacherQualifications';
import { NECTA_FIRST_YEAR, graduationYearError, indexError, maskIndex, maskRegistration, maskYear, registrationError, yearError } from '../../components/qualificationRules';
import { useChecks } from '../../components/useChecks';
import { LettersBatch } from './LettersBatch';
import { explainReason } from './reasonExplain';

const staff = { realm: 'staff' as const };
const BASE = '/api/admission/external-eligibility';

type State = 'PENDING' | 'ELIGIBLE' | 'NOT_ELIGIBLE';
interface Row {
  applicationId: number; referenceNo: string; applicantName: string; indexNumber?: string; programme?: string; selectedBy?: string; externalRef?: string;
  state?: State; reasons?: string; checkedAt?: string; checkedBy?: string; status: string;
}
interface Listing { counts: { pending: number; eligible: number; notEligible: number; notChecked: number }; rows: Row[] }
interface Detail { row: Row; applicantId: number; phone?: string; qualifications: Qualification[]; eligibility?: EligibilityResult; editable: boolean }

const STATE: Record<State, { label: string; color: 'info' | 'success' | 'error' }> = {
  PENDING: { label: 'Being checked', color: 'info' }, ELIGIBLE: { label: 'Eligible', color: 'success' }, NOT_ELIGIBLE: { label: 'Not eligible', color: 'error' },
};
const TYPE: Record<Qualification['type'], string> = { CSEE: 'Form Four', ACSEE: 'Form Six', NTA: 'NTA award', NVA: 'NVA award', OTHER: 'Other award',
  GATCE: 'Grade IIIA (GATCE)', GATSCEE: 'Grade A special course (GATSCEE)', DSEE: 'Diploma, secondary education (DSEE)', DTE: 'Diploma, teacher education (DTE)' };

/** The kind of each reason a check gave (b129), in a few words the office can act on. */
export function reasonGroups(reasons?: string | null): string[] {
  if (!reasons) return [];
  return reasons.split(' · ').map((x) => {
    const t = x.trim();
    if (t.startsWith('NECTA has no Form Four')) return 'Form Four not at NECTA';
    if (/^NECTA has no .*(GATCE|GATSCEE|DSEE|DTE)/.test(t)) return 'Teacher certificate not at NECTA';
    if (/not the applicant$/.test(t)) return 'Names differ from NECTA or NACTVET';
    if (/could not be reached/.test(t)) return 'NECTA or NACTVET not reachable: check again';
    if (t.startsWith('NACTVET has no NTA award')) return 'NTA award not at NACTVET';
    if (t.startsWith('Not at your entry level')) return 'Wrong level for the programme';
    if (/no year/.test(t)) return 'Year missing';
    if (t.startsWith('No Form Four index number')) return 'Form Four number missing';
    return 'Entry requirements not met';
  });
}

/** What a reason asks the office to correct at NECTA (b131): the examination, number and year NECTA did not have, or had under other names. */
export interface FixTarget { type: string; indexNumber: string; year: string }

export function fixTarget(reason: string): FixTarget | null {
  const t = reason.trim();
  let m = /^NECTA has no Form Four results for ([SP]\d{4}\/\d{4}) \((\d{4})\)/.exec(t);
  if (m) return { type: 'CSEE', indexNumber: m[1], year: m[2] };
  m = /^NECTA has no .*\((GATCE|GATSCEE|DSEE|DTE)\) results for ([A-Z]\d{4}\/\d{4}) \((\d{4})\)/.exec(t);
  if (m) return { type: m[1], indexNumber: m[2], year: m[3] };
  m = /\((GATCE|GATSCEE|DSEE|DTE)\) ([A-Z]\d{4}\/\d{4}) (?:\((\d{4})\) )?at NECTA is .*, not the applicant$/.exec(t);
  if (m) return { type: m[1], indexNumber: m[2], year: m[3] ?? '' };
  return null;
}

/**
 * Applicants selected by another body (TAMISEMI, the Ministry of Health, a sponsor…): their eligibility is checked against NECTA,
 * NACTVET and the programme's entry requirements before NACTVET verification; only eligible ones are sent. Those not eligible are
 * corrected here and checked again.
 */
export default function ExternalSelectionsPage() {
  const qc = useQueryClient();
  const roles = useSession().user('staff')?.roles ?? [];
  const office = roles.some((r) => r === ROLES.ADMIN || r === ROLES.ADMISSIONS);
  const windows = useQuery({ queryKey: ['staff', 'windows'], queryFn: () => api<AdmissionWindow[]>('/api/admission/windows', staff) });
  const [windowId, setWindowId] = useState('');
  useEffect(() => {
    if (!windowId && windows.data?.length) {
      const live = windows.data.filter((w) => w.state !== 'DRAFT');
      if (live.length) setWindowId(String(live[0].id));
    }
  }, [windows.data, windowId]);
  const [state, setState] = useState('');
  const [fixError, setFixError] = useState<unknown>(null);
  const [q, setQ] = useState('');
  const [search, setSearch] = useState('');
  useEffect(() => { const t = setTimeout(() => setSearch(q.trim()), 300); return () => clearTimeout(t); }, [q]);
  const params = new URLSearchParams({ windowId });
  if (state) params.set('state', state);
  if (search) params.set('q', search);
  const list = useQuery({
    queryKey: ['staff', 'external-eligibility', params.toString()], enabled: !!windowId,
    queryFn: () => api<Listing>(`${BASE}?${params}`, staff),
    refetchInterval: (x) => (x.state.data?.counts.pending ? 3000 : false),
  });
  const checkAll = useMutation({
    mutationFn: () => api<{ checking: number }>(`${BASE}/windows/${windowId}/check`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'external-eligibility'] }),
  });
  const [open, setOpen] = useState<number | null>(null);
  const [fix, setFix] = useState<FixTarget | null>(null);
  const openRow = (id: number, f: FixTarget | null = null) => { setFix(f); setOpen(id); };
  const c = list.data?.counts;
  // b129: the reasons grouped, so the office sees what to fix most and works through one kind at a time
  const [reason, setReason] = useState('');
  const counted = new Map<string, number>();
  for (const r of list.data?.rows ?? []) for (const g of new Set(reasonGroups(r.reasons))) counted.set(g, (counted.get(g) ?? 0) + 1);
  const groups = [...counted.entries()].sort((a, b) => b[1] - a[1]);
  const rows = (list.data?.rows ?? []).filter((r) => !reason || reasonGroups(r.reasons).includes(reason));
  const chip = (label: string, value: string, n: number | undefined, color: 'default' | 'info' | 'success' | 'error' | 'warning') => (
    <Chip size="small" clickable label={`${label} · ${(n ?? 0).toLocaleString()}`} color={state === value ? color : 'default'} variant={state === value ? 'filled' : 'outlined'}
      onClick={() => setState(state === value ? '' : value)} />
  );

  return (
    <Container maxWidth="xl" disableGutters>
      <PageTitle title="Selected by other bodies"
        subtitle="Applicants selected by TAMISEMI, the Ministry of Health or a sponsor, checked against NECTA, NACTVET and the entry requirements before they go to NACTVET. Correct those not eligible and check them again." />
      <ErrorAlert error={windows.error ?? list.error ?? checkAll.error ?? fixError} />
      {windows.data && <NoPublishedWindow windows={windows.data} />}
      {windowId && <AdmissionsWaiting windowId={windowId} />}
      {/* b261: the window, search and actions on one line; the states and the reasons as two rows of small filters */}
      <Card sx={{ mb: 2 }}>
        <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
          <Grid container spacing={1} alignItems="center">
            <Grid size={{ xs: 12, md: 3 }}>
              <TextField select fullWidth size="small" label="Admission window" value={windowId} onChange={(e) => setWindowId(e.target.value)}>
                {windowItems(windows.data)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, md: 5 }}>
              <TextField fullWidth size="small" placeholder="Search name, index number or reference" value={q} onChange={(e) => setQ(e.target.value)}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
            </Grid>
            <Grid size={{ xs: 12, md: 4 }} sx={{ display: 'flex', justifyContent: { md: 'flex-end' }, gap: 1 }}>
              <Tooltip title="Those not yet eligible, from every file of the window: what to correct, with the cells concerned coloured">
                <span>
                  <Button startIcon={<DownloadIcon />} disabled={!windowId || !(c && (c.notChecked + c.notEligible))}
                    onClick={() => { setFixError(null); download(`/api/imports/to-fix.xlsx?windowId=${windowId}`, 'staff', `what-to-fix-window-${windowId}.xlsx`).catch(setFixError); }}>
                    What to fix
                  </Button>
                </span>
              </Tooltip>
              {office && (
                <Tooltip title="Check every applicant of the window not yet eligible: results from NECTA, awards from NACTVET, entry requirements">
                  <span>
                    <Button variant="contained" disableElevation startIcon={<FactCheckIcon />} disabled={!windowId || checkAll.isPending || !(c && (c.notChecked + c.notEligible))}
                      onClick={() => checkAll.mutate()}>Check eligibility</Button>
                  </span>
                </Tooltip>
              )}
            </Grid>
          </Grid>
          <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ mt: 1.5 }}>
            <Typography variant="caption" color="text.secondary" sx={{ width: 56 }}>Show</Typography>
            {chip('Not eligible', 'NOT_ELIGIBLE', c?.notEligible, 'error')}
            {chip('Being checked', 'PENDING', c?.pending, 'info')}
            {chip('Eligible', 'ELIGIBLE', c?.eligible, 'success')}
            {chip('Not checked', 'NOT_CHECKED', c?.notChecked, 'warning')}
          </Stack>
          {!!groups.length && (
            <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ mt: 1 }}>
              <Tooltip title="Why the applicants in the list are not eligible: choose one to see only those">
                <Typography variant="caption" color="text.secondary" sx={{ width: 56 }}>Why</Typography>
              </Tooltip>
              {groups.map(([g, n]) => (
                <Chip key={g} size="small" clickable label={`${g} · ${n}`} color={reason === g ? 'warning' : 'default'}
                  variant={reason === g ? 'filled' : 'outlined'} onClick={() => setReason(reason === g ? '' : g)} />
              ))}
            </Stack>
          )}
          {/* b225: how far the eligibility check has got */}
          {!!c?.pending && (() => {
            const all = c.pending + c.eligible + c.notEligible + c.notChecked;
            return <PercentBar percent={all ? (100 * (all - c.pending)) / all : 0} title="Checking eligibility (NECTA results and entry rules)" done={all - c.pending} total={all} />;
          })()}
        </CardContent>
      </Card>

      {office && windowId && (
        <Box sx={{ mb: 2 }}>
          <LettersBatch windowId={windowId} external quiet ready={!!windows.data?.find((w) => String(w.id) === windowId)?.joiningInstructions} />
        </Box>
      )}
      <Card>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ px: 2, pt: 1.5, pb: 1 }}>
          <Typography variant="subtitle1" fontWeight={700}>Applicants</Typography>
          {list.data && <Chip size="small" label={rows.length.toLocaleString()} />}
          {(state || reason || search) && (
            <Button size="small" onClick={() => { setState(''); setReason(''); setQ(''); }}>Clear filters</Button>
          )}
        </Stack>
        {list.isLoading ? <Loading /> : (
          <TableContainer>
            <Table size="small" sx={{ '& td': { verticalAlign: 'top', py: 1 }, '& th': { py: 0.75 } }}>
              <TableHead>
                <TableRow>
                  <TableCell sx={{ width: '24%' }}>Applicant</TableCell><TableCell sx={{ width: '22%' }}>Programme</TableCell>
                  <TableCell sx={{ width: '10%' }}>Eligibility</TableCell><TableCell>Why</TableCell><TableCell sx={{ width: 96 }} />
                </TableRow>
              </TableHead>
              <TableBody>
                {rows.map((r) => {
                  const reasons = (r.reasons ?? '').split(' · ').filter((x) => x.trim());
                  return (
                    <TableRow key={r.applicationId} hover>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{r.applicantName}</Typography>
                        <Typography variant="caption" color="text.secondary" display="block">{r.referenceNo}{r.status !== 'SELECTED' ? ' · sent to NACTVET' : ''}</Typography>
                        {r.indexNumber && (
                          <Typography variant="body2" component="div" sx={{ mt: 0.25 }}>
                            <Typography component="span" variant="caption" color="text.secondary">Index </Typography><IndexNo value={r.indexNumber} />
                          </Typography>
                        )}
                      </TableCell>
                      <TableCell>
                        <Typography variant="body2">{r.programme ?? '—'}</Typography>
                        {(r.selectedBy || r.externalRef) && (
                          <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 0.25 }}>
                            Selected by {(r.selectedBy ?? '').replace(/_/g, ' ')}{r.externalRef ? ` · ${r.externalRef}` : ''}
                          </Typography>
                        )}
                      </TableCell>
                      <TableCell>{r.state ? <Chip size="small" color={STATE[r.state].color} label={STATE[r.state].label} /> : <Chip size="small" variant="outlined" label="Not checked" />}</TableCell>
                      <TableCell>
                        {reasons.length ? (
                          <Stack spacing={0.5} sx={{ '& .MuiTypography-body2': { fontSize: 13, lineHeight: 1.45 } }}>
                            {reasons.map((x, i) => {
                              const f = office && r.state === 'NOT_ELIGIBLE' && r.status === 'SELECTED' ? fixTarget(x) : null;
                              return (
                                <IssueNote key={i} text={x} tone={r.state === 'NOT_ELIGIBLE' ? 'error' : 'info'}
                                  action={f ? <Button size="small" variant="outlined" color="error" sx={{ py: 0, px: 1, minWidth: 0, lineHeight: 1.5, fontSize: 12 }}
                                    onClick={() => openRow(r.applicationId, f)}>Fix</Button> : undefined} />
                              );
                            })}
                          </Stack>
                        ) : <Typography variant="caption" color="text.disabled">—</Typography>}
                      </TableCell>
                      <TableCell align="right">
                        <Button size="small" variant={r.state === 'NOT_ELIGIBLE' && office ? 'contained' : 'text'} disableElevation onClick={() => openRow(r.applicationId)}>
                          {r.state === 'NOT_ELIGIBLE' && office ? 'Correct' : 'Open'}</Button>
                      </TableCell>
                    </TableRow>
                  );
                })}
                {!rows.length && (
                  <TableRow><TableCell colSpan={5} sx={{ py: 4 }}>
                    <Typography color="text.secondary">
                      {!windowId ? 'Choose an admission window.' : list.data?.rows.length ? 'No applicants match these filters.'
                        : 'No applicants selected by other bodies here. Bring them in with Data import › External selections, ticking Check eligibility.'}
                    </Typography>
                  </TableCell></TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Card>
      <ApplicantDialog id={open} fix={fix} onClose={() => setOpen(null)} canEdit={office}
        next={(() => {
          // b131: the next applicant still to fix in the list as shown
          const todo = rows.filter((r) => r.state === 'NOT_ELIGIBLE' && r.status === 'SELECTED');
          const i = todo.findIndex((r) => r.applicationId === open);
          const n = todo[i + 1] ?? (i < 0 ? todo[0] : undefined);
          return n ? () => openRow(n.applicationId, (n.reasons ?? '').split(' · ').map(fixTarget).find((f) => f) ?? null) : undefined;
        })()} />
    </Container>
  );
}

/** One applicant: why they are (not) eligible, their qualifications, and the corrections the office can make. */
function ApplicantDialog({ id, fix, onClose, canEdit, next }: { id: number | null; fix: FixTarget | null; onClose: () => void; canEdit: boolean; next?: () => void }) {
  const qc = useQueryClient();
  const d = useQuery({ queryKey: ['staff', 'external-eligibility', 'detail', id], enabled: id != null, queryFn: () => api<Detail>(`${BASE}/${id}`, staff) });
  const done = (n: Detail) => { qc.setQueryData(['staff', 'external-eligibility', 'detail', id], n); qc.invalidateQueries({ queryKey: ['staff', 'external-eligibility'] }); };
  const [necta, setNecta] = useState({ type: 'CSEE', indexNumber: '', year: '' });
  const [nta, setNta] = useState({ registrationNumber: '', graduationYear: '' });
  useEffect(() => {
    setNecta(fix ? { ...fix } : { type: 'CSEE', indexNumber: '', year: '' });
    setNta({ registrationNumber: '', graduationYear: '' });
  }, [id, fix]);
  // b131: the qualification being corrected is replaced by what NECTA has under the right number
  const replaces = fix && fix.type !== 'CSEE'
    ? d.data?.qualifications.find((qq) => qq.type === fix.type && qq.indexNumber.toUpperCase() === fix.indexNumber.toUpperCase())?.id : undefined;
  // b124: the same checks as the applicant portal, before NECTA or NACTVET is asked
  const nectaChecks = useChecks({ index: indexError(necta.type, necta.indexNumber), year: yearError(necta.year, NECTA_FIRST_YEAR) });
  const ntaReg = nta.registrationNumber.replace(/\/+$/, '');
  const ntaChecks = useChecks({ reg: registrationError(ntaReg), year: graduationYearError(nta.graduationYear, ntaReg) });
  const fetchNecta = useMutation({
    mutationFn: () => api<Detail>(`${BASE}/${id}/necta`, { ...staff, method: 'POST', body: { ...necta, year: Number(necta.year), replaces } }), onSuccess: done,
  });
  const lookupNta = useMutation({
    mutationFn: () => api<Detail>(`${BASE}/${id}/nta-award`, { ...staff, method: 'POST', body: { registrationNumber: ntaReg, graduationYear: Number(nta.graduationYear) } }), onSuccess: done,
  });
  const remove = useMutation({ mutationFn: (qid: number) => api<Detail>(`${BASE}/${id}/qualifications/${qid}`, { ...staff, method: 'DELETE' }), onSuccess: done });
  const recheck = useMutation({ mutationFn: () => api<Detail>(`${BASE}/${id}/check`, { ...staff, method: 'POST' }), onSuccess: done });
  const accept = useMutation({
    mutationFn: async (qid: number) => {
      await api(`/api/admission/qualifications/${qid}/check`, { ...staff, method: 'POST', body: { verified: true, note: 'Checked against the certificate' } });
      return api<Detail>(`${BASE}/${id}/check`, { ...staff, method: 'POST' });
    },
    onSuccess: done,
  });
  const busy = fetchNecta.isPending || lookupNta.isPending || remove.isPending || recheck.isPending || accept.isPending;
  const x = d.data;
  const edit = canEdit && !!x?.editable;
  return (
    <Dialog open={id != null} onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{x?.row.applicantName ?? 'Applicant'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={d.error ?? fetchNecta.error ?? lookupNta.error ?? remove.error ?? recheck.error ?? accept.error} />
        {busy && <LinearProgress sx={{ mb: 2 }} />}
        {x && (
          <Stack spacing={2}>
            <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" alignItems="center">
              {x.row.state && <Chip size="small" color={STATE[x.row.state].color} label={STATE[x.row.state].label} />}
              <Typography variant="body2" color="text.secondary">
                {x.row.programme} · {x.row.referenceNo}{x.row.indexNumber ? ` · ${x.row.indexNumber}` : ''}{x.phone ? ` · ${x.phone}` : ''}
              </Typography>
            </Stack>
            {(x.row.reasons ?? '').split(' · ').filter((r) => r.trim()).map((r, i) => {
              const e = explainReason(r, x.qualifications);
              return (
                <Alert key={i} severity={x.row.state === 'NOT_ELIGIBLE' ? 'error' : 'info'}>
                  <Typography variant="body2" fontWeight={700}>{e.title}</Typography>
                  <Typography variant="body2" sx={{ mt: 0.5 }}>{e.body}</Typography>
                  {edit && e.todo.length > 0 && (
                    <>
                      <Typography variant="body2" fontWeight={600} sx={{ mt: 1 }}>What to do</Typography>
                      <Box component="ul" sx={{ m: 0, pl: 2.5 }}>
                        {e.todo.map((t, j) => <Typography key={j} component="li" variant="body2">{t}</Typography>)}
                      </Box>
                    </>
                  )}
                </Alert>
              );
            })}
            {x.row.state === 'ELIGIBLE' && (fetchNecta.isSuccess || lookupNta.isSuccess || recheck.isSuccess || accept.isSuccess || remove.isSuccess) && (
              <Alert severity="success">Checked again: eligible now.</Alert>
            )}
            {!x.editable && <Alert severity="info">This applicant has gone on to NACTVET verification: the qualifications are no longer changed here.</Alert>}
            {x.eligibility && !x.eligibility.eligible && x.eligibility.pathways.length > 0 && (
              <Box>
                <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Entry requirements of the programme</Typography>
                {x.eligibility.pathways.map((p) => (
                  <Box key={p.label} sx={{ mb: 1 }}>
                    <Typography variant="body2" fontWeight={600}>{p.label}</Typography>
                    {p.conditions.map((cnd, i) => (
                      <Stack key={i} direction="row" spacing={1} alignItems="center">
                        {cnd.satisfied ? <CheckCircleIcon fontSize="small" color="success" /> : <CancelIcon fontSize="small" color="error" />}
                        <Typography variant="body2">{cnd.requirement}{cnd.found ? ` — found: ${cnd.found}` : ''}</Typography>
                      </Stack>
                    ))}
                  </Box>
                ))}
              </Box>
            )}
            <Divider />
            <Typography variant="subtitle2">Qualifications</Typography>
            {x.qualifications.length === 0 && <Typography variant="body2" color="text.secondary">None yet.</Typography>}
            {x.qualifications.map((qq) => (
              <Stack key={qq.id} direction="row" spacing={1} alignItems="flex-start" justifyContent="space-between">
                <Box>
                  <Typography variant="body2" fontWeight={600}>
                    {TYPE[qq.type]}{qq.awardLevel ? ` Level ${qq.awardLevel}` : ''} · {qq.indexNumber}{qq.examYear ? ` (${qq.examYear})` : ''}{isTeacher(qq.type) && qq.division ? ` · ${qq.division}` : ''}
                    {qq.division ? ` · Division ${qq.division}` : ''}{qq.gpa ? ` · GPA ${qq.gpa}` : ''}
                  </Typography>
                  <Typography variant="caption" color="text.secondary">
                    {qq.verified ? `From ${qq.source === 'MANUAL' ? 'the certificate' : qq.source}` : qq.checkStatus === 'REJECTED' ? `Not accepted: ${qq.checkNote ?? ''}` : 'Typed in, not yet verified'}
                    {qq.awardName ? ` · ${qq.awardName}` : ''}{qq.subjects.length ? ` · ${qq.subjects.map((s) => `${s.name} ${s.grade}`).join(', ')}` : ''}
                  </Typography>
                </Box>
                {edit && (
                  <Stack direction="row" spacing={0.5}>
                    {!qq.verified && qq.source === 'MANUAL' && qq.checkStatus === 'PENDING' && (
                      <Tooltip title="Accept it after seeing the certificate">
                        <span><Button size="small" disabled={busy} onClick={() => accept.mutate(qq.id)}>Accept</Button></span>
                      </Tooltip>
                    )}
                    <Tooltip title="Take this qualification off"><span><IconButton size="small" disabled={busy} onClick={() => remove.mutate(qq.id)}><DeleteIcon fontSize="small" /></IconButton></span></Tooltip>
                  </Stack>
                )}
              </Stack>
            ))}
            {edit && (
              <>
                <Divider />
                <Typography variant="subtitle2" id="necta-fix">Results from NECTA</Typography>
                <Typography variant="caption" color="text.secondary">Under the right index number and year. Form Four replaces the Form Four results CIMS has. Teachers: choose Grade IIIA or the diploma, with the college's number (E0545/0045).</Typography>
                <Grid container spacing={1.5}>
                  <Grid size={{ xs: 12, sm: 3 }}>
                    <TextField select fullWidth size="small" label="Examination" value={necta.type} onChange={(e) => setNecta({ ...necta, type: e.target.value })}>
                      <MenuItem value="CSEE">Form Four</MenuItem><MenuItem value="ACSEE">Form Six</MenuItem>
                      {TEACHER_EXAMS.map((e) => <MenuItem key={e.value} value={e.value}>{e.short} ({e.value})</MenuItem>)}
                    </TextField>
                  </Grid>
                  <Grid size={{ xs: 7, sm: 4 }}><TextField fullWidth size="small" label="Index number" placeholder={isTeacher(necta.type) ? 'E0545/0045' : 'S0101/0023'} value={necta.indexNumber} autoFocus={!!fix}
                    onChange={(e) => { const m = maskIndex(e.target.value); setNecta({ ...necta, indexNumber: m.index, year: m.year ?? necta.year }); }}
                    slotProps={{ htmlInput: { maxLength: 10, spellCheck: false } }} {...nectaChecks.props('index')} /></Grid>
                  <Grid size={{ xs: 5, sm: 2 }}><TextField fullWidth size="small" label="Year" value={necta.year} onChange={(e) => setNecta({ ...necta, year: maskYear(e.target.value) })}
                    slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} {...nectaChecks.props('year')} /></Grid>
                  <Grid size={{ xs: 12, sm: 3 }}><Button fullWidth variant="outlined" disabled={busy || !nectaChecks.ok} onClick={nectaChecks.submit(() => fetchNecta.mutate())}>Read from NECTA</Button></Grid>
                </Grid>
                <Typography variant="subtitle2">NTA award from NACTVET</Typography>
                <Grid container spacing={1.5}>
                  <Grid size={{ xs: 7, sm: 5 }}><TextField fullWidth size="small" label="NACTVET registration number" placeholder="NS0387/0024/2021" value={nta.registrationNumber}
                    onChange={(e) => setNta({ ...nta, registrationNumber: maskRegistration(e.target.value) })} slotProps={{ htmlInput: { maxLength: 24, spellCheck: false } }} {...ntaChecks.props('reg')} /></Grid>
                  <Grid size={{ xs: 5, sm: 3 }}><TextField fullWidth size="small" label="Year of the award" value={nta.graduationYear} onChange={(e) => setNta({ ...nta, graduationYear: maskYear(e.target.value) })}
                    slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} {...ntaChecks.props('year')} /></Grid>
                  <Grid size={{ xs: 12, sm: 4 }}><Button fullWidth variant="outlined" disabled={busy || !ntaChecks.ok} onClick={ntaChecks.submit(() => lookupNta.mutate())}>Look up at NACTVET</Button></Grid>
                </Grid>
              </>
            )}
            {x.row.checkedAt && (
              <Typography variant="caption" color="text.secondary">Last checked {formatDateTime(x.row.checkedAt)}{x.row.checkedBy ? ` by ${x.row.checkedBy}` : ''}.</Typography>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {edit && <Button startIcon={<FactCheckIcon />} disabled={busy} onClick={() => recheck.mutate()}>Check again</Button>}
        {next && <Button disabled={busy} onClick={next}>Next to fix</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  );
}
