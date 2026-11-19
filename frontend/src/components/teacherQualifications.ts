import type { Qualification } from '../api/types';
import { tr } from '../locale/ui';

/** The teacher qualifications NECTA examines (b120), with the names people know them by. */
export const TEACHER_EXAMS = [
  { value: 'GATCE', label: 'Grade IIIA teacher certificate (GATCE)', short: 'Grade IIIA' },
  { value: 'GATSCEE', label: 'Grade A teacher certificate, special course (GATSCEE)', short: 'Grade A special course' },
  { value: 'DSEE', label: 'Diploma in Secondary Education (DSEE)', short: 'Diploma in Secondary Education' },
  { value: 'DTE', label: 'Diploma in Teacher Education (DTE)', short: 'Diploma in Teacher Education' },
] as const;

export type TeacherExam = (typeof TEACHER_EXAMS)[number]['value'];

export const isTeacher = (type: string): type is TeacherExam => TEACHER_EXAMS.some((e) => e.value === type);

export const teacherLabel = (type: string) => TEACHER_EXAMS.find((e) => e.value === type)?.label ?? type;

/** A teacher qualification's line: its number, college, year, division and points. */
export function teacherDetails(q: Qualification) {
  return [q.indexNumber, q.institution ?? q.centreName, q.examYear, q.division, q.gpa != null ? tr(`${q.gpa} points`) : null].filter(Boolean).join(' · ');
}
