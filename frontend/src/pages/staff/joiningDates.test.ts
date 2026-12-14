import { describe, expect, it } from 'vitest';
import type { Almanac, AlmanacEntry } from '../../api/types';
import { datesFromAlmanac } from './joiningDates';

const sem = (n: string, kind: AlmanacEntry['kind'], title: string, startDate: string, endDate = startDate): AlmanacEntry =>
  ({ kind, title: `${n}: ${title}`, startDate, endDate, audience: 'ALL', semesterName: n, fromSemester: true });
const year = (entries: AlmanacEntry[]): Almanac =>
  ({ academicYearId: 1, academicYear: '2026/2027', startDate: '2026-09-01', endDate: '2027-08-31', published: true, entries });
const semesters = [
  sem('Semester 1', 'REGISTRATION', 'registration', '2026-10-05', '2026-10-16'),
  sem('Semester 1', 'TEACHING', 'teaching begins', '2026-10-12'),
  sem('Semester 2', 'REGISTRATION', 'registration', '2027-03-01', '2027-03-12'),
  sem('Semester 2', 'TEACHING', 'teaching begins', '2027-03-08'),
];

describe('joining dates from the almanac', () => {
  it('takes the registration of the first semester for a September intake', () => {
    expect(datesFromAlmanac(year(semesters), 'September')).toMatchObject({ reportingDate: '2026-10-05', registrationDeadline: '2026-10-16' });
  });
  it('takes the semester that starts in March for a March intake', () => {
    expect(datesFromAlmanac(year(semesters), 'MARCH')).toMatchObject({ reportingDate: '2027-03-01', registrationDeadline: '2027-03-12' });
  });
  it('prefers an entry the college put in for new students reporting', () => {
    const arrival: AlmanacEntry = { kind: 'ACTIVITY', title: 'Orientation of new students', startDate: '2026-10-01', endDate: '2026-10-03', audience: 'ALL', fromSemester: false };
    expect(datesFromAlmanac(year([...semesters, arrival]), 'September')).toMatchObject({ reportingDate: '2026-10-01', registrationDeadline: '2026-10-03' });
  });
  it('falls back to the first teaching day, and suggests nothing without semesters', () => {
    expect(datesFromAlmanac(year([semesters[1]]), 'September')).toMatchObject({ reportingDate: '2026-10-12' });
    expect(datesFromAlmanac(year([]), 'September')).toEqual({});
  });
});
