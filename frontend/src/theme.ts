import { STACKED_TABLE_CSS } from './components/phoneLayout';
import { createElement } from 'react';
import { createTheme } from '@mui/material/styles';
import { translateUi, uiLanguage } from './locale/ui';

// MUI's own wording (pagination, autocomplete) is not in our JSX, so it is put into Kiswahili here, at render time
const RowsPerPage = () => translateUi('Rows per page:');
const Ui = ({ text }: { text: string }) => translateUi(text);
const rows = ({ from, to, count }: { from: number; to: number; count: number }) =>
  `${from}–${to} ${uiLanguage() === 'sw' ? 'kati ya' : 'of'} ${count !== -1 ? count : uiLanguage() === 'sw' ? `zaidi ya ${to}` : `more than ${to}`}`;

/** A colour's relative luminance (WCAG). */
function luminance(hex: string) {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex.trim());
  if (!m) return 0.1;
  const v = parseInt(m[1], 16);
  return [(v >> 16) & 255, (v >> 8) & 255, v & 255].map((c) => {
    const x = c / 255;
    return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4;
  }).reduce((a, x, i) => a + x * [0.2126, 0.7152, 0.0722][i], 0);
}

/** Darkens a colour until white text on it (and it as text on white) reads at 4.5:1, so buttons never look faded. */
/** b304: phones and narrow windows (below the sm breakpoint, 600px). */
const PHONE = '@media (max-width: 599.95px)';

export function readable(hex: string) {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex.trim());
  if (!m) return hex;
  let [r, g, b] = [0, 8, 16].map((sh) => (parseInt(m[1], 16) >> (16 - sh)) & 255);
  const hexOf = () => `#${[r, g, b].map((c) => Math.round(c).toString(16).padStart(2, '0')).join('')}`;
  for (let i = 0; i < 40 && 1.05 / (luminance(hexOf()) + 0.05) < 4.5; i++) { r *= 0.92; g *= 0.92; b *= 0.92; }
  return hexOf();
}

/** Builds the portal theme from the institution's branding colours. */
export function buildTheme(primaryIn = '#1F4E8C', accentIn = '#12715B') {
  const primary = readable(primaryIn);
  const accent = readable(accentIn);
  return createTheme({
    palette: {
      primary: { main: primary },
      secondary: { main: accent },
      // darker than MUI's defaults so text and chips in these colours meet WCAG AA contrast (4.5:1)
      warning: { main: '#8A5A00' },
      info: { main: '#0277BD' },
      background: { default: '#F4F6FA', paper: '#FFFFFF' },
      text: { primary: '#0F1B2D', secondary: '#4A5568' },
      divider: '#E3E8EF',
    },
    shape: { borderRadius: 10 },
    typography: {
      fontFamily: '"Inter", system-ui, -apple-system, "Segoe UI", Roboto, sans-serif',
      h1: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 700 },
      h2: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 700 },
      h3: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 700 },
      h4: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 700 },
      button: { textTransform: 'none', fontWeight: 600 },
      // b181: a denser type scale so a page's cards fit on one screen
      h5: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 600, fontSize: '1.4rem' },
      h6: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 600, fontSize: '1.05rem' },
      subtitle1: { fontSize: '0.9375rem' },
      body1: { fontSize: '0.9rem' },
      body2: { fontSize: '0.8125rem' },
    },
    components: {
      // b431: the spinners too (axe aria-progressbar-name, seen on the public home page while it loads)
      MuiCircularProgress: { defaultProps: { 'aria-label': 'Loading' } },
      // b318: on a phone a list table reads as cards (components/phoneLayout.ts marks the tables)
      MuiCssBaseline: { styleOverrides: STACKED_TABLE_CSS },
      // b318: stacks space their items with gap, so a row that wraps on a phone lines up on the left
      MuiStack: { defaultProps: { useFlexGap: true } },
      // buttons keep their label on one line and their size in a row of fields (b101)
      MuiButton: {
        defaultProps: { disableElevation: true },
        styleOverrides: {
          root: { borderRadius: 8, paddingInline: 16, whiteSpace: 'nowrap', flexShrink: 0, minHeight: 36, lineHeight: 1.3 },
          sizeSmall: { minHeight: 30, paddingInline: 10 },
          outlined: { borderWidth: 1.5, '&:hover': { borderWidth: 1.5 } },
        },
      },
      MuiIconButton: { styleOverrides: { root: { flexShrink: 0 } } },
      MuiCard: {
        defaultProps: { variant: 'outlined' },
        styleOverrides: { root: { borderColor: '#E3E8EF', borderRadius: 12, boxShadow: '0 1px 2px rgba(15, 27, 45, 0.04), 0 2px 8px rgba(15, 27, 45, 0.03)' } },
      },
      // b181: compact cards and tables on every page
      MuiCardContent: { styleOverrides: { root: { padding: 16, '&:last-child': { paddingBottom: 16 },
        [PHONE]: { padding: 12, '&:last-child': { paddingBottom: 12 } } } } },
      // b304: on a phone a dialog takes nearly the whole screen, so its fields keep their width
      MuiDialog: { styleOverrides: { paper: { [PHONE]: { margin: 12, width: 'calc(100% - 24px)', maxWidth: 'calc(100% - 24px)', maxHeight: 'calc(100% - 24px)' } } } },
      MuiDialogContent: { styleOverrides: { root: { [PHONE]: { paddingInline: 16 } } } },
      MuiDialogActions: { styleOverrides: { root: { flexWrap: 'wrap', rowGap: 8 } } },
      // b304: tabs that do not fit scroll sideways (with arrows) instead of being squeezed or cut
      MuiTabs: { defaultProps: { variant: 'scrollable', scrollButtons: 'auto', allowScrollButtonsMobile: true } },
      // b233: every list (a table with a header row) is numbered S/N 1, 2, 3…; a paged list carries on from the page's first row
      // (--sn-start on the table); a row spanning columns (no records, details, totals) is not counted; class no-sn opts out
      MuiTable: {
        defaultProps: { size: 'small' },
        styleOverrides: {
          root: {
            '&:has(> thead):not(.no-sn)': {
              counterReset: 'sn var(--sn-start, 0)',
              '& > thead > tr::before': {
                content: '"S/N"', display: 'table-cell', padding: '6px 8px 6px 12px', fontWeight: 700, fontSize: 12.5, color: '#4A5568',
                backgroundColor: '#F8FAFC', whiteSpace: 'nowrap', borderBottom: '1px solid #EDF1F6', verticalAlign: 'middle', width: '1%',
              },
              '&.MuiTable-stickyHeader > thead > tr::before': { position: 'sticky', top: 0, zIndex: 2 },
              '& > tbody > tr::before': {
                content: '""', display: 'table-cell', padding: '6px 8px 6px 12px', fontSize: '0.8125rem', color: '#4A5568',
                borderBottom: '1px solid #EDF1F6', verticalAlign: 'inherit', whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums',
              },
              '& > tbody > tr:not(:has(> td[colspan]))::before': { counterIncrement: 'sn', content: 'counter(sn)' },
            },
          },
        },
      },
      // wide screens use their width, so long text wraps less and more fits above the fold
      MuiContainer: { styleOverrides: { maxWidthLg: { '@media (min-width: 1200px)': { maxWidth: 1440 } } } },
      MuiTextField: { defaultProps: { fullWidth: true, size: 'medium' } },
      MuiOutlinedInput: { styleOverrides: { root: { backgroundColor: '#FFFFFF' } } },
      // b318: on a phone a long chip wraps onto a second line instead of ending in "…"
      MuiChip: { styleOverrides: { root: { fontWeight: 600, [PHONE]: { maxWidth: '100%', height: 'auto', minHeight: 24 } },
        label: { [PHONE]: { whiteSpace: 'normal', paddingTop: 2, paddingBottom: 2 } } } },
      MuiTableCell: {
        styleOverrides: {
          head: { fontWeight: 700, fontSize: 12.5, color: '#4A5568', backgroundColor: '#F8FAFC', whiteSpace: 'nowrap' },
          root: { borderColor: '#EDF1F6' },
          body: { fontSize: '0.8125rem' },
          sizeSmall: { padding: '6px 12px' },
        },
      },
      MuiTableRow: { styleOverrides: { root: { '&.MuiTableRow-hover:hover': { backgroundColor: '#F5F8FC' } } } },
      MuiTab: { styleOverrides: { root: { textTransform: 'none', fontWeight: 600, minHeight: 44 } } },
      MuiDialogTitle: { styleOverrides: { root: { fontFamily: '"Sora", "Inter", sans-serif', fontWeight: 600 } } },
      // b304: on a phone an alert's buttons go under its message instead of squeezing it
      MuiAlert: { styleOverrides: { root: { borderRadius: 10, [PHONE]: { flexWrap: 'wrap', '& .MuiAlert-message': { flex: '1 1 0', minWidth: 0 },
        '& .MuiAlert-action': { flexBasis: '100%', justifyContent: 'flex-end', flexWrap: 'wrap', gap: 1, marginLeft: 0, marginRight: 0, paddingLeft: 0, paddingTop: 0 } } } } },
      // a table wider than the screen scrolls; keyboard users must be able to reach it (WCAG 2.1.1)
      MuiTableContainer: { defaultProps: { tabIndex: 0 } },
      // every progress bar needs a name for screen readers; pages give a precise one, this is the fallback
      MuiLinearProgress: { defaultProps: { 'aria-label': 'Progress' } },
      MuiTablePagination: { defaultProps: { labelRowsPerPage: createElement(RowsPerPage), labelDisplayedRows: rows } },
      MuiAutocomplete: { defaultProps: { noOptionsText: createElement(Ui, { text: 'No options' }), loadingText: createElement(Ui, { text: 'Loading…' }) } },
    },
  });
}
