import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { AddStocktakeLineDialog } from './AddStocktakeLineDialog';

const mutation = vi.hoisted(() => ({ error: null as unknown }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@/api/warehouse/stocktakes', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/warehouse/stocktakes')>()),
  useAddStocktakeLineMutation: () => ({ mutate: vi.fn(), reset: vi.fn(), isPending: false, error: mutation.error }),
}));

const sheet = (zoneId: string | null) => ({
  id: 'INW/SZC1/2026/11/0004',
  number: 'INW/SZC1/2026/11/0004',
  warehouseCode: 'SZC1',
  zoneId,
});

const renderDialog = (zoneId: string | null) =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <AddStocktakeLineDialog stocktake={sheet(zoneId)} open onOpenChange={vi.fn()} />
    </QueryClientProvider>
  );

const problem = (errors: { field: string; message: string }[], detail: string) =>
  new ApiError({ status: 422, code: 'STOCKTAKE_INVALID', detail, errors });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  mutation.error = null;
});
afterEach(cleanup);

async function locationOptions() {
  const dialog = await screen.findByRole('dialog');
  const trigger = within(dialog).getByRole('combobox', { name: 'Lokalizacja' });
  await vi.waitFor(() => expect(trigger).toBeTruthy());
  fireEvent.keyDown(trigger, { key: 'Enter' });
  return (await screen.findAllByRole('option')).map(o => o.textContent ?? '');
}

describe('AddStocktakeLineDialog (DLG-325)', () => {
  it('offers only the locations of the stocktake zone', async () => {
    renderDialog('SZC1-A');
    const options = await locationOptions();
    expect(options.length).toBeGreaterThan(0);
    expect(options.every(o => o.endsWith('· A'))).toBe(true);
  });

  it('offers the locations of every zone when the stocktake covers the whole warehouse', async () => {
    renderDialog(null);
    const options = await locationOptions();
    expect(options.some(o => o.endsWith('· A'))).toBe(true);
    expect(options.some(o => !o.endsWith('· A'))).toBe(true);
  });

  it('"already on the sheet" is the duplicate message under the quantity, not a banner', async () => {
    mutation.error = problem([{ field: 'productId', message: 'already on the sheet' }], 'The product is already counted in this location');
    renderDialog(null);
    expect(await screen.findByText('Ta pozycja już jest na arkuszu.')).toBeTruthy();
  });

  it('any other STOCKTAKE_INVALID shows what the server said, not "already on the sheet"', async () => {
    mutation.error = problem([], 'A line added during counting has no batch to move from');
    renderDialog(null);
    expect(await screen.findByText('A line added during counting has no batch to move from')).toBeTruthy();
    expect(screen.queryByText('Ta pozycja już jest na arkuszu.')).toBeNull();
  });

  it('a location outside the zone has its own text', async () => {
    mutation.error = problem([{ field: 'locationId', message: 'outside zone' }], 'Location is outside the zone of the stocktake');
    renderDialog('SZC1-A');
    expect(await screen.findByText('Ta lokalizacja leży poza strefą tej inwentaryzacji.')).toBeTruthy();
    expect(screen.queryByText('Ta pozycja już jest na arkuszu.')).toBeNull();
  });
});
