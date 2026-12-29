import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton,
  MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import AttachFileIcon from '@mui/icons-material/AttachFile';
import { api, download, formatTzs, uploadForm } from '../../api/client';
import { TableBody } from '../../components/PagedTableBody';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { platform } from './shared';

// b485: Msingi's own books - entries, a cash book per bank or cash account, the trial balance and the month's reconciliation
type Kind = 'ASSET' | 'LIABILITY' | 'EQUITY' | 'INCOME' | 'EXPENSE';
interface Account { id: number; code: string; name: string; kind: Kind; cash: boolean; active: boolean; note?: string; balance: number }
interface Line { accountId: number; accountCode: string; accountName: string; debit: number; credit: number; memo?: string }
interface Entry {
  id: number; entryNo: string; date: string; description: string; reference?: string; kind: string; amount: number; lines: Line[];
  attachmentName?: string; billingPaymentId?: number; reverses?: string; reversedBy?: string; reversedReason?: string; postedBy: string;
}
interface CashRow { entryId: number; entryNo: string; date: string; description: string; reference?: string; moneyIn: number; moneyOut: number; balance: number }
interface Reconciliation { id: number; month: string; statementBalance: number; bookBalance: number; difference: number; note?: string; doneBy: string }
interface CashBook { account: Account; from: string; to: string; opening: number; rows: CashRow[]; moneyIn: number; moneyOut: number; closing: number; reconciliations: Reconciliation[] }
interface TrialRow { code: string; name: string; kind: Kind; debit: number; credit: number }
interface Trial { asOf: string; rows: TrialRow[]; debit: number; credit: number; income: number; expenses: number; profit: number }
interface BillingReceipt { paymentId: number; receiptNo: string; institution: string; paidOn: string; amount: number; method: string; reference?: string; kinds?: string; postedAs?: string; reversed: boolean }

const KIND_LABEL: Record<Kind, string> = { ASSET: 'Asset', LIABILITY: 'Liability', EQUITY: 'Capital', INCOME: 'Income', EXPENSE: 'Expense' };
const ENTRY_LABEL: Record<string, string> = {
  CAPITAL: 'Owner put in', EXPENSE: 'Business cost', DRAWINGS: 'Owner took out', RECEIPT: 'Money received', TRANSFER: 'Transfer',
  GENERAL: 'General', BILLING: 'Institution payment', REVERSAL: 'Reversal',
};
const today = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Dar_es_Salaam' }).format(new Date());
const monthStart = () => `${today().slice(0, 8)}01`;
const n = (v: string) => (v.trim() === '' ? 0 : Number(v));

export function CashBookPage() {
  const [tab, setTab] = useState(0);
  const accounts = useQuery({ queryKey: ['books', 'accounts'], queryFn: () => api<Account[]>('/api/platform/books/accounts', platform) });
  return (
    <Box>
      <PageTitle title="Cash book" subtitle="Msingi's own books: what came in, what went out, and from which account. Every entry balances; a mistake is reversed, never deleted. Attach the receipt to each entry." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }} variant="scrollable">
        <Tab label="Entries" /><Tab label="Cash book" /><Tab label="Trial balance" /><Tab label="From billing" /><Tab label="Accounts" />
      </Tabs>
      <ErrorAlert error={accounts.error} />
      {accounts.isLoading ? <Loading /> : (
        <>
          {tab === 0 && <EntriesTab accounts={accounts.data ?? []} />}
          {tab === 1 && <CashTab accounts={accounts.data ?? []} />}
          {tab === 2 && <TrialTab />}
          {tab === 3 && <BillingTab accounts={accounts.data ?? []} />}
          {tab === 4 && <AccountsTab accounts={accounts.data ?? []} />}
        </>
      )}
    </Box>
  );
}

function EntriesTab({ accounts }: { accounts: Account[] }) {
  const qc = useQueryClient();
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`);
  const [to, setTo] = useState(today());
  const [q, setQ] = useState('');
  const [adding, setAdding] = useState<string | null>(null);
  const [reversing, setReversing] = useState<Entry | null>(null);
  const list = useQuery({ queryKey: ['books', 'entries', from, to, q], queryFn: () => api<Entry[]>(`/api/platform/books/entries?from=${from}&to=${to}&q=${encodeURIComponent(q)}`, platform) });
  const attach = useMutation({
    mutationFn: ({ id, file }: { id: number; file: File }) => { const fd = new FormData(); fd.append('file', file); return uploadForm<Entry>(`/api/platform/books/entries/${id}/attachment`, 'platform', fd, 'POST'); },
    onSuccess: () => qc.invalidateQueries({ queryKey: ['books'] }),
  });
  return (
    <>
      <Stack direction="row" spacing={1} useFlexGap sx={{ mb: 2, flexWrap: 'wrap' }}>
        {(['CAPITAL', 'EXPENSE', 'DRAWINGS', 'RECEIPT', 'TRANSFER', 'GENERAL'] as const).map((k) => (
          <Button key={k} variant={k === 'CAPITAL' ? 'contained' : 'outlined'} startIcon={<AddIcon />} onClick={() => setAdding(k)}>{ENTRY_LABEL[k]}</Button>
        ))}
      </Stack>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" label="Search number, description or reference" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 280 }} />
      </Stack>
      <ErrorAlert error={list.error ?? attach.error} />
      {list.isLoading ? <Loading /> : !list.data?.length ? <Alert severity="info">No entries in this period. Start with the money the owner put in.</Alert> : (
        <Card variant="outlined"><TableContainer><Table size="small">
          <TableHead><TableRow><TableCell>Entry</TableCell><TableCell>Date</TableCell><TableCell>Description</TableCell><TableCell>Accounts</TableCell>
            <TableCell align="right">Amount</TableCell><TableCell>Receipt</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {list.data.map((e) => (
              <TableRow key={e.id} sx={e.reversedBy ? { opacity: 0.6 } : undefined}>
                <TableCell><Typography variant="body2" sx={{ fontFamily: 'monospace' }}>{e.entryNo}</Typography><Chip size="small" label={ENTRY_LABEL[e.kind] ?? e.kind} sx={{ mt: 0.5 }} /></TableCell>
                <TableCell>{e.date}</TableCell>
                <TableCell>
                  <Typography variant="body2">{e.description}</Typography>
                  {e.reference && <Typography variant="caption" color="text.secondary">Ref. {e.reference} · </Typography>}
                  <Typography variant="caption" color="text.secondary">{e.postedBy}</Typography>
                  {e.reversedBy && <Typography variant="caption" color="error" display="block">Reversed by {e.reversedBy}: {e.reversedReason}</Typography>}
                </TableCell>
                <TableCell>
                  {e.lines.map((l, i) => (
                    <Typography key={i} variant="caption" display="block">{l.debit > 0 ? 'Dr' : 'Cr'} {l.accountCode} {l.accountName} {formatTzs(l.debit > 0 ? l.debit : l.credit)}</Typography>
                  ))}
                </TableCell>
                <TableCell align="right">{formatTzs(e.amount)}</TableCell>
                <TableCell>
                  {e.attachmentName
                    ? <Button size="small" onClick={() => download(`/api/platform/books/entries/${e.id}/attachment`, 'platform', e.attachmentName!)}>{e.attachmentName.length > 18 ? `${e.attachmentName.slice(0, 16)}…` : e.attachmentName}</Button>
                    : <Button size="small" component="label" startIcon={<AttachFileIcon />}>Attach<input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={(ev) => { const f = ev.target.files?.[0]; if (f) attach.mutate({ id: e.id, file: f }); }} /></Button>}
                </TableCell>
                <TableCell>{!e.reversedBy && !e.reverses && <Button size="small" color="warning" onClick={() => setReversing(e)}>Reverse</Button>}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table></TableContainer></Card>
      )}
      {adding && <EntryDialog kind={adding} accounts={accounts} onClose={() => setAdding(null)} />}
      {reversing && <ReverseDialog entry={reversing} onClose={() => setReversing(null)} />}
    </>
  );
}

/** One form per kind of entry; each builds the balanced lines, so the person never has to think in debits and credits. */
function EntryDialog({ kind, accounts, onClose }: { kind: string; accounts: Account[]; onClose: () => void }) {
  const qc = useQueryClient();
  const active = accounts.filter((a) => a.active);
  const cash = active.filter((a) => a.cash);
  const byCode = (c: string) => active.find((a) => a.code === c)?.id ?? 0;
  const [date, setDate] = useState(today());
  const [description, setDescription] = useState(kind === 'CAPITAL' ? 'Money put in by the owner' : '');
  const [reference, setReference] = useState('');
  const [amount, setAmount] = useState('');
  const [fee, setFee] = useState('');
  const [cashId, setCashId] = useState(cash[0]?.id ?? 0);
  const [otherId, setOtherId] = useState(kind === 'EXPENSE' ? byCode('5900') : kind === 'RECEIPT' ? byCode('4900') : (cash[1]?.id ?? 0));
  const [ownerPaid, setOwnerPaid] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [lines, setLines] = useState<{ accountId: number; debit: string; credit: string; memo: string }[]>([
    { accountId: 0, debit: '', credit: '', memo: '' }, { accountId: 0, debit: '', credit: '', memo: '' }]);

  const built = useMemo(() => {
    const a = n(amount), f = n(fee);
    const L = (accountId: number, debit: number, credit: number, memo?: string, side?: 'D' | 'C') => ({ accountId, debit: debit || undefined, credit: credit || undefined, memo, side: side ?? (debit > 0 ? 'D' : 'C') });
    switch (kind) {
      case 'CAPITAL': return [L(cashId, a, 0, undefined, 'D'), ...(f > 0 ? [L(byCode('5000'), f, 0, 'Fee')] : []), L(byCode('3000'), 0, a + f)];
      case 'EXPENSE': return [L(otherId, a, 0, undefined, 'D'), L(ownerPaid ? byCode('3000') : cashId, 0, a, ownerPaid ? 'Paid by the owner personally' : undefined)];
      case 'DRAWINGS': return [L(byCode('3100'), a, 0, undefined, 'D'), L(cashId, 0, a)];
      case 'RECEIPT': return [L(cashId, a, 0, undefined, 'D'), ...(f > 0 ? [L(byCode('5000'), f, 0, 'Charges'), L(cashId, 0, f, 'Charges')] : []), L(otherId, 0, a)];
      case 'TRANSFER': return [L(otherId, a, 0, undefined, 'D'), ...(f > 0 ? [L(byCode('5000'), f, 0, 'Transfer fee')] : []), L(cashId, 0, a + f)];
      default: return lines.map((l) => L(l.accountId, n(l.debit), n(l.credit), l.memo || undefined, l.debit.trim() !== '' ? 'D' : 'C'));
    }
  }, [kind, amount, fee, cashId, otherId, ownerPaid, lines]);
  const dr = built.reduce((s, l) => s + (l.debit ?? 0), 0), cr = built.reduce((s, l) => s + (l.credit ?? 0), 0);

  const post = useMutation({
    mutationFn: async () => {
      const e = await api<Entry>('/api/platform/books/entries', { ...platform, method: 'POST', body: { date, description, reference: reference || undefined, kind, lines: built.map(({ side: _side, ...l }) => l) } });
      if (file) { const fd = new FormData(); fd.append('file', file); await uploadForm<Entry>(`/api/platform/books/entries/${e.id}/attachment`, 'platform', fd, 'POST'); }
      return e;
    },
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['books'] }); onClose(); },
  });
  const pick = (label: string, value: number, set: (v: number) => void, list: Account[]) => (
    <TextField select size="small" label={label} value={value || ''} onChange={(e) => set(Number(e.target.value))} fullWidth>
      {list.map((a) => <MenuItem key={a.id} value={a.id}>{a.code} {a.name}</MenuItem>)}
    </TextField>
  );
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{ENTRY_LABEL[kind]}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {kind === 'CAPITAL' && <Alert severity="info">Money the owner puts into the business is capital, not sales. A fee the business bears on the deposit goes to bank and mobile money charges.</Alert>}
          {kind === 'RECEIPT' && <Alert severity="warning">For money from customers or other income only. Money the owner puts in is not income: use Owner put in. Institutions' payments recorded in Billing come in from the From billing tab.</Alert>}
          {kind === 'DRAWINGS' && <Alert severity="info">Money the owner takes out for personal use is drawings: not a salary and not an expense.</Alert>}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField type="date" size="small" label="Date" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: today() } }} />
            <TextField size="small" label="Receipt or reference number" value={reference} onChange={(e) => setReference(e.target.value)} fullWidth />
          </Stack>
          <TextField size="small" label="Description" value={description} onChange={(e) => setDescription(e.target.value)} fullWidth required />
          {kind !== 'GENERAL' ? (
            <Stack spacing={2}>
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                <TextField size="small" type="number" label="Amount (TZS)" value={amount} onChange={(e) => setAmount(e.target.value)} fullWidth required />
                {(kind === 'CAPITAL' || kind === 'TRANSFER' || kind === 'RECEIPT') && (
                  <TextField size="small" type="number" label={kind === 'CAPITAL' ? 'Fee borne by the business' : 'Fee or charges'} value={fee} onChange={(e) => setFee(e.target.value)} fullWidth />
                )}
              </Stack>
              {kind === 'EXPENSE' && pick('Cost', otherId, setOtherId, active.filter((a) => a.kind === 'EXPENSE'))}
              {kind === 'RECEIPT' && pick('Income', otherId, setOtherId, active.filter((a) => a.kind === 'INCOME' || a.kind === 'LIABILITY'))}
              {kind === 'TRANSFER' && pick('Into', otherId, setOtherId, cash)}
              {kind === 'EXPENSE' && <FormControlLabel control={<Checkbox checked={ownerPaid} onChange={(e) => setOwnerPaid(e.target.checked)} />} label="The owner paid it personally (it becomes owner's capital)" />}
              {!(kind === 'EXPENSE' && ownerPaid) && pick(kind === 'CAPITAL' || kind === 'RECEIPT' ? 'Into' : kind === 'TRANSFER' ? 'From' : 'Paid from', cashId, setCashId, cash)}
            </Stack>
          ) : (
            <Stack spacing={1}>
              {lines.map((l, i) => (
                <Stack key={i} direction="row" spacing={1} alignItems="center">
                  <TextField select size="small" label="Account" value={l.accountId || ''} sx={{ flex: 3 }}
                    onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, accountId: Number(e.target.value) } : x)))}>
                    {active.map((a) => <MenuItem key={a.id} value={a.id}>{a.code} {a.name}</MenuItem>)}
                  </TextField>
                  <TextField size="small" type="number" label="Debit" value={l.debit} sx={{ flex: 1 }} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, debit: e.target.value, credit: '' } : x)))} />
                  <TextField size="small" type="number" label="Credit" value={l.credit} sx={{ flex: 1 }} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, credit: e.target.value, debit: '' } : x)))} />
                  <TextField size="small" label="Memo" value={l.memo} sx={{ flex: 2 }} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, memo: e.target.value } : x)))} />
                  <IconButton size="small" disabled={lines.length <= 2} onClick={() => setLines(lines.filter((_, j) => j !== i))}><DeleteIcon fontSize="small" /></IconButton>
                </Stack>
              ))}
              <Box><Button size="small" startIcon={<AddIcon />} onClick={() => setLines([...lines, { accountId: 0, debit: '', credit: '', memo: '' }])}>Add a line</Button></Box>
            </Stack>
          )}
          <Card variant="outlined"><CardContent sx={{ py: 1 }}>
            <Typography variant="caption" color="text.secondary">What will be posted</Typography>
            {built.filter((l) => l.accountId).map((l, i) => {
              const a = accounts.find((x) => x.id === l.accountId);
              return <Typography key={i} variant="body2">{l.side === 'D' ? 'Debit' : 'Credit'} {a?.code} {a?.name}: {formatTzs(l.debit ?? l.credit ?? 0)}{l.memo ? ` (${l.memo})` : ''}</Typography>;
            })}
            <Typography variant="body2" color={dr === cr && dr > 0 ? 'success.main' : 'error'}>Debits {formatTzs(dr)} · Credits {formatTzs(cr)}</Typography>
          </CardContent></Card>
          <Button component="label" startIcon={<AttachFileIcon />} sx={{ alignSelf: 'flex-start' }}>
            {file ? file.name : 'Attach the receipt (PDF, JPEG or PNG)'}
            <input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <ErrorAlert error={post.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={post.isPending || dr <= 0 || dr !== cr || !description.trim()} onClick={() => post.mutate()}>Post</Button>
      </DialogActions>
    </Dialog>
  );
}

function ReverseDialog({ entry, onClose }: { entry: Entry; onClose: () => void }) {
  const qc = useQueryClient();
  const [reason, setReason] = useState('');
  const [date, setDate] = useState(today());
  const go = useMutation({
    mutationFn: () => api<Entry>(`/api/platform/books/entries/${entry.id}/reverse`, { ...platform, method: 'POST', body: { reason, date } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['books'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Reverse {entry.entryNo}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <Typography variant="body2">An opposite entry cancels {entry.entryNo} ({entry.description}, {formatTzs(entry.amount)}). The original stays in the books. Then post the right entry.</Typography>
          <TextField type="date" size="small" label="Date of the reversal" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: today() } }} />
          <TextField size="small" label="Why" value={reason} onChange={(e) => setReason(e.target.value)} required />
          <ErrorAlert error={go.error} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button color="warning" variant="contained" disabled={!reason.trim() || go.isPending} onClick={() => go.mutate()}>Reverse</Button></DialogActions>
    </Dialog>
  );
}

function CashTab({ accounts }: { accounts: Account[] }) {
  const qc = useQueryClient();
  const cash = accounts.filter((a) => a.cash);
  const [accountId, setAccountId] = useState(cash[0]?.id ?? 0);
  const [from, setFrom] = useState(monthStart());
  const [to, setTo] = useState(today());
  const [month, setMonth] = useState('');
  const [statement, setStatement] = useState('');
  const [note, setNote] = useState('');
  const book = useQuery({ queryKey: ['books', 'cash', accountId, from, to], enabled: !!accountId,
    queryFn: () => api<CashBook>(`/api/platform/books/cash/${accountId}?from=${from}&to=${to}`, platform) });
  const rec = useMutation({
    mutationFn: () => api<CashBook>('/api/platform/books/reconcile', { ...platform, method: 'POST', body: { accountId, month: `${month}-01`, statementBalance: Number(statement), note: note || undefined } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['books'] }); setStatement(''); setNote(''); },
  });
  const b = book.data;
  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <TextField select size="small" label="Account" value={accountId || ''} onChange={(e) => setAccountId(Number(e.target.value))} sx={{ minWidth: 260 }}>
          {cash.map((a) => <MenuItem key={a.id} value={a.id}>{a.code} {a.name}</MenuItem>)}
        </TextField>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={book.error} />
      {book.isLoading ? <Loading /> : b && (
        <>
          <Card variant="outlined"><TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Entry</TableCell><TableCell>Description</TableCell><TableCell align="right">Money in</TableCell><TableCell align="right">Money out</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
            <TableBody paged={false}>
              <TableRow><TableCell>{b.from}</TableCell><TableCell /><TableCell><em>Opening balance</em></TableCell><TableCell /><TableCell /><TableCell align="right">{formatTzs(b.opening)}</TableCell></TableRow>
              {b.rows.map((r) => (
                <TableRow key={r.entryId}>
                  <TableCell>{r.date}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{r.entryNo}</TableCell>
                  <TableCell>{r.description}{r.reference ? <Typography variant="caption" color="text.secondary" display="block">Ref. {r.reference}</Typography> : null}</TableCell>
                  <TableCell align="right">{r.moneyIn > 0 ? formatTzs(r.moneyIn) : ''}</TableCell>
                  <TableCell align="right">{r.moneyOut > 0 ? formatTzs(r.moneyOut) : ''}</TableCell>
                  <TableCell align="right">{formatTzs(r.balance)}</TableCell>
                </TableRow>
              ))}
              <TableRow><TableCell colSpan={3}><strong>Closing balance</strong></TableCell><TableCell align="right"><strong>{formatTzs(b.moneyIn)}</strong></TableCell><TableCell align="right"><strong>{formatTzs(b.moneyOut)}</strong></TableCell><TableCell align="right"><strong>{formatTzs(b.closing)}</strong></TableCell></TableRow>
            </TableBody>
          </Table></TableContainer></Card>
          <Card variant="outlined" sx={{ mt: 2 }}><CardContent>
            <Typography variant="subtitle1">Reconcile with the statement</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Once a month has ended, enter the statement's closing balance for it. With no difference, the month is closed to new entries on this account; with one, post what is missing (charges, payments) or say what explains it.</Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField type="month" size="small" label="Month" value={month} onChange={(e) => setMonth(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField type="number" size="small" label="Statement closing balance" value={statement} onChange={(e) => setStatement(e.target.value)} />
              <TextField size="small" label="Note (what explains a difference)" value={note} onChange={(e) => setNote(e.target.value)} sx={{ flex: 1, minWidth: 260 }} />
              <Button variant="contained" disabled={!month || statement === '' || rec.isPending} onClick={() => rec.mutate()}>Reconcile</Button>
            </Stack>
            <ErrorAlert error={rec.error} />
            {b.reconciliations.length > 0 && (
              <Table size="small" sx={{ mt: 2 }}>
                <TableHead><TableRow><TableCell>Month</TableCell><TableCell align="right">Statement</TableCell><TableCell align="right">Book</TableCell><TableCell align="right">Difference</TableCell><TableCell>Note</TableCell><TableCell>By</TableCell></TableRow></TableHead>
                <TableBody paged={false}>
                  {b.reconciliations.map((r) => (
                    <TableRow key={r.id}>
                      <TableCell>{r.month.slice(0, 7)}</TableCell><TableCell align="right">{formatTzs(r.statementBalance)}</TableCell><TableCell align="right">{formatTzs(r.bookBalance)}</TableCell>
                      <TableCell align="right">{r.difference === 0 ? <Chip size="small" color="success" label="None: closed" /> : formatTzs(r.difference)}</TableCell>
                      <TableCell>{r.note}</TableCell><TableCell>{r.doneBy}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            )}
          </CardContent></Card>
        </>
      )}
    </>
  );
}

function TrialTab() {
  const [asOf, setAsOf] = useState(today());
  const tb = useQuery({ queryKey: ['books', 'trial', asOf], queryFn: () => api<Trial>(`/api/platform/books/trial-balance?asOf=${asOf}`, platform) });
  const t = tb.data;
  return (
    <>
      <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <ErrorAlert error={tb.error} />
      {tb.isLoading ? <Loading /> : t && (
        <>
          <Stack direction="row" spacing={2} useFlexGap sx={{ mb: 2, flexWrap: 'wrap' }}>
            <Chip label={`Income ${formatTzs(t.income)}`} /><Chip label={`Expenses ${formatTzs(t.expenses)}`} />
            <Chip color={t.profit >= 0 ? 'success' : 'warning'} label={`${t.profit >= 0 ? 'Profit' : 'Loss'} ${formatTzs(Math.abs(t.profit))}`} />
          </Stack>
          <Card variant="outlined"><TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Account</TableCell><TableCell>Kind</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
            <TableBody paged={false}>
              {t.rows.map((r) => (
                <TableRow key={r.code}><TableCell>{r.code}</TableCell><TableCell>{r.name}</TableCell><TableCell>{KIND_LABEL[r.kind]}</TableCell>
                  <TableCell align="right">{r.debit ? formatTzs(r.debit) : ''}</TableCell><TableCell align="right">{r.credit ? formatTzs(r.credit) : ''}</TableCell></TableRow>
              ))}
              <TableRow><TableCell colSpan={3}><strong>Total</strong></TableCell><TableCell align="right"><strong>{formatTzs(t.debit)}</strong></TableCell><TableCell align="right"><strong>{formatTzs(t.credit)}</strong></TableCell></TableRow>
            </TableBody>
          </Table></TableContainer></Card>
          <Typography variant="caption" color="text.secondary" sx={{ mt: 1, display: 'block' }}>Have an accountant confirm the treatment of fees, VAT and capital before Msingi's first tax return.</Typography>
        </>
      )}
    </>
  );
}

function BillingTab({ accounts }: { accounts: Account[] }) {
  const qc = useQueryClient();
  const cash = accounts.filter((a) => a.cash && a.active);
  const [cashId, setCashId] = useState(cash[0]?.id ?? 0);
  const [chosen, setChosen] = useState<number[]>([]);
  const list = useQuery({ queryKey: ['books', 'billing'], queryFn: () => api<BillingReceipt[]>('/api/platform/books/billing-receipts', platform) });
  const go = useMutation({
    mutationFn: () => api<{ posted: number; entries: string[] }>('/api/platform/books/billing-receipts/post', { ...platform, method: 'POST', body: { paymentIds: chosen, cashAccountId: cashId } }),
    onSuccess: () => { setChosen([]); qc.invalidateQueries({ queryKey: ['books'] }); },
  });
  const waiting = (list.data ?? []).filter((p) => !p.postedAs && !p.reversed);
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>Payments institutions made, as recorded in Billing. Post each to the books once: the account it was paid into goes up, and the income for what it paid (licence, SMS bundles, services).</Alert>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <TextField select size="small" label="Paid into" value={cashId || ''} onChange={(e) => setCashId(Number(e.target.value))} sx={{ minWidth: 260 }}>
          {cash.map((a) => <MenuItem key={a.id} value={a.id}>{a.code} {a.name}</MenuItem>)}
        </TextField>
        <Button variant="outlined" disabled={!waiting.length} onClick={() => setChosen(waiting.map((p) => p.paymentId))}>Choose all {waiting.length} not posted</Button>
        <Button variant="contained" disabled={!chosen.length || !cashId || go.isPending} onClick={() => go.mutate()}>Post {chosen.length || ''}</Button>
      </Stack>
      {go.data && <Alert severity="success" sx={{ mb: 2 }}>{go.data.posted} payment(s) posted{go.data.entries.length ? `: ${go.data.entries.join(', ')}` : ''}.</Alert>}
      <ErrorAlert error={list.error ?? go.error} />
      {list.isLoading ? <Loading /> : !list.data?.length ? <Alert severity="info">No payments recorded in Billing yet.</Alert> : (
        <Card variant="outlined"><TableContainer><Table size="small">
          <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Receipt</TableCell><TableCell>Institution</TableCell><TableCell>Paid</TableCell><TableCell>Method</TableCell><TableCell align="right">Amount</TableCell><TableCell>In the books</TableCell></TableRow></TableHead>
          <TableBody>
            {list.data.map((p) => (
              <TableRow key={p.paymentId}>
                <TableCell padding="checkbox">{!p.postedAs && !p.reversed && <Checkbox size="small" checked={chosen.includes(p.paymentId)} onChange={(e) => setChosen(e.target.checked ? [...chosen, p.paymentId] : chosen.filter((x) => x !== p.paymentId))} />}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{p.receiptNo}</TableCell><TableCell>{p.institution}</TableCell><TableCell>{p.paidOn}</TableCell>
                <TableCell>{p.method}{p.kinds ? ` · ${p.kinds}` : ''}</TableCell><TableCell align="right">{formatTzs(p.amount)}</TableCell>
                <TableCell>{p.postedAs ? (p.reversed
                  ? <Tooltip title="The payment was reversed in Billing after it was posted: reverse its entry too."><Chip size="small" color="warning" label={`${p.postedAs}: reverse it`} /></Tooltip>
                  : <Chip size="small" color="success" label={p.postedAs} />) : <Chip size="small" label="Not yet" />}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table></TableContainer></Card>
      )}
    </>
  );
}

function AccountsTab({ accounts }: { accounts: Account[] }) {
  const qc = useQueryClient();
  const [edit, setEdit] = useState<Partial<Account> | null>(null);
  const save = useMutation({
    mutationFn: () => api<Account>(edit?.id ? `/api/platform/books/accounts/${edit.id}` : '/api/platform/books/accounts',
      { ...platform, method: edit?.id ? 'PUT' : 'POST', body: { code: edit?.code, name: edit?.name, kind: edit?.kind, cash: edit?.cash, active: edit?.active ?? true, note: edit?.note } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['books'] }); setEdit(null); },
  });
  return (
    <>
      <Button variant="outlined" startIcon={<AddIcon />} sx={{ mb: 2 }} onClick={() => setEdit({ kind: 'EXPENSE', active: true, cash: false })}>Add an account</Button>
      <Card variant="outlined"><TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Account</TableCell><TableCell>Kind</TableCell><TableCell align="right">Balance</TableCell><TableCell /></TableRow></TableHead>
        <TableBody paged={false}>
          {accounts.map((a) => (
            <TableRow key={a.id} sx={!a.active ? { opacity: 0.5 } : undefined}>
              <TableCell>{a.code}</TableCell>
              <TableCell>{a.name}{a.cash && <Chip size="small" label="cash book" sx={{ ml: 1 }} />}{a.note && <Typography variant="caption" color="text.secondary" display="block">{a.note}</Typography>}</TableCell>
              <TableCell>{KIND_LABEL[a.kind]}</TableCell><TableCell align="right">{formatTzs(a.balance)}</TableCell>
              <TableCell><Button size="small" onClick={() => setEdit(a)}>Change</Button></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table></TableContainer></Card>
      {edit && (
        <Dialog open onClose={() => setEdit(null)} maxWidth="sm" fullWidth>
          <DialogTitle>{edit.id ? `Change ${edit.code}` : 'Add an account'}</DialogTitle>
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              {!edit.id && (
                <>
                  <TextField size="small" label="Code (for example 5700)" value={edit.code ?? ''} onChange={(e) => setEdit({ ...edit, code: e.target.value })} />
                  <TextField select size="small" label="Kind" value={edit.kind ?? 'EXPENSE'} onChange={(e) => setEdit({ ...edit, kind: e.target.value as Kind, cash: e.target.value === 'ASSET' ? edit.cash : false })}>
                    {(Object.keys(KIND_LABEL) as Kind[]).map((k) => <MenuItem key={k} value={k}>{KIND_LABEL[k]}</MenuItem>)}
                  </TextField>
                  {edit.kind === 'ASSET' && <FormControlLabel control={<Checkbox checked={!!edit.cash} onChange={(e) => setEdit({ ...edit, cash: e.target.checked })} />} label="A bank, cash or mobile money account (it has a cash book)" />}
                </>
              )}
              <TextField size="small" label="Name" value={edit.name ?? ''} onChange={(e) => setEdit({ ...edit, name: e.target.value })} />
              <TextField size="small" label="Note" value={edit.note ?? ''} onChange={(e) => setEdit({ ...edit, note: e.target.value })} />
              {edit.id && <FormControlLabel control={<Checkbox checked={edit.active !== false} onChange={(e) => setEdit({ ...edit, active: e.target.checked })} />} label="In use" />}
              <ErrorAlert error={save.error} />
            </Stack>
          </DialogContent>
          <DialogActions><Button onClick={() => setEdit(null)}>Cancel</Button><Button variant="contained" disabled={!edit.name || save.isPending} onClick={() => save.mutate()}>Save</Button></DialogActions>
        </Dialog>
      )}
    </>
  );
}
