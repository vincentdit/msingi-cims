import NotificationsIcon from '@mui/icons-material/NotificationsOutlined';
import { Badge, Box, Button, Divider, IconButton, Popover, Stack, Tooltip, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { api, formatDateTime } from '../api/client';

type Notice = { id: number; code: string; bodyEn: string; bodySw: string; createdAt: string; read: boolean };
type Inbox = { unread: number; notices: Notice[] };

/** b349: the applicant's messages from the college (sent by SMS and email), with how many are unread; opening them marks them read. */
export default function ApplicantBell() {
  const { t, i18n } = useTranslation();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const q = useQuery({ queryKey: ['applicant', 'notices'], refetchInterval: 60_000, queryFn: () => api<Inbox>('/api/applicant/notices', { realm: 'applicant' }) });
  const read = useMutation({
    mutationFn: () => api('/api/applicant/notices/read', { method: 'POST', realm: 'applicant' }),
    onSuccess: () => qc.setQueryData<Inbox>(['applicant', 'notices'], (x) => (x ? { ...x, unread: 0 } : x)),
  });
  const unread = q.data?.unread ?? 0;
  const sw = i18n.language === 'sw';
  const open = (e: React.MouseEvent<HTMLElement>) => {
    setAnchor(e.currentTarget);
    if (unread > 0) read.mutate();
  };
  // still marked new while the list is open, so the applicant sees which they had not read
  const fresh = new Set((q.data?.notices ?? []).filter((n) => !n.read).map((n) => n.id));
  return (
    <>
      <Tooltip title={unread ? t('notices.unread', { count: unread }) : t('notices.title')}>
        <IconButton onClick={open} aria-label={unread ? t('notices.unread', { count: unread }) : t('notices.title')}>
          <Badge badgeContent={unread} max={99} color="error"><NotificationsIcon /></Badge>
        </IconButton>
      </Tooltip>
      <Popover open={!!anchor} anchorEl={anchor} onClose={() => { setAnchor(null); void qc.invalidateQueries({ queryKey: ['applicant', 'notices'] }); }}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }} transformOrigin={{ vertical: 'top', horizontal: 'right' }}
        slotProps={{ paper: { sx: { width: 380, maxWidth: 'calc(100vw - 24px)', maxHeight: 520, borderRadius: 3 } } }}>
        <Box sx={{ px: 2, py: 1.5 }}>
          <Typography variant="subtitle1" fontWeight={700}>{t('notices.title')}</Typography>
          <Typography variant="caption" color="text.secondary">{t('notices.subtitle')}</Typography>
        </Box>
        <Divider />
        {!q.data?.notices.length ? (
          <Box sx={{ px: 2, py: 3 }}><Typography variant="body2" color="text.secondary">{t('notices.none')}</Typography></Box>
        ) : (
          <Stack divider={<Divider flexItem />}>
            {q.data.notices.map((n) => (
              <Box key={n.id} sx={{ px: 2, py: 1.5, bgcolor: fresh.has(n.id) ? 'action.hover' : undefined, position: 'relative' }}>
                {fresh.has(n.id) && <Box sx={{ position: 'absolute', left: 6, top: 20, width: 6, height: 6, borderRadius: '50%', bgcolor: 'primary.main' }} />}
                <Typography variant="body2" sx={{ fontWeight: fresh.has(n.id) ? 600 : 400 }}>{sw ? n.bodySw : n.bodyEn}</Typography>
                <Typography variant="caption" color="text.secondary">{formatDateTime(n.createdAt)}</Typography>
              </Box>
            ))}
          </Stack>
        )}
        <Divider />
        <Box sx={{ px: 1, py: 0.5, textAlign: 'right' }}>
          <Button size="small" onClick={() => { setAnchor(null); navigate('/application'); }}>{t('nav.myApplication')}</Button>
        </Box>
      </Popover>
    </>
  );
}
