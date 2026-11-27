import AddIcon from '@mui/icons-material/Add';
import AttachIcon from '@mui/icons-material/AttachFileOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/EditOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem,
  Stack, Switch, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDate, uploadForm } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { useRoles } from './MarksPages';

/**
 * b134: the registers behind NACTVET's Std 1 and the quality assurance committee (the Board, committees, meetings, approved
 * documents, the internal QA work plan, internal audits with their actions, employers' feedback), and what module hours and the
 * vocational centre category show.
 */
const staff = { realm: 'staff' as const };
const QA = ['INSTITUTION_ADMIN', 'QUALITY_ASSURANCE_OFFICER'];
const FEEDBACK = [...QA, 'IPT_COORDINATOR'];
const CAPACITY = [...QA, 'DEPUTY_PRINCIPAL_ACADEMIC'];

type Row = Record<string, unknown> & { id: number; problems: string[]; fileName?: string };
type FieldType = 'text' | 'long' | 'date' | 'number' | 'bool' | 'select';
interface FieldSpec { key: string; label: string; type: FieldType; options?: [string, string][]; required?: boolean; width?: number }
interface RegisterSpec {
  name: string; title: string; hint: string; add: string; fields: FieldSpec[]; columns: { label: string; show: (r: Row) => string }[];
  file?: string; attach?: string; roles: string[]; empty: string;
}

const ROLE: [string, string][] = [['CHAIR', 'Chair'], ['MEMBER', 'Member'], ['SECRETARY', 'Secretary']];
const label = (opts: [string, string][] | undefined, v: unknown) => opts?.find((o) => o[0] === v)?.[1] ?? (v == null ? '' : String(v));
const s = (v: unknown) => (v == null ? '' : String(v));
const d = (v: unknown) => (v ? formatDate(String(v)) : '');

const REPRESENTING: [string, string][] = [['OWNER', 'Owner of the college'], ['GOVERNMENT', 'Government'], ['PARENTS', 'Parents'], ['OCCUPATIONS', 'Occupations offered'],
  ['INDUSTRY', 'Industry and employers'], ['STAFF', 'Staff'], ['STUDENTS', 'Students'], ['OTHER', 'Other']];
const EXPERTISE: [string, string][] = [['PROGRAMMES', 'Programmes offered'], ['MANAGEMENT', 'Management'], ['FINANCE', 'Finance and planning'], ['LEGAL', 'Legal'], ['OTHER', 'Other']];
const COMMITTEE: [string, string][] = [['ACADEMIC', 'Academic Committee'], ['QUALITY_ASSURANCE', 'Quality Assurance Committee'],
  ['FINANCE_PLANNING', 'Finance and Planning Committee'], ['AUDIT', 'Audit Committee'], ['HUMAN_RESOURCES', 'Human Resource Management Committee'],
  ['STUDENT_WELFARE', "Students' Welfare Committee"], ['INDUSTRIAL_ATTACHMENT', 'Industrial Attachment Committee'], ['OTHER', 'Other committee']];
const DOCUMENT: [string, string][] = [['STRATEGIC_PLAN', 'Strategic plan'], ['ORGANOGRAM', 'Organisational structure'], ['ME_FRAMEWORK', 'Monitoring and evaluation framework'],
  ['QA_POLICY', 'Quality assurance policy'], ['HR_POLICY', 'HR policy'], ['SCHEME_OF_SERVICE', 'Scheme of service'], ['BUDGET', 'Approved budget'],
  ['AUDITED_ACCOUNTS', 'Audited financial statements'], ['OTHER', 'Other document']];
const PLAN_STATUS: [string, string][] = [['PLANNED', 'Planned'], ['DONE', 'Done'], ['DROPPED', 'Dropped']];
const ACTION_STATUS: [string, string][] = [['OPEN', 'Not done yet'], ['DONE', 'Done']];
const CHANNEL: [string, string][] = [['MEETING', 'Meeting'], ['SURVEY', 'Survey'], ['LETTER', 'Letter'], ['IPT_VISIT', 'Industrial attachment visit'], ['OTHER', 'Other']];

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

const MEMBERS: RegisterSpec = {
  name: 'committee-members', title: 'Members', add: 'Add member', roles: QA, empty: 'No members recorded yet.',
  hint: 'The QA committee is chaired by the Principal: tick "The Principal" for the chair.',
  fields: [
    { key: 'fullName', label: 'Full name', type: 'text', required: true },
    { key: 'role', label: 'Role', type: 'select', options: ROLE },
    { key: 'position', label: 'Position', type: 'text' },
    { key: 'principal', label: 'The Principal', type: 'bool' },
    { key: 'fromOn', label: 'From', type: 'date' },
    { key: 'toOn', label: 'To', type: 'date' },
    { key: 'active', label: 'Serving', type: 'bool' },
  ],
  columns: [
    { label: 'Member', show: (r) => `${s(r.fullName)}${r.principal ? ' (Principal)' : ''}` },
    { label: 'Role', show: (r) => [label(ROLE, r.role), s(r.position)].filter(Boolean).join(' · ') },
  ],
};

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

const WORK_PLAN: RegisterSpec = {
  name: 'work-plan', title: 'Annual QA work plan', add: 'Add activity', roles: QA, empty: 'No activities planned for the year yet.',
  hint: 'The internal quality assurance activities the committee plans for the year.',
  fields: [
    { key: 'planYear', label: 'Year', type: 'number', required: true },
    { key: 'activity', label: 'Activity', type: 'text', required: true, width: 12 },
    { key: 'responsible', label: 'Person responsible', type: 'text' },
    { key: 'dueOn', label: 'Due on', type: 'date' },
    { key: 'status', label: 'Status', type: 'select', options: PLAN_STATUS },
    { key: 'doneOn', label: 'Done on', type: 'date' },
    { key: 'note', label: 'Note', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Activity', show: (r) => `${s(r.activity)} (${s(r.planYear)})` },
    { label: 'Person responsible', show: (r) => s(r.responsible) },
    { label: 'Due on', show: (r) => d(r.dueOn) },
    { label: 'Status', show: (r) => `${label(PLAN_STATUS, r.status)}${r.doneOn ? ` ${d(r.doneOn)}` : ''}` },
  ],
};

const AUDITS: RegisterSpec = {
  name: 'audits', title: 'Internal audits', add: 'Add audit', roles: QA, file: 'report', attach: 'Attach the audit report', empty: 'No internal audits recorded yet.',
  hint: 'Each internal quality audit, its findings and the corrective and preventive actions that follow.',
  fields: [
    { key: 'auditedOn', label: 'Audited on', type: 'date', required: true },
    { key: 'scope', label: 'What was audited', type: 'text', required: true },
    { key: 'leadAuditor', label: 'Lead auditor', type: 'text' },
    { key: 'status', label: 'Status', type: 'select', options: [['OPEN', 'Still open'], ['CLOSED', 'Closed']] },
    { key: 'findings', label: 'Findings', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Audit', show: (r) => `${s(r.scope)} · ${d(r.auditedOn)}` },
    { label: 'Lead auditor', show: (r) => s(r.leadAuditor) },
    { label: 'Corrective actions', show: (r) => `${s(r.openActions)} of ${s(r.actions)} not done yet` },
  ],
};

const AUDIT_ACTIONS: RegisterSpec = {
  name: 'audit-actions', title: 'Corrective and preventive actions', add: 'Add action', roles: QA, empty: 'No actions recorded yet.',
  hint: 'What will be done about each finding, by whom and by when.',
  fields: [
    { key: 'finding', label: 'Audit finding', type: 'text', required: true, width: 12 },
    { key: 'kind', label: 'Kind', type: 'select', options: [['CORRECTIVE', 'Corrective'], ['PREVENTIVE', 'Preventive']] },
    { key: 'action', label: 'Action', type: 'text', required: true, width: 12 },
    { key: 'responsible', label: 'Person responsible', type: 'text' },
    { key: 'dueOn', label: 'Due on', type: 'date' },
    { key: 'status', label: 'Status', type: 'select', options: ACTION_STATUS },
    { key: 'doneOn', label: 'Done on', type: 'date' },
  ],
  columns: [
    { label: 'Finding and action', show: (r) => `${s(r.finding)}: ${s(r.action)}` },
    { label: 'Person responsible', show: (r) => s(r.responsible) },
    { label: 'Due on', show: (r) => d(r.dueOn) },
    { label: 'Status', show: (r) => label(ACTION_STATUS, r.status) },
  ],
};

const FEEDBACK_SPEC = (orgs: [string, string][], programmes: [string, string][]): RegisterSpec => ({
  name: 'employer-feedback', title: "Employers' feedback", add: 'Add feedback', roles: FEEDBACK, file: 'record', attach: 'Attach the record', empty: 'No feedback from employers recorded yet.',
  hint: 'What employers and placement organisations say about trainees and graduates, and what the college did about it.',
  fields: [
    { key: 'organisationId', label: 'Placement organisation', type: 'select', options: orgs },
    { key: 'employerName', label: 'Employer (if not listed)', type: 'text' },
    { key: 'programmeId', label: 'Programme', type: 'select', options: programmes },
    { key: 'receivedOn', label: 'Received on', type: 'date', required: true },
    { key: 'channel', label: 'How', type: 'select', options: CHANNEL },
    { key: 'rating', label: 'Rating (1 to 5)', type: 'number' },
    { key: 'comments', label: 'What they said', type: 'long', width: 12 },
    { key: 'actionTaken', label: 'Action taken', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Employer', show: (r) => `${s(r.employerName)}${r.programme ? ` · ${s(r.programme)}` : ''}` },
    { label: 'Received', show: (r) => `${d(r.receivedOn)} · ${label(CHANNEL, r.channel)}${r.rating ? ` · ${s(r.rating)}/5` : ''}` },
    { label: 'What they said', show: (r) => s(r.comments) },
  ],
});

// ------------------------------------------------------------------ the generic register

function Register({ spec, parent, parentKey, onPick, picked }: {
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
    initial[f.key] = f.type === 'bool' ? (row ? !!v : f.key === 'active') : v == null ? (f.key === 'planYear' && !row ? String(new Date().getFullYear()) : '') : String(v);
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

// ------------------------------------------------------------------ Std 1: governance

interface DocState { kind: string; name: string; id: number | null; title: string | null; approvedOn: string | null; reviewDueOn: string | null; state: string; detail: string }
interface CommitteeState { kind: string; name: string; id: number | null; members: number; lastMeeting: string | null; termsOfReference: boolean; state: string }
interface Governance {
  boardMembers: number; boardMeetings: number; minMeetings: number; lastBoardMeeting: string | null; membersOutOfTerm: number;
  committees: CommitteeState[]; documents: DocState[];
}
const STATE_COLOR: Record<string, 'success' | 'warning' | 'error'> = { OK: 'success', WARNING: 'warning', MISSING: 'error' };
const STATE_LABEL: Record<string, string> = { OK: 'In place', WARNING: 'To see to', MISSING: 'Missing' };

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

// ------------------------------------------------------------------ the QA committee's workspace

interface Qa {
  committeeId: number | null; members: number; chair: string | null; chairIsPrincipal: boolean; planYear: number; planItems: number; planDone: number;
  planOverdue: number; auditsThisYear: number; openActions: number; overdueActions: number; policy: DocState;
}

export function QaCommitteeTab() {
  const q = useQuery({ queryKey: ['standards', 'qa'], queryFn: () => api<Qa>('/api/standards/qa', staff) });
  const [audit, setAudit] = useState<Row | null>(null);
  const year = new Date().getFullYear();
  if (q.isLoading) return <Loading />;
  const x = q.data;
  return (
    <Stack spacing={2.5}>
      <ErrorAlert error={q.error} />
      {x && (
        <Grid container spacing={2}>
          {[
            { l: 'QA committee', v: x.committeeId ? `${x.members} member(s)` : 'Not set up', bad: !x.committeeId || !x.chairIsPrincipal,
              h: x.committeeId ? (x.chairIsPrincipal ? `Chaired by the Principal, ${x.chair}` : 'The chair is not marked as the Principal') : 'Add it under Governance › Committees' },
            { l: 'QA policy', v: STATE_LABEL[x.policy.state], bad: x.policy.state !== 'OK', h: x.policy.detail },
            { l: `Work plan ${x.planYear}`, v: `${x.planDone} of ${x.planItems} done`, bad: x.planItems === 0 || x.planOverdue > 0, h: `${x.planOverdue} overdue` },
            { l: 'Audit actions not done yet', v: String(x.openActions), bad: x.overdueActions > 0, h: `${x.overdueActions} overdue; ${x.auditsThisYear} audit(s) this year` },
          ].map((t) => (
            <Grid key={t.l} size={{ xs: 12, sm: 6, md: 3 }}>
              <Card sx={{ height: '100%' }}>
                <CardContent>
                  <Typography variant="body2" color="text.secondary">{t.l}</Typography>
                  <Typography variant="h6" fontWeight={700} color={t.bad ? 'warning.main' : 'success.main'} sx={{ my: 0.5 }}>{t.v}</Typography>
                  <Typography variant="caption" color="text.secondary">{t.h}</Typography>
                </CardContent>
              </Card>
            </Grid>
          ))}
        </Grid>
      )}
      {x?.committeeId && <Register spec={{ ...MEMBERS, title: 'QA committee members' }} parent={String(x.committeeId)} parentKey="committeeId" />}
      <Register spec={WORK_PLAN} parent={String(year)} parentKey="planYear" />
      <Register spec={AUDITS} onPick={setAudit} picked={audit?.id ?? null} />
      {audit ? <Register spec={{ ...AUDIT_ACTIONS, title: `Actions: ${s(audit.scope)}` }} parent={String(audit.id)} parentKey="auditId" />
        : <Typography variant="body2" color="text.secondary">Pick an audit to see its corrective and preventive actions.</Typography>}
    </Stack>
  );
}

// ------------------------------------------------------------------ evidence: employers, module hours, Std 6, the further figures

interface Hours {
  programmeId: number; code: string; name: string; curriculumId: number | null; curriculumVersion: number | null; modules: number; modulesWithoutHours: number;
  theoryHours: number; practicalHours: number; softSkillsHours: number; practicalPct: number | null; softSkillsPct: number | null; hospitality: boolean;
  practicalTarget: number; softSkillsTarget: number; state: string; problems: string[];
}
interface Vtc {
  applies: boolean; held: string | null; sectorSpecific: boolean; meets: string | null; occupations: number; occupationsAboveLevelTwo: number; highestLevel: number;
  boardMembers: number; categories: { category: string; met: boolean; reasons: string[] }[];
}
interface Thresholds {
  practicalMinPct: number; softSkillsMinPct: number; hospitalitySoftSkillsPct: number; digitalLibraryPct: number; resultsUploadDays: number;
  boardMinMeetings: number; boardTermYears: number; boardMaxTerms: number; strategicPlanYears: number; meFrameworkYears: number;
  vtcCategory: string | null; vtcSectorSpecific: boolean; digitalDeliveryPct: number; trainerMaxHours: number; mentorMaxPerDay: number;
  librarySeatsPct: number; librarySeats: number | null;
}

export function EvidenceTab() {
  const orgs = useQuery({ queryKey: ['standards', 'attachment'], queryFn: () => api<{ organisations: { id: number; name: string }[] }>('/api/standards/attachment', staff) });
  const hours = useQuery({ queryKey: ['standards', 'curriculum-hours'], queryFn: () => api<Hours[]>('/api/standards/curriculum-hours', staff) });
  const programmes: [string, string][] = (hours.data ?? []).map((h) => [String(h.programmeId), `${h.code} ${h.name}`]);
  const orgOptions: [string, string][] = (orgs.data?.organisations ?? []).map((o) => [String(o.id), o.name]);
  return (
    <Stack spacing={2.5}>
      <Register spec={FEEDBACK_SPEC(orgOptions, programmes)} />
      <HoursCard />
      <VtcCard />
      <ThresholdsCard />
    </Stack>
  );
}

function HoursCard() {
  const allowed = useRoles();
  const edit = allowed(CAPACITY);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['standards', 'curriculum-hours'], queryFn: () => api<Hours[]>('/api/standards/curriculum-hours', staff) });
  const set = useMutation({
    mutationFn: ({ id, on }: { id: number; on: boolean }) => api<Hours[]>(`/api/standards/curriculum-hours/${id}/hospitality`, { ...staff, method: 'PUT', body: { hospitality: on } }),
    onSuccess: (rows) => qc.setQueryData(['standards', 'curriculum-hours'], rows),
  });
  return (
    <Card>
      <CardContent>
        <Typography variant="subtitle1" fontWeight={600}>Practical and soft-skills shares</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          From each module's theory and practical hours in the approved curriculum (Academic › Modules). Hospitality programmes need 40% soft skills.
        </Typography>
        <ErrorAlert error={q.error ?? set.error} />
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Programme</TableCell><TableCell>Practical</TableCell><TableCell>Soft skills</TableCell><TableCell>Hospitality</TableCell><TableCell>To see to</TableCell></TableRow></TableHead>
            <TableBody>
              {(q.data ?? []).map((h) => (
                <TableRow key={h.programmeId}>
                  <TableCell>
                    <Typography variant="body2" fontWeight={600}>{`${h.code} ${h.name}`}</Typography>
                    <Typography variant="caption" color="text.secondary">{h.curriculumVersion ? `Curriculum version ${h.curriculumVersion}, ${h.modules} module(s)` : 'No approved curriculum'}</Typography>
                  </TableCell>
                  <TableCell>{h.practicalPct == null ? '—' : `${h.practicalPct}% (at least ${h.practicalTarget}%)`}</TableCell>
                  <TableCell>{h.softSkillsPct == null ? '—' : `${h.softSkillsPct}% (at least ${h.softSkillsTarget}%)`}</TableCell>
                  <TableCell><Switch size="small" checked={h.hospitality} disabled={!edit || set.isPending} onChange={(e) => set.mutate({ id: h.programmeId, on: e.target.checked })} /></TableCell>
                  <TableCell>
                    {h.problems.length ? h.problems.map((p) => <Typography key={p} variant="body2" color="warning.main">{p}</Typography>)
                      : <Typography variant="body2" color="success.main">Nothing</Typography>}
                  </TableCell>
                </TableRow>
              ))}
              {!q.data?.length && <TableRow><TableCell colSpan={5}>No active programmes.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </CardContent>
    </Card>
  );
}

function VtcCard() {
  const q = useQuery({ queryKey: ['standards', 'vtc'], queryFn: () => api<Vtc>('/api/standards/vtc', staff) });
  const v = q.data;
  return (
    <Card>
      <CardContent>
        <Typography variant="subtitle1" fontWeight={600}>Vocational centre category (Std 6)</Typography>
        <ErrorAlert error={q.error} />
        {v && !v.applies && <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>No NVA programmes: Std 6 does not apply.</Typography>}
        {v?.applies && (
          <>
            <Typography variant="body2" sx={{ mt: 0.5 }}>
              {`${v.occupations} occupation(s) offered, ${v.occupationsAboveLevelTwo} above level II; a Board of ${v.boardMembers}. `}
              {v.meets ? `The records meet category ${v.meets}.` : 'The records meet no category yet.'}
              {v.held ? ` The centre holds category ${v.held}.` : ' Record the category the centre holds below.'}
            </Typography>
            <Stack direction="row" spacing={1} sx={{ mt: 1, flexWrap: 'wrap' }} useFlexGap>
              {v.categories.map((c) => (
                <Tooltip key={c.category} title={c.reasons.join('; ') || 'Met'}>
                  <Chip color={c.met ? 'success' : 'default'} variant={v.held === c.category ? 'filled' : 'outlined'} label={`Category ${c.category}`} />
                </Tooltip>
              ))}
            </Stack>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
              CIMS reads Std 6 as: A 8 occupations (4 for one sector), 4 above level II, a Board of 7; B 5 (2), 2 above level II, a Board of 7; C up to level II, a Board of 3; D at least one occupation, a Board of 3.
            </Typography>
          </>
        )}
      </CardContent>
    </Card>
  );
}

function ThresholdsCard() {
  const allowed = useRoles();
  const edit = allowed(QA);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['standards', 'thresholds'], queryFn: () => api<Thresholds>('/api/standards/thresholds', staff) });
  const [f, setF] = useState<Thresholds | null>(null);
  useEffect(() => { if (q.data) setF(q.data); }, [q.data]);
  const save = useMutation({
    mutationFn: () => api<Thresholds>('/api/standards/thresholds', { ...staff, method: 'PUT', body: f }),
    onSuccess: (x) => { qc.setQueryData(['standards', 'thresholds'], x); qc.invalidateQueries({ queryKey: ['standards'] }); },
  });
  if (!f) return <ErrorAlert error={q.error} />;
  const n = (k: keyof Thresholds, l: string) => (
    <TextField fullWidth size="small" type="number" label={l} disabled={!edit} value={String(f[k] ?? '')}
      onChange={(e) => setF({ ...f, [k]: e.target.value === '' ? 0 : Number(e.target.value) })} />
  );
  return (
    <Card>
      <CardContent>
        <Typography variant="subtitle1" fontWeight={600}>More figures the standards give</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Change them when NACTVET says otherwise; the self-assessment uses them.</Typography>
        <Grid container spacing={2}>
          <Grid size={{ xs: 6, sm: 3 }}>{n('practicalMinPct', 'Practical at least (%)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('softSkillsMinPct', 'Soft skills at least (%)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('hospitalitySoftSkillsPct', 'Soft skills, hospitality (%)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('digitalLibraryPct', 'Library digital at least (%)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('resultsUploadDays', 'Results to NACTVET within (days)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('boardMinMeetings', 'Board meetings a year')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('boardTermYears', 'Board term (years)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('boardMaxTerms', 'Board terms at most')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('strategicPlanYears', 'Strategic plan (years)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('meFrameworkYears', 'M&E framework revised every (years)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('digitalDeliveryPct', 'Delivery digitised at least (%)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('trainerMaxHours', "Trainer's hours a week at most")}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('mentorMaxPerDay', 'Trainees a mentor sees a day at most')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>{n('librarySeatsPct', 'Library seats for (% of trainees)')}</Grid>
          <Grid size={{ xs: 6, sm: 3 }}>
            <TextField fullWidth size="small" type="number" label="Library seats" disabled={!edit} value={f.librarySeats ?? ''}
              onChange={(e) => setF({ ...f, librarySeats: e.target.value === '' ? null : Number(e.target.value) })} />
          </Grid>
          <Grid size={{ xs: 6, sm: 3 }}>
            <TextField select fullWidth size="small" label="Centre category held" disabled={!edit} value={f.vtcCategory ?? ''}
              onChange={(e) => setF({ ...f, vtcCategory: e.target.value || null })}>
              <MenuItem value="">—</MenuItem>
              {['A', 'B', 'C', 'D'].map((c) => <MenuItem key={c} value={c}>{`Category ${c}`}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, sm: 3 }}>
            <FormControlLabel control={<Switch checked={f.vtcSectorSpecific} disabled={!edit} onChange={(e) => setF({ ...f, vtcSectorSpecific: e.target.checked })} />}
              label="Trains for one sector" />
          </Grid>
        </Grid>
        {edit && <Box sx={{ mt: 2, textAlign: 'right' }}><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button></Box>}
        <ErrorAlert error={save.error} />
      </CardContent>
    </Card>
  );
}
