import { Autocomplete, Box, Chip, ListSubheader, TextField, Typography } from '@mui/material';
import type { SxProps, Theme } from '@mui/material/styles';
import type { Programme } from '../api/types';
import { programmeLabel } from './programmeCodes';

/** The code people see for a programme (NACTVET's category code), empty when there is none to show. */
function shownCode(p: Programme): string {
  const full = programmeLabel(p.displayCode ?? p.code, null);
  return full === (p.displayCode ?? p.code) && /^N[0-9A-F]{4,25}(-\d+)?$/.test(full) ? '' : full;
}

function groupOf(p: Programme): string {
  return `${p.awardFamily ?? 'NTA'} Level ${p.awardLevel ?? '?'}`;
}

/**
 * b330: choosing a programme to filter by (or "All programmes"). A long list in a plain menu ran off the dialog and was hard to read:
 * here it is searchable by code or name, grouped by award level, each programme with its code as a tag and its full name wrapping,
 * in a list wider than the field but never wider than the screen.
 */
export default function ProgrammeFilter({ programmes, value, onChange, label = 'Programme', disabled, sx, onlyActive }: {
  programmes: Programme[] | undefined;
  /** the programme's id as a string; '' for all programmes */
  value: string;
  onChange: (id: string) => void;
  label?: string;
  disabled?: boolean;
  sx?: SxProps<Theme>;
  onlyActive?: boolean;
}) {
  const list = [...(programmes ?? [])]
    .filter((p) => !onlyActive || p.active !== false)
    .sort((a, b) => (a.awardFamily ?? '').localeCompare(b.awardFamily ?? '') || (a.awardLevel ?? 0) - (b.awardLevel ?? 0) || a.name.localeCompare(b.name));
  const selected = list.find((p) => String(p.id) === value) ?? null;

  return (
    <Autocomplete
      size="small"
      fullWidth
      disabled={disabled}
      options={list}
      value={selected}
      onChange={(_, p) => onChange(p ? String(p.id) : '')}
      groupBy={groupOf}
      getOptionLabel={(p) => programmeLabel(shownCode(p), p.name)}
      isOptionEqualToValue={(a, b) => a.id === b.id}
      filterOptions={(opts, { inputValue }) => {
        const q = inputValue.trim().toLowerCase();
        return q ? opts.filter((p) => `${shownCode(p)} ${p.name} ${p.awardName ?? ''}`.toLowerCase().includes(q)) : opts;
      }}
      noOptionsText="No programme matches"
      sx={sx}
      slotProps={{
        popper: {
          placement: 'bottom-start',
          sx: { minWidth: 'min(560px, calc(100vw - 32px))', maxWidth: 'calc(100vw - 32px)' },
        },
        paper: { elevation: 8, sx: { borderRadius: 2, mt: 0.5, border: 1, borderColor: 'divider' } },
        listbox: { sx: { maxHeight: 'min(420px, 55vh)', py: 0 } },
      }}
      renderGroup={(params) => (
        <li key={params.key}>
          <ListSubheader sx={{ lineHeight: '32px', bgcolor: 'grey.100', color: 'primary.main', fontWeight: 700, fontSize: 12, letterSpacing: 0.4, textTransform: 'uppercase' }}>
            {params.group}
          </ListSubheader>
          <Box component="ul" sx={{ p: 0 }}>{params.children}</Box>
        </li>
      )}
      renderOption={({ key, ...props }, p) => (
        <Box component="li" key={key} {...props}
          sx={{ display: 'flex', alignItems: 'flex-start !important', gap: 1.25, py: '8px !important', borderBottom: 1, borderColor: 'divider' }}>
          {shownCode(p) && (
            <Chip label={shownCode(p)} size="small" variant="outlined" color="primary"
              sx={{ fontFamily: 'monospace', fontWeight: 700, minWidth: 74, flexShrink: 0, mt: '1px' }} />
          )}
          <Box sx={{ minWidth: 0 }}>
            <Typography variant="body2" sx={{ fontWeight: 500, whiteSpace: 'normal', lineHeight: 1.35 }}>{p.name}</Typography>
            {p.active === false && <Typography variant="caption" color="text.secondary">Not running</Typography>}
          </Box>
        </Box>
      )}
      renderInput={(params) => (
        <TextField {...params} label={label} placeholder="All programmes"
          InputLabelProps={{ ...params.InputLabelProps, shrink: true }} />
      )}
    />
  );
}
