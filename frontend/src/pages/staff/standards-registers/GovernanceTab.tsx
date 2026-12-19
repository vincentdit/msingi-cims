// Part of the StandardsRegisters pages (split from StandardsRegisters.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import AttachIcon from '@mui/icons-material/AttachFileOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/EditOutlined';
import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, download, formatDate, uploadForm } from '../../../api/client';
import { ErrorAlert, Loading } from '../../../components/common';
import { useRoles } from '../MarksPages';
import { DocState, MEMBERS, QA, ROLE, RegisterSpec, Row, STATE_LABEL, d, label, s, staff } from './shared';

const REPRESENTING: [string, string][] = [['OWNER', 'Owner of the college'], ['GOVERNMENT', 'Government'], ['PARENTS', 'Parents'], ['OCCUPATIONS', 'Occupations offered'],
  ['INDUSTRY', 'Industry and employers'], ['STAFF', 'Staff'], ['STUDENTS', 'Students'], ['OTHER', 'Other']];

const EXPERTISE: [string, string][] = [['PROGRAMMES', 'Programmes offered'], ['MANAGEMENT', 'Management'], ['FINANCE', 'Finance and planning'], ['LEGAL', 'Legal'], ['OTHER', 'Other']];

const COMMITTEE: [string, string][] = [['ACADEMIC', 'Academic Committee'], ['QUALITY_ASSURANCE', 'Quality Assurance Committee'],
  ['FINANCE_PLANNING', 'Finance and Planning Committee'], ['AUDIT', 'Audit Committee'], ['HUMAN_RESOURCES', 'Human Resource Management Committee'],
  ['STUDENT_WELFARE', "Students' Welfare Committee"], ['INDUSTRIAL_ATTACHMENT', 'Industrial Attachment Committee'], ['OTHER', 'Other committee']];

const DOCUMENT: [string, string][] = [['STRATEGIC_PLAN', 'Strategic plan'], ['ORGANOGRAM', 'Organisational structure'], ['ME_FRAMEWORK', 'Monitoring and evaluation framework'],
  ['QA_POLICY', 'Quality assurance policy'], ['HR_POLICY', 'HR policy'], ['SCHEME_OF_SERVICE', 'Scheme of service'], ['BUDGET', 'Approved budget'],
  ['AUDITED_ACCOUNTS', 'Audited financial statements'], ['OTHER', 'Other document']];

const BOARD: RegisterSpec = {
  name: 'board-members', title: 'Governing Board', add: 'Add member', roles: QA, empty: 'No Board members recorded yet.',
  hint: 'Members serve three-year terms, renewable once. Leave the end of term empty and CIMS works it out.',
  fields: [
    { key: 'fullName', label: 'Full name', type: 'text', required: true },
    { key: 'role', label: 'Role', type: 'select', options: ROLE },
    { key: 'representing', label: 'Representing', type: 'select', options: REPRESENTING },
    { key: 'expertise', label: 'Expertise', type: 'select', options: EXPERTISE },
    { key: 'phone', label: 'Phone', type: 'text' },
    { key: 'email', label: 'Email', type: 'text' },
    { key: 'appointedOn', label: 'Appointed on', type: 'date', required: true },
    { key: 'termNo', label: 'Term', type: 'number' },
    { key: 'termEndsOn', label: 'Term ends', type: 'date' },
    { key: 'active', label: 'Serving', type: 'bool' },
    { key: 'note', label: 'Note', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Member', show: (r) => `${s(r.fullName)} · ${label(ROLE, r.role)}` },
    { label: 'Representing', show: (r) => [label(REPRESENTING, r.representing), label(EXPERTISE, r.expertise)].filter(Boolean).join(' · ') },
    { label: 'Term', show: (r) => `Term ${s(r.termNo)}: ${d(r.appointedOn)} to ${d(r.termEndsOn)}` },
  ],
};

const MEETINGS = (committeeId: number | null): RegisterSpec => ({
  name: 'meetings', title: committeeId ? 'Meetings' : 'Board meetings', add: 'Add meeting', roles: QA, file: 'minutes', attach: 'Attach the minutes', empty: 'No meetings recorded yet.',
  hint: committeeId ? 'Meetings of the committee, with their minutes.' : 'The Board meets at least twice a year; attach the minutes.',
  fields: [
    { key: 'heldOn', label: 'Held on', type: 'date', required: true },
    { key: 'kind', label: 'Kind', type: 'select', options: [['ORDINARY', 'Ordinary'], ['EXTRAORDINARY', 'Extraordinary']] },
    { key: 'minuteRef', label: 'Minutes reference', type: 'text' },
    { key: 'agenda', label: 'Agenda', type: 'long', width: 12 },
    { key: 'resolutions', label: 'Resolutions', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Held on', show: (r) => `${d(r.heldOn)}${r.kind === 'EXTRAORDINARY' ? ' (extraordinary)' : ''}` },
    { label: 'Minutes', show: (r) => s(r.minuteRef) },
    { label: 'Resolutions', show: (r) => s(r.resolutions) },
  ],
});

const COMMITTEES: RegisterSpec = {
  name: 'committees', title: 'Committees', add: 'Add committee', roles: QA, file: 'terms of reference', attach: 'Attach the terms of reference', empty: 'No committees recorded yet.',
  hint: 'Std 1 asks for seven: academic, quality assurance, finance and planning, audit, HR management, students\' welfare and industrial attachment.',
  fields: [
    { key: 'kind', label: 'Committee', type: 'select', options: COMMITTEE, required: true },
    { key: 'name', label: 'Name (if different)', type: 'text' },
    { key: 'establishedOn', label: 'Established on', type: 'date' },
    { key: 'purpose', label: 'Purpose', type: 'long', width: 12 },
    { key: 'active', label: 'In place', type: 'bool' },
  ],
  columns: [
    { label: 'Committee', show: (r) => s(r.name) },
    { label: 'Members', show: (r) => s(r.members) },
    { label: 'Last meeting', show: (r) => d(r.lastMeeting) },
  ],
};

const DOCUMENTS: RegisterSpec = {
  name: 'documents', title: 'Approved documents', add: 'Add document', roles: QA, file: 'copy', attach: 'Attach a copy', empty: 'No documents recorded yet.',
  hint: 'The strategic plan (under five years old), the organisational structure, the M&E framework (revised every three years), policies, the budget and the audited accounts.',
  fields: [
    { key: 'kind', label: 'Document', type: 'select', options: DOCUMENT, required: true },
    { key: 'title', label: 'Document title', type: 'text', required: true },
    { key: 'approvedOn', label: 'Approved on', type: 'date', required: true },
    { key: 'approvedBy', label: 'Approved by', type: 'text' },
    { key: 'reviewDueOn', label: 'Review due', type: 'date' },
  ],
  columns: [
    { label: 'Document', show: (r) => `${s(r.title)} · ${label(DOCUMENT, r.kind)}` },
    { label: 'Approved', show: (r) => [d(r.approvedOn), s(r.approvedBy)].filter(Boolean).join(' · ') },
    { label: 'Review due', show: (r) => d(r.reviewDueOn) },
  ],
};

interface Measured { state: string | null; detail: string }

const MEASURED_COLOR: Record<string, string> = { MET: 'success.main', PARTLY: 'warning.main', NOT_MET: 'error.main', NA: 'text.secondary' };

const MEASURED_LABEL: Record<string, string> = { MET: 'Met', PARTLY: 'Partly met', NOT_MET: 'Not met', NA: 'Does not apply' };

/** The self-assessment's measure of a few checklist items, as tiles. */
export function MeasuredTiles({ items }: { items: [string, string, string][] }) {
  const q = useQuery({ queryKey: ['standards', 'more-evidence'], queryFn: () => api<Record<string, Measured>>('/api/standards/more-evidence', staff) });
  if (q.isLoading) return <Loading />;
  return (
    <>
      <ErrorAlert error={q.error} />
      <Grid container spacing={2}>
        {items.map(([key, code, title]) => {
          const m = q.data?.[key];
          return (
            <Grid key={key} size={{ xs: 12, md: 12 / items.length }}>
              <Card sx={{ height: '100%' }}>
                <CardContent>
                  <Typography variant="body2" color="text.secondary">{`${code} ${title}`}</Typography>
                  <Typography variant="h6" fontWeight={700} color={MEASURED_COLOR[m?.state ?? ''] ?? 'text.secondary'} sx={{ my: 0.5 }}>
                    {MEASURED_LABEL[m?.state ?? ''] ?? '—'}
                  </Typography>
                  <Typography variant="caption" color="text.secondary">{m?.detail}</Typography>
                </CardContent>
              </Card>
            </Grid>
          );
        })}
      </Grid>
    </>
  );
}

// ------------------------------------------------------------------ the generic register

export function Register({ spec, parent, parentKey, onPick, picked }: {
  spec: RegisterSpec; parent?: string; parentKey?: string; onPick?: (r: Row) => void; picked?: number | null;
}) {
  const allowed = useRoles();
  const edit = allowed(spec.roles);
  const qc = useQueryClient();
  const key = ['standards', 'register', spec.name, parent ?? ''];
  const q = useQuery({ queryKey: key, queryFn: () => api<Row[]>(`/api/standards/registers/${spec.name}${parent ? `?parent=${parent}` : ''}`, staff) });
  const [open, setOpen] = useState<Row | 'new' | null>(null);
  const [error, setError] = useState<unknown>(null);
  const saved = (rows: Row[]) => {
    qc.setQueryData(key, rows);
    qc.invalidateQueries({ queryKey: ['standards', 'governance'] });
    qc.invalidateQueries({ queryKey: ['standards', 'qa'] });
    qc.invalidateQueries({ queryKey: ['standards', 'register'] });
    qc.invalidateQueries({ queryKey: ['standards', 'more-evidence'] });
    qc.invalidateQueries({ queryKey: ['standards', 'online-info'] });
  };
  const remove = useMutation({ mutationFn: (id: number) => api<Row[]>(`/api/standards/registers/${spec.name}/${id}`, { ...staff, method: 'DELETE' }), onSuccess: saved, onError: setError });
  const attach = useMutation({
    mutationFn: ({ id, file }: { id: number; file: File }) => {
      const form = new FormData();
      form.append('file', file);
      return uploadForm<Row[]>(`/api/standards/registers/${spec.name}/${id}/file`, 'staff', form, 'POST');
    },
    onSuccess: saved, onError: setError,
  });
  if (q.isLoading) return <Loading />;
  const rows = q.data ?? [];
  return (
    <Card>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1.5 }}>
          <Box>
            <Typography variant="subtitle1" fontWeight={600}>{spec.title}</Typography>
            <Typography variant="body2" color="text.secondary">{spec.hint}</Typography>
          </Box>
          {edit && <Button startIcon={<AddIcon />} variant="contained" sx={{ flexShrink: 0, alignSelf: 'flex-start' }} onClick={() => setOpen('new')}>{spec.add}</Button>}
        </Stack>
        <ErrorAlert error={q.error ?? error} />
        <TableContainer>
          <Table size="small">
            <TableHead>
              <TableRow>
                {spec.columns.map((c) => <TableCell key={c.label}>{c.label}</TableCell>)}
                <TableCell>To see to</TableCell><TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((r) => (
                <TableRow key={r.id} hover={!!onPick} selected={picked === r.id} sx={{ opacity: r.active === false ? 0.6 : 1, cursor: onPick ? 'pointer' : undefined }}
                  onClick={onPick ? () => onPick(r) : undefined}>
                  {spec.columns.map((c, i) => <TableCell key={c.label} sx={i === 0 ? { fontWeight: 600 } : undefined}>{c.show(r)}</TableCell>)}
                  <TableCell>
                    {r.problems.length ? r.problems.map((p) => <Typography key={p} variant="body2" color="warning.main">{p}</Typography>)
                      : <Typography variant="body2" color="success.main">Nothing</Typography>}
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }} onClick={(e) => e.stopPropagation()}>
                    {spec.file && r.fileName && (
                      <Chip size="small" variant="outlined" label={r.fileName} sx={{ mr: 0.5, maxWidth: 160 }}
                        onClick={() => download(`/api/standards/registers/${spec.name}/${r.id}/file`, 'staff', r.fileName!).catch(setError)} />
                    )}
                    {edit && spec.file && (
                      <Tooltip title={spec.attach ?? 'Attach a file'}>
                        <IconButton size="small" component="label" aria-label={spec.attach ?? 'Attach a file'}>
                          <AttachIcon fontSize="small" />
                          <input type="file" hidden onChange={(e) => { const f = e.target.files?.[0]; if (f) attach.mutate({ id: r.id, file: f }); e.target.value = ''; }} />
                        </IconButton>
                      </Tooltip>
                    )}
                    {edit && <IconButton size="small" aria-label="Change" onClick={() => setOpen(r)}><EditIcon fontSize="small" /></IconButton>}
                    {edit && (
                      <IconButton size="small" aria-label="Remove" onClick={() => { if (window.confirm('Remove this record? This cannot be undone.')) remove.mutate(r.id); }}>
                        <DeleteIcon fontSize="small" />
                      </IconButton>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {!rows.length && <TableRow><TableCell colSpan={spec.columns.length + 2}>{spec.empty}</TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </CardContent>
      {open && (
        <RegisterDialog spec={spec} row={open === 'new' ? null : open} parent={parent} parentKey={parentKey}
          onClose={() => setOpen(null)} onSaved={(rows2) => { saved(rows2); setOpen(null); }} />
      )}
    </Card>
  );
}

function RegisterDialog({ spec, row, parent, parentKey, onClose, onSaved }: {
  spec: RegisterSpec; row: Row | null; parent?: string; parentKey?: string; onClose: () => void; onSaved: (rows: Row[]) => void;
}) {
  const initial: Record<string, unknown> = {};
  spec.fields.forEach((f) => {
    const v = row?.[f.key];
    initial[f.key] = f.type === 'bool' ? (row ? !!v : f.key === 'active') : v == null
      ? ((f.key === 'planYear' || f.key === 'appraisalYear') && !row ? String(new Date().getFullYear()) : '') : String(v);
  });
  const [f, setF] = useState<Record<string, unknown>>(initial);
  const save = useMutation({
    mutationFn: () => {
      const body: Record<string, unknown> = { ...f };
      if (!row && parentKey && parent && parent !== 'BOARD') body[parentKey] = parent;
      return api<Row[]>(row ? `/api/standards/registers/${spec.name}/${row.id}` : `/api/standards/registers/${spec.name}`, {
        ...staff, method: row ? 'PUT' : 'POST', body,
      });
    },
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{row ? spec.title : spec.add}</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          {spec.fields.map((x) => (
            <Grid key={x.key} size={{ xs: 12, sm: x.width ?? 6 }}>
              {x.type === 'bool' ? (
                <FormControlLabel control={<Switch checked={!!f[x.key]} onChange={(e) => setF({ ...f, [x.key]: e.target.checked })} />} label={x.label} />
              ) : x.type === 'select' ? (
                <TextField select fullWidth size="small" label={x.label} required={x.required} value={s(f[x.key])} onChange={(e) => setF({ ...f, [x.key]: e.target.value })}>
                  {!x.required && <MenuItem value="">—</MenuItem>}
                  {(x.options ?? []).map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
                </TextField>
              ) : (
                <TextField fullWidth size="small" label={x.label} required={x.required} multiline={x.type === 'long'} minRows={x.type === 'long' ? 2 : undefined}
                  type={x.type === 'date' ? 'date' : x.type === 'number' ? 'number' : 'text'}
                  slotProps={x.type === 'date' ? { inputLabel: { shrink: true } } : undefined}
                  value={s(f[x.key])} onChange={(e) => setF({ ...f, [x.key]: e.target.value })} />
              )}
            </Grid>
          ))}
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

interface CommitteeState { kind: string; name: string; id: number | null; members: number; lastMeeting: string | null; termsOfReference: boolean; state: string }

interface Governance {
  boardMembers: number; boardMeetings: number; minMeetings: number; lastBoardMeeting: string | null; membersOutOfTerm: number;
  committees: CommitteeState[]; documents: DocState[];
}

const STATE_COLOR: Record<string, 'success' | 'warning' | 'error'> = { OK: 'success', WARNING: 'warning', MISSING: 'error' };

export function GovernanceTab() {
  const g = useQuery({ queryKey: ['standards', 'governance'], queryFn: () => api<Governance>('/api/standards/governance', staff) });
  const [committee, setCommittee] = useState<Row | null>(null);
  return (
    <Stack spacing={2.5}>
      {g.data && (
        <Card>
          <CardContent>
            <Typography variant="subtitle1" fontWeight={600}>Where governance stands</Typography>
            <Typography variant="body2" sx={{ mt: 0.5 }}>
              {`${g.data.boardMembers} Board member(s) serving; ${g.data.boardMeetings} Board meeting(s) in the last 12 months (at least ${g.data.minMeetings}).`}
            </Typography>
            {g.data.membersOutOfTerm > 0 && <Alert severity="warning" sx={{ mt: 1 }}>{`${g.data.membersOutOfTerm} member(s) past their term or beyond two terms.`}</Alert>}
            <Grid container spacing={2} sx={{ mt: 1 }}>
              <Grid size={{ xs: 12, md: 6 }}>
                <Typography variant="body2" fontWeight={600} sx={{ mb: 0.5 }}>Required committees</Typography>
                {g.data.committees.map((c) => (
                  <Stack key={c.kind} direction="row" spacing={1} alignItems="center" sx={{ mb: 0.5 }}>
                    <Chip size="small" color={STATE_COLOR[c.state]} label={STATE_LABEL[c.state]} sx={{ minWidth: 84 }} />
                    <Typography variant="body2">{c.name}</Typography>
                  </Stack>
                ))}
              </Grid>
              <Grid size={{ xs: 12, md: 6 }}>
                <Typography variant="body2" fontWeight={600} sx={{ mb: 0.5 }}>Approved documents</Typography>
                {g.data.documents.map((x) => (
                  <Stack key={x.kind} direction="row" spacing={1} alignItems="center" sx={{ mb: 0.5 }}>
                    <Chip size="small" color={STATE_COLOR[x.state]} label={STATE_LABEL[x.state]} sx={{ minWidth: 84 }} />
                    <Typography variant="body2">{x.name}</Typography>
                    {x.approvedOn && <Typography variant="caption" color="text.secondary">{formatDate(x.approvedOn)}</Typography>}
                  </Stack>
                ))}
              </Grid>
            </Grid>
          </CardContent>
        </Card>
      )}
      <ErrorAlert error={g.error} />
      <Register spec={BOARD} />
      <Register spec={MEETINGS(null)} parent="BOARD" parentKey="committeeId" />
      <Register spec={COMMITTEES} onPick={setCommittee} picked={committee?.id ?? null} />
      {committee ? (
        <Grid container spacing={2.5}>
          <Grid size={{ xs: 12, lg: 6 }}><Register spec={{ ...MEMBERS, title: `Members: ${s(committee.name)}` }} parent={String(committee.id)} parentKey="committeeId" /></Grid>
          <Grid size={{ xs: 12, lg: 6 }}><Register spec={{ ...MEETINGS(committee.id), title: `Meetings: ${s(committee.name)}` }} parent={String(committee.id)} parentKey="committeeId" /></Grid>
        </Grid>
      ) : <Typography variant="body2" color="text.secondary">Pick a committee to see its members and meetings.</Typography>}
      <Register spec={DOCUMENTS} />
    </Stack>
  );
}
