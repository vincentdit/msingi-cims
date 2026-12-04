import EditIcon from '@mui/icons-material/Edit';
import {
  Alert, Box, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDate } from '../../api/client';
import type { AdmissionWindow, Institution, JoiningInstructions } from '../../api/types';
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

/** Joining instructions printed with every admission letter of the window (FR-ADM-13). */
export default function JoiningInstructionsCard({ win, canEdit }: { win: AdmissionWindow; canEdit: boolean }) {
  const gepg = useGepg();
  const inst = useInstitution();
  const qc = useQueryClient();
  const docTypes = useQuery({ queryKey: ['staff', 'doc-types', win.id], queryFn: () => api<DocType[]>(`/api/admission/windows/${win.id}/document-types`, { realm: 'staff' }) });
  const suggest = () => suggestions(win, inst, gepg, docTypes.data ?? []);
  const j = win.joiningInstructions;
  const [form, setForm] = useState<Form | null>(null);
  const save = useMutation({
    mutationFn: (f: Form) => api<JoiningInstructions>(`/api/admission/windows/${win.id}/joining-instructions`, {
      method: 'PUT', realm: 'staff', body: {
        reportingDate: f.reportingDate, reportingTime: f.reportingTime || null, reportingVenue: f.reportingVenue,
        registrationDeadline: f.registrationDeadline || null, documentsToBring: fromLines(f.documentsToBring),
        itemsToBring: fromLines(f.itemsToBring), feesNote: f.feesNote || null, notes: fromLines(f.notes),
        // letters are signed by the Principal recorded on the Institution page
        signatoryName: null, signatoryTitle: null,
      },
    }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff'] }); },
  });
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
              <Grid size={{ xs: 12, sm: 4 }}><TextField label="Reporting date" type="date" fullWidth required value={form.reportingDate} onChange={set('reportingDate')} slotProps={{ inputLabel: { shrink: true } }} /></Grid>
              <Grid size={{ xs: 12, sm: 3 }}><TextField label="Time (HH:mm)" fullWidth value={form.reportingTime} onChange={set('reportingTime')} /></Grid>
              <Grid size={{ xs: 12, sm: 5 }}><TextField label="Register by" type="date" fullWidth value={form.registrationDeadline} onChange={set('registrationDeadline')} slotProps={{ inputLabel: { shrink: true } }} /></Grid>
              <Grid size={12}><TextField label="Reporting venue" fullWidth required value={form.reportingVenue} onChange={set('reportingVenue')} /></Grid>
              <Grid size={{ xs: 12, md: 6 }}><TextField label="Documents to bring (one per line)" fullWidth multiline minRows={4} value={form.documentsToBring} onChange={set('documentsToBring')} /></Grid>
              <Grid size={{ xs: 12, md: 6 }}><TextField label="Items to bring (one per line)" fullWidth multiline minRows={4} value={form.itemsToBring} onChange={set('itemsToBring')} /></Grid>
              <Grid size={12}><TextField label="Fees" fullWidth multiline minRows={2} value={form.feesNote} onChange={set('feesNote')} helperText={gepg ? 'Amounts and how to pay. Fees are always paid through a GePG control number.' : 'Amounts and how to pay. Fees are paid into the college’s own mobile money and bank accounts with a payment reference.'} /></Grid>
              <Grid size={12}><TextField label="Other information (one per line)" fullWidth multiline minRows={2} value={form.notes} onChange={set('notes')} /></Grid>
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
