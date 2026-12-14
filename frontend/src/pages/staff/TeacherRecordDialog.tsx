import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import {
  Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, FormControlLabel, IconButton, MenuItem, Stack, Table,
  TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import type { Qualification } from '../../api/types';
import { ErrorAlert } from '../../components/common';
import { useFilePreview } from '../../components/FilePreview';
import { teacherLabel } from '../../components/teacherQualifications';
import { NameReading, Suggest, useReading } from './OtherAwardVerifyDialog';

const staff = { realm: 'staff' as const };
export const DIVISIONS = [{ value: 'DISTINCTION', label: 'Distinction' }, { value: 'CREDIT', label: 'Credit' }, { value: 'PASS', label: 'Pass' }];
const divisionLabel = (v?: string | null) => DIVISIONS.find((d) => d.value === (v ?? '').toUpperCase())?.label ?? v ?? '';

/**
 * b363: a teacher certificate or diploma NECTA does not have, recorded from its certificate (which carries the results): the name on it,
 * then the examination, number and year, the division, the college and the subjects with their grades. Another officer signs it off.
 */
export default function TeacherRecordDialog({ q, applicant, onClose, onDone }: { q: Qualification; applicant?: string; onClose: () => void; onDone: () => void }) {
  const reading = useReading(q.id);
  const r = reading.data;
  const [nameOk, setNameOk] = useState(false);
  const [detailsOk, setDetailsOk] = useState(false);
  const [division, setDivision] = useState((q.division ?? '').toUpperCase());
  const [college, setCollege] = useState(q.institution ?? q.centreName ?? '');
  const [subjects, setSubjects] = useState<{ name: string; grade: string }[]>(q.subjects.length ? q.subjects.map((x) => ({ name: x.name, grade: x.grade })) : []);
  const [preview, showFile] = useFilePreview();
  const filled = subjects.filter((x) => x.name.trim() && x.grade.trim());
  const save = useMutation({
    mutationFn: () => api(`/api/admission/qualifications/${q.id}/check`, { ...staff, method: 'POST', body: {
      verified: true, nameConfirmed: nameOk, awardConfirmed: detailsOk, division, institution: college.trim() || null,
      modules: filled.map((x) => ({ name: x.name.trim(), grade: x.grade.trim().toUpperCase() })),
    } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  const readDivision = r?.division ? divisionLabel(r.division) : null;
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      {preview}
      <DialogTitle>Record · {teacherLabel(q.type)}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          NECTA does not have this result, so record it from the certificate, which carries the results. Another officer then signs it off:
          only then is it verified.
        </Typography>
        <Stack direction="row" spacing={1} useFlexGap alignItems="center" sx={{ flexWrap: 'wrap', mb: 1.5 }}>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />}
            onClick={() => showFile(`Certificate · ${teacherLabel(q.type)}`, `/api/admission/qualifications/${q.id}/files/certificate`, 'staff')}>Certificate</Button>
          <Chip size="small" sx={{ fontWeight: 600 }} label={`Declared: ${teacherLabel(q.type)} · No. ${q.indexNumber} · ${q.examYear ?? ''}`} />
        </Stack>
        {q.checkNote && <Alert severity="warning" sx={{ mb: 1.5 }}>{q.checkNote}</Alert>}

        <Box sx={{ p: 1.5, mb: 2, borderRadius: 2, border: 1, borderColor: nameOk ? 'success.main' : 'divider', bgcolor: 'action.hover' }}>
          <FormControlLabel control={<Checkbox checked={nameOk} onChange={(e) => setNameOk(e.target.checked)} />}
            label={<span>The name on the certificate is the applicant&apos;s: <strong>{applicant}</strong></span>} />
          <Box sx={{ pl: 4 }}>
            <NameReading r={r} loading={reading.isLoading} />
            {r?.available && (
              <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>
                {r.numberFound ? `✓ Number ${q.indexNumber} is on the certificate.` : `Number ${q.indexNumber} was not read on the certificate: look for it by eye.`}
              </Typography>
            )}
          </Box>
        </Box>

        <Box sx={{ opacity: nameOk ? 1 : 0.45, pointerEvents: nameOk ? 'auto' : 'none', transition: 'opacity .2s' }} aria-disabled={!nameOk}>
          <FormControlLabel sx={{ mb: 1.5 }} control={<Checkbox checked={detailsOk} onChange={(e) => setDetailsOk(e.target.checked)} />}
            label={`The examination (${teacherLabel(q.type)}), the number ${q.indexNumber} and the year ${q.examYear ?? ''} match the certificate`} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <Box sx={{ minWidth: 200 }}>
              <TextField select fullWidth label="Division" required value={division} onChange={(e) => setDivision(e.target.value)}>
                {DIVISIONS.map((d) => <MenuItem key={d.value} value={d.value}>{d.label}</MenuItem>)}
              </TextField>
              <Suggest read={readDivision} current={divisionLabel(division)} onUse={() => setDivision((r?.division ?? '').toUpperCase())} />
            </Box>
            <Box sx={{ flex: 1 }}>
              <TextField fullWidth label="College, as on the certificate" value={college} onChange={(e) => setCollege(e.target.value)} inputProps={{ maxLength: 200 }} />
              <Suggest read={r?.institution} current={college} onUse={setCollege} />
            </Box>
          </Stack>

          <Divider textAlign="left" sx={{ my: 2, fontSize: 13, color: 'text.secondary' }}>SUBJECTS ON THE CERTIFICATE (OPTIONAL)</Divider>
          {subjects.length > 0 && (
            <Table size="small">
              <TableHead><TableRow><TableCell>S/N</TableCell><TableCell>Subject</TableCell><TableCell sx={{ width: 110 }}>Grade</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {subjects.map((x, i) => (
                  <TableRow key={i}>
                    <TableCell>{i + 1}</TableCell>
                    <TableCell><TextField variant="standard" fullWidth value={x.name} inputProps={{ maxLength: 100 }}
                      onChange={(e) => setSubjects(subjects.map((y, k) => (k === i ? { ...y, name: e.target.value } : y)))} /></TableCell>
                    <TableCell><TextField variant="standard" value={x.grade} inputProps={{ maxLength: 3 }} placeholder="A–F"
                      onChange={(e) => setSubjects(subjects.map((y, k) => (k === i ? { ...y, grade: e.target.value.toUpperCase() } : y)))} /></TableCell>
                    <TableCell padding="checkbox"><IconButton size="small" onClick={() => setSubjects(subjects.filter((_, k) => k !== i))}><DeleteIcon fontSize="small" /></IconButton></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
          <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
            <Button size="small" startIcon={<AddIcon />} onClick={() => setSubjects([...subjects, { name: '', grade: '' }])}>Add subject</Button>
            {!!r?.modules.length && !subjects.length && (
              <Button size="small" variant="outlined" onClick={() => setSubjects(r.modules.map((m) => ({ name: m.name, grade: m.grade ?? '' })))}>
                {`Use the ${r.modules.length} subject${r.modules.length === 1 ? '' : 's'} read on the certificate`}
              </Button>
            )}
          </Stack>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
            Entry looks at the examination and the division; the subjects are kept with the record when the certificate lists them.
          </Typography>
        </Box>
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Back</Button>
        <Button variant="contained" color="success" disabled={!nameOk || !detailsOk || !division || save.isPending} onClick={() => save.mutate()}>Record for sign-off</Button>
      </DialogActions>
    </Dialog>
  );
}
