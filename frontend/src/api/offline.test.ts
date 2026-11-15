import { describe, expect, it } from 'vitest';
import { keepsOfflineCopy } from './offline';

describe('the student app copy for no network', () => {
  it('keeps the pages a student reads', () => {
    for (const p of ['/api/student/dashboard', '/api/student/results', '/api/student/clearance', '/api/student/hostel', '/api/student/semester-registration',
      '/api/student/timetable?week=2026-11-16', '/api/student/modules/12', '/api/student/invoices/7', '/api/student/notices/3']) {
      expect(keepsOfflineCopy(p), p).toBe(true);
    }
  });

  it('keeps nothing else', () => {
    for (const p of ['/api/staff/students', '/api/student/check-in', '/api/student/family', '/api/student/discipline', '/api/student/welfare',
      '/api/student/dashboardx', '/api/applicant/profile']) {
      expect(keepsOfflineCopy(p), p).toBe(false);
    }
  });
});
