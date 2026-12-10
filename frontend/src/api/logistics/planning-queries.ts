/**
 * Route planner hooks (SCR-402…406, DLG-401…405). With fixtures off they call the logistic service
 * (`/api/v1/logistics/planning/**`, `/trips/**`); fixture mutations update the stores. Both invalidate `['planning', tenant]`.
 */
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { emitFixtureEvent } from '@/api/fixture-bridge';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http, isApiError } from '@/api/http';
import { useTenantId } from '@/api/tenant';

import {
  PLANNING_DEFAULT_DATE,
  PLANNING_DRIVERS,
  PLANNING_FLEET,
  RESULT_TOTALS,
  UNASSIGNED_0097,
  attachPoolShipments,
  buildPlanTrips,
  planningParamsFixtures,
  poolFixtures,
  runsFixtures,
  tripFixtures,
} from './planning-fixtures';
import type {
  ConstraintViolation,
  DriverOption,
  FleetVehicleOption,
  PlanningParams,
  PlanningRun,
  PlanningRunStatus,
  PlanStop,
  PlanTrip,
  PoolShipment,
  RunGeometry,
  Trip,
} from './planning-types';

const planningKeys = {
  all: (tenant: string | undefined) => ['planning', tenant] as const,
  pool: (tenant: string | undefined, date: string) => ['planning', tenant, 'pool', date] as const,
  runs: (tenant: string | undefined) => ['planning', tenant, 'runs'] as const,
  run: (tenant: string | undefined, id: string) => ['planning', tenant, 'run', id] as const,
  fleet: (tenant: string | undefined, date: string) => ['planning', tenant, 'fleet', date] as const,
  params: (tenant: string | undefined) => ['planning', tenant, 'params'] as const,
  trips: (tenant: string | undefined) => ['planning', tenant, 'trips'] as const,
  trip: (tenant: string | undefined, id: string) => ['planning', tenant, 'trip', id] as const,
};

/** Run is still being computed (flow 45: QUEUED → MATRIX → SOLVING). */
export const RUN_IN_PROGRESS: PlanningRunStatus[] = ['QUEUED', 'MATRIX', 'SOLVING'];
export const isRunInProgress = (status: PlanningRunStatus) => RUN_IN_PROGRESS.includes(status);
const ACTIVE: PlanningRunStatus[] = [...RUN_IN_PROGRESS, 'PROPOSED'];

/** 422 with the violated constraint (DRW-401 manual reorder → DLG-404). */
export class ConstraintViolationError extends ApiError {
  readonly violation: ConstraintViolation;
  constructor(violation: ConstraintViolation) {
    super({
      status: 422,
      code: 'CONSTRAINT_VIOLATION',
      detail: `Stop ${violation.position} late by ${violation.lateMin} min`,
    });
    this.violation = violation;
  }
}

// ------------------------------------------------------------------------------------------- real API

const LOGISTICS = '/api/v1/logistics';
const enc = encodeURIComponent;

/** 404 → `null` for the `… | null` queries. */
async function orNull<T>(request: Promise<T>): Promise<T | null> {
  try {
    return await request;
  } catch (error) {
    if (isApiError(error) && error.status === 404) return null;
    throw error;
  }
}

/** The server sends the violated constraint as JSON `detail` of the 422 CONSTRAINT_VIOLATION. */
async function withConstraintViolation<T>(request: Promise<T>): Promise<T> {
  try {
    return await request;
  } catch (error) {
    if (isApiError(error) && error.code === 'CONSTRAINT_VIOLATION') {
      try {
        throw new ConstraintViolationError(JSON.parse(error.detail) as ConstraintViolation);
      } catch (parsed) {
        if (parsed instanceof ConstraintViolationError) throw parsed;
      }
    }
    throw error;
  }
}

// ------------------------------------------------------------------------------------------- fixture engine

interface InFlight {
  startedAt: number;
  outcome: 'PROPOSED' | 'FAILED';
}
const inFlight = new Map<string, InFlight>();

const PHASES = { queued: 1200, matrix: 3500, solving: 6500 };

/** Moves fixture runs through QUEUED → MATRIX → SOLVING → result by elapsed time. */
function advanceRuns() {
  const now = Date.now();
  inFlight.forEach((flight, id) => {
    const elapsed = now - flight.startedAt;
    let status: PlanningRunStatus;
    let progress: number | undefined;
    if (elapsed < PHASES.queued) {
      status = 'QUEUED';
      progress = 5;
    } else if (elapsed < PHASES.matrix) {
      status = 'MATRIX';
      progress = 5 + Math.round(((elapsed - PHASES.queued) / (PHASES.matrix - PHASES.queued)) * 40);
    } else if (elapsed < PHASES.solving) {
      status = 'SOLVING';
      progress =
        45 + Math.round(((elapsed - PHASES.matrix) / (PHASES.solving - PHASES.matrix)) * 50);
    } else {
      status = flight.outcome;
      inFlight.delete(id);
    }
    runsFixtures.update(
      r => r.id === id,
      r => ({
        ...r,
        status,
        progress,
        computedAt: progress === undefined ? new Date().toISOString() : null,
        ...(status === 'FAILED'
          ? {
              trips: [],
              unassigned: [],
              error: `Brak rozwiązania w limicie ${r.params.timeLimitS} s`,
            }
          : {}),
      })
    );
  });
}

/** Stored DLG-401 parameters without the fixture row id. */
function currentParams(): PlanningParams {
  const row = planningParamsFixtures.all()[0]!;
  return {
    timeLimitS: row.timeLimitS,
    depot: row.depot,
    vehicleTypes: row.vehicleTypes,
    includeBackhauls: row.includeBackhauls,
  };
}

const tripNumber = (id: string) => Number(id.replace(/\D/g, '')) || 0;

function nextTripNumber(): number {
  const used = [
    ...runsFixtures.all().flatMap(r => r.trips.map(t => tripNumber(t.id))),
    ...tripFixtures.all().map(t => tripNumber(t.id)),
  ];
  return Math.max(0, ...used) + 1;
}

const dayMonth = (iso: string) => `${iso.slice(8, 10)}.${iso.slice(5, 7)}`;

const toMinutes = (hhmm: string) => {
  const [h, m] = hhmm.split(':').map(Number);
  return (h ?? 0) * 60 + (m ?? 0);
};
const toHhmm = (minutes: number) =>
  `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;

/** Extra driving when a stop is moved later by hand (fixture rule for the 422 demo, Figma DLG-404: +117 min). */
const MANUAL_DETOUR_MIN = 117;

/**
 * Default planning day: the fixture day in fixture mode, otherwise D+1 in Europe/Warsaw (the nightly run plans the
 * next day's pool, vault 38).
 */
export function planningDefaultDate(now: Date = new Date()): string {
  if (fixturesEnabled()) return PLANNING_DEFAULT_DATE;
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(now);
  const next = new Date(`${today}T12:00:00Z`);
  next.setUTCDate(next.getUTCDate() + 1);
  return next.toISOString().slice(0, 10);
}

// ------------------------------------------------------------------------------------------- queries

export function usePlanningPoolQuery(date: string) {
  const tenant = useTenantId();
  return useQuery<PoolShipment[]>({
    queryKey: planningKeys.pool(tenant, date),
    queryFn: () =>
      !fixturesEnabled()
        ? http<PoolShipment[]>(`${LOGISTICS}/planning/pool`, { query: { date } })
        : fixtureResponse(() =>
        poolFixtures.all().filter(s => s.status === 'READY_FOR_PLANNING' && s.poolDate === date)
      ),
    placeholderData: keepPreviousData,
  });
}

export function usePlanningRunsQuery() {
  const tenant = useTenantId();
  return useQuery<PlanningRun[]>({
    queryKey: planningKeys.runs(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<PlanningRun[]>(`${LOGISTICS}/planning/runs`)
        : fixtureResponse(() => {
        advanceRuns();
        return runsFixtures.all().sort((a, b) => b.number - a.number);
      }),
    refetchInterval: q => (q.state.data?.some(r => isRunInProgress(r.status)) ? 800 : false),
  });
}

export function usePlanningRunQuery(runId: string) {
  const tenant = useTenantId();
  return useQuery<PlanningRun | null>({
    queryKey: planningKeys.run(tenant, runId),
    queryFn: () =>
      !fixturesEnabled()
        ? orNull(http<PlanningRun>(`${LOGISTICS}/planning/runs/${enc(runId)}`))
        : fixtureResponse(() => {
        advanceRuns();
        return runsFixtures.find(r => r.id === runId) ?? null;
      }),
    refetchInterval: q => (q.state.data && isRunInProgress(q.state.data.status) ? 700 : false),
  });
}

/**
 * Road geometry for the result map. Fixture mode skips the call (the map keeps straight chords). A failure is not
 * retried — the map draws the straight fallback instead of breaking.
 */
export function useRunGeometryQuery(runId: string, enabled: boolean) {
  const tenant = useTenantId();
  return useQuery<RunGeometry>({
    queryKey: [...planningKeys.run(tenant, runId), 'geometry'],
    enabled: enabled && !fixturesEnabled(),
    queryFn: () => http<RunGeometry>(`${LOGISTICS}/planning/runs/${enc(runId)}/geometry`),
    staleTime: 5 * 60 * 1000,
    retry: false,
  });
}

export interface PlanningFleetVehicle extends FleetVehicleOption {
  /** Trip already using the vehicle on that date (kursy). */
  busyTripId: string | null;
}

export interface PlanningFleet {
  vehicles: PlanningFleetVehicle[];
  drivers: (DriverOption & { busyTripId: string | null })[];
}

export function usePlanningFleetQuery(date: string) {
  const tenant = useTenantId();
  return useQuery<PlanningFleet>({
    queryKey: planningKeys.fleet(tenant, date),
    queryFn: () =>
      !fixturesEnabled()
        ? http<PlanningFleet>(`${LOGISTICS}/planning/fleet`, { query: { date } })
        : fixtureResponse(() => {
        const trips = tripFixtures.all().filter(t => t.date === date && t.status !== 'CANCELLED');
        return {
          vehicles: PLANNING_FLEET.map(v => ({
            ...v,
            busyTripId: trips.find(t => t.plate === v.plate)?.id ?? null,
          })),
          drivers: PLANNING_DRIVERS.map(d => ({
            ...d,
            busyTripId: trips.find(t => t.driver === d.name)?.id ?? null,
          })),
        };
      }),
  });
}

export function usePlanningParamsQuery() {
  const tenant = useTenantId();
  return useQuery<PlanningParams>({
    queryKey: planningKeys.params(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<PlanningParams>(`${LOGISTICS}/planning/params`)
        : fixtureResponse(() => {
        const params = currentParams();
        return params;
      }),
  });
}

/** Kursy (SCR-405). */
export function useKursyQuery() {
  const tenant = useTenantId();
  return useQuery<Trip[]>({
    queryKey: planningKeys.trips(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<Trip[]>(`${LOGISTICS}/trips`)
        : fixtureResponse(() =>
        tripFixtures.all().sort((a, b) => b.date.localeCompare(a.date) || a.id.localeCompare(b.id))
      ),
  });
}

export function useKursQuery(tripId: string) {
  const tenant = useTenantId();
  return useQuery<Trip | null>({
    queryKey: planningKeys.trip(tenant, tripId),
    // DocumentsScreen passes '' until a trip is chosen: no `/trips/` call without an id.
    enabled: Boolean(tripId),
    queryFn: () =>
      !fixturesEnabled()
        ? orNull(http<Trip>(`${LOGISTICS}/trips/${enc(tripId)}`))
        : fixtureResponse(() => tripFixtures.find(t => t.id === tripId) ?? null),
  });
}

// ------------------------------------------------------------------------------------------- mutations

function useInvalidatePlanning() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () => queryClient.invalidateQueries({ queryKey: planningKeys.all(tenant) });
}

export function useSavePlanningParamsMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: (params: PlanningParams) =>
      !fixturesEnabled()
        ? http<PlanningParams>(`${LOGISTICS}/planning/params`, { method: 'PUT', body: params }).then(() => undefined)
        : fixtureResponse(() => planningParamsFixtures.set([{ id: 'params', ...params }])),
    onSuccess: invalidate,
  });
}

/** "Uruchom planowanie" (SCR-402.03 / DLG-401.01): 409 when a run for that date is still open (flow 45). */
export function useStartPlanningRunMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: ({ date }: { date: string }) =>
      !fixturesEnabled()
        ? http<PlanningRun>(`${LOGISTICS}/planning/runs`, { method: 'POST', body: { date } })
        : fixtureResponse((): PlanningRun => {
        advanceRuns();
        const open = runsFixtures.find(r => r.date === date && ACTIVE.includes(r.status));
        if (open) {
          throw new ApiError({ status: 409, code: 'PLANNING_RUN_EXISTS', detail: open.id });
        }
        const pool = poolFixtures
          .all()
          .filter(s => s.status === 'READY_FOR_PLANNING' && s.poolDate === date);
        if (pool.length === 0)
          throw new ApiError({ status: 422, code: 'POOL_EMPTY', detail: date });
        const params = currentParams();
        const number = Math.max(0, ...runsFixtures.all().map(r => r.number)) + 1;
        const run: PlanningRun = {
          id: String(number),
          number,
          date,
          status: 'QUEUED',
          trigger: 'MANUAL',
          // Fixture rule: only the 20.11 matrix is cached in GraphHopper; other dates fall back to haversine × 1,3.
          matrixSource: date === '2026-11-20' ? 'GRAPHHOPPER' : 'FALLBACK',
          createdAt: new Date().toISOString(),
          computedAt: null,
          params,
          shipmentsCount: pool.length,
          // Shipments of real purchase orders (DLG-314 hand-off) ride on the proposed trips.
          trips: attachPoolShipments(buildPlanTrips(nextTripNumber()), pool),
          unassigned: pool.some(s => s.number === UNASSIGNED_0097.number) ? [UNASSIGNED_0097] : [],
          ...RESULT_TOTALS,
          progress: 0,
        };
        runsFixtures.upsert(run, r => r.id);
        // Fixture rule: a 10 s limit is too short for the solver → FAILED (82 SCR-403 X).
        inFlight.set(run.id, {
          startedAt: Date.now(),
          outcome: params.timeLimitS <= 10 ? 'FAILED' : 'PROPOSED',
        });
        return run;
      }),
    onSuccess: invalidate,
  });
}

function requireProposed(runId: string): PlanningRun {
  const run = runsFixtures.find(r => r.id === runId);
  if (!run) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: runId });
  if (run.status !== 'PROPOSED')
    throw new ApiError({ status: 409, code: 'PLANNING_RUN_NOT_PROPOSED', detail: run.status });
  return run;
}

/** DLG-403 Zatwierdź: run → APPROVED, trips appear in Kursy, planned shipments leave the pool. */
export function useApprovePlanMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: ({ runId }: { runId: string }) =>
      !fixturesEnabled()
        ? http<{ runId: string; trips: number }>(`${LOGISTICS}/planning/runs/${enc(runId)}/approve`, {
            method: 'POST',
          })
        : fixtureResponse(() => {
        const run = requireProposed(runId);
        runsFixtures.update(
          r => r.id === runId,
          r => ({ ...r, status: 'APPROVED' })
        );
        for (const plan of [...run.trips].reverse()) {
          const trip: Trip = {
            id: plan.id,
            date: run.date,
            plate: plan.plate,
            vehicleType: plan.vehicleType,
            vehicleDescription: PLANNING_FLEET.find(v => v.plate === plan.plate)?.description ?? '',
            driver: plan.driver,
            depot: plan.stops[0]?.place?.split(' · ')[0] ?? '',
            status: 'APPROVED',
            runId: run.id,
            plannedKm: plan.km,
            actualKm: null,
            plannedDurationMin: plan.durationMin,
            actualDurationMin: null,
            crewMode: plan.crewMode,
            restMinutes: plan.restMinutes,
            stops: plan.stops.map(s => ({ ...s, status: 'PENDING', actual: null })),
          };
          tripFixtures.upsert(trip, t => t.id);
        }
        const unassigned = new Set(run.unassigned.map(u => u.number));
        poolFixtures.set(
          poolFixtures
            .all()
            .map(s =>
              s.poolDate === run.date &&
              s.status === 'READY_FOR_PLANNING' &&
              !unassigned.has(s.number)
                ? { ...s, status: 'PLANNED' }
                : s
            )
        );
        // TripsApproved: the driver's trip of the day gets the orders on its stops (api/fixture-bridge).
        emitFixtureEvent({
          type: 'trips.approved',
          trips: run.trips.map(plan => ({
            tripId: plan.id,
            date: run.date,
            plate: plan.plate,
            stops: plan.stops.map(({ shipments, ...stop }) => ({ ...stop, shipments: shipments ?? [] })),
          })),
        });
        return { runId, trips: run.trips.length };
      }),
    onSuccess: invalidate,
  });
}

/** DLG-402 Odrzuć: run → REJECTED; shipments stay in the pool. */
export function useRejectPlanMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: ({ runId, reason, comment }: { runId: string; reason: string; comment: string }) =>
      !fixturesEnabled()
        ? http<PlanningRun>(`${LOGISTICS}/planning/runs/${enc(runId)}/reject`, {
            method: 'POST',
            body: { reason, comment },
          })
        : fixtureResponse(() => {
        requireProposed(runId);
        return runsFixtures.update(
          r => r.id === runId,
          r => ({ ...r, status: 'REJECTED', rejectReason: reason, rejectComment: comment })
        );
      }),
    onSuccess: invalidate,
  });
}

/** DLG-405 Przypisz: 409 VEHICLE_ALREADY_ASSIGNED when the vehicle has another trip that day (82 DLG-405 X). */
export function useAssignTripMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: ({
      runId,
      tripId,
      driver,
      plate,
    }: {
      runId: string | null;
      tripId: string;
      driver: string;
      plate: string;
    }) =>
      !fixturesEnabled()
        ? http<{ tripId: string; driver: string; plate: string }>(`${LOGISTICS}/trips/${enc(tripId)}/assignment`, {
            method: 'POST',
            body: { runId, driver, plate },
          })
        : fixtureResponse(() => {
        const run = runId ? runsFixtures.find(r => r.id === runId) : undefined;
        const date = run?.date ?? tripFixtures.find(t => t.id === tripId)?.date ?? '';
        const clash =
          tripFixtures.find(
            t => t.date === date && t.plate === plate && t.id !== tripId && t.status !== 'CANCELLED'
          ) ?? run?.trips.find(t => t.plate === plate && t.id !== tripId);
        if (clash) {
          throw new ApiError({
            status: 409,
            code: 'VEHICLE_ALREADY_ASSIGNED',
            detail: JSON.stringify({ plate, date: dayMonth(date), trip: clash.id }),
          });
        }
        if (run) {
          runsFixtures.update(
            r => r.id === run.id,
            r => ({
              ...r,
              trips: r.trips.map(t => (t.id === tripId ? { ...t, driver, plate } : t)),
            })
          );
        }
        tripFixtures.update(
          t => t.id === tripId,
          t => ({
            ...t,
            driver,
            plate,
            vehicleDescription:
              PLANNING_FLEET.find(v => v.plate === plate)?.description ?? t.vehicleDescription,
          })
        );
        return { tripId, driver, plate };
      }),
    onSuccess: invalidate,
  });
}

/**
 * DRW-401.02 manual reorder: moves the stop at `index` one place up/down. The stop that ends up later gets the
 * ETA of its new slot plus a detour; a missed window rejects the change with 422 (→ DLG-404).
 */
export function useReorderStopMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: ({
      runId,
      tripId,
      index,
      direction,
    }: {
      runId: string;
      tripId: string;
      index: number;
      direction: 'up' | 'down';
    }) =>
      !fixturesEnabled()
        ? withConstraintViolation(
            http<PlanTrip>(`${LOGISTICS}/planning/runs/${enc(runId)}/trips/${enc(tripId)}/reorder`, {
              method: 'POST',
              body: { index, direction },
            })
          )
        : fixtureResponse(() => {
        const run = requireProposed(runId);
        const trip = run.trips.find(t => t.id === tripId);
        if (!trip) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: tripId });
        const upper = direction === 'up' ? index - 1 : index;
        if (upper < 0 || upper + 1 >= trip.stops.length) return trip;
        const a = trip.stops[upper]!; // moves later
        const b = trip.stops[upper + 1]!; // moves earlier
        const laterEta = toMinutes(b.eta) + MANUAL_DETOUR_MIN;
        if (laterEta > toMinutes(a.windowTo)) {
          throw new ConstraintViolationError({
            position: a.seq,
            company: a.company,
            movedCompany: b.company,
            beforeCompany: a.company,
            eta: toHhmm(laterEta),
            windowFrom: a.windowFrom,
            windowTo: a.windowTo,
            lateMin: laterEta - toMinutes(a.windowTo),
          });
        }
        const stops: PlanStop[] = [...trip.stops];
        stops[upper] = { ...b, eta: a.eta };
        stops[upper + 1] = { ...a, eta: toHhmm(laterEta) };
        const renumbered = stops.map((s, i) => ({ ...s, seq: i + 1 }));
        runsFixtures.update(
          r => r.id === runId,
          r => ({
            ...r,
            trips: r.trips.map(t => (t.id === tripId ? { ...t, stops: renumbered } : t)),
          })
        );
        return { ...trip, stops: renumbered };
      }),
    onSuccess: invalidate,
  });
}

/** SCR-406.03 Anuluj kurs (DRAFT / APPROVED only). */
export function useCancelTripMutation() {
  const invalidate = useInvalidatePlanning();
  return useMutation({
    mutationFn: ({ tripId }: { tripId: string }) =>
      !fixturesEnabled()
        ? http<Trip>(`${LOGISTICS}/trips/${enc(tripId)}/cancel`, { method: 'POST' })
        : fixtureResponse(() => {
        const trip = tripFixtures.find(t => t.id === tripId);
        if (!trip || (trip.status !== 'DRAFT' && trip.status !== 'APPROVED')) {
          throw new ApiError({
            status: 409,
            code: 'TRIP_NOT_CANCELLABLE',
            detail: trip?.status ?? tripId,
          });
        }
        return tripFixtures.update(
          t => t.id === tripId,
          t => ({ ...t, status: 'CANCELLED' })
        );
      }),
    onSuccess: invalidate,
  });
}
