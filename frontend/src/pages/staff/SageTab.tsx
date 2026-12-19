import {
  Alert, Box, Button, Card, CardContent, Chip, MenuItem, Stack, Table, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { TableBody } from '../../components/PagedTableBody';
import { SageOneCard, SageOneSend } from './SageOneCard';

const staff = { realm: 'staff' as const };

type Product = 'PASTEL' | 'SAGE300' | 'SBCA';
interface Settings {
  product: Product; startDate: string; fyStartMonth: number; debtorsAccount: string; revenueAccount?: string | null;
  codeMode: 'GENERATED' | 'REG_NO'; codeDigits: number; customerGroup?: string | null;
}
interface Mapping { kind: 'FEE' | 'BANK' | 'ADJUSTMENT' | 'BANKCODE'; item: string; label: string; account?: string | null }
interface Setup { settings?: Settings | null; updatedByName?: string; updatedAt?: string; fees: Mapping[]; banks: Mapping[]; adjustments: Mapping[]; lastUpTo?: string; customers: number; bankCodes?: Mapping[] }
interface DocLine { account: string; item?: string; amount: number }
interface Doc { type: string; date: string; originalDate: string; reference: string; customerCode: string; customerName?: string; description?: string; lines: DocLine[] }
interface JournalLine { account: string; label: string; debit: number; credit: number }
interface JournalDay { date: string; reference: string; lines: JournalLine[] }
interface Preview {
  upTo: string; previousUpTo?: string; product: Product; days: JournalDay[]; counts: Record<string, number>; billed: number; received: number;
  newCustomers: number; documents: Doc[]; problems: string[]; warnings: string[]; notes: string[];
}
interface ExportRow { id: number; exportNo: string; product: Product; upTo: string; documents: number; newCustomers: number; billed: number; received: number; exportedByName: string; exportedAt: string }

const PRODUCTS: Record<Product, string> = {
  PASTEL: 'Sage Pastel (Partner, Xpress, Evolution)',
  SAGE300: 'Sage 300 (Accpac)',
  SBCA: 'Sage Business Cloud Accounting (Sage One)',
};
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const TYPES: Record<string, string> = {
  INVOICE: 'Invoices', CREDIT_NOTE: 'Credit notes', RECEIPT: 'Receipts', RECEIPT_REVERSAL: 'Receipts moved or reversed',
  ADJUSTMENT: 'Waivers, discounts, write-offs', ADJUSTMENT_REVERSAL: 'Adjustments reversed', REFUND: 'Refunds', REFUND_REVERSAL: 'Refunds reversed',
};
const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const sumCustomer = (d: Doc) => -d.lines.reduce((a, l) => a + l.amount, 0);

/** b386: Sage accounting — the account mapping, and exports of fees, receipts and adjustments in the college's Sage product's layout. */
export default function SageTab({ canEdit, canExport }: { canEdit: boolean; canExport: boolean }) {
  const setup = useQuery({ queryKey: ['sage-setup'], queryFn: () => api<Setup>('/api/sage/setup', staff) });
  if (setup.isLoading) return <Loading />;
  if (setup.error) return <ErrorAlert error={setup.error} />;
  const s = setup.data!;
  return (
    <Stack spacing={2}>
      <SetupCard setup={s} canEdit={canEdit} />
      {s.settings?.product === 'SBCA' && <SageOneCard canEdit={canEdit} />}
      {s.settings && canExport && <ExportCard product={s.settings.product} lastUpTo={s.lastUpTo} />}
      {s.settings && <HistoryCard product={s.settings.product} customers={s.customers} canSend={canExport} />}
    </Stack>
  );
}

function SetupCard({ setup, canEdit }: { setup: Setup; canEdit: boolean }) {
  const qc = useQueryClient();
  const yesterday = new Date(); yesterday.setDate(yesterday.getDate() - 1);
  const blank: Settings = { product: 'PASTEL', startDate: iso(yesterday), fyStartMonth: 7, debtorsAccount: '', revenueAccount: '', codeMode: 'GENERATED', codeDigits: 5, customerGroup: '' };
  const [s, setS] = useState<Settings>(setup.settings ?? blank);
  const [acc, setAcc] = useState<Record<string, string>>({});
  useEffect(() => {
    setS(setup.settings ?? blank);
    const m: Record<string, string> = {};
    [...setup.fees, ...setup.banks, ...setup.adjustments, ...(setup.bankCodes ?? [])].forEach((x) => { m[`${x.kind}:${x.item}`] = x.account ?? ''; });
    setAcc(m);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [setup]);
  const save = useMutation({
    mutationFn: () => api<Setup>('/api/sage/setup', {
      ...staff, method: 'PUT', body: {
        settings: s,
        accounts: Object.entries(acc).filter(([, v]) => v.trim()).map(([k, v]) => ({ kind: k.split(':')[0], item: k.substring(k.indexOf(':') + 1), account: v.trim() })),
      },
    }),
    onSuccess: (d) => qc.setQueryData(['sage-setup'], d),
  });
  const set = <K extends keyof Settings>(k: K, v: Settings[K]) => setS({ ...s, [k]: v });
  const field = (k: keyof Settings, label: string, help?: string) => (
    <TextField fullWidth size="small" label={label} helperText={help} disabled={!canEdit} value={(s[k] as string | null | undefined) ?? ''} onChange={(e) => set(k, e.target.value as never)} />
  );
  const mapTable = (title: string, help: string, rows: Mapping[], column = 'Sage account') => (
    <Box sx={{ mt: 2 }}>
      <Typography variant="subtitle2">{title}</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>{help}</Typography>
      <Box sx={{ overflowX: 'auto' }}><Table size="small">
        <TableHead><TableRow><TableCell>In CIMS</TableCell><TableCell sx={{ width: 220 }}>{column}</TableCell></TableRow></TableHead>
        <TableBody>{rows.map((m) => {
          const key = `${m.kind}:${m.item}`;
          return (
            <TableRow key={key}>
              <TableCell>{m.label}{m.kind === 'FEE' && m.label !== m.item && <Typography component="span" variant="caption" color="text.secondary"> · {m.item}</Typography>}</TableCell>
              <TableCell><TextField size="small" fullWidth disabled={!canEdit} value={acc[key] ?? ''} placeholder={m.kind === 'FEE' ? 'Default revenue' : ''}
                onChange={(e) => setAcc({ ...acc, [key]: e.target.value })} inputProps={{ 'aria-label': `${column} for ${m.label}` }} /></TableCell>
            </TableRow>
          );
        })}</TableBody>
      </Table></Box>
    </Box>
  );
  return (
    <Card><CardContent>
      <Typography variant="subtitle2" gutterBottom>Sage settings</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        CIMS sends Sage what is new or changed since the last export: fees billed, money received, waivers and refunds, as a balanced journal for
        each day, with the students and other payers as Sage customers. Nothing is sent twice; a later change goes as a correction.
      </Typography>
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, sm: 6 }}>
          <TextField select fullWidth size="small" label="Sage product" disabled={!canEdit} value={s.product} onChange={(e) => set('product', e.target.value as Product)}>
            {Object.entries(PRODUCTS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </TextField>
        </Grid>
        <Grid size={{ xs: 12, sm: 3 }}>
          <TextField type="date" fullWidth size="small" label="Send from" disabled={!canEdit || !!setup.lastUpTo} value={s.startDate}
            onChange={(e) => set('startDate', e.target.value)} InputLabelProps={{ shrink: true }}
            helperText={setup.lastUpTo ? 'Fixed once exports are made' : 'Sage already has everything before this day'} />
        </Grid>
        <Grid size={{ xs: 12, sm: 3 }}>
          <TextField select fullWidth size="small" label="Financial year starts" disabled={!canEdit} value={s.fyStartMonth} onChange={(e) => set('fyStartMonth', Number(e.target.value))}>
            {MONTHS.map((m, i) => <MenuItem key={m} value={i + 1}>{m}</MenuItem>)}
          </TextField>
        </Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field('debtorsAccount', 'Debtors account (student fees receivable)',
          s.product === 'SBCA' ? 'Sage Business Cloud Accounting refuses journals on Debtors Control: use a separate receivable account' : undefined)}</Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field('revenueAccount', 'Default revenue account', 'For fee items without an account of their own')}</Grid>
        <Grid size={{ xs: 12, sm: 4 }}>
          <TextField select fullWidth size="small" label="Students' customer codes" disabled={!canEdit} value={s.codeMode} onChange={(e) => set('codeMode', e.target.value as Settings['codeMode'])}>
            <MenuItem value="GENERATED">ST + a number (ST00001)</MenuItem>
            <MenuItem value="REG_NO">The registration number</MenuItem>
          </TextField>
        </Grid>
        <Grid size={{ xs: 12, sm: 4 }}>
          <TextField type="number" fullWidth size="small" label="Digits in the number" disabled={!canEdit} value={s.codeDigits}
            onChange={(e) => set('codeDigits', Number(e.target.value))} inputProps={{ min: 3, max: 8 }}
            helperText="Applicants AP…, sponsors SP…, other payers CU…" />
        </Grid>
        <Grid size={{ xs: 12, sm: 4 }}>{field('customerGroup', 'Customer group (Sage 300)')}</Grid>
      </Grid>
      {mapTable('Fee items', 'The revenue account each fee item is credited to. Leave empty for the default revenue account.', setup.fees)}
      {mapTable('Money received', 'The bank account debited for each way money comes in.', setup.banks)}
      {mapTable('Adjustments', 'The expense account debited for each kind of approved adjustment.', setup.adjustments)}
      {s.product === 'SAGE300' && mapTable('Sage 300 bank codes', 'The Bank code in Sage 300 (Common Services › Bank) that each way money comes in is received into, for the A/R receipt batches.', setup.bankCodes ?? [], 'Bank code')}
      <ErrorAlert error={save.error} />
      {save.isSuccess && <Alert severity="success" sx={{ mt: 1 }}>Saved.</Alert>}
      <Stack direction="row" spacing={2} alignItems="center" sx={{ mt: 2 }}>
        {canEdit && <Button variant="contained" onClick={() => save.mutate()} disabled={save.isPending}>Save</Button>}
        {setup.updatedByName && <Typography variant="caption" color="text.secondary">Last changed by {setup.updatedByName} · {formatDateTime(setup.updatedAt!)}</Typography>}
      </Stack>
    </CardContent></Card>
  );
}

function ExportCard({ product, lastUpTo }: { product: Product; lastUpTo?: string }) {
  const qc = useQueryClient();
  const y = new Date(); y.setDate(y.getDate() - 1);
  const [upTo, setUpTo] = useState(iso(y));
  const preview = useMutation({ mutationFn: () => api<Preview>(`/api/sage/preview?upTo=${upTo}`, staff) });
  const run = useMutation({
    mutationFn: () => api<ExportRow>(`/api/sage/exports?upTo=${upTo}`, { ...staff, method: 'POST' }),
    onSuccess: () => { preview.reset(); qc.invalidateQueries({ queryKey: ['sage-exports'] }); qc.invalidateQueries({ queryKey: ['sage-setup'] }); },
  });
  const p = preview.data;
  return (
    <Card><CardContent>
      <Typography variant="subtitle2" gutterBottom>Export to {PRODUCTS[product]}</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        {lastUpTo ? `The last export went up to ${formatDate(lastUpTo)}.` : 'No export yet.'} Preview first: the journal must balance and every amount needs an account.
      </Typography>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }}>
        <TextField type="date" size="small" label="Up to and including" value={upTo} onChange={(e) => { setUpTo(e.target.value); preview.reset(); run.reset(); }} InputLabelProps={{ shrink: true }} />
        <Button variant="outlined" onClick={() => { run.reset(); preview.mutate(); }} disabled={preview.isPending}>Preview</Button>
        <Button variant="contained" disabled={!p || p.problems.length > 0 || run.isPending} onClick={() => run.mutate()}>Create the export</Button>
      </Stack>
      <ErrorAlert error={preview.error ?? run.error} />
      {run.data && <Alert severity="success" sx={{ mt: 1 }}>Export {run.data.exportNo} created: download its files below.</Alert>}
      {p && (
        <Box sx={{ mt: 2 }}>
          {p.problems.map((x) => <Alert key={x} severity="error" sx={{ mb: 1 }}>{x}</Alert>)}
          {p.warnings.map((x) => <Alert key={x} severity="warning" sx={{ mb: 1 }}>{x}</Alert>)}
          {p.notes.map((x) => <Alert key={x} severity="info" sx={{ mb: 1 }}>{x}</Alert>)}
          <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
            <Chip label={`Billed ${formatTzs(p.billed)}`} />
            <Chip label={`Received ${formatTzs(p.received)}`} />
            {Object.entries(p.counts).map(([k, n]) => <Chip key={k} variant="outlined" label={`${TYPES[k] ?? k}: ${n}`} />)}
            <Chip variant="outlined" label={`New customers: ${p.newCustomers}`} />
          </Stack>
          {p.days.length > 0 && <>
            <Typography variant="subtitle2" gutterBottom>Journal</Typography>
            <Box sx={{ overflowX: 'auto', mb: 2 }}><Table size="small">
              <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Reference</TableCell><TableCell>Account</TableCell><TableCell>Description</TableCell>
                <TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
              <TableBody>{p.days.flatMap((d) => d.lines.map((l, i) => (
                <TableRow key={`${d.date}-${i}`}>
                  <TableCell>{i === 0 ? formatDate(d.date) : ''}</TableCell><TableCell>{i === 0 ? d.reference : ''}</TableCell>
                  <TableCell>{l.account}</TableCell><TableCell>{l.label}</TableCell>
                  <TableCell align="right">{l.debit ? formatTzs(l.debit) : ''}</TableCell><TableCell align="right">{l.credit ? formatTzs(l.credit) : ''}</TableCell>
                </TableRow>
              )))}</TableBody>
            </Table></Box>
          </>}
          {p.documents.length > 0 && <>
            <Typography variant="subtitle2" gutterBottom>Documents{p.documents.length === 300 ? ' (the first 300)' : ''}</Typography>
            <Box sx={{ overflowX: 'auto' }}><Table size="small">
              <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Type</TableCell><TableCell>Reference</TableCell><TableCell>Customer</TableCell>
                <TableCell>Description</TableCell><TableCell align="right">Customer debit</TableCell><TableCell align="right">Customer credit</TableCell></TableRow></TableHead>
              <TableBody>{p.documents.map((d, i) => {
                const amt = sumCustomer(d);
                return (
                  <TableRow key={i}>
                    <TableCell>{formatDate(d.date)}</TableCell><TableCell>{TYPES[d.type] ?? d.type}</TableCell><TableCell>{d.reference}</TableCell>
                    <TableCell>{d.customerCode} · {d.customerName}</TableCell><TableCell>{d.description}</TableCell>
                    <TableCell align="right">{amt > 0 ? formatTzs(amt) : ''}</TableCell><TableCell align="right">{amt < 0 ? formatTzs(-amt) : ''}</TableCell>
                  </TableRow>
                );
              })}</TableBody>
            </Table></Box>
          </>}
        </Box>
      )}
    </CardContent></Card>
  );
}

function HistoryCard({ product, customers, canSend }: { product: Product; customers: number; canSend: boolean }) {
  const list = useQuery({ queryKey: ['sage-exports'], queryFn: () => api<ExportRow[]>('/api/sage/exports', staff) });
  const [err, setErr] = useState<unknown>(null);
  const get = (x: ExportRow, what: string, name: string) => {
    setErr(null);
    download(`/api/sage/exports/${x.id}/files/${what}?product=${product}`, 'staff', `${x.exportNo.toLowerCase()}-${name}`).catch(setErr);
  };
  const ext = product === 'SAGE300' ? 'xlsx' : 'csv';
  return (
    <Card>
      <CardContent sx={{ pb: 0 }}>
        <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1}>
          <Typography variant="subtitle2">Exports</Typography>
          {customers > 0 && <Button size="small" onClick={() => { setErr(null); download(`/api/sage/customers/file?product=${product}`, 'staff', `sage-all-customers.${ext}`).catch(setErr); }}>
            All customers ({customers})</Button>}
        </Stack>
        <Typography variant="body2" color="text.secondary">
          {product === 'PASTEL' && 'Import the journal (Process › Journals › Batch › Import) if Pastel keeps only the totals, or the customer batch so each student’s account carries their invoices and receipts — not both. Create new customers first.'}
          {product === 'SAGE300' && 'Import either the GL journal workbook (GL Journal Entry › File › Import) if Sage 300 keeps only the totals, or the A/R workbooks so each student’s account carries their invoices and receipts — not both: customers first (A/R Customers), then the invoice batch (A/R Invoice Entry) and the receipt batch (A/R Receipt Entry). Check the first import with your Sage 300 administrator.'}
          {product === 'SBCA' && 'Send each export to Sage One with its Sage One button, or import the journal under Journals › Import journals — not both. The register lists every invoice and receipt per customer.'}
        </Typography>
        <ErrorAlert error={err} />
      </CardContent>
      {list.isLoading ? <Loading /> : (list.data ?? []).length === 0 ? <Typography color="text.secondary" sx={{ p: 2 }}>No exports yet.</Typography> : (
        <Box sx={{ overflowX: 'auto' }}><Table size="small">
          <TableHead><TableRow><TableCell>Export</TableCell><TableCell>Up to</TableCell><TableCell align="right">Documents</TableCell><TableCell align="right">Billed</TableCell>
            <TableCell align="right">Received</TableCell><TableCell>By</TableCell><TableCell>Files</TableCell></TableRow></TableHead>
          <TableBody>{list.data!.map((x) => (
            <TableRow key={x.id}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{x.exportNo}</TableCell><TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(x.upTo)}</TableCell>
              <TableCell align="right">{x.documents}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(x.billed)}</TableCell><TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(x.received)}</TableCell>
              <TableCell>{x.exportedByName} · {formatDateTime(x.exportedAt)}</TableCell>
              <TableCell>
                <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                  <Button size="small" onClick={() => get(x, 'journal', `journal.${product === 'SAGE300' ? 'xlsx' : 'csv'}`)}>Journal</Button>
                  {product === 'PASTEL' && <Button size="small" onClick={() => get(x, 'customer-batch', 'customer-batch.csv')}>Customer batch</Button>}
                  {product === 'SAGE300' && <Button size="small" onClick={() => get(x, 'ar-invoices', 'ar-invoices.xlsx')}>A/R invoices</Button>}
                  {product === 'SAGE300' && <Button size="small" onClick={() => get(x, 'ar-receipts', 'ar-receipts.xlsx')}>A/R receipts</Button>}
                  {x.newCustomers > 0 && <Button size="small" onClick={() => get(x, 'customers', `customers.${ext}`)}>New customers ({x.newCustomers})</Button>}
                  <Button size="small" onClick={() => get(x, 'register', 'register.xlsx')}>Register</Button>
                  {product === 'SBCA' && <SageOneSend exportId={x.id} exportNo={x.exportNo} canSend={canSend} />}
                </Stack>
              </TableCell>
            </TableRow>
          ))}</TableBody>
        </Table></Box>
      )}
    </Card>
  );
}
