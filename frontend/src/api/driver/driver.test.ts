import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { ApiError } from '@/api/http';

import { DRIVER_LOCKED_HU, driverTripFixtures } from './fixtures';
import {
  DRIVER_QUEUE_KEY,
  flushDriverQueue,
  getDriverSyncSnapshot,
  recordDriverAction,
  resetDriverQueue,
} from './offline-queue';
import { classifyScan } from './queries';

const mode = vi.hoisted(() => ({ fixtures: true }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => mode.fixtures }));
const httpMock = vi.hoisted(() => vi.fn());
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: httpMock,
}));

const trip = () => driverTripFixtures.all()[0]!;

describe('driver scan classification (SCR-503)', () => {
  beforeEach(() => resetAllFixtures());

  it('accepts an expected, not yet scanned unit of the stop', () => {
    const res = classifyScan(trip(), 'stp-0412-1', '00590123450000012369');
    expect(res.ok).toBe(true);
  });

  it('flags duplicates, locked, wrong-stop and unknown codes', () => {
    expect(classifyScan(trip(), 'stp-0412-1', '00590123450000012345')).toMatchObject({
      ok: false,
      code: 'HU_DUPLICATE',
    });
    expect(classifyScan(trip(), 'stp-0412-1', DRIVER_LOCKED_HU[0]!)).toMatchObject({
      ok: false,
      code: 'HU_LOCKED',
    });
    // Paleta 8 is unloaded at stop 5 — scanning it at stop 3 is the wrong stop.
    expect(classifyScan(trip(), 'stp-0412-3', '00590123450000012369')).toMatchObject({
      ok: false,
      code: 'HU_WRONG_STOP',
      stop: 5,
    });
    expect(classifyScan(trip(), 'stp-0412-1', '00590123450000077777')).toMatchObject({
      ok: false,
      code: 'HU_UNKNOWN',
    });
  });
});

describe('driver offline queue', () => {
  const setOnline = (value: boolean) =>
    vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(value);

  beforeEach(() => {
    localStorage.clear();
    resetDriverQueue();
  });
  afterEach(() => vi.restoreAllMocks());

  it('does not queue while online', () => {
    setOnline(true);
    recordDriverAction('STOP_ARRIVED', { stopId: 'stp-0412-1' });
    expect(localStorage.getItem(DRIVER_QUEUE_KEY)).toBeNull();
  });

  it('persists actions offline and drains them once online', async () => {
    setOnline(false);
    recordDriverAction('STOP_ARRIVED', { stopId: 'stp-0412-1' });
    recordDriverAction('HU_SCANNED', { stopId: 'stp-0412-1', sscc: '00590123450000012369' });
    expect(JSON.parse(localStorage.getItem(DRIVER_QUEUE_KEY)!)).toHaveLength(2);
    expect(getDriverSyncSnapshot()).toMatchObject({ phase: 'offline', pending: 2 });

    setOnline(true);
    await flushDriverQueue();
    expect(localStorage.getItem(DRIVER_QUEUE_KEY)).toBeNull();
    expect(getDriverSyncSnapshot()).toMatchObject({ phase: 'synced', pending: 0 });
  });
});

describe('driver offline queue against the API (fixtures off)', () => {
  const setOnline = (value: boolean) =>
    vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(value);

  beforeEach(() => {
    localStorage.clear();
    resetDriverQueue();
    httpMock.mockReset();
    mode.fixtures = false;
  });
  afterEach(() => {
    mode.fixtures = true;
    vi.restoreAllMocks();
  });

  it('replays queued actions in order with their id and drops business rejections', async () => {
    setOnline(false);
    recordDriverAction('STOP_ARRIVED', { stopId: 's1', tripId: 't1' });
    recordDriverAction('PICKUP_FINISHED', { stopId: 's1', tripId: 't1' });
    httpMock
      .mockResolvedValueOnce({ trip: {} })
      .mockRejectedValueOnce(new ApiError({ status: 422, code: 'SEAL_REQUIRED', detail: '' }));

    setOnline(true);
    await flushDriverQueue();

    expect(httpMock).toHaveBeenCalledTimes(2);
    const [path, options] = httpMock.mock.calls[0]!;
    expect(path).toBe('/api/v1/logistics/driver/events');
    expect(options.body).toMatchObject({ type: 'STOP_ARRIVED', tripId: 't1', payload: { stopId: 's1' } });
    expect(options.idempotencyKey).toBe(options.body.id);
    expect(httpMock.mock.calls[1]![1].body.type).toBe('PICKUP_FINISHED');
    expect(localStorage.getItem(DRIVER_QUEUE_KEY)).toBeNull();
    expect(getDriverSyncSnapshot()).toMatchObject({ phase: 'synced', pending: 0 });
  });

  it('keeps the rest of the queue when the network fails', async () => {
    setOnline(false);
    recordDriverAction('STOP_ARRIVED', { stopId: 's1' });
    recordDriverAction('STOP_ARRIVED', { stopId: 's2' });
    httpMock.mockResolvedValueOnce({ trip: {} }).mockRejectedValueOnce(new TypeError('Failed to fetch'));

    setOnline(true);
    await flushDriverQueue();

    expect(JSON.parse(localStorage.getItem(DRIVER_QUEUE_KEY)!)).toHaveLength(1);
    expect(getDriverSyncSnapshot().pending).toBe(1);
  });
});
