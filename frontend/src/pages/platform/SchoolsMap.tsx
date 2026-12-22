import { Alert, Box, Card, CardContent, Stack, Typography } from '@mui/material';
import { useTheme } from '@mui/material/styles';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { platform } from './shared';

// b453: the register's schools on a map, each at its ward's point (else its district's or region's), from GeoNames
interface MapPoint { lat: number; lng: number; region?: string; district?: string; ward?: string; match: 'WARD' | 'DISTRICT' | 'REGION'; schools: number; onCims: number }
interface SchoolsMapData { points: MapPoint[]; placed: number; notPlaced: number; attribution: string }

const W = 720;
const TZ = { west: 29.2, east: 40.6, south: -11.8, north: -0.9 };   // mainland Tanzania, Zanzibar and Pemba

export function SchoolsMap({ region, level }: { region: string; level: string }) {
  const theme = useTheme();
  const qs = new URLSearchParams();
  if (region) qs.set('region', region);
  if (level) qs.set('level', level);
  const map = useQuery({ queryKey: ['platform', 'schools', 'map', qs.toString()], queryFn: () => api<SchoolsMapData>(`/api/platform/schools/map?${qs}`, platform) });
  const d = map.data;
  if (map.isLoading) return <Loading />;
  if (!d) return <ErrorAlert error={map.error} />;
  // a region is shown filling the frame; the whole country otherwise
  const pts = d.points;
  const pad = 0.15;
  const box = region && pts.length ? {
    west: Math.min(...pts.map((p) => p.lng)) - pad, east: Math.max(...pts.map((p) => p.lng)) + pad,
    south: Math.min(...pts.map((p) => p.lat)) - pad, north: Math.max(...pts.map((p) => p.lat)) + pad,
  } : TZ;
  const kx = Math.cos(((box.north + box.south) / 2) * Math.PI / 180);   // keeps the shape true near the equator
  const scale = W / ((box.east - box.west) * kx);
  const H = Math.max(240, Math.min(900, (box.north - box.south) * scale));
  const x = (lng: number) => (lng - box.west) * kx * scale;
  const y = (lat: number) => (box.north - lat) * (H / (box.north - box.south));
  const most = Math.max(1, ...pts.map((p) => p.schools));
  const r = (n: number) => Math.max(1.6, Math.sqrt(n / most) * (region ? 16 : 9));
  const ordered = [...pts].sort((a, b) => b.schools - a.schools);   // big circles first, small ones drawn over them
  return (
    <Card sx={{ mb: 2 }}><CardContent>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1 }}>
        <Typography variant="subtitle1" fontWeight={600}>{region || 'Tanzania'}: {d.placed.toLocaleString()} schools on the map</Typography>
        <Stack direction="row" spacing={2} alignItems="center">
          <Legend colour={theme.palette.primary.main} label="School(s) at a place" />
          <Legend colour={theme.palette.success.main} label="With a school on CIMS" />
        </Stack>
      </Stack>
      {d.notPlaced > 0 && <Alert severity="info" sx={{ mb: 1 }}>{d.notPlaced.toLocaleString()} schools are not on the map: their region, district and ward were not found among Tanzania&apos;s places.</Alert>}
      <Box sx={{ overflowX: 'auto' }}>
        <svg viewBox={`0 0 ${W} ${H}`} width="100%" style={{ maxWidth: W, display: 'block', margin: '0 auto' }} role="img" aria-label={`Map of schools in ${region || 'Tanzania'}`}>
          <rect x={0} y={0} width={W} height={H} fill={theme.palette.action.hover} rx={8} />
          {ordered.map((p) => {
            const cims = p.onCims > 0;
            return (
              <circle key={`${p.lat},${p.lng}`} cx={x(p.lng)} cy={y(p.lat)} r={cims ? Math.max(4, r(p.schools)) : r(p.schools)}
                fill={cims ? theme.palette.success.main : theme.palette.primary.main} fillOpacity={cims ? 0.95 : 0.45}
                stroke={cims ? theme.palette.background.paper : 'none'} strokeWidth={cims ? 1.5 : 0}>
                <title>{[p.ward, p.district, p.region].filter(Boolean).join(', ')}: {p.schools.toLocaleString()} {p.schools === 1 ? 'school' : 'schools'}
                  {cims ? `, ${p.onCims} on CIMS` : ''}{p.match !== 'WARD' ? ` (at the ${p.match === 'DISTRICT' ? 'district' : 'region'}'s point)` : ''}</title>
              </circle>
            );
          })}
        </svg>
      </Box>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
        Each circle is a ward (or, where the ward was not found, its district or region), sized by its number of schools. Points are the place&apos;s,
        not the school&apos;s own position. {d.attribution}.
      </Typography>
    </CardContent></Card>
  );
}

function Legend({ colour, label }: { colour: string; label: string }) {
  return (
    <Stack direction="row" spacing={0.75} alignItems="center">
      <Box sx={{ width: 10, height: 10, borderRadius: '50%', bgcolor: colour }} />
      <Typography variant="caption">{label}</Typography>
    </Stack>
  );
}
