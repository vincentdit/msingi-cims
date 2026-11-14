import { MenuItem, TextField } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api/client';
import type { AcademicYear, Intake } from '../api/types';

const staff = { realm: 'staff' as const };

/**
 * The academic year and, always with it, the intake (b101). The intakes offered are those of the chosen year (set with the year
 * since b90), or every intake in use when no year is chosen. Two plain selects, side by side in the caller's grid.
 */
export function useYearsAndIntakes() {
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff), staleTime: 300_000 });
  const intakes = useQuery({ queryKey: ['staff', 'intakes'], queryFn: () => api<Intake[]>('/api/academic/intakes', staff), staleTime: 300_000 });
  return { years: years.data ?? [], intakes: intakes.data ?? [] };
}

export function YearSelect({ value, onChange, label = 'Academic year', allLabel = 'All years', required = false }: {
  value: string; onChange: (v: string) => void; label?: string; allLabel?: string; required?: boolean;
}) {
  const { years } = useYearsAndIntakes();
  return (
    <TextField select fullWidth size="small" label={label} value={value} onChange={(e) => onChange(e.target.value)}
      slotProps={{ select: { displayEmpty: !required }, inputLabel: { shrink: true } }}>
      {!required && <MenuItem value="">{allLabel}</MenuItem>}
      {years.map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}{y.current ? ' (current)' : ''}</MenuItem>)}
    </TextField>
  );
}

export function IntakeSelect({ yearId, value, onChange, label = 'Intake' }: {
  yearId?: string; value: string; onChange: (v: string) => void; label?: string;
}) {
  const { years, intakes } = useYearsAndIntakes();
  const ofYear = years.find((y) => String(y.id) === yearId)?.intakes ?? [];
  const options = ofYear.length
    ? ofYear.map((i) => ({ id: i.intakeId, name: i.name }))
    : intakes.filter((i) => i.active).map((i) => ({ id: i.id, name: i.name }));
  return (
    <TextField select fullWidth size="small" label={label} value={options.some((o) => String(o.id) === value) ? value : ''}
      onChange={(e) => onChange(e.target.value)} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
      <MenuItem value="">All intakes</MenuItem>
      {options.map((o) => <MenuItem key={o.id} value={String(o.id)}>{o.name}</MenuItem>)}
    </TextField>
  );
}
