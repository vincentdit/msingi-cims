// @vitest-environment jsdom
/** Review R-11 (b410): what a student sees on the results page - published results with GPA and grades, results withheld until fees are paid. */
import { screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { StudentSemesterResult } from '../../api/types';
import { renderScreen } from '../../test/render';
import StudentResultsPage from './StudentResultsPage';

const results = vi.hoisted(() => ({ list: [] as unknown[] }));
vi.mock('../../api/client', async (orig) => ({
  ...(await orig<typeof import('../../api/client')>()),
  api: vi.fn(async (path: string) => {
    if (path === '/api/student/results') return { semesters: results.list };
    return null;   // resits, appeals, competence, earlier results: nothing to show
  }),
}));

const semester = (over: Partial<StudentSemesterResult>): StudentSemesterResult => ({
  id: 1, semesterName: 'Semester 1', academicYear: '2026/2027', yearOfStudy: 1, round: 'FIRST' as StudentSemesterResult['round'],
  publishedAt: '2027-02-10T09:00:00Z', withheld: false, creditsRegistered: 60, creditsPassed: 52, gpa: 3.42, cgpa: 3.42, decision: 'PASS',
  modules: [
    { code: 'ITT 04101', title: 'Computer Applications', credits: 12, grade: 'A', points: 5, remark: 'PASS' },
    { code: 'ITT 04102', title: 'Mathematics', credits: 8, grade: 'F', points: 0, remark: 'FAIL' },
  ],
  ...over,
});

afterEach(() => { results.list = []; });

describe('student results page', () => {
  it('shows a published semester with its GPA, credits, decision and each module grade', async () => {
    results.list = [semester({})];
    renderScreen(<StudentResultsPage />);
    expect(await screen.findByText('Semester 1 · 2026/2027')).toBeTruthy();
    expect(screen.getAllByText('3.4').length).toBe(2);          // GPA and CGPA to one decimal
    expect(screen.getByText('52/60')).toBeTruthy();
    expect(screen.getByText('Pass')).toBeTruthy();
    expect(screen.getByText('Computer Applications')).toBeTruthy();
    expect(screen.getByText('Failed')).toBeTruthy();           // the failed module is marked
    expect(screen.getByText('F')).toBeTruthy();
  });

  it('withholds a semester until fees are cleared: no GPA or grades, and a way to the fees page', async () => {
    results.list = [semester({ withheld: true, withheldReason: 'TZS 150,000 still to pay.', gpa: undefined, cgpa: undefined })];
    renderScreen(<StudentResultsPage />);
    expect(await screen.findByText('Results withheld until fees are cleared.')).toBeTruthy();
    expect(screen.getByText('TZS 150,000 still to pay.', { exact: false })).toBeTruthy();
    expect(screen.queryByText('GPA')).toBeNull();
    expect(screen.queryByText('Computer Applications')).toBeNull();
    expect(screen.getByRole('link').getAttribute('href')).toBe('/student/fees');
  });

  it('says so when nothing has been published yet', async () => {
    renderScreen(<StudentResultsPage />);
    expect(await screen.findByText('No results have been published for you yet. You will get an SMS when they are.')).toBeTruthy();
  });
});
