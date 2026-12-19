// @vitest-environment jsdom
/** Review R-11 (b410): the applicant's admission offer - accept, decline with a reason, the NACTVET confirmation code, a lapsed offer. */
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from '../../api/client';
import type { Application, Offer } from '../../api/types';
import { renderScreen } from '../../test/render';
import { OfferPanel } from './ApplicationPage';

vi.mock('../../api/client', async (orig) => ({ ...(await orig<typeof import('../../api/client')>()), api: vi.fn() }));
const apiMock = vi.mocked(api);

const app = (offer: Partial<Offer>): Application => ({
  id: 7, status: 'OFFERED', selectedProgramme: 'Ordinary Diploma in Information Technology',
  offer: { verificationNo: 'NV-2027-0001', multipleAdmission: false, open: true, expiresAt: '2027-09-30T00:00:00Z', confirmationAttemptsLeft: 5, ...offer },
} as unknown as Application);

afterEach(() => apiMock.mockReset());

describe('admission offer', () => {
  it('shows the programme and NACTVET number, and accepts in one click', async () => {
    apiMock.mockResolvedValue({ ...app({}), status: 'ACCEPTED' });
    renderScreen(<OfferPanel app={app({})} />);
    expect(screen.getByText('Ordinary Diploma in Information Technology')).toBeTruthy();
    expect(screen.getByText('NV-2027-0001')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Accept offer' }));
    await waitFor(() => expect(apiMock).toHaveBeenCalledWith('/api/applicant/applications/7/offer/accept',
      { method: 'POST', realm: 'applicant', body: { confirmationCode: undefined } }));
  });

  it('declining asks first, and sends the reason given', async () => {
    apiMock.mockResolvedValue({ ...app({}), status: 'DECLINED' });
    renderScreen(<OfferPanel app={app({})} />);
    fireEvent.click(screen.getByRole('button', { name: 'Decline' }));
    expect(await screen.findByText('Decline this offer?')).toBeTruthy();
    expect(apiMock).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('Reason (optional)'), { target: { value: 'Joined another college' } });
    fireEvent.click(screen.getByRole('button', { name: 'Decline offer' }));
    await waitFor(() => expect(apiMock).toHaveBeenCalledWith('/api/applicant/applications/7/offer/decline',
      { method: 'POST', realm: 'applicant', body: { reason: 'Joined another college' } }));
  });

  it('an applicant admitted by several colleges must enter the 6-digit NACTVET code before accepting', async () => {
    apiMock.mockResolvedValue({ ...app({}), status: 'ACCEPTED' });
    renderScreen(<OfferPanel app={app({ multipleAdmission: true, confirmationAttemptsLeft: 3 })} />);
    const accept = screen.getByRole('button', { name: 'Accept offer' }) as HTMLButtonElement;
    expect(accept.disabled).toBe(true);
    expect(screen.getByText('3 attempt(s) left')).toBeTruthy();
    fireEvent.change(screen.getByLabelText('NACTVET confirmation code'), { target: { value: '12a34-56789' } });
    expect((screen.getByLabelText('NACTVET confirmation code') as HTMLInputElement).value).toBe('123456');   // digits only, six at most
    expect(accept.disabled).toBe(false);
    fireEvent.click(accept);
    await waitFor(() => expect(apiMock).toHaveBeenCalledWith('/api/applicant/applications/7/offer/accept',
      { method: 'POST', realm: 'applicant', body: { confirmationCode: '123456' } }));
  });

  it('no attempts left: the code and the accept button are locked', () => {
    renderScreen(<OfferPanel app={app({ multipleAdmission: true, confirmationAttemptsLeft: 0 })} />);
    expect((screen.getByRole('button', { name: 'Accept offer' }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByLabelText('NACTVET confirmation code') as HTMLInputElement).disabled).toBe(true);
  });

  it('a lapsed offer says so and offers no buttons', () => {
    renderScreen(<OfferPanel app={app({ open: false })} />);
    expect(screen.queryByRole('button', { name: 'Accept offer' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Decline' })).toBeNull();
  });
});
