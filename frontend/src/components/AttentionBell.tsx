import NotificationsIcon from '@mui/icons-material/NotificationsOutlined';
import { Badge, Box, Chip, Divider, IconButton, ListItemText, Menu, MenuItem, Tooltip, Typography } from '@mui/material';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';

export interface AttentionItem {
  key: string; count: number; text: string; to: string;
  /** b374: how urgent (error for what is broken); warning when not given. */
  severity?: 'error' | 'warning' | 'info';
}

/**
 * b349: the back office's bell: everything waiting for this person (declared awards to record or sign off, decisions, files to sign
 * off, queues), each opening the page where it is done.
 */
export default function AttentionBell({ items, light }: { items: AttentionItem[]; light?: boolean }) {
  const navigate = useNavigate();
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const total = items.reduce((n, i) => n + i.count, 0);
  return (
    <>
      <Tooltip title={total ? `${total} waiting for you` : 'Nothing waiting for you'}>
        <IconButton onClick={(e) => setAnchor(e.currentTarget)} aria-label={`Notifications: ${total} waiting`} sx={light ? { color: 'inherit' } : undefined}>
          <Badge badgeContent={total} max={99} color="error"><NotificationsIcon /></Badge>
        </IconButton>
      </Tooltip>
      <Menu anchorEl={anchor} open={!!anchor} onClose={() => setAnchor(null)} anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
        transformOrigin={{ vertical: 'top', horizontal: 'right' }} slotProps={{ paper: { sx: { width: 380, maxWidth: 'calc(100vw - 32px)', maxHeight: 480 } } }}>
        <Box sx={{ px: 2, py: 1 }}>
          <Typography variant="subtitle2" fontWeight={700}>Needs your attention</Typography>
        </Box>
        <Divider />
        {items.length === 0 ? (
          <Box sx={{ px: 2, py: 2 }}><Typography variant="body2" color="text.secondary">Nothing waits for you now.</Typography></Box>
        ) : items.map((i) => (
          <MenuItem key={i.key} onClick={() => { setAnchor(null); navigate(i.to); }} sx={{ alignItems: 'flex-start', gap: 1.5, py: 1.25, whiteSpace: 'normal' }}>
            <Chip size="small" color={i.severity ?? 'warning'} label={i.count} sx={{ fontWeight: 700, minWidth: 34, mt: 0.25 }} />
            <ListItemText primary={i.text} slotProps={{ primary: { variant: 'body2' } }} />
          </MenuItem>
        ))}
      </Menu>
    </>
  );
}
