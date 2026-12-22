import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import type { StudentDetail } from '../../api/types';
import { AreaPicker } from '../../components/AreaPicker';
import { ErrorAlert } from '../../components/common';

/**
 * b279: Registry fills in or corrects a student's contact details directly (phone, email, address, disability, next of kin).
 * Names and date of birth are not here: they change only through the student's request, checked against documents.
 */
type Key = 'phone' | 'email' | 'region' | 'district' | 'ward' | 'street' | 'postalAddress' | 'disability' | 'nextOfKinName' | 'nextOfKinPhone' | 'nextOfKinRelation';

const RELATIONS = ['Father', 'Mother', 'Guardian', 'Brother', 'Sister', 'Spouse', 'Uncle', 'Aunt', 'Grandparent', 'Sponsor', 'Other'];

function initial(d: StudentDetail): Record<Key, string> {
  return {
    phone: d.summary.phone ?? '', email: d.email ?? '', region: d.region ?? '', district: d.district ?? '', ward: d.ward ?? '', street: d.street ?? '', postalAddress: d.postalAddress ?? '',
    disability: d.disability ?? '', nextOfKinName: d.nextOfKinName ?? '', nextOfKinPhone: d.nextOfKinPhone ?? '',
    nextOfKinRelation: d.nextOfKinRelation ?? '',
  };
}

export default function ContactDetailsDialog({ detail, open, onClose }: { detail: StudentDetail; open: boolean; onClose: () => void }) {
  const qc = useQueryClient();
  const start = initial(detail);
  const [v, setV] = useState<Record<Key, string>>(start);
  const changed = (Object.keys(v) as Key[]).filter((k) => v[k].trim() !== start[k].trim());
  const save = useMutation({
    mutationFn: () => api<StudentDetail>(`/api/registry/students/${detail.summary.id}/contacts`, {
      realm: 'staff', method: 'PUT', body: Object.fromEntries(changed.map((k) => [k, v[k]])),
    }),
    onSuccess: (d) => {
      qc.setQueryData(['staff', 'student', String(detail.summary.id)], d);
      qc.invalidateQueries({ queryKey: ['staff', 'students'] });
      onClose();
    },
  });
  const field = (k: Key, label: string, props: Record<string, unknown> = {}) => (
    <TextField fullWidth size="small" label={label} value={v[k]} onChange={(e) => setV({ ...v, [k]: e.target.value })} {...props} />
  );
  const phoneHint = 'Like 0700 345 678 or +255 700 345 678';
  return (
    <Dialog open={open} onClose={save.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Contact details of {detail.summary.fullName}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          A changed phone or email also becomes the student's sign-in. Names and date of birth change only through the student's request,
          checked against documents.
        </Typography>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, sm: 6 }}>{field('phone', 'Mobile number', { helperText: phoneHint, inputMode: 'tel' })}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{field('email', 'Email', { type: 'email' })}</Grid>
          <Grid size={12}>
            <AreaPicker value={{ region: v.region, district: v.district, ward: v.ward, street: v.street }}
              onChange={(a) => setV({ ...v, region: a.region ?? '', district: a.district ?? '', ward: a.ward ?? '', street: a.street ?? '' })} />
          </Grid>
          <Grid size={12}>{field('postalAddress', 'Postal address')}</Grid>
          <Grid size={12}>{field('disability', 'Disability or support needs')}</Grid>
          <Grid size={12}><Typography variant="subtitle2">Next of kin</Typography></Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{field('nextOfKinName', 'Name')}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>{field('nextOfKinPhone', 'Phone', { helperText: phoneHint, inputMode: 'tel' })}</Grid>
          <Grid size={{ xs: 12, sm: 6 }}>
            {field('nextOfKinRelation', 'Relationship', { select: true, children: [
              <MenuItem key="" value="">—</MenuItem>,
              ...[...RELATIONS, ...(v.nextOfKinRelation && !RELATIONS.includes(v.nextOfKinRelation) ? [v.nextOfKinRelation] : [])]
                .map((r) => <MenuItem key={r} value={r}>{r}</MenuItem>),
            ] })}
          </Grid>
        </Grid>
        <Stack sx={{ mt: 2 }}>
          {changed.length > 0 && !save.error && <Alert severity="info">{changed.length} {changed.length === 1 ? 'change' : 'changes'} to save.</Alert>}
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={save.isPending}>Cancel</Button>
        <Button variant="contained" disabled={!changed.length || save.isPending} onClick={() => save.mutate()}>
          {save.isPending ? 'Saving…' : 'Save'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
