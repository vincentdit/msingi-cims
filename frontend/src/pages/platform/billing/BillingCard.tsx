// Part of the BillingPages pages (split from BillingPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/Edit';
import QrCode2Icon from '@mui/icons-material/QrCode2';
import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, InputAdornment, MenuItem, Stack, Switch, TextField, Typography } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMenuPlans } from '../MenuPlansTab';
import { useEffect, useState } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { api, formatDateTime, privateImageUrl, uploadForm } from '../../../api/client';
import { ErrorAlert, Loading } from '../../../components/common';
import { CYCLE_LABEL, PROVIDERS, day, tzs, type Aging, type BillingSettings, type Channel, type Contract, type Cycle, type Statement } from '../../../components/billing/billing';
import { tr } from '../../../locale/ui';
import { StatementDialog } from '../../../components/billing/BillingParts';
import { platform } from '../shared';
import { OnboardBillingValue, feeChips, today } from './shared';
import { PrepareDialog, RecordPaymentDialog } from './BillingInvoicePage';

// ------------------------------------------------------------------ Msingi's details on invoices

export function SettingsTab() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['platform', 'billing', 'settings'], queryFn: () => api<BillingSettings>('/api/platform/billing/settings', platform) });
  const [f, setF] = useState<BillingSettings | null>(null);
  const [qrError, setQrError] = useState<unknown>(null);
  useEffect(() => { if (q.data) setF(q.data); }, [q.data]);
  const save = useMutation({ mutationFn: () => api<BillingSettings>('/api/platform/billing/settings', { ...platform, method: 'PUT', body: f }),
    onSuccess: (s) => { qc.setQueryData(['platform', 'billing', 'settings'], s); setF(s); } });
  if (!f) return q.error ? <ErrorAlert error={q.error} /> : <Loading />;
  const set = (k: keyof BillingSettings) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const setChannel = (i: number, patch: Partial<Channel>) => setF({ ...f, channels: f.channels.map((c, j) => (j === i ? { ...c, ...patch } : c)) });
  // b189: a Lipa kwa Simu account read from a picture of its TIPS QR (a phone photo is fine)
  const readQr = async (file: File, i: number | null) => {
    setQrError(null);
    try {
      const fd = new FormData();
      fd.append('file', file);
      const m = await uploadForm<{ qr: string; qrImage: string; lipaNamba: string; name?: string }>('/api/platform/billing/settings/tips-qr', 'platform', fd, 'POST');
      const ch: Channel = { provider: 'LIPA_TIPS', accountNumber: m.lipaNamba, accountName: m.name, qr: m.qr, qrImage: m.qrImage };
      setF((x) => x && ({ ...x, channels: i === null ? [ch, ...x.channels] : x.channels.map((c, j) => (j === i ? { ...c, ...ch } : c)) }));
    } catch (e) { setQrError(e); }
  };
  return (
    <Card>
      <CardContent>
        <Typography variant="h6">Msingi's details on invoices</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Printed on every invoice, receipt and statement, and in the payment instructions sent to institutions.</Typography>
        <LogoPicker custom={!!f.customLogo} onChanged={(s2) => { qc.setQueryData(['platform', 'billing', 'settings'], s2); setF({ ...f, customLogo: s2.customLogo }); }} />
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}><TextField label="Company name" required value={f.companyName} onChange={set('companyName')} fullWidth /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><TextField label="TIN" value={f.tin ?? ''} onChange={set('tin')} fullWidth /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><TextField label="VRN" value={f.vrn ?? ''} onChange={set('vrn')} fullWidth /></Grid>
          <Grid size={{ xs: 12, md: 6 }}><TextField label="Address" value={f.address ?? ''} onChange={set('address')} fullWidth /></Grid>
          <Grid size={{ xs: 12, md: 3 }}><TextField label="Phone" value={f.phone ?? ''} onChange={set('phone')} fullWidth /></Grid>
          <Grid size={{ xs: 12, md: 3 }}><TextField label="Email" value={f.email ?? ''} onChange={set('email')} fullWidth /></Grid>
          <Grid size={{ xs: 12, md: 6 }}><TextField label="Website" value={f.website ?? ''} onChange={set('website')} fullWidth /></Grid>
          <Grid size={12}><TextField label="Note at the foot of invoices" value={f.invoiceNote ?? ''} onChange={set('invoiceNote')} fullWidth multiline inputProps={{ maxLength: 1000 }} /></Grid>
        </Grid>
        <Typography variant="subtitle1" fontWeight={600} sx={{ mt: 3 }}>Accounts institutions pay into</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Payers quote the invoice's payment reference. Payments reported by Msingi's collector are matched by it automatically.</Typography>
        <Stack spacing={1.5}>
          {f.channels.map((c, i) => (
            <Stack key={i} direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }}>
              <TextField fullWidth={false} select size="small" label="Bank or service" value={c.provider} onChange={(e) => setChannel(i, { provider: e.target.value })} sx={{ minWidth: 200 }}>
                {PROVIDERS.map((p) => <MenuItem key={p.code} value={p.code}>{p.label}</MenuItem>)}
              </TextField>
              <TextField fullWidth={false} size="small" label="Account or business number" value={c.accountNumber} onChange={(e) => setChannel(i, { accountNumber: e.target.value })} sx={{ minWidth: 220 }} />
              <TextField size="small" label="Account name" value={c.accountName ?? ''} onChange={(e) => setChannel(i, { accountName: e.target.value })} fullWidth />
              {c.provider === 'LIPA_TIPS' ? (
                <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0 }}>
                  {c.qrImage && <img src={c.qrImage} alt="QR" style={{ width: 44, height: 44, border: '1px solid #E3E8EF', borderRadius: 4 }} />}
                  <Button size="small" component="label" startIcon={<QrCode2Icon />}>{c.qr ? 'Change QR' : 'Add its QR'}
                    <input hidden type="file" accept="image/*" onChange={(e) => { const file = e.target.files?.[0]; e.target.value = ''; if (file) readQr(file, i); }} />
                  </Button>
                </Stack>
              ) : <TextField fullWidth={false} size="small" label="Branch" value={c.branch ?? ''} onChange={(e) => setChannel(i, { branch: e.target.value })} sx={{ minWidth: 140 }} />}
              <IconButton onClick={() => setF({ ...f, channels: f.channels.filter((_, j) => j !== i) })} aria-label={tr('Remove the account')}><DeleteIcon /></IconButton>
            </Stack>
          ))}
          <Stack direction="row" spacing={1}>
            <Button size="small" startIcon={<AddIcon />} onClick={() => setF({ ...f, channels: [...f.channels, { provider: 'CRDB', accountNumber: '', accountName: f.companyName }] })}>Add an account</Button>
            <Button size="small" component="label" startIcon={<QrCode2Icon />}>Add Lipa kwa Simu from its QR
              <input hidden type="file" accept="image/*" onChange={(e) => { const file = e.target.files?.[0]; e.target.value = ''; if (file) readQr(file, null); }} />
            </Button>
          </Stack>
          <Typography variant="caption" color="text.secondary">For Lipa kwa Simu, upload a picture of the merchant QR (a phone photo of the screen is fine): the Lipa namba and name are read from it, and institutions see the QR to scan.</Typography>
          <ErrorAlert error={qrError} />
        </Stack>
        <ErrorAlert error={save.error} />
        <Stack direction="row" spacing={2} justifyContent="flex-end" alignItems="center" sx={{ mt: 2 }}>
          {f.updatedByName && <Typography variant="caption" color="text.secondary">{`Last changed by ${f.updatedByName}, ${formatDateTime(f.updatedAt)}`}</Typography>}
          <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
        </Stack>
        {save.isSuccess && <Alert severity="success" sx={{ mt: 1.5 }}>Saved.</Alert>}
      </CardContent>
    </Card>
  );
}

/** Msingi's logo on its documents: the built-in one, or one uploaded here (PNG or JPEG). */
function LogoPicker({ custom, onChanged }: { custom: boolean; onChanged: (s: BillingSettings) => void }) {
  const [url, setUrl] = useState<string>();
  const [n, setN] = useState(0);
  const [error, setError] = useState<unknown>(null);
  useEffect(() => {
    let live = true;
    privateImageUrl('/api/platform/billing/settings/logo', 'platform').then((u) => live && setUrl(u)).catch(() => undefined);
    return () => { live = false; };
  }, [n]);
  const pick = (file?: File) => {
    if (!file) return;
    const form = new FormData();
    form.append('file', file);
    uploadForm<BillingSettings>('/api/platform/billing/settings/logo', 'platform', form, 'PUT').then((s) => { setError(null); onChanged(s); setN(n + 1); }).catch(setError);
  };
  const reset = () => api<BillingSettings>('/api/platform/billing/settings/logo', { ...platform, method: 'DELETE' }).then((s) => { onChanged(s); setN(n + 1); }).catch(setError);
  return (
    <Stack direction="row" spacing={2} alignItems="center" sx={{ mb: 2.5 }}>
      <Box sx={{ width: 84, height: 84, border: 1, borderColor: 'divider', borderRadius: 2, display: 'flex', alignItems: 'center', justifyContent: 'center', bgcolor: '#fff' }}>
        {url && <Box component="img" src={url} alt={tr('Logo')} sx={{ maxWidth: 76, maxHeight: 76 }} />}
      </Box>
      <Box>
        <Typography variant="subtitle2">Logo</Typography>
        <Typography variant="body2" color="text.secondary">{custom ? tr('Your uploaded logo.') : tr('The Msingi Technologies logo built into CIMS.')}</Typography>
        <Stack direction="row" spacing={1} sx={{ mt: 0.5 }}>
          <Button size="small" component="label">Upload a logo<input hidden type="file" accept="image/png,image/jpeg" onChange={(e) => pick(e.target.files?.[0])} /></Button>
          {custom && <Button size="small" color="inherit" onClick={reset}>Use the built-in logo</Button>}
        </Stack>
        <ErrorAlert error={error} />
      </Box>
    </Stack>
  );
}

// ------------------------------------------------------------------ the institution's billing (on its page in the console)

/** The institution's contract and account with Msingi, on its page in the platform console. */
export function BillingCard({ tenantId, name }: { tenantId: number; name: string }) {
  const navigate = useNavigate();
  const qc = useQueryClient();
  const contracts = useQuery({ queryKey: ['platform', 'billing', 'contracts', tenantId], queryFn: () => api<Contract[]>(`/api/platform/billing/contracts/${tenantId}`, platform) });
  const st = useQuery({ queryKey: ['platform', 'billing', 'statement', tenantId], queryFn: () => api<Statement>(`/api/platform/billing/statements/${tenantId}`, platform) });
  const [dialog, setDialog] = useState<null | 'contract' | 'prepare' | 'pay' | 'statement'>(null);
  const c = contracts.data?.find((x) => x.status === 'ACTIVE');
  const refresh = () => { qc.invalidateQueries({ queryKey: ['platform', 'billing'] }); setDialog(null); };
  return (
    <Card sx={{ mb: 2.5 }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="h6">Billing</Typography>
          <Button size="small" startIcon={c ? <EditIcon /> : <AddIcon />} onClick={() => setDialog('contract')}>{c ? 'Contract' : 'Set up billing'}</Button>
        </Stack>
        {contracts.isLoading ? <Loading /> : !c ? (
          <Typography variant="body2" color="text.secondary">No contract yet. Record what the institution pays (set-up, licence, per student, per application) and CIMS prepares its invoices.</Typography>
        ) : (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              {`${c.reference ? `${c.reference} · ` : ''}from ${day(c.startDate)}${c.endDate ? ` to ${day(c.endDate)}` : ''} · usage invoiced ${CYCLE_LABEL[c.usageCycle].toLowerCase()}`}
            </Typography>
            <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap sx={{ mb: 1.5 }}>
              {feeChips(c).map((t) => <Chip key={t} size="small" variant="outlined" label={t} />)}
            </Stack>
          </>
        )}
        {st.data && (st.data.entries.length > 0 || c) && (
          <Stack direction="row" spacing={3} sx={{ py: 1, borderTop: 1, borderColor: 'divider' }} flexWrap="wrap" useFlexGap>
            <Box><Typography variant="caption" color="text.secondary">To be paid</Typography><Typography fontWeight={700}>{`TZS ${tzs(st.data.balance)}`}</Typography></Box>
            <Box><Typography variant="caption" color="text.secondary">Overdue</Typography>
              <Typography fontWeight={700} color={overdue(st.data.aging) > 0 ? 'error.main' : undefined}>{`TZS ${tzs(overdue(st.data.aging))}`}</Typography></Box>
            {st.data.credit > 0 && <Box><Typography variant="caption" color="text.secondary">Credit</Typography><Typography fontWeight={700} color="success.main">{`TZS ${tzs(st.data.credit)}`}</Typography></Box>}
          </Stack>
        )}
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap sx={{ mt: 1 }}>
          <Button size="small" onClick={() => setDialog('prepare')}>New invoice</Button>
          <Button size="small" onClick={() => setDialog('pay')}>Record payment</Button>
          <Button size="small" onClick={() => setDialog('statement')}>Statement</Button>
          <Button size="small" component={RouterLink} to={`/platform/billing?tab=invoices&tenantId=${tenantId}`}>Invoices</Button>
        </Stack>
      </CardContent>
      {dialog === 'contract' && <ContractDialog tenantId={tenantId} name={name} contract={c} onClose={() => setDialog(null)} onDone={refresh} />}
      {dialog === 'prepare' && <PrepareDialog tenantId={tenantId} onClose={() => setDialog(null)} onDone={(v) => navigate(`/platform/billing/invoices/${v.invoice.id}`)} />}
      {dialog === 'pay' && <RecordPaymentDialog tenantId={tenantId} onClose={() => setDialog(null)} onDone={refresh} />}
      {dialog === 'statement' && st.data && <StatementDialog st={st.data} realm="platform" onClose={() => setDialog(null)} />}
    </Card>
  );
}

const overdue = (a: Aging) => a.days1to30 + a.days31to60 + a.days61to90 + a.over90;

function ContractDialog({ tenantId, name, contract, onClose, onDone }: {
  tenantId: number; name: string; contract?: Contract; onClose: () => void; onDone: () => void;
}) {
  const qc = useQueryClient();
  const [f, setF] = useState(() => ({
    reference: contract?.reference ?? '', startDate: contract?.startDate ?? today(), endDate: contract?.endDate ?? '',
    setupFee: String(contract?.setupFee ?? 0), annualFee: String(contract?.annualFee ?? 0), studentFee: String(contract?.studentFee ?? 0),
    applicationFee: String(contract?.applicationFee ?? 0), applicationPercent: String(contract?.applicationPercent ?? 0),
    usageCycle: (contract?.usageCycle ?? 'QUARTERLY') as Cycle, vatPercent: String(contract?.vatPercent ?? 18), paymentTermsDays: String(contract?.paymentTermsDays ?? 30),
    autoIssue: contract?.autoIssue ?? true, autoSuspend: contract?.autoSuspend ?? false, suspendAfterDays: String(contract?.suspendAfterDays ?? 60),
    billingContactName: contract?.billingContactName ?? '', billingEmail: contract?.billingEmail ?? '', billingPhone: contract?.billingPhone ?? '', notes: contract?.notes ?? '',
    menuPlanId: contract?.menuPlanId ? String(contract.menuPlanId) : '',
  }));
  const plans = useMenuPlans();
  const [ending, setEnding] = useState(false);
  const save = useMutation({
    mutationFn: () => api<Contract>(`/api/platform/billing/contracts/${tenantId}`, { ...platform, method: 'PUT', body: {
      ...f, endDate: f.endDate || null, setupFee: Number(f.setupFee), annualFee: Number(f.annualFee), studentFee: Number(f.studentFee),
      applicationFee: Number(f.applicationFee), applicationPercent: Number(f.applicationPercent), vatPercent: Number(f.vatPercent),
      paymentTermsDays: Number(f.paymentTermsDays), suspendAfterDays: Number(f.suspendAfterDays), menuPlanId: f.menuPlanId ? Number(f.menuPlanId) : null } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['platform', 'institution-pages'] }); qc.invalidateQueries({ queryKey: ['platform', 'menu-plans'] }); onDone(); },
  });
  const end = useMutation({ mutationFn: () => api<Contract>(`/api/platform/billing/contracts/${tenantId}/end`, { ...platform, method: 'POST', body: { endDate: today() } }), onSuccess: onDone });
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const billed = !!(contract?.licenceBilledUntil || contract?.usageBilledUntil);
  const money = (k: keyof typeof f, label: string, helper?: string) => (
    <TextField label={label} type="number" value={f[k] as string} onChange={set(k)} fullWidth helperText={helper}
      InputProps={{ startAdornment: <InputAdornment position="start">TZS</InputAdornment> }} inputProps={{ min: 0 }} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{contract ? `Contract with ${name}` : `Set up billing for ${name}`}</DialogTitle>
      <DialogContent dividers>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 4 }}><TextField label="Contract number" value={f.reference} onChange={set('reference')} fullWidth /></Grid>
          <Grid size={{ xs: 6, md: 4 }}><TextField label="Starts" type="date" required value={f.startDate} onChange={set('startDate')} fullWidth InputLabelProps={{ shrink: true }} disabled={billed}
            helperText={billed ? tr('Fixed: invoices have been prepared') : tr('Licence years and usage cycles count from this date')} /></Grid>
          <Grid size={{ xs: 6, md: 4 }}><TextField label="Ends (optional)" type="date" value={f.endDate} onChange={set('endDate')} fullWidth InputLabelProps={{ shrink: true }} /></Grid>
          <Grid size={12}>
            <TextField select label="Menu plan" value={f.menuPlanId} onChange={set('menuPlanId')} fullWidth
              helperText={f.menuPlanId ? 'Parts of CIMS outside the plan are turned off for the college when you save' : 'No plan: the Menus card alone decides which parts are on'}>
              <MenuItem value="">No plan</MenuItem>
              {(plans.data?.plans ?? []).filter((p) => p.active || String(p.id) === f.menuPlanId).map((p) => (
                <MenuItem key={p.id} value={String(p.id)}>{p.name}{p.description ? ` — ${p.description}` : ''}</MenuItem>
              ))}
            </TextField>
          </Grid>
          <Grid size={12}><Typography variant="subtitle2">What the institution pays</Typography></Grid>
          <Grid size={{ xs: 12, sm: 6, md: 4 }}>{money('setupFee', 'Set-up fee (once)', 'Installation, data migration, training')}</Grid>
          <Grid size={{ xs: 12, sm: 6, md: 4 }}>{money('annualFee', 'Annual licence', 'Invoiced at the start of each contract year')}</Grid>
          <Grid size={{ xs: 12, sm: 6, md: 4 }}>{money('studentFee', 'Per active student, per year', 'Charged in proportion each cycle')}</Grid>
          <Grid size={{ xs: 12, sm: 6, md: 4 }}>{money('applicationFee', 'Per application with the fee paid')}</Grid>
          <Grid size={{ xs: 12, sm: 6, md: 4 }}>
            <TextField label="Share of application fees" type="number" value={f.applicationPercent} onChange={set('applicationPercent')} fullWidth
              InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 100, step: 0.5 }} />
          </Grid>
          <Grid size={{ xs: 12, sm: 6, md: 4 }}>
            <TextField select label="Usage invoiced" value={f.usageCycle} onChange={set('usageCycle')} fullWidth disabled={billed && !!contract?.usageBilledUntil}>
              {Object.entries(CYCLE_LABEL).map(([k, l]) => <MenuItem key={k} value={k}>{l}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, md: 4 }}><TextField label="VAT" type="number" value={f.vatPercent} onChange={set('vatPercent')} fullWidth InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} /></Grid>
          <Grid size={{ xs: 6, md: 4 }}><TextField label="Pay within" type="number" value={f.paymentTermsDays} onChange={set('paymentTermsDays')} fullWidth InputProps={{ endAdornment: <InputAdornment position="end">{tr('days')}</InputAdornment> }} /></Grid>
          <Grid size={12}><Typography variant="subtitle2">Who receives the invoices</Typography></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField label="Name" value={f.billingContactName} onChange={set('billingContactName')} fullWidth placeholder="e.g. The Bursar" /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField label="Email" type="email" value={f.billingEmail} onChange={set('billingEmail')} fullWidth helperText="Otherwise the institution's contact email" /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField label="Phone" value={f.billingPhone} onChange={set('billingPhone')} fullWidth /></Grid>
          <Grid size={12}>
            <FormControlLabel control={<Switch checked={f.autoIssue} onChange={(e) => setF({ ...f, autoIssue: e.target.checked })} />}
              label="Issue the invoices CIMS prepares without review" />
          </Grid>
          <Grid size={{ xs: 12, md: 8 }}>
            <FormControlLabel control={<Switch checked={f.autoSuspend} onChange={(e) => setF({ ...f, autoSuspend: e.target.checked })} />}
              label="Suspend the institution automatically when an invoice stays unpaid" />
          </Grid>
          <Grid size={{ xs: 12, md: 4 }}>
            <TextField label={f.autoSuspend ? 'Suspend after' : 'Final notice after'} type="number" value={f.suspendAfterDays} onChange={set('suspendAfterDays')} fullWidth
              InputProps={{ endAdornment: <InputAdornment position="end">{tr('days overdue')}</InputAdornment> }} inputProps={{ min: 7, max: 365 }} />
          </Grid>
          <Grid size={12}><TextField label="Notes (Msingi only)" value={f.notes} onChange={set('notes')} fullWidth multiline inputProps={{ maxLength: 2000 }} /></Grid>
        </Grid>
        <ErrorAlert error={save.error ?? end.error} />
        {ending && (
          <Alert severity="warning" sx={{ mt: 2 }} action={<Button color="inherit" onClick={() => end.mutate()} disabled={end.isPending}>End it today</Button>}>
            No more invoices are prepared once the contract ends. Unpaid invoices stay to be paid.
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        {contract && !ending && <Button color="error" onClick={() => setEnding(true)} sx={{ mr: 'auto' }}>End the contract</Button>}
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.startDate || save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

/** What the institution will pay Msingi, entered while onboarding it (the contract, and the first invoice for the set-up fee and licence). */
export function OnboardBillingCard({ value: f, onChange }: { value: OnboardBillingValue; onChange: (v: OnboardBillingValue) => void }) {
  const set = (k: keyof OnboardBillingValue) => (e: { target: { value: string } }) => onChange({ ...f, [k]: e.target.value });
  const money = (k: keyof OnboardBillingValue, label: string, helper?: string) => (
    <TextField label={label} type="number" size="small" value={f[k] as string} onChange={set(k)} fullWidth helperText={helper}
      InputProps={{ startAdornment: <InputAdornment position="start">TZS</InputAdornment> }} inputProps={{ min: 0 }} />
  );
  const charges = Number(f.setupFee) > 0 || Number(f.annualFee) > 0;
  return (
    <Card sx={{ mb: 2.5 }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center">
          <Typography variant="h6">What it pays Msingi</Typography>
          <Switch checked={f.enabled} onChange={(e) => onChange({ ...f, enabled: e.target.checked })} inputProps={{ 'aria-label': tr('Bill this institution') }} />
        </Stack>
        {!f.enabled ? (
          <Typography variant="body2" color="text.secondary">No contract now. Set it up later on the institution's page, on the Billing card.</Typography>
        ) : (
          <Grid container spacing={1.5} sx={{ mt: 0.5 }}>
            <Grid size={{ xs: 6 }}><TextField label="Contract number" size="small" value={f.reference} onChange={set('reference')} fullWidth /></Grid>
            <Grid size={{ xs: 6 }}><TextField label="Starts" type="date" size="small" value={f.startDate} onChange={set('startDate')} fullWidth InputLabelProps={{ shrink: true }} /></Grid>
            <Grid size={{ xs: 6 }}>{money('setupFee', 'Set-up fee (once)')}</Grid>
            <Grid size={{ xs: 6 }}>{money('annualFee', 'Annual licence')}</Grid>
            <Grid size={{ xs: 6 }}>{money('studentFee', 'Per active student, per year')}</Grid>
            <Grid size={{ xs: 6 }}>{money('applicationFee', 'Per application with the fee paid')}</Grid>
            <Grid size={{ xs: 6 }}>
              <TextField label="Share of application fees" type="number" size="small" value={f.applicationPercent} onChange={set('applicationPercent')} fullWidth
                InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 100, step: 0.5 }} />
            </Grid>
            <Grid size={{ xs: 6 }}>
              <TextField select label="Usage invoiced" size="small" value={f.usageCycle} onChange={set('usageCycle')} fullWidth>
                {Object.entries(CYCLE_LABEL).map(([k, l]) => <MenuItem key={k} value={k}>{l}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6 }}><TextField label="VAT" type="number" size="small" value={f.vatPercent} onChange={set('vatPercent')} fullWidth InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} /></Grid>
            <Grid size={{ xs: 6 }}><TextField label="Pay within" type="number" size="small" value={f.paymentTermsDays} onChange={set('paymentTermsDays')} fullWidth InputProps={{ endAdornment: <InputAdornment position="end">{tr('days')}</InputAdornment> }} /></Grid>
            <Grid size={{ xs: 6 }}><TextField label="Invoices to (name)" size="small" value={f.billingContactName} onChange={set('billingContactName')} fullWidth placeholder="e.g. The Bursar" /></Grid>
            <Grid size={{ xs: 6 }}><TextField label="Invoices to (email)" type="email" size="small" value={f.billingEmail} onChange={set('billingEmail')} fullWidth helperText="Otherwise the contact email" /></Grid>
            <Grid size={12}>
              <FormControlLabel control={<Switch checked={f.firstInvoice && charges} disabled={!charges} onChange={(e) => onChange({ ...f, firstInvoice: e.target.checked })} />}
                label="Prepare the first invoice now (set-up fee and the first licence year)" />
              {f.firstInvoice && charges && (
                <FormControlLabel control={<Switch checked={f.issueNow} onChange={(e) => onChange({ ...f, issueNow: e.target.checked })} />}
                  label="Issue it and email it to the institution straight away" />
              )}
            </Grid>
          </Grid>
        )}
      </CardContent>
    </Card>
  );
}
