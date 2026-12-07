import { Alert, Box, Card, CardContent, Chip, Stack, Table, TableCell, TableContainer, TableHead, TableRow, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { fmt } from './ExecutivePage';

/** b156: every college of the group side by side, for the Group executive (the owner or director of several colleges). */
const staff = { realm: 'staff' as const };

interface Kpi {
  key: string; label: string; unit: 'NUMBER' | 'PERCENT' | 'TZS'; lowerIsBetter: boolean; hint: string;
  actual?: number | null; target?: number | null; note?: string | null; status: 'GREEN' | 'AMBER' | 'RED' | 'NONE';
}
interface Attention { key: string; title: string; count: number; detail: string; severity: 'error' | 'warning' | 'info' }
interface College {
  tenantId: number; code: string; name: string; current: boolean; year?: string | null; kpis: Kpi[]; attention: Attention[];
  targetsSet: number; targetsMet: number; error?: string | null;
}
interface GroupView { name: string; colleges: College[]; totals: Record<string, number | null>; kpis: { key: string; label: string; unit: Kpi['unit']; hint: string }[] }

const DOT = { GREEN: 'success.main', AMBER: 'warning.main', RED: 'error.main', NONE: 'transparent' } as const;
const WORD = { GREEN: 'On target', AMBER: 'Close to target', RED: 'Off target', NONE: 'No target' } as const;

export default function GroupPage() {
  const q = useQuery({ queryKey: ['executive', 'group'], queryFn: () => api<GroupView>('/api/executive/group', staff) });
  const g = q.data;
  return (
    <Box>
      <PageTitle title={g ? g.name : 'Group of colleges'} subtitle="Every college of the group side by side: the key figures for each college's current year against its own targets, and what needs attention there." />
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {g && (
        <Stack spacing={3}>
          <Grid container spacing={1.5}>
            {g.colleges.map((c) => (
              <Grid key={c.tenantId} size={{ xs: 12, sm: 6, md: 4 }}>
                <Card sx={{ height: '100%', borderColor: c.current ? 'primary.main' : undefined }} variant="outlined">
                  <CardContent>
                    <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
                      <Typography fontWeight={700} sx={{ flexGrow: 1 }}>{c.name}</Typography>
                      {c.current && <Chip size="small" color="primary" label="This college" />}
                    </Stack>
                    <Typography variant="body2" color="text.secondary">{`${c.code}${c.year ? ` · ${c.year}` : ''}`}</Typography>
                    {c.error ? <Alert severity="warning" sx={{ mt: 1 }}>{c.error}</Alert> : (
                      <>
                        <Typography variant="body2" sx={{ mt: 1 }}>
                          {c.targetsSet ? `${c.targetsMet} of ${c.targetsSet} targets met` : 'No targets set for the year'}
                        </Typography>
                        <Typography variant="body2" color={c.attention.length ? 'warning.dark' : 'text.secondary'}>
                          {c.attention.length ? `${c.attention.length} thing(s) need attention` : 'Nothing needs attention'}
                        </Typography>
                      </>
                    )}
                  </CardContent>
                </Card>
              </Grid>
            ))}
          </Grid>

          <Card>
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell sx={{ minWidth: 200 }}>Figure</TableCell>
                    {g.colleges.map((c) => <TableCell key={c.tenantId} align="right" sx={{ fontWeight: c.current ? 700 : undefined }}>{c.code}</TableCell>)}
                    <TableCell align="right">Group</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {g.kpis.map((k) => (
                    <TableRow key={k.key}>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{k.label}</Typography>
                        <Typography variant="caption" color="text.secondary">{k.hint}</Typography>
                      </TableCell>
                      {g.colleges.map((c) => {
                        const v = c.kpis.find((x) => x.key === k.key);
                        return (
                          <TableCell key={c.tenantId} align="right" sx={{ whiteSpace: 'nowrap' }}>
                            {v ? (
                              <Tooltip title={v.target != null ? `${WORD[v.status]}: target ${fmt(v.target, v.unit)}` : WORD.NONE}>
                                <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 0.75 }}>
                                  {fmt(v.actual, v.unit)}
                                  <Box component="span" sx={{ width: 8, height: 8, borderRadius: '50%', bgcolor: DOT[v.status], border: v.status === 'NONE' ? '1px solid' : 0, borderColor: 'divider' }} />
                                </Box>
                              </Tooltip>
                            ) : '—'}
                          </TableCell>
                        );
                      })}
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap', fontWeight: 600 }}>
                        {k.key in g.totals ? fmt(g.totals[k.key], k.unit) : '—'}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
            <CardContent sx={{ pt: 1 }}>
              <Typography variant="caption" color="text.secondary">
                The dot shows each figure against that college&apos;s own target: green on target, amber close, red off target, hollow no target. The group&apos;s column adds up counts and amounts; rates are not added.
              </Typography>
            </CardContent>
          </Card>

          <Box>
            <Typography variant="h6" gutterBottom>Needs attention</Typography>
            <Grid container spacing={1.5}>
              {g.colleges.map((c) => (
                <Grid key={c.tenantId} size={{ xs: 12, md: 6 }}>
                  <Card variant="outlined" sx={{ height: '100%' }}>
                    <CardContent>
                      <Typography fontWeight={700} gutterBottom>{c.name}</Typography>
                      {c.attention.length === 0 && <Typography variant="body2" color="text.secondary">Nothing needs attention.</Typography>}
                      <Stack spacing={0.75}>
                        {c.attention.map((a) => (
                          <Alert key={a.key} severity={a.severity} sx={{ py: 0 }}>
                            <strong>{`${a.title}: ${a.count}`}</strong>
                            <Typography variant="caption" display="block">{a.detail}</Typography>
                          </Alert>
                        ))}
                      </Stack>
                    </CardContent>
                  </Card>
                </Grid>
              ))}
            </Grid>
          </Box>
        </Stack>
      )}
    </Box>
  );
}
