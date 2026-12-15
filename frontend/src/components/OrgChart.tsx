import ZoomInIcon from '@mui/icons-material/ZoomIn';
import ZoomOutIcon from '@mui/icons-material/ZoomOut';
import FitIcon from '@mui/icons-material/FitScreen';
import { Box, Chip, IconButton, Stack, Tooltip, Typography } from '@mui/material';
import { useCallback, useLayoutEffect, useRef, useState } from 'react';
import type { OrgPosition, OrgUnit } from '../api/types';

export const UNIT_KIND: Record<string, { label: string; colour: string }> = {
  BOARD: { label: 'Board', colour: '#0F1B2D' },
  COMMITTEE: { label: 'Committee', colour: '#5E35B1' },
  OFFICE: { label: 'Office', colour: '#1E4E8C' },
  DIRECTORATE: { label: 'Directorate', colour: '#00695C' },
  FACULTY: { label: 'Faculty', colour: '#AD6800' },
  DEPARTMENT: { label: 'Department', colour: '#2E7D32' },
  UNIT: { label: 'Unit', colour: '#455A64' },
  SECTION: { label: 'Section', colour: '#6D4C41' },
  CAMPUS: { label: 'Campus', colour: '#C62828' },
};

export function holderText(p: OrgPosition) {
  if (!p.holder) return 'Vacant';
  return p.acting ? `${p.holder} (acting)` : p.holder;
}

/** The units under a unit, line units first, the advisory ones (committees beside it) apart. */
const split = (u: OrgUnit) => ({ line: u.children.filter((c) => !c.advisory), advisory: u.children.filter((c) => c.advisory) });

function UnitBox({ u, selected, onSelect }: { u: OrgUnit; selected?: number | null; onSelect?: (u: OrgUnit) => void }) {
  const k = UNIT_KIND[u.kind] ?? UNIT_KIND.UNIT;
  const head = u.positions.find((p) => p.head) ?? u.positions[0];
  const others = u.positions.length - (head ? 1 : 0);
  const on = selected === u.id;
  return (
    <Box role={onSelect ? 'button' : undefined} tabIndex={onSelect ? 0 : undefined} onClick={() => onSelect?.(u)}
      onKeyDown={(e) => { if (onSelect && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); onSelect(u); } }}
      sx={{ display: 'inline-block', width: 196, px: 1.25, pt: 0.9, pb: 1, bgcolor: 'background.paper', borderRadius: 2, textAlign: 'center',
        border: 1, borderStyle: u.advisory ? 'dashed' : 'solid', borderColor: on ? 'secondary.main' : 'grey.300',
        borderTop: `4px ${u.advisory ? 'dashed' : 'solid'} ${k.colour}`, outline: on ? '2px solid' : 'none', outlineColor: 'secondary.main',
        boxShadow: on ? '0 6px 18px rgba(15,27,45,.18)' : '0 1px 3px rgba(15,27,45,.10)', cursor: onSelect ? 'pointer' : 'default', verticalAlign: 'top',
        transition: 'box-shadow .15s, transform .15s',
        '&:hover': onSelect ? { boxShadow: '0 6px 18px rgba(15,27,45,.16)', transform: 'translateY(-1px)' } : undefined,
        '&:focus-visible': { outline: '3px solid', outlineColor: 'secondary.main' }, '@media print': { boxShadow: 'none' } }}>
      <Typography sx={{ fontSize: 9.5, letterSpacing: 0.8, textTransform: 'uppercase', color: k.colour, fontWeight: 700 }}>{k.label}</Typography>
      <Typography sx={{ fontWeight: 700, fontSize: 13, lineHeight: 1.25, mt: 0.25 }}>{u.name}</Typography>
      {head && (
        <Box sx={{ mt: 0.6, pt: 0.6, borderTop: 1, borderColor: 'grey.200' }}>
          <Typography sx={{ fontSize: 11.5, color: 'text.secondary', lineHeight: 1.2 }}>{head.title}</Typography>
          {head.holder
            ? <Typography sx={{ fontSize: 12.5, fontWeight: 600, lineHeight: 1.25 }}>{holderText(head)}</Typography>
            : <Box component="span" sx={{ display: 'inline-block', mt: 0.4, px: 0.9, borderRadius: 5, fontSize: 11, fontWeight: 700, lineHeight: '18px',
              color: 'warning.dark', bgcolor: 'rgba(237,108,2,.10)' }}>Vacant</Box>}
        </Box>
      )}
      {others > 0 && <Typography sx={{ fontSize: 11, color: 'text.secondary', mt: 0.25 }}>{`+${others} more`}</Typography>}
    </Box>
  );
}

const LINE = '2px solid';
const LINE_COLOUR = 'grey.400';
const DROP = '20px';

/** b389: a unit has units of its own under it (a branch), or none (a leaf). */
const hasBranch = (u: OrgUnit) => u.children.length > 0;

/**
 * b389: three or more units with nothing under them hang from one line below their unit, two to a row (one on each side), instead of
 * one long row: the chart stays narrow. Units with units of their own follow in a row under it.
 */
function Spine({ leaves, more, selected, onSelect }: { leaves: OrgUnit[]; more: boolean; selected?: number | null; onSelect?: (u: OrgUnit) => void }) {
  const rows: [OrgUnit, OrgUnit | undefined][] = [];
  for (let i = 0; i < leaves.length; i += 2) rows.push([leaves[i], leaves[i + 1]]);
  return (
    <Box sx={{ width: 'max-content', mx: 'auto' }}>
      {rows.map(([l, r], i) => {
        const first = i === 0;
        const last = i === rows.length - 1;
        const gap = first ? DROP : '12px';
        return (
          <Box key={l.id} sx={{ display: 'grid', gridTemplateColumns: '1fr 44px 1fr', alignItems: 'center', pt: gap }}>
            <Box sx={{ display: 'flex', justifyContent: 'flex-end' }}><UnitBox u={l} selected={selected} onSelect={onSelect} /></Box>
            <Box sx={{ position: 'relative', alignSelf: 'stretch',
              // the line down the middle, from the row above (or the unit) to this row, and on unless this is the end
              '&::before': { content: '""', position: 'absolute', left: 'calc(50% - 1px)', top: `-${gap}`, bottom: last && !more ? '50%' : 0, borderLeft: LINE, borderColor: LINE_COLOUR },
              // the joins to the units on either side
              '&::after': { content: '""', position: 'absolute', top: 'calc(50% - 1px)', left: 0, right: r ? 0 : '50%', borderTop: LINE, borderColor: LINE_COLOUR } }} />
            <Box sx={{ display: 'flex', justifyContent: 'flex-start' }}>{r && <UnitBox u={r} selected={selected} onSelect={onSelect} />}</Box>
          </Box>
        );
      })}
    </Box>
  );
}

/** One unit and everything under it, drawn as a top-down organisation chart (lines join a unit to the units under it). */
function Branch({ u, selected, onSelect }: { u: OrgUnit; selected?: number | null; onSelect?: (u: OrgUnit) => void }) {
  const { line, advisory } = split(u);
  const leaves = line.filter((c) => !hasBranch(c));
  const compact = leaves.length >= 3;
  const row = compact ? line.filter(hasBranch) : line;
  return (
    <Box component="li" sx={{ listStyle: 'none', position: 'relative', textAlign: 'center', px: 1, pt: DROP,
      // the horizontal line to the siblings, and the drop to this unit
      '&::before, &::after': { content: '""', position: 'absolute', top: 0, right: '50%', width: '50%', height: DROP, borderTop: LINE, borderColor: LINE_COLOUR },
      '&::after': { right: 'auto', left: '50%', borderLeft: LINE, borderLeftColor: LINE_COLOUR, ml: '-1px' },
      '&:only-child::before, &:only-child::after': { display: 'none' },
      '&:only-child': { pt: 0 },
      '&:first-of-type::before, &:last-of-type::after': { border: 0 },
      '&:last-of-type::before': { borderRight: LINE, borderRightColor: LINE_COLOUR, borderTopRightRadius: 8, mr: '-1px' },
      '&:first-of-type::after': { borderTopLeftRadius: 8 },
    }}>
      <Stack direction="row" spacing={1.5} justifyContent="center" alignItems="center">
        {/* an invisible copy of the advisory column on the left keeps the unit itself centred over the units under it */}
        {advisory.length > 0 && (
          <Stack spacing={1} aria-hidden sx={{ visibility: 'hidden', pr: 1.5 }}>
            {advisory.map((a) => <UnitBox key={a.id} u={a} />)}
          </Stack>
        )}
        <UnitBox u={u} selected={selected} onSelect={onSelect} />
        {advisory.length > 0 && (
          <Stack spacing={1} sx={{ position: 'relative', pl: 1.5, borderLeft: '2px dashed', borderColor: LINE_COLOUR }}>
            {advisory.map((a) => <UnitBox key={a.id} u={a} selected={selected} onSelect={onSelect} />)}
          </Stack>
        )}
      </Stack>
      {compact && <Spine leaves={leaves} more={row.length > 0} selected={selected} onSelect={onSelect} />}
      {row.length > 0 && (
        <Box component="ul" sx={{ position: 'relative', display: 'flex', justifyContent: 'center', p: 0, pt: DROP, m: 0,
          '&::before': { content: '""', position: 'absolute', top: 0, left: 'calc(50% - 1px)', height: DROP, borderLeft: LINE, borderColor: LINE_COLOUR } }}>
          {row.map((c) => <Branch key={c.id} u={c} selected={selected} onSelect={onSelect} />)}
        </Box>
      )}
    </Box>
  );
}

/** The organisation chart: fitted to the width of the screen at first, zoomable, and scrolls sideways when zoomed in. */
export function OrgChart({ roots, selected, onSelect }: { roots: OrgUnit[]; selected?: number | null; onSelect?: (u: OrgUnit) => void }) {
  const [zoom, setZoom] = useState(1);
  const frame = useRef<HTMLDivElement>(null);
  const chart = useRef<HTMLDivElement>(null);
  const zoomNow = useRef(1);
  zoomNow.current = zoom;
  const fit = useCallback(() => {
    const f = frame.current;
    const c = chart.current;
    if (!f || !c) return;
    const natural = c.getBoundingClientRect().width / zoomNow.current;
    const room = f.clientWidth - 32;
    setZoom(natural > room ? Math.max(0.4, Math.floor((room / natural) * 100) / 100) : 1);
  }, []);
  // b389: the whole chart in view when it opens (and when units are added or removed)
  useLayoutEffect(() => { fit(); }, [fit, roots]);
  const KINDS = Object.entries(UNIT_KIND).filter(([k]) => used(roots).has(k));
  return (
    <Box sx={{ position: 'relative' }}>
      <Stack direction="row" spacing={0.5} sx={{ position: 'absolute', right: 8, top: 8, zIndex: 1, bgcolor: 'background.paper', borderRadius: 1, boxShadow: 1,
        '@media print': { display: 'none' } }}>
        <Tooltip title="Zoom out"><span><IconButton size="small" disabled={zoom <= 0.4} onClick={() => setZoom((z) => Math.max(0.4, Math.round((z - 0.1) * 100) / 100))}><ZoomOutIcon fontSize="small" /></IconButton></span></Tooltip>
        <Chip size="small" label={`${Math.round(zoom * 100)}%`} onClick={() => setZoom(1)} sx={{ alignSelf: 'center' }} />
        <Tooltip title="Zoom in"><span><IconButton size="small" disabled={zoom >= 1.3} onClick={() => setZoom((z) => Math.min(1.3, Math.round((z + 0.1) * 100) / 100))}><ZoomInIcon fontSize="small" /></IconButton></span></Tooltip>
        <Tooltip title="Fit to the screen"><IconButton size="small" onClick={fit}><FitIcon fontSize="small" /></IconButton></Tooltip>
      </Stack>
      <Box ref={frame} sx={{ overflow: 'auto', pt: 6, pb: 4, px: 2, borderRadius: 3, border: 1, borderColor: 'grey.200', bgcolor: '#F7F9FC',
        backgroundImage: 'radial-gradient(circle, rgba(15,27,45,.07) 1px, transparent 1.2px)', backgroundSize: '18px 18px',
        '@media print': { overflow: 'visible', bgcolor: 'transparent', backgroundImage: 'none', border: 0 } }}>
        <Box sx={{ zoom, width: 'max-content', minWidth: '100%', mx: 'auto' }}>
          <Box ref={chart} component="ul" sx={{ display: 'flex', justifyContent: 'center', p: 0, m: 0, width: 'max-content', mx: 'auto' }}>
            {roots.map((r) => <Branch key={r.id} u={r} selected={selected} onSelect={onSelect} />)}
          </Box>
        </Box>
        <Stack direction="row" spacing={2} useFlexGap flexWrap="wrap" justifyContent="center" sx={{ mt: 3 }}>
          {KINDS.map(([k, v]) => (
            <Stack key={k} direction="row" spacing={0.75} alignItems="center">
              <Box sx={{ width: 14, height: 4, borderRadius: 2, bgcolor: v.colour }} />
              <Typography variant="caption" color="text.secondary">{v.label}</Typography>
            </Stack>
          ))}
          {usedAdvisory(roots) && (
            <Stack direction="row" spacing={0.75} alignItems="center">
              <Box sx={{ width: 14, borderTop: '2px dashed', borderColor: 'grey.500' }} />
              <Typography variant="caption" color="text.secondary">Advisory (beside, not in line)</Typography>
            </Stack>
          )}
        </Stack>
      </Box>
    </Box>
  );
}

function used(units: OrgUnit[], out = new Set<string>()): Set<string> {
  units.forEach((u) => { out.add(u.kind); used(u.children, out); });
  return out;
}

function usedAdvisory(units: OrgUnit[]): boolean {
  return units.some((u) => u.advisory || usedAdvisory(u.children));
}

/** The same structure as an indented list: easier on a phone, and for reading every position. */
export function OrgList({ roots, selected, onSelect, depth = 0 }: { roots: OrgUnit[]; selected?: number | null; onSelect?: (u: OrgUnit) => void; depth?: number }) {
  return (
    <Stack spacing={0.75}>
      {roots.map((u) => {
        const k = UNIT_KIND[u.kind] ?? UNIT_KIND.UNIT;
        return (
          <Box key={u.id}>
            <Box onClick={() => onSelect?.(u)} sx={{ ml: depth * 2.5, pl: 1.5, py: 0.75, borderLeft: 4, borderLeftColor: k.colour, borderRadius: 0.5,
              bgcolor: selected === u.id ? 'action.selected' : 'background.paper', cursor: onSelect ? 'pointer' : 'default', '&:hover': onSelect ? { bgcolor: 'action.hover' } : undefined }}>
              <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                <Typography sx={{ fontWeight: 700 }}>{u.name}</Typography>
                <Chip size="small" variant="outlined" label={k.label} sx={{ borderColor: k.colour, color: k.colour, height: 20 }} />
                {u.advisory && <Chip size="small" label="Advisory" sx={{ height: 20 }} />}
              </Stack>
              {u.positions.map((p) => (
                <Typography key={p.id} variant="body2" color="text.secondary">
                  {p.title}: <Box component="span" sx={{ color: p.holder ? 'text.primary' : 'warning.main', fontWeight: 600 }}>{holderText(p)}</Box>
                </Typography>
              ))}
            </Box>
            {u.children.length > 0 && <Box sx={{ mt: 0.75 }}><OrgList roots={u.children} selected={selected} onSelect={onSelect} depth={depth + 1} /></Box>}
          </Box>
        );
      })}
    </Stack>
  );
}
