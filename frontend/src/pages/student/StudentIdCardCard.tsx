import BadgeIcon from '@mui/icons-material/Badge';
import LockIcon from '@mui/icons-material/Lock';
import PhotoCameraIcon from '@mui/icons-material/PhotoCamera';
import PrintIcon from '@mui/icons-material/Print';
import { Alert, Box, Button, Card, CardContent, Chip, Stack, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api, download, formatDate, formatDateTime, privateImageUrl, uploadForm } from '../../api/client';
import { ErrorAlert } from '../../components/common';

interface PhotoState { status: 'PENDING' | 'VERIFIED' | 'REJECTED'; uploadedBy: string; uploadedAt?: string; verifiedAt?: string; reviewNote?: string }
interface MyIdCard {
  photo?: PhotoState; canUpload: boolean; canPrint: boolean; printBlocker?: string;
  card?: { cardNo: string; validUntil: string; verificationCode: string; issuedAt: string };
}

const COLOUR = { PENDING: 'warning', VERIFIED: 'success', REJECTED: 'error' } as const;

/**
 * b188: the student's own photo and ID card. The student uploads the photo following strict rules; Registry compares it with the
 * student in person and verifies it, after which it is locked. The card issued from it can be printed here while it is valid.
 */
export default function StudentIdCardCard() {
  const { t } = useTranslation();
  const qc = useQueryClient();
  const key = ['student', 'id-card'];
  const q = useQuery({ queryKey: key, queryFn: () => api<MyIdCard>('/api/student/id-card', { realm: 'student' }) });
  const [url, setUrl] = useState<string | null>(null);
  const d = q.data;
  useEffect(() => {
    let u: string | null = null;
    if (d?.photo) privateImageUrl(`/api/student/photo?v=${d.photo.uploadedAt ?? ''}`, 'student').then((x) => { u = x; setUrl(x); }).catch(() => setUrl(null));
    else setUrl(null);
    return () => { if (u) URL.revokeObjectURL(u); };
  }, [d?.photo?.uploadedAt, d?.photo]);
  const upload = useMutation({
    mutationFn: (f: File) => { const fd = new FormData(); fd.append('file', f); return uploadForm<MyIdCard>('/api/student/photo', 'student', fd); },
    onSuccess: (x) => qc.setQueryData(key, x),
  });
  const print = useMutation({ mutationFn: () => download('/api/student/id-card.pdf', 'student', `id-card-${d?.card?.cardNo ?? 'student'}.pdf`) });
  if (!d) return <ErrorAlert error={q.error} />;
  const rules = t('student.idCard.rules', { returnObjects: true }) as string[];
  const p = d.photo;
  return (
    <Card sx={{ borderRadius: 3 }}>
      <CardContent>
        <Typography variant="h6" sx={{ mb: 1.5 }}>{t('student.idCard.title')}</Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2.5} alignItems={{ xs: 'center', sm: 'flex-start' }}>
          <Box sx={{ width: 132, height: 165, flexShrink: 0, border: 1, borderColor: 'divider', borderRadius: 1.5, overflow: 'hidden', bgcolor: 'action.hover',
            display: 'flex', alignItems: 'center', justifyContent: 'center', position: 'relative' }}>
            {url ? <img src={url} alt={t('student.idCard.title')} style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
              : <Typography variant="caption" color="text.secondary" sx={{ textAlign: 'center', px: 1 }}>{t('student.idCard.none')}</Typography>}
            {p?.status === 'VERIFIED' && <LockIcon fontSize="small" sx={{ position: 'absolute', right: 4, bottom: 4, color: 'success.main', bgcolor: 'background.paper', borderRadius: '50%', p: 0.25 }} />}
          </Box>
          <Box sx={{ flex: 1, minWidth: 0, width: '100%' }}>
            {p && <Chip size="small" color={COLOUR[p.status]} label={t(`student.idCard.${p.status}`)} sx={{ mb: 1 }} />}
            {p?.status === 'PENDING' && <Typography variant="body2" color="text.secondary">{t('student.idCard.pendingHelp')}</Typography>}
            {p?.status === 'REJECTED' && <Alert severity="error" sx={{ mb: 1 }}>{t('student.idCard.rejected', { reason: p.reviewNote ?? '' })}</Alert>}
            {p?.status === 'VERIFIED' && <Typography variant="body2" color="text.secondary">{t('student.idCard.verified', { when: formatDateTime(p.verifiedAt) })}</Typography>}

            {d.canUpload && (
              <Box sx={{ mt: 1.5 }}>
                <Alert severity="info" icon={false} sx={{ mb: 1.5 }}>
                  <Typography variant="subtitle2">{t('student.idCard.rulesTitle')}</Typography>
                  <Box component="ul" sx={{ m: 0, mt: 0.5, pl: 2.5 }}>{rules.map((r) => <li key={r}><Typography variant="body2">{r}</Typography></li>)}</Box>
                  <Typography variant="body2" sx={{ mt: 1, fontWeight: 600 }}>{t('student.idCard.warning')}</Typography>
                </Alert>
                <Button variant="contained" component="label" startIcon={<PhotoCameraIcon />} disabled={upload.isPending}>
                  {p ? t('student.idCard.replace') : t('student.idCard.upload')}
                  <input hidden type="file" accept="image/jpeg,image/png" onChange={(e) => { const f = e.target.files?.[0]; e.target.value = ''; if (f) upload.mutate(f); }} />
                </Button>
              </Box>
            )}
            <ErrorAlert error={upload.error ?? print.error} />

            <Box sx={{ mt: 2, pt: 1.5, borderTop: 1, borderColor: 'divider' }}>
              <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 0.5 }}>
                <BadgeIcon fontSize="small" color="primary" />
                <Typography variant="subtitle2">{t('student.idCard.card')}</Typography>
              </Stack>
              {d.card && (
                <Typography variant="body2">
                  {t('student.idCard.cardNo')}: <b style={{ fontFamily: 'monospace' }}>{d.card.cardNo}</b> · {t('student.idCard.validUntil')} {formatDate(d.card.validUntil)}
                </Typography>
              )}
              {d.canPrint ? (
                <>
                  <Button variant="outlined" startIcon={<PrintIcon />} sx={{ mt: 1 }} disabled={print.isPending} onClick={() => print.mutate()}>{t('student.idCard.print')}</Button>
                  <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5 }}>{t('student.idCard.printHelp')}</Typography>
                </>
              ) : <Typography variant="body2" color="text.secondary">{d.card ? d.printBlocker : t('student.idCard.noCard')}</Typography>}
            </Box>
          </Box>
        </Stack>
      </CardContent>
    </Card>
  );
}
