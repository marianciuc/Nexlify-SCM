import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { latestRun, replenishmentDetailFixture, ROP_PRODUCT_ID } from '@/api/analytics/forecast-fixtures';
import type { ReplenishmentDetail } from '@/api/analytics/forecast-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { SetReorderPointDialog } from './SetReorderPointDialog';
import { json, Providers, signIn, stubFetch, type Call } from './test-utils';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

const base = replenishmentDetailFixture(ROP_PRODUCT_ID);
const detailWith = (levels: ReplenishmentDetail['levels']): ReplenishmentDetail => ({ ...base, levels });
const levels = (maxLevel: number | null): ReplenishmentDetail['levels'] => [
  { warehouseId: 'wh-a', code: 'MAG-A', reorderPoint: 20, maxLevel: 500, reorderQty: 60 },
  { warehouseId: 'wh-b', code: 'MAG-B', reorderPoint: 30, maxLevel, reorderQty: 100 },
];

let calls: Call[] = [];
const runId = latestRun().id;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['WAREHOUSE_SUPERVISOR']);
  calls = stubFetch((call) => (call.method === 'PUT' ? json(200, {}) : undefined));
});
afterEach(cleanup);

const open = (detail: ReplenishmentDetail, warehouseId: string | null = 'wh-b') =>
  render(
    <Providers>
      <SetReorderPointDialog item={{ ...base.item, warehouseId }} detail={detail} runId={runId} open onOpenChange={() => undefined} />
    </Providers>,
  );
const field = (name: RegExp) => screen.getByLabelText(name) as HTMLInputElement;

describe('SetReorderPointDialog', () => {
  it('defaultsToItemWarehouseAndRecommendedRop', async () => {
    open(detailWith(levels(500)));
    await waitFor(() => expect(field(/^Punkt zamówienia/).value).toBe('88'));
    expect(screen.getByRole('combobox', { name: 'Magazyn' }).textContent).toContain('MAG-B');
    expect(screen.getByTestId('current-here').textContent).toBe('30');
    expect(screen.getByText('Rekomendacja dotyczy całej firmy; ustawiasz ją w wybranym magazynie.')).toBeTruthy();
  });

  it('theOnlyWarehouseIsTheDefault', async () => {
    open(detailWith([levels(500)[0]!]), null);
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Magazyn' }).textContent).toContain('MAG-A'));
  });

  it('keepsMaxAndQtyOrRaisesMaxToS', async () => {
    const { unmount } = open(detailWith(levels(500)));
    await waitFor(() => expect(field(/^Maksimum/).value).toBe('500'));
    expect(field(/^Ilość zamówienia/).value).toBe('100');
    expect(screen.queryByTestId('max-raised')).toBeNull();
    unmount();
    // max 50 < ROP 88 → prefilled with S = 168 and marked
    open(detailWith(levels(50)));
    await waitFor(() => expect(field(/^Maksimum/).value).toBe('168'));
    expect(field(/^Ilość zamówienia/).value).toBe('100');
    expect(screen.getByTestId('max-raised').textContent).toContain('Zmienione: musi być ≥ punktu zamówienia');
    expect(screen.getByTestId('max-raised').textContent).toContain('S = 168');
  });

  it('sendsForecastSourceAndRunId', async () => {
    open(detailWith(levels(50)));
    await waitFor(() => expect(field(/^Maksimum/).value).toBe('168'));
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz punkt zamówienia' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true));
    const put = calls.find((c) => c.method === 'PUT')!;
    expect(put.url).toContain(`/warehouses/wh-b/stock-levels/${ROP_PRODUCT_ID}`);
    expect(put.body).toEqual({ min: 88, max: 168, reorderQty: 100, source: 'FORECAST', forecastRunId: runId });
  });

  it('maxBelowEditedPointIsRefusedBeforeTheCall', async () => {
    open(detailWith(levels(500)));
    await waitFor(() => expect(field(/^Maksimum/).value).toBe('500'));
    fireEvent.change(field(/^Punkt zamówienia/), { target: { value: '900' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz punkt zamówienia' }));
    expect(await screen.findByText('Maksimum nie może być niższe niż punkt zamówienia (900)')).toBeTruthy();
    expect(calls.some((c) => c.method === 'PUT')).toBe(false);
  });

  it('refreshesTheProductCardAfterTheSave', async () => {
    calls = stubFetch((call) => {
      if (call.method === 'PUT') return json(200, {});
      if (call.url.includes(`/analytics/replenishment/${ROP_PRODUCT_ID}`)) return json(200, detailWith(levels(500)));
      return undefined;
    });
    render(
      <Providers>
        <SetReorderPointDialog item={{ ...base.item, warehouseId: 'wh-b' }} runId={runId} open onOpenChange={() => undefined} />
      </Providers>,
    );
    const detailReads = () => calls.filter((c) => c.method === 'GET' && c.url.includes(`/analytics/replenishment/${ROP_PRODUCT_ID}`)).length;
    await waitFor(() => expect(field(/^Maksimum/).value).toBe('500'));
    expect(detailReads()).toBe(1);
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz punkt zamówienia' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true));
    // the old levels must not stay for the 5 minutes of the stale time
    await waitFor(() => expect(detailReads()).toBe(2));
  });
});
