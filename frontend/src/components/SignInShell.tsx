import { Box, Card, CardContent, Stack, ToggleButton, ToggleButtonGroup, Typography, alpha, useTheme, type SxProps, type Theme } from '@mui/material';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { setLanguage } from '../i18n';
import { useInstitution } from './InstitutionContext';
import { InstitutionMark } from './InstitutionMark';
import { useSignInLook } from './SignInLook';
import { usePublicImage } from './usePublicImage';

/** One line of what a portal is for, on the brand side of its sign-in. */
export interface Perk { icon: ReactNode; text: string }

/** b359: the fields of a sign-in form: rounded, and kept white when the browser fills them in. */
export const signInFieldsSx: SxProps<Theme> = {
  '& input:-webkit-autofill': { WebkitBoxShadow: '0 0 0 100px #fff inset', WebkitTextFillColor: 'inherit' },
  '& .MuiOutlinedInput-root': { borderRadius: 2.5 },
};

/** b359: the sign-in's main button. */
export const signInButtonSx: SxProps<Theme> = { py: 1.4, borderRadius: 2.5, fontSize: 16, fontWeight: 700 };

/** English or Kiswahili, at the top of a sign-in. */
export function LanguageToggle() {
  const { i18n } = useTranslation();
  return (
    <ToggleButtonGroup size="small" exclusive value={i18n.language === 'sw' ? 'sw' : 'en'} onChange={(_, v) => v && setLanguage(v)} aria-label="Language">
      <ToggleButton value="en" sx={{ px: 1.1, py: 0.25, fontWeight: 700 }}>EN</ToggleButton>
      <ToggleButton value="sw" sx={{ px: 1.1, py: 0.25, fontWeight: 700 }}>SW</ToggleButton>
    </ToggleButtonGroup>
  );
}

/**
 * b359: the brand side of a sign-in card: the mark and name on the colour (or a photo shaded in it), what the portal is, and what it
 * is for. On a phone it is a band above the form with the mark and the name only.
 */
export function BrandPanel({ mark, name, portal, tagline, colour, photo, perks }: {
  mark: ReactNode; name: string; portal: string; tagline?: string; colour: string; photo?: string | null; perks: Perk[];
}) {
  return (
    <Box sx={{ position: 'relative', overflow: 'hidden', color: '#fff', p: { xs: 2.5, sm: 4.5 }, display: 'flex', flexDirection: 'column', gap: 3,
      minHeight: { md: 500 },
      background: photo
        ? `linear-gradient(160deg, ${alpha(colour, 0.92)} 0%, ${alpha('#0F1B2D', 0.88)} 100%), url(${photo}) center / cover no-repeat`
        : `linear-gradient(160deg, ${colour} 0%, #0F1B2D 100%)` }}>
      {/* soft rings for depth */}
      <Box aria-hidden sx={{ position: 'absolute', width: 260, height: 260, borderRadius: '50%', border: '40px solid rgba(255,255,255,.06)', right: -90, bottom: -90 }} />
      <Box aria-hidden sx={{ position: 'absolute', width: 120, height: 120, borderRadius: '50%', bgcolor: 'rgba(255,255,255,.05)', right: 40, top: -40 }} />
      <Stack direction="row" spacing={1.5} alignItems="center" sx={{ position: 'relative' }}>
        {mark}
        <Box sx={{ minWidth: 0 }}>
          <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: { xs: 18, sm: 20 }, lineHeight: 1.2 }}>{name}</Typography>
          <Typography variant="caption" sx={{ opacity: 0.85, letterSpacing: 1, textTransform: 'uppercase' }}>{portal}</Typography>
        </Box>
      </Stack>
      {tagline && (
        <Typography sx={{ position: 'relative', fontSize: { xs: 16, md: 19 }, fontWeight: 600, lineHeight: 1.4, opacity: 0.95, display: { xs: 'none', sm: 'block' } }}>
          {tagline}
        </Typography>
      )}
      <Stack spacing={1.75} sx={{ position: 'relative', mt: { md: 'auto' }, display: { xs: 'none', md: 'flex' } }}>
        {perks.map((p) => (
          <Stack key={p.text} direction="row" spacing={1.5} alignItems="center">
            <Box sx={{ width: 36, height: 36, borderRadius: 2, bgcolor: 'rgba(255,255,255,.14)', display: 'grid', placeItems: 'center', flexShrink: 0 }}>{p.icon}</Box>
            <Typography variant="body2" sx={{ opacity: 0.95 }}>{p.text}</Typography>
          </Stack>
        ))}
      </Stack>
    </Box>
  );
}

/** The institution's brand side: its logo (or initials), short name, tagline, and its campus photo when it has one. */
export function InstitutionBrandPanel({ portal, perks }: { portal: string; perks: Perk[] }) {
  const inst = useInstitution();
  const theme = useTheme();
  const photo = usePublicImage(inst.campusPhoto?.url);
  const colour = inst.branding.primaryColor && /^#[0-9A-Fa-f]{6}$/.test(inst.branding.primaryColor) ? inst.branding.primaryColor : theme.palette.primary.main;
  return (
    <BrandPanel mark={<InstitutionMark size={56} framed />} name={inst.shortName ?? inst.name} portal={portal}
      tagline={inst.branding.tagline || (inst.shortName ? inst.name : undefined)} colour={colour} photo={photo} perks={perks} />
  );
}

/** The card of a sign-in: the brand side and the form side, with the title, an optional corner (the language) and the form. */
export function SignInCard({ panel, title, subtitle, corner, children }: {
  panel: ReactNode; title: ReactNode; subtitle?: ReactNode; corner?: ReactNode; children: ReactNode;
}) {
  return (
    <Card sx={{ width: '100%', borderRadius: 4, overflow: 'hidden', boxShadow: '0 18px 50px rgba(15,27,45,.14)', display: 'grid',
      gridTemplateColumns: { xs: '1fr', md: '5fr 6fr' } }}>
      {panel}
      <CardContent sx={{ p: { xs: 3, sm: 5 }, '&:last-child': { pb: { xs: 3, sm: 5 } } }}>
        <Stack direction="row" spacing={2} alignItems="flex-start" justifyContent="space-between">
          <Typography variant="h4" component="h1" sx={{ fontWeight: 700, fontSize: { xs: 26, sm: 30 } }}>{title}</Typography>
          {corner}
        </Stack>
        {subtitle && <Typography color="text.secondary" sx={{ mt: 0.75 }}>{subtitle}</Typography>}
        <Box sx={{ mt: 3 }}>{children}</Box>
      </CardContent>
    </Card>
  );
}

/**
 * b359: a whole sign-in page (student, staff, family, platform): the card in the middle of a page tinted in the colour, or on the
 * background the institution chose for its sign-in (its colour or campus photo), with links under it.
 */
export function SignInPage({ colour, accent, background, below, children }: {
  colour: string; accent?: string; background?: string | null; below?: ReactNode; children: ReactNode;
}) {
  return (
    <Box sx={{ minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center', px: 2, py: { xs: 3, md: 6 },
      background: background ?? `radial-gradient(1100px 560px at 0% -10%, ${alpha(colour, 0.16)}, transparent), radial-gradient(900px 500px at 110% 110%, ${alpha(accent ?? colour, 0.14)}, transparent), #F4F6F9` }}>
      <Box sx={{ width: '100%', maxWidth: 960 }}>
        {children}
        {below && (
          <Box sx={{ mt: 2.5, textAlign: 'center', color: background ? '#fff' : 'text.secondary', '& a': background ? { color: '#fff' } : {} }}>{below}</Box>
        )}
      </Box>
    </Box>
  );
}

/** The institution's sign-in page: its colour, and the background it chose for its sign-in. */
export function InstitutionSignInPage({ below, children }: { below?: ReactNode; children: ReactNode }) {
  const inst = useInstitution();
  const theme = useTheme();
  const look = useSignInLook();
  return (
    <SignInPage colour={inst.branding.primaryColor ?? theme.palette.primary.main} accent={inst.branding.accentColor} background={look.background} below={below}>
      {children}
    </SignInPage>
  );
}
