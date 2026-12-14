import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import { Box, Chip, Stack, TextField, Tooltip, type TextFieldProps } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type ChangeEvent, useEffect, useMemo, useRef } from 'react';
import { api } from '../api/client';
import { trackRemark, untrackRemark } from '../api/remarks';

interface Suggestion { text: string; source: 'RECORD' | 'USED' | 'COMMON'; uses: number }
type Ctx = Record<string, string | number | boolean | string[] | null | undefined>;

const SOURCE: Record<Suggestion['source'], string> = {
  RECORD: 'From this record',
  USED: 'Used before at this college',
  COMMON: 'Common remark',
};

/**
 * b186: a remark, reason or note field with built-in suggestions under it, worked out inside CIMS (nothing is sent outside):
 * from the record ({@code context}), from the remarks staff of the college used most in this field, and common ones. A click
 * puts the suggestion in the field (added after what is there); the cross stops offering it. Remarks that go out with a saved
 * form are remembered.
 */
export function RemarkField({ field, context, ...props }: TextFieldProps & { field: string; context?: Ctx }) {
  const qc = useQueryClient();
  const id = useRef(Symbol(field)).current;
  const value = String(props.value ?? '');
  const query = useMemo(() => {
    const q = new URLSearchParams({ field });
    Object.entries(context ?? {}).forEach(([k, v]) => {
      if (v !== undefined && v !== null && v !== '') q.set(k, Array.isArray(v) ? v.join('|') : String(v));
    });
    return q.toString();
  }, [field, context]);
  const s = useQuery({
    queryKey: ['staff', 'remarks', query],
    queryFn: () => api<Suggestion[]>(`/api/remarks/suggestions?${query}`, { realm: 'staff' }),
    staleTime: 5 * 60_000,
    enabled: !props.disabled,
  });
  const hide = useMutation({
    mutationFn: (text: string) => api('/api/remarks/hide', { realm: 'staff', method: 'POST', body: { field, text } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'remarks'] }),
  });
  useEffect(() => { trackRemark(id, field, value); }, [id, field, value]);
  useEffect(() => () => untrackRemark(id), [id]);

  const put = (text: string) => {
    const cur = value.trim();
    const next = !cur ? text : cur.toLowerCase().includes(text.toLowerCase()) ? cur : `${cur}${/[.!?]$/.test(cur) ? ' ' : '. '}${text}`;
    props.onChange?.({ target: { value: next } } as ChangeEvent<HTMLInputElement>);
  };
  const list = (s.data ?? []).filter((x) => !value.toLowerCase().includes(x.text.trim().toLowerCase()));
  return (
    <Box data-no-predict sx={props.fullWidth === false ? undefined : { width: '100%' }}>
      <TextField {...props} />
      {!props.disabled && list.length > 0 && (
        <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap" alignItems="center" sx={{ mt: 0.75 }}>
          <Tooltip title="Suggestions worked out by CIMS from this record and from remarks used before at this college. Click to use one, then edit.">
            <AutoAwesomeIcon fontSize="small" color="primary" sx={{ mr: 0.25 }} aria-label="Suggestions" />
          </Tooltip>
          {list.map((x) => (
            <Tooltip key={x.text} title={x.source === 'USED' ? `${SOURCE.USED} (${x.uses} times)` : SOURCE[x.source]}>
              <Chip size="small" variant="outlined" color={x.source === 'RECORD' ? 'primary' : 'default'} label={x.text} onClick={() => put(x.text)}
                onDelete={x.source === 'RECORD' ? undefined : () => hide.mutate(x.text)}
                sx={{ maxWidth: '100%', height: 'auto', py: 0.25, '& .MuiChip-label': { whiteSpace: 'normal' }, fontWeight: 500 }} />
            </Tooltip>
          ))}
        </Stack>
      )}
    </Box>
  );
}
