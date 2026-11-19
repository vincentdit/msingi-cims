import { Alert, Button, MenuItem } from '@mui/material';
import type { AdmissionWindow } from '../../api/types';
import { StaffLink } from '../../components/StaffLink';

/**
 * The admission windows students selected by another body can join (b116): every window that is published. Draft windows are listed
 * too, greyed out, so staff see why they cannot be chosen; an empty list was the only sign before.
 */
export function windowItems(windows?: AdmissionWindow[]) {
  const list = windows ?? [];
  if (!list.length) return [<MenuItem key="none" value="" disabled>No admission window yet</MenuItem>];
  return [...list.filter((w) => w.state !== 'DRAFT'), ...list.filter((w) => w.state === 'DRAFT')].map((w) => (
    <MenuItem key={w.id} value={String(w.id)} disabled={w.state === 'DRAFT'}>
      {w.name}{w.state === 'DRAFT' ? ' (draft: publish it first)' : w.state === 'CLOSED' ? ' (closed)' : ''}
    </MenuItem>
  ));
}

/** Says what to do when no window can take selected students. */
export function NoPublishedWindow({ windows }: { windows: AdmissionWindow[] }) {
  if (windows.some((w) => w.state !== 'DRAFT')) return null;
  const drafts = windows.length;
  return (
    <Alert severity="info" sx={{ mb: 2 }}
      action={<Button color="inherit" size="small" component={StaffLink} to="/staff/windows" sx={{ whiteSpace: 'nowrap' }}>Admission windows</Button>}>
      {drafts
        ? `${drafts === 1 ? 'The admission window is' : `All ${drafts} admission windows are`} still a draft. Selected students join a published window: publish it under Admissions › Admission windows (it can open later), then come back here.`
        : 'There is no admission window yet. Selected students join one: create and publish it under Admissions › Admission windows (it can open later), then come back here.'}
    </Alert>
  );
}
