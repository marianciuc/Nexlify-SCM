import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as React from 'react';

import { emitFixtureEvent } from '@/api/fixture-bridge';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, isApiError, newIdempotencyKey } from '@/api/http';
import { useTenantId } from '@/api/tenant';

import { DRIVER_LOCKED_HU, DRIVER_NAME, driverTripFixtures } from './fixtures';
import {
  acknowledgeDriverSync,
  getDriverSyncSnapshot,
  recordDriverAction,
  subscribeDriverSync,
  type DriverSyncSnapshot,
} from './offline-queue';
import type {
  DriverDamage,
  DriverFailureReason,
  DriverPartialReason,
  DriverLegGeometry,
  DriverScanResult,
  DriverStop,
  DriverTrip,
} from './types';

// With fixtures off the hooks call the logistic service: `GET /api/v1/logistics/driver/trip/today` and event-style
// actions `POST /api/v1/logistics/driver/events {id, type, tripId, payload}` (the server dedupes on `id`); actions taken
// offline are queued and replayed in order (see offline-queue.ts). Fixture mode works on the local store.

export const driverKeys = {
  trip: (tenant: string | undefined) => ['driver', tenant, 'trip'] as const,
};

/** Business errors of driver actions (codes from 85 §5 where they exist). */
export type DriverErrorCode =
  | 'SEAL_REQUIRED'
  | 'HU_MISSING'
  | 'STOPS_OPEN'
  | 'TRIP_NOT_STARTED'
  | 'NOT_FOUND';

export class DriverActionError extends Error {
  constructor(
    readonly code: DriverErrorCode,
    readonly detail?: Record<string, unknown>
  ) {
    super(code);
    this.name = 'DriverActionError';
  }
}

export function isDriverError(error: unknown, code?: DriverErrorCode): error is DriverActionError {
  return error instanceof DriverActionError && (code === undefined || error.code === code);
}

/** Today's trip, or `null` when the driver has none (SCR-501 E1). */
export function useDriverTripQuery() {
  const tenant = useTenantId();
  return useQuery<DriverTrip | null>({
    queryKey: driverKeys.trip(tenant),
    queryFn: async () => {
      if (!fixturesEnabled()) {
        return (await http<DriverTrip | null>('/api/v1/logistics/driver/trip/today')) ?? null;
      }
      return fixtureResponse(() => driverTripFixtures.all()[0] ?? null);
    },
    staleTime: 30 * 1000,
  });
}

/** Road geometry of the current leg. Fixture mode and a failed call leave the straight chord in place. */
export function useDriverLegGeometryQuery(enabled: boolean) {
  const tenant = useTenantId();
  return useQuery<DriverLegGeometry>({
    queryKey: [...driverKeys.trip(tenant), 'leg'],
    enabled: enabled && !fixturesEnabled(),
    queryFn: () => http<DriverLegGeometry>('/api/v1/logistics/driver/trip/leg'),
    staleTime: 60 * 1000,
    retry: false,
  });
}

export function findStop(
  trip: DriverTrip | null | undefined,
  stopId: string
): DriverStop | undefined {
  return trip?.stops.find(s => s.id === stopId);
}

/** Vehicles that must be sealed at pickup (86.05: TRUCK/SEMI). */
export const sealRequired = (trip: DriverTrip) => trip.vehicleType !== 'VAN';

function nowIso() {
  return new Date().toISOString();
}

/** Apply a change to the stored trip; throws when there is none. */
function updateTrip(apply: (trip: DriverTrip) => DriverTrip): DriverTrip {
  const current = driverTripFixtures.all()[0];
  if (!current) throw new DriverActionError('NOT_FOUND');
  const next = apply(current);
  driverTripFixtures.set([next]);
  return next;
}

function patchStop(
  trip: DriverTrip,
  stopId: string,
  patch: (stop: DriverStop) => DriverStop
): DriverTrip {
  if (!findStop(trip, stopId)) throw new DriverActionError('NOT_FOUND');
  return { ...trip, stops: trip.stops.map(s => (s.id === stopId ? patch(s) : s)) };
}

/** Close a stop and make the next unfinished one current. */
function closeStop(
  trip: DriverTrip,
  stopId: string,
  patch: (stop: DriverStop) => DriverStop
): DriverTrip {
  const patched = patchStop(trip, stopId, patch);
  if (patched.stops.some(s => s.status === 'current')) return patched;
  const next = [...patched.stops]
    .sort((a, b) => a.sequence - b.sequence)
    .find(s => s.status === 'upcoming');
  if (!next) return patched;
  return {
    ...patched,
    stops: patched.stops.map(s => (s.id === next.id ? { ...s, status: 'current' } : s)),
  };
}

/** Server answer to a driver event. */
export interface DriverEventResult {
  trip: DriverTrip;
  scan?: DriverScanResult;
}

const DRIVER_ERROR_CODES: DriverErrorCode[] = ['SEAL_REQUIRED', 'HU_MISSING', 'STOPS_OPEN', 'TRIP_NOT_STARTED', 'NOT_FOUND'];

/** Business errors keep the `DriverActionError` contract (detail = JSON object of the problem, e.g. `{count}`). */
function toDriverError(error: unknown): unknown {
  if (!isApiError(error)) return error;
  const code = error.code === 'DRIVER_NOT_FOUND' ? 'NOT_FOUND' : error.code;
  if (!DRIVER_ERROR_CODES.includes(code as DriverErrorCode)) return error;
  let detail: Record<string, unknown> | undefined;
  try {
    const parsed: unknown = JSON.parse(error.detail);
    detail = parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : undefined;
  } catch {
    detail = undefined;
  }
  return new DriverActionError(code as DriverErrorCode, detail);
}

function isOffline(): boolean {
  return typeof navigator !== 'undefined' && !navigator.onLine;
}

/** Real API: post the event; offline → queue it and keep the cached trip (replayed by the offline queue). */
async function sendDriverEvent(
  type: string,
  vars: unknown,
  cached: DriverTrip | null | undefined
): Promise<DriverEventResult> {
  const payload = vars as Record<string, unknown>;
  if (isOffline()) {
    recordDriverAction(type, { ...payload, tripId: cached?.id });
    if (!cached) throw new DriverActionError('NOT_FOUND');
    return { trip: cached };
  }
  try {
    return await http<DriverEventResult>('/api/v1/logistics/driver/events', {
      method: 'POST',
      body: { id: newIdempotencyKey(), type, tripId: cached?.id, payload: vars },
    });
  } catch (error) {
    throw toDriverError(error);
  }
}

/** Shared mutation plumbing: fixture write (or server event) + offline queue + cache refresh. */
function useDriverMutation<TVars, TResult>(
  type: string,
  run: (vars: TVars) => TResult,
  fromServer: (result: DriverEventResult) => TResult = result => result.trip as unknown as TResult
) {
  const client = useQueryClient();
  const tenant = useTenantId();
  return useMutation<TResult, Error, TVars>({
    mutationFn: async vars => {
      if (!fixturesEnabled()) {
        const cached = client.getQueryData<DriverTrip | null>(driverKeys.trip(tenant));
        const result = await sendDriverEvent(type, vars, cached);
        client.setQueryData(driverKeys.trip(tenant), result.trip);
        return fromServer(result);
      }
      const result = await fixtureResponse(() => run(vars), 150);
      recordDriverAction(type, vars);
      return result;
    },
    // Offline-first: the local store already changed, never pause the mutation on a lost connection.
    networkMode: 'always',
    onSuccess: () => client.invalidateQueries({ queryKey: driverKeys.trip(tenant) }),
  });
}

export function useStartTripMutation() {
  return useDriverMutation('TRIP_STARTED', (vars: { odometer: number; checklist: string[] }) =>
    updateTrip(trip => ({
      ...trip,
      status: 'IN_PROGRESS',
      startOdometer: vars.odometer,
      odometer: vars.odometer,
      startedAt: nowIso(),
    }))
  );
}

export function useArriveMutation() {
  return useDriverMutation('STOP_ARRIVED', (vars: { stopId: string }) =>
    updateTrip(trip =>
      patchStop(trip, vars.stopId, s => ({ ...s, arrivedAt: s.arrivedAt ?? nowIso() }))
    )
  );
}

/**
 * Classify a scanned code against the trip (pure — also used by the scanner to show the result at once):
 * HU_LOCKED, own unit (ok / HU_DUPLICATE), unit of another stop (HU_WRONG_STOP), otherwise HU_UNKNOWN.
 */
export function classifyScan(trip: DriverTrip, stopId: string, sscc: string): DriverScanResult {
  const stop = findStop(trip, stopId);
  if (!stop) throw new DriverActionError('NOT_FOUND');
  if (DRIVER_LOCKED_HU.includes(sscc)) return { ok: false, code: 'HU_LOCKED', sscc };
  const own = stop.units.find(u => u.sscc === sscc);
  if (own)
    return own.scanned
      ? { ok: false, code: 'HU_DUPLICATE', sscc }
      : { ok: true, unit: { ...own, scanned: true } };
  const elsewhere = trip.stops.find(
    s => s.id !== stop.id && s.type === stop.type && s.units.some(u => u.sscc === sscc)
  );
  if (elsewhere) return { ok: false, code: 'HU_WRONG_STOP', sscc, stop: elsewhere.sequence };
  return { ok: false, code: 'HU_UNKNOWN', sscc };
}

/** Scan one HU at a stop (SCR-503). Unknown codes are kept as error rows of the stop's list. */
export function useScanHuMutation() {
  return useDriverMutation(
    'HU_SCANNED',
    (vars: { stopId: string; sscc: string }): DriverScanResult => {
      const trip = driverTripFixtures.all()[0];
      if (!trip) throw new DriverActionError('NOT_FOUND');
      const { stopId, sscc } = vars;
      const result = classifyScan(trip, stopId, sscc);
      if (result.ok) {
        updateTrip(t =>
          patchStop(t, stopId, s => ({
            ...s,
            units: s.units.map(u => (u.sscc === sscc ? { ...u, scanned: true } : u)),
          }))
        );
      } else if (result.code === 'HU_UNKNOWN') {
        updateTrip(t =>
          patchStop(t, stopId, s =>
            s.foreignScans.includes(sscc) ? s : { ...s, foreignScans: [...s.foreignScans, sscc] }
          )
        );
      }
      return result;
    },
    (result): DriverScanResult =>
      result.scan ?? {
        ok: false,
        code: 'HU_DUPLICATE',
        sscc: '',
      }
  );
}

export function useSaveSealMutation() {
  return useDriverMutation(
    'SEAL_RECORDED',
    (vars: { stopId: string; number: string; photos: number }) =>
      updateTrip(trip =>
        patchStop(trip, vars.stopId, s => ({
          ...s,
          seal: { number: vars.number.trim(), photos: vars.photos, recordedAt: nowIso() },
        }))
      )
  );
}

export function usePartialPickupMutation() {
  return useDriverMutation(
    'PICKUP_PARTIAL',
    (vars: { stopId: string; reason: DriverPartialReason; comment: string }) =>
      updateTrip(trip =>
        patchStop(trip, vars.stopId, s => ({
          ...s,
          partial: {
            reason: vars.reason,
            comment: vars.comment,
            missing: s.units.filter(u => !u.scanned).map(u => u.sscc),
          },
        }))
      )
  );
}

/** "Zakończ odbiór" (SCR-502.05): seal is mandatory on TRUCK/SEMI; missing HU need a partial pickup first. */
export function useFinishPickupMutation() {
  return useDriverMutation('PICKUP_FINISHED', (vars: { stopId: string }) => {
    const next = updateTrip(trip => {
      const stop = findStop(trip, vars.stopId);
      if (!stop) throw new DriverActionError('NOT_FOUND');
      if (sealRequired(trip) && !stop.seal) throw new DriverActionError('SEAL_REQUIRED');
      const missing = stop.units.filter(u => !u.scanned).length;
      if (missing > 0 && !stop.partial)
        throw new DriverActionError('HU_MISSING', { count: missing });
      return closeStop(trip, stop.id, s => ({
        ...s,
        status: 'done',
        arrivedAt: s.arrivedAt ?? nowIso(),
      }));
    });
    // Loaded orders are on their way (buyer SCR-108 "W drodze", api/fixture-bridge).
    const stop = findStop(next, vars.stopId);
    if (!stop) throw new DriverActionError('NOT_FOUND');
    emitFixtureEvent({
      type: 'stop.pickedUp',
      tripId: next.number,
      company: stop.name,
      shipments: stop.shipments ?? [],
      driver: DRIVER_NAME,
    });
    return next;
  });
}

const pallets = (n: number) => (n === 1 ? '1 paleta' : n % 10 >= 2 && n % 10 <= 4 && (n < 10 || n > 20) ? `${n} palety` : `${n} palet`);

export function useSealCheckMutation() {
  return useDriverMutation('SEAL_CHECKED', (vars: { stopId: string }) =>
    updateTrip(trip => patchStop(trip, vars.stopId, s => ({ ...s, sealCheck: 'ok' })))
  );
}

export function useSealMismatchMutation() {
  return useDriverMutation(
    'SEAL_MISMATCH',
    (vars: { stopId: string; number: string; comment: string; photos: number }) =>
      updateTrip(trip => patchStop(trip, vars.stopId, s => ({ ...s, sealCheck: 'mismatch' })))
  );
}

export function useFailedDeliveryMutation() {
  return useDriverMutation(
    'DELIVERY_FAILED',
    (vars: { stopId: string; reason: DriverFailureReason; comment: string; photos: number }) =>
      updateTrip(trip =>
        closeStop(trip, vars.stopId, s => ({
          ...s,
          status: 'failed',
          failure: { reason: vars.reason, comment: vars.comment, photos: vars.photos },
        }))
      )
  );
}

export function useAddDamageMutation() {
  return useDriverMutation(
    'POD_DAMAGE_ADDED',
    (vars: { stopId: string; damage: Omit<DriverDamage, 'id'> }) =>
      updateTrip(trip =>
        patchStop(trip, vars.stopId, s => ({
          ...s,
          damages: [...s.damages, { ...vars.damage, id: fixtureId('dmg') }],
        }))
      )
  );
}

/** "Zatwierdź doręczenie" (SCR-505.04). */
export function useConfirmDeliveryMutation() {
  return useDriverMutation(
    'DELIVERED',
    (vars: { stopId: string; signerName: string; photos: number }) => {
      const next = updateTrip(trip =>
        closeStop(trip, vars.stopId, s => ({
          ...s,
          status: 'done',
          arrivedAt: s.arrivedAt ?? nowIso(),
          pod: { signerName: vars.signerName.trim(), photos: vars.photos, signedAt: nowIso() },
        }))
      );
      // PoD: the buyer's order is delivered (SCR-108 "Doręczone", api/fixture-bridge).
      const stop = findStop(next, vars.stopId);
      if (!stop) throw new DriverActionError('NOT_FOUND');
      const seal = next.stops.find(s => s.type === 'pickup' && s.seal)?.seal?.number ?? null;
      emitFixtureEvent({
        type: 'stop.delivered',
        tripId: next.number,
        company: stop.name,
        shipments: stop.shipments ?? [],
        signerName: vars.signerName.trim(),
        photos: vars.photos,
        handlingUnits: [
          pallets(stop.units.length || stop.pallets),
          stop.units.length ? `SSCC ${stop.units.map(u => `…${u.sscc.slice(-5)}`).join(', ')}` : '',
        ]
          .filter(Boolean)
          .join(' · '),
        seal,
      });
      return next;
    }
  );
}

/** "Zakończ kurs" (SCR-507.01): every stop needs a status. */
export function useFinishTripMutation() {
  return useDriverMutation('TRIP_FINISHED', (vars: { odometer: number }) =>
    updateTrip(trip => {
      const open = trip.stops.filter(s => s.status === 'current' || s.status === 'upcoming');
      if (open.length)
        throw new DriverActionError('STOPS_OPEN', { stops: open.map(s => s.sequence) });
      return {
        ...trip,
        status: 'FINISHED',
        endOdometer: vars.odometer,
        odometer: vars.odometer,
        finishedAt: nowIso(),
      };
    })
  );
}

/** Network + queue state for the OfflineBanner (Offline / Syncing / Synced). */
export function useDriverSync(): DriverSyncSnapshot & { acknowledge: () => void } {
  const snap = React.useSyncExternalStore(
    subscribeDriverSync,
    getDriverSyncSnapshot,
    getDriverSyncSnapshot
  );
  return { ...snap, acknowledge: acknowledgeDriverSync };
}
