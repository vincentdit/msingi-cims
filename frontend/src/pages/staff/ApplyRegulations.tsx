import GavelIcon from '@mui/icons-material/GavelOutlined';
import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, Typography } from '@mui/material';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';

interface RealignResult { checked: number; changed: number; plansRedrawn: number; changes: string[]; kept: string[] }

/**
 * b201: puts the semester's modules (those without marks) under the regulations of their programme's department, or the whole college's,
 * after departments' own sets (HAS, SAT, BTP, TLF) are set up or changed. Modules with marks keep theirs.
 */
export default function ApplyRegulationsButton({ semesterId, semesterName }: { semesterId: number; semesterName?: string }) {
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const apply = useMutation({
    mutationFn: () => api<RealignResult>(`/api/exams/semesters/${semesterId}/apply-regulations`, { realm: 'staff', method: 'POST' }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'offerings'] }); qc.invalidateQueries({ queryKey: ['staff', 'timetable'] }); },
  });
  const r = apply.data;
  const close = () => { setOpen(false); apply.reset(); };
  return (
    <>
      <Button startIcon={<GavelIcon />} onClick={() => setOpen(true)} sx={{ whiteSpace: 'nowrap' }}>Apply exam regulations</Button>
      <Dialog open={open} onClose={close} fullWidth maxWidth="sm">
        <DialogTitle>Apply exam regulations{semesterName ? ` to ${semesterName}` : ''}</DialogTitle>
        <DialogContent>
          <ErrorAlert error={apply.error} />
          {!r && (
            <>
              <Typography variant="body2" sx={{ mb: 1.5 }}>
                Each module without marks is put under the regulations of its programme's department (e.g. Health and Allied Sciences), or the whole
                college's where the department has none. Where the CA/SE split changes, the module's assessment plan is redrawn and changes made to it
                are reset. Modules with marks keep their regulations.
              </Typography>
              <Typography variant="body2" color="text.secondary">
                Set up each department's regulations first under <StaffLink to="/staff/regulations">Exam regulations</StaffLink>.
              </Typography>
            </>
          )}
          {r && (
            <>
              <Alert severity={r.changed ? 'success' : 'info'} sx={{ mb: 1.5 }}>
                {r.changed ? `${r.changed} of ${r.checked} modules changed${r.plansRedrawn ? `; ${r.plansRedrawn} assessment plan${r.plansRedrawn === 1 ? '' : 's'} redrawn` : ''}.`
                  : `All ${r.checked} modules already follow the right regulations.`}
              </Alert>
              {r.changes.length > 0 && <Box component="ul" sx={{ mt: 0, pl: 2.5 }}>{r.changes.map((x) => <li key={x}><Typography variant="body2">{x}</Typography></li>)}</Box>}
              {r.kept.length > 0 && (
                <>
                  <Typography variant="subtitle2" sx={{ mt: 1 }}>Left as they are</Typography>
                  <Box component="ul" sx={{ mt: 0.5, pl: 2.5 }}>{r.kept.map((x) => <li key={x}><Typography variant="body2" color="text.secondary">{x}</Typography></li>)}</Box>
                </>
              )}
            </>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={close}>{r ? 'Close' : 'Cancel'}</Button>
          {!r && <Button variant="contained" disabled={apply.isPending} onClick={() => apply.mutate()}>{apply.isPending ? 'Applying…' : 'Apply'}</Button>}
        </DialogActions>
      </Dialog>
    </>
  );
}
