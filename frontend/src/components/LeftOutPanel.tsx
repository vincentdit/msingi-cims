import { useState } from 'react';
import { Alert, AlertTitle, Box, Button, Chip, Collapse, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography } from '@mui/material';
import DownloadIcon from '@mui/icons-material/Download';
import { ApiError } from '../api/client';

/** b424: what a "bring in" could not take, as the backend groups it (platform/imports/LeftOut.java). */
export interface LeftOutReport {
  reasons: { reason: string; students: number }[];
  students: { nactvetRegNo?: string; name: string; programme?: string; reasons: string[]; row: Record<string, string | null> }[];
  programmes: string[];
}

/** The report of a refused bring-in (code NOTHING_TO_BRING with details), or undefined. */
export function leftOutOf(error: unknown): { summary: string; report: LeftOutReport } | undefined {
  if (!(error instanceof ApiError) || error.problem.code !== 'NOTHING_TO_BRING' || !error.problem.details) return undefined;
  return { summary: error.problem.detail ?? '', report: error.problem.details as LeftOutReport };
}

/** The students left out, compact: one line, the reasons with their counts, the list on request and a file to complete and import. */
export function LeftOutPanel({ summary, report, severity = 'warning' }: { summary: string; report: LeftOutReport; severity?: 'warning' | 'error' }) {
  const [open, setOpen] = useState(false);
  const total = report.students.length;
  const download = () => {
    const cols = Array.from(new Set(report.students.flatMap((s) => Object.keys(s.row))));
    const cell = (v: unknown) => '"' + String(v ?? '').replace(/"/g, '""') + '"';
    const lines = [cols.concat('why').map(cell).join(',')]
      .concat(report.students.map((s) => cols.map((c) => cell(s.row[c])).concat(cell(s.reasons.join('; '))).join(',')));
    const url = URL.createObjectURL(new Blob(['\ufeff' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a'); a.href = url; a.download = 'students-to-complete.csv'; a.click(); URL.revokeObjectURL(url);
  };
  return (
    <Alert severity={severity} sx={{ mb: 2, '& .MuiAlert-message': { width: '100%' } }}>
      <AlertTitle>{summary}</AlertTitle>
      <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ my: 1 }}>
        {report.reasons.map((r) => <Chip key={r.reason} size="small" variant="outlined" label={`${r.reason}: ${r.students}`} />)}
      </Stack>
      {report.programmes.map((p) => <Typography key={p} variant="body2">{p}</Typography>)}
      {total > 0 && (
        <>
          <Typography variant="body2" sx={{ mt: 1 }}>
            Download the list, fill in what is missing (a date of birth from the student's file, say) and upload it in Data import › Students.
          </Typography>
          <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
            <Button size="small" variant="outlined" color="inherit" startIcon={<DownloadIcon />} onClick={download}>Download (Excel)</Button>
            <Button size="small" color="inherit" onClick={() => setOpen((o) => !o)}>{open ? 'Hide the students' : `Show the ${total} students`}</Button>
          </Stack>
          <Collapse in={open} unmountOnExit>
            <TableContainer sx={{ maxHeight: 280, mt: 1, bgcolor: 'background.paper', borderRadius: 1 }}>
              <Table size="small" stickyHeader>
                <TableHead><TableRow><TableCell>NACTVET number</TableCell><TableCell>Name</TableCell><TableCell>Why</TableCell></TableRow></TableHead>
                <TableBody>
                  {report.students.map((s, i) => (
                    <TableRow key={(s.nactvetRegNo ?? '') + i}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{s.nactvetRegNo}</TableCell>
                      <TableCell>{s.name}</TableCell>
                      <TableCell><Box component="span" sx={{ color: 'text.secondary' }}>{s.reasons.join('; ')}</Box></TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          </Collapse>
        </>
      )}
    </Alert>
  );
}
