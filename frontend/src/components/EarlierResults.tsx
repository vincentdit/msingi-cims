import { Box, Card, CardContent, Table, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { TableBody } from './PagedTableBody';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api, formatDate, type Realm } from '../api/client';

interface Semester {
  academicYear: string; semester: number; yearOfStudy: number; gpa?: number; cgpa?: number; decision?: string;
  source?: 'IMPORT' | 'NACTVET'; ntaLevel?: string; fetchedAt?: string;
  modules: { code: string; title: string; credits?: number; marks?: number; grade?: string; points?: number; ca?: number; se?: number; seConfirmed?: boolean;
    caItems?: Record<string, number>; written?: number; practical?: number }[];
}

/** Results from before CIMS, brought in by data migration (BR-39). Shows nothing when there are none. */
export default function EarlierResults({ path, realm }: { path: string; realm: Realm }) {
  const { t } = useTranslation();
  const q = useQuery({ queryKey: ['earlier-results', path], queryFn: () => api<Semester[]>(path, { realm }) });
  if (!q.data?.length) return null;
  const fromNactvet = q.data.some((s) => s.source === 'NACTVET');
  return (
    <Card sx={{ borderRadius: realm === 'staff' ? undefined : 3 }}>
      <CardContent>
        <Typography variant="h6">{t('earlier.title')}</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>{t('earlier.intro')}</Typography>
        {q.data.map((s) => (
          <Box key={`${s.academicYear}-${s.semester}`} sx={{ mt: 1.5 }}>
            <Typography sx={{ fontWeight: 600 }}>
              {s.academicYear} · {t('earlier.semester', { n: s.semester })} · {t('earlier.year', { n: s.yearOfStudy })}
              {s.ntaLevel ? ` · ${s.ntaLevel}` : ''}
              {s.gpa != null ? ` · GPA ${s.gpa}` : ''}{s.cgpa != null ? ` · CGPA ${s.cgpa}` : ''}{s.decision ? ` · ${once(s.decision)}` : ''}
            </Typography>
            {s.source === 'NACTVET' && (
              <Typography variant="caption" color="text.secondary">{t('earlier.fromNactvet', { date: s.fetchedAt ? formatDate(s.fetchedAt) : '' })}
                {s.modules.some((m) => m.se != null && m.seConfirmed === false) ? ` ${t('earlier.unconfirmed')}` : ''}</Typography>
            )}
            <Table size="small">
              <TableHead><TableRow><TableCell>{t('earlier.module')}</TableCell><TableCell align="right">{t('earlier.credits')}</TableCell>
                {fromNactvet && <><TableCell align="right">CA</TableCell><TableCell align="right">SE</TableCell></>}
                <TableCell align="right">{t('earlier.marks')}</TableCell><TableCell>{t('earlier.grade')}</TableCell></TableRow></TableHead>
              <TableBody>
                {s.modules.map((m) => (
                  <TableRow key={m.code}><TableCell>{m.code} {m.title}
                    {parts(m) && <Typography variant="caption" color="text.secondary" display="block">{parts(m)}</Typography>}</TableCell><TableCell align="right">{m.credits ?? '—'}</TableCell>
                    {fromNactvet && <><TableCell align="right">{m.ca ?? '—'}</TableCell><TableCell align="right">{m.se ?? '—'}{m.se != null && m.seConfirmed === false ? ' *' : ''}</TableCell></>}
                    <TableCell align="right">{m.marks ?? '—'}</TableCell><TableCell>{m.grade ?? '—'}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        ))}
      </CardContent>
    </Card>
  );
}

/** A decision NACTVET gave as class and status, each said once ("PASS · PASS" is "PASS"). */
function once(decision: string) {
  const seen: string[] = [];
  for (const p of decision.split(' · ')) if (!seen.some((x) => x.toUpperCase() === p.trim().toUpperCase())) seen.push(p.trim());
  return seen.join(' · ');
}

/** The parts of a module's marks NACTVET gives: coursework items, then the written and practical papers in per cent (b115). */
function parts(m: { caItems?: Record<string, number>; written?: number; practical?: number }) {
  const items = Object.entries(m.caItems ?? {}).map(([k, v]) => `${k} ${v}`);
  if (m.written != null) items.push(`Written ${m.written}%`);
  if (m.practical != null) items.push(`Practical ${m.practical}%`);
  return items.join(' · ');
}
