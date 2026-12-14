import WrappingFilters from '../../components/FilterBar';
import ExpandLessIcon from '@mui/icons-material/KeyboardArrowUp';
import ExpandMoreIcon from '@mui/icons-material/KeyboardArrowDown';
import PictureAsPdfIcon from '@mui/icons-material/PictureAsPdfOutlined';
import TableViewIcon from '@mui/icons-material/TableViewOutlined';
import SearchIcon from '@mui/icons-material/Search';
import {
  Alert, Box, Button, Card, CardContent, Chip, Collapse, IconButton, InputAdornment, MenuItem, Stack, Table, TableCell,
  TableContainer, TableHead, TablePagination, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import type { AcademicYear, Programme } from '../../api/types';
import { ErrorAlert, Loading, snStart } from '../../components/common';

const staff = { realm: 'staff' as const };

/** b219: one student's fees and payments, as the list and the reports show them. */
export interface StudentAccountRow {
  studentId: number; registrationNo: string; name: string; sex: string; phone: string; programmeId: number; programmeCode: string;
  programmeName: string; ntaLevel: number | null; yearOfStudy: number; status: string; billed: number; paid: number; balance: number;
  credit: number; payments: number; lastPaidAt: string | null;
}
interface Totals { students: number; billed: number; paid: number; balance: number; credit: number; payments: number; fullyPaid: number; owing: number }
interface AccountsReport { scope: string; academicYear: string | null; totals: Totals; rows: StudentAccountRow[] }
interface PaymentLine {
  receiptNo: string; paidAt: string; amount: number; credit: number; method: string; reference: string; invoiceNo: string;
  invoiceDescription: string; academicYear: string | null; status: string; recordedBy: string | null;
}
interface InvoiceLine { invoiceNo: string; description: string; academicYear: string | null; issuedAt: string; total: number; paid: number; balance: number; status: string }
interface StudentStatement { student: StudentAccountRow; academicYear: string | null; invoices: InvoiceLine[]; payments: PaymentLine[]; period: string | null }

type Filters = { q: string; programmeId: string; ntaLevel: string; yearOfStudy: string; academicYearId: string; status: string; from: string; to: string };
const EMPTY: Filters = { q: '', programmeId: '', ntaLevel: '', yearOfStudy: '', academicYearId: '', status: 'CURRENT', from: '', to: '' };

function query(f: Record<string, string>, extra: Record<string, string> = {}) {
  const p = new URLSearchParams();
  Object.entries({ ...f, ...extra }).forEach(([k, v]) => { if (v) p.set(k, v); });
  return p.toString();
}

const cap = (s: string) => (s ? s.charAt(0) + s.slice(1).toLowerCase().replace(/_/g, ' ') : '');
const level = (r: StudentAccountRow) => `${r.ntaLevel ? `NTA ${r.ntaLevel} · ` : ''}Year ${r.yearOfStudy}`;

function useLists() {
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  return { programmes: programmes.data ?? [], years: years.data ?? [] };
}

/** The filters both tabs share: programme, NTA level, year of study, academic year and which students. */
function FilterBar({ f, set, search }: { f: Filters; set: (f: Filters) => void; search?: boolean }) {
  const { programmes, years } = useLists();
  const [text, setText] = useState(f.q);
  useEffect(() => { const t = setTimeout(() => { if (text !== f.q) set({ ...f, q: text }); }, 400); return () => clearTimeout(t); }, [text]); // eslint-disable-line react-hooks/exhaustive-deps
  const levels = useMemo(() => [...new Set(programmes.filter((p) => p.awardFamily === 'NTA').flatMap((p) => {
    const out: number[] = [];
    for (let l = Math.max(4, p.awardLevel - Math.floor(p.durationSemesters / 2) + 1); l <= p.awardLevel; l++) out.push(l);
    return out;
  }))].sort(), [programmes]);
  return (
    <WrappingFilters sx={{ mb: 2 }}>
      {search && (
        <TextField className="filter-search" fullWidth={false} size="small" label="Search" placeholder="Name, registration number or phone" value={text} onChange={(e) => setText(e.target.value)}
          sx={{ minWidth: 280, flex: 1 }} slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
      )}
      <TextField fullWidth={false} size="small" select label="Programme" value={f.programmeId} onChange={(e) => set({ ...f, programmeId: e.target.value })} className="filter-wide" sx={{ minWidth: 240 }}
        slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
        <MenuItem value="">All programmes</MenuItem>
        {programmes.map((p) => <MenuItem key={p.id} value={String(p.id)}>{p.code} · {p.name}</MenuItem>)}
      </TextField>
      <TextField fullWidth={false} size="small" select label="NTA level" value={f.ntaLevel} onChange={(e) => set({ ...f, ntaLevel: e.target.value })} sx={{ minWidth: 130 }}
        slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
        <MenuItem value="">All levels</MenuItem>
        {levels.map((l) => <MenuItem key={l} value={String(l)}>NTA Level {l}</MenuItem>)}
      </TextField>
      <TextField fullWidth={false} size="small" select label="Year of study" value={f.yearOfStudy} onChange={(e) => set({ ...f, yearOfStudy: e.target.value })} sx={{ minWidth: 130 }}
        slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
        <MenuItem value="">All years</MenuItem>
        {[1, 2, 3, 4].map((y) => <MenuItem key={y} value={String(y)}>Year {y}</MenuItem>)}
      </TextField>
      <TextField fullWidth={false} size="small" select label="Fees of" value={f.academicYearId} onChange={(e) => set({ ...f, academicYearId: e.target.value })} sx={{ minWidth: 150 }}
        slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
        <MenuItem value="">All academic years</MenuItem>
        {years.map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
      </TextField>
      <TextField fullWidth={false} size="small" select label="Students" value={f.status} onChange={(e) => set({ ...f, status: e.target.value })} sx={{ minWidth: 150 }}>
        <MenuItem value="CURRENT">Current students</MenuItem>
        <MenuItem value="ALL">Everyone</MenuItem>
        <MenuItem value="GRADUATED">Graduated</MenuItem>
        <MenuItem value="DISCONTINUED">Discontinued</MenuItem>
        <MenuItem value="WITHDRAWN">Withdrawn</MenuItem>
      </TextField>
      {/* b221: invoices issued and payments received between two days; empty means all dates */}
      <TextField fullWidth={false} size="small" type="date" label="From" value={f.from} onChange={(e) => set({ ...f, from: e.target.value })}
        sx={{ width: 160 }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: f.to || undefined } }} />
      <TextField fullWidth={false} size="small" type="date" label="To" value={f.to} onChange={(e) => set({ ...f, to: e.target.value })}
        sx={{ width: 160 }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: f.from || undefined } }} />
    </WrappingFilters>
  );
}

function Tiles({ t }: { t: Totals }) {
  const tile = (k: string, v: string, tone?: 'success.main' | 'warning.main') => (
    <Box key={k} sx={{ flex: '1 1 150px', p: 1.5, borderRadius: 2, border: 1, borderColor: 'divider' }}>
      <Typography variant="caption" color="text.secondary">{k}</Typography>
      <Typography variant="h6" sx={{ fontWeight: 700, color: tone }}>{v}</Typography>
    </Box>
  );
  return (
    <Stack direction="row" spacing={1.5} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
      {tile('Students', String(t.students))}
      {tile('Billed', formatTzs(t.billed))}
      {tile('Paid', formatTzs(t.paid), 'success.main')}
      {tile('Balance', formatTzs(t.balance), t.balance > 0 ? 'warning.main' : undefined)}
      {tile('Fully paid / owing', `${t.fullyPaid} / ${t.owing}`)}
    </Stack>
  );
}

function ExportButtons({ label, path, file }: { label: string; path: (fmt: 'pdf' | 'xlsx') => string; file: string }) {
  const [error, setError] = useState<unknown>(null);
  const go = (fmt: 'pdf' | 'xlsx') => { setError(null); download(path(fmt), 'staff', `${file}.${fmt}`).catch(setError); };
  return (
    <Stack direction="row" spacing={1} alignItems="center">
      <Typography variant="body2" color="text.secondary" sx={{ mr: 0.5 }}>{label}</Typography>
      <Button size="small" variant="outlined" startIcon={<PictureAsPdfIcon />} onClick={() => go('pdf')}>PDF</Button>
      <Button size="small" variant="outlined" startIcon={<TableViewIcon />} onClick={() => go('xlsx')}>Excel</Button>
      {error != null && <ErrorAlert error={error} />}
    </Stack>
  );
}

function StatementDownloads({ r, scope }: { r: StudentAccountRow; scope: string }) {
  const name = `fees-statement-${r.registrationNo.replace(/[^A-Za-z0-9-]/g, '-')}`;
  const q = scope ? `?${scope}` : '';
  return (
    <Stack direction="row" spacing={0.5} justifyContent="flex-end">
      <Tooltip title="Statement as PDF"><IconButton size="small" aria-label={`Statement of ${r.registrationNo} as PDF`}
        onClick={(e) => { e.stopPropagation(); download(`/api/finance/student-accounts/${r.studentId}/statement.pdf${q}`, 'staff', `${name}.pdf`); }}>
        <PictureAsPdfIcon fontSize="small" /></IconButton></Tooltip>
      <Tooltip title="Statement as Excel"><IconButton size="small" aria-label={`Statement of ${r.registrationNo} as Excel`}
        onClick={(e) => { e.stopPropagation(); download(`/api/finance/student-accounts/${r.studentId}/statement.xlsx${q}`, 'staff', `${name}.xlsx`); }}>
        <TableViewIcon fontSize="small" /></IconButton></Tooltip>
    </Stack>
  );
}

/** One student's payments and fees billed, under their row. */
function Details({ r, scope }: { r: StudentAccountRow; scope: string }) {
  const d = useQuery({ queryKey: ['finance', 'student-account', r.studentId, scope],
    queryFn: () => api<StudentStatement>(`/api/finance/student-accounts/${r.studentId}${scope ? `?${scope}` : ''}`, staff) });
  if (d.isLoading) return <Loading />;
  if (d.error) return <ErrorAlert error={d.error} />;
  const s = d.data!;
  return (
    <Box sx={{ py: 1.5, px: { xs: 0, md: 2 } }}>
      <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Payments</Typography>
      {s.payments.length === 0 ? <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>No payments recorded.</Typography> : (
        <Table size="small" sx={{ mb: 2 }}>
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Receipt</TableCell><TableCell>Method</TableCell><TableCell>Reference</TableCell>
            <TableCell>For</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
          <TableBody>
            {s.payments.map((p) => (
              <TableRow key={p.receiptNo + p.paidAt} sx={p.status === 'REVERSED' ? { '& td': { color: 'text.disabled' } } : undefined}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(p.paidAt)}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.receiptNo}</TableCell>
                <TableCell>{p.method}</TableCell>
                <TableCell>{p.reference}</TableCell>
                <TableCell>{p.invoiceNo}{p.status === 'REVERSED' && ' (reversed)'}<Typography variant="caption" display="block" color="text.secondary">{p.invoiceDescription}</Typography></TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(p.amount)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Fees billed</Typography>
      <Table size="small">
        <TableHead><TableRow><TableCell>Invoice</TableCell><TableCell>Description</TableCell><TableCell>Year</TableCell><TableCell align="right">Amount</TableCell>
          <TableCell align="right">Paid</TableCell><TableCell align="right">Balance</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {s.invoices.map((i) => (
            <TableRow key={i.invoiceNo}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{i.invoiceNo}</TableCell>
              <TableCell>{i.description}</TableCell>
              <TableCell>{i.academicYear ?? '—'}</TableCell>
              <TableCell align="right">{formatTzs(i.total)}</TableCell>
              <TableCell align="right">{formatTzs(i.paid)}</TableCell>
              <TableCell align="right" sx={{ color: i.balance > 0 ? 'warning.main' : undefined, fontWeight: i.balance > 0 ? 600 : undefined }}>{formatTzs(i.balance)}</TableCell>
              <TableCell>{cap(i.status)}</TableCell>
            </TableRow>
          ))}
          {s.invoices.length === 0 && <TableRow><TableCell colSpan={7} sx={{ color: 'text.secondary' }}>No fees billed.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </Box>
  );
}

function AccountsTable({ rows, scope, expandable }: { rows: StudentAccountRow[]; scope: string; expandable: boolean }) {
  const [open, setOpen] = useState<number | null>(null);
  const [page, setPage] = useState(0);
  const [per, setPer] = useState(25);
  useEffect(() => setPage(0), [rows]);
  const shown = rows.slice(page * per, page * per + per);
  return (
    <>
      <TableContainer>
        <Table style={snStart(page * per)} size="small">
          <TableHead>
            <TableRow>
              {expandable && <TableCell sx={{ width: 40 }} />}
              <TableCell>Student</TableCell><TableCell>Programme</TableCell><TableCell>Level</TableCell>
              <TableCell align="right">Billed</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Balance</TableCell>
              <TableCell align="right">Payments</TableCell><TableCell>Last payment</TableCell><TableCell align="right">Statement</TableCell>
            </TableRow>
          </TableHead>
          <TableBody paged={false}>
            {shown.map((r) => (
              <FragmentRow key={r.studentId} r={r} scope={scope} expandable={expandable} open={open === r.studentId}
                toggle={() => setOpen(open === r.studentId ? null : r.studentId)} />
            ))}
            {rows.length === 0 && <TableRow><TableCell colSpan={10} sx={{ color: 'text.secondary', py: 3, textAlign: 'center' }}>No students match.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </TableContainer>
      {rows.length > 25 && (
        <TablePagination component="div" count={rows.length} page={page} onPageChange={(_, p) => setPage(p)} rowsPerPage={per}
          onRowsPerPageChange={(e) => { setPer(Number(e.target.value)); setPage(0); }} rowsPerPageOptions={[25, 50, 100]} />
      )}
    </>
  );
}

function FragmentRow({ r, scope, expandable, open, toggle }: { r: StudentAccountRow; scope: string; expandable: boolean; open: boolean; toggle: () => void }) {
  return (
    <>
      <TableRow hover onClick={expandable ? toggle : undefined} sx={{ cursor: expandable ? 'pointer' : undefined, '& > td': { borderBottom: open ? 'none' : undefined } }}>
        {expandable && <TableCell><IconButton size="small" aria-label={open ? 'Hide payments' : 'Show payments'}>{open ? <ExpandLessIcon /> : <ExpandMoreIcon />}</IconButton></TableCell>}
        <TableCell>
          <Typography variant="body2" sx={{ fontWeight: 600 }}>{r.name}</Typography>
          <Typography variant="caption" color="text.secondary">{r.registrationNo} · {r.phone}{r.status !== 'ACTIVE' ? ` · ${cap(r.status)}` : ''}</Typography>
        </TableCell>
        <TableCell><Tooltip title={r.programmeName}><span>{r.programmeCode}</span></Tooltip></TableCell>
        <TableCell sx={{ whiteSpace: 'nowrap' }}>{level(r)}</TableCell>
        <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(r.billed)}</TableCell>
        <TableCell align="right" sx={{ whiteSpace: 'nowrap', color: 'success.main' }}>{formatTzs(r.paid)}</TableCell>
        <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
          {r.balance > 0 ? <Chip size="small" color="warning" variant="outlined" label={formatTzs(r.balance)} />
            : r.billed > 0 ? <Chip size="small" color="success" variant="outlined" label="Paid" /> : '—'}
        </TableCell>
        <TableCell align="right">{r.payments}</TableCell>
        <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.lastPaidAt ? formatDate(r.lastPaidAt) : '—'}</TableCell>
        <TableCell align="right"><StatementDownloads r={r} scope={scope} /></TableCell>
      </TableRow>
      {expandable && (
        <TableRow>
          <TableCell colSpan={10} sx={{ py: 0, bgcolor: open ? 'action.hover' : undefined }}>
            <Collapse in={open} unmountOnExit><Details r={r} scope={scope} /></Collapse>
          </TableCell>
        </TableRow>
      )}
    </>
  );
}

function useAccounts(f: Filters, enabled = true) {
  return useQuery({ queryKey: ['finance', 'student-accounts', f], enabled,
    queryFn: () => api<AccountsReport>(`/api/finance/student-accounts?${query(f)}`, staff) });
}

/** 1. Payment history: find a student (or list a programme / level), open their payments, print their statement. */
export function PaymentHistoryTab() {
  const [f, setF] = useState<Filters>(EMPTY);
  const r = useAccounts(f);
  return (
    <Card><CardContent>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Every payment a student has made: search by name, registration number or phone, or list a programme or level. Open a student to see
        each payment with its receipt, method and reference; download their statement, or the list, as PDF or Excel with the college letterhead.
      </Typography>
      <FilterBar f={f} set={setF} search />
      {r.isLoading && <Loading />}
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" alignItems={{ md: 'center' }} spacing={1} sx={{ mb: 1 }}>
            <Typography variant="body2" color="text.secondary">{r.data.totals.students} student{r.data.totals.students === 1 ? '' : 's'} · {r.data.scope}</Typography>
            <ExportButtons label="This list:" file="student-payment-history"
              path={(fmt) => `/api/finance/student-accounts/report.${fmt}?${query(f, { title: 'Student payment history' })}`} />
          </Stack>
          <AccountsTable rows={r.data.rows} scope={query({ academicYearId: f.academicYearId, from: f.from, to: f.to })} expandable />
        </>
      )}
    </CardContent></Card>
  );
}

/** 2. Programme / level reports: the summary with totals, and every student's own statement. */
export function ProgrammeReportsTab() {
  const [f, setF] = useState<Filters>(EMPTY);
  const chosen = !!(f.programmeId || f.ntaLevel || f.yearOfStudy);
  const r = useAccounts(f, chosen);
  return (
    <Card><CardContent>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Fees and payments of a programme or a level: the summary with totals, and each student's own statement (a page each in the PDF, a
        sheet each in Excel), all under the college letterhead.
      </Typography>
      <FilterBar f={f} set={setF} />
      {!chosen && <Alert severity="info">Choose a programme, an NTA level or a year of study.</Alert>}
      {chosen && r.isLoading && <Loading />}
      <ErrorAlert error={r.error} />
      {chosen && r.data && (
        <>
          <Typography variant="subtitle1" sx={{ fontWeight: 700, mb: 1 }}>{r.data.scope}</Typography>
          <Tiles t={r.data.totals} />
          <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} sx={{ mb: 2 }}>
            <ExportButtons label="Summary report:" file="finance-report"
              path={(fmt) => `/api/finance/student-accounts/report.${fmt}?${query({ ...f, q: '' }, { title: 'Fees and payments report' })}`} />
            <ExportButtons label="Individual statements:" file="fees-statements"
              path={(fmt) => `/api/finance/student-accounts/statements.${fmt}?${query({ ...f, q: '' })}`} />
          </Stack>
          <AccountsTable rows={r.data.rows} scope={query({ academicYearId: f.academicYearId, from: f.from, to: f.to })} expandable={false} />
        </>
      )}
    </CardContent></Card>
  );
}
