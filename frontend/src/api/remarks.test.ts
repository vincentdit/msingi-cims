import { beforeEach, describe, expect, it, vi } from 'vitest';

const calls: unknown[] = [];
vi.mock('./client', () => ({ api: (_p: string, o: { body: unknown }) => { calls.push(o.body); return Promise.resolve({}); } }));

import { learnRemarks, trackRemark, untrackRemark } from './remarks';

describe('remembering remarks (b186)', () => {
  beforeEach(() => { calls.length = 0; });

  it('remembers only a remark that went out with the saved form, once per text', () => {
    const id = Symbol('r');
    trackRemark(id, 'registry.first-registration', 'Birth certificate to follow.');
    learnRemarks('/api/registry/students/1/first-registration', { documents: [], remarks: 'Something else' });
    expect(calls).toHaveLength(0);
    learnRemarks('/api/registry/students/1/first-registration', { documents: [], remarks: 'Birth certificate to follow.' });
    expect(calls).toEqual([{ items: [{ field: 'registry.first-registration', text: 'Birth certificate to follow.' }] }]);
    learnRemarks('/api/registry/students/1/first-registration/approve', { remarks: 'Birth certificate to follow.' });
    expect(calls).toHaveLength(1);
    untrackRemark(id);
  });

  it('ignores short text, quotes in JSON and closed fields', () => {
    const id = Symbol('r');
    trackRemark(id, 'hostel.reason', 'ok');
    learnRemarks('/api/hostel/x', { reason: 'ok' });
    trackRemark(id, 'hostel.reason', 'Said "urgent" by phone');
    learnRemarks('/api/hostel/x', { reason: 'Said "urgent" by phone' });
    expect(calls).toHaveLength(1);
    untrackRemark(id);
    learnRemarks('/api/hostel/x', { reason: 'Room under repair' });
    expect(calls).toHaveLength(1);
  });
});
