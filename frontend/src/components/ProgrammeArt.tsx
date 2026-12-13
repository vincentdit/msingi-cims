import { Box } from '@mui/material';
import { useId, type ReactNode } from 'react';

/**
 * b309: an original picture for a programme's page, chosen from its name and department, drawn with a Tanzanian setting: green hills
 * and maize for agriculture, a village meeting under a mango tree, a dispensary, a soko, a workshop with a solar panel, Kilimanjaro
 * for tourism. Drawn here (no photographs from the web), so it is free to use on adverts and shared links.
 */
export type ArtKind = 'agriculture' | 'ict' | 'community' | 'health' | 'business' | 'engineering' | 'tourism' | 'education' | 'campus';

const RULES: [ArtKind, RegExp][] = [
  ['tourism', /touris|hospitality|hotel|catering|travel|wildlife|tour guid|utalii/],
  ['agriculture', /agri|crop|horticult|livestock|animal|farm|kilimo|fish|forest|bee ?keep|veterinar|range|irrigat/],
  ['ict', /comput|\bict\b|information tech|software|network|data|cyber|multimedia|\bit\b|tehama/],
  ['health', /clinical|health|medic|nurs|pharma|laborator|dental|nutrition|midwif|afya|optometr|radiograph/],
  ['community', /communit|social work|development stud|gender|youth|maendeleo/],
  ['engineering', /electr|mechan|civil|engineer|auto|motor|construct|plumb|weld|survey|architect|mining|renewable|solar/],
  ['business', /business|account|procure|supply|market|financ|bank|record|secret|office|human resource|entrepren|management|biashara|tax|insur/],
  ['education', /educat|teach|early childhood|ualimu/],
];

export function artKind(...text: (string | undefined | null)[]): ArtKind {
  const s = text.filter(Boolean).join(' ').toLowerCase();
  return RULES.find(([, re]) => re.test(s))?.[0] ?? 'campus';
}

const SKIN = ['#5A3420', '#6B3E26', '#7A4A2E', '#4A2A18'];

/** A person: head, body in a kitenge/kanga print or plain colour, standing or seated. */
function Person({ x, y, s = 1, skin = 0, cloth, head, seated, children }:
  { x: number; y: number; s?: number; skin?: number; cloth: string; head?: string; seated?: boolean; children?: ReactNode }) {
  return (
    <g transform={`translate(${x} ${y}) scale(${s})`}>
      {seated
        ? <path d="M-11 0 Q-12 -22 0 -26 Q12 -22 11 0 Z" fill={cloth} />
        : <>
            <path d="M-6 0 L-4 -18 L4 -18 L6 0 Z" fill="#2D2A26" />
            <path d="M-11 -14 Q-12 -38 0 -42 Q12 -38 11 -14 Z" fill={cloth} />
          </>}
      <circle cx="0" cy={seated ? -33 : -49} r="7.5" fill={SKIN[skin % SKIN.length]} />
      {head && <path d={seated ? 'M-8 -36 Q0 -46 8 -36 Q0 -39 -8 -36Z' : 'M-8 -52 Q0 -63 8 -52 Q0 -55 -8 -52Z'} fill={head} />}
      {children}
    </g>
  );
}

function Hills({ far = '#7FB069', near = '#4F8A3C' }: { far?: string; near?: string }) {
  return (
    <>
      <path d="M0 175 Q70 120 150 150 T300 135 T480 150 V300 H0Z" fill={far} />
      <path d="M0 205 Q90 165 190 190 T380 180 T480 195 V300 H0Z" fill={near} />
    </>
  );
}

function Baobab({ x, y, s = 1 }: { x: number; y: number; s?: number }) {
  return (
    <g transform={`translate(${x} ${y}) scale(${s})`}>
      <path d="M-9 0 Q-11 -30 -7 -48 L7 -48 Q11 -30 9 0Z" fill="#8B6B4A" />
      <path d="M-7 -46 L-22 -60 M-3 -48 L-8 -66 M3 -48 L9 -68 M7 -46 L24 -58" stroke="#8B6B4A" strokeWidth="4" strokeLinecap="round" />
      <ellipse cx="-22" cy="-63" rx="11" ry="6" fill="#6E9A4B" />
      <ellipse cx="-6" cy="-70" rx="12" ry="6" fill="#7BA857" />
      <ellipse cx="11" cy="-71" rx="12" ry="6" fill="#6E9A4B" />
      <ellipse cx="25" cy="-61" rx="10" ry="5" fill="#7BA857" />
    </g>
  );
}

function House({ x, y, wall = '#C98B5B' }: { x: number; y: number; wall?: string }) {
  return (
    <g transform={`translate(${x} ${y})`}>
      <rect x="-16" y="-18" width="32" height="18" fill={wall} />
      <path d="M-21 -17 L0 -34 L21 -17Z" fill="#C9A44C" />
      <rect x="-4" y="-11" width="8" height="11" fill="#5A3A22" />
    </g>
  );
}

function Scene({ kind, ids }: { kind: ArtKind; ids: { kitenge: string; kanga: string; sky: string } }) {
  const k = `url(#${ids.kitenge})`, g = `url(#${ids.kanga})`;
  switch (kind) {
    case 'agriculture':
      return (
        <>
          <Hills far="#8DBF6A" near="#5E9B43" />
          {/* terraces and maize rows on the Ruvuma hills */}
          {[0, 1, 2, 3].map((r) => <path key={r} d={`M${-10 + r * 6} ${222 + r * 20} Q240 ${206 + r * 20} 490 ${220 + r * 20}`} stroke="#3F7330" strokeWidth="2" fill="none" opacity="0.5" />)}
          {Array.from({ length: 13 }, (_, i) => (
            <g key={i} transform={`translate(${190 + i * 22} ${250 - (i % 2) * 6})`}>
              <path d="M0 0 V-38" stroke="#4E7A2A" strokeWidth="2.5" />
              <path d="M0 -12 Q-12 -20 -16 -14 M0 -20 Q12 -28 16 -22 M0 -28 Q-10 -36 -13 -32" stroke="#6FA23A" strokeWidth="3" fill="none" strokeLinecap="round" />
              <path d="M0 -38 L-2 -46 M0 -38 L2 -47" stroke="#D9B44A" strokeWidth="2" />
              <ellipse cx="3" cy="-22" rx="2.5" ry="6" fill="#E3C35A" />
            </g>
          ))}
          {/* banana plant */}
          <g transform="translate(70 250)">
            <path d="M0 0 V-60" stroke="#5E8C34" strokeWidth="7" />
            {[[-40, -80], [40, -78], [-30, -95], [32, -96], [0, -105]].map(([dx, dy], i) => <path key={i} d={`M0 -58 Q${dx / 2} ${dy - 6} ${dx} ${dy}`} stroke="#79B043" strokeWidth="9" fill="none" strokeLinecap="round" />)}
            <ellipse cx="8" cy="-54" rx="6" ry="9" fill="#9AC24F" />
          </g>
          {/* farmer with a jembe and a basket */}
          <Person x={150} y={276} s={1.75} skin={1} cloth={g} head="#E2492F">
            <path d="M8 -36 L26 -60" stroke="#6B4A2B" strokeWidth="3" />
            <path d="M22 -64 L32 -58 L28 -52Z" fill="#9AA0A6" />
          </Person>
          <path d="M108 276 Q119 254 130 276Z" fill="#C79A4E" />
        </>
      );
    case 'ict':
      return (
        <>
          <rect width="480" height="300" fill="#EAF0F6" />
          {/* window onto the hills and a baobab */}
          <rect x="300" y="30" width="150" height="110" rx="6" fill="#BFE3F5" stroke="#9AA9B8" strokeWidth="5" />
          <clipPath id={`${ids.sky}-w`}><rect x="302" y="32" width="146" height="106" /></clipPath>
          <g clipPath={`url(#${ids.sky}-w)`}>
            <rect x="302" y="32" width="146" height="106" fill="#9FD4F0" />
            <g transform="translate(300 40) scale(0.31)"><Hills /><Baobab x={250} y={215} s={2.2} /></g>
          </g>
          <rect x="0" y="0" width="480" height="16" fill={k} />
          <rect x="0" y="196" width="480" height="104" fill="#C7A27A" />
          <rect x="40" y="186" width="380" height="12" rx="3" fill="#8A5A36" />
          {/* computers */}
          {[90, 230].map((x) => (
            <g key={x} transform={`translate(${x} 186)`}>
              <rect x="-42" y="-70" width="84" height="56" rx="4" fill="#1F2A37" />
              <rect x="-38" y="-66" width="76" height="48" fill="#2F80ED" />
              <path d="M-30 -56 H10 M-30 -48 H24 M-30 -40 H0 M-30 -32 H18" stroke="#BFE0FF" strokeWidth="3" strokeLinecap="round" />
              <rect x="-6" y="-14" width="12" height="14" fill="#55606B" />
            </g>
          ))}
          <Person x={92} y={240} s={1.7} skin={0} cloth={k} seated />
          <Person x={232} y={240} s={1.7} skin={2} cloth="#1E6F5C" head="#2D2A26" seated />
          {/* a phone in hand: mobile money and apps are part of the course */}
          <g transform="translate(370 214)"><rect x="-12" y="-22" width="24" height="42" rx="4" fill="#1F2A37" /><rect x="-9" y="-18" width="18" height="30" fill="#47B36B" /></g>
        </>
      );
    case 'community':
      return (
        <>
          <Hills far="#A9C77E" near="#C9A46A" />
          <House x={390} y={200} /><House x={430} y={208} wall="#B97A4B" />
          {/* a meeting under the mango tree */}
          <g transform="translate(150 230)">
            <path d="M-8 0 Q-6 -40 -4 -70 L6 -70 Q8 -40 10 0Z" fill="#6B4A2B" />
            <ellipse cx="0" cy="-95" rx="95" ry="45" fill="#3F7A3A" />
            <ellipse cx="-30" cy="-110" rx="50" ry="28" fill="#4C8C44" />
            <ellipse cx="35" cy="-108" rx="45" ry="26" fill="#56994C" />
          </g>
          {[[60, 0, g, '#E2492F'], [95, 1, k, ''], [130, 3, '#D9822B', '#1E6F5C'], [175, 2, g, '#7B3FA0'], [210, 0, '#2F6DB5', ''], [245, 1, k, '#E2492F']].map(([x, sk, cl, hd], i) => (
            <Person key={i} x={x as number} y={262 - (i % 2) * 4} s={1.1} skin={sk as number} cloth={cl as string} head={(hd as string) || undefined} seated />
          ))}
          {/* the facilitator and a flipchart */}
          <g transform="translate(310 262)">
            <path d="M-20 0 L-14 -70 M14 -70 L20 0" stroke="#6B4A2B" strokeWidth="3" />
            <rect x="-22" y="-80" width="44" height="40" fill="#FFFFFF" stroke="#9AA9B8" />
            <path d="M-14 -70 H10 M-14 -62 H14 M-14 -54 H4" stroke="#2F6DB5" strokeWidth="3" />
          </g>
          <Person x={280} y={268} s={1.25} skin={2} cloth="#1E6F5C" />
        </>
      );
    case 'health':
      return (
        <>
          <Hills far="#9CC27A" near="#7DAE5E" />
          {/* a dispensary */}
          <g transform="translate(300 230)">
            <rect x="-110" y="-90" width="220" height="90" fill="#FAFAF7" />
            <rect x="-110" y="-26" width="220" height="10" fill="#2E8B57" />
            <path d="M-122 -88 L0 -128 L122 -88Z" fill="#B5543B" />
            <rect x="-14" y="-52" width="28" height="52" fill="#5B7E9A" />
            {[-80, -50, 50, 80].map((x) => <rect key={x} x={x - 12} y={-72} width={24} height={20} fill="#BFE3F5" stroke="#9AA9B8" />)}
            <g transform="translate(0 -104)"><circle r="14" fill="#FFFFFF" /><path d="M-4 -10 H4 V-4 H10 V4 H4 V10 H-4 V4 H-10 V-4 H-4Z" fill="#2E8B57" /></g>
          </g>
          {/* health worker with a stethoscope, mother with a baby in a kanga */}
          <Person x={120} y={272} s={1.35} skin={1} cloth="#FFFFFF">
            <path d="M-6 -38 Q0 -22 6 -38 M0 -27 V-20" stroke="#2D3748" strokeWidth="2" fill="none" /><circle cx="0" cy="-19" r="2.5" fill="#2D3748" />
          </Person>
          <Person x={180} y={272} s={1.3} skin={3} cloth={g} head="#E2492F">
            <ellipse cx="-9" cy="-30" rx="9" ry="7" fill={k} /><circle cx="-12" cy="-35" r="4" fill={SKIN[0]} />
          </Person>
        </>
      );
    case 'business':
      return (
        <>
          <rect y="200" width="480" height="100" fill="#D8B88A" />
          {/* a soko: stalls with umbrellas, produce and a trader keeping books */}
          {[[90, '#E2492F'], [240, '#2F6DB5'], [390, '#F2A900']].map(([x, c]) => (
            <g key={x as number} transform={`translate(${x} 220)`}>
              <path d="M-60 -95 Q0 -130 60 -95Z" fill={c as string} />
              <path d="M0 -112 V0" stroke="#6B4A2B" strokeWidth="3" />
              <rect x="-55" y="-30" width="110" height="30" fill="#8A5A36" />
              {[-40, -20, 0, 20, 40].map((dx, i) => <circle key={dx} cx={dx} cy={-34} r="8" fill={['#E24A33', '#F2A900', '#6FA23A', '#E24A33', '#F28C28'][i]} />)}
            </g>
          ))}
          <Person x={170} y={280} s={1.35} skin={1} cloth={g} head="#7B3FA0">
            <rect x="8" y="-40" width="16" height="20" fill="#FFFFFF" stroke="#2D3748" /><path d="M11 -34 H21 M11 -29 H21 M11 -24 H18" stroke="#2F6DB5" strokeWidth="1.5" />
          </Person>
          <Person x={320} y={280} s={1.3} skin={2} cloth={k} />
        </>
      );
    case 'engineering':
      return (
        <>
          <Hills far="#9CC27A" near="#C9A46A" />
          {/* a workshop with solar panels and a building going up */}
          <g transform="translate(150 220)">
            <rect x="-100" y="-70" width="200" height="70" fill="#E3E7EC" />
            <path d="M-110 -68 L-80 -100 H80 L110 -68Z" fill="#7E8A97" />
            {[-60, -20, 20].map((x) => <rect key={x} x={x} y={-96} width={34} height={22} fill="#1F4E8C" stroke="#BFD3EA" transform="skewX(-12)" />)}
            <rect x="-30" y="-48" width="60" height="48" fill="#4A5563" />
          </g>
          <g transform="translate(380 230)" stroke="#8A5A36" strokeWidth="3">
            <path d="M-50 0 V-110 M50 0 V-110 M-50 -36 H50 M-50 -72 H50 M-50 -110 H50 M-50 0 L50 -36 M-50 -36 L50 -72" />
          </g>
          <rect x="350" y="180" width="60" height="50" fill="#C98B5B" />
          <Person x={280} y={272} s={1.35} skin={1} cloth="#F28C28">
            <path d="M-9 -55 Q0 -66 9 -55Z" fill="#F2C200" />
            <path d="M10 -32 L24 -42" stroke="#55606B" strokeWidth="4" strokeLinecap="round" />
          </Person>
          <rect x="300" y="256" width="26" height="16" fill="#C0392B" />
        </>
      );
    case 'tourism':
      return (
        <>
          {/* Kilimanjaro, acacia and giraffes */}
          <path d="M120 170 L230 70 Q240 62 250 70 L370 170Z" fill="#7A8BA0" />
          <path d="M205 93 L230 70 Q240 62 250 70 L276 94 Q262 88 252 96 Q240 86 228 96 Q216 88 205 93Z" fill="#FFFFFF" />
          <path d="M0 185 Q120 160 240 178 T480 172 V300 H0Z" fill="#D8BC6A" />
          <path d="M0 230 Q120 210 260 228 T480 222 V300 H0Z" fill="#C9A44C" />
          <g transform="translate(90 222)">
            <path d="M0 0 V-46" stroke="#5A3A22" strokeWidth="5" />
            <ellipse cx="0" cy="-52" rx="52" ry="10" fill="#4F7A34" />
          </g>
          {[[330, 1], [380, 0.8]].map(([x, s]) => (
            <g key={x} transform={`translate(${x} 228) scale(${s})`} fill="#D9A441">
              <path d="M-16 0 V-26 M-8 0 V-26 M8 0 V-26 M16 0 V-26" stroke="#B9822D" strokeWidth="3" />
              <ellipse cx="0" cy="-30" rx="22" ry="10" />
              <path d="M14 -34 L30 -78 L36 -76 L22 -30Z" />
              <ellipse cx="34" cy="-80" rx="7" ry="4" />
            </g>
          ))}
          <g transform="translate(200 262)">
            <rect x="-48" y="-30" width="96" height="26" rx="6" fill="#4E6B3A" />
            <rect x="-38" y="-46" width="70" height="18" rx="3" fill="#E8D9A8" />
            <circle cx="-28" cy="-2" r="10" fill="#2D2A26" /><circle cx="28" cy="-2" r="10" fill="#2D2A26" />
          </g>
        </>
      );
    case 'education':
      return (
        <>
          <rect width="480" height="300" fill="#F3EEE4" />
          <rect x="0" y="0" width="480" height="16" fill={k} />
          <rect x="70" y="40" width="300" height="130" rx="6" fill="#244A3B" stroke="#8A5A36" strokeWidth="8" />
          <text x="100" y="95" fill="#F5F5F0" fontSize="30" fontFamily="Georgia, serif">A B C · 1 2 3</text>
          <text x="100" y="140" fill="#F5F5F0" fontSize="22" fontFamily="Georgia, serif">Karibu darasani</text>
          <rect y="215" width="480" height="85" fill="#B88A5A" />
          <Person x={410} y={265} s={1.35} skin={1} cloth={g} head="#1E6F5C" />
          {[110, 180, 250, 320].map((x, i) => <Person key={x} x={x} y={282} s={1.1} skin={i} cloth={i % 2 ? '#2F6DB5' : '#FFFFFF'} seated />)}
        </>
      );
    default:
      return (
        <>
          <Hills />
          <g transform="translate(240 230)">
            <rect x="-130" y="-80" width="260" height="80" fill="#F4F1EA" />
            <path d="M-140 -78 L0 -120 L140 -78Z" fill="#B5543B" />
            {[-100, -60, -20, 20, 60, 100].map((x) => <rect key={x} x={x - 10} y={-64} width={20} height={22} fill="#BFE3F5" />)}
            <rect x="-14" y="-36" width="28" height="36" fill="#5B7E9A" />
          </g>
          <Baobab x={70} y={240} s={1.3} />
          {[300, 340, 380].map((x, i) => <Person key={x} x={x} y={280} s={1.1} skin={i} cloth={i === 1 ? k : '#2F6DB5'} />)}
        </>
      );
  }
}

/** The picture itself, filling its box (aspect 8:5). */
export function ProgrammeArt({ kind, sx }: { kind: ArtKind; sx?: object }) {
  const id = useId().replace(/:/g, '');
  const ids = { kitenge: `kt${id}`, kanga: `kg${id}`, sky: `sk${id}` };
  return (
    <Box component="svg" viewBox="0 0 480 300" preserveAspectRatio="xMidYMid slice" role="img" aria-label={kind}
      sx={{ display: 'block', width: '100%', height: '100%', ...sx }}>
      <defs>
        <linearGradient id={ids.sky} x1="0" y1="0" x2="0" y2="1"><stop offset="0" stopColor="#8EC9EE" /><stop offset="1" stopColor="#EAF5FB" /></linearGradient>
        {/* kitenge: bold rings; kanga: border and dots */}
        <pattern id={ids.kitenge} width="12" height="12" patternUnits="userSpaceOnUse">
          <rect width="12" height="12" fill="#F2A900" /><circle cx="6" cy="6" r="4" fill="#1E6F5C" /><circle cx="6" cy="6" r="1.8" fill="#E2492F" />
        </pattern>
        <pattern id={ids.kanga} width="10" height="10" patternUnits="userSpaceOnUse">
          <rect width="10" height="10" fill="#2F6DB5" /><circle cx="5" cy="5" r="2" fill="#F2C200" /><path d="M0 0 H10" stroke="#E2492F" strokeWidth="2" />
        </pattern>
      </defs>
      <rect width="480" height="300" fill={`url(#${ids.sky})`} />
      <circle cx="420" cy="52" r="24" fill="#FFD45C" opacity="0.9" />
      <Scene kind={kind} ids={ids} />
    </Box>
  );
}
