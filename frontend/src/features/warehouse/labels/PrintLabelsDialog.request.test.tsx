import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { PrintLabelsDialog } from './PrintLabelsDialog';

const httpBlob = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  httpBlob,
}));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  httpBlob.mockReset();
  httpBlob.mockResolvedValue(new Blob(['%PDF-1.4'], { type: 'application/pdf' }));
  URL.createObjectURL = vi.fn(() => 'blob:labels');
  URL.revokeObjectURL = vi.fn();
  window.open = vi.fn();
});
afterEach(cleanup);

const renderDialog = (open = true) =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <PrintLabelsDialog
        open={open}
        onOpenChange={vi.fn()}
        subject={{ kind: 'products', items: [{ productId: 'p1', name: 'Taśma pakowa' }] }}
      />
    </QueryClientProvider>
  );

describe('PrintLabelsDialog request (DLG-324)', () => {
  it('sends the chosen format and number of copies, then opens the PDF in a new tab', async () => {
    renderDialog();
    fireEvent.click(await screen.findByRole('radio', { name: /Etykieta pojedyncza 60 × 40 mm/ }));
    fireEvent.change(await screen.findByLabelText(/Liczba kopii/), { target: { value: '3' } });
    fireEvent.click(screen.getByRole('button', { name: /Utwórz PDF/ }));

    await waitFor(() => expect(httpBlob).toHaveBeenCalledTimes(1));
    expect(httpBlob).toHaveBeenCalledWith(
      '/api/v1/inventory/labels/products',
      expect.objectContaining({
        method: 'POST',
        body: { format: 'SINGLE_60X40', items: [{ productId: 'p1', copies: 3 }] },
        headers: { Accept: 'application/pdf' },
      })
    );
    await waitFor(() => expect(window.open).toHaveBeenCalledWith('blob:labels', '_blank', 'noopener'));
  });

  it('releases the blob URL when the dialog closes', async () => {
    const view = renderDialog();
    fireEvent.click(await screen.findByRole('button', { name: /Utwórz PDF/ }));
    await screen.findByText('Plik PDF jest gotowy.');
    expect(URL.revokeObjectURL).not.toHaveBeenCalled();
    view.rerender(
      <QueryClientProvider client={new QueryClient()}>
        <PrintLabelsDialog
          open={false}
          onOpenChange={vi.fn()}
          subject={{ kind: 'products', items: [{ productId: 'p1', name: 'Taśma pakowa' }] }}
        />
      </QueryClientProvider>
    );
    await waitFor(() => expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:labels'));
  });

  it('shows the server message of a refused request (400 as the stand answers it), not a generic text', async () => {
    httpBlob.mockRejectedValue(
      new ApiError({ status: 400, code: 'VALIDATION_FAILED', detail: 'At most 2000 labels per request' })
    );
    renderDialog();
    fireEvent.click(await screen.findByRole('button', { name: /Utwórz PDF/ }));
    expect(await screen.findByText('At most 2000 labels per request')).toBeTruthy();
    expect(screen.getByText('Nie udało się utworzyć etykiet')).toBeTruthy();
  });
});
