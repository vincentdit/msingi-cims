import AddIcon from '@mui/icons-material/Add';
import ArrowDownwardIcon from '@mui/icons-material/ArrowDownward';
import ArrowUpwardIcon from '@mui/icons-material/ArrowUpward';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import {
  Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Switch, Tab, Tabs,
  TextField, Tooltip, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';

const staff = { realm: 'staff' as const };

interface Field { code: string; label: string; heading: string; repeats: boolean }
interface Column { field: string; heading: string }
interface Layout {
  kind: string; title: string; columns: Column[]; headingBlock: boolean; sheetName?: string; custom: boolean;
  updatedByName?: string; updatedAt?: string; fields: Field[];
}

const KINDS = [
  { key: 'nactvet-results', label: 'NACTVET results file', example: ['ITU 04101', 'ITU 04102'] },
  { key: 'nva-award', label: 'NVA award list', example: [] as string[] },
];

/**
 * b321: the columns of the files sent to NACTVET. NACTVET has no official template for the results file or the NVA award list
 * yet, and its portal changes what it asks for; the Examinations Office sets the columns to match, with no new CIMS release.
 */
export function ExportLayoutsDialog({ onClose, initial }: { onClose: () => void; initial?: 'nactvet-results' | 'nva-award' }) {
  const [kind, setKind] = useState<string>(initial ?? KINDS[0].key);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>NACTVET file layouts</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Choose the columns of each file NACTVET asks for, in its order and with its headings. Every file downloaded after you save follows this layout.
        </Typography>
        <Tabs value={kind} onChange={(_, v) => setKind(v)} sx={{ mb: 2 }}>
          {KINDS.map((k) => <Tab key={k.key} value={k.key} label={k.label} />)}
        </Tabs>
        <LayoutEditor key={kind} kind={kind} example={KINDS.find((k) => k.key === kind)!.example} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}

function LayoutEditor({ kind, example }: { kind: string; example: string[] }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'export-layout', kind], queryFn: () => api<Layout>(`/api/exams/export-layouts/${kind}`, staff) });
  const [cols, setCols] = useState<Column[]>([]);
  const [block, setBlock] = useState(true);
  const [sheet, setSheet] = useState('');
  const [adding, setAdding] = useState('');
  const [saved, setSaved] = useState(false);
  useEffect(() => {
    if (!q.data) return;
    setCols(q.data.columns);
    setBlock(q.data.headingBlock);
    setSheet(q.data.sheetName ?? '');
  }, [q.data]);
  const done = (l: Layout) => { qc.setQueryData(['staff', 'export-layout', kind], l); setSaved(true); };
  const save = useMutation({
    mutationFn: () => api<Layout>(`/api/exams/export-layouts/${kind}`, { ...staff, method: 'PUT', body: { columns: cols, headingBlock: block, sheetName: sheet.trim() || null } }),
    onSuccess: done,
  });
  const reset = useMutation({ mutationFn: () => api<Layout>(`/api/exams/export-layouts/${kind}`, { ...staff, method: 'DELETE' }), onSuccess: done });
  if (q.isLoading || !q.data) return <><ErrorAlert error={q.error} />{q.isLoading && <Loading />}</>;
  const l = q.data;
  const field = (code: string) => l.fields.find((f) => f.code === code);
  const used = new Set(cols.map((c) => c.field));
  const free = l.fields.filter((f) => f.code === 'BLANK' || !used.has(f.code));
  const move = (i: number, d: number) => {
    const n = [...cols];
    [n[i], n[i + d]] = [n[i + d], n[i]];
    setCols(n);
    setSaved(false);
  };
  const edit = (i: number, heading: string) => { setCols(cols.map((c, j) => (j === i ? { ...c, heading } : c))); setSaved(false); };
  // what the heading row will look like, with example module codes for the per-module columns
  const preview = cols.flatMap((c) => (field(c.field)?.repeats ? (example.length ? example : ['MOD 01']).map((m) => c.heading.replace('{code}', m)) : [c.heading || ' ']));
  return (
    <Stack spacing={1.5}>
      <Alert severity={l.custom ? 'info' : 'success'} sx={{ py: 0.25 }}>
        {l.custom ? `Your college's layout${l.updatedByName ? `, last saved by ${l.updatedByName}` : ''}${l.updatedAt ? ` on ${formatDateTime(l.updatedAt)}` : ''}.`
          : "CIMS's own layout. Change it to match the template NACTVET gives you."}
      </Alert>
      <Stack spacing={1}>
        {cols.map((c, i) => {
          const f = field(c.field);
          return (
            <Stack key={`${c.field}-${i}`} direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
              <Typography variant="body2" sx={{ width: 24, color: 'text.secondary' }}>{i + 1}</Typography>
              <Box sx={{ flex: '1 1 220px', minWidth: 0 }}>
                <Typography variant="body2" sx={{ fontWeight: 600 }}>{f?.label ?? c.field}</Typography>
                {f?.repeats && <Typography variant="caption" color="text.secondary">One column per module: {'{code}'} in the heading becomes the module's code</Typography>}
              </Box>
              <TextField fullWidth={false} size="small" label="Heading in the file" value={c.heading} onChange={(e) => edit(i, e.target.value)}
                placeholder={f?.heading} sx={{ flex: '1 1 200px' }} inputProps={{ maxLength: 80 }} />
              <Stack direction="row" sx={{ flexShrink: 0 }}>
                <Tooltip title="Move up"><span><IconButton size="small" disabled={i === 0} onClick={() => move(i, -1)} aria-label="Move up"><ArrowUpwardIcon fontSize="small" /></IconButton></span></Tooltip>
                <Tooltip title="Move down"><span><IconButton size="small" disabled={i === cols.length - 1} onClick={() => move(i, 1)} aria-label="Move down"><ArrowDownwardIcon fontSize="small" /></IconButton></span></Tooltip>
                <Tooltip title="Remove"><IconButton size="small" onClick={() => { setCols(cols.filter((_, j) => j !== i)); setSaved(false); }} aria-label="Remove column"><DeleteIcon fontSize="small" /></IconButton></Tooltip>
              </Stack>
            </Stack>
          );
        })}
      </Stack>
      <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
        <TextField fullWidth={false} select size="small" label="Add a column" value={adding} onChange={(e) => setAdding(e.target.value)} sx={{ flex: '1 1 260px' }}>
          {free.map((f) => <MenuItem key={f.code} value={f.code}>{f.label}</MenuItem>)}
        </TextField>
        <Button startIcon={<AddIcon />} disabled={!adding} onClick={() => {
          const f = field(adding)!;
          setCols([...cols, { field: f.code, heading: f.heading }]);
          setAdding('');
          setSaved(false);
        }}>Add</Button>
      </Stack>
      <Stack direction="row" spacing={2} alignItems="center" useFlexGap flexWrap="wrap">
        <FormControlLabel control={<Switch checked={block} onChange={(e) => { setBlock(e.target.checked); setSaved(false); }} />}
          label="Start the sheet with the heading block (institution, programme, semester…)" />
        <TextField fullWidth={false} size="small" label="Sheet name (optional)" value={sheet} onChange={(e) => { setSheet(e.target.value); setSaved(false); }}
          inputProps={{ maxLength: 31 }} sx={{ width: 220 }} />
      </Stack>
      <Box>
        <Typography variant="caption" color="text.secondary">The heading row will read:</Typography>
        <Box sx={{ display: 'flex', overflowX: 'auto', border: 1, borderColor: 'divider', borderRadius: 1, mt: 0.5 }} data-grid>
          {preview.map((h, i) => (
            <Box key={i} sx={{ px: 1, py: 0.5, borderRight: 1, borderColor: 'divider', bgcolor: 'action.hover', fontSize: 12, fontWeight: 600, whiteSpace: 'nowrap' }}>{h}</Box>
          ))}
        </Box>
      </Box>
      <ErrorAlert error={save.error ?? reset.error} />
      {saved && !save.isPending && <Alert severity="success" sx={{ py: 0.25 }}>Saved. Files downloaded from now on follow this layout.</Alert>}
      <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
        <Button variant="contained" disabled={save.isPending || !cols.length} onClick={() => save.mutate()}>Save layout</Button>
        {l.custom && <Button color="inherit" disabled={reset.isPending} onClick={() => reset.mutate()}>Back to CIMS's layout</Button>}
      </Stack>
    </Stack>
  );
}
