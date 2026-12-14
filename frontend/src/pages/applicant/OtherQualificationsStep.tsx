import DeleteIcon from '@mui/icons-material/DeleteOutline';
import { useFilePreview } from '../../components/FilePreview';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import EditOutlinedIcon from '@mui/icons-material/EditOutlined';
import LockOutlinedIcon from '@mui/icons-material/LockOutlined';
import SaveOutlinedIcon from '@mui/icons-material/SaveOutlined';
import VisibilityOutlinedIcon from '@mui/icons-material/VisibilityOutlined';
import AccountBalanceOutlinedIcon from '@mui/icons-material/AccountBalanceOutlined';
import AddIcon from '@mui/icons-material/Add';
import CheckCircleOutlineIcon from '@mui/icons-material/CheckCircleOutline';
import DescriptionOutlinedIcon from '@mui/icons-material/DescriptionOutlined';
import InfoOutlinedIcon from '@mui/icons-material/InfoOutlined';
import WorkspacePremiumOutlinedIcon from '@mui/icons-material/WorkspacePremiumOutlined';
import {
  Alert, Autocomplete, Box, Button, ButtonBase, Card, CardContent, Chip, IconButton, MenuItem, Stack, TextField, Tooltip, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { alpha } from '@mui/material/styles';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api, uploadForm } from '../../api/client';
import type { Application, Qualification } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';
import { Busy, Waiting } from '../../components/Progress';
import { TEACHER_EXAMS, isTeacher, teacherDetails, teacherLabel } from '../../components/teacherQualifications';
import {
  NECTA_FIRST_YEAR, certificateError, graduationYearError, indexError, maskCertificate, maskIndex, maskName, maskRegistration, maskYear, nameError,
  registrationError, yearError,
} from '../../components/qualificationRules';
import { useChecks } from '../../components/useChecks';

type Path = 'necta' | 'nta' | 'nva' | 'other' | 'none';
const OTHER_LEVELS = ['CERTIFICATE', 'CERTIFICATE_2_YEARS', 'DIPLOMA', 'ADVANCED_DIPLOMA', 'DEGREE', 'MASTERS', 'OTHER'] as const;
const applicant = { realm: 'applicant' as const };
const thisYear = new Date().getFullYear();

const PATHS: Path[] = ['necta', 'nta', 'nva', 'other', 'none'];

/** After the fee, as in NOAS: another NECTA award or sitting (Form Four, Form Six, teacher qualifications), an NTA award (from NACTVET), an NVA award, another award — or none. */
export function OtherQualificationsStep({ app, onNext }: { app: Application; onNext: () => void }) {
  const { t } = useTranslation();
  const qc = useQueryClient();
  const quals = useQuery({ queryKey: ['applicant', 'qualifications'], queryFn: () => api<Qualification[]>('/api/applicant/qualifications', applicant) });
  const [path, setPath] = useState<Path | null>(null);
  // b341: another award being corrected in the form
  const [editing, setEditing] = useState<Qualification | null>(null);
  const done = () => { qc.invalidateQueries({ queryKey: ['applicant'] }); };
  const remove = useMutation({ mutationFn: (id: number) => api(`/api/applicant/qualifications/${id}`, { ...applicant, method: 'DELETE' }), onSuccess: done });
  const extra = (quals.data ?? []).filter((q) => !q.registration);
  const formOpen = path === 'necta' || path === 'nva' || path === 'other';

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

      {path === 'necta' && <NectaSitting onAdded={() => { done(); setPath(null); }} onCancel={() => setPath(null)} />}
      {path === 'nta' && <NtaAward onAdded={done} />}
      {path === 'nva' && <NvaAward onAdded={() => { done(); setPath(null); }} onCancel={() => setPath(null)} />}
      {path === 'other' && <OtherAward key={editing?.id ?? 'new'} editing={editing ?? undefined}
        onAdded={() => { done(); setPath(null); setEditing(null); }} onCancel={() => { setPath(null); setEditing(null); }} />}
      {path === 'none' && <Alert severity="success" icon={false}>{t('other.noneText')}</Alert>}

      <ErrorAlert error={remove.error} />
      {quals.isLoading ? <Loading /> : extra.length > 0 && (
        <Stack spacing={1.5}>
          <Typography variant="subtitle2" color="text.secondary">{t('other.added')}</Typography>
          {extra.map((q) => q.type === 'OTHER' ? (
            <OtherAwardCard key={q.id} q={q} onChange={done} removing={remove.isPending} onRemove={() => remove.mutate(q.id)}
              onEdit={() => { setEditing(q); setPath('other'); window.scrollTo({ top: 0, behavior: 'smooth' }); }} />
          ) : (
            <Card key={q.id} variant="outlined">
              <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
                <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
                  <Box>
                    <Typography sx={{ fontWeight: 700 }}>
                      {q.type === 'NTA' ? `NTA Level ${q.awardLevel} · ${q.awardName ?? ''}` : q.type === 'NVA' ? `NVA Level ${q.awardLevel}` : isTeacher(q.type) ? teacherLabel(q.type) : `${q.type} · ${q.indexNumber}`}
                    </Typography>
                    <Typography variant="body2" color="text.secondary">
                      {isTeacher(q.type) ? teacherDetails(q) : [q.type === 'CSEE' || q.type === 'ACSEE' || q.indexNumber.startsWith('OTH-') ? null : q.indexNumber, q.institution ?? q.centreName, q.country, q.examYear,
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

      {/* b351: an award form open (anything but NTA, which is fetched from NACTVET) is added or cancelled before going on */}
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }}>
        <Box><Button variant="contained" onClick={onNext} disabled={formOpen}>{t('app.next')}</Button></Box>
        {formOpen && <Typography variant="body2" color="warning.main" sx={{ fontWeight: 600 }}>{t('other.finishFirst')}</Typography>}
      </Stack>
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

/** b340: a part of a form: a small heading with its icon, then the fields; a line under it except for the last part. */
function Section({ icon, title, children, last }: { icon: React.ReactNode; title: string; children: React.ReactNode; last?: boolean }) {
  return (
    <Box sx={{ pb: last ? 0 : 2, mb: last ? 0 : 2, borderBottom: last ? 0 : 1, borderColor: 'divider' }}>
      <Typography variant="overline" color="primary" sx={{ display: 'flex', alignItems: 'center', gap: 0.75, lineHeight: 1.6, mb: 1.25, fontWeight: 700, letterSpacing: 0.8 }}>
        {icon}{title}
      </Typography>
      {children}
    </Box>
  );
}

/** The button under a form, on its own row at the right. */
function Action({ children }: { children: React.ReactNode }) {
  return <Grid size={12} sx={{ display: 'flex', justifyContent: 'flex-end' }}>{children}</Grid>;
}

const field = { fullWidth: true, size: 'small' as const, sx: { '& .MuiInputBase-root': { bgcolor: 'background.paper' } } };


function NectaSitting({ onAdded, onCancel }: { onAdded: () => void; onCancel: () => void }) {
  const { t } = useTranslation();
  const [f, setF] = useState({ type: 'ACSEE', index: '', year: String(thisYear - 1) });
  const c = useChecks({ index: indexError(f.type, f.index), year: yearError(f.year, NECTA_FIRST_YEAR) });
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/necta', { ...applicant, method: 'POST', body: { type: f.type, indexNumber: f.index, year: Number(f.year) } }),
    onSuccess: () => { setF({ ...f, index: '' }); c.reset(); onAdded(); },
  });
  const typed = (raw: string) => {
    const { index, year } = maskIndex(raw);
    setF({ ...f, index, year: year ?? f.year });
  };
  return (
    <Panel title={t('other.nectaText')}>
      <form noValidate onSubmit={c.submit(() => m.mutate())}>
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
              onChange={(e) => typed(e.target.value)} required slotProps={{ htmlInput: { maxLength: 10, autoCapitalize: 'characters', spellCheck: false } }}
              {...c.props('index')} />
          </Grid>
          <Grid size={{ xs: 4, md: 2 }}>
            <TextField {...field} label={t('app.year')} value={f.year} onChange={(e) => setF({ ...f, year: maskYear(e.target.value) })} required
              slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} {...c.props('year')} />
          </Grid>
          <Action>
            <Button onClick={onCancel} disabled={m.isPending} sx={{ mr: 1 }}>{t('other.cancel')}</Button>
            <Button type="submit" variant="contained" disabled={m.isPending || !c.ok}>{m.isPending ? <Busy label={t('common.fetching')} /> : t('other.fetchNecta')}</Button>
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
  const reg = f.reg.replace(/\/+$/, '');
  const c = useChecks({ reg: registrationError(reg), year: graduationYearError(f.year, reg) });
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/nta', { ...applicant, method: 'POST', body: { registrationNumber: reg, graduationYear: Number(f.year) } }),
    onSuccess: () => { setF({ ...f, reg: '' }); c.reset(); onAdded(); },
  });
  return (
    <Panel title={t('other.ntaText')}>
      <form noValidate onSubmit={c.submit(() => m.mutate())}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 8 }}>
            <TextField {...field} label={t('other.regNo')} placeholder="NS0816/0129/2015" value={f.reg} onChange={(e) => setF({ ...f, reg: maskRegistration(e.target.value) })} required
              slotProps={{ htmlInput: { maxLength: 24, autoCapitalize: 'characters', spellCheck: false } }} {...c.props('reg')} />
          </Grid>
          <Grid size={{ xs: 12, md: 4 }}>
            <TextField {...field} label={t('other.gradYear')} value={f.year} onChange={(e) => setF({ ...f, year: maskYear(e.target.value) })} required
              slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} {...c.props('year')} />
          </Grid>
          <Action>
            <Button type="submit" variant="contained" disabled={m.isPending || !c.ok}>{m.isPending ? <Busy label={t('common.fetching')} /> : t('other.fetchNactvet')}</Button>
          </Action>
        </Grid>
        <Box sx={{ mt: 1 }}><Waiting active={m.isPending} message={t('other.fetchingNactvet')} /></Box>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}

function NvaAward({ onAdded, onCancel }: { onAdded: () => void; onCancel: () => void }) {
  const { t } = useTranslation();
  const [f, setF] = useState({ number: '', level: '3', year: String(thisYear - 1) });
  const c = useChecks({ number: certificateError(f.number), year: yearError(f.year, 1990) });
  const m = useMutation({
    mutationFn: () => api('/api/applicant/qualifications/prior-award', { ...applicant, method: 'POST', body: { type: 'NVA', number: f.number, level: Number(f.level), year: Number(f.year) } }),
    onSuccess: () => { setF({ ...f, number: '' }); c.reset(); onAdded(); },
  });
  return (
    <Panel title={t('other.nvaText')}>
      <form noValidate onSubmit={c.submit(() => m.mutate())}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}>
            <TextField {...field} label={t('other.certNo')} value={f.number} onChange={(e) => setF({ ...f, number: maskCertificate(e.target.value) })} required
              slotProps={{ htmlInput: { maxLength: 40, autoCapitalize: 'characters', spellCheck: false } }} {...c.props('number')} />
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField {...field} select label={t('app.level')} value={f.level} onChange={(e) => setF({ ...f, level: e.target.value })}>
              {[1, 2, 3].map((l) => <MenuItem key={l} value={String(l)}>NVA {l}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField {...field} label={t('app.year')} value={f.year} onChange={(e) => setF({ ...f, year: maskYear(e.target.value) })} required
              slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} {...c.props('year')} />
          </Grid>
          <Action>
            <Button onClick={onCancel} disabled={m.isPending} sx={{ mr: 1 }}>{t('other.cancel')}</Button>
            <Button type="submit" variant="contained" disabled={m.isPending || !c.ok}>{t('app.add')}</Button>
          </Action>
        </Grid>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}

function OtherAward({ onAdded, onCancel, editing }: { onAdded: () => void; onCancel: () => void; editing?: Qualification }) {
  const { t } = useTranslation();
  const empty = { awardName: '', institution: '', country: '', year: String(thisYear - 1), reference: '', level: 'CERTIFICATE' };
  // b341: correcting an award starts from what was entered; its scans stay unless new ones are chosen
  const [f, setF] = useState(editing ? { awardName: editing.awardName ?? '', institution: editing.institution ?? '', country: editing.country ?? '',
    year: String(editing.examYear ?? thisYear - 1), reference: editing.indexNumber.startsWith('OTH-') ? '' : editing.indexNumber, level: editing.otherLevel ?? 'CERTIFICATE' } : empty);
  // b336: the country follows the institution (from the list, or from its name) until the applicant chooses it
  const [countryTouched, setCountryTouched] = useState(false);
  const [suggested, setSuggested] = useState(false);
  const predict = async (institution: string, fromList?: string) => {
    if (countryTouched && fromList === undefined) {
      // the country was chosen by hand: only the institution's spelling is taken from the list
      try { const r = await api<{ name?: string }>(`/api/public/award-institutions/country?name=${encodeURIComponent(institution.trim())}`); if (r.name) setF((x) => ({ ...x, institution: r.name as string })); } catch { /* typed */ }
      return;
    }
    if (countryTouched) return;
    let country = fromList ?? '';
    if (!country && institution.trim().length >= 3) {
      try {
        // b340: a listed institution typed in any case takes the list's spelling
        const r = await api<{ country: string; name?: string }>(`/api/public/award-institutions/country?name=${encodeURIComponent(institution.trim())}`);
        country = r.country;
        if (r.name) setF((x) => ({ ...x, institution: r.name as string }));
      } catch { /* typed */ }
    }
    if (country) { setF((x) => ({ ...x, country })); setSuggested(true); }
  };
  const [certificate, setCertificate] = useState<File | null>(null);
  const [transcript, setTranscript] = useState<File | null>(null);
  const c = useChecks({
    awardName: nameError(f.awardName, t('other.awardName').toLowerCase()), institution: nameError(f.institution, t('other.institution').toLowerCase()),
    year: yearError(f.year, 1960), reference: certificateError(f.reference, true), country: f.country ? null : t('other.country'),
  });
  // b335: the award, then the scans of its certificate and transcript (an award left without them asks for them on its card)
  const m = useMutation({
    mutationFn: async () => {
      const body = { ...f, awardName: f.awardName.trim(), institution: f.institution.trim(), country: f.country, year: Number(f.year), reference: f.reference.trim() };
      const q = editing
        ? await api<Qualification>(`/api/applicant/qualifications/other/${editing.id}`, { ...applicant, method: 'PUT', body })
        : await api<Qualification>('/api/applicant/qualifications/other', { ...applicant, method: 'POST', body });
      for (const [kind, file] of [['certificate', certificate], ['transcript', transcript]] as const) {
        if (!file) continue;
        const form = new FormData();
        form.append('file', file as File);
        await uploadForm(`/api/applicant/qualifications/${q.id}/files/${kind}`, 'applicant', form);
      }
    },
    onSuccess: () => { setF(empty); setCertificate(null); setTranscript(null); setCountryTouched(false); setSuggested(false); c.reset(); onAdded(); },
    onError: () => onAdded(),
  });
  const ready = editing ? (editing.hasCertificate || !!certificate) && (editing.hasTranscript || !!transcript) : !!certificate && !!transcript;
  return (
    <Panel title={editing ? t('other.editing', { name: editing.awardName }) : t('other.otherText')}>
      <form noValidate onSubmit={c.submit(() => m.mutate())}>
        {/* b340: three parts: the award, who awarded it, and its scans */}
        <Section icon={<WorkspacePremiumOutlinedIcon fontSize="small" />} title={t('other.partAward')}>
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, md: 4 }}>
              <TextField {...field} label={t('other.awardName')} placeholder={t('other.awardNameHint')} value={f.awardName} onChange={(e) => setF({ ...f, awardName: maskName(e.target.value) })} required
                {...c.props('awardName')} />
            </Grid>
            <Grid size={{ xs: 12, sm: 4, md: 3 }}>
              <TextField {...field} select label={t('app.level')} value={f.level} onChange={(e) => setF({ ...f, level: e.target.value })}>
                {OTHER_LEVELS.map((l) => <MenuItem key={l} value={l}>{t(`other.level_${l}`)}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 7, sm: 5, md: 3 }}>
              <TextField {...field} label={t('other.reference')} value={f.reference} onChange={(e) => setF({ ...f, reference: maskCertificate(e.target.value) })} required
                slotProps={{ htmlInput: { maxLength: 40, spellCheck: false } }} {...c.props('reference')} />
            </Grid>
            <Grid size={{ xs: 5, sm: 3, md: 2 }}>
              <TextField {...field} label={t('app.year')} value={f.year} onChange={(e) => setF({ ...f, year: maskYear(e.target.value) })} required
                slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} {...c.props('year')} />
            </Grid>
          </Grid>
        </Section>
        <Section icon={<AccountBalanceOutlinedIcon fontSize="small" />} title={t('other.partBody')}>
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, md: 8 }}>
              <InstitutionField value={f.institution} checks={c.props('institution')}
                onType={(v) => setF((x) => ({ ...x, institution: maskName(v) }))}
                onPick={(name, country) => { setF((x) => ({ ...x, institution: name })); predict(name, country); }}
                onDone={(v) => predict(v)} />
            </Grid>
            <Grid size={{ xs: 12, md: 4 }}>
              <CountryField value={f.country} hint={suggested && !countryTouched ? t('other.countrySuggested') : undefined}
                onChange={(v) => { setCountryTouched(true); setSuggested(false); setF((x) => ({ ...x, country: v })); }} />
            </Grid>
          </Grid>
        </Section>
        <Section icon={<UploadFileIcon fontSize="small" />} title={t('other.partScans')} last>
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, md: 6 }}><ScanPicker label={t('other.certificateScan')} file={certificate} onPick={setCertificate} kept={editing?.hasCertificate} /></Grid>
            <Grid size={{ xs: 12, md: 6 }}><ScanPicker label={t('other.transcriptScan')} file={transcript} onPick={setTranscript} kept={editing?.hasTranscript} /></Grid>
          </Grid>
        </Section>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }} justifyContent="space-between" sx={{ mt: 2 }}>
          <Typography variant="caption" color={ready ? 'success.main' : 'warning.main'} sx={{ display: 'flex', alignItems: 'center', gap: 0.75 }}>
            {ready ? <CheckCircleOutlineIcon fontSize="small" /> : <InfoOutlinedIcon fontSize="small" />}
            {ready ? t('other.scansReady') : t('other.scansNeeded')}
          </Typography>
          <Stack direction="row" spacing={1} sx={{ alignSelf: { xs: 'flex-end', sm: 'auto' } }}>
            <Button onClick={onCancel} disabled={m.isPending}>{t('other.cancel')}</Button>
            <Button type="submit" variant="contained" startIcon={editing ? <SaveOutlinedIcon /> : <AddIcon />} disabled={m.isPending || !c.ok || !ready} sx={{ px: 3 }}>
              {m.isPending ? t('other.uploading') : editing ? t('other.saveAward') : t('other.addAward')}
            </Button>
          </Stack>
        </Stack>
        <ErrorAlert error={m.error} />
      </form>
    </Panel>
  );
}

const MAX_SCAN = 5 * 1024 * 1024;

/** b335: choosing a scan: PDF, JPEG or PNG up to 5 MB. */
function ScanPicker({ label, file, onPick, kept }: { label: string; file: File | null; onPick: (f: File | null) => void; kept?: boolean }) {
  const { t } = useTranslation();
  const [error, setError] = useState<string | null>(null);
  return (
    <Box sx={{ p: 1.5, border: 1.5, borderStyle: file ? 'solid' : 'dashed', borderColor: error ? 'error.main' : file ? 'success.main' : 'divider', borderRadius: 2,
      bgcolor: file ? (th) => alpha(th.palette.success.main, 0.06) : 'background.paper', transition: 'all .15s' }}>
      <Stack direction="row" spacing={1.5} alignItems="center" justifyContent="space-between">
        {file || kept ? <CheckCircleOutlineIcon color="success" /> : <DescriptionOutlinedIcon color="action" />}
        <Box sx={{ minWidth: 0, flex: 1 }}>
          <Typography variant="body2" sx={{ fontWeight: 700 }}>{label} *</Typography>
          <Typography variant="caption" color={error ? 'error' : 'text.secondary'} noWrap sx={{ display: 'block' }}>
            {error ?? (file ? `${file.name} · ${Math.ceil(file.size / 1024)} KB` : kept ? t('other.scanKept') : t('other.scanHint'))}
          </Typography>
        </Box>
        <Button component="label" size="small" variant={file ? 'text' : 'outlined'} startIcon={<UploadFileIcon />} sx={{ flexShrink: 0 }}>
          {file || kept ? t('other.replaceFile') : t('other.chooseFile')}
          <input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={(e) => {
            const f = e.target.files?.[0] ?? null;
            e.target.value = '';
            if (f && f.size > MAX_SCAN) { setError(t('other.scanHint')); onPick(null); return; }
            setError(null);
            onPick(f);
          }} />
        </Button>
      </Stack>
    </Box>
  );
}

/** b335: the scans of an award already added: what is missing, and uploading or replacing each. */
function AwardScans({ q, onChange }: { q: Qualification; onChange: () => void }) {
  const { t } = useTranslation();
  const up = useMutation({
    mutationFn: ({ kind, file }: { kind: string; file: File }) => {
      const form = new FormData();
      form.append('file', file);
      return uploadForm(`/api/applicant/qualifications/${q.id}/files/${kind}`, 'applicant', form);
    },
    onSuccess: onChange,
  });
  const missing = [!q.hasCertificate && t('other.certificateScan'), !q.hasTranscript && t('other.transcriptScan')].filter(Boolean).join(', ');
  return (
    <Box sx={{ mt: 1.5 }}>
      {!missing && q.provisional && <Alert severity="info" sx={{ py: 0, mb: 1 }}>{t('other.provisional')}</Alert>}
      <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap' }}>
        {(['certificate', 'transcript'] as const).map((kind) => {
          const has = kind === 'certificate' ? q.hasCertificate : q.hasTranscript;
          return (
            <Button key={kind} component="label" size="small" variant={has ? 'text' : 'contained'} startIcon={<UploadFileIcon />} disabled={up.isPending}>
              {has ? `${t('other.replaceFile')}: ` : ''}{t(kind === 'certificate' ? 'other.certificateScan' : 'other.transcriptScan')}
              <input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={(e) => {
                const f = e.target.files?.[0];
                e.target.value = '';
                if (f) up.mutate({ kind, file: f });
              }} />
            </Button>
          );
        })}
      </Stack>
      <ErrorAlert error={up.error} />
    </Box>
  );
}

type AwardInstitution = { name: string; country: string; city?: string; region?: string; nactvetRegistration?: string };

/** b336: the awarding institution, searched in the list (name and country); one not listed is typed in full. */
function InstitutionField({ value, onType, onPick, onDone, checks }: {
  value: string; onType: (v: string) => void; onPick: (name: string, country: string) => void; onDone: (v: string) => void;
  checks: Record<string, unknown>;
}) {
  const { t } = useTranslation();
  const [query, setQuery] = useState('');
  useEffect(() => { const h = setTimeout(() => setQuery(value.trim()), 300); return () => clearTimeout(h); }, [value]);
  const search = useQuery({ queryKey: ['award-institutions', query], enabled: query.length >= 2, staleTime: 3600_000,
    queryFn: () => api<AwardInstitution[]>(`/api/public/award-institutions?q=${encodeURIComponent(query)}`) });
  return (
    <Autocomplete<AwardInstitution | string, false, false, true>
      freeSolo options={search.data ?? []} inputValue={value} filterOptions={(x) => x} loading={search.isFetching}
      getOptionLabel={(o) => (typeof o === 'string' ? o : o.name)}
      onInputChange={(_, v, reason) => { if (reason === 'input' || reason === 'clear') onType(v); }}
      onChange={(_, v) => { if (v && typeof v !== 'string') onPick(v.name, v.country); }}
      renderOption={(props, o) => {
        const { key, ...rest } = props as typeof props & { key: string };
        return typeof o === 'string' ? <li key={key} {...rest}>{o}</li> : (
          <Box component="li" key={key} {...rest} sx={{ flexDirection: 'column', alignItems: 'flex-start !important' }}>
            <Typography variant="body2">{o.name}</Typography>
            <Typography variant="caption" color="text.secondary">{[o.city, o.region, o.country, o.nactvetRegistration].filter(Boolean).join(' · ')}</Typography>
          </Box>
        );
      }}
      noOptionsText={query.length < 2 ? t('profile.typeTwo') : t('profile.notListed')}
      renderInput={(p) => <TextField {...p} {...field} label={t('other.institution')} required {...checks}
        helperText={(checks.helperText as string | undefined) || t('other.institutionHint')}
        onBlur={(e) => { (checks.onBlur as ((e: unknown) => void) | undefined)?.(e); onDone(value); }} />}
    />
  );
}

/** b336: the awarding country, from the list; b339: searched as the institution is: type and choose, no drop-down until something is typed. */
function CountryField({ value, onChange, hint }: { value: string; onChange: (v: string) => void; hint?: string }) {
  const { t } = useTranslation();
  const countries = useQuery({ queryKey: ['countries'], staleTime: Infinity, queryFn: () => api<string[]>('/api/public/countries') });
  const [input, setInput] = useState(value);
  const [open, setOpen] = useState(false);
  useEffect(() => { setInput(value); }, [value]);
  const q = input.trim().toLowerCase();
  // names starting with what is typed first, then names containing it
  const options = !q ? [] : [...(countries.data ?? []).filter((c) => c.toLowerCase().startsWith(q)),
    ...(countries.data ?? []).filter((c) => !c.toLowerCase().startsWith(q) && c.toLowerCase().includes(q))];
  return (
    <Autocomplete options={options} value={value || null} inputValue={input} open={open && options.length > 0 && input.toLowerCase() !== value.toLowerCase()}
      onOpen={() => setOpen(true)} onClose={() => setOpen(false)} filterOptions={(x) => x} forcePopupIcon={false} autoHighlight
      onInputChange={(_, v, reason) => { if (reason === 'input' || reason === 'clear') { setInput(v); if (!v) onChange(''); } }}
      onChange={(_, v) => { onChange(v ?? ''); setInput(v ?? ''); }}
      noOptionsText={t('other.countryNone')}
      renderInput={(p) => <TextField {...p} {...field} label={t('other.country')} required
        helperText={hint ?? t('other.countryHint')} FormHelperTextProps={{ sx: hint ? { color: 'primary.main' } : undefined }}
        onBlur={() => {
          // b340: a country typed in any case is the listed one ("tanzania", "TANZANIA")
          const typed = (countries.data ?? []).find((c) => c.toLowerCase() === input.trim().toLowerCase());
          if (typed && typed !== value) { onChange(typed); setInput(typed); } else if (input !== value) setInput(value);
        }} />} />
  );
}

/**
 * b341: another award as entered: its details, its scans (to look at, or replace), and correcting or removing it; once the Admissions
 * Office starts checking it (after submission) or has verified it, it is locked.
 */
function OtherAwardCard({ q, onChange, onEdit, onRemove, removing }: {
  q: Qualification; onChange: () => void; onEdit: () => void; onRemove: () => void; removing: boolean;
}) {
  const { t } = useTranslation();
  const [confirm, setConfirm] = useState(false);
  const locked = !!q.locked;
  // b357: the scan is shown here, with Download for whoever needs the file
  const [preview, showFile] = useFilePreview();
  const view = (kind: 'certificate' | 'transcript') => showFile(`${t(kind === 'certificate' ? 'other.certificateScan' : 'other.transcriptScan')} · ${q.awardName ?? ''}`,
    `/api/applicant/qualifications/${q.id}/files/${kind}`, 'applicant');
  const details: [string, string | undefined][] = [
    [t('app.level'), q.otherLevel ? t(`other.level_${q.otherLevel}`) : undefined],
    [t('other.reference'), q.indexNumber.startsWith('OTH-') ? undefined : q.indexNumber],
    [t('app.year'), q.examYear ? String(q.examYear) : undefined],
    [t('other.institution'), q.institution],
    [t('other.country'), q.country],
  ];
  const status = q.checkStatus === 'VERIFIED' ? { color: 'success' as const, label: t('app.verified') }
    : q.checkStatus === 'REJECTED' ? { color: 'error' as const, label: t('other.notAccepted') }
    : locked ? { color: 'info' as const, label: t('other.beingChecked') } : { color: 'warning' as const, label: t('app.pending') };
  return (
    <Card variant="outlined" sx={{ borderRadius: 2 }}>
      {preview}
      <CardContent sx={{ p: { xs: 2, sm: 2.5 }, '&:last-child': { pb: { xs: 2, sm: 2.5 } } }}>
        <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
          <Stack direction="row" spacing={1.25} alignItems="center" sx={{ minWidth: 0 }}>
            <WorkspacePremiumOutlinedIcon color="primary" />
            <Typography sx={{ fontWeight: 700 }}>{q.awardName}</Typography>
          </Stack>
          <Stack direction="row" spacing={0.5} alignItems="center" sx={{ flexShrink: 0 }}>
            <Chip size="small" color={status.color} icon={locked ? <LockOutlinedIcon /> : undefined} label={status.label} />
            {!locked && <Tooltip title={t('other.edit')}><IconButton size="small" onClick={onEdit} aria-label={t('other.edit')}><EditOutlinedIcon fontSize="small" /></IconButton></Tooltip>}
            {!locked && <Tooltip title={t('app.remove')}><IconButton size="small" color="error" onClick={() => setConfirm(true)} aria-label={t('app.remove')}><DeleteIcon fontSize="small" /></IconButton></Tooltip>}
          </Stack>
        </Stack>
        <Grid container spacing={1.5} sx={{ mt: 1 }}>
          {details.map(([k, v]) => (
            <Grid key={k} size={{ xs: 6, sm: k === t('other.institution') ? 8 : 4 }}>
              <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{k}</Typography>
              <Typography variant="body2" sx={{ fontWeight: 500 }}>{v || '—'}</Typography>
            </Grid>
          ))}
        </Grid>
        <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap', mt: 1.5 }}>
          {(['certificate', 'transcript'] as const).map((kind) => {
            const has = kind === 'certificate' ? q.hasCertificate : q.hasTranscript;
            const label = t(kind === 'certificate' ? 'other.certificateScan' : 'other.transcriptScan');
            return has
              ? <Button key={kind} size="small" variant="outlined" startIcon={<VisibilityOutlinedIcon />} onClick={() => view(kind)}>{t('other.view', { what: label })}</Button>
              : <Chip key={kind} size="small" color="warning" variant="outlined" label={t('other.scanMissing', { what: label })} />;
          })}
        </Stack>
        {!locked && q.checkStatus !== 'VERIFIED' && <AwardScans q={q} onChange={onChange} />}
        {locked && q.checkStatus !== 'VERIFIED' && <Alert severity="info" icon={<LockOutlinedIcon fontSize="inherit" />} sx={{ mt: 1.5, py: 0 }}>{t('other.lockedNote')}</Alert>}
        {q.equivalentLevel != null && (
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
            {t('other.recordedAs', { family: q.equivalentFamily, level: q.equivalentLevel, code: q.awardCode ? ` · ${q.awardCode}` : '', gpa: q.gpa != null ? ` · GPA ${q.gpa}` : '' })}
          </Typography>
        )}
        {q.checkStatus === 'REJECTED' && q.checkNote && <Alert severity="error" sx={{ mt: 1, py: 0 }}>{t('other.notAcceptedFix', { reason: q.checkNote })}</Alert>}
        {q.subjects.length > 0 && (
          <Stack direction="row" flexWrap="wrap" useFlexGap spacing={0.75} sx={{ mt: 1 }}>
            {q.subjects.map((s, i) => <Chip key={i} size="small" variant="outlined" label={`${s.name} — ${s.grade}`} />)}
          </Stack>
        )}
        {confirm && (
          <Alert severity="warning" sx={{ mt: 1.5 }} action={
            <Stack direction="row" spacing={1}>
              <Button color="inherit" size="small" onClick={() => setConfirm(false)}>{t('other.cancel')}</Button>
              <Button color="error" size="small" variant="contained" disabled={removing} onClick={() => { setConfirm(false); onRemove(); }}>{t('app.remove')}</Button>
            </Stack>}>
            {t('other.removeConfirm', { name: q.awardName })}
          </Alert>
        )}
      </CardContent>
    </Card>
  );
}
