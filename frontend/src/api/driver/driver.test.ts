import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';

import { DRIVER_LOCKED_HU, driverTripFixtures } from './fixtures';
import {
  DRIVER_QUEUE_KEY,
  flushDriverQueue,
  getDriverSyncSnapshot,
  recordDriverAction,
  resetDriverQueue,
} from './offline-queue';
import { classifyScan } from './queries';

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
