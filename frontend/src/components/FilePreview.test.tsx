// @vitest-environment jsdom
/**
 * b437 (review N-11, FR-ADM-S18): a document or scan is shown in CIMS, not downloaded - an image or a PDF, zoomable, with Download -
 * and a file that cannot be shown or cannot be fetched says so.
 */
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { fetchPrivateFile } from '../api/client';
import { renderScreen } from '../test/render';
import { useFilePreview } from './FilePreview';

vi.mock('../api/client', async (orig) => ({ ...(await orig<typeof import('../api/client')>()), fetchPrivateFile: vi.fn() }));
// pdf.js does not run in the test browser: the page drawer is replaced by one that shows the zoom and can report a failure
vi.mock('./PdfPages', () => ({
  default: ({ zoom, onError }: { zoom: number; onError: () => void }) => <div>PDF pages at {zoom}<button onClick={onError}>pdf fails</button></div>,
}));

const fetched = vi.mocked(fetchPrivateFile);
const file = (type: string, name: string) => ({ url: `blob:${name}`, type, name, blob: new Blob(['x'], { type }) });

function Harness({ fileName }: { fileName?: string }) {
  const [preview, open] = useFilePreview();
  return <><button onClick={() => open('Form Four certificate', '/api/files/7', 'staff', fileName)}>show</button>{preview}</>;
}

describe('file preview', () => {
  it('shows an image in CIMS with its name, zooms it and offers the download', async () => {
    fetched.mockResolvedValueOnce(file('image/png', 'scan-7.png'));
    renderScreen(<Harness />);
    fireEvent.click(screen.getByText('show'));
    const img = await screen.findByAltText('Form Four certificate');
    expect(fetched).toHaveBeenCalledWith('/api/files/7', 'staff');
    expect(screen.getByText('scan-7.png')).toBeTruthy();
    expect((screen.getByRole('button', { name: 'Download' }) as HTMLButtonElement).disabled).toBe(false);
    const zoomIn = screen.getByLabelText('Zoom in'); // the tooltip names the span that holds the button
    fireEvent.click(zoomIn.querySelector('button') ?? zoomIn);
    await waitFor(() => expect(getComputedStyle(img).width).toBe('125%'));
  });

  it('draws a PDF page by page and falls back to the browser\'s own viewer when it cannot', async () => {
    fetched.mockResolvedValueOnce(file('application/pdf', 'letter.pdf'));
    renderScreen(<Harness fileName="Admission letter.pdf" />);
    fireEvent.click(screen.getByText('show'));
    expect(await screen.findByText('PDF pages at 1')).toBeTruthy();
    expect(screen.getByText('Admission letter.pdf')).toBeTruthy(); // the name the screen gives wins over the server's
    fireEvent.click(screen.getByText('pdf fails'));
    expect(await screen.findByTitle('Form Four certificate')).toBeTruthy();
  });

  it('says when a kind of file cannot be shown, and when it cannot be fetched', async () => {
    fetched.mockResolvedValueOnce(file('application/vnd.openxmlformats-officedocument.wordprocessingml.document', 'cv.docx'));
    const { unmount } = renderScreen(<Harness />);
    fireEvent.click(screen.getByText('show'));
    expect(await screen.findByText('This kind of file cannot be shown here: open it or download it.')).toBeTruthy();
    unmount();

    fetched.mockRejectedValueOnce(new Error('403'));
    renderScreen(<Harness />);
    fireEvent.click(screen.getByText('show'));
    await waitFor(() => expect(screen.getByRole('alert').textContent).toBeTruthy());
    expect((screen.getByRole('button', { name: 'Download' }) as HTMLButtonElement).disabled).toBe(true);
  });
});
