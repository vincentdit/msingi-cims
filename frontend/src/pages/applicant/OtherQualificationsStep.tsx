import DeleteIcon from '@mui/icons-material/DeleteOutline';
import {
  Alert, Box, Button, ButtonBase, Card, CardContent, Chip, IconButton, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { alpha } from '@mui/material/styles';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Application, Qualification } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';
import { Busy, Waiting } from '../../components/Progress';
import { TEACHER_EXAMS, isTeacher, teacherDetails, teacherLabel } from '../../components/teacherQualifications';

type Path = 'necta' | 'nta' | 'nva' | 'other' | 'none';
const OTHER_LEVELS = ['CERTIFICATE', 'DIPLOMA', 'ADVANCED_DIPLOMA', 'DEGREE', 'MASTERS', 'OTHER'] as const;
const applicant = { realm: 'applicant' as const };
const thisYear = new Date().getFullYear();

const PATHS: Path[] = ['necta', 'nta', 'nva', 'other', 'none'];

/** After the fee, as in NOAS: another NECTA award or sitting (Form Four, Form Six, teacher qualifications), an NTA award (from NACTVET), an NVA award, another award — or none. */
export function OtherQualificationsStep({ app, onNext }: { app: Application; onNext: () => void }) {
  const { t } = useTranslation();
  const qc = useQueryClient();
  const quals = useQuery({ queryKey: ['applicant', 'qualifications'], queryFn: () => api<Qualification[]>('/api/applicant/qualifications', applicant) });
  const [path, setPath] = useState<Path | null>(null);
  const done = () => { qc.invalidateQueries({ queryKey: ['applicant'] }); };
  const remove = useMutation({ mutationFn: (id: number) => api(`/api/applicant/qualifications/${id}`, { ...applicant, method: 'DELETE' }), onSuccess: done });
  const extra = (quals.data ?? []).filter((q) => !q.registration);

  if (!app.feePaid) return <Alert severity="info">{t('other.payFirst')}</Alert>;
  return (
    <Stack spacing={2.5}>
      <Box>
        <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>{t('other.question')}</Typography>
        <Typography variant="body2" color="text.secondary">{t('other.intro')}</Typography>
      </Box>
      <Grid container spacing={1.5} role="radiogroup" aria-label={t('other.question')}>
        {PATHS.map((p) => {
          const on = path === p;
          return (
            <Grid key={p} size={{ xs: 12, sm: 6, md: p === 'other' || p === 'none' ? 6 : 4 }}>
              <ButtonBase role="radio" aria-checked={on} onClick={() => setPath(p)} focusRipple
                sx={(th) => ({
                  width: '100%', height: '100%', minHeight: 72, justifyContent: 'flex-start', textAlign: 'left', p: 1.75, borderRadius: 2,
                  border: 1.5, borderColor: on ? 'primary.main' : 'divider',
                  bgcolor: on ? alpha(th.palette.primary.main, 0.08) : 'background.paper',
                  transition: 'border-color .15s, background-color .15s', '&:hover': { borderColor: 'primary.main' },
                })}>
                <Box>
                  <Typography variant="body2" sx={{ fontWeight: 700, color: on ? 'primary.main' : 'text.primary' }}>{t(`other.${p}`)}</Typography>
                  <Typography variant="caption" color="text.secondary">{t(`other.${p}Hint`)}</Typography>
                </Box>
              </ButtonBase>
            </Grid>
          );
        })}
      </Grid>

      {path === 'necta' && <NectaSitting onAdded={done} />}
      {path === 'nta' && <NtaAward onAdded={done} />}
      {path === 'nva' && <NvaAward onAdded={done} />}
      {path === 'other' && <OtherAward onAdded={done} />}
      {path === 'none' && <Alert severity="success" icon={false}>{t('other.noneText')}</Alert>}

      <ErrorAlert error={remove.error} />
      {quals.isLoading ? <Loading /> : extra.length > 0 && (
        <Stack spacing={1.5}>
          <Typography variant="subtitle2" color="text.secondary">{t('other.added')}</Typography>
          {extra.map((q) => (
            <Card key={q.id} variant="outlined">
              <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
                <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
                  <Box>
                    <Typography sx={{ fontWeight: 700 }}>
                      {q.type === 'OTHER' ? q.awardName : q.type === 'NTA' ? `NTA Level ${q.awardLevel} · ${q.awardName ?? ''}` : q.type === 'NVA' ? `NVA Level ${q.awardLevel}` : isTeacher(q.type) ? teacherLabel(q.type) : `${q.type} · ${q.indexNumber}`}
                    </Typography>
                    <Typography variant="body2" color="text.secondary">
                      {isTeacher(q.type) ? teacherDetails(q) : [q.type === 'CSEE' || q.type === 'ACSEE' || q.indexNumber.startsWith('OTH-') ? null : q.indexNumber, q.institution ?? q.centreName, q.examYear,
                        q.division ? `Division ${q.division}` : null, q.gpa != null ? `GPA ${q.gpa}` : null, q.classAward,
                        q.otherLevel ? t(`other.level_${q.otherLevel}`) : null].filter(Boolean).join(' · ')}
                    </Typography>
                  </Box>
                  <Stack direction="row" spacing={1} alignItems="center">
                    <Chip size="small" color={q.checkStatus === 'VERIFIED' ? 'success' : q.checkStatus === 'REJECTED' ? 'error' : 'warning'}
                      label={q.checkStatus === 'VERIFIED' ? t('app.verified') : q.checkStatus === 'REJECTED' ? t('other.notAccepted') : t('app.pending')} />
                    <IconButton size="small" onClick={() => remove.mutate(q.id)} aria-label={t('app.remove')}><DeleteIcon fontSize="small" /></IconButton>
                  </Stack>
                </Stack>
                {q.checkStatus === 'REJECTED' && q.checkNote && (
                  <Alert severity="error" sx={{ mt: 1, py: 0 }}>{t('other.notAcceptedReason', { reason: q.checkNote })}</Alert>
                )}
                {q.subjects.length > 0 && (
                  <Stack direction="row" flexWrap="wrap" useFlexGap spacing={0.75} sx={{ mt: 1 }}>
                    {q.subjects.map((s, i) => <Chip key={i} size="small" variant="outlined" label={`${s.name} — ${s.grade}`} />)}
                  </Stack>
                )}
              </CardContent>
            </Card>
          ))}
        </Stack>
      )}

      <Box><Button variant="contained" onClick={onNext}>{t('app.next')}</Button></Box>
    </Stack>
  );
}

function Panel({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <Card variant="outlined" sx={{ bgcolor: 'action.hover', borderRadius: 2 }}>
      <CardContent sx={{ p: { xs: 2, sm: 2.5 }, '&:last-child': { pb: { xs: 2, sm: 2.5 } } }}>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>{title}</Typography>
        {children}
      </CardContent>
    </Card>
  );
}

/** The button under a form, on its own row at the right. */
function Action({ children }: { children: React.ReactNode }) {
  return <Grid size={12} sx={{ display: 'flex', justifyContent: 'flex-end' }}>{children}</Grid>;
}

const field = { fullWidth: true, size: 'small' as const, sx: { bgcolor: 'background.paper' } };

function NectaSitting({ onAdded }: { onAdded: () => void }) {
  const { t } = useTranslation();
  const [f, setF] = useState({ type: 'ACSEE', index: '', year: String(thisYear - 1) });
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/necta', { ...applicant, method: 'POST', body: { type: f.type, indexNumber: f.index.trim().toUpperCase(), year: Number(f.year) } }),
    onSuccess: () => { setF({ ...f, index: '' }); onAdded(); },
  });
  return (
    <Panel title={t('other.nectaText')}>
      <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}>
            <TextField {...field} select label={t('app.examType')} value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}>
              <MenuItem value="CSEE">CSEE (Form Four)</MenuItem>
              <MenuItem value="ACSEE">ACSEE (Form Six)</MenuItem>
              {TEACHER_EXAMS.map((e) => <MenuItem key={e.value} value={e.value}>{e.label}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 8, md: 4 }}>
            <TextField {...field} label={t('app.indexNumber')} placeholder={isTeacher(f.type) ? 'E0545/0045' : 'S0101/0001'} value={f.index}
              onChange={(e) => setF({ ...f, index: e.target.value })} required />
          </Grid>
          <Grid size={{ xs: 4, md: 2 }}>
            <TextField {...field} label={t('app.year')} value={f.year} onChange={(e) => setF({ ...f, year: e.target.value.replace(/\D/g, '').slice(0, 4) })} required />
          </Grid>
          <Action>
            <Button type="submit" variant="contained" disabled={m.isPending || !f.index.trim()}>{m.isPending ? <Busy label={t('common.fetching')} /> : t('other.fetchNecta')}</Button>
          </Action>
        </Grid>
        <Box sx={{ mt: 1 }}><Waiting active={m.isPending} message={t('other.fetchingNecta')} /></Box>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}

function NtaAward({ onAdded }: { onAdded: () => void }) {
  const { t } = useTranslation();
  const [f, setF] = useState({ reg: '', year: String(thisYear - 1) });
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/nta', { ...applicant, method: 'POST', body: { registrationNumber: f.reg.trim(), graduationYear: Number(f.year) } }),
    onSuccess: () => { setF({ ...f, reg: '' }); onAdded(); },
  });
  return (
    <Panel title={t('other.ntaText')}>
      <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 8 }}>
            <TextField {...field} label={t('other.regNo')} placeholder="NS0816/0129/2015" value={f.reg} onChange={(e) => setF({ ...f, reg: e.target.value.toUpperCase() })} required />
          </Grid>
          <Grid size={{ xs: 12, md: 4 }}>
            <TextField {...field} label={t('other.gradYear')} value={f.year} onChange={(e) => setF({ ...f, year: e.target.value.replace(/\D/g, '').slice(0, 4) })} required />
          </Grid>
          <Action>
            <Button type="submit" variant="contained" disabled={m.isPending || !f.reg.trim()}>{m.isPending ? <Busy label={t('common.fetching')} /> : t('other.fetchNactvet')}</Button>
          </Action>
        </Grid>
        <Box sx={{ mt: 1 }}><Waiting active={m.isPending} message={t('other.fetchingNactvet')} /></Box>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}

function NvaAward({ onAdded }: { onAdded: () => void }) {
  const { t } = useTranslation();
  const [f, setF] = useState({ number: '', level: '3', year: String(thisYear - 1) });
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/prior-award', { ...applicant, method: 'POST', body: { type: 'NVA', number: f.number.trim(), level: Number(f.level), year: Number(f.year) } }),
    onSuccess: () => { setF({ ...f, number: '' }); onAdded(); },
  });
  return (
    <Panel title={t('other.nvaText')}>
      <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}>
            <TextField {...field} label={t('other.certNo')} value={f.number} onChange={(e) => setF({ ...f, number: e.target.value })} required />
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField {...field} select label={t('app.level')} value={f.level} onChange={(e) => setF({ ...f, level: e.target.value })}>
              {[1, 2, 3].map((l) => <MenuItem key={l} value={String(l)}>NVA {l}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField {...field} label={t('app.year')} value={f.year} onChange={(e) => setF({ ...f, year: e.target.value.replace(/\D/g, '').slice(0, 4) })} required />
          </Grid>
          <Action><Button type="submit" variant="contained" disabled={m.isPending || !f.number.trim()}>{t('app.add')}</Button></Action>
        </Grid>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}

function OtherAward({ onAdded }: { onAdded: () => void }) {
  const { t } = useTranslation();
  const empty = { awardName: '', institution: '', year: String(thisYear - 1), reference: '', level: 'CERTIFICATE' };
  const [f, setF] = useState(empty);
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/other', { ...applicant, method: 'POST',
      body: { ...f, awardName: f.awardName.trim(), institution: f.institution.trim(), year: Number(f.year), reference: f.reference.trim() || null } }),
    onSuccess: () => { setF(empty); onAdded(); },
  });
  return (
    <Panel title={t('other.otherText')}>
      <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 8 }}>
            <TextField {...field} label={t('other.awardName')} placeholder={t('other.awardNameHint')} value={f.awardName} onChange={(e) => setF({ ...f, awardName: e.target.value })} required />
          </Grid>
          <Grid size={{ xs: 12, md: 4 }}>
            <TextField {...field} select label={t('app.level')} value={f.level} onChange={(e) => setF({ ...f, level: e.target.value })}>
              {OTHER_LEVELS.map((l) => <MenuItem key={l} value={l}>{t(`other.level_${l}`)}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, md: 8 }}>
            <TextField {...field} label={t('other.institution')} value={f.institution} onChange={(e) => setF({ ...f, institution: e.target.value })} required />
          </Grid>
          <Grid size={{ xs: 12, md: 4 }}>
            <TextField {...field} label={t('app.year')} value={f.year} onChange={(e) => setF({ ...f, year: e.target.value.replace(/\D/g, '').slice(0, 4) })} required />
          </Grid>
          <Grid size={12}>
            <TextField {...field} label={t('other.reference')} value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} />
          </Grid>
          <Action>
            <Button type="submit" variant="contained" disabled={m.isPending || !f.awardName.trim() || !f.institution.trim()}>{t('app.add')}</Button>
          </Action>
        </Grid>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}
