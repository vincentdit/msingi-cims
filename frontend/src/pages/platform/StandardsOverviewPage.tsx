import { Box, Card, CardContent, Chip, Table, TableCell, TableContainer, TableHead, TableRow, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { platform } from './shared';

/** b135: each college's latest NACTVET standards self-assessment, so Msingi can support colleges before their audits. Scores only. */
interface Criterion { no: number; name: string; percent: number | null; below: boolean }
interface College {
  id: number; code: string; name: string; status: string; assessmentId?: number; title?: string; assessmentStatus?: string; measuredAt?: string;
  overall?: number; criteriaBelow: number; notAssessed: number; overdueActions: number; expiringSoon: number; criteria: Criterion[]; error?: string;
}
interface Overview { colleges: number; withAssessment: number; belowSomewhere: number; list: College[] }

const SHORT = ['Leadership', 'Facilities', 'Staff', 'Teaching', 'Evaluation', 'Support', 'Research', 'Finance'];

export default function StandardsOverviewPage() {
  const q = useQuery({ queryKey: ['platform', 'standards'], queryFn: () => api<Overview>('/api/platform/standards', platform) });
  if (q.isLoading) return <Loading />;
  const o = q.data;
  return (
    <Box>
      <PageTitle title="NACTVET standards"
        subtitle="Each college's latest self-assessment against NACTVET's 75% audit threshold, to help colleges before NACTVET visits. Scores only: no evidence or personal data." />
      <ErrorAlert error={q.error} />
      {o && (
        <>
          <Grid container spacing={2} sx={{ mb: 2.5 }}>
            {[
              { l: 'Colleges', v: o.colleges },
              { l: 'With a self-assessment', v: o.withAssessment },
              { l: 'Below 75% somewhere', v: o.belowSomewhere, bad: o.belowSomewhere > 0 },
            ].map((t) => (
              <Grid key={t.l} size={{ xs: 12, sm: 4 }}>
                <Card><CardContent>
                  <Typography variant="body2" color="text.secondary">{t.l}</Typography>
                  <Typography variant="h5" fontWeight={700} color={t.bad ? 'warning.main' : undefined}>{t.v}</Typography>
                </CardContent></Card>
              </Grid>
            ))}
          </Grid>
          <Card>
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>College</TableCell>
                    <TableCell align="right">Overall</TableCell>
                    {SHORT.map((c, i) => <TableCell key={c} align="center"><Tooltip title={`Criterion ${i + 1}`}><span>{c}</span></Tooltip></TableCell>)}
                    <TableCell align="right">Not assessed</TableCell>
                    <TableCell align="right">Actions overdue</TableCell>
                    <TableCell align="right">Expiring in 60 days</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {o.list.map((c) => (
                    <TableRow key={c.id}>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{c.name}</Typography>
                        <Typography variant="caption" color="text.secondary">
                          {c.error ?? (c.assessmentId ? `${c.title}${c.assessmentStatus === 'OPEN' ? ' (open)' : ''}${c.measuredAt ? ` · ${new Date(c.measuredAt).toLocaleDateString('en-GB')}` : ''}`
                            : 'No self-assessment yet')}
                        </Typography>
                      </TableCell>
                      <TableCell align="right" sx={{ fontWeight: 700 }}>{c.overall == null ? '—' : `${c.overall}%`}</TableCell>
                      {SHORT.map((_, i) => {
                        const x = c.criteria.find((k) => k.no === i + 1);
                        return (
                          <TableCell key={i} align="center">
                            {x?.percent == null ? '—' : <Chip size="small" color={x.below ? 'error' : 'success'} variant={x.below ? 'filled' : 'outlined'} label={`${x.percent}%`} />}
                          </TableCell>
                        );
                      })}
                      <TableCell align="right">{c.assessmentId ? c.notAssessed : '—'}</TableCell>
                      <TableCell align="right" sx={{ color: c.overdueActions ? 'error.main' : undefined }}>{c.assessmentId ? c.overdueActions : '—'}</TableCell>
                      <TableCell align="right" sx={{ color: c.expiringSoon ? 'warning.main' : undefined }}>{c.expiringSoon}</TableCell>
                    </TableRow>
                  ))}
                  {!o.list.length && <TableRow><TableCell colSpan={13}>No colleges yet.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
            Expiring: trainer licences, MoUs with placement organisations, external examiners' terms and governance documents due for review.
          </Typography>
        </>
      )}
    </Box>
  );
}
