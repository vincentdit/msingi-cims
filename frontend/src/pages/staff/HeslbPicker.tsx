import { Alert, Button, MenuItem, TextField } from '@mui/material';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import type { Programme } from '../../api/types';
import { ErrorAlert } from '../../components/common';
import { HESLB, suggestCluster } from '../../components/heslb';

/**
 * b311: whether a programme is on HESLB's list of diploma programmes eligible for loans (and its cluster). Saved at once; shown on the
 * programme's public page, the applicant website and the advert posters. CIMS suggests from the programme's name; the college confirms
 * against HESLB's guidelines.
 */
export default function HeslbPicker({ programme }: { programme: Programme }) {
  const qc = useQueryClient();
  const [value, setValue] = useState(programme.heslbCluster ? String(programme.heslbCluster) : '');
  const save = useMutation({
    mutationFn: (v: string) => api<Programme>(`/api/academic/programmes/${programme.id}/heslb`, { method: 'PUT', realm: 'staff', body: { cluster: v ? Number(v) : null } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'programmes'] }),
  });
  const change = (v: string) => { setValue(v); save.mutate(v); };
  const hint = suggestCluster(programme.name, programme.awardName, programme.awardLevel, programme.durationSemesters);
  return (
    <>
      <TextField select label="HESLB student loan" value={value} onChange={(e) => change(e.target.value)} disabled={save.isPending}
        helperText={`On HESLB's ${HESLB.year} list of diploma programmes eligible for loans? Shown to applicants on the programme page, the website and the posters. Saved at once.`}>
        <MenuItem value="">Not on HESLB's list</MenuItem>
        <MenuItem value="1">Cluster one: first priority</MenuItem>
        <MenuItem value="2">Cluster two</MenuItem>
      </TextField>
      {hint && String(hint) !== value && (
        <Alert severity="info" action={<Button size="small" color="inherit" onClick={() => change(String(hint))}>Use cluster {hint === 1 ? 'one' : 'two'}</Button>}>
          {`From its name, this programme looks like HESLB cluster ${hint === 1 ? 'one' : 'two'}. Check it against HESLB's ${HESLB.year} diploma guidelines before using it.`}
        </Alert>
      )}
      <ErrorAlert error={save.error} />
    </>
  );
}
