/** b302: how a module sits in a curriculum. Fundamental (NACTVET's cross-cutting modules) is compulsory and assessed like core. */
export type ModuleCategory = 'CORE' | 'FUNDAMENTAL' | 'ELECTIVE';

export const CATEGORIES: ModuleCategory[] = ['CORE', 'FUNDAMENTAL', 'ELECTIVE'];

export const CATEGORY_LABEL: Record<ModuleCategory, string> = { CORE: 'Core', FUNDAMENTAL: 'Fundamental', ELECTIVE: 'Elective' };

export const CATEGORY_HELP: Record<ModuleCategory, string> = {
  CORE: 'Compulsory module of the occupation',
  FUNDAMENTAL: 'Compulsory cross-cutting module (e.g. communication skills, mathematics, ICT): assessed like core',
  ELECTIVE: 'Students choose it',
};

export const CATEGORY_ORDER: Record<ModuleCategory, number> = { CORE: 0, FUNDAMENTAL: 1, ELECTIVE: 2 };
