import { Box, CircularProgress } from '@mui/material';
import { useEffect, useRef, useState } from 'react';

/**
 * b357: a PDF drawn page by page in the page itself (pdf.js, loaded only when a PDF is shown), so it shows the same on a computer and
 * on a phone, where browsers cannot show a PDF inside a page.
 */
export default function PdfPages({ data, zoom, onError }: { data: Blob; zoom: number; onError: () => void }) {
  const box = useRef<HTMLDivElement>(null);
  const [busy, setBusy] = useState(true);
  useEffect(() => {
    let cancelled = false;
    const holder = box.current;
    (async () => {
      try {
        const pdfjs = await import('pdfjs-dist');
        // the worker is built as an ordinary .js file (served with a script type by any web server)
        if (!pdfjs.GlobalWorkerOptions.workerPort) {
          const PdfWorker = (await import('pdfjs-dist/build/pdf.worker.min.mjs?worker')).default;
          pdfjs.GlobalWorkerOptions.workerPort = new PdfWorker();
        }
        // b361: the file's bytes, not its blob: address: the site's security policy lets pages fetch only from the site itself
        // (connect-src 'self'), so pdf.js could not read a blob: address on the server; and no eval (script-src 'self')
        const doc = await pdfjs.getDocument({ data: new Uint8Array(await data.arrayBuffer()), isEvalSupported: false }).promise;
        if (cancelled || !holder) return;
        holder.innerHTML = '';
        const width = Math.max(320, holder.clientWidth - 32) * zoom;
        const ratio = window.devicePixelRatio || 1;
        for (let i = 1; i <= Math.min(doc.numPages, 30); i++) {
          const page = await doc.getPage(i);
          if (cancelled) return;
          const base = page.getViewport({ scale: 1 });
          const viewport = page.getViewport({ scale: (width / base.width) * ratio });
          const canvas = document.createElement('canvas');
          canvas.width = viewport.width;
          canvas.height = viewport.height;
          canvas.style.width = `${viewport.width / ratio}px`;
          canvas.style.height = `${viewport.height / ratio}px`;
          canvas.style.display = 'block';
          canvas.style.margin = '0 auto 16px auto';
          canvas.style.background = '#fff';
          canvas.style.boxShadow = '0 2px 8px rgba(0,0,0,.35)';
          holder.appendChild(canvas);
          await page.render({ canvasContext: canvas.getContext('2d')!, viewport }).promise;
          if (i === 1) setBusy(false);
        }
        setBusy(false);
      } catch (e) {
        console.warn('The PDF could not be drawn', e);
        if (!cancelled) onError();
      }
    })();
    return () => { cancelled = true; };
  }, [data, zoom, onError]);
  return (
    <Box sx={{ width: '100%', p: 2, overflow: 'auto' }}>
      {busy && <Box sx={{ display: 'grid', placeItems: 'center', py: 6 }}><CircularProgress sx={{ color: '#fff' }} /></Box>}
      <Box ref={box} />
    </Box>
  );
}
