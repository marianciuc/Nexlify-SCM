import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';

import {
  COURIER_FIXTURE_CONFIG,
  courierFixtures,
  downloadCourierLabel,
  isCourierTerminal,
  nextSimulatedStatuses,
  useCancelCourierMutation,
  useCourierConfigQuery,
  useCourierListQuery,
  useCourierQuery,
  useCreateCourierMutation,
  useSimulateCourierMutation,
  type CourierCreateInput,
} from './courier';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

/** Record components of `CourierDtos` (`backend/logistic` courier.web): the fixtures must carry exactly these names. */
const BACKEND = {
  ConfigView: ['provider', 'live', 'simulation', 'pricePerLabel', 'currency', 'services', 'parcelSizes'],
  CourierView: [
    'id', 'number', 'sourceType', 'sourceId', 'sourceNumber', 'orderId', 'shipmentId', 'provider', 'service', 'parcelSize',
    'weightKg', 'receiverName', 'receiverCompany', 'receiverEmail', 'receiverPhone', 'lockerCode', 'address', 'reference',
    'comments', 'status', 'providerStatus', 'trackingNumber', 'trackingUrl', 'errorCode', 'labelAvailable', 'labelIssuedAt',
    'deliveredAt', 'createdAt', 'updatedAt', 'timeline',
  ],
  TimelineView: ['at', 'status', 'providerStatus', 'note'],
};
const keysOf = (value: object) => Object.keys(value).sort();
const expected = (name: keyof typeof BACKEND) => [...BACKEND[name]].sort();

const wrapper = ({ children }: { children: ReactNode }) => (
  <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{children}</QueryClientProvider>
);

const INPUT: CourierCreateInput = {
  sourceType: 'MANUAL',
  service: 'LOCKER',
  parcelSize: 'B',
  weightGrams: 1500,
  receiver: { firstName: 'Ewa', lastName: 'Lis', email: 'ewa@example.pl', phone: '+48 600 100 200' },
  lockerCode: 'KRA010',
};

beforeEach(resetAllFixtures);

describe('courier API (WS-7)', () => {
  it('fixturesMirrorBackendDtoNames', async () => {
    const config = renderHook(() => useCourierConfigQuery(), { wrapper });
    await waitFor(() => expect(config.result.current.data).toBeTruthy());
    expect(keysOf(config.result.current.data!)).toEqual(expected('ConfigView'));
    expect(COURIER_FIXTURE_CONFIG.provider).toBe('FAKE');

    for (const parcel of courierFixtures.all()) {
      expect(keysOf(parcel), parcel.id).toEqual(expected('CourierView'));
      for (const entry of parcel.timeline ?? []) expect(keysOf(entry)).toEqual(expected('TimelineView'));
    }
  });

  it('listHasNoTimelineAndFiltersByStatus', async () => {
    const all = renderHook(() => useCourierListQuery({}), { wrapper });
    await waitFor(() => expect(all.result.current.data?.length).toBe(2));
    expect(all.result.current.data!.every(p => p.timeline === null)).toBe(true);

    const delivered = renderHook(() => useCourierListQuery({ status: 'DELIVERED' }), { wrapper });
    await waitFor(() => expect(delivered.result.current.data).toHaveLength(1));
    expect(delivered.result.current.data![0]!.status).toBe('DELIVERED');
  });

  it('createThenSimulateThenCancel', async () => {
    const create = renderHook(() => useCreateCourierMutation(), { wrapper });
    let id = '';
    await act(async () => {
      const parcel = await create.result.current.mutateAsync(INPUT);
      id = parcel.id;
      expect(parcel.status).toBe('LABEL_READY');
      expect(parcel.weightKg).toBe(1.5);
      expect(parcel.receiverPhone).toBe('600100200');
      expect(parcel.trackingNumber).toBeTruthy();
    });

    const simulate = renderHook(() => useSimulateCourierMutation(), { wrapper });
    await act(async () => {
      const moved = await simulate.result.current.mutateAsync({ id, status: 'IN_TRANSIT' });
      expect(moved.status).toBe('IN_TRANSIT');
      expect(moved.timeline?.map(e => e.status)).toEqual(['CREATED', 'LABEL_READY', 'IN_TRANSIT']);
    });

    const cancel = renderHook(() => useCancelCourierMutation(), { wrapper });
    await act(async () => {
      expect((await cancel.result.current.mutateAsync(id)).status).toBe('CANCELLED');
    });
    const detail = renderHook(() => useCourierQuery(id), { wrapper });
    await waitFor(() => expect(detail.result.current.data?.status).toBe('CANCELLED'));
  });

  it('simulationOffersOnlyForwardSteps', () => {
    expect(nextSimulatedStatuses('LABEL_READY')).toEqual(['IN_TRANSIT']);
    expect(nextSimulatedStatuses('IN_TRANSIT')).toContain('DELIVERED');
    expect(nextSimulatedStatuses('DELIVERED')).toEqual([]);
    expect(nextSimulatedStatuses('CREATED')).toEqual([]);
    expect(isCourierTerminal('DELIVERED')).toBe(true);
    expect(isCourierTerminal('LABEL_READY')).toBe(false);
  });

  it('labelIsAPdfBlob', async () => {
    const { blob, fileName } = await downloadCourierLabel('cr-1');
    expect(blob.type).toBe('application/pdf');
    const text = await new Promise<string>(resolve => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result));
      reader.readAsText(blob);
    });
    expect(text).toMatch(/^%PDF-/);
    expect(fileName).toMatch(/\.pdf$/);
  });
});
