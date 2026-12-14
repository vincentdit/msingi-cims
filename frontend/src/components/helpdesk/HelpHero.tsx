import EmailOutlinedIcon from '@mui/icons-material/EmailOutlined';
import PhoneOutlinedIcon from '@mui/icons-material/PhoneOutlined';
import SearchIcon from '@mui/icons-material/Search';
import WhatsAppIcon from '@mui/icons-material/WhatsApp';
import { Box, Button, Card, InputAdornment, Stack, TextField, Typography, alpha, useTheme } from '@mui/material';
import { useTranslation } from 'react-i18next';
import { useInstitution } from '../InstitutionContext';
import { useGepg } from '../HowToPay';

type Contacts = { phones?: string[]; whatsapp?: string | null; admissionsEmail?: string | null };

/**
 * b361: the top of a Help page: the question on the institution's colour, the search of the answers in reach, and the institution's
 * phone, WhatsApp and email for those who would rather call.
 */
export default function HelpHero({ query, onQuery, subtitle }: { query: string; onQuery: (q: string) => void; subtitle: string }) {
  const { t } = useTranslation();
  const inst = useInstitution();
  const theme = useTheme();
  const gepg = useGepg();
  const b = inst.branding as typeof inst.branding & Contacts;
  const colour = inst.branding.primaryColor && /^#[0-9A-Fa-f]{6}$/.test(inst.branding.primaryColor) ? inst.branding.primaryColor : theme.palette.primary.main;
  const phone = inst.contactPhone || b.phones?.[0];
  const email = b.admissionsEmail || inst.contactEmail;
  const digits = (s: string) => s.replace(/[^\d+]/g, '');
  const wa = b.whatsapp ? digits(b.whatsapp).replace(/^0/, '255').replace(/^\+/, '') : null;
  const contacts = [
    phone && { key: 'call', icon: <PhoneOutlinedIcon fontSize="small" />, label: phone, href: `tel:${digits(phone)}` },
    wa && { key: 'wa', icon: <WhatsAppIcon fontSize="small" />, label: 'WhatsApp', href: `https://wa.me/${wa}` },
    email && { key: 'mail', icon: <EmailOutlinedIcon fontSize="small" />, label: email, href: `mailto:${email}` },
  ].filter(Boolean) as { key: string; icon: JSX.Element; label: string; href: string }[];
  return (
    <Card sx={{ position: 'relative', overflow: 'hidden', borderRadius: 4, border: 0, mb: 3, color: '#fff',
      background: `linear-gradient(135deg, ${colour} 0%, ${alpha('#0F1B2D', 0.96)} 100%)`, boxShadow: '0 18px 50px rgba(15,27,45,.14)' }}>
      <Box aria-hidden sx={{ position: 'absolute', width: 320, height: 320, borderRadius: '50%', border: '48px solid rgba(255,255,255,.06)', right: -110, top: -140 }} />
      <Box aria-hidden sx={{ position: 'absolute', width: 160, height: 160, borderRadius: '50%', bgcolor: 'rgba(255,255,255,.05)', right: 160, bottom: -90 }} />
      <Box sx={{ position: 'relative', p: { xs: 3, sm: 5 } }}>
        <Typography variant="overline" sx={{ opacity: 0.8, letterSpacing: 1.5 }}>{t('helpPage.kicker', { name: inst.shortName ?? inst.name })}</Typography>
        <Typography component="h1" sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: { xs: 28, sm: 36 }, lineHeight: 1.15, mt: 0.5 }}>{t('helpPage.title')}</Typography>
        <Typography sx={{ mt: 1, opacity: 0.9, maxWidth: 640 }}>{subtitle}</Typography>
        <TextField fullWidth value={query} onChange={(e) => onQuery(e.target.value)} placeholder={gepg ? t('helpPage.searchGepg') : t('helpPage.search')}
          slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> }, htmlInput: { 'aria-label': t('helpPage.search') } }}
          sx={{ mt: 3, maxWidth: 720, '& .MuiOutlinedInput-root': { bgcolor: '#fff', borderRadius: 3, fontSize: 17, '& fieldset': { border: 0 } },
            '& input': { py: 1.75 }, boxShadow: '0 8px 24px rgba(0,0,0,.18)', borderRadius: 3 }} />
        {contacts.length > 0 && (
          <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" alignItems="center" sx={{ mt: 2.5 }}>
            <Typography variant="body2" sx={{ opacity: 0.85, mr: 0.5 }}>{t('helpPage.orReach')}</Typography>
            {contacts.map((c) => (
              <Button key={c.key} component="a" href={c.href} target={c.key === 'wa' ? '_blank' : undefined} rel="noopener" size="small" startIcon={c.icon}
                sx={{ color: '#fff', bgcolor: 'rgba(255,255,255,.14)', borderRadius: 5, px: 1.5, textTransform: 'none', fontWeight: 600,
                  '&:hover': { bgcolor: 'rgba(255,255,255,.24)' }, maxWidth: '100%', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{c.label}</Button>
            ))}
          </Stack>
        )}
      </Box>
    </Card>
  );
}
