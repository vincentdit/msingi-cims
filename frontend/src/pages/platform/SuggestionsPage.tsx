import {
  Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { STATUS_LABEL, SuggestionCard, type Suggestion } from '../../components/SuggestionsBox';
import { platform } from './shared';

/** b155: suggestions from the institutions' executives to Msingi Technologies, answered here; the college sees the answer. */
export default function PlatformSuggestionsPage() {
  const qc = useQueryClient();
  const [status, setStatus] = useState('OPEN');
  const q = useQuery({ queryKey: ['platform', 'suggestions'], queryFn: () => api<{ rows: Suggestion[]; counts: Record<string, number> }>('/api/platform/suggestions', platform) });
  const [answering, setAnswering] = useState<Suggestion | null>(null);
  const [next, setNext] = useState<Suggestion['status']>('ANSWERED');
  const [text, setText] = useState('');
  const answer = useMutation({
    mutationFn: () => api<Suggestion>(`/api/platform/suggestions/${answering!.id}`, { ...platform, method: 'PUT', body: { status: next, response: text } }),
    onSuccess: () => { setAnswering(null); qc.invalidateQueries({ queryKey: ['platform', 'suggestions'] }); },
  });
  const c = q.data?.counts ?? {};
  const rows = (q.data?.rows ?? []).filter((r) => status === 'ALL' || (status === 'OPEN' ? r.status === 'NEW' || r.status === 'IN_REVIEW' : r.status === status));
  return (
    <Box>
      <PageTitle title="Suggestions" subtitle="What the institutions' executives suggest to Msingi Technologies about CIMS, training and support. The answer shows on the college's Executive page." />
      <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
        {([['OPEN', `Waiting (${(c.NEW ?? 0) + (c.IN_REVIEW ?? 0)})`], ['ANSWERED', `Answered (${c.ANSWERED ?? 0})`], ['CLOSED', `Closed (${c.CLOSED ?? 0})`], ['ALL', 'All']] as const)
          .map(([k, l]) => <Chip key={k} label={l} color={status === k ? 'primary' : 'default'} onClick={() => setStatus(k)} />)}
      </Stack>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {q.data && rows.length === 0 && <Typography variant="body2" color="text.secondary">No suggestions here.</Typography>}
      <Stack spacing={1.5}>
        {rows.map((s) => (
          <Box key={s.id}>
            <Typography variant="caption" color="text.secondary">{`${s.institutionName} (${s.institutionCode})`}</Typography>
            <SuggestionCard s={s} showFrom action={
              <Button size="small" variant={s.status === 'NEW' || s.status === 'IN_REVIEW' ? 'contained' : 'outlined'}
                onClick={() => { setAnswering(s); setNext(s.status === 'NEW' ? 'ANSWERED' : s.status); setText(s.response ?? ''); answer.reset(); }}>
                {s.response ? 'Change answer' : 'Answer'}</Button>} />
          </Box>
        ))}
      </Stack>
      <Dialog open={!!answering} onClose={() => setAnswering(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{answering ? `${answering.refNo}: ${answering.subject}` : ''}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', mb: 2 }} color="text.secondary">{answering?.body}</Typography>
          <ErrorAlert error={answer.error} />
          <Stack spacing={2}>
            <TextField select size="small" label="Status" value={next} onChange={(e) => setNext(e.target.value as Suggestion['status'])} sx={{ maxWidth: 240 }}>
              {(['IN_REVIEW', 'ANSWERED', 'CLOSED'] as const).map((k) => <MenuItem key={k} value={k}>{STATUS_LABEL[k]}</MenuItem>)}
            </TextField>
            <TextField label="Answer the college will read" multiline minRows={4} value={text} onChange={(e) => setText(e.target.value)} inputProps={{ maxLength: 4000 }} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAnswering(null)}>Cancel</Button>
          <Button variant="contained" disabled={answer.isPending || (next === 'ANSWERED' && !text.trim())} onClick={() => answer.mutate()}>Save</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
