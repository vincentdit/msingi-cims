import { describe, expect, it } from 'vitest';
import { checkModule } from './CurriculumEntryDialog';

const entry = { programmeId: 1, programme: 'BT0053', years: 1, semesters: 2, levels: ['NTA4'], status: 'DRAFT' as const, slots: [], problems: [],
  modules: [{ id: 1, moduleId: 1, year: 1, semester: 1, code: 'CDT 04101', title: 'Communication Skills', credits: 10, category: 'CORE' as const, active: true, fixed: false }] };
const ok = { year: '1', semester: '2', code: 'cdt 04201', title: 'Entrepreneurship', credits: '10', category: 'CORE', caWeight: '40', seWeight: '60', caPassMark: '20', sePassMark: '30' };

describe('the curriculum entry form (b191)', () => {
  it('accepts a module as in the curriculum', () => expect(checkModule(ok, entry)).toEqual({}));
  it('checks every field', () => {
    const e = checkModule({ ...ok, year: '2', code: 'X1', title: '12', credits: '10.3', category: '', seWeight: '50', caPassMark: '45', sePassMark: '0' }, entry);
    expect(Object.keys(e).sort()).toEqual(['caPassMark', 'category', 'code', 'credits', 'sePassMark', 'seWeight', 'title', 'year'].sort());
  });
  it('refuses a code already in the curriculum, unless it is the one being edited', () => {
    expect(checkModule({ ...ok, code: 'CDT 04101' }, entry).code).toContain('already');
    expect(checkModule({ ...ok, code: 'CDT 04101' }, entry, 'CDT 04101').code).toBeUndefined();
  });
});
