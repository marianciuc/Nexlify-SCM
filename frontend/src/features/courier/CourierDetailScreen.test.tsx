import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { courierFixtures } from '@/api/logistics/courier';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { CourierDetailScreen } from './CourierDetailScreen';

const saveBlob = vi.fn();
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  saveBlob: (...args: unknown[]) => saveBlob(...args),
}));

const plain = (text: string | null | undefined) => (text ?? '').replace(/\s/g, ' ');

function renderAt(id: string) {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <CourierDetailScreen id={id} />
      </QueryClientProvider>
    ),
  });
  const list = createRoute({ getParentRoute: () => root, path: '/supplier/couriers' });
  const detail = createRoute({ getParentRoute: () => root, path: '/supplier/couriers/$id' });
  const router = createRouter({
    routeTree: root.addChildren([list, detail]),
    history: createMemoryHistory({ initialEntries: [`/supplier/couriers/${id}`] }),
  });
  render(<RouterProvider router={router} />);
}

beforeAll(async () => {
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(() => {
  resetAllFixtures();
  saveBlob.mockReset();
});
afterEach(cleanup);

describe('CourierDetailScreen (WS-7)', () => {
  it('showsStatusTrackingReceiverTimelineAndTheLabelPrice', async () => {
    renderAt('cr-fixture-2');
    expect(await screen.findByRole('heading', { name: 'KUR/2026/12/0002' })).toBeTruthy();
    expect(screen.getAllByText('W drodze').length).toBeGreaterThan(0);
    expect((await screen.findByTestId('courier-tracking')).textContent).toBe('FAKE0000000002');
    expect(screen.getByText('Anna Nowak')).toBeTruthy();
    expect(screen.getByText('KRA010')).toBeTruthy();
    expect(screen.getByText('Przewoźnik testowy')).toBeTruthy();
    expect(plain(screen.getByTestId('courier-label-price').textContent)).toBe('Pierwsze pobranie etykiety: 8,90 zł netto');
    const timeline = screen.getByTestId('courier-timeline');
    expect(within(timeline).getAllByRole('listitem')).toHaveLength(3);
  });

  it('labelIsDownloadedAsAPdf', async () => {
    renderAt('cr-fixture-2');
    fireEvent.click(await screen.findByRole('button', { name: 'Pobierz etykietę (PDF)' }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledTimes(1));
    const [blob, name] = saveBlob.mock.calls[0] as [Blob, string];
    expect(blob.type).toBe('application/pdf');
    expect(name).toMatch(/\.pdf$/);
  });

  it('simulationPanelMovesTheParcelForward', async () => {
    renderAt('cr-fixture-2');
    const panel = await screen.findByTestId('courier-simulation');
    expect(within(panel).getByText('Symulacja przewoźnika (tryb testowy)')).toBeTruthy();
    expect(within(panel).queryByRole('button', { name: 'Symuluj: W drodze' })).toBeNull();
    fireEvent.click(within(panel).getByRole('button', { name: 'Symuluj: Doręczona' }));
    await waitFor(() => expect(courierFixtures.find(p => p.id === 'cr-fixture-2')?.status).toBe('DELIVERED'));
    expect(await within(screen.getByTestId('courier-simulation')).findByText('Z tego statusu nie ma dalszych kroków.')).toBeTruthy();
    expect(within(screen.getByTestId('courier-timeline')).getAllByRole('listitem')).toHaveLength(4);
    // a delivered parcel can no longer be cancelled
    expect(screen.queryByRole('button', { name: 'Anuluj przesyłkę' })).toBeNull();
  });

  it('cancelAsksFirst', async () => {
    renderAt('cr-fixture-2');
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj przesyłkę' }));
    const dialog = await screen.findByRole('alertdialog');
    expect(within(dialog).getByText('Anulować przesyłkę KUR/2026/12/0002?')).toBeTruthy();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj przesyłkę' }));
    await waitFor(() => expect(courierFixtures.find(p => p.id === 'cr-fixture-2')?.status).toBe('CANCELLED'));
  });

  it('refreshKeepsTheParcel', async () => {
    renderAt('cr-fixture-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Odśwież' }));
    expect(await screen.findByRole('heading', { name: 'KUR/2026/12/0001' })).toBeTruthy();
    expect(screen.getByText('Jan Kowalski')).toBeTruthy();
    expect(screen.getByText('ul. Floriańska 18, 31-019 Kraków')).toBeTruthy();
  });

  it('anUnknownIdIsNotFound', async () => {
    renderAt('does-not-exist');
    expect(await screen.findByText(/nie znaleziono|Nie znaleziono/i)).toBeTruthy();
  });
});
