import type { Almanac, AlmanacEntry } from '../../api/types';

/**
 * b369: the reporting date and the date to register by, predicted from the year's almanac: an entry for new students reporting
 * (reporting, orientation, arrival, first-years) if the college put one in; otherwise the registration of the intake's first semester
 * (its first day to report, its last day to register by), or the semester's first teaching day. The office can change them before saving.
 */
export function datesFromAlmanac(alm: Almanac | undefined, intake: string): { reportingDate?: string; registrationDeadline?: string; source?: string } {
  if (!alm?.entries.length) return {};
  const e = alm.entries;
  const arrival = e.find((x) => !x.fromSemester && /report|orientation|arriv|new students|first[- ]?year|freshers|joining/i.test(`${x.title} ${x.description ?? ''}`));
  if (arrival) {
    return {
      reportingDate: arrival.startDate,
      registrationDeadline: arrival.endDate > arrival.startDate ? arrival.endDate : undefined,
      source: `${arrival.title} (${alm.academicYear} almanac)`,
    };
  }
  // the semesters of the year in order, by their first teaching day
  const starts = e.filter((x) => x.fromSemester && x.title.endsWith(': teaching begins')).sort((a, b) => a.startDate.localeCompare(b.startDate));
  if (!starts.length) return {};
  const march = /mar/i.test(intake);
  const first = march ? (starts.find((x) => { const m = Number(x.startDate.slice(5, 7)); return m >= 2 && m <= 4; }) ?? starts[1] ?? starts[0]) : starts[0];
  const sem = first.semesterName ?? first.title.replace(': teaching begins', '');
  const reg: AlmanacEntry | undefined = e.find((x) => x.fromSemester && x.semesterName === sem && x.title.endsWith(': registration'));
  if (reg?.startDate) {
    return { reportingDate: reg.startDate, registrationDeadline: reg.endDate, source: `${sem} registration (${alm.academicYear} almanac)` };
  }
  return { reportingDate: first.startDate, source: `${sem}: teaching begins (${alm.academicYear} almanac)` };
}
