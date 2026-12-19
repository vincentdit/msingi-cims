// Part of the FinanceOverviewPages pages (split from FinanceOverviewPages.tsx in b419, review R-10).
import { Alert, Box, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography, FormControlLabel } from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime, formatTzs } from '../../../api/client';
import { ErrorAlert } from '../../../components/common';
import { RemarkField } from '../../../components/RemarkField';
import { AdjKind, Adjustment, FinanceSettings, KIND_NAME, Scheme, schemeText, staff } from './shared';

interface Options {
  studentId: number; registrationNo: string; name: string; credit: number; refundable: number;
  invoices: { id: number; invoiceNo: string; description: string; balance: number; waivable: number; paid: number; refundable: number }[];
  status: string; canWriteOff: boolean;
  payments: { id: number; receiptNo: string; paidAt: string; amount: number; invoiceNo: string; channel?: string; movable: boolean; why?: string }[];
}

interface InvoiceLookup { id: number; invoiceNo: string; payerType: string; payerName: string; description: string; total: number; balance: number; status: string }

export function AdjustmentDialog({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const [kind, setKind] = useState<AdjKind>('WAIVER');
  const [schemeId, setSchemeId] = useState<number | ''>('');
  const schemes = useQuery({ queryKey: ['staff', 'fee-schemes'], queryFn: () => api<Scheme[]>('/api/finance/fee-schemes', staff) });
  const offered = schemes.data?.filter((x) => x.active && x.kind === kind) ?? [];
  const transfer = kind === 'TRANSFER';
  const credit = kind !== 'REFUND' && !transfer;
  const [paymentId, setPaymentId] = useState<number | ''>('');
  const [targetRef, setTargetRef] = useState('');
  const [target, setTarget] = useState<InvoiceLookup | null>(null);
  const [targetError, setTargetError] = useState<unknown>(null);
  const findTarget = () => { setTarget(null); setTargetError(null);
    api<InvoiceLookup>(`/api/finance/adjustments/invoice?ref=${encodeURIComponent(targetRef.trim())}`, staff).then(setTarget).catch(setTargetError); };
  const byScheme = credit && kind !== 'WAIVER' && schemeId !== '';
  const [regNo, setRegNo] = useState('');
  const [lookup, setLookup] = useState('');
  const [invoiceId, setInvoiceId] = useState<number | ''>('');
  /** A refund of fees paid on an invoice (e.g. hostel fees for a stay that ended) rather than of the student's credit. */
  const [fromInvoice, setFromInvoice] = useState(false);
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState('');
  const [evidence, setEvidence] = useState('');
  // b246: who is invoiced the request fee (the student by default; the request stays the student's)
  const settings = useQuery({ queryKey: ['staff', 'finance-settings'], queryFn: () => api<FinanceSettings>('/api/finance/settings', staff) });
  // b247: with payer invoices on, every request names its payer (a sponsor or another payer, never the student)
  const needPayer = !!settings.data?.payerInvoiceRequired;
  const [payerType, setPayerType] = useState<'STUDENT' | 'SPONSOR' | 'CUSTOMER'>('SPONSOR');
  const [payerId, setPayerId] = useState<number | ''>('');
  const sponsors = useQuery({ queryKey: ['staff', 'sponsors'], enabled: needPayer && payerType === 'SPONSOR',
    queryFn: () => api<{ id: number; name: string; active: boolean }[]>('/api/finance/sponsors', staff) });
  const customers = useQuery({ queryKey: ['staff', 'customers'], enabled: needPayer && payerType === 'CUSTOMER',
    queryFn: () => api<{ id: number; name: string; phone?: string; active: boolean }[]>('/api/finance/customers', staff) });
  const payer = needPayer ? { feePayerType: payerType, feePayerId: payerId } : {};
  const opts = useQuery({ queryKey: ['staff', 'adjustment-options', lookup], enabled: !!lookup, retry: false,
    queryFn: () => api<Options>(`/api/finance/adjustments/options?registrationNo=${encodeURIComponent(lookup)}`, staff) });
  const o = opts.data;
  const chosen = o?.invoices.find((i) => i.id === invoiceId);
  const max = credit ? chosen?.waivable : fromInvoice ? chosen?.refundable : o?.refundable;
  const save = useMutation({
    mutationFn: () => api('/api/finance/adjustments', { ...staff, method: 'POST', body: transfer
      ? { kind, studentId: o!.studentId, paymentId, targetInvoiceId: target?.id, reason: reason.trim(), evidenceRef: evidence.trim(), ...payer }
      : { kind, studentId: o!.studentId, invoiceId: credit || fromInvoice ? invoiceId : undefined,
        amount: byScheme ? undefined : Number(amount), schemeId: byScheme ? schemeId : undefined, reason: reason.trim(), evidenceRef: evidence.trim(), ...payer } }),
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New waiver, refund, write-off or payment transfer</DialogTitle>
      <DialogContent>
        <ErrorAlert error={opts.error ?? save.error} />
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField select size="small" label="Kind" value={kind} onChange={(e) => { setKind(e.target.value as AdjKind); setSchemeId(''); }}>
            <MenuItem value="WAIVER">Waiver (reduces what is owed on an invoice)</MenuItem>
            <MenuItem value="DISCOUNT">Discount (from a discount scheme, or an amount)</MenuItem>
            <MenuItem value="SCHOLARSHIP">Scholarship (from a scholarship scheme)</MenuItem>
            <MenuItem value="REFUND">Refund (pays money back: the student's credit, or fees paid on an invoice)</MenuItem>
            <MenuItem value="WRITE_OFF">Write-off (a debt that cannot be recovered, for a student who has left)</MenuItem>
            <MenuItem value="TRANSFER">Payment transfer (a payment made to the wrong invoice)</MenuItem>
          </TextField>
          {(kind === 'DISCOUNT' || kind === 'SCHOLARSHIP') && (
            <TextField select size="small" label="Scheme" value={schemeId} onChange={(e) => setSchemeId(e.target.value === '' ? '' : Number(e.target.value))}
              slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }} helperText={offered.length ? 'The amount is worked out from the scheme' : 'The Bursar sets schemes on the Schemes tab'}>
              {kind === 'DISCOUNT' && <MenuItem value="">No scheme: type the amount</MenuItem>}
              {offered.map((x) => <MenuItem key={x.id} value={x.id}>{x.name} · {schemeText(x)}</MenuItem>)}
            </TextField>
          )}
          <Stack direction="row" spacing={1}>
            <TextField size="small" fullWidth label="Registration number" value={regNo} onChange={(e) => setRegNo(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') setLookup(regNo.trim()); }} />
            <Button onClick={() => setLookup(regNo.trim())} disabled={!regNo.trim()}>Find</Button>
          </Stack>
          {o && (
            <>
              <Typography variant="body2"><strong>{o.name}</strong> · credit {formatTzs(o.credit)}{o.refundable !== o.credit ? ` (${formatTzs(o.refundable)} refundable)` : ''}</Typography>
              {kind === 'WRITE_OFF' && !o.canWriteOff && (
                <Alert severity="warning">{o.name} is {o.status.toLowerCase()}: a debt is written off only for a student who has left (discontinued, withdrawn, deceased, completed or graduated). Record the status change first.</Alert>
              )}
              {transfer && (
                <>
                  <TextField select size="small" label="Payment to move" value={paymentId} onChange={(e) => setPaymentId(Number(e.target.value))}
                    helperText="The whole payment moves, with its receipt">
                    {o.payments.map((p) => <MenuItem key={p.id} value={p.id} disabled={!p.movable}>
                      {p.receiptNo} · {formatDateTime(p.paidAt)} · {formatTzs(p.amount)} on {p.invoiceNo}{p.why ? ` — ${p.why}` : ''}</MenuItem>)}
                    {!o.payments.length && <MenuItem disabled value="">No payments received</MenuItem>}
                  </TextField>
                  <Stack direction="row" spacing={1}>
                    <TextField size="small" fullWidth label="Invoice it was meant for" placeholder="Invoice number or control number" value={targetRef}
                      onChange={(e) => { setTargetRef(e.target.value); setTarget(null); }} onKeyDown={(e) => { if (e.key === 'Enter' && targetRef.trim()) findTarget(); }} />
                    <Button onClick={findTarget} disabled={!targetRef.trim()}>Find</Button>
                  </Stack>
                  <ErrorAlert error={targetError} />
                  {target && <Alert severity={target.status === 'CANCELLED' ? 'error' : 'info'}>{target.invoiceNo}: {target.payerName} · {target.description} · owes {formatTzs(target.balance)} of {formatTzs(target.total)}</Alert>}
                  <Alert severity="info">Anything CIMS did because the first invoice was paid (a hostel bed confirmed, for example) is not undone by the transfer.</Alert>
                </>
              )}
              {credit && (
                <TextField select size="small" label="Invoice" value={invoiceId} onChange={(e) => setInvoiceId(Number(e.target.value))}>
                  {o.invoices.filter((i) => i.balance > 0).map((i) => <MenuItem key={i.id} value={i.id}>{i.invoiceNo} · {i.description} · owes {formatTzs(i.balance)}</MenuItem>)}
                  {!o.invoices.some((i) => i.balance > 0) && <MenuItem disabled value="">No invoice with a balance</MenuItem>}
                </TextField>
              )}
              {!credit && !transfer && (
                <FormControlLabel control={<Checkbox checked={fromInvoice} onChange={(e) => { setFromInvoice(e.target.checked); setInvoiceId(''); }} />}
                  label="Refund fees paid on an invoice (the invoice is reduced by a credit note), not the student's credit" />
              )}
              {!credit && fromInvoice && (
                <TextField select size="small" label="Invoice paid" value={invoiceId} onChange={(e) => setInvoiceId(Number(e.target.value))}>
                  {o.invoices.filter((i) => i.refundable > 0).map((i) => <MenuItem key={i.id} value={i.id}>{i.invoiceNo} · {i.description} · paid {formatTzs(i.paid)}</MenuItem>)}
                  {!o.invoices.some((i) => i.refundable > 0) && <MenuItem disabled value="">No invoice with a payment to refund</MenuItem>}
                </TextField>
              )}
              {!byScheme && !transfer && <TextField size="small" type="number" label="Amount (TZS)" value={amount} onChange={(e) => setAmount(e.target.value)}
                helperText={max != null ? `At most ${formatTzs(max)}` : undefined} error={max != null && Number(amount) > max} />}
              <RemarkField field="finance.reason" size="small" multiline minRows={2} label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} />
              <TextField size="small" label="Evidence" placeholder="e.g. board minute, letter reference" value={evidence} onChange={(e) => setEvidence(e.target.value)} />
              {needPayer && (
                <Box sx={{ p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1 }}>
                  <Typography variant="subtitle2">Who pays for it?</Typography>
                  <Typography variant="caption" color="text.secondary" display="block" sx={{ mb: 1 }}>
                    The {KIND_NAME[kind].toLowerCase()} is for {o.name} ({o.registrationNo}). Once approved, the payer chosen here (not the student) is invoiced the amount with a
                    payment number; when it is paid, the student's account changes.
                  </Typography>
                  <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
                    <TextField select size="small" label="Payer" value={payerType} sx={{ minWidth: 200 }}
                      onChange={(e) => { setPayerType(e.target.value as typeof payerType); setPayerId(''); }}>
                      <MenuItem value="SPONSOR">A sponsor</MenuItem>
                      <MenuItem value="CUSTOMER">Another payer (e.g. a parent)</MenuItem>
                    </TextField>
                    {payerType === 'SPONSOR' && (
                      <TextField select size="small" fullWidth label="Sponsor" value={payerId} onChange={(e) => setPayerId(Number(e.target.value))}>
                        {sponsors.data?.filter((x) => x.active).map((x) => <MenuItem key={x.id} value={x.id}>{x.name}</MenuItem>)}
                        {sponsors.data && !sponsors.data.some((x) => x.active) && <MenuItem disabled value="">No sponsors yet: add one under Finance › Sponsors</MenuItem>}
                      </TextField>
                    )}
                    {payerType === 'CUSTOMER' && (
                      <TextField select size="small" fullWidth label="Payer" value={payerId} onChange={(e) => setPayerId(Number(e.target.value))}
                        helperText="Payers are added under Collections › One-off charges › Customers">
                        {customers.data?.filter((x) => x.active).map((x) => <MenuItem key={x.id} value={x.id}>{x.name}{x.phone ? ` · ${x.phone}` : ''}</MenuItem>)}
                        {customers.data && !customers.data.some((x) => x.active) && <MenuItem disabled value="">No payers yet</MenuItem>}
                      </TextField>
                    )}
                  </Stack>
                </Box>
              )}
            </>
          )}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={() => save.mutate()} disabled={!o || (transfer ? !paymentId || !target : (!byScheme && !Number(amount)) || ((credit || fromInvoice) && !invoiceId))
          || (kind === 'SCHOLARSHIP' && !byScheme) || (kind === 'WRITE_OFF' && !o.canWriteOff) || reason.trim().length < 10 || !evidence.trim() || (needPayer && !payerId) || save.isPending}>Submit</Button></DialogActions>
    </Dialog>
  );
}

export function DecideDialog({ a, approve, onClose, onDone }: { a: Adjustment; approve: boolean; onClose: () => void; onDone: () => void }) {
  const [note, setNote] = useState('');
  const save = useMutation({ mutationFn: () => api(`/api/finance/adjustments/${a.id}/${approve ? 'approve' : 'reject'}`, { ...staff, method: 'POST', body: { note: note || undefined } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{approve ? 'Approve' : a.status === 'FEE_DUE' ? 'Withdraw' : 'Reject'} {KIND_NAME[a.kind].toLowerCase()} {a.adjustmentNo}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 1.5 }}>{a.studentName} ({a.registrationNo}) · {formatTzs(a.amount)}. {a.reason}</Typography>
        {approve && a.needsSecondLevel && a.status === 'PENDING' && <Alert severity="info" sx={{ mb: 1.5 }}>Above the threshold: after you, the Principal approves as well.</Alert>}
        {a.status === 'FEE_DUE' && <Alert severity="info" sx={{ mb: 1.5 }}>{a.feePaid
          ? 'The request is closed without being applied. What was paid for it stays paid: record a refund if it is to be returned.'
          : `It is not paid yet: invoice ${a.feeInvoiceNo} is cancelled and the request is not applied.`}</Alert>}
        <ErrorAlert error={save.error} />
        <TextField fullWidth multiline minRows={2} label={approve ? 'Note (optional)' : 'Reason for rejecting'} value={note} onChange={(e) => setNote(e.target.value)} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={approve ? 'primary' : 'error'} onClick={() => save.mutate()} disabled={(!approve && !note.trim()) || save.isPending}>{approve ? 'Approve' : a.status === 'FEE_DUE' ? 'Withdraw' : 'Reject'}</Button></DialogActions>
    </Dialog>
  );
}

export function PaidDialog({ a, onClose, onDone }: { a: Adjustment; onClose: () => void; onDone: () => void }) {
  const [ref, setRef] = useState('');
  const save = useMutation({ mutationFn: () => api(`/api/finance/adjustments/${a.id}/paid`, { ...staff, method: 'POST', body: { reference: ref.trim() } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Refund {a.documentNo} paid</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <TextField fullWidth size="small" sx={{ mt: 1 }} label="Payment reference" placeholder="e.g. cheque or transfer number" value={ref} onChange={(e) => setRef(e.target.value)} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={() => save.mutate()} disabled={!ref.trim() || save.isPending}>Save</Button></DialogActions>
    </Dialog>
  );
}
