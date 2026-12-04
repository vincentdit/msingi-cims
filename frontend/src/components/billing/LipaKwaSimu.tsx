import DownloadIcon from '@mui/icons-material/Download';
import QrCode2Icon from '@mui/icons-material/QrCode2';
import { Box, Button, Stack, Typography } from '@mui/material';
import { formatTzs } from '../../api/client';
import type { Channel } from './billing';

/**
 * b189: paying Msingi by Lipa kwa Simu (TIPS): the merchant's QR to scan from any mobile money or bank app, or its Lipa namba to
 * enter from the menu. Shown on the institution's Msingi account page and when paying an invoice.
 */
export function LipaKwaSimu({ c, amount, invoiceNo, msingiPhone }: { c: Channel; amount?: number; invoiceNo?: string; msingiPhone?: string }) {
  const saveQr = () => {
    if (!c.qrImage) return;
    const a = document.createElement('a');
    a.href = c.qrImage;
    a.download = `lipa-kwa-simu-${c.accountNumber}.png`;
    a.click();
  };
  return (
    <Box sx={{ borderRadius: 2.5, overflow: 'hidden', border: 1, borderColor: '#1E3A8A33', boxShadow: '0 2px 10px rgba(30, 58, 138, 0.08)' }}>
      <Box sx={{ px: 2, py: 1.25, color: '#fff', background: 'linear-gradient(120deg, #1E3A8A 0%, #2547B8 100%)', borderBottom: '4px solid #F5B800' }}>
        <Stack direction="row" alignItems="center" spacing={1}>
          <QrCode2Icon />
          <Box sx={{ flex: 1 }}>
            <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 17, lineHeight: 1.2 }}>Lipa kwa Simu</Typography>
            <Typography variant="caption" sx={{ opacity: 0.9 }}>TIPS · from every mobile network and bank app</Typography>
          </Box>
        </Stack>
      </Box>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ p: 2, bgcolor: '#F8FAFF' }} alignItems={{ xs: 'center', sm: 'flex-start' }}>
        {c.qrImage && (
          <Stack alignItems="center" spacing={0.5} sx={{ flexShrink: 0 }}>
            <Box sx={{ p: 1, bgcolor: '#fff', borderRadius: 2, border: 1, borderColor: 'divider' }}>
              <img src={c.qrImage} alt={`Lipa kwa Simu QR ${c.accountNumber}`} style={{ width: 150, height: 150, display: 'block', imageRendering: 'pixelated' }} />
            </Box>
            <Typography variant="caption" sx={{ fontWeight: 700, color: '#1E3A8A' }}>Lipa kwa kuscan</Typography>
            <Button size="small" startIcon={<DownloadIcon />} onClick={saveQr}>Save QR</Button>
          </Stack>
        )}
        <Box sx={{ flex: 1, minWidth: 0, width: '100%' }}>
          <Typography variant="caption" color="text.secondary">Lipa namba</Typography>
          <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 26, letterSpacing: 1.5, lineHeight: 1.2, color: '#1E3A8A' }}>{c.accountNumber}</Typography>
          {c.accountName && <Typography sx={{ fontWeight: 600, mb: 1 }}>{c.accountName}</Typography>}
          {amount != null && amount > 0 && <Typography variant="body2" sx={{ mb: 1 }}>Amount: <b>{formatTzs(amount)}</b>{invoiceNo ? <> · invoice <b>{invoiceNo}</b></> : null}</Typography>}
          <Box component="ol" sx={{ m: 0, pl: 2.5, '& li': { mb: 0.25 } }}>
            <li><Typography variant="body2">Scan the QR with your mobile money or bank app (Scan / Lipa kwa QR), <b>or</b></Typography></li>
            <li><Typography variant="body2">open the menu: <b>Lipa kwa Simu › Lipa namba</b> › enter <b>{c.accountNumber}</b> › amount › PIN.</Typography></li>
            <li><Typography variant="body2">Check the name {c.accountName ? <b>{c.accountName}</b> : 'shown'} before you confirm.</Typography></li>
            <li><Typography variant="body2">Send the confirmation message with the invoice number{msingiPhone ? <> to <b>{msingiPhone}</b></> : ' to Msingi'}, so the payment is recorded.</Typography></li>
          </Box>
        </Box>
      </Stack>
    </Box>
  );
}
