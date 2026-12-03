import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, FormControlLabel, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../api/client';
import type { Realm } from '../api/client';
import { ErrorAlert, Loading } from './common';

/** b155: a suggestion for improvement, as the sender, management and Msingi see it. */
export interface Suggestion {
  id: number; refNo: string; audience: 'MANAGEMENT' | 'MSINGI'; fromKind: 'STAFF' | 'STUDENT' | 'FAMILY'; fromName: string; anonymous: boolean;
  category: string; subject: string; body: string; status: 'NEW' | 'IN_REVIEW' | 'ANSWERED' | 'CLOSED'; response?: string | null;
  respondedByName?: string | null; respondedAt?: string | null; createdAt: string; institutionCode: string; institutionName: string;
}

export const MANAGEMENT_CATEGORIES: [string, string][] = [
  ['ACADEMIC', 'Teaching and learning'], ['FACILITIES', 'Buildings, rooms and equipment'], ['SERVICES', 'Services and offices'],
  ['FEES', 'Fees and payments'], ['WELFARE', 'Welfare, hostels and health'], ['ICT', 'ICT and internet'], ['GOVERNANCE', 'Management and communication'],
  ['OTHER', 'Something else'],
];
export const MSINGI_CATEGORIES: [string, string][] = [
  ['FEATURE', 'A new feature or improvement'], ['SYSTEM', 'How CIMS works'], ['TRAINING', 'Training and guides'], ['SUPPORT', 'Support from Msingi'],
  ['OTHER', 'Something else'],
];
export const CATEGORY_LABEL: Record<string, string> = Object.fromEntries([...MANAGEMENT_CATEGORIES, ...MSINGI_CATEGORIES]);
export const STATUS_LABEL: Record<Suggestion['status'], string> = { NEW: 'New', IN_REVIEW: 'Being considered', ANSWERED: 'Answered', CLOSED: 'Closed' };
export const STATUS_COLOUR: Record<Suggestion['status'], 'info' | 'warning' | 'success' | 'default'> = { NEW: 'info', IN_REVIEW: 'warning', ANSWERED: 'success', CLOSED: 'default' };

/**
 * Send a suggestion and follow the answers: staff and students (to management), families (to management), executives (to Msingi).
 * `allowAnonymous` lets the sender ask not to be named to management.
 */
export function SuggestionsBox({ realm, sendPath, listPath, categories, allowAnonymous, intro, to }: {
  realm: Realm; sendPath: string; listPath: string; categories: [string, string][]; allowAnonymous: boolean; intro: string; to: string;
}) {
  const qc = useQueryClient();
  const list = useQuery({ queryKey: ['suggestions', realm, listPath], queryFn: () => api<Suggestion[]>(listPath, { realm }) });
  const [category, setCategory] = useState('');
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');
  const [anonymous, setAnonymous] = useState(false);
  const [done, setDone] = useState<string | null>(null);
  const send = useMutation({
    mutationFn: () => api<Suggestion>(sendPath, { realm, method: 'POST', body: { category, subject, body, anonymous } }),
    onSuccess: (s) => {
      setDone(`Thank you. Your suggestion ${s.refNo} was sent to ${to}. The answer will appear below.`);
      setCategory(''); setSubject(''); setBody(''); setAnonymous(false);
      qc.invalidateQueries({ queryKey: ['suggestions', realm, listPath] });
    },
  });
  return (
    <Stack spacing={2}>
      <Card>
        <CardContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>{intro}</Typography>
          {done && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setDone(null)}>{done}</Alert>}
          <ErrorAlert error={send.error} />
          <Stack spacing={2}>
            <TextField select size="small" label="What is it about?" value={category} onChange={(e) => setCategory(e.target.value)} sx={{ maxWidth: 360 }}>
              {categories.map(([k, l]) => <MenuItem key={k} value={k}>{l}</MenuItem>)}
            </TextField>
            <TextField size="small" label="Subject" value={subject} onChange={(e) => setSubject(e.target.value)} inputProps={{ maxLength: 200 }} />
            <TextField label="Your suggestion" multiline minRows={4} value={body} onChange={(e) => setBody(e.target.value)} inputProps={{ maxLength: 4000 }}
              helperText="What could be better, and how. Be specific; it helps the answer." />
            {allowAnonymous && (
              <FormControlLabel control={<Checkbox checked={anonymous} onChange={(e) => setAnonymous(e.target.checked)} />}
                label="Do not show my name to management" />
            )}
            <Box sx={{ textAlign: 'right' }}>
              <Button variant="contained" disabled={send.isPending || !category || subject.trim().length < 3 || body.trim().length < 10} onClick={() => send.mutate()}>
                Send suggestion
              </Button>
            </Box>
          </Stack>
        </CardContent>
      </Card>
      <Typography variant="h6">Sent and answered</Typography>
      <ErrorAlert error={list.error} />
      {list.isLoading && <Loading />}
      {list.data?.length === 0 && <Typography variant="body2" color="text.secondary">Nothing sent yet.</Typography>}
      {list.data?.map((s) => <SuggestionCard key={s.id} s={s} />)}
    </Stack>
  );
}

/** One suggestion with its answer. */
export function SuggestionCard({ s, showFrom, action }: { s: Suggestion; showFrom?: boolean; action?: React.ReactNode }) {
  return (
    <Card variant="outlined">
      <CardContent>
        <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ mb: 1 }}>
          <Chip size="small" color={STATUS_COLOUR[s.status]} label={STATUS_LABEL[s.status]} />
          <Chip size="small" variant="outlined" label={CATEGORY_LABEL[s.category] ?? s.category} />
          <Typography variant="caption" color="text.secondary">
            {`${s.refNo} · ${formatDateTime(s.createdAt)}${showFrom ? ` · ${s.fromName}${s.fromKind === 'STAFF' ? ' (staff)' : s.fromKind === 'STUDENT' ? ' (student)' : ' (family)'}` : ''}`}
          </Typography>
          <Box sx={{ flexGrow: 1 }} />
          {action}
        </Stack>
        <Typography fontWeight={600}>{s.subject}</Typography>
        <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', mt: 0.5 }}>{s.body}</Typography>
        {s.response && (
          <Box sx={{ mt: 1.5, pl: 1.5, borderLeft: 3, borderColor: 'success.main' }}>
            <Typography variant="caption" color="text.secondary">{`Answer from ${s.respondedByName ?? 'management'}${s.respondedAt ? `, ${formatDateTime(s.respondedAt)}` : ''}`}</Typography>
            <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap' }}>{s.response}</Typography>
          </Box>
        )}
      </CardContent>
    </Card>
  );
}
