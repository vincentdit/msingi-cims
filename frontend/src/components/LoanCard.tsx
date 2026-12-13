import SavingsIcon from '@mui/icons-material/SavingsOutlined';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import { Box, Button, Card, CardContent, Chip, Collapse, Stack, Typography } from '@mui/material';
import { alpha, useTheme } from '@mui/material/styles';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { HESLB, LOAN_ITEMS, LOAN_WHO, loanText } from './heslb';

/** b311: the HESLB loan on a programme's page: what it can cover, who can apply, how, with HESLB's own link. */
export function LoanCard({ cluster }: { cluster: number }) {
  const { i18n } = useTranslation();
  const lang = i18n.language === 'sw' ? 'sw' : 'en';
  const L = loanText(lang);
  const theme = useTheme();
  const [more, setMore] = useState(false);
  const green = theme.palette.success.main;
  const items = LOAN_ITEMS[lang];
  return (
    <Card variant="outlined" sx={{ borderRadius: 3, borderColor: alpha(green, 0.5), bgcolor: alpha(green, 0.05) }}>
      <CardContent>
        <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
          <SavingsIcon sx={{ color: green }} />
          <Typography variant="h6" sx={{ fontSize: 18, flexGrow: 1 }}>{L.title}</Typography>
          <Chip size="small" label={cluster === 1 ? L.cluster1 : L.cluster2} sx={{ bgcolor: alpha(green, 0.14), color: 'success.dark', fontWeight: 700 }} />
        </Stack>
        <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1, fontWeight: 600 }}>{L.covers}</Typography>
        <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr' }, columnGap: 2, rowGap: 0.5, mt: 0.5 }}>
          {(more ? items : items.slice(0, 4)).map(([k, v]) => (
            <Typography key={k} variant="body2"><strong>{k}</strong>: {v}</Typography>
          ))}
        </Box>
        <Collapse in={more}>
          <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1.5, fontWeight: 600 }}>{L.who}</Typography>
          <Box component="ul" sx={{ m: 0, pl: 2.5 }}>
            {LOAN_WHO[lang].map((w) => <li key={w}><Typography variant="body2">{w}</Typography></li>)}
          </Box>
          <Typography variant="body2" sx={{ mt: 1 }}>{L.how}</Typography>
          <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>
            {`${L.note} HESLB: ${HESLB.callCentre} · WhatsApp ${HESLB.whatsapp}`}
          </Typography>
        </Collapse>
        <Stack direction="row" spacing={1} sx={{ mt: 1.25 }}>
          <Button size="small" onClick={() => setMore(!more)}>{more ? L.less : L.more}</Button>
          <Button size="small" endIcon={<OpenInNewIcon fontSize="small" />} href={HESLB.site} target="_blank" rel="noopener noreferrer">{L.guidelines}</Button>
        </Stack>
      </CardContent>
    </Card>
  );
}
