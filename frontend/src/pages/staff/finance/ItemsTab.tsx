// Part of the FinancePages pages (split from FinancePages.tsx in b419, review R-10).
import { useWords } from '../../../components/schoolWords';
import AddIcon from '@mui/icons-material/Add';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import DownloadIcon from '@mui/icons-material/Download';
import { Alert, Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, InputAdornment, LinearProgress, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { api, download, formatDate, formatTzs } from '../../../api/client';
import type { ClearanceImpact, ClearanceGateRule, CollectionsReport, DebtorsReport, FeeItem, FeeStructure, PaymentChannel } from '../../../api/types';
import { useJobAction } from '../../../components/JobProgress';
import { ErrorAlert, Loading, humanise, statusColour } from '../../../components/common';
import { useInstitution } from '../../../components/InstitutionContext';
import { pcodeOnly } from '../../../components/programmeCodes';
import { categoryFromName, codeFromName, missingCommonItems, priorityFor, type FeeItemGuess } from '../feeItemPredict';
import { BulkResult, staff, useRoles, useYears } from './shared';

const CATEGORIES = ['TUITION', 'REGISTRATION', 'EXAMINATION', 'ACCOMMODATION', 'CAUTION', 'STUDENT_UNION', 'OTHER'];

// ============================================================ fee items

export function ItemsTab() {
  const inst = useInstitution();
  const gepg = (inst.payment?.mode ?? 'GEPG') === 'GEPG';
  const school = inst.kind === 'SCHOOL'; // b445: a school's common fee items
  const qc = useQueryClient();
  const { canEdit } = useRoles();
  const items = useQuery({ queryKey: ['staff', 'fee-items'], queryFn: () => api<FeeItem[]>('/api/finance/fee-items', staff) });
  // b446: with its own accounts, an institution says which account each fee item is paid into (e.g. school fees to NMB, transport to CRDB)
  const accounts = useQuery({ queryKey: ['staff', 'payment-channels'], enabled: !gepg,
    queryFn: () => api<{ channels: PaymentChannel[] }>('/api/finance/payment-channels', staff) });
  const channels = (accounts.data?.channels ?? []).filter((c) => c.active);
  const accountLabel = (id?: number | null) => {
    const c = accounts.data?.channels.find((x) => x.id === id);
    return c ? `${c.label} ${c.accountNumber}` : 'Any account';
  };
  type Form = { id?: number; code: string; name: string; category: string; gfsCode: string; allocationPriority: string; active: boolean; paymentChannelId: string; touched?: string[] };
  const [form, setForm] = useState<Form | null>(null);
  // b332: on a new item, the code, category and priority follow the name until the Bursar sets them
  const auto = (f: Form, field: string) => !f.id && !(f.touched ?? []).includes(field);
  const touch = (f: Form, field: string): string[] => [...new Set([...(f.touched ?? []), field])];
  const named = (f: Form, name: string): Form => {
    const category = auto(f, 'category') ? categoryFromName(name) : f.category;
    return {
      ...f, name,
      code: auto(f, 'code') ? codeFromName(name) : f.code,
      category,
      allocationPriority: auto(f, 'priority') ? String(priorityFor(category)) : f.allocationPriority,
    };
  };
  const pick = (f: Form, c: FeeItemGuess): Form => ({ ...f, code: c.code, name: c.name, category: c.category, allocationPriority: String(c.allocationPriority), touched: [] });
  const suggested = (f: Form, field: string, value: string) => auto(f, field) && value !== '' && f.name.trim() !== '';
  const save = useMutation({
    mutationFn: (f: Form) => api<FeeItem>(f.id ? `/api/finance/fee-items/${f.id}` : '/api/finance/fee-items', {
      method: f.id ? 'PUT' : 'POST', ...staff,
      body: { code: f.code.trim().toUpperCase(), name: f.name, category: f.category, gfsCode: f.gfsCode, allocationPriority: Number(f.allocationPriority) || 100, active: f.active,
        paymentChannelId: f.paymentChannelId ? Number(f.paymentChannelId) : null },
    }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'fee-items'] }); },
  });
  if (items.isLoading) return <Loading />;
  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 2 }}>
        <Typography variant="body2" color="text.secondary">Payments are applied to the first instalment, then by priority (lower first) — e.g. the registration fee before tuition.</Typography>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} sx={{ whiteSpace: 'nowrap', ml: 2 }}
          onClick={() => setForm({ code: '', name: '', category: 'OTHER', gfsCode: '', allocationPriority: '100', active: true, paymentChannelId: '' })}>New fee item</Button>}
      </Stack>
      <Card><TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Category</TableCell>{gepg && <TableCell>GFS code</TableCell>}{!gepg && <TableCell>Paid into</TableCell>}<TableCell align="center">Priority</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {items.data?.map((i) => (
            <TableRow key={i.id} hover sx={{ cursor: canEdit ? 'pointer' : 'default' }}
              onClick={() => canEdit && setForm({ id: i.id, code: i.code, name: i.name, category: i.category, gfsCode: i.gfsCode ?? '', allocationPriority: String(i.allocationPriority), active: i.active, paymentChannelId: i.paymentChannelId ? String(i.paymentChannelId) : '' })}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{i.code}</TableCell><TableCell>{i.name}</TableCell><TableCell>{humanise(i.category)}</TableCell>
              {gepg && <TableCell>{i.gfsCode ?? '—'}</TableCell>}{!gepg && <TableCell>{accountLabel(i.paymentChannelId)}</TableCell>}<TableCell align="center">{i.allocationPriority}</TableCell>
              <TableCell>{i.active ? <Chip size="small" color="success" label="Active" /> : <Chip size="small" label="Inactive" />}</TableCell>
            </TableRow>
          ))}
          {!items.data?.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 2 }}>No fee items yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table></TableContainer></Card>
      <Dialog open={!!form} onClose={() => setForm(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{form?.id ? 'Edit fee item' : 'New fee item'}</DialogTitle>
        {form && (
          <DialogContent>
            {!form.id && missingCommonItems(items.data ?? [], school).length > 0 && (
              <Box sx={{ mb: 2, p: 1.5, borderRadius: 2, bgcolor: 'action.hover' }}>
                <Typography variant="body2" sx={{ mb: 1, display: 'flex', alignItems: 'center', gap: 0.75 }}>
                  <AutoAwesomeIcon fontSize="small" color="primary" />Pick a common fee item, or type your own name below.
                </Typography>
                <Stack direction="row" useFlexGap sx={{ flexWrap: 'wrap', gap: 1 }}>
                  {missingCommonItems(items.data ?? [], school).map((c) => (
                    <Chip key={c.code} label={c.name} size="small" clickable variant={form.code === c.code ? 'filled' : 'outlined'}
                      color={form.code === c.code ? 'primary' : 'default'} onClick={() => setForm(pick(form, c))} />
                  ))}
                </Stack>
              </Box>
            )}
            <Grid container spacing={2} sx={{ mt: 0.5 }}>
              <Grid size={{ xs: 12, sm: 7 }}><TextField label="Name" fullWidth autoFocus={!form.id} value={form.name} placeholder="e.g. Tuition fee"
                onChange={(e) => setForm(named(form, e.target.value))} /></Grid>
              <Grid size={{ xs: 12, sm: 5 }}><TextField label="Code" fullWidth value={form.code} disabled={!!form.id}
                helperText={form.id ? 'Printed on invoices; cannot change' : suggested(form, 'code', form.code) ? 'Suggested from the name' : 'e.g. TUITION'}
                onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase().replace(/[^A-Z0-9_-]/g, ''), touched: touch(form, 'code') })} inputProps={{ maxLength: 30 }} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField select label="Category" fullWidth value={form.category}
                helperText={suggested(form, 'category', form.category) && form.category !== 'OTHER' ? 'Suggested from the name' : undefined}
                onChange={(e) => {
                  const category = e.target.value;
                  setForm({ ...form, category, touched: touch(form, 'category'),
                    allocationPriority: auto(form, 'priority') ? String(priorityFor(category)) : form.allocationPriority });
                }}>
                {CATEGORIES.map((c) => <MenuItem key={c} value={c}>{humanise(c)}</MenuItem>)}</TextField></Grid>
              {gepg && <Grid size={{ xs: 6, sm: 3 }}><TextField label="GFS code" fullWidth value={form.gfsCode} onChange={(e) => setForm({ ...form, gfsCode: e.target.value })} /></Grid>}
              <Grid size={{ xs: 6, sm: gepg ? 3 : 6 }}><TextField label="Priority" fullWidth value={form.allocationPriority}
                helperText={!form.id ? 'Lower is paid first' : undefined}
                onChange={(e) => setForm({ ...form, allocationPriority: e.target.value.replace(/\D/g, ''), touched: touch(form, 'priority') })} /></Grid>
              {!gepg && <Grid size={12}><TextField select label="Paid into" fullWidth value={form.paymentChannelId}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
                helperText={channels.length ? 'The account parents are told to pay this item into' : (school ? "Add the school's accounts" : "Add the institution's accounts") + ' under Payment methods first'}
                onChange={(e) => setForm({ ...form, paymentChannelId: e.target.value })}>
                <MenuItem value="">{school ? "Any of the school's accounts" : "Any of the institution's accounts"}</MenuItem>
                {channels.map((c) => <MenuItem key={c.id} value={String(c.id)}>{c.label} · {c.accountNumber}{c.accountName ? ` · ${c.accountName}` : ''}</MenuItem>)}
              </TextField></Grid>}
              <Grid size={12}><FormControlLabel control={<Switch checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />} label="Active (available for new fee structures)" /></Grid>
            </Grid>
            <ErrorAlert error={save.error} />
          </DialogContent>
        )}
        <DialogActions>
          <Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!form?.code || !form?.name || save.isPending} onClick={() => form && save.mutate(form)}>Save</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}

// ============================================================ clearance rules

const GATE_TEXT: Record<string, string> = {
  REGISTRATION: 'Before Registry approves registration', EXAMINATION: 'Before sitting semester examinations', RESULTS: 'Before results are released',
  HOSTEL: 'Before a hostel place is confirmed', GRADUATION: 'Before graduation clearance',
};

/** b243: an approved structure's instalments applied to the annual invoices already issued from it or an earlier version. */
export function ApplyInstalmentsDialog({ structure, label, onClose }: { structure: FeeStructure; label: string; onClose: () => void }) {
  type R = { invoices: number; changed: number; alreadySo: number; applied: boolean; skipped: { invoiceNo: string; payer: string; reason: string }[] };
  const qc = useQueryClient();
  const url = `/api/finance/fee-structures/${structure.id}/apply-instalments`;
  const preview = useQuery({ queryKey: ['staff', 'replan', structure.id], queryFn: () => api<R>(url, { method: 'POST', ...staff }), gcTime: 0 });
  const apply = useJobAction<R>(() => `${url}?apply=true`, {
    onDone: () => { qc.invalidateQueries({ queryKey: ['staff', 'gate-impact'] }); },
  });
  const d = apply.data ?? preview.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Apply instalments to invoices</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          The annual invoices already issued for {label} (from this version or an earlier one) take this structure&apos;s instalments. Each invoice
          keeps its total; what a student has paid fills the earliest instalment first. Nobody is billed again.
        </Typography>
        <ErrorAlert error={preview.error ?? apply.error} />
        {preview.isLoading && <LinearProgress sx={{ my: 1 }} />}
        {apply.bar}
        {d && (
          <Stack spacing={1}>
            {apply.data
              ? <Alert severity="success">{d.changed} invoice{d.changed === 1 ? '' : 's'} now follow{d.changed === 1 ? 's' : ''} this structure&apos;s instalments.</Alert>
              : <Typography>{d.invoices} invoice(s): <strong>{d.changed}</strong> would change, {d.alreadySo} already match{d.skipped.length ? `, ${d.skipped.length} left as they are` : ''}.</Typography>}
            {d.skipped.length > 0 && (
              <Box sx={{ maxHeight: 220, overflow: 'auto' }}>
                {d.skipped.map((x) => <Typography key={x.invoiceNo} variant="body2" color="text.secondary">{x.invoiceNo} · {x.payer}: {x.reason}</Typography>)}
              </Box>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{apply.data ? 'Close' : 'Cancel'}</Button>
        {!apply.data && <Button variant="contained" disabled={!d || d.changed === 0 || apply.isPending} onClick={() => apply.mutate()}>
          {d && d.changed ? `Apply to ${d.changed} invoice${d.changed === 1 ? '' : 's'}` : 'Nothing to change'}</Button>}
      </DialogActions>
    </Dialog>
  );
}

type AllInFirst = { academicYearId: number; approved: number; allInFirst: number; withDraft: number;
  items: { feeItemId: number; code: string; name: string; category: string; structures: number; total: number }[] };

function Skipped({ list }: { list: BulkResult['skipped'] }) {
  if (!list.length) return null;
  return (
    <Box sx={{ maxHeight: 220, overflow: 'auto', mt: 1 }}>
      {list.map((x, i) => <Typography key={i} variant="body2" color="text.secondary">{x.structure}: {x.note}</Typography>)}
    </Box>
  );
}

const SHARES = ['50/50', '60/40', '40/30/30', '25/25/25/25'];

/** b244: new draft versions of the structures that put the whole year in the first instalment, with the chosen items split. */
export function SplitStructuresDialog({ yearId, year, onClose }: { yearId: number; year: string; onClose: () => void }) {
  const qc = useQueryClient();
  const plan = useQuery({ queryKey: ['staff', 'all-in-first', yearId], gcTime: 0,
    queryFn: () => api<AllInFirst>(`/api/finance/fee-structures/all-in-first?academicYearId=${yearId}`, staff) });
  const [chosen, setChosen] = useState<number[] | null>(null);
  const [shares, setShares] = useState('50/50');
  const picked = chosen ?? plan.data?.items.filter((i) => i.category === 'TUITION').map((i) => i.feeItemId) ?? [];
  const parts = shares.split(/[/,\s]+/).filter(Boolean).map(Number);
  const valid = parts.length >= 2 && parts.length <= 4 && parts.every((x) => x > 0) && Math.abs(parts.reduce((a, b) => a + b, 0) - 100) < 0.001;
  const split = useMutation({
    mutationFn: () => api<BulkResult>('/api/finance/fee-structures/split', { method: 'POST', ...staff, body: { academicYearId: yearId, feeItemIds: picked, shares: parts } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'fee-structures'] }),
  });
  const d = plan.data;
  const toMake = d ? d.allInFirst - d.withDraft : 0;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Split fee structures into instalments — {year}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={plan.error ?? split.error} />
        {plan.isLoading && <LinearProgress sx={{ my: 1 }} />}
        {split.data ? (
          <>
            <Alert severity="success">{split.data.done} new draft version{split.data.done === 1 ? '' : 's'} made. Nothing is used until approved: another member of the
              Bursar&apos;s office opens Fee setup › Fee structures and uses <strong>Approve all drafts</strong>, then <strong>Apply instalments to invoices</strong> so
              the invoices already issued follow them.</Alert>
            <Skipped list={split.data.skipped} />
          </>
        ) : d && (
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              {d.allInFirst} of the {d.approved} approved fee structures put the whole year&apos;s fees in the first instalment{d.withDraft ? ` (${d.withDraft} already ${d.withDraft === 1 ? 'has a draft' : 'have drafts'} waiting and ${d.withDraft === 1 ? 'is' : 'are'} left out)` : ''}.
              Each gets a new draft version with the items ticked here split into instalments; the other items stay in the first instalment and the year&apos;s totals do not change.
            </Typography>
            <Box>
              <Typography variant="subtitle2">Fee items to split</Typography>
              {d.items.map((i) => (
                <FormControlLabel key={i.feeItemId} sx={{ display: 'flex' }} label={<>{i.name} <Typography component="span" variant="caption" color="text.secondary">· {humanise(i.category)} · in {i.structures} structure{i.structures === 1 ? '' : 's'}</Typography></>}
                  control={<Checkbox size="small" checked={picked.includes(i.feeItemId)}
                    onChange={(e) => setChosen(e.target.checked ? [...picked, i.feeItemId] : picked.filter((x) => x !== i.feeItemId))} />} />
              ))}
            </Box>
            <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
              <TextField fullWidth={false} size="small" label="Shares (%)" value={shares} onChange={(e) => setShares(e.target.value)} sx={{ width: 160 }}
                error={!valid} helperText={valid ? `${parts.length} instalments` : '2 to 4 parts adding up to 100'} />
              {SHARES.map((x) => <Chip key={x} label={x} size="small" variant={shares === x ? 'filled' : 'outlined'} onClick={() => setShares(x)} />)}
            </Stack>
          </Stack>
        )}
        {split.isPending && <LinearProgress sx={{ mt: 2 }} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{split.data ? 'Close' : 'Cancel'}</Button>
        {!split.data && <Button variant="contained" disabled={!toMake || !picked.length || !valid || split.isPending} onClick={() => split.mutate()}>
          Make {toMake} draft{toMake === 1 ? '' : 's'}</Button>}
      </DialogActions>
    </Dialog>
  );
}

/** b244: every approved structure of the year applied to its annual invoices already issued (b243), preview first. */
export function ApplyAllDialog({ yearId, year, onClose }: { yearId: number; year: string; onClose: () => void }) {
  const qc = useQueryClient();
  const url = `/api/finance/fee-structures/apply-instalments?academicYearId=${yearId}`;
  const preview = useQuery({ queryKey: ['staff', 'replan-all', yearId], gcTime: 0, queryFn: () => api<BulkResult>(url, { method: 'POST', ...staff }) });
  const apply = useJobAction<BulkResult>(() => `${url}&apply=true`, {
    onDone: () => { qc.invalidateQueries({ queryKey: ['staff', 'gate-impact'] }); },
  });
  const d = apply.data ?? preview.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Apply instalments to invoices — {year}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Every annual invoice already issued for {year} takes the instalments of its programme&apos;s approved fee structure. Each invoice keeps its total;
          what a student has paid fills the earliest instalment first. Nobody is billed again.
        </Typography>
        <ErrorAlert error={preview.error ?? apply.error} />
        {preview.isLoading && <LinearProgress sx={{ my: 1 }} />}
        {apply.bar}
        {d && (apply.data
          ? <Alert severity="success">{d.invoicesChanged} invoice{d.invoicesChanged === 1 ? '' : 's'} in {d.done} fee structure{d.done === 1 ? '' : 's'} now follow the instalments.</Alert>
          : <Typography><strong>{d.invoicesChanged}</strong> invoice{d.invoicesChanged === 1 ? '' : 's'} in {d.done} fee structure{d.done === 1 ? '' : 's'} would change{d.skipped.length ? `; ${d.skipped.length} left as they are:` : '.'}</Typography>)}
        {d && <Skipped list={d.skipped} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{apply.data ? 'Close' : 'Cancel'}</Button>
        {!apply.data && <Button variant="contained" disabled={!d || !d.invoicesChanged || apply.isPending} onClick={() => apply.mutate()}>
          {d?.invoicesChanged ? `Apply to ${d.invoicesChanged} invoice${d.invoicesChanged === 1 ? '' : 's'}` : 'Nothing to change'}</Button>}
      </DialogActions>
    </Dialog>
  );
}

export function GatesTab() {
  const qc = useQueryClient();
  const { isBursar } = useRoles();
  const gates = useQuery({ queryKey: ['staff', 'gates'], queryFn: () => api<ClearanceGateRule[]>('/api/finance/clearance-gates', staff) });
  const [edits, setEdits] = useState<Record<string, ClearanceGateRule>>({});
  const [looking, setLooking] = useState<string>('REGISTRATION');
  const save = useMutation({
    mutationFn: (g: ClearanceGateRule) => api<ClearanceGateRule[]>(`/api/finance/clearance-gates/${g.gate}`, { method: 'PUT', ...staff, body: g }),
    onSuccess: (d, g) => { qc.setQueryData(['staff', 'gates'], d); setEdits((e) => { const n = { ...e }; delete n[g.gate]; return n; }); },
  });
  if (gates.isLoading) return <Loading />;
  return (
    <Card>
      <CardContent sx={{ pb: 0 }}>
        <Typography variant="body2" color="text.secondary">What must be paid of the year's fees before each step. A rule can require a share of the annual fees, the whole first instalment, or both.</Typography>
      </CardContent>
      <TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Step</TableCell><TableCell>Enabled</TableCell><TableCell>Minimum paid</TableCell><TableCell>First instalment</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {gates.data?.map((g0) => {
            const g = edits[g0.gate] ?? g0;
            const set = (p: Partial<ClearanceGateRule>) => setEdits({ ...edits, [g0.gate]: { ...g, ...p } });
            return (
              <TableRow key={g.gate}>
                <TableCell>
                  <Typography component="div">{humanise(g.gate)} {g.appliedNow ? <Chip size="small" color="primary" variant="outlined" label="In use" /> : <Chip size="small" variant="outlined" label="Applies when the module is in use" />}</Typography>
                  <Typography variant="caption" color="text.secondary">{GATE_TEXT[g.gate]}</Typography>
                </TableCell>
                <TableCell><Switch checked={g.enabled} disabled={!isBursar} onChange={(e) => set({ enabled: e.target.checked })} /></TableCell>
                <TableCell sx={{ width: 140 }}><TextField fullWidth={false} size="small" value={g.minPercentPaid} disabled={!isBursar || !g.enabled}
                  onChange={(e) => set({ minPercentPaid: Math.min(100, Number(e.target.value.replace(/[^\d.]/g, '')) || 0) })}
                  slotProps={{ input: { endAdornment: <InputAdornment position="end">%</InputAdornment> } }} /></TableCell>
                <TableCell><FormControlLabel control={<Checkbox checked={g.firstInstalmentRequired} disabled={!isBursar || !g.enabled} onChange={(e) => set({ firstInstalmentRequired: e.target.checked })} />} label="Required" /></TableCell>
                <TableCell align="right">
                  <Stack direction="row" spacing={1} justifyContent="flex-end">
                    <Button size="small" variant={looking === g.gate ? 'outlined' : 'text'} onClick={() => setLooking(g.gate)}>Who clears</Button>
                    {isBursar && edits[g0.gate] && <Button size="small" variant="contained" disabled={save.isPending} onClick={() => save.mutate(g)}>Save</Button>}
                  </Stack>
                </TableCell>
              </TableRow>
            );
          })}
        </TableBody>
      </Table></TableContainer>
      <CardContent><ErrorAlert error={save.error} /></CardContent>
      {(() => {
        const g0 = gates.data?.find((x) => x.gate === looking);
        if (!g0) return null;
        const g = edits[g0.gate] ?? g0;
        // b232: without an Examination rule, the year's fees must be paid in full to sit an examination
        const off = !g.enabled || (Number(g.minPercentPaid) === 0 && !g.firstInstalmentRequired);
        const exam = g.gate === 'EXAMINATION' && off;
        return <GateImpact step={humanise(g.gate)} minPercent={exam ? 100 : off ? 0 : g.minPercentPaid} firstInstalment={!off && g.firstInstalmentRequired}
          edited={!!edits[g0.gate]} isBursar={isBursar} note={exam ? 'With no Examination rule, the year\'s fees must be paid in full to sit an examination: that is what is counted.' : undefined} />;
      })()}
    </Card>
  );
}

/** b242: how many current students the rule (as edited, before saving) would clear now, against plain alternatives and per programme. */
function GateImpact({ step, minPercent, firstInstalment, edited, note, isBursar }: { step: string; minPercent: number; firstInstalment: boolean; edited: boolean; note?: string; isBursar: boolean }) {
  const w = useWords(); // b440: a school's words
  const [splitting, setSplitting] = useState(false);
  const q = useQuery({
    queryKey: ['staff', 'gate-impact', minPercent, firstInstalment],
    queryFn: () => api<ClearanceImpact>(`/api/finance/clearance-gates/impact?minPercent=${minPercent}&firstInstalment=${firstInstalment}`, staff),
  });
  const d = q.data;
  const full = d?.programmes.filter((p) => (p.firstInstalmentPercent ?? 0) >= 100) ?? [];
  return (
    <CardContent sx={{ borderTop: 1, borderColor: 'divider' }}>
      <Typography variant="subtitle1" fontWeight={700}>Who {step.toLowerCase()} clears{edited ? ' with the rule as changed (not saved yet)' : ''}</Typography>
      <ErrorAlert error={q.error} />
      {q.isLoading && <LinearProgress sx={{ my: 1 }} />}
      {d && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
            {d.academicYear} fees, {d.students} current students (admitted or studying), as paid today{d.noInvoice ? `; ${d.noInvoice} have no fees invoice yet and are not cleared` : ''}.
            {note ? ` ${note}` : ''}
          </Typography>
          <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
            <Chip color="primary" label={`This rule: ${d.rule.cleared} cleared · ${d.rule.notCleared} not`} sx={{ fontWeight: 700 }} />
            {d.others.map((o) => <Chip key={o.label} variant="outlined" label={`${o.label}: ${o.cleared} cleared`} />)}
          </Stack>
          {full.length > 0 && firstInstalment && (
            <Alert severity="warning" sx={{ mb: 2 }} action={isBursar && <Button color="inherit" size="small" sx={{ whiteSpace: 'nowrap' }} onClick={() => setSplitting(true)}>Split into instalments</Button>}>
              {w(full.length === 1 ? 'One programme puts' : `${full.length} programmes put`)} the whole year&apos;s fees in the first instalment (marked below), so there
              &quot;the first instalment&quot; means paying everything. Split their fee structures into instalments, or ask for a share of the fees instead.
            </Alert>
          )}
          {splitting && <SplitStructuresDialog yearId={d.academicYearId} year={d.academicYear} onClose={() => setSplitting(false)} />}
          <TableContainer><Table size="small">
            <TableHead><TableRow>
              <TableCell>{w('Programme')}</TableCell><TableCell align="right">Students</TableCell><TableCell align="right">Fees for the year</TableCell>
              <TableCell align="right">In the first instalment</TableCell><TableCell align="right">Cleared by this rule</TableCell>
              <TableCell align="right">With 50% only</TableCell><TableCell align="right">Paid in full</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {d.programmes.map((p) => (
                <TableRow key={p.code}>
                  <TableCell><Typography variant="body2">{p.name}</Typography><Typography variant="caption" color="text.secondary">{[pcodeOnly(p.code), p.noInvoice ? `${p.noInvoice} not billed` : ''].filter(Boolean).join(' · ')}</Typography></TableCell>
                  <TableCell align="right">{p.students}</TableCell>
                  <TableCell align="right">{p.typicalFees == null ? '—' : formatTzs(p.typicalFees)}</TableCell>
                  <TableCell align="right" sx={{ color: (p.firstInstalmentPercent ?? 0) >= 100 ? 'warning.main' : undefined, fontWeight: (p.firstInstalmentPercent ?? 0) >= 100 ? 700 : undefined }}>
                    {p.firstInstalmentPercent == null ? '—' : `${p.firstInstalmentPercent}%`}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: 700 }}>{p.clearedByRule}</TableCell>
                  <TableCell align="right">{p.clearedByHalf}</TableCell>
                  <TableCell align="right">{p.paidInFull}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table></TableContainer>
        </>
      )}
    </CardContent>
  );
}

// ============================================================ reports

function Tile({ label, value, tone, small }: { label: string; value: ReactNode; tone?: 'success' | 'warning' | 'error'; small?: boolean }) {
  return (
    <Grid size={{ xs: 6, md: 'grow' }}>
      <Card sx={{ height: '100%' }}><CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: small ? 17 : 22, whiteSpace: 'nowrap', color: tone ? `${tone}.main` : undefined }}>{value}</Typography>
      </CardContent></Card>
    </Grid>
  );
}

export function CollectionsTab() {
  const today = new Date();
  const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  const [from, setFrom] = useState(iso(new Date(today.getFullYear(), today.getMonth(), 1)));
  const [to, setTo] = useState(iso(today));
  const [dlError, setDlError] = useState<unknown>(null);
  const report = useQuery({
    queryKey: ['staff', 'collections', from, to], enabled: !!from && !!to,
    queryFn: () => api<CollectionsReport>(`/api/finance/reports/collections?from=${from}&to=${to}`, staff),
  });
  const r = report.data;
  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }} alignItems={{ sm: 'center' }}>
        <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Box sx={{ flex: 1 }} />
        <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/finance/reports/collections.csv?from=${from}&to=${to}`, 'staff', `collections-${from}-to-${to}.csv`).catch(setDlError)}>CSV</Button>
      </Stack>
      <ErrorAlert error={report.error ?? dlError} />
      {report.isLoading && <Loading />}
      {r && (
        <Stack spacing={2.5}>
          <Grid container spacing={1.5}>
            <Tile label="Collected" value={formatTzs(r.total)} tone="success" />
            <Tile label="Payments" value={r.payments} />
            <Tile label="Held as credit" value={formatTzs(r.credit)} />
          </Grid>
          <Grid container spacing={2.5}>
            <Grid size={{ xs: 12, md: 7 }}>
              <Card><CardContent><Typography variant="h6" sx={{ mb: 1 }}>By fee item</Typography>
                <AmountTable rows={r.byFeeItem} total={r.total} />
              </CardContent></Card>
            </Grid>
            <Grid size={{ xs: 12, md: 5 }}>
              <Card><CardContent><Typography variant="h6" sx={{ mb: 1 }}>By day</Typography>
                <AmountTable rows={r.byDay} total={r.total} dates />
              </CardContent></Card>
            </Grid>
          </Grid>
        </Stack>
      )}
    </>
  );
}

function AmountTable({ rows, total, dates }: { rows: CollectionsReport['byFeeItem']; total: number; dates?: boolean }) {
  if (!rows.length) return <Typography color="text.secondary">No payments in this period.</Typography>;
  return (
    <Table size="small">
      <TableBody>
        {rows.map((a) => (
          <TableRow key={a.key}>
            <TableCell>{dates ? formatDate(a.label) : a.label}{!dates && <Typography variant="caption" color="text.secondary" display="block">{a.key}</Typography>}</TableCell>
            <TableCell align="right">{a.count}</TableCell>
            <TableCell align="right">{formatTzs(a.amount)}</TableCell>
            <TableCell align="right" sx={{ color: 'text.secondary', width: 60 }}>{total ? `${Math.round((a.amount / total) * 100)}%` : ''}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

export function DebtorsTab() {
  const { years, yearId, setYearId } = useYears();
  const [dlError, setDlError] = useState<unknown>(null);
  // b221: optionally only the invoices issued between two days
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const dates = `${from ? `&from=${from}` : ''}${to ? `&to=${to}` : ''}`;
  const report = useQuery({
    queryKey: ['staff', 'debtors', yearId, from, to], enabled: yearId != null,
    queryFn: () => api<DebtorsReport>(`/api/finance/reports/debtors?academicYearId=${yearId}${dates}`, staff),
  });
  const r = report.data;
  return (
    <>
      <Stack direction="row" spacing={1.5} useFlexGap flexWrap="wrap" sx={{ mb: 2 }} alignItems="center">
        <TextField fullWidth={false} select size="small" label="Academic year" value={yearId ?? ''} onChange={(e) => setYearId(Number(e.target.value))} sx={{ minWidth: 200 }}>
          {years.data?.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
        </TextField>
        <TextField fullWidth={false} size="small" type="date" label="Invoiced from" value={from} onChange={(e) => setFrom(e.target.value)}
          sx={{ width: 170 }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: to || undefined } }} />
        <TextField fullWidth={false} size="small" type="date" label="Invoiced to" value={to} onChange={(e) => setTo(e.target.value)}
          sx={{ width: 170 }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: from || undefined } }} />
        <Box sx={{ flex: 1 }} />
        <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/finance/reports/debtors.csv?academicYearId=${yearId}${dates}`, 'staff', 'debtors.csv').catch(setDlError)}>CSV</Button>
      </Stack>
      <ErrorAlert error={report.error ?? dlError} />
      {report.isLoading && <Loading />}
      {r && (
        <Stack spacing={2.5}>
          <Grid container spacing={1.5}>
            <Tile small label="Owed in total" value={formatTzs(r.totalBalance)} tone={r.totalBalance ? 'warning' : undefined} />
            {r.byBucket.map((b) => <Tile small key={b.key} label={`${b.label} (${b.count})`} value={formatTzs(b.amount)} tone={b.key === 'OVER_90' && b.amount ? 'error' : undefined} />)}
          </Grid>
          <Card><TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Payer</TableCell><TableCell>Invoice</TableCell><TableCell align="right">Billed</TableCell><TableCell align="right">Paid</TableCell>
              <TableCell align="right">Balance</TableCell><TableCell>Due</TableCell><TableCell>Ageing</TableCell></TableRow></TableHead>
            <TableBody>
              {r.rows.map((d) => (
                <TableRow key={d.invoiceId}>
                  <TableCell>{d.payerName}<Typography variant="caption" color="text.secondary" display="block">{d.registrationNo ?? 'Applicant (not yet handed over)'}{d.phone ? ` · ${d.phone}` : ''}</Typography></TableCell>
                  <TableCell>{d.invoiceNo}<Typography variant="caption" color="text.secondary" display="block">{d.description}</Typography></TableCell>
                  <TableCell align="right">{formatTzs(d.total)}</TableCell>
                  <TableCell align="right">{formatTzs(d.paid)}</TableCell>
                  <TableCell align="right"><strong>{formatTzs(d.balance)}</strong></TableCell>
                  <TableCell>{formatDate(d.dueDate)}</TableCell>
                  <TableCell><Chip size="small" color={d.bucket === 'NOT_DUE' ? 'default' : d.bucket === 'OVER_90' ? 'error' : 'warning'}
                    label={d.bucket === 'NOT_DUE' ? 'Not yet due' : `${d.daysOverdue} days overdue`} /></TableCell>
                </TableRow>
              ))}
              {!r.rows.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 2 }}>Nobody owes fees for this academic year.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table></TableContainer></Card>
        </Stack>
      )}
    </>
  );
}

// ============================================================ shared: a student's fees (used on the student record)

export function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={statusColour(status)} label={humanise(status)} />;
}
