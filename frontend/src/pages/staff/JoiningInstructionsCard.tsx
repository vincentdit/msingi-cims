import AddIcon from '@mui/icons-material/Add';
import CloseIcon from '@mui/icons-material/Close';
import EditIcon from '@mui/icons-material/Edit';
import {
  Alert, Box, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Stack, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { api, formatDate } from '../../api/client';
import type { AdmissionWindow, Almanac, Institution, JoiningInstructions } from '../../api/types';
import { datesFromAlmanac } from './joiningDates';
import { ErrorAlert } from '../../components/common';
import { useGepg } from '../../components/HowToPay';
import { useInstitution } from '../../components/InstitutionContext';

const toLines = (a?: string[]) => (a ?? []).join('\n');
const fromLines = (s: string) => s.split('\n').map((l) => l.trim()).filter(Boolean);

type Form = {
  reportingDate: string; reportingTime: string; reportingVenue: string; registrationDeadline: string;
  documentsToBring: string; itemsToBring: string; feesNote: string; notes: string; signatoryName: string; signatoryTitle: string;
};

const toForm = (j?: JoiningInstructions): Form => ({
  reportingDate: j?.reportingDate ?? '', reportingTime: j?.reportingTime ?? '08:00', reportingVenue: j?.reportingVenue ?? '',
  registrationDeadline: j?.registrationDeadline ?? '', documentsToBring: toLines(j?.documentsToBring), itemsToBring: toLines(j?.itemsToBring),
  feesNote: j?.feesNote ?? '', notes: toLines(j?.notes), signatoryName: j?.signatoryName ?? '', signatoryTitle: j?.signatoryTitle ?? 'Principal',
});

// b182: what CIMS already knows, offered as a starting text the office edits (lines can be removed or added)
const DOCUMENTS = [
  'This admission letter, printed',
  'Original Certificate of Secondary Education (CSEE) certificate or result slip, and two copies',
  'Original Advanced Certificate (ACSEE) or NTA/NVA certificates and transcripts, where you were admitted on them, and two copies',
  'Original birth certificate and two copies',
  'National ID (NIDA) card or NIDA number',
  'Four recent passport-size photographs',
  'Medical examination form, filled in and signed by a registered medical officer',
  'Receipts or payment references of the fees paid',
  'Health insurance card (NHIF or another scheme), if you have one',
];
const ITEMS = [
  'Stationery: exercise books, pens and a scientific calculator',
  'Decent clothing according to the college dress code, and sportswear',
  'A white laboratory coat (health and laboratory programmes)',
  'For students in the hostel: bedsheets, a blanket, a mosquito net, a bucket, a plate, a cup and a spoon, and toiletries',
];
const KNOWN_DOCS = ['birth', 'csee', 'form four', 'photo', 'national id', 'nida', 'medical', 'acsee', 'admission letter'];

interface DocType { name: string; required: boolean }

function suggestions(win: AdmissionWindow, inst: Institution, gepg: boolean, docTypes: DocType[]): Partial<Form> {
  const extraDocs = docTypes.filter((t) => !KNOWN_DOCS.some((k) => t.name.toLowerCase().includes(k))).map((t) => `Original ${t.name} and a copy`);
  const channels = (inst.payment?.channels ?? []).filter((c) => c.active).sort((a, b) => a.sortOrder - b.sortOrder);
  const fees = gepg
    ? ['The fees for your programme are shown on your invoice in your applicant account (Fees).',
      'Pay only with the GePG control number on the invoice, at a bank or by mobile money. Do not pay money to any individual.']
    : ['The fees for your programme are shown on your invoice in your applicant account (Fees).',
      channels.length ? 'Pay into the college accounts below, quoting your payment reference:' : 'Pay into the college accounts shown on the invoice, quoting your payment reference.',
      ...channels.map((c) => `${c.label}: ${c.accountName}, ${c.accountNumber}${c.branch ? ` (${c.branch})` : ''}`),
      'Do not pay money to any individual or into any other account.'];
  const contact = [inst.contactPhone, inst.contactEmail].filter(Boolean).join(' or ');
  return {
    reportingVenue: `Admissions Office, ${inst.name}`,
    documentsToBring: [...DOCUMENTS, ...extraDocs].join('\n'),
    itemsToBring: ITEMS.join('\n'),
    feesNote: fees.join('\n'),
    notes: [
      `Report in person on the reporting date for the ${win.academicYear} ${win.intake} intake. A student who does not register within the registration period without written permission may lose the place.`,
      'Registration is completed only after your original certificates have been checked and the required fees paid.',
      'Hostel places are limited and are given in the order students report and pay.',
      'Every student must have health insurance (NHIF or another approved scheme) while studying.',
      ...(contact ? [`For any question, contact the Admissions Office on ${contact}.`] : []),
    ].join('\n'),
  };
}

/** Fills only the fields that are still empty, so nothing the office wrote is lost. */
function fillEmpty(f: Form, s: Partial<Form>): Form {
  const out = { ...f };
  (Object.keys(s) as (keyof Form)[]).forEach((k) => { if (!out[k].trim()) out[k] = s[k] ?? ''; });
  return out;
}

/** Under a date: whether it is the almanac's, or changed from it. */
function almanacNote(value: string, predicted?: string): string | undefined {
  if (!predicted) return undefined;
  return value === predicted ? 'From the almanac' : `Almanac: ${formatDate(predicted)}`;
}

/**
 * b183: a list edited one bullet at a time (the letter prints each as a bullet). Enter adds the next bullet; the cross removes one.
 * The value stays one item per line, as before.
 */
function BulletList({ label, value, onChange, addLabel }: { label: string; value: string; onChange: (v: string) => void; addLabel: string }) {
  const items = value === '' ? [] : value.split('\n');
  const [focus, setFocus] = useState<number | null>(null);
  const refs = useRef<(HTMLTextAreaElement | HTMLInputElement | null)[]>([]);
  useEffect(() => { if (focus !== null) { refs.current[focus]?.focus(); setFocus(null); } }, [focus]);
  const put = (next: string[]) => onChange(next.join('\n'));
  const add = (at: number) => { const next = [...items]; next.splice(at, 0, ''); put(next); setFocus(at); };
  return (
    <Box>
      <Typography variant="subtitle2" sx={{ mb: 0.5 }}>{label}</Typography>
      <Stack spacing={0.75}>
        {items.map((it, i) => (
          <Stack key={i} direction="row" spacing={1} alignItems="flex-start">
            <Typography component="span" sx={{ pt: 0.9, color: 'text.secondary', fontSize: 18, lineHeight: 1 }} aria-hidden>•</Typography>
            <TextField size="small" fullWidth multiline value={it} inputRef={(el) => { refs.current[i] = el; }}
              onChange={(e) => { const next = [...items]; next[i] = e.target.value.replace(/\n/g, ' '); put(next); }}
              onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); add(i + 1); } }}
              slotProps={{ htmlInput: { 'aria-label': `${label} ${i + 1}` } }} />
            <IconButton size="small" aria-label="Remove" sx={{ mt: 0.25 }} onClick={() => put(items.filter((_, k) => k !== i))}><CloseIcon fontSize="small" /></IconButton>
          </Stack>
        ))}
      </Stack>
      <Button size="small" startIcon={<AddIcon />} sx={{ mt: 0.5 }} onClick={() => add(items.length)}>{addLabel}</Button>
    </Box>
  );
}

/** Joining instructions printed with every admission letter of the window (FR-ADM-13). */
export default function JoiningInstructionsCard({ win, canEdit }: { win: AdmissionWindow; canEdit: boolean }) {
  const gepg = useGepg();
  const inst = useInstitution();
  const qc = useQueryClient();
  const docTypes = useQuery({ queryKey: ['staff', 'doc-types', win.id], queryFn: () => api<DocType[]>(`/api/admission/windows/${win.id}/document-types`, { realm: 'staff' }) });
  // b369: the dates suggested from the almanac of the window's academic year
  const almanac = useQuery({ queryKey: ['staff', 'almanac', win.academicYearId], enabled: canEdit, retry: false,
    queryFn: () => api<Almanac>(`/api/academic/almanac?academicYearId=${win.academicYearId}`, { realm: 'staff' }) });
  const fromAlmanac = datesFromAlmanac(almanac.data, win.intake);
  const suggest = (): Partial<Form> => ({
    ...suggestions(win, inst, gepg, docTypes.data ?? []),
    ...(fromAlmanac.reportingDate ? { reportingDate: fromAlmanac.reportingDate } : {}),
    ...(fromAlmanac.registrationDeadline ? { registrationDeadline: fromAlmanac.registrationDeadline } : {}),
  });
  const j = win.joiningInstructions;
  const [form, setForm] = useState<Form | null>(null);
  const save = useMutation({
    mutationFn: (f: Form) => api<JoiningInstructions>(`/api/admission/windows/${win.id}/joining-instructions`, {
      method: 'PUT', realm: 'staff', body: {
        reportingDate: f.reportingDate, reportingTime: f.reportingTime || null, reportingVenue: f.reportingVenue,
        registrationDeadline: f.registrationDeadline || null, documentsToBring: fromLines(f.documentsToBring),
        itemsToBring: fromLines(f.itemsToBring), feesNote: fromLines(f.feesNote).join('\n') || null, notes: fromLines(f.notes),
        // letters are signed by the Principal recorded on the Institution page
        signatoryName: null, signatoryTitle: null,
      },
    }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff'] }); },
  });
  // the almanac read after the dialog opened: its dates go into the dates still empty
  useEffect(() => {
    if (!fromAlmanac.reportingDate) return;
    setForm((f) => f && (!f.reportingDate || !f.registrationDeadline) ? {
      ...f, reportingDate: f.reportingDate || fromAlmanac.reportingDate!, registrationDeadline: f.registrationDeadline || (fromAlmanac.registrationDeadline ?? ''),
    } : f);
  }, [almanac.data]); // eslint-disable-line react-hooks/exhaustive-deps
  const set = (k: keyof Form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm((f) => f && { ...f, [k]: e.target.value });
  const valid = form && form.reportingDate && form.reportingVenue.trim();

  return (
    <Card sx={{ height: '100%' }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={2} sx={{ mb: 1 }}>
          <Box>
            <Typography variant="h6">Joining instructions</Typography>
            <Typography variant="body2" color="text.secondary">Printed with every admission letter of this window. Letters already issued keep the instructions they were issued with.</Typography>
          </Box>
          {canEdit && <Button startIcon={<EditIcon />} onClick={() => setForm(j ? toForm(j) : fillEmpty(toForm(), suggest()))}>{j ? 'Edit' : 'Set up'}</Button>}
        </Stack>
        {!j && <Alert severity="warning">Not set yet — admission letters cannot be issued until the reporting date and venue are set.</Alert>}
        {j && (
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, sm: 4 }}>
              <Typography variant="body2" color="text.secondary">Reporting</Typography>
              <Typography>{formatDate(j.reportingDate)}{j.reportingTime ? ` at ${j.reportingTime}` : ''}</Typography>
              <Typography>{j.reportingVenue}</Typography>
              {j.registrationDeadline && <Typography variant="body2" color="text.secondary">Register by {formatDate(j.registrationDeadline)}</Typography>}
            </Grid>
            <Grid size={{ xs: 12, sm: 4 }}>
              <Typography variant="body2" color="text.secondary">To bring</Typography>
              <Typography>{j.documentsToBring.length} document(s), {j.itemsToBring.length} item(s)</Typography>
              {j.feesNote && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Fees note included</Typography>}
            </Grid>
            <Grid size={{ xs: 12, sm: 4 }}>
              <Typography variant="body2" color="text.secondary">Signed by</Typography>
              <Typography>The Principal</Typography>
              <Typography variant="body2" color="text.secondary">Name, signature and stamp are set on the Institution page.</Typography>
            </Grid>
          </Grid>
        )}
      </CardContent>

      <Dialog open={!!form} onClose={() => setForm(null)} maxWidth="md" fullWidth>
        <DialogTitle>Joining instructions</DialogTitle>
        {form && (
          <DialogContent>
            <Grid container spacing={2} sx={{ mt: 0.5 }}>
              <Grid size={{ xs: 12, sm: 4 }}><TextField label="Reporting date" type="date" fullWidth required value={form.reportingDate} onChange={set('reportingDate')} slotProps={{ inputLabel: { shrink: true } }}
                helperText={almanacNote(form.reportingDate, fromAlmanac.reportingDate)} /></Grid>
              <Grid size={{ xs: 12, sm: 3 }}><TextField label="Time (HH:mm)" fullWidth value={form.reportingTime} onChange={set('reportingTime')} /></Grid>
              <Grid size={{ xs: 12, sm: 5 }}><TextField label="Register by" type="date" fullWidth value={form.registrationDeadline} onChange={set('registrationDeadline')} slotProps={{ inputLabel: { shrink: true } }}
                helperText={almanacNote(form.registrationDeadline, fromAlmanac.registrationDeadline)} /></Grid>
              <Grid size={12}>
                {fromAlmanac.source
                  ? <Alert severity="info" action={(form.reportingDate !== fromAlmanac.reportingDate || (!!fromAlmanac.registrationDeadline && form.registrationDeadline !== fromAlmanac.registrationDeadline)) ? (
                      <Button color="inherit" size="small" onClick={() => setForm((f) => f && { ...f, reportingDate: fromAlmanac.reportingDate ?? f.reportingDate, registrationDeadline: fromAlmanac.registrationDeadline ?? f.registrationDeadline })}>Use the almanac&apos;s dates</Button>
                    ) : undefined}>
                      Dates from {fromAlmanac.source}: reporting {formatDate(fromAlmanac.reportingDate)}{fromAlmanac.registrationDeadline ? `, register by ${formatDate(fromAlmanac.registrationDeadline)}` : ''}. Change them here if this intake differs.
                    </Alert>
                  : !almanac.isLoading && <Alert severity="warning">The {win.academicYear} almanac has no semester dates yet, so the dates cannot be suggested. Set the semesters&apos; registration dates under Academic calendar, or type the dates here.</Alert>}
              </Grid>
              <Grid size={12}><TextField label="Reporting venue" fullWidth required value={form.reportingVenue} onChange={set('reportingVenue')} /></Grid>
              <Grid size={{ xs: 12, md: 6 }}><BulletList label="Documents to bring" addLabel="Add a document" value={form.documentsToBring} onChange={(v) => setForm((f) => f && { ...f, documentsToBring: v })} /></Grid>
              <Grid size={{ xs: 12, md: 6 }}><BulletList label="Items to bring" addLabel="Add an item" value={form.itemsToBring} onChange={(v) => setForm((f) => f && { ...f, itemsToBring: v })} /></Grid>
              <Grid size={12}><BulletList label="Fees" addLabel="Add a line" value={form.feesNote} onChange={(v) => setForm((f) => f && { ...f, feesNote: v })} />
                <Typography variant="caption" color="text.secondary">{gepg ? 'Amounts and how to pay. Fees are always paid through a GePG control number.' : 'Amounts and how to pay. Fees are paid into the college’s own mobile money and bank accounts with a payment reference.'}</Typography></Grid>
              <Grid size={12}><BulletList label="Other information" addLabel="Add a line" value={form.notes} onChange={(v) => setForm((f) => f && { ...f, notes: v })} /></Grid>
              {!j && <Grid size={12}><Alert severity="success">Filled in with what CIMS knows about the college, this window and its payment accounts. Change, remove or add lines as needed, and set the reporting date.</Alert></Grid>}
              <Grid size={12}><Alert severity="info">Letters are signed by the Principal, with the signature and stamp set on the Institution page.</Alert></Grid>
            </Grid>
            <Box sx={{ mt: 2 }}><ErrorAlert error={save.error} /></Box>
          </DialogContent>
        )}
        <DialogActions>
          <Button sx={{ mr: 'auto' }} onClick={() => form && setForm(fillEmpty(form, suggest()))}>Fill empty fields with suggestions</Button>
          <Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!valid || save.isPending} onClick={() => form && save.mutate(form)}>Save</Button>
        </DialogActions>
      </Dialog>
    </Card>
  );
}
