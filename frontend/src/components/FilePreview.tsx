import CloseIcon from '@mui/icons-material/Close';
import DownloadIcon from '@mui/icons-material/Download';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import ZoomInIcon from '@mui/icons-material/ZoomIn';
import ZoomOutIcon from '@mui/icons-material/ZoomOut';
import { Alert, Box, Button, CircularProgress, Dialog, DialogContent, DialogTitle, IconButton, Stack, Tooltip, Typography, useMediaQuery, useTheme } from '@mui/material';
import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { fetchPrivateFile, type Realm } from '../api/client';
import PdfPages from './PdfPages';

type Shown = { title: string; path: string; realm: Realm; fileName?: string };
type Loaded = { url: string; type: string; name: string; blob: Blob };

/**
 * b357: a document or scan shown in CIMS, not downloaded: a PDF drawn page by page, an image, both zoomable; Download (and Open in a
 * new tab) for whoever needs the file itself.
 */
export function useFilePreview(): [ReactNode, (title: string, path: string, realm: Realm, fileName?: string) => void] {
  const [shown, setShown] = useState<Shown | null>(null);
  const open = useCallback((title: string, path: string, realm: Realm, fileName?: string) => setShown({ title, path, realm, fileName }), []);
  return [shown ? <FilePreviewDialog key={shown.path} {...shown} onClose={() => setShown(null)} /> : null, open];
}

function FilePreviewDialog({ title, path, realm, fileName, onClose }: Shown & { onClose: () => void }) {
  const { t } = useTranslation();
  const theme = useTheme();
  const phone = useMediaQuery(theme.breakpoints.down('sm'));
  const [file, setFile] = useState<Loaded | null>(null);
  const [error, setError] = useState(false);
  const [zoom, setZoom] = useState(1);
  // b361: when pdf.js cannot draw a PDF, the browser's own viewer shows it (on a computer); a phone gets the message
  const [native, setNative] = useState(false);
  const pdfFailed = useCallback(() => (phone ? setError(true) : setNative(true)), [phone]);
  useEffect(() => {
    let url: string | null = null;
    let live = true;
    fetchPrivateFile(path, realm).then((f) => {
      url = f.url;
      if (live) setFile({ ...f, name: fileName ?? f.name });
      else URL.revokeObjectURL(f.url);
    }).catch(() => live && setError(true));
    return () => { live = false; if (url) URL.revokeObjectURL(url); };
  }, [path, realm, fileName]);
  const pdf = file?.type.includes('pdf');
  const image = file?.type.startsWith('image/');
  const save = () => {
    if (!file) return;
    const a = document.createElement('a');
    a.href = file.url;
    a.download = file.name;
    a.click();
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg" fullScreen={phone} PaperProps={{ sx: { height: phone ? '100%' : '92vh' } }}>
      <DialogTitle sx={{ display: 'flex', alignItems: 'center', gap: 1, py: 1.25, pr: 1 }}>
        <Box sx={{ flex: 1, minWidth: 0 }}>
          <Typography variant="subtitle1" fontWeight={700} noWrap>{title}</Typography>
          {file && <Typography variant="caption" color="text.secondary" noWrap display="block">{file.name}</Typography>}
        </Box>
        <Stack direction="row" spacing={0.5} alignItems="center">
          {(image || pdf) && <>
            <Tooltip title={t('preview.zoomOut')}><span><IconButton size="small" disabled={zoom <= 0.5} onClick={() => setZoom((z) => Math.max(0.5, z - 0.25))}><ZoomOutIcon /></IconButton></span></Tooltip>
            <Tooltip title={t('preview.zoomIn')}><span><IconButton size="small" disabled={zoom >= 3} onClick={() => setZoom((z) => Math.min(3, z + 0.25))}><ZoomInIcon /></IconButton></span></Tooltip>
          </>}
          {file && !phone && <Tooltip title={t('preview.newTab')}><IconButton size="small" onClick={() => window.open(file.url, '_blank')}><OpenInNewIcon /></IconButton></Tooltip>}
          <Button size="small" variant="contained" startIcon={<DownloadIcon />} disabled={!file} onClick={save}>{t('preview.download')}</Button>
          <IconButton onClick={onClose} aria-label={t('preview.close')}><CloseIcon /></IconButton>
        </Stack>
      </DialogTitle>
      <DialogContent dividers sx={{ p: 0, bgcolor: '#525659', display: 'flex', alignItems: 'stretch', justifyContent: 'center', overflow: 'auto' }}>
        {error ? (
          <Box sx={{ p: 3, width: '100%' }}><Alert severity="error">{t('preview.failed')}</Alert></Box>
        ) : !file ? (
          <Box sx={{ display: 'grid', placeItems: 'center', width: '100%' }}><CircularProgress sx={{ color: '#fff' }} /></Box>
        ) : pdf ? (
          native ? <Box component="iframe" src={file.url} title={title} sx={{ border: 0, width: '100%', height: '100%', bgcolor: '#fff' }} />
            : <PdfPages data={file.blob} zoom={zoom} onError={pdfFailed} />
        ) : image ? (
          <Box sx={{ p: 2, width: '100%', textAlign: 'center' }}>
            <Box component="img" src={file.url} alt={title} sx={{ width: `${zoom * 100}%`, maxWidth: zoom === 1 ? '100%' : 'none', height: 'auto', bgcolor: '#fff', boxShadow: 3 }} />
          </Box>
        ) : (
          <Box sx={{ p: 3, width: '100%', bgcolor: 'background.paper' }}>
            <Alert severity="info" action={<Button color="inherit" onClick={() => window.open(file.url, '_blank')}>{t('preview.open')}</Button>}>
              {t('preview.noPreview')}
            </Alert>
          </Box>
        )}
      </DialogContent>
    </Dialog>
  );
}
