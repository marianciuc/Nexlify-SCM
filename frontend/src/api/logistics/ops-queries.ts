/**
 * Logistics operation hooks (SCR-401, 404, 407–418, DLG-406…410). With fixtures off they call the logistic service
 * (`/api/v1/logistics/**`). Fixture mutations update the stores and invalidate `['logisticsOps', tenant]`; the pool and
 * documents are derived from the planner stores (`planning-fixtures`) so approvals show up here too.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as React from 'react';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { useTenantId } from '@/api/tenant';


import {
  AWAITING_POOL,
  DEFAULT_CREW_RATES,
  DOCK_DOCKS,
  LIVE_SEED,
  OPS_TODAY,
  PLANNING_SETTINGS,
  POOL_RISK,
  REPORTS,
  TRANSFER_REVENUE_BASE,
  VEHICLE_HISTORY,
  atRiskFixtures,
  awaitingPoolFixtures,
  crewRatesFixtures,
  depotsFixtures,
  dockConfirmationFixtures,
  dockSlotFixtures,
  driversFixtures,
  plateId,
  transferFixtures,
  vehicleTypesFixtures,
  vehiclesFixtures,
} from './ops-fixtures';
import type {
  AtRiskActionInput,
  AtRiskShipment,
  CrewRates,
  CrewRatesInput,
  Depot,
  DepotInput,
  DockBoard,
  DockReminderResult,
  DriverCardInput,
  DriverInviteInput,
  FleetDriver,
  FleetVehicle,
  LiveVehicle,
  LogisticsReport,
  PlanningSettings,
  PoolHandlingUnit,
  PoolListShipment,
  PoolTransfer,
  TransportDocument,
  VehicleDetail,
  VehicleInput,
  VehicleTypeSpec,
} from './ops-types';
import { poolFixtures, tripFixtures } from './planning-fixtures';
import type { Trip } from './planning-types';
import { carrierScopeKey, useCarrierScope } from './scope';

const opsKeys = {
  all: (tenant: string | undefined) => ['logisticsOps', tenant] as const,
  report: (tenant: string | undefined, month: string) => ['logisticsOps', tenant, 'report', month] as const,
  pool: (tenant: string | undefined) => ['logisticsOps', tenant, 'pool'] as const,
  live: (tenant: string | undefined) => ['logisticsOps', tenant, 'live'] as const,
  vehicleTypes: (tenant: string | undefined) => ['logisticsOps', tenant, 'vehicleTypes'] as const,
  vehicles: (tenant: string | undefined) => ['logisticsOps', tenant, 'vehicles'] as const,
  vehicle: (tenant: string | undefined, id: string) => ['logisticsOps', tenant, 'vehicle', id] as const,
  drivers: (tenant: string | undefined) => ['logisticsOps', tenant, 'drivers'] as const,
  depots: (tenant: string | undefined) => ['logisticsOps', tenant, 'depots'] as const,
  docks: (tenant: string | undefined) => ['logisticsOps', tenant, 'docks'] as const,
  transfers: (tenant: string | undefined) => ['logisticsOps', tenant, 'transfers'] as const,
  atRisk: (tenant: string | undefined) => ['logisticsOps', tenant, 'atRisk'] as const,
  documents: (tenant: string | undefined, tripId: string) => ['logisticsOps', tenant, 'documents', tripId] as const,
  settings: (tenant: string | undefined) => ['logisticsOps', tenant, 'settings'] as const,
  crewRates: (tenant: string | undefined) => ['logisticsOps', tenant, 'settings', 'crewRates'] as const,
};

const LOGISTICS = '/api/v1/logistics';
const enc = encodeURIComponent;

function useInvalidateOps() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () => queryClient.invalidateQueries({ queryKey: opsKeys.all(tenant) });
}

/** A vehicle appeared or left the fleet: the vehicle count and price of the scope (the partner's price line) move too. */
function useInvalidateFleet() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: opsKeys.all(tenant) }),
      queryClient.invalidateQueries({ queryKey: carrierScopeKey(tenant) }),
    ]);
}

// ------------------------------------------------------------------------------------------- reports

/** SCR-401. `?scenario=empty` → E (no completed trips), `?scenario=noData` → S (KPI null). */
export function useLogisticsReportQuery(month: string) {
  const tenant = useTenantId();
  return useQuery<LogisticsReport>({
    queryKey: opsKeys.report(tenant, month),
    queryFn: () =>
      !fixturesEnabled()
        ? http<LogisticsReport>(`${LOGISTICS}/reports`, { query: { month } })
        : fixtureResponse(() => {
        const base = REPORTS.find(r => r.month === month) ?? REPORTS[REPORTS.length - 1]!;
        const empty = REPORTS[REPORTS.length - 1]!;
        if (isScenario('empty')) return { ...empty, month };
        if (isScenario('noData'))
          return {
            ...base,
            savings: null,
            savingsShare: null,
            savedKm: null,
            savedKmShare: null,
            fill: null,
            fillDeltaPp: null,
            ldmFill: null,
            otif: null,
            otifDeltaPp: null,
          };
        return base;
      }),
  });
}

/**
 * Month picker of SCR-401, newest first: the fixture months, or — against the API — the current month and the five
 * before it (the fixture list ended at 2026-11, so from December on the real report of the current month was
 * unreachable).
 */
export function reportMonths(now: Date = new Date()): string[] {
  if (fixturesEnabled()) return REPORTS.map(r => r.month);
  return Array.from({ length: 6 }, (_, i) => {
    const d = new Date(now.getFullYear(), now.getMonth() - i, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  });
}

// ------------------------------------------------------------------------------------------- pool

const unitsFor = (number: string, hu: number, weightKg: number): PoolHandlingUnit[] => {
  const seed = number.replace(/\D/g, '').slice(-4);
  return Array.from({ length: hu }, (_, i) => ({
    sscc: `(00) 3590123400${seed}${String(i + 1).padStart(3, '0')}`.slice(0, 26),
    kind: 'EUR 1200×800',
    weightKg: Math.round(weightKg / hu),
  }));
};

/** SCR-404 Pula przesyłek: planner pool (READY_FOR_PLANNING / PLANNED) + shipments still waiting for goods. */
export function usePoolListQuery() {
  const tenant = useTenantId();
  return useQuery<PoolListShipment[]>({
    queryKey: opsKeys.pool(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<PoolListShipment[]>(`${LOGISTICS}/pool`)
        : fixtureResponse(() => {
        if (isScenario('empty')) return [];
        const planned: PoolListShipment[] = poolFixtures.all().map(s => ({
          id: s.id,
          number: s.number,
          sender: s.sender,
          receiver: s.receiver,
          poolDate: s.poolDate,
          windowFrom: s.windowFrom,
          windowTo: s.windowTo,
          hu: s.hu,
          weightKg: s.weightKg,
          status: s.status,
          risk: POOL_RISK[s.number] ?? 'LOW',
          units: unitsFor(s.number, s.hu, s.weightKg),
        }));
        const waiting = awaitingPoolFixtures
          .all()
          .map(s => ({ ...s, units: unitsFor(s.number, s.hu, s.weightKg) }));
        return [...planned, ...waiting].sort(
          (a, b) => a.poolDate.localeCompare(b.poolDate) || a.number.localeCompare(b.number)
        );
      }),
  });
}

export const POOL_AWAITING_COUNT = AWAITING_POOL.length;

// ------------------------------------------------------------------------------------------- live map

/** SCR-407: vehicle positions, polled every 10 s (82). Positions drift a little on every poll. */
export function useLiveVehiclesQuery() {
  const tenant = useTenantId();
  return useQuery<LiveVehicle[]>({
    queryKey: opsKeys.live(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<LiveVehicle[]>(`${LOGISTICS}/vehicles/live`)
        : fixtureResponse(() => {
        const now = Date.now();
        const tick = Math.floor(now / 10_000) % 30;
        return LIVE_SEED.map(({ signalAgeS, ...v }) => {
          const moving = signalAgeS < 60;
          return {
            ...v,
            lat: moving ? v.lat + tick * 0.0012 : v.lat,
            lng: moving ? v.lng + tick * 0.0018 : v.lng,
            lastSignalAt: new Date(now - signalAgeS * 1000).toISOString(),
          };
        });
      }),
    refetchInterval: 10_000,
  });
}

// ------------------------------------------------------------------------------------------- fleet catalogue

export function useVehicleTypesQuery() {
  const tenant = useTenantId();
  return useQuery<VehicleTypeSpec[]>({
    queryKey: opsKeys.vehicleTypes(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<VehicleTypeSpec[]>(`${LOGISTICS}/vehicle-types`)
        : fixtureResponse(() => vehicleTypesFixtures.all()),
  });
}

/** SCR-408 Flota. `?scenario=empty` → E «Brak pojazdów». */
export function useVehiclesQuery() {
  const tenant = useTenantId();
  return useQuery<FleetVehicle[]>({
    queryKey: opsKeys.vehicles(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<FleetVehicle[]>(`${LOGISTICS}/vehicles`)
        : fixtureResponse(() => (isScenario('empty') ? [] : vehiclesFixtures.all())),
  });
}

/** SCR-409. 404 → `ApiError` NOT_FOUND. */
export function useVehicleQuery(vehicleId: string) {
  const tenant = useTenantId();
  return useQuery<VehicleDetail>({
    queryKey: opsKeys.vehicle(tenant, vehicleId),
    queryFn: () =>
      !fixturesEnabled()
        ? http<VehicleDetail>(`${LOGISTICS}/vehicles/${enc(vehicleId)}`)
        : fixtureResponse(() => {
        const v = vehiclesFixtures.find(x => x.id === vehicleId);
        if (!v) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: vehicleId });
        const type = vehicleTypesFixtures.find(t => t.code === v.typeCode)!;
        const history = VEHICLE_HISTORY[v.id];
        const fromTrips = tripFixtures
          .all()
          .filter(t => t.plate === v.plate && t.status !== 'CANCELLED')
          .map(t => ({
            id: t.id,
            date: t.date,
            route: [t.depot, ...t.stops.filter(s => s.kind === 'DELIVERY').map(s => s.company)].join(' → '),
            km: t.actualKm ?? t.plannedKm,
            fill: 0.7,
          }));
        const recentTrips = [...(history?.trips ?? []), ...fromTrips]
          .filter((row, i, all) => all.findIndex(r => r.id === row.id) === i)
          .sort((a, b) => b.date.localeCompare(a.date))
          .slice(0, 5);
        return {
          ...v,
          type,
          month: OPS_TODAY.slice(0, 7),
          tripsMonth: history?.tripsMonth ?? recentTrips.length,
          tripsWeek: history?.tripsWeek ?? 0,
          kmMonth: history?.kmMonth ?? recentTrips.reduce((sum, r) => sum + r.km, 0),
          fill: history?.fill ?? 0,
          recentTrips,
        };
      }),
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

const PLATE = /^[A-Z]{1,3}\s?[0-9A-Z]{3,5}$/;

/** DLG-406 Zapisz: 409 PLATE_TAKEN when another vehicle has the plate, 422 INVALID_PLATE. */
export function useSaveVehicleMutation() {
  const invalidate = useInvalidateFleet();
  return useMutation({
    mutationFn: (input: VehicleInput) =>
      !fixturesEnabled()
        ? http<FleetVehicle>(input.id ? `${LOGISTICS}/vehicles/${enc(input.id)}` : `${LOGISTICS}/vehicles`, {
            method: input.id ? 'PUT' : 'POST',
            body: input,
          })
        : fixtureResponse((): FleetVehicle => {
        const plate = input.plate.trim().toUpperCase().replace(/\s+/g, ' ');
        if (!PLATE.test(plate)) throw new ApiError({ status: 422, code: 'INVALID_PLATE', detail: plate });
        const id = plateId(plate);
        const clash = vehiclesFixtures.find(v => v.id === id && v.id !== input.id);
        if (clash) throw new ApiError({ status: 409, code: 'PLATE_TAKEN', detail: plate });
        const type = vehicleTypesFixtures.find(t => t.code === input.typeCode);
        const previous = input.id ? vehiclesFixtures.find(v => v.id === input.id) : undefined;
        const next: FleetVehicle = {
          id,
          plate,
          typeCode: input.typeCode,
          description: previous?.typeCode === input.typeCode ? previous.description : (type?.label ?? ''),
          depot: input.depot,
          status: previous?.status ?? 'AVAILABLE',
          serviceUntil: previous?.serviceUntil ?? null,
          nextTrip: previous?.nextTrip ?? null,
        };
        if (previous && previous.id !== id) {
          vehiclesFixtures.set(vehiclesFixtures.all().map(v => (v.id === previous.id ? next : v)));
          return next;
        }
        if (previous) return vehiclesFixtures.update(v => v.id === id, () => next)!;
        vehiclesFixtures.set([...vehiclesFixtures.all(), next]);
        return next;
      }),
    onSuccess: invalidate,
  });
}

/**
 * "Wycofaj" (WS-6): takes the vehicle out of the fleet for good; the row stays. 409 VEHICLE_ALREADY_ASSIGNED (detail is
 * the JSON `{plate, date, trip}`) while an approved or proposed trip needs it. Repeating the call changes nothing.
 */
export function useRetireVehicleMutation() {
  const invalidate = useInvalidateFleet();
  return useMutation({
    mutationFn: (vehicleId: string) =>
      !fixturesEnabled()
        ? http<FleetVehicle>(`${LOGISTICS}/vehicles/${enc(vehicleId)}/retire`, { method: 'POST' })
        : fixtureResponse((): FleetVehicle => {
            const v = vehiclesFixtures.find(x => x.id === vehicleId);
            if (!v) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: vehicleId });
            if (v.status === 'RETIRED') return v;
            if (v.nextTrip) {
              throw new ApiError({
                status: 409,
                code: 'VEHICLE_ALREADY_ASSIGNED',
                detail: JSON.stringify({ plate: v.plate, date: `${v.nextTrip.date.slice(8, 10)}.${v.nextTrip.date.slice(5, 7)}`, trip: v.nextTrip.id }),
              });
            }
            return vehiclesFixtures.update(x => x.id === vehicleId, x => ({ ...x, status: 'RETIRED' }))!;
          }),
    onSuccess: invalidate,
  });
}

/** `PUT /drivers/{slug}`: the manager's part of the driver card (depot, licence categories). */
export function useUpdateDriverCardMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: ({ id, ...body }: DriverCardInput & { id: string }) =>
      !fixturesEnabled()
        ? http<FleetDriver>(`${LOGISTICS}/drivers/${enc(id)}`, { method: 'PUT', body })
        : fixtureResponse((): FleetDriver => {
            const saved = driversFixtures.update(d => d.id === id, d => ({ ...d, depot: body.depot, categories: body.categories }));
            if (!saved) throw new ApiError({ status: 404, code: 'DRIVER_NOT_FOUND', detail: id });
            return saved;
          }),
    onSuccess: invalidate,
  });
}

/** DLG-407 Zapisz typ: affects the next planning runs. */
export function useSaveVehicleTypeMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: (input: VehicleTypeSpec) =>
      !fixturesEnabled()
        ? http<VehicleTypeSpec>(`${LOGISTICS}/vehicle-types/${enc(input.code)}`, { method: 'PUT', body: input })
        : fixtureResponse(() => {
        const saved = vehicleTypesFixtures.update(
          t => t.code === input.code,
          t => ({ ...t, ...input })
        );
        if (!saved) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: input.code });
        return saved;
      }),
    onSuccess: invalidate,
  });
}

/** SCR-411 Kierowcy. `?scenario=empty` → E «Brak kierowców». */
const fetchDrivers = (): Promise<FleetDriver[]> =>
  !fixturesEnabled()
    ? http<FleetDriver[]>(`${LOGISTICS}/drivers`)
    : fixtureResponse(() => (isScenario('empty') ? [] : driversFixtures.all()));

export function useFleetDriversQuery() {
  const tenant = useTenantId();
  return useQuery<FleetDriver[]>({ queryKey: opsKeys.drivers(tenant), queryFn: fetchDrivers });
}

export const DRIVER_POLL_INTERVAL_MS = 2_000;
export const DRIVER_POLL_TIMEOUT_MS = 30_000;

/**
 * "Dodaj kierowcę" (WS-6 §5.7): the account is created in `users`, the driver profile reaches `logistic` by an event a
 * moment later. Reads the drivers list every `intervalMs` until one with this e-mail appears (answers it) or
 * `timeoutMs` passes (answers null: "the invitation was sent, the driver appears shortly").
 */
export function useWaitForDriver() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return React.useCallback(
    async (
      email: string,
      { intervalMs = DRIVER_POLL_INTERVAL_MS, timeoutMs = DRIVER_POLL_TIMEOUT_MS }: { intervalMs?: number; timeoutMs?: number } = {}
    ): Promise<FleetDriver | null> => {
      const wanted = email.trim().toLowerCase();
      const deadline = Date.now() + timeoutMs;
      for (;;) {
        const rows = await queryClient.fetchQuery({ queryKey: opsKeys.drivers(tenant), queryFn: fetchDrivers, staleTime: 0 });
        const found = rows.find(d => d.email.toLowerCase() === wanted);
        if (found) return found;
        if (Date.now() + intervalMs > deadline) return null;
        await new Promise(resolve => window.setTimeout(resolve, intervalMs));
      }
    },
    [queryClient, tenant]
  );
}

/** DLG-408 Zaproś kierowcę: creates the DRIVER account invitation (Keycloak); 409 EMAIL_TAKEN. */
export function useInviteDriverMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: (input: DriverInviteInput) =>
      !fixturesEnabled()
        ? http<FleetDriver>(`${LOGISTICS}/drivers/invitations`, { method: 'POST', body: input })
        : fixtureResponse((): FleetDriver => {
        const email = input.email.trim().toLowerCase();
        if (driversFixtures.find(d => d.email.toLowerCase() === email))
          throw new ApiError({ status: 409, code: 'EMAIL_TAKEN', detail: email });
        const driver: FleetDriver = {
          id: `drv-${email.split('@')[0]!.replace(/[^a-z0-9]/g, '')}`,
          name: input.name.trim(),
          phone: input.phone.trim(),
          email,
          depot: input.depot,
          status: 'INVITED',
          nextTripId: null,
          categories: [],
        };
        driversFixtures.set([...driversFixtures.all(), driver]);
        return driver;
      }),
    onSuccess: invalidate,
  });
}

/** SCR-412 with the number of vehicles per depot. */
export function useDepotsQuery() {
  const tenant = useTenantId();
  return useQuery<(Depot & { vehicles: number })[]>({
    queryKey: opsKeys.depots(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<(Depot & { vehicles: number })[]>(`${LOGISTICS}/depots`)
        : fixtureResponse(() => {
        const vehicles = vehiclesFixtures.all();
        return depotsFixtures
          .all()
          .map(d => ({ ...d, vehicles: vehicles.filter(v => v.depot === d.code).length }));
      }),
  });
}

/** Fixture geocoder: known cities, else the middle of Poland. */
const CITY_COORDS: Record<string, [number, number]> = {
  szczecin: [53.4285, 14.5528],
  warszawa: [52.2297, 21.0122],
  poznań: [52.4064, 16.9252],
  kraków: [50.0647, 19.945],
  gdańsk: [54.352, 18.6466],
  łódź: [51.7592, 19.456],
  wrocław: [51.1079, 17.0385],
  katowice: [50.2649, 19.0238],
};

function parseCoordinates(input: DepotInput): [number, number] {
  const match = /^\s*(-?\d+(?:[.,]\d+)?)\s*[,;]\s*(-?\d+(?:[.,]\d+)?)\s*$/.exec(input.coordinates);
  if (match) return [Number(match[1]!.replace(',', '.')), Number(match[2]!.replace(',', '.'))];
  if (input.coordinates.trim()) throw new ApiError({ status: 422, code: 'INVALID_COORDINATES', detail: input.coordinates });
  const city = Object.keys(CITY_COORDS).find(c => input.address.toLowerCase().includes(c));
  return city ? CITY_COORDS[city]! : [52.0693, 19.4803];
}

/** DLG-409 Zapisz bazę: 409 DEPOT_CODE_TAKEN, 422 INVALID_COORDINATES. */
export function useSaveDepotMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: (input: DepotInput) =>
      !fixturesEnabled()
        ? http<Depot>(input.code ? `${LOGISTICS}/depots/${enc(input.code)}` : `${LOGISTICS}/depots`, {
            method: input.code ? 'PUT' : 'POST',
            body: input,
          })
        : fixtureResponse((): Depot => {
        const name = input.name.trim();
        const code = (name.split('·')[0] ?? name).trim().toUpperCase().replace(/\s+/g, '');
        const clash = depotsFixtures.find(d => d.code === code && d.code !== input.code);
        if (clash) throw new ApiError({ status: 409, code: 'DEPOT_CODE_TAKEN', detail: code });
        const [lat, lng] = parseCoordinates(input);
        const depot: Depot = { code, name, address: input.address.trim(), lat, lng };
        if (input.code) depotsFixtures.set(depotsFixtures.all().map(d => (d.code === input.code ? depot : d)));
        else depotsFixtures.set([...depotsFixtures.all(), depot]);
        return depot;
      }),
    onSuccess: invalidate,
  });
}

// ------------------------------------------------------------------------------------------- docks

/** SCR-413 Doki i sloty (D+1). */
export function useDockBoardQuery() {
  const tenant = useTenantId();
  return useQuery<DockBoard>({
    queryKey: opsKeys.docks(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<DockBoard>(`${LOGISTICS}/dock-board`)
        : fixtureResponse(() => ({
        date: OPS_TODAY,
        deadline: '18:00',
        docks: DOCK_DOCKS,
        slots: dockSlotFixtures.all(),
        confirmations: dockConfirmationFixtures.all(),
      })),
  });
}

/**
 * SCR-413.02 Przypomnij sprzedawcy: reminds every warehouse with a slot still PROPOSED. Slots the seller moved to an
 * infeasible window come back in `infeasible` (422 DOCK_SLOT_INFEASIBLE per slot, vault 85).
 */
export function useRemindDockSlotsMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: () =>
      !fixturesEnabled()
        ? http<DockReminderResult>(`${LOGISTICS}/dock-board/remind`, { method: 'POST' })
        : fixtureResponse((): DockReminderResult => {
        const now = new Date().toISOString();
        const pending = dockConfirmationFixtures.all().filter(c => c.status === 'PROPOSED');
        const infeasible = pending.filter(c => c.infeasible).map(c => c.tripId);
        dockConfirmationFixtures.set(
          dockConfirmationFixtures
            .all()
            .map(c => (c.status === 'PROPOSED' && !c.infeasible ? { ...c, remindedAt: now } : c))
        );
        return { sent: pending.length - infeasible.length, infeasible };
      }),
    onSuccess: invalidate,
  });
}

// ------------------------------------------------------------------------------------------- transfers

export interface TransfersOverview {
  transfers: PoolTransfer[];
  /** Revenue from inserted transfers this month (zł). */
  revenue: number;
  nextRun: { number: number; time: string };
}

/** SCR-414 Przesunięcia w puli (flow 45 §backhauls). */
export function usePoolTransfersQuery() {
  const tenant = useTenantId();
  return useQuery<TransfersOverview>({
    queryKey: opsKeys.transfers(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<TransfersOverview>(`${LOGISTICS}/pool/transfers`)
        : fixtureResponse(() => {
        const transfers = transferFixtures.all();
        const inserted = transfers.filter(t => t.status === 'INSERTED');
        return {
          transfers,
          revenue: TRANSFER_REVENUE_BASE + inserted.reduce((sum, t) => sum + (t.price ?? 0), 0),
          nextRun: { number: 1190, time: PLANNING_SETTINGS.runTime },
        };
      }),
  });
}

// ------------------------------------------------------------------------------------------- at risk

/** SCR-415: MEDIUM / HIGH delivery risk. `?scenario=empty` → E. */
export function useAtRiskQuery() {
  const tenant = useTenantId();
  return useQuery<AtRiskShipment[]>({
    queryKey: opsKeys.atRisk(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<AtRiskShipment[]>(`${LOGISTICS}/shipments/at-risk`)
        : fixtureResponse(() =>
        isScenario('empty') ? [] : atRiskFixtures.all().sort((a, b) => a.slackMin - b.slackMin)
      ),
  });
}

const hhmm = (iso: string) => iso.slice(11, 16);
const toMin = (t: string) => Number(t.slice(0, 2)) * 60 + Number(t.slice(3, 5));

/**
 * DLG-410 Wykonaj: NOTIFY keeps the shipment on the list (buyer informed), SHIFT_WINDOW moves the window and
 * recomputes slack (the risk drops off the list), REPLAN sends the shipment back to the pool for `replanDate`.
 */
export function useAtRiskActionMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: ({ id, action, message }: AtRiskActionInput) =>
      !fixturesEnabled()
        ? http<{ action: AtRiskActionInput['action']; shipment: AtRiskShipment }>(
            `${LOGISTICS}/shipments/${enc(id)}/at-risk-actions`,
            { method: 'POST', body: { id, action, message } }
          )
        : fixtureResponse(() => {
        const item = atRiskFixtures.find(s => s.id === id);
        if (!item) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: id });
        if (action === 'NOTIFY') {
          atRiskFixtures.update(s => s.id === id, s => ({ ...s, notifiedAt: new Date().toISOString() }));
          return { action, shipment: item };
        }
        atRiskFixtures.set(atRiskFixtures.all().filter(s => s.id !== id));
        if (action === 'SHIFT_WINDOW') {
          const shift = toMin(item.proposedWindow.to) - toMin(hhmm(item.windowTo));
          const date = item.windowFrom.slice(0, 10);
          awaitingPoolFixtures.update(
            s => s.number === item.number,
            s => ({
              ...s,
              windowFrom: `${date}T${item.proposedWindow.from}:00+01:00`,
              windowTo: `${date}T${item.proposedWindow.to}:00+01:00`,
              risk: item.slackMin + shift > 30 ? 'LOW' : 'MEDIUM',
            })
          );
        } else {
          awaitingPoolFixtures.update(
            s => s.number === item.number,
            s => ({ ...s, poolDate: item.replanDate, risk: 'LOW' })
          );
        }
        return { action, shipment: item };
      }),
    onSuccess: invalidate,
  });
}

// ------------------------------------------------------------------------------------------- documents

const docNumber = (prefix: string, tripId: string, suffix?: string) =>
  `${prefix}/2026/11/${suffix ?? tripId.replace(/\D/g, '').padStart(4, '0')}`;

/** Documents generated for a trip (flow 48: CMR + load plan on approval, WZ at pick-up, packing list + PoD at delivery). */
export function tripDocuments(trip: Trip): TransportDocument[] {
  if (trip.status === 'DRAFT' || trip.status === 'CANCELLED') return [];
  const issued = `${trip.date}T07:00:00+01:00`;
  const prev = new Date(`${trip.date}T18:05:00+01:00`);
  prev.setDate(prev.getDate() - 1);
  const approvedAt = prev.toISOString();
  const started = trip.status !== 'APPROVED';
  const docs: TransportDocument[] = [
    {
      id: `${trip.id}-cmr`,
      number: docNumber('CMR', trip.id),
      kind: 'CMR',
      tripId: trip.id,
      tripDate: trip.date,
      stop: null,
      stopName: null,
      createdAt: approvedAt,
      status: trip.status === 'COMPLETED' ? 'SIGNED' : 'ISSUED',
    },
    {
      id: `${trip.id}-plz`,
      number: docNumber('PLZ', trip.id),
      kind: 'LOAD_PLAN',
      tripId: trip.id,
      tripDate: trip.date,
      stop: 1,
      stopName: trip.stops[0]?.place?.split(' · ')[0] ?? trip.depot,
      createdAt: approvedAt,
      status: started ? 'DONE' : 'ISSUED',
    },
  ];
  trip.stops.forEach(s => {
    const number = s.company.replace(/[^A-Za-z]/g, '').slice(0, 3).toUpperCase();
    if (s.kind === 'PICKUP' && s.status !== 'PENDING') {
      docs.push({
        id: `${trip.id}-wz-${s.seq}`,
        number: `WZ/${number}/2026/11/${String(300 + s.seq).padStart(4, '0')}`,
        kind: 'WZ',
        tripId: trip.id,
        tripDate: trip.date,
        stop: s.seq,
        stopName: s.company,
        createdAt: `${trip.date}T${s.actual ?? s.eta}:00+01:00`,
        status: 'APPROVED',
      });
    }
    if (s.kind === 'DELIVERY' && started) {
      docs.push({
        id: `${trip.id}-lp-${s.seq}`,
        number: docNumber('LP', trip.id, `${trip.id.replace(/\D/g, '')}${s.seq}`.padStart(4, '0')),
        kind: 'PACKING_LIST',
        tripId: trip.id,
        tripDate: trip.date,
        stop: s.seq,
        stopName: s.company,
        createdAt: issued,
        status: s.status === 'DELIVERED' ? 'DELIVERED' : 'ISSUED',
      });
    }
    if (s.kind === 'DELIVERY' && s.pod) {
      docs.push({
        id: `${trip.id}-pod-${s.seq}`,
        number: docNumber('POD', trip.id, `${trip.id.replace(/\D/g, '')}${s.seq}`.padStart(4, '0')),
        kind: 'POD',
        tripId: trip.id,
        tripDate: trip.date,
        stop: s.seq,
        stopName: s.company,
        createdAt: s.pod.at,
        status: 'SIGNED',
      });
    }
  });
  return docs;
}

/** SCR-416 Dokumenty przewozowe for one trip, or every trip when `tripId` is empty. */
export function useTransportDocumentsQuery(tripId: string) {
  const tenant = useTenantId();
  return useQuery<TransportDocument[]>({
    queryKey: opsKeys.documents(tenant, tripId),
    queryFn: () =>
      !fixturesEnabled()
        ? http<TransportDocument[]>(`${LOGISTICS}/documents`, { query: { tripId } })
        : fixtureResponse(() => {
        if (isScenario('empty')) return [];
        const trips = tripFixtures.all().filter(t => !tripId || t.id === tripId);
        return trips
          .sort((a, b) => b.date.localeCompare(a.date) || a.id.localeCompare(b.id))
          .flatMap(tripDocuments);
      }),
  });
}

// ------------------------------------------------------------------------------------------- settings

/**
 * SCR-418 (read only; changes need a configuration deployment). Platform only: the answer carries the platform
 * tariff margin and the backend refuses a partner with 403, so the query waits for the scope and stays off for a partner.
 */
export function usePlanningSettingsQuery() {
  const tenant = useTenantId();
  const scope = useCarrierScope();
  return useQuery<PlanningSettings>({
    queryKey: opsKeys.settings(tenant),
    enabled: scope.data?.kind === 'PLATFORM',
    queryFn: () =>
      !fixturesEnabled()
        ? http<PlanningSettings>(`${LOGISTICS}/planning/settings`)
        : fixtureResponse(() => PLANNING_SETTINGS),
  });
}

/** SCR-418 Stawki załogi (EU 561 remedies). Fixture: the in-session store seeded with the config defaults. */
export function useCrewRatesQuery() {
  const tenant = useTenantId();
  return useQuery<CrewRates>({
    queryKey: opsKeys.crewRates(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<CrewRates>(`${LOGISTICS}/planning/settings/crew-rates`)
        : fixtureResponse(() => crewRatesFixtures.all()[0] ?? DEFAULT_CREW_RATES),
  });
}

/** SCR-418 Zapisz stawki załogi: affects the next planning runs. Errors are ProblemDetail (400 VALIDATION / 422). */
export function useSaveCrewRatesMutation() {
  const invalidate = useInvalidateOps();
  return useMutation({
    mutationFn: (input: CrewRatesInput) =>
      !fixturesEnabled()
        ? http<CrewRates>(`${LOGISTICS}/planning/settings/crew-rates`, { method: 'PUT', body: input })
        : fixtureResponse(() => {
            const saved: CrewRates = {
              overnightAllowance: input.overnightAllowance,
              secondDriverPerHour: input.secondDriverPerHour,
              overtimeFactor: input.overtimeFactor,
              updatedAt: new Date().toISOString(),
            };
            crewRatesFixtures.set([saved]);
            return saved;
          }),
    onSuccess: invalidate,
  });
}
