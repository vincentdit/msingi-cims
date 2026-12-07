import { Children, useEffect, useState, type CSSProperties } from 'react';
import { TableBody as MuiTableBody, TableFooter, TablePagination, TableRow, type TableBodyProps } from '@mui/material';

/**
 * b237: every list on screen pages itself. A table body with more than 25 rows shows 25 at a time (or 50, 100 or all, as the
 * person chooses; the choice is kept on this device) with the pager under the list, and the S/N carries on from page to page.
 * A list the server already pages (its own pager under the table), and a sheet where every row is typed into, pass paged={false}.
 * Each item of the body counts as one row: a row with its details (a fragment) stays together.
 */
const KEY = 'cims.rowsPerPage';
const OPTIONS = [25, 50, 100, { label: 'All', value: -1 }];

function storedSize(): number {
  try {
    const v = Number(localStorage.getItem(KEY));
    return [25, 50, 100, -1].includes(v) ? v : 25;
  } catch {
    return 25;
  }
}

export function TableBody({ paged = true, children, style, ...rest }: TableBodyProps & { paged?: boolean }) {
  const items = Children.toArray(children);
  const n = items.length;
  const [size, setSize] = useState(storedSize);
  const [page, setPage] = useState(0);
  // a new search or filter starts again from the first page
  useEffect(() => { setPage(0); }, [n]);
  if (!paged || n <= 25) return <MuiTableBody style={style} {...rest}>{children}</MuiTableBody>;

  const all = size < 0;
  const last = all ? 0 : Math.max(0, Math.ceil(n / size) - 1);
  const p = Math.min(page, last);
  const shown = all ? items : items.slice(p * size, p * size + size);
  const bodyStyle: CSSProperties = { ...style, counterReset: `sn ${all ? 0 : p * size}` };
  return (
    <>
      <MuiTableBody style={bodyStyle} {...rest}>{shown}</MuiTableBody>
      <TableFooter>
        <TableRow>
          <TablePagination colSpan={100} count={n} page={p} rowsPerPage={size} rowsPerPageOptions={OPTIONS}
            onPageChange={(_, x) => setPage(x)}
            onRowsPerPageChange={(e) => {
              const v = Number(e.target.value);
              setSize(v);
              setPage(0);
              try { localStorage.setItem(KEY, String(v)); } catch { /* kept for this visit only */ }
            }}
            sx={{ borderBottom: 0 }} />
        </TableRow>
      </TableFooter>
    </>
  );
}
