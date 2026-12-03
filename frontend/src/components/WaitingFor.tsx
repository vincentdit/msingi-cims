import HourglassIcon from '@mui/icons-material/HourglassTopOutlined';
import PersonIcon from '@mui/icons-material/PersonOutline';
import { Box, Button, Card, CardContent, Chip, Divider, Popover, Stack, Tooltip, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { api, formatDate } from '../api/client';
import { StaffLink } from './StaffLink';

/** b160: a step with people waiting at it - what they wait for and who gives it, by name. */
export interface Person { name?: string | null; role: string }
export interface Stage {
  key: string; label: string; count: number; waitingFor: string; responsible: string; people: Person[]; external: boolean;
  since?: string | null; link: string;
}
export interface Pipeline { stages: Stage[]; waiting: number }

const staff = { realm: 'staff' as const };

/** Who gives the sign-off: the body, then each person by name and role. */
export function Responsible({ responsible, people, waitingFor, since }: { responsible: string; people: Person[]; waitingFor?: string; since?: string | null }) {
  return (
    <Box sx={{ maxWidth: 380 }}>
      {waitingFor && <Typography variant="body2" sx={{ mb: 0.75 }}>{waitingFor}</Typography>}
      <Typography variant="caption" sx={{ fontWeight: 700, display: 'block' }}>{`Signed off by: ${responsible}`}</Typography>
      {people.length === 0 && responsible !== 'The applicants'
        && <Typography variant="caption" display="block">No one holds this role yet: the administrator gives it under Users &amp; roles.</Typography>}
      {people.map((p) => (
        <Typography key={p.role} variant="caption" display="block" sx={{ display: 'flex', alignItems: 'center', gap: 0.5 }}>
          <PersonIcon sx={{ fontSize: 14 }} />{p.role}
        </Typography>
      ))}
      {since && <Typography variant="caption" display="block" sx={{ mt: 0.75, opacity: 0.8 }}>{`Waiting since ${formatDate(since)}`}</Typography>}
    </Box>
  );
}

/**
 * A chip per step with people waiting: hover shows who gives the sign-off; a click opens the same with a link to the page where it
 * is done.
 */
export function StageChip({ s }: { s: Stage }) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  return (
    <>
      <Tooltip arrow title={<Responsible responsible={s.responsible} people={s.people} waitingFor={s.waitingFor} since={s.since} />}>
        <Chip clickable onClick={(e) => setAnchor(e.currentTarget)} icon={<HourglassIcon />} color={s.external ? 'default' : 'warning'}
          variant={s.external ? 'outlined' : 'filled'} label={`${s.label} · ${s.count}`} sx={{ fontWeight: 600 }} />
      </Tooltip>
      <Popover open={!!anchor} anchorEl={anchor} onClose={() => setAnchor(null)} anchorOrigin={{ vertical: 'bottom', horizontal: 'left' }}>
        <Box sx={{ p: 2 }}>
          <Typography fontWeight={700} gutterBottom>{`${s.label}: ${s.count}`}</Typography>
          <Responsible responsible={s.responsible} people={s.people} waitingFor={s.waitingFor} since={s.since} />
          <Divider sx={{ my: 1.5 }} />
          <Button size="small" variant="contained" component={StaffLink} to={s.link} onClick={() => setAnchor(null)}>Open</Button>
        </Box>
      </Popover>
    </>
  );
}

/** b161: data-import files waiting for a second person, by kind (only the kinds given, or all). */
export function useImportsWaiting(kinds?: string[]) {
  const q = useQuery({ queryKey: ['signoffs', 'imports'], retry: false, queryFn: () => api<Stage[]>('/api/signoffs/imports', staff) });
  return (q.data ?? []).filter((s) => !kinds || kinds.includes(s.key.replace('IMPORT_', '')));
}

/** The steps applicants wait at on their way to becoming students (one window, or all), as chips; nothing when none wait. */
export function AdmissionsWaiting({ windowId, title, extra, more }: { windowId?: string | number; title?: string; extra?: Stage | null; more?: Stage[] }) {
  const q = useQuery({
    queryKey: ['signoffs', 'admissions', windowId ?? 'all'], retry: false,
    queryFn: () => api<Pipeline>(`/api/signoffs/admissions${windowId ? `?windowId=${windowId}` : ''}`, staff),
  });
  const stages = [...(q.data?.stages ?? []), ...(extra && extra.count ? [extra] : []), ...(more ?? [])];
  if (!stages.length) return null;
  return <WaitingStrip title={title ?? 'Waiting for a sign-off or an action'} stages={stages} />;
}

/** Semester registrations waiting for Registry. */
export function useRegistrationsWaiting() {
  return useQuery({ queryKey: ['signoffs', 'registrations'], retry: false, queryFn: () => api<Stage>('/api/signoffs/registrations', staff) }).data;
}

export function WaitingStrip({ title, stages, children }: { title: string; stages: Stage[]; children?: ReactNode }) {
  return (
    <Card variant="outlined" sx={{ mb: 2, borderColor: 'warning.light' }}>
      <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>{title}</Typography>
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
          {stages.map((s) => <StageChip key={s.key} s={s} />)}
        </Stack>
        <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>
          Hover over a step to see who signs it off; click it to open the page where it is done.
        </Typography>
        {children}
      </CardContent>
    </Card>
  );
}
