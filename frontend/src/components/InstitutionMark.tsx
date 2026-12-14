import { Avatar, Box } from '@mui/material';
import { useInstitution } from './InstitutionContext';
import { usePublicImage } from './usePublicImage';

function initials(name: string) {
  return name.split(/\s+/).filter((w) => /^[A-Za-z]/.test(w) && !/^(of|and|the|na|ya|wa|cha)$/i.test(w)).slice(0, 2).map((w) => w[0]).join('').toUpperCase();
}

/**
 * b309: the institution's mark wherever its name heads a page: the logo uploaded under Settings › Appearance (it was only on documents
 * and posters before), else an older logo address, else the initials badge.
 */
export function InstitutionMark({ size = 40, framed }: { size?: number; framed?: boolean }) {
  const inst = useInstitution();
  const uploaded = usePublicImage(inst.logo?.url);
  const src = uploaded ?? (inst.branding.logoUrl || undefined);
  if (src) {
    return (
      <Box sx={{ height: size, minWidth: size, display: 'grid', placeItems: 'center', flexShrink: 0,
        ...(framed ? { bgcolor: '#fff', borderRadius: 1.5, p: 0.5, boxShadow: 1 } : {}) }}>
        <Box component="img" src={src} alt={inst.shortName ?? inst.name} sx={{ maxHeight: framed ? size - 8 : size, maxWidth: size * 2.5, display: 'block' }} />
      </Box>
    );
  }
  return (
    <Avatar sx={{ bgcolor: 'primary.main', color: '#fff', ...(framed ? { boxShadow: '0 0 0 3px rgba(255,255,255,.85)' } : {}), fontFamily: 'Sora', fontWeight: 700, width: size, height: size, fontSize: size * 0.37, flexShrink: 0 }}>
      {initials(inst.shortName && inst.shortName.length <= 4 ? inst.shortName : inst.name) || (inst.shortName ?? inst.name).slice(0, 2)}
    </Avatar>
  );
}
