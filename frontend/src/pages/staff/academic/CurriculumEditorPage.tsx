// Part of the AcademicPages pages (split from AcademicPages.tsx in b419, review R-10).
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import LockIcon from '@mui/icons-material/LockOutlined';
import UploadIcon from '@mui/icons-material/UploadFile';
import DownloadIcon from '@mui/icons-material/Download';
import { Alert, Autocomplete, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, Checkbox, Divider, FormControlLabel, IconButton, MenuItem, Stack, TextField, Tooltip, Typography } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, uploadForm } from '../../../api/client';
import { type CourseModule, type Curriculum, type CurriculumModuleSlot, type ElectiveRule } from '../../../api/types';
import { ErrorAlert, Loading, PageTitle, humanise, statusColour } from '../../../components/common';
import { StaffLink } from '../../../components/StaffLink';
import { pcode } from '../../../components/programmeCodes';
import { RemarkField } from '../../../components/RemarkField';
import { CATEGORIES, CATEGORY_HELP, CATEGORY_LABEL, CATEGORY_ORDER, type ModuleCategory } from '../../../components/moduleCategories';
import { CALENDAR_EDITORS, PREPARERS, num, staff, useRoles, useYears } from './shared';

// ============================================================ curriculum editor

type Draft = { modules: CurriculumModuleSlot[]; electiveRules: ElectiveRule[]; notes: string; effectiveYearId: number };

export function CurriculumEditorPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const can = useRoles();
  const q = useQuery({ queryKey: ['staff', 'curriculum', id], queryFn: () => api<Curriculum>(`/api/academic/curricula/${id}`, staff) });
  const modules = useQuery({ queryKey: ['staff', 'modules'], queryFn: () => api<CourseModule[]>('/api/academic/modules', staff) });
  const years = useYears();
  const c = q.data;
  const [draft, setDraft] = useState<Draft | null>(null);
  const [dirty, setDirty] = useState(false);
  useEffect(() => {
    if (c) { setDraft({ modules: c.modules, electiveRules: c.electiveRules, notes: c.notes ?? '', effectiveYearId: c.effectiveYearId }); setDirty(false); }
  }, [c]);
  const done = (x: Curriculum) => { qc.setQueryData(['staff', 'curriculum', String(x.id)], x); qc.invalidateQueries({ queryKey: ['staff', 'curricula'] }); qc.invalidateQueries({ queryKey: ['staff', 'modules'] }); };
  const save = useMutation({
    mutationFn: () => api<Curriculum>(`/api/academic/curricula/${id}`, {
      ...staff, method: 'PUT', body: {
        programmeId: c!.programmeId, effectiveYearId: draft!.effectiveYearId, notes: draft!.notes || null,
        modules: draft!.modules.map((m) => ({ moduleId: m.moduleId, yearOfStudy: m.yearOfStudy, semesterNo: m.semesterNo, category: m.category,
          credits: Number(m.credits) > 0 ? Number(m.credits) : null })),
        electiveRules: draft!.electiveRules.filter((r) => draft!.modules.some((m) => m.category === 'ELECTIVE' && m.yearOfStudy === r.yearOfStudy && m.semesterNo === r.semesterNo)),
      },
    }),
    onSuccess: done,
  });
  const act = useMutation({
    mutationFn: (what: 'approve' | 'revise' | 'retire') => api<Curriculum>(`/api/academic/curricula/${id}/${what}`, { ...staff, method: 'POST',
      ...(what === 'approve' ? { body: { creditsVerified: verified } } : {}) }),
    onSuccess: (x) => { setVerifying(false); done(x); if (String(x.id) !== id) navigate(`/staff/curricula/${x.id}`); },
  });
  const discard = useMutation({
    mutationFn: () => api(`/api/academic/curricula/${id}`, { ...staff, method: 'DELETE' }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'curricula'] }); qc.removeQueries({ queryKey: ['staff', 'curriculum', id] }); navigate('/staff/curricula'); },
  });
  // b306: more credits than the standard may be approved once the approver confirms they were checked against the approved document
  const [verifying, setVerifying] = useState(false);
  const [verified, setVerified] = useState(false);

  if (q.isLoading || !draft) return q.error ? <ErrorAlert error={q.error} /> : <Loading />;
  if (!c) return null;
  const editable = c.status === 'DRAFT' && can(PREPARERS);
  const slots: { year: number; sem: number }[] = [];
  for (let k = 1; k <= Math.max(1, c.programmeSemesters); k++) slots.push({ year: Math.ceil(k / 2), sem: ((k - 1) % 2) + 1 });
  const change = (d: Partial<Draft>) => { setDraft({ ...draft, ...d }); setDirty(true); };
  const used = new Set(draft.modules.map((m) => m.moduleId));
  // b234: the curriculum's total credits as it stands on screen (core, plus the fewest and the most electives the rules allow)
  const slotCredits = (year: number, sem: number) => {
    const here = draft.modules.filter((m) => m.yearOfStudy === year && m.semesterNo === sem);
    const core = here.filter((m) => m.category !== 'ELECTIVE').reduce((t, m) => t + Number(m.credits), 0);
    const el = here.filter((m) => m.category === 'ELECTIVE').map((m) => Number(m.credits)).sort((a, b) => a - b);
    const rule = draft.electiveRules.find((r) => r.yearOfStudy === year && r.semesterNo === sem);
    return [core + el.slice(0, rule?.minElectives ?? 0).reduce((t, x) => t + x, 0),
      core + el.slice(Math.max(0, el.length - (rule?.maxElectives ?? 0))).reduce((t, x) => t + x, 0)];
  };
  const totals = slots.map(({ year, sem }) => slotCredits(year, sem)).reduce((t, [a, b]) => [t[0] + a, t[1] + b], [0, 0]);
  const lockOf = (year: number, sem: number) => c.lockedSlots?.find((l) => l.yearOfStudy === year && l.semesterNo === sem);

  return (
    <Container maxWidth="lg" disableGutters>
      <Button component={StaffLink} to="/staff/curricula" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Curricula</Button>
      <PageTitle title={`${pcode(c.programmeCode)} curriculum v${c.curriculumVersion}`}
        subtitle={<>{c.programmeName} · from the {c.effectiveYear} intake · {c.programmeSemesters} semesters
          {c.studentsOnIt > 0 && <> · {c.studentsOnIt} student{c.studentsOnIt === 1 ? '' : 's'} on this version</>}</>}
        action={
          <Stack direction="row" spacing={1} alignItems="center">
            <Chip color={c.status === 'DRAFT' ? 'warning' : statusColour(c.status)} label={humanise(c.status)} />
            {editable && <Button color="error" disabled={discard.isPending} sx={{ whiteSpace: 'nowrap', flexShrink: 0 }}
              onClick={() => { if (window.confirm(`Discard the draft ${pcode(c.programmeCode)} v${c.curriculumVersion}? Approved versions stay as they are. This cannot be undone.`)) discard.mutate(); }}>Discard draft</Button>}
            {editable && <Button variant="contained" disabled={!dirty || save.isPending} onClick={() => save.mutate()}>Save draft</Button>}
            {c.status === 'DRAFT' && can(CALENDAR_EDITORS) && (
              <Tooltip title={!c.canApprove ? 'You prepared this draft: someone else must approve it' : dirty ? 'Save your changes first' : c.problems.length ? 'Fix the problems listed first' : ''}>
                <span><Button variant="outlined" color="success" disabled={!c.canApprove || dirty || c.problems.length > 0 || act.isPending}
                  onClick={() => {
                    if (c.creditsToVerify?.length) { setVerified(false); setVerifying(true); return; }
                    if (window.confirm(`Approve ${pcode(c.programmeCode)} v${c.curriculumVersion}? Students joining from ${c.effectiveYear} will follow it.`)) act.mutate('approve');
                  }}>Approve</Button></span>
              </Tooltip>
            )}
            {c.status === 'APPROVED' && can(PREPARERS) && <Button variant="outlined" onClick={() => act.mutate('revise')} disabled={act.isPending} sx={{ whiteSpace: 'nowrap', flexShrink: 0 }}>Start a new version</Button>}
            {c.status === 'APPROVED' && can(CALENDAR_EDITORS) && (
              <Button color="inherit" onClick={() => { if (window.confirm('Retire this curriculum? Students already on it keep it; new students will not get it.')) act.mutate('retire'); }}>Retire</Button>
            )}
          </Stack>
        } />
      <ErrorAlert error={save.error ?? act.error ?? discard.error ?? modules.error} />
      {c.status === 'DRAFT' && (c.problems.length > 0 ? (
        <Alert severity="warning" sx={{ mb: 2 }}>
          <strong>Before it can be approved{dirty ? ' (as last saved)' : ''}:</strong>
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.problems.map((p) => <li key={p}>{p}</li>)}</Box>
        </Alert>
      ) : <Alert severity="success" sx={{ mb: 2 }}>Complete{dirty ? ' as last saved' : ''}: ready for approval by the Deputy Principal (Academic){c.createdByName ? `, not ${c.createdByName}` : ''}.</Alert>)}
      {!!c.creditsToVerify?.length && (
        <Alert severity={c.status === 'DRAFT' ? 'warning' : 'info'} sx={{ mb: 2 }}>
          <strong>{c.status === 'DRAFT' ? 'More credits than NACTVET\'s standard: allowed, once checked.' : 'Approved with more credits than NACTVET\'s standard (checked at approval):'}</strong>
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.creditsToVerify.map((p) => <li key={p}>{p}</li>)}</Box>
          {c.status === 'DRAFT' && 'Whoever approves confirms that the credits match the NACTVET-approved curriculum document. Fewer credits than the standard cannot be approved.'}
        </Alert>
      )}
      <Dialog open={verifying} onClose={() => setVerifying(false)} fullWidth maxWidth="sm">
        <DialogTitle>{`Approve ${pcode(c.programmeCode)} v${c.curriculumVersion}`}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 1 }}>This curriculum has more credits than NACTVET's standard:</Typography>
          <Box component="ul" sx={{ mt: 0, pl: 2.5 }}>{c.creditsToVerify?.map((p) => <li key={p}><Typography variant="body2">{p}</Typography></li>)}</Box>
          <FormControlLabel sx={{ alignItems: 'flex-start', mt: 1 }} control={<Checkbox checked={verified} onChange={(e) => setVerified(e.target.checked)} sx={{ pt: 0.25 }} />}
            label={<Typography variant="body2">I have checked these credits against the NACTVET-approved curriculum document and they are correct.</Typography>} />
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1.5 }}>{`Students joining from ${c.effectiveYear} will follow this curriculum. Your confirmation is recorded with the approval.`}</Typography>
          <ErrorAlert error={act.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setVerifying(false)}>Cancel</Button>
          <Button variant="contained" color="success" disabled={!verified || act.isPending} onClick={() => act.mutate('approve')}>Approve</Button>
        </DialogActions>
      </Dialog>
      {(
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap sx={{ mb: 2 }}>
          <Chip color="primary" label={`Total: ${totals[0] === totals[1] ? num(totals[0]) : `${num(totals[0])}–${num(totals[1])}`} credits`} sx={{ fontWeight: 700 }} />
          {(c.years ?? []).filter((y) => y.required != null).map((y) => (
            <Chip key={y.yearOfStudy} color={y.meetsStandard ? 'success' : y.least > y.required! ? 'warning' : 'error'} variant={y.meetsStandard ? 'outlined' : 'filled'}
              label={`Year ${y.yearOfStudy}: ${y.least === y.most ? num(y.least) : `${num(y.least)}–${num(y.most)}`} of ${num(y.required!)} credits`} />
          ))}
        </Stack>
      )}
      {c.status !== 'DRAFT' && c.problems.length > 0 && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          <strong>Against NACTVET's standard (approved before the check):</strong> put it right in a new version.
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.problems.map((p) => <li key={p}>{p}</li>)}</Box>
        </Alert>
      )}
      {c.warnings?.length > 0 && (
        <Alert severity="info" sx={{ mb: 2 }}>
          <strong>Worth checking against the curriculum document:</strong>
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.warnings.map((p) => <li key={p}>{p}</li>)}</Box>
        </Alert>
      )}
      {c.status !== 'DRAFT' && c.approvedAt && (
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Prepared by {c.createdByName ?? '—'} · approved by {c.approvedByName} on {formatDateTime(c.approvedAt)}{c.retiredAt && ` · retired ${formatDate(c.retiredAt)}`}
        </Typography>
      )}

      {editable && (
        <Grid container spacing={2} sx={{ mb: 2 }}>
          <Grid size={{ xs: 12, sm: 4 }}>
            <TextField select fullWidth size="small" label="Applies from the intake of" value={draft.effectiveYearId} onChange={(e) => change({ effectiveYearId: Number(e.target.value) })}>
              {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 8 }}><RemarkField field="academic.approval" fullWidth size="small" label="Notes (e.g. NACTVET approval reference)" value={draft.notes} onChange={(e) => change({ notes: e.target.value })} /></Grid>
        </Grid>
      )}
      {!editable && c.notes && <Typography variant="body2" sx={{ mb: 2 }}><strong>Notes:</strong> {c.notes}</Typography>}

      <Grid container spacing={2}>
        {slots.map(({ year, sem }) => {
          const inSlot = draft.modules.filter((m) => m.yearOfStudy === year && m.semesterNo === sem)
            .sort((a, b) => CATEGORY_ORDER[a.category] - CATEGORY_ORDER[b.category] || a.code.localeCompare(b.code));
          const electives = inSlot.filter((m) => m.category === 'ELECTIVE');
          const rule = draft.electiveRules.find((r) => r.yearOfStudy === year && r.semesterNo === sem);
          const core = inSlot.filter((m) => m.category !== 'ELECTIVE').reduce((s, m) => s + Number(m.credits), 0);
          const elCredits = electives.map((m) => Number(m.credits)).sort((a, b) => a - b);
          const minTotal = core + elCredits.slice(0, rule?.minElectives ?? 0).reduce((s, x) => s + x, 0);
          const maxTotal = core + elCredits.slice(Math.max(0, elCredits.length - (rule?.maxElectives ?? 0))).reduce((s, x) => s + x, 0);
          const setRule = (k: 'minElectives' | 'maxElectives', v: number) => {
            const base = rule ?? { yearOfStudy: year, semesterNo: sem, minElectives: 1, maxElectives: 1 };
            change({ electiveRules: [...draft.electiveRules.filter((r) => r !== rule), { ...base, [k]: v }] });
          };
          const slotProblems = c.slots.find((s) => s.yearOfStudy === year && s.semesterNo === sem)?.problems ?? [];
          const lock = lockOf(year, sem);
          const canChange = editable && !lock;
          return (
            <Grid key={`${year}-${sem}`} size={{ xs: 12, lg: 6 }}>
              <Card sx={{ height: '100%', borderColor: !dirty && slotProblems.length && c.status === 'DRAFT' ? 'warning.main' : undefined }}>
                <CardContent>
                  <Stack direction="row" justifyContent="space-between" alignItems="baseline" useFlexGap flexWrap="wrap" columnGap={1}>
                    <Typography variant="h6">Year {year} · Semester {sem}{lock && <LockIcon fontSize="small" color="action" sx={{ ml: 0.75, verticalAlign: 'text-bottom' }} />}</Typography>
                    <Typography variant="body2" color="text.secondary">
                      {electives.length && rule ? (minTotal === maxTotal ? `${num(minTotal)} credits` : `${num(minTotal)}–${num(maxTotal)} credits`) : `${num(core)} credits`}
                    </Typography>
                  </Stack>
                  {lock && <Alert severity="info" icon={<LockIcon fontSize="small" />} sx={{ mt: 1 }}>{lock.reason}.</Alert>}
                  <Stack divider={<Divider flexItem />} sx={{ my: 1 }}>
                    {inSlot.map((m) => (
                      // b304: on a narrow card the module's name takes the whole line and its credits and category go under it, so nothing is cut
                      <Stack key={m.moduleId} direction="row" alignItems="center" useFlexGap flexWrap="wrap" columnGap={1} rowGap={0.5} sx={{ py: 0.75 }}>
                        <Box sx={{ flex: '1 1 200px', minWidth: 0 }}>
                          <Typography variant="body2" sx={{ fontWeight: 600 }}>{m.code}</Typography>
                          <Typography variant="body2" color="text.secondary" title={m.title}
                            sx={{ display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden', lineHeight: 1.35 }}>{m.title}</Typography>
                          {/* b320: the curriculum carries its own credits for a module the catalogue keeps at others */}
                          {m.catalogueCredits != null && Number(m.catalogueCredits) !== Number(m.credits) && (
                            <Typography variant="caption" color="info.main">{`${m.credits} credits in this programme (the module catalogue has ${m.catalogueCredits})`}</Typography>
                          )}
                        </Box>
                        {canChange ? (
                          <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0, ml: 'auto' }}>
                            <TextField fullWidth={false} size="small" type="number" value={m.credits} aria-label={`${m.code} credits`} sx={{ width: 96, flexShrink: 0,
                              '& input': { textAlign: 'right', MozAppearance: 'textfield' },
                              '& input::-webkit-outer-spin-button, & input::-webkit-inner-spin-button': { WebkitAppearance: 'none', m: 0 } }}
                              title="Credits of the module in this curriculum, as NACTVET gives them for this programme: saved with the draft"
                              slotProps={{ htmlInput: { min: 0.5, max: 60, step: 0.5, inputMode: 'decimal' },
                                input: { endAdornment: <Typography variant="caption" color="text.secondary" sx={{ ml: 0.5 }}>cr</Typography> } }}
                              onChange={(e) => change({ modules: draft.modules.map((x) => x === m ? { ...x, credits: e.target.value as unknown as number } : x) })} />
                            <TextField fullWidth={false} select size="small" value={m.category} sx={{ width: 142, flexShrink: 0 }} aria-label={`${m.code} category`}
                              onChange={(e) => change({ modules: draft.modules.map((x) => x === m ? { ...x, category: e.target.value as ModuleCategory } : x) })}>
                              {CATEGORIES.map((k) => <MenuItem key={k} value={k} title={CATEGORY_HELP[k]}>{CATEGORY_LABEL[k]}</MenuItem>)}
                            </TextField>
                            <IconButton size="small" aria-label={`Remove ${m.code}`} onClick={() => change({ modules: draft.modules.filter((x) => x !== m) })}><DeleteIcon fontSize="small" /></IconButton>
                          </Stack>
                        ) : <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0, ml: 'auto' }}>
                          <Typography variant="body2" sx={{ whiteSpace: 'nowrap' }}>{num(m.credits)} cr</Typography>
                          <Chip size="small" variant="outlined" label={CATEGORY_LABEL[m.category]} /></Stack>}
                      </Stack>
                    ))}
                    {!inSlot.length && <Typography variant="body2" color="text.secondary" sx={{ py: 1 }}>No modules yet.</Typography>}
                  </Stack>
                  {electives.length > 0 && (
                    canChange ? (
                      <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ mb: 1.5 }}>
                        <Typography variant="body2">Students choose</Typography>
                        <TextField fullWidth={false} size="small" type="number" label="at least" value={rule?.minElectives ?? ''} sx={{ width: 90 }}
                          onChange={(e) => setRule('minElectives', Number(e.target.value))} slotProps={{ htmlInput: { min: 0, max: electives.length } }} />
                        <TextField fullWidth={false} size="small" type="number" label="at most" value={rule?.maxElectives ?? ''} sx={{ width: 90 }}
                          onChange={(e) => setRule('maxElectives', Number(e.target.value))} slotProps={{ htmlInput: { min: 0, max: electives.length } }} />
                        <Typography variant="body2">of {electives.length}</Typography>
                      </Stack>
                    ) : rule && <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                      Students choose {rule.minElectives === rule.maxElectives ? rule.minElectives : `${rule.minElectives}–${rule.maxElectives}`} of {electives.length} electives.
                    </Typography>
                  )}
                  {canChange && (
                    <Autocomplete size="small" options={(modules.data ?? []).filter((m) => m.active && !used.has(m.id))}
                      getOptionLabel={(m) => `${m.code} · ${m.title} (${num(m.credits)} cr)`} value={null} blurOnSelect
                      onChange={(_, m) => m && change({ modules: [...draft.modules, {
                        moduleId: m.id, code: m.code, title: m.title, credits: m.credits, ntaLevel: m.ntaLevel, assessmentType: m.assessmentType,
                        yearOfStudy: year, semesterNo: sem, category: 'CORE',
                      }] })}
                      renderInput={(p) => <TextField {...p} placeholder="Add a module from the catalogue" />} />
                  )}
                </CardContent>
              </Card>
            </Grid>
          );
        })}
      </Grid>
    </Container>
  );
}

/** b297: a year's key dates from a file (an almanac put in the template): rows with a problem are listed and left out. */
export function ImportKeyDatesDialog({ yearId, yearCode, startDate, endDate, onClose }: {
  yearId: number; yearCode: string; startDate: string; endDate: string; onClose: () => void;
}) {
  const [file, setFile] = useState<File | null>(null);
  const go = useMutation({
    mutationFn: () => { const f = new FormData(); f.append('file', file!);
      return uploadForm<{ added: number; skipped: number; alreadyThere: number; problems: string[] }>(`/api/academic/calendar-events/import?academicYearId=${yearId}`, 'staff', f, 'POST'); },
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{`Import key dates for ${yearCode}`}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 1 }}>
          Put the year's almanac in the template, one key date per row: start date, end date (empty for one day), what happens, the kind (registration, teaching,
          examinations, results, holiday, meeting ...), who is responsible and who it is for. Dates as yyyy-mm-dd.
        </Typography>
        <Alert severity="info" sx={{ mb: 2 }}>
          {`Every date must fall within ${yearCode} (${formatDate(startDate)} to ${formatDate(endDate)}). If the almanac runs longer, change the year's dates first. A row already in the calendar is not added twice.`}
        </Alert>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
          <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/academic/calendar-events/template.xlsx?academicYearId=${yearId}`, 'staff', 'key-dates-template.xlsx')}>Template (Excel)</Button>
          <Button component="label" variant="outlined" startIcon={<UploadIcon />}>{file ? file.name : 'Choose the file'}
            <input hidden type="file" accept=".csv,.xlsx" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Button>
        </Stack>
        <ErrorAlert error={go.error} />
        {go.data && (
          <Alert severity={go.data.problems.length ? 'warning' : 'success'} sx={{ mt: 2 }}>
            {`${go.data.added} added, ${go.data.skipped} left out${go.data.alreadyThere ? `, ${go.data.alreadyThere} already in the calendar` : ''}.`}
            <Box sx={{ maxHeight: 240, overflowY: 'auto' }}>{go.data.problems.map((p) => <div key={p}>{p}</div>)}</Box>
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={!file || go.isPending || !!go.data} onClick={() => go.mutate()}>Import</Button>
      </DialogActions>
    </Dialog>
  );
}
