/**
 * b324: the college's own departments, for a list to choose from: not the placeholders CIMS made from NACTVET's boards (Health and
 * Allied Sciences, Science and Allied Technology, Business, Tourism and Planning…), which are not departments, nor inactive ones.
 * The one already chosen stays in the list so a record that points at it still shows it.
 */
export function ownDepartments<T extends { id: number; placeholder?: boolean; active?: boolean }>(list: T[] | undefined, keepId?: number | string | null): T[] {
  return (list ?? []).filter((d) => (!d.placeholder && d.active !== false) || (keepId != null && keepId !== '' && String(d.id) === String(keepId)));
}
