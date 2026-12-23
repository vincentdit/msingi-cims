import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import {
  Alert, Box, Button, Card, Container, MenuItem, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import DownloadIcon from '@mui/icons-material/Download';
import { api, download } from '../../api/client';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';

// b461: a school's term reports: marks and grades by subject, average, position, attendance, conduct and the two remarks
const staff = { realm: 'staff' as const };
interface TermOption { semesterId: number; term: string; year: string; classId: number; className: string; pupils: number; published: boolean }
interface Subject { code: string; title: string; total?: number; grade?: string }
interface PupilReport {
  studentId: number; registrationNo: string; name: string; subjects: Subject[]; average?: number; averageGrade?: string; position?: number; outOf: number;
  attendance?: number; conduct?: string; classTeacherRemark?: string; headRemark?: string;
}
interface ClassReport { semesterId: number; term: string; year: string; classId: number; className: string; published: boolean; nextTermOpens?: string; pupils: PupilReport[] }
interface Edit { conduct: string; classTeacherRemark: string; headRemark: string }
const CONDUCT: [string, string][] = [['', '—'], ['EXCELLENT', 'Excellent'], ['VERY_GOOD', 'Very good'], ['GOOD', 'Good'], ['FAIR', 'Fair'], ['POOR', 'Poor']];
const REMARKERS = ['INSTITUTION_ADMIN', 'PRINCIPAL', 'DEPUTY_PRINCIPAL_ACADEMIC', 'EXAMINATIONS_OFFICER', 'PROGRAMME_COORDINATOR'];
const HEADS = ['INSTITUTION_ADMIN', 'PRINCIPAL'];
const NOT_PUBLISHED = 'not published';

export default function SchoolReportsPage() {
  const qc = useQueryClient();
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  const canRemark = roles.some((r) => REMARKERS.includes(r));
  const isHead = roles.some((r) => HEADS.includes(r));
  const terms = useQuery({ queryKey: ['school', 'report-terms'], queryFn: () => api<TermOption[]>('/api/school/reports/terms', staff) });
  const [pick, setPick] = useState('');
  useEffect(() => { if (!pick && terms.data?.length) setPick(`${terms.data[0].semesterId}-${terms.data[0].classId}`); }, [terms.data, pick]);
  const [semesterId, classId] = pick ? pick.split('-').map(Number) : [0, 0];
  const rep = useQuery({ queryKey: ['school', 'report', pick], enabled: !!pick,
    queryFn: () => api<ClassReport>(`/api/school/reports?semesterId=${semesterId}&classId=${classId}`, staff) });
  const [edits, setEdits] = useState<Record<number, Edit>>({});
  useEffect(() => {
    if (!rep.data) return;
    setEdits(Object.fromEntries(rep.data.pupils.map((p) => [p.studentId, { conduct: p.conduct ?? '', classTeacherRemark: p.classTeacherRemark ?? '', headRemark: p.headRemark ?? '' }])));
  }, [rep.data]);
  const changed = useMemo(() => (rep.data?.pupils ?? []).filter((p) => {
    const e = edits[p.studentId];
    return e && (e.conduct !== (p.conduct ?? '') || e.classTeacherRemark !== (p.classTeacherRemark ?? '') || e.headRemark !== (p.headRemark ?? ''));
  }), [edits, rep.data]);
  const save = useMutation({
    mutationFn: () => api<ClassReport>(`/api/school/reports/remarks?semesterId=${semesterId}&classId=${classId}`, { ...staff, method: 'PUT',
      body: changed.map((p) => ({ studentId: p.studentId, ...edits[p.studentId] })) }),
    onSuccess: (d) => qc.setQueryData(['school', 'report', pick], d),
  });
  const set = (id: number, k: keyof Edit, v: string) => setEdits({ ...edits, [id]: { ...edits[id], [k]: v } });
  const r = rep.data;
  return (
    <Container maxWidth="xl" disableGutters>
      <PageTitle title="Term reports" subtitle="Each pupil's report for the term: marks and grades by subject, average, position in the class, attendance, conduct, and the class teacher's and Head Teacher's remarks, signed by the Head Teacher. Parents download it on the family portal once the term's results are published."
        action={r && <Button variant="contained" startIcon={<DownloadIcon />} onClick={() => download(`/api/school/reports/pdf?semesterId=${semesterId}&classId=${classId}`, 'staff', `term-reports-${r.className}-${r.term}-${r.year}.pdf`)}
          disabled={!r.pupils.length} sx={{ whiteSpace: 'nowrap' }}>All reports (PDF)</Button>} />
      <ErrorAlert error={terms.error ?? rep.error} />
      {terms.isLoading && <Loading />}
      {terms.data && !terms.data.length && <Alert severity="info">No term has pupils registered yet. Register the pupils for the term first (Pupils › Term registration).</Alert>}
      {!!terms.data?.length && (
        <TextField select size="small" label="Term and class" value={pick} onChange={(e) => setPick(e.target.value)} sx={{ minWidth: 320, mb: 2 }}>
          {terms.data.map((t) => <MenuItem key={`${t.semesterId}-${t.classId}`} value={`${t.semesterId}-${t.classId}`}>{t.term} {t.year} · {t.className} ({t.pupils}){t.published ? '' : ` · ${NOT_PUBLISHED}`}</MenuItem>)}
        </TextField>
      )}
      {rep.isLoading && <Loading />}
      {r && (
        <>
          {!r.published && <Alert severity="warning" sx={{ mb: 2 }}>{`The results of ${r.className} for ${r.term} are not published yet: reports print as provisional, and parents cannot download them.`}</Alert>}
          <TableContainer component={Card}>
            <Table size="small" sx={{ minWidth: 1000 }}>
              <TableHead><TableRow>
                <TableCell>Pupil</TableCell><TableCell align="right">Average</TableCell><TableCell align="right">Position</TableCell>
                <TableCell align="right">Attendance</TableCell><TableCell>Conduct</TableCell><TableCell sx={{ width: '26%' }}>Class teacher&apos;s remarks</TableCell>
                <TableCell sx={{ width: '22%' }}>Head Teacher&apos;s remarks</TableCell><TableCell />
              </TableRow></TableHead>
              <TableBody>
                {r.pupils.map((p) => {
                  const e = edits[p.studentId] ?? { conduct: '', classTeacherRemark: '', headRemark: '' };
                  return (
                    <TableRow key={p.studentId} sx={{ verticalAlign: 'top' }}>
                      <TableCell><Typography fontWeight={600}>{p.name}</Typography>
                        <Typography variant="caption" color="text.secondary">{p.registrationNo} · {`${p.subjects.filter((s) => s.total != null).length} of ${p.subjects.length} subjects marked`}</Typography></TableCell>
                      <TableCell align="right">{p.average == null ? '—' : `${p.average}${p.averageGrade ? ` (${p.averageGrade})` : ''}`}</TableCell>
                      <TableCell align="right">{p.position == null ? '—' : `${p.position} of ${p.outOf}`}</TableCell>
                      <TableCell align="right">{p.attendance == null ? '—' : `${p.attendance}%`}</TableCell>
                      <TableCell>
                        <TextField select size="small" value={e.conduct} disabled={!canRemark} onChange={(x) => set(p.studentId, 'conduct', x.target.value)} sx={{ minWidth: 120 }}>
                          {CONDUCT.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
                        </TextField>
                      </TableCell>
                      <TableCell><TextField size="small" fullWidth multiline maxRows={3} value={e.classTeacherRemark} disabled={!canRemark}
                        onChange={(x) => set(p.studentId, 'classTeacherRemark', x.target.value)} slotProps={{ htmlInput: { maxLength: 400 } }} /></TableCell>
                      <TableCell><TextField size="small" fullWidth multiline maxRows={3} value={e.headRemark} disabled={!isHead}
                        onChange={(x) => set(p.studentId, 'headRemark', x.target.value)} slotProps={{ htmlInput: { maxLength: 400 } }} /></TableCell>
                      <TableCell><Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/school/reports/pdf?semesterId=${semesterId}&classId=${classId}&studentId=${p.studentId}`, 'staff', `term-report-${p.registrationNo}.pdf`)}>PDF</Button></TableCell>
                    </TableRow>
                  );
                })}
                {!r.pupils.length && <TableRow><TableCell colSpan={8}><Typography color="text.secondary">{`No pupils registered in ${r.className} for ${r.term}.`}</Typography></TableCell></TableRow>}
              </TableBody>
            </Table>
          </TableContainer>
          {canRemark && (
            <Box sx={{ mt: 2, display: 'flex', gap: 2, alignItems: 'center' }}>
              <Button variant="contained" disabled={!changed.length || save.isPending} onClick={() => save.mutate()}>Save remarks{changed.length ? ` (${changed.length})` : ''}</Button>
              {save.isSuccess && !changed.length && <Typography variant="body2" color="success.main">Saved.</Typography>}
              <ErrorAlert error={save.error} />
            </Box>
          )}
          {r.nextTermOpens && <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>The reports give the next term&apos;s opening date from the school calendar.</Typography>}
        </>
      )}
      <Stack />
    </Container>
  );
}
