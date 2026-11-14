import AssignmentIndIcon from '@mui/icons-material/AssignmentInd';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime, type Realm } from '../api/client';
import { ErrorAlert } from './common';

/** The particulars NACTVET needs to register an approved applicant (b104), as the API gives them. */
export interface NactvetParticulars {
  dateOfBirth?: string; impairment?: string; gender?: string; email?: string; mobile?: string; nationality?: string;
  nextOfKinName?: string; nextOfKinAddress?: string; nextOfKinEmail?: string; nextOfKinPhone?: string; nextOfKinRelationship?: string;
  nextOfKinRegion?: string;
}
export interface NactvetBiodata {
  verifiedId: number; fullName: string; indexNumber?: string; verificationId?: string; programme?: string; academicYear: string; intake: string;
  registered: boolean; nactvetRegNo?: string; particulars: NactvetParticulars; missing: string[]; givenBy?: string; givenByName?: string;
  updatedAt?: string; sentAt?: string; askedAt?: string;
}

const IMPAIRMENTS = ['None', 'Cognitive Impairments', 'Language Impairments', 'Physical Impairments', 'Sensory Impairments',
  'Specific Learning Difficulties', 'Speech Impairments'];
const RELATIONSHIPS = ['Father', 'Mother', 'Guardian', 'Brother', 'Sister', 'Uncle', 'Aunt', 'Spouse', 'Grandparent', 'Other'];
export const REGIONS = ['Arusha', 'Dar es Salaam', 'Dodoma', 'Geita', 'Iringa', 'Kagera', 'Katavi', 'Kigoma', 'Kilimanjaro', 'Lindi', 'Manyara',
  'Mara', 'Mbeya', 'Morogoro', 'Mtwara', 'Mwanza', 'Njombe', 'Pemba North', 'Pemba South', 'Pwani', 'Rukwa', 'Ruvuma', 'Shinyanga', 'Simiyu',
  'Singida', 'Songwe', 'Tabora', 'Tanga', 'Unguja North', 'Unguja South', 'Unguja Urban West'];
const intakeName = (i: string) => (i === 'SEPT' ? 'September' : i === 'MARCH' ? 'March' : i);

/** The form for one applicant's particulars: what CIMS will send, with the fields NACTVET still needs marked. */
export function NactvetDetailsForm({ details, path, realm, onSaved, onCancel }: {
  details: NactvetBiodata; path: string; realm: Realm; onSaved?: (d: NactvetBiodata) => void; onCancel?: () => void;
}) {
  const [f, setF] = useState<NactvetParticulars>(details.particulars);
  useEffect(() => setF(details.particulars), [details]);
  const set = (k: keyof NactvetParticulars) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const save = useMutation({
    mutationFn: () => api<NactvetBiodata>(path, { realm, method: 'PUT', body: f }),
    onSuccess: (d) => onSaved?.(d),
  });
  const need = (label: string) => details.missing.includes(label);
  const field = (label: string, k: keyof NactvetParticulars, extra: Record<string, unknown> = {}) => (
    <TextField fullWidth size="small" label={label} value={f[k] ?? ''} onChange={set(k)} error={need(label) && !f[k]}
      helperText={need(label) && !f[k] ? 'NACTVET needs this' : undefined} {...extra} />
  );
  return (
    <Box>
      {details.missing.length > 0 && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          NACTVET needs these before it can register {details.fullName.split(' ')[0] || 'the applicant'}:{' '}
          <strong>{details.missing.join(', ')}</strong>.
        </Alert>
      )}
      <Grid container spacing={1.5}>
        <Grid size={{ xs: 12, sm: 4 }}>{field('Date of birth', 'dateOfBirth', { type: 'date', slotProps: { inputLabel: { shrink: true } } })}</Grid>
        <Grid size={{ xs: 6, sm: 4 }}>
          <TextField select fullWidth size="small" label="Sex" value={f.gender ?? ''} onChange={set('gender')} error={need('Sex') && !f.gender}>
            <MenuItem value="Female">Female</MenuItem><MenuItem value="Male">Male</MenuItem>
          </TextField>
        </Grid>
        <Grid size={{ xs: 6, sm: 4 }}>
          <TextField select fullWidth size="small" label="Impairment" value={f.impairment ?? 'None'} onChange={set('impairment')}>
            {IMPAIRMENTS.map((i) => <MenuItem key={i} value={i}>{i}</MenuItem>)}
          </TextField>
        </Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field('Email', 'email', { type: 'email' })}</Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field('Mobile number', 'mobile', { placeholder: '0712345678' })}</Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field('Nationality', 'nationality')}</Grid>
        <Grid size={12}><Typography variant="subtitle2" sx={{ mt: 1 }}>Next of kin</Typography></Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field("Next of kin's name", 'nextOfKinName')}</Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field("Next of kin's phone", 'nextOfKinPhone', { placeholder: '0712345678' })}</Grid>
        <Grid size={{ xs: 6, sm: 6 }}>
          <TextField select fullWidth size="small" label="Next of kin's relationship" value={f.nextOfKinRelationship ?? ''} onChange={set('nextOfKinRelationship')}
            error={need("Next of kin's relationship") && !f.nextOfKinRelationship}>
            {[...new Set([...(f.nextOfKinRelationship ? [f.nextOfKinRelationship] : []), ...RELATIONSHIPS])].map((r) => <MenuItem key={r} value={r}>{r}</MenuItem>)}
          </TextField>
        </Grid>
        <Grid size={{ xs: 6, sm: 6 }}>
          <TextField select fullWidth size="small" label="Next of kin's region" value={f.nextOfKinRegion ?? ''} onChange={set('nextOfKinRegion')}
            error={need("Next of kin's region") && !f.nextOfKinRegion}>
            {[...new Set([...(f.nextOfKinRegion ? [f.nextOfKinRegion] : []), ...REGIONS])].map((r) => <MenuItem key={r} value={r}>{r}</MenuItem>)}
          </TextField>
        </Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field("Next of kin's address", 'nextOfKinAddress')}</Grid>
        <Grid size={{ xs: 12, sm: 6 }}>{field("Next of kin's email", 'nextOfKinEmail', { type: 'email' })}</Grid>
      </Grid>
      <ErrorAlert error={save.error} />
      <Stack direction="row" spacing={1} justifyContent="flex-end" sx={{ mt: 2 }}>
        {onCancel && <Button onClick={onCancel}>Cancel</Button>}
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </Stack>
    </Box>
  );
}

/** The office's dialog for one applicant's particulars. */
export function NactvetDetailsDialog({ id, open, onClose, canEdit }: { id: number | null; open: boolean; onClose: () => void; canEdit: boolean }) {
  const qc = useQueryClient();
  const d = useQuery({
    queryKey: ['staff', 'nactvet-verified', 'biodata', id], enabled: open && id != null,
    queryFn: () => api<NactvetBiodata>(`/api/admission/nactvet-verified/${id}/biodata`, { realm: 'staff' }),
  });
  const [saved, setSaved] = useState(false);
  useEffect(() => { if (!open) setSaved(false); }, [open]);
  const b = d.data;
  return (
    <Dialog open={open} onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Particulars for NACTVET</DialogTitle>
      <DialogContent>
        <ErrorAlert error={d.error} />
        {b && (
          <>
            <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" alignItems="center" sx={{ mb: 2 }}>
              <Typography variant="subtitle1" fontWeight={600}>{b.fullName}</Typography>
              {b.indexNumber && <Chip size="small" variant="outlined" label={b.indexNumber} />}
              {b.verificationId && <Chip size="small" variant="outlined" label={`SVID ${b.verificationId}`} />}
              <Chip size="small" variant="outlined" label={`${b.academicYear} ${intakeName(b.intake)}`} />
              {b.programme && <Typography variant="body2" color="text.secondary">{b.programme}</Typography>}
            </Stack>
            {b.registered ? (
              <Alert severity="success">NACTVET has registered this applicant{b.nactvetRegNo ? ` as ${b.nactvetRegNo}` : ''}: their particulars are no longer sent from CIMS.</Alert>
            ) : canEdit ? (
              <>
                {saved && <Alert severity="success" sx={{ mb: 2 }}>Saved.</Alert>}
                <NactvetDetailsForm details={b} path={`/api/admission/nactvet-verified/${b.verifiedId}/biodata`} realm="staff"
                  onSaved={(n) => { qc.setQueryData(['staff', 'nactvet-verified', 'biodata', id], n); qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] }); setSaved(true); }} />
              </>
            ) : (
              <Alert severity={b.missing.length ? 'warning' : 'info'}>{b.missing.length ? `Missing: ${b.missing.join(', ')}` : 'Complete.'}</Alert>
            )}
            <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 2 }}>
              Empty fields are taken from the student's or applicant's record in CIMS.
              {b.givenByName && ` Last given by ${b.givenByName}${b.givenBy === 'APPLICANT' ? ' (the applicant)' : b.givenBy === 'STUDENT' ? ' (the student)' : ''}${b.updatedAt ? `, ${formatDateTime(b.updatedAt)}` : ''}.`}
              {b.askedAt && ` Asked by SMS ${formatDateTime(b.askedAt)}.`}
              {b.sentAt && ` Sent to NACTVET ${formatDateTime(b.sentAt)}.`}
            </Typography>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}

/**
 * The applicant's or student's own card: shown only while NACTVET needs particulars to register them, so they can complete them
 * (they are asked by SMS).
 */
export function NactvetDetailsCard({ realm }: { realm: 'applicant' | 'student' }) {
  const qc = useQueryClient();
  const base = realm === 'student' ? '/api/student/nactvet-details' : '/api/applicant/nactvet-details';
  const mine = useQuery({ queryKey: [realm, 'nactvet-details'], queryFn: () => api<NactvetBiodata[]>(base, { realm }) });
  const [open, setOpen] = useState<number | null>(null);
  const [done, setDone] = useState(false);
  const waiting = (mine.data ?? []).filter((d) => d.missing.length > 0);
  if (!waiting.length) return done ? <Alert severity="success" sx={{ mb: 3 }}>Thank you: your details for NACTVET are complete.</Alert> : null;
  return (
    <Card sx={{ borderRadius: 3, mb: 3, borderLeft: 4, borderColor: 'warning.main' }}>
      <CardContent>
        <Stack direction="row" spacing={1.5} alignItems="center" sx={{ mb: 1 }}>
          <AssignmentIndIcon color="warning" />
          <Typography variant="h6">NACTVET details</Typography>
        </Stack>
        {waiting.map((d) => (
          <Box key={d.verifiedId} sx={{ mb: 1 }}>
            <Typography variant="body2" sx={{ mb: 1 }}>
              NACTVET approved you for <strong>{d.programme ?? 'your programme'}</strong> ({d.academicYear} {intakeName(d.intake)}). To register you as a
              student, it needs: <strong>{d.missing.join(', ')}</strong>.
            </Typography>
            {open === d.verifiedId ? (
              <NactvetDetailsForm details={d} path={`${base}/${d.verifiedId}`} realm={realm} onCancel={() => setOpen(null)}
                onSaved={(n) => { setOpen(null); if (!n.missing.length) setDone(true); qc.invalidateQueries({ queryKey: [realm, 'nactvet-details'] }); }} />
            ) : (
              <Button variant="contained" color="warning" onClick={() => setOpen(d.verifiedId)}>Complete my details</Button>
            )}
          </Box>
        ))}
      </CardContent>
    </Card>
  );
}
