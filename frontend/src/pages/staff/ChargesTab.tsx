import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/EditOutlined';
import PeopleIcon from '@mui/icons-material/PeopleOutline';
import {
  Alert, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Switch,
  Table, TableCell, TableContainer, TableHead, TableRow, TextField, ToggleButton, ToggleButtonGroup, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDate, formatTzs } from '../../api/client';
import type { FeeItem } from '../../api/types';
import { Clamp, ErrorAlert, Loading } from '../../components/common';
import { RemarkField } from '../../components/RemarkField';

const staff = { realm: 'staff' as const };

export interface Customer { id: number; name: string; phone?: string; email?: string; tin?: string; address?: string; active: boolean }
interface Charge {
  invoiceId: number; invoiceNo: string; payerType: 'STUDENT' | 'CUSTOMER'; payerName: string; registrationNo?: string; description: string;
  total: number; paid: number; balance: number; status: string; controlNo?: string; createdAt: string; lines: string[];
}
export interface ChargeLineForm { feeItemId: string; quantity: string; unitAmount: string; note: string }
export interface ChargeForm { payer: 'STUDENT' | 'CUSTOMER'; registrationNo: string; customerId: string; description: string; lines: ChargeLineForm[] }
export interface CustomerForm { id?: number; name: string; phone: string; email: string; tin: string; address: string; active: boolean }

const PHONE = /^(\+?255|0)[67]\d{8}$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** The checks the server makes on a charge, so the form says what is wrong before it is sent (b196). */
export function checkCharge(f: ChargeForm): Record<string, string> {
  const e: Record<string, string> = {};
  if (f.payer === 'STUDENT' && !f.registrationNo.trim()) e.payer = 'Give the student\'s registration number';
  if (f.payer === 'CUSTOMER' && !f.customerId) e.payer = 'Choose the customer';
  const d = f.description.trim();
  if (d.length < 3 || d.length > 200 || !/\p{L}/u.test(d)) e.description = 'Say what the charge is for (3 to 200 characters)';
  if (!f.lines.length) e.lines = 'Add at least one item';
  if (f.lines.length > 20) e.lines = 'At most 20 items';
  const seen = new Set<string>();
  f.lines.forEach((l, i) => {
    if (!l.feeItemId) e[`line${i}`] = 'Choose the item';
    else if (seen.has(l.feeItemId) && !l.note.trim()) e[`line${i}`] = 'Listed twice: add a note or raise the quantity';
    seen.add(l.feeItemId);
    const q = Number(l.quantity);
    if (!Number.isInteger(q) || q < 1 || q > 1000) e[`qty${i}`] = '1 to 1,000';
    const a = Number(l.unitAmount);
    if (!l.unitAmount.trim() || !Number.isInteger(a) || a < 1 || a > 100_000_000) e[`amount${i}`] = 'Whole shillings, 1 to 100,000,000';
    if (l.note.length > 150) e[`line${i}`] = 'The note is at most 150 characters';
  });
  return e;
}

export function checkCustomer(f: CustomerForm): Record<string, string> {
  const e: Record<string, string> = {};
  const n = f.name.trim();
  if (n.length < 2 || n.length > 200 || !/\p{L}/u.test(n)) e.name = 'Give the name (2 to 200 characters)';
  if (f.phone.trim() && !PHONE.test(f.phone.trim())) e.phone = 'A Tanzanian mobile number, e.g. 0712345678';
  if (f.email.trim() && !EMAIL.test(f.email.trim())) e.email = 'Not an email address';
  if (!f.phone.trim() && !f.email.trim()) e.phone = 'Give a phone number or an email: the payment number is sent to it';
  if (f.tin.trim() && !/^\d{3}-?\d{3}-?\d{3}$/.test(f.tin.trim())) e.tin = 'A TIN has 9 digits, e.g. 123-456-789';
  if (f.address.length > 300) e.address = 'At most 300 characters';
  return e;
}

export const chargeTotal = (f: ChargeForm) => f.lines.reduce((n, l) => n + (Number(l.quantity) || 0) * (Number(l.unitAmount) || 0), 0);

const emptyLine = (): ChargeLineForm => ({ feeItemId: '', quantity: '1', unitAmount: '', note: '' });

/** One-off charges (b196): ID card or certificate replacements, transcripts, damages, short courses, hall hire. */
export default function ChargesTab({ canEdit }: { canEdit: boolean }) {
  const qc = useQueryClient();
  const list = useQuery({ queryKey: ['staff', 'charges'], queryFn: () => api<Charge[]>('/api/finance/charges', staff) });
  const [creating, setCreating] = useState(false);
  const [customers, setCustomers] = useState(false);
  const [cancelling, setCancelling] = useState<Charge | null>(null);
  const [done, setDone] = useState<Charge | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'charges'] });
  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'center' }} spacing={2} sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">
          Charges for items on the fee item list, to a student or to an external customer (a short course, hall hire). The payer gets the payment number by SMS; a student's credit pays it first.
        </Typography>
        <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
          <Button startIcon={<PeopleIcon />} onClick={() => setCustomers(true)}>Customers</Button>
          {canEdit && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setCreating(true)}>New charge</Button>}
        </Stack>
      </Stack>
      {done && <Alert severity="success" sx={{ mb: 1.5 }} onClose={() => setDone(null)}>
        {done.invoiceNo} raised for {done.payerName}: {formatTzs(done.total)}{done.controlNo ? `. Payment number ${done.controlNo}, sent by SMS.` : '.'}
      </Alert>}
      <ErrorAlert error={list.error} />
      {list.isLoading && <Loading />}
      {list.data && (
        <TableContainer component={Card}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Charge</TableCell><TableCell>Payer</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Still owed</TableCell>
              <TableCell>Status</TableCell><TableCell>Payment number</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {list.data.map((c) => (
                <TableRow key={c.invoiceId}>
                  <TableCell sx={{ maxWidth: 360 }}>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{c.description}</Typography>
                    <Clamp text={c.lines.join('; ')} />
                    <Typography variant="caption" color="text.secondary">{c.invoiceNo} · {formatDate(c.createdAt)}</Typography>
                  </TableCell>
                  <TableCell>
                    <Typography variant="body2">{c.payerName}</Typography>
                    {c.payerType === 'CUSTOMER' ? <Chip size="small" variant="outlined" label="Customer" /> : <Typography variant="caption" color="text.secondary">{c.registrationNo}</Typography>}
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(c.total)}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{c.status === 'CANCELLED' ? '—' : formatTzs(c.balance)}</TableCell>
                  <TableCell><Chip size="small" label={c.status === 'PARTIALLY_PAID' ? 'Part paid' : c.status.charAt(0) + c.status.slice(1).toLowerCase()}
                    color={c.status === 'PAID' ? 'success' : c.status === 'CANCELLED' ? 'default' : 'warning'} variant={c.status === 'PAID' ? 'filled' : 'outlined'} /></TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{c.status === 'CANCELLED' ? '' : c.controlNo ?? '—'}</TableCell>
                  <TableCell align="right">
                    {canEdit && c.status === 'ISSUED' && c.paid === 0 && <Button size="small" color="error" onClick={() => setCancelling(c)}>Cancel</Button>}
                  </TableCell>
                </TableRow>
              ))}
              {!list.data.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 1 }}>No one-off charges yet.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {creating && <ChargeDialog onClose={() => setCreating(false)} onDone={(c) => { setCreating(false); setDone(c); refresh(); }} />}
      {customers && <CustomersDialog canEdit={canEdit} onClose={() => setCustomers(false)} />}
      {cancelling && <CancelDialog c={cancelling} onClose={() => setCancelling(null)} onDone={() => { setCancelling(null); refresh(); }} />}
    </>
  );
}

function ChargeDialog({ onClose, onDone }: { onClose: () => void; onDone: (c: Charge) => void }) {
  const items = useQuery({ queryKey: ['staff', 'fee-items'], queryFn: () => api<FeeItem[]>('/api/finance/fee-items', staff) });
  const customers = useQuery({ queryKey: ['staff', 'customers'], queryFn: () => api<Customer[]>('/api/finance/customers', staff) });
  const [f, setF] = useState<ChargeForm>({ payer: 'STUDENT', registrationNo: '', customerId: '', description: '', lines: [emptyLine()] });
  const [tried, setTried] = useState(false);
  const [addingCustomer, setAddingCustomer] = useState(false);
  const errors = checkCharge(f);
  const show = (k: string) => (tried ? errors[k] : undefined);
  const setLine = (i: number, p: Partial<ChargeLineForm>) => setF({ ...f, lines: f.lines.map((l, j) => (j === i ? { ...l, ...p } : l)) });
  const save = useMutation({
    mutationFn: () => api<Charge>('/api/finance/charges', { ...staff, method: 'POST', body: {
      registrationNo: f.payer === 'STUDENT' ? f.registrationNo.trim() : undefined, customerId: f.payer === 'CUSTOMER' ? Number(f.customerId) : undefined,
      description: f.description.trim(),
      lines: f.lines.map((l) => ({ feeItemId: Number(l.feeItemId), quantity: Number(l.quantity), unitAmount: Number(l.unitAmount), note: l.note.trim() || undefined })) } }),
    onSuccess: onDone,
  });
  const submit = () => { setTried(true); if (!Object.keys(errors).length) save.mutate(); };
  const active = (items.data ?? []).filter((x) => x.active);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New one-off charge</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error ?? items.error} />
        <Stack spacing={2} sx={{ mt: 1 }}>
          <ToggleButtonGroup exclusive size="small" value={f.payer} onChange={(_, v) => v && setF({ ...f, payer: v })}>
            <ToggleButton value="STUDENT">A student</ToggleButton><ToggleButton value="CUSTOMER">An external customer</ToggleButton>
          </ToggleButtonGroup>
          {f.payer === 'STUDENT'
            ? <TextField size="small" label="Registration number" value={f.registrationNo} onChange={(e) => setF({ ...f, registrationNo: e.target.value })}
              error={!!show('payer')} helperText={show('payer')} />
            : <Stack direction="row" spacing={1} alignItems="flex-start">
                <TextField select size="small" fullWidth label="Customer" value={f.customerId} onChange={(e) => setF({ ...f, customerId: e.target.value })}
                  error={!!show('payer')} helperText={show('payer') ?? (customers.data?.length ? undefined : 'Add the customer first')}>
                  {(customers.data ?? []).filter((c) => c.active).map((c) => <MenuItem key={c.id} value={String(c.id)}>{c.name}{c.phone ? ` · ${c.phone}` : ''}</MenuItem>)}
                </TextField>
                <Button sx={{ flexShrink: 0 }} startIcon={<AddIcon />} onClick={() => setAddingCustomer(true)}>Add</Button>
              </Stack>}
          <RemarkField field="finance.charge" size="small" label="What the charge is for" placeholder="e.g. Replacement of a lost ID card"
            value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} error={!!show('description')} helperText={show('description')} />
          <Box>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>Items</Typography>
            {show('lines') && <Typography variant="caption" color="error">{show('lines')}</Typography>}
            <Stack spacing={1.25}>
              {f.lines.map((l, i) => (
                <Stack key={i} direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems={{ md: 'flex-start' }}>
                  <TextField select size="small" label="Fee item" value={l.feeItemId} onChange={(e) => setLine(i, { feeItemId: e.target.value })} sx={{ minWidth: 220, flex: 2 }}
                    error={!!show(`line${i}`)} helperText={show(`line${i}`)}>
                    {active.map((x) => <MenuItem key={x.id} value={String(x.id)}>{x.name}</MenuItem>)}
                  </TextField>
                  <TextField size="small" label="Quantity" value={l.quantity} onChange={(e) => setLine(i, { quantity: e.target.value.replace(/\D/g, '') })} sx={{ width: { md: 100 } }}
                    error={!!show(`qty${i}`)} helperText={show(`qty${i}`)} slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
                  <TextField size="small" label="Each (TZS)" value={l.unitAmount} onChange={(e) => setLine(i, { unitAmount: e.target.value.replace(/[^\d]/g, '') })} sx={{ width: { md: 150 } }}
                    error={!!show(`amount${i}`)} helperText={show(`amount${i}`)} slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
                  <TextField size="small" label="Note (optional)" value={l.note} onChange={(e) => setLine(i, { note: e.target.value })} sx={{ flex: 2 }} />
                  <IconButton aria-label="Remove item" disabled={f.lines.length === 1} onClick={() => setF({ ...f, lines: f.lines.filter((_, j) => j !== i) })}><DeleteIcon /></IconButton>
                </Stack>
              ))}
            </Stack>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mt: 1 }}>
              <Button size="small" startIcon={<AddIcon />} disabled={f.lines.length >= 20} onClick={() => setF({ ...f, lines: [...f.lines, emptyLine()] })}>Add item</Button>
              <Typography variant="subtitle2">Total {formatTzs(chargeTotal(f))}</Typography>
            </Stack>
            {!active.length && items.data && <Alert severity="info" sx={{ mt: 1 }}>Add the items you charge for (e.g. ID card replacement, transcript) on Fee setup › Fee items.</Alert>}
          </Box>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={save.isPending || (tried && !!Object.keys(errors).length)}>Raise the charge</Button></DialogActions>
      {addingCustomer && <CustomerDialog initial={null} onClose={() => setAddingCustomer(false)}
        onDone={(c) => { setAddingCustomer(false); setF({ ...f, customerId: String(c.id) }); }} />}
    </Dialog>
  );
}

function CustomersDialog({ canEdit, onClose }: { canEdit: boolean; onClose: () => void }) {
  const q = useQuery({ queryKey: ['staff', 'customers'], queryFn: () => api<Customer[]>('/api/finance/customers', staff) });
  const [editing, setEditing] = useState<Customer | null | undefined>(undefined);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Customers</DialogTitle>
      <DialogContent>
        <ErrorAlert error={q.error} />
        {q.isLoading && <Loading />}
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Phone</TableCell><TableCell>Email</TableCell><TableCell>TIN</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {(q.data ?? []).map((c) => (
                <TableRow key={c.id} sx={{ opacity: c.active ? 1 : 0.6 }}>
                  <TableCell>{c.name}{!c.active && <Chip size="small" label="No longer a customer" sx={{ ml: 1 }} />}<Typography variant="caption" display="block" color="text.secondary">{c.address}</Typography></TableCell>
                  <TableCell>{c.phone ?? '—'}</TableCell><TableCell>{c.email ?? '—'}</TableCell><TableCell>{c.tin ?? '—'}</TableCell>
                  <TableCell align="right">{canEdit && <Tooltip title="Edit"><IconButton size="small" onClick={() => setEditing(c)}><EditIcon fontSize="small" /></IconButton></Tooltip>}</TableCell>
                </TableRow>
              ))}
              {q.data && !q.data.length && <TableRow><TableCell colSpan={5}><Typography color="text.secondary">No customers yet.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </DialogContent>
      <DialogActions>
        {canEdit && <Button startIcon={<AddIcon />} onClick={() => setEditing(null)}>Add customer</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {editing !== undefined && <CustomerDialog initial={editing} onClose={() => setEditing(undefined)} onDone={() => setEditing(undefined)} />}
    </Dialog>
  );
}

function CustomerDialog({ initial, onClose, onDone }: { initial: Customer | null; onClose: () => void; onDone: (c: Customer) => void }) {
  const qc = useQueryClient();
  const [f, setF] = useState<CustomerForm>({ id: initial?.id, name: initial?.name ?? '', phone: initial?.phone ?? '', email: initial?.email ?? '',
    tin: initial?.tin ?? '', address: initial?.address ?? '', active: initial?.active ?? true });
  const [tried, setTried] = useState(false);
  const errors = checkCustomer(f);
  const show = (k: string) => (tried ? errors[k] : undefined);
  const save = useMutation({
    mutationFn: () => api<Customer>(f.id ? `/api/finance/customers/${f.id}` : '/api/finance/customers', { ...staff, method: f.id ? 'PUT' : 'POST',
      body: { name: f.name.trim(), phone: f.phone.trim(), email: f.email.trim() || null, tin: f.tin.trim(), address: f.address.trim(), active: f.active } }),
    onSuccess: (c) => { qc.invalidateQueries({ queryKey: ['staff', 'customers'] }); onDone(c); },
  });
  const field = (k: keyof CustomerForm, label: string, extra?: object) => (
    <TextField size="small" label={label} value={f[k] as string} onChange={(e) => setF({ ...f, [k]: e.target.value })} error={!!show(k)} helperText={show(k)} {...extra} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{f.id ? 'Edit customer' : 'New customer'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack spacing={2} sx={{ mt: 1 }}>
          {field('name', 'Name (person or organisation)')}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>{field('phone', 'Mobile number', { fullWidth: true })}{field('email', 'Email', { fullWidth: true })}</Stack>
          {field('tin', 'TIN (optional)')}
          {field('address', 'Address (optional)', { multiline: true, minRows: 2 })}
          {f.id && <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Still a customer" />}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => { setTried(true); if (!Object.keys(errors).length) save.mutate(); }}>Save</Button></DialogActions>
    </Dialog>
  );
}

function CancelDialog({ c, onClose, onDone }: { c: Charge; onClose: () => void; onDone: () => void }) {
  const [reason, setReason] = useState('');
  const save = useMutation({ mutationFn: () => api(`/api/finance/charges/${c.invoiceId}/cancel`, { ...staff, method: 'POST', body: { reason: reason.trim() } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Cancel {c.invoiceNo}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 1.5 }}>{c.description} · {c.payerName} · {formatTzs(c.total)}. Its payment number stops working.</Typography>
        <ErrorAlert error={save.error} />
        <RemarkField field="finance.charge-cancel" fullWidth multiline minRows={2} label="Why it is cancelled" value={reason} onChange={(e) => setReason(e.target.value)} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Keep it</Button>
        <Button variant="contained" color="error" onClick={() => save.mutate()} disabled={reason.trim().length < 5 || save.isPending}>Cancel the charge</Button></DialogActions>
    </Dialog>
  );
}
