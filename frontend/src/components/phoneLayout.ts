/**
 * b318: on a phone, every list table reads as a column of cards (each row a card, each cell "Heading   value").
 *
 * A table with many columns squeezed into 360 pixels wraps every word, or scrolls sideways so the row's name and its status
 * are never on the screen together. Rather than change 240 tables one by one, this marks each table once: it copies the
 * heading of each column onto the cells under it (data-label) and sets data-stack on the table; the theme's CSS
 * (STACKED_TABLE_CSS) lays a marked table out as cards below 600 pixels, and leaves it a table on wider screens.
 *
 * Tables stay tables when cards would not help:
 *  - entry grids (a cell holds a text field, a list to choose from, or a text area: marks entry, attendance registers);
 *  - tables without a heading row, or with grouped headings (two heading rows);
 *  - a table (or anything around it) marked data-grid, for grids that must keep their columns side by side.
 */
const FIELD = 'input:not([type=checkbox]):not([type=radio]):not([type=hidden]), textarea, select, [role=combobox]';

function headings(table: HTMLTableElement): string[] | null {
  // one plain heading row only: grouped headings (two rows, cells spanning rows) would put the wrong heading on a cell
  if (!table.tHead || table.tHead.rows.length !== 1) return null;
  const head = table.tHead.rows[0];
  if (Array.from(head.cells).some((c) => c.rowSpan > 1)) return null;
  const out: string[] = [];
  for (const cell of Array.from(head.cells)) {
    const text = (cell.textContent ?? '').replace(/\s+/g, ' ').trim();
    for (let i = 0; i < Math.max(1, cell.colSpan); i++) out.push(text);
  }
  return out;
}

export function markTable(table: HTMLTableElement): void {
  if (table.closest('[data-grid]')) { table.removeAttribute('data-stack'); return; }
  const labels = headings(table);
  const body = Array.from(table.tBodies);
  if (!labels || !body.length || body.some((b) => b.querySelector(FIELD) || b.querySelector('td[rowspan]:not([rowspan="1"]), th[rowspan]:not([rowspan="1"])'))) { table.removeAttribute('data-stack'); return; }
  table.setAttribute('data-stack', '');
  const rows = [...body.flatMap((b) => Array.from(b.rows)), ...Array.from(table.tFoot?.rows ?? [])];
  for (const row of rows) {
    let col = 0;
    for (const cell of Array.from(row.cells)) {
      // a cell across the whole row (a "nothing here yet" line, a total) keeps no label
      const label = cell.colSpan > 1 ? '' : labels[col] ?? '';
      if (cell.getAttribute('data-label') !== label) cell.setAttribute('data-label', label);
      col += Math.max(1, cell.colSpan);
    }
  }
}

const PHONE_QUERY = '(max-width: 599.95px)';
const NOT_ROWS = '[data-grid], .MuiTabs-root, .MuiInputBase-root, .MuiAppBar-root, .MuiTablePagination-root, table, .MuiChip-root, .MuiButton-root, .MuiToggleButtonGroup-root, .MuiPagination-root';

/**
 * b318: a row of buttons, chips or figures that is wider than a phone is cut off at the card's edge. On a phone, a row that
 * does not fit is marked data-wrap, and the theme's CSS lets it wrap onto a second line. Rows that fit are left alone.
 */
export function wrapRows(root: ParentNode = document): void {
  if (typeof window === 'undefined' || !window.matchMedia?.(PHONE_QUERY).matches) return;
  root.querySelectorAll<HTMLElement>('.MuiStack-root, .MuiBox-root, .MuiCardActions-root').forEach((el) => {
    if (el.hasAttribute('data-wrap') || el.closest(NOT_ROWS)) return;
    if (el.scrollWidth <= el.clientWidth + 1) return;
    const s = getComputedStyle(el);
    if (!s.display.includes('flex') || s.flexDirection !== 'row' || s.flexWrap !== 'nowrap') return;
    if (s.overflowX !== 'visible') return;
    el.setAttribute('data-wrap', '');
  });
}

/** Marks the tables and the rows that do not fit, on the page now and whenever the page changes. Returns the function that stops it. */
export function watchTables(root: HTMLElement = document.body): () => void {
  let queued = false;
  const run = () => { queued = false; root.querySelectorAll<HTMLTableElement>('table').forEach(markTable); wrapRows(root); };
  const later = () => { if (!queued) { queued = true; window.setTimeout(() => requestAnimationFrame(run), 150); } };
  const observer = new MutationObserver(later);
  observer.observe(root, { childList: true, subtree: true });
  window.addEventListener('resize', later);
  run();
  return () => { observer.disconnect(); window.removeEventListener('resize', later); };
}

const PHONE = '@media (max-width: 599.95px)';

/** The card layout of a marked table on a phone (used in the theme's CssBaseline). */
export const STACKED_TABLE_CSS = {
  [PHONE]: {
    'table[data-stack]': { display: 'block', width: '100%', minWidth: '0 !important', borderCollapse: 'separate' },
    'table[data-stack] > thead': { display: 'none' },
    'table[data-stack] > tbody, table[data-stack] > tfoot': { display: 'block', width: '100%' },
    'table[data-stack] > tbody > tr, table[data-stack] > tfoot > tr': {
      display: 'block', margin: '0 0 10px', padding: '6px 0', border: '1px solid #E3E8EF', borderRadius: 10, background: '#FFFFFF',
    },
    'table[data-stack] > tbody > tr:last-of-type': { marginBottom: 0 },
    // each cell: its column's heading on the left (38%), the value on the right, the value's own lines kept together
    'table[data-stack] > tbody > tr > td, table[data-stack] > tfoot > tr > td, table[data-stack] > tbody > tr > th': {
      display: 'block', position: 'relative', width: 'auto !important', maxWidth: 'none', minHeight: 26,
      padding: '5px 12px 5px calc(38% + 18px)', border: 0, textAlign: 'right', whiteSpace: 'normal', overflowWrap: 'anywhere',
    },
    'table[data-stack] td[data-label]::before, table[data-stack] th[data-label]::before': {
      content: 'attr(data-label)', position: 'absolute', left: 12, top: 7, width: '38%', textAlign: 'left',
      fontWeight: 600, color: '#4A5568', fontSize: '0.75rem', lineHeight: 1.3, overflowWrap: 'normal',
    },
    // a cell with no heading (row actions, a whole-row message) uses the full width, its content to the left
    'table[data-stack] td[data-label=""], table[data-stack] td:not([data-label])': { paddingLeft: 12, textAlign: 'left' },
    'table[data-stack] td[data-label=""]::before': { display: 'none' },
    // an empty cell adds nothing to the card
    'table[data-stack] td:empty': { display: 'none' },
    // chips and buttons in a cell keep inside the card
    'table[data-stack] .MuiChip-root': { maxWidth: '100%' },
    'table[data-stack] td > .MuiStack-root': { justifyContent: 'flex-end', flexWrap: 'wrap' },
    'table[data-stack] td[data-label=""] > .MuiStack-root': { justifyContent: 'flex-start' },
    // a row that does not fit (wrapRows) goes onto a second line
    '[data-wrap]': { flexWrap: 'wrap', rowGap: 8 },
  },
} as const;
