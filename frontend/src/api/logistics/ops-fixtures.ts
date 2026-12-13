/**
 * Demo data for the logistics operation screens (Figma page 04 Logistyka: SCR-401, 404, 407–418).
 * TODO(api): the logistic service has no endpoints for these yet — fixtures only.
 */
import { createFixtureCollection } from '@/api/fixture-store';

import type {
  AtRiskShipment,
  CrewRates,
  Depot,
  DockBoardSlot,
  DockConfirmation,
  FleetDriver,
  FleetVehicle,
  LiveVehicle,
  LogisticsReport,
  PlanningSettings,
  PoolListShipment,
  PoolTransfer,
  VehicleTripRow,
  VehicleTypeSpec,
} from './ops-types';

export const OPS_TODAY = '2026-11-21';

export const plateId = (plate: string) => plate.toLowerCase().replace(/\s+/g, '-');

// ------------------------------------------------------------------------------------------- fleet catalogue

export const INITIAL_VEHICLE_TYPES: VehicleTypeSpec[] = [
  { code: 'VAN_3_5T', label: 'VAN 3,5 t', payloadKg: 1100, pallets: 8, ldm: 4.2, profile: 'car', ratePerKm: 2.1, ratePerHour: 55, co2PerKm: 0.24, sealRequired: false },
  { code: 'TRUCK_12T', label: 'TRUCK 12 t', payloadKg: 6000, pallets: 15, ldm: 7.2, profile: 'truck', ratePerKm: 3.1, ratePerHour: 70, co2PerKm: 0.52, sealRequired: true },
  { code: 'SEMI_13_6', label: 'SEMI 13,6 m', payloadKg: 24000, pallets: 33, ldm: 13.6, profile: 'truck', ratePerKm: 4.2, ratePerHour: 85, co2PerKm: 0.78, sealRequired: true },
  { code: 'CONTAINER_40HC', label: 'CONTAINER 40HC', payloadKg: 26500, pallets: 24, ldm: 12, profile: 'truck', ratePerKm: 4.6, ratePerHour: 90, co2PerKm: 0.82, sealRequired: true, optional: true },
];

const vehicle = (
  plate: string,
  typeCode: FleetVehicle['typeCode'],
  description: string,
  depot: string,
  status: FleetVehicle['status'],
  nextTrip: FleetVehicle['nextTrip'],
  serviceUntil: string | null = null
): FleetVehicle => ({ id: plateId(plate), plate, typeCode, description, depot, status, nextTrip, serviceUntil });

export const INITIAL_VEHICLES: FleetVehicle[] = [
  vehicle('ZS 4521K', 'SEMI_13_6', 'ciągnik + naczepa', 'SZC1', 'AVAILABLE', { id: 'TR-0415', date: '2026-11-21' }),
  vehicle('WGM 2210P', 'TRUCK_12T', 'solówka 12 t', 'WAW1', 'AVAILABLE', { id: 'TR-0418', date: '2026-11-22' }),
  vehicle('WPI 4410K', 'VAN_3_5T', 'bus 3,5 t', 'WAW1', 'ON_ROUTE', { id: 'TR-0416', date: OPS_TODAY }),
  vehicle('WX 7731C', 'TRUCK_12T', 'solówka 12 t', 'WAW1', 'SERVICE', null, '2026-11-24'),
  vehicle('KR 9902A', 'SEMI_13_6', 'ciągnik + naczepa', 'SZC1', 'AVAILABLE', null),
  vehicle('WGM 5520K', 'SEMI_13_6', 'ciągnik + naczepa', 'WAW1', 'AVAILABLE', { id: 'TR-0410', date: '2026-11-20' }),
  vehicle('PO 7731C', 'VAN_3_5T', 'bus 3,5 t', 'POZ1', 'ON_ROUTE', { id: 'TR-0417', date: OPS_TODAY }),
];

/** Month stats + last trips per vehicle (SCR-409); vehicles without history show zeros. */
export const VEHICLE_HISTORY: Record<
  string,
  { tripsMonth: number; tripsWeek: number; kmMonth: number; fill: number; trips: VehicleTripRow[] }
> = {
  'zs-4521k': {
    tripsMonth: 14,
    tripsWeek: 2,
    kmMonth: 8412,
    fill: 0.81,
    trips: [
      { id: 'TR-0412', date: '2026-11-20', route: 'SZC1 → Łódź → Warszawa → Grodzisk', km: 618, fill: 0.76 },
      { id: 'TR-0409', date: '2026-11-18', route: 'WAW1 → SZC1 (powrót)', km: 566, fill: 0.64 },
      { id: 'TR-0401', date: '2026-11-17', route: 'SZC1 → Poznań → Warszawa', km: 604, fill: 0.88 },
    ],
  },
  'wgm-2210p': {
    tripsMonth: 11,
    tripsWeek: 3,
    kmMonth: 5120,
    fill: 0.72,
    trips: [
      { id: 'TR-0411', date: '2026-11-19', route: 'WAW1 → Łódź → Piotrków', km: 312, fill: 0.69 },
      { id: 'TR-0405', date: '2026-11-18', route: 'WAW1 → Radom → Kielce', km: 298, fill: 0.74 },
    ],
  },
  'wpi-4410k': {
    tripsMonth: 17,
    tripsWeek: 4,
    kmMonth: 3880,
    fill: 0.67,
    trips: [{ id: 'TR-0410', date: '2026-11-20', route: 'WAW1 → Grodzisk → Pruszków', km: 142, fill: 0.58 }],
  },
};

export const INITIAL_DRIVERS: FleetDriver[] = [
  { id: 'drv-mazur', name: 'Tomasz Mazur', phone: '+48 601 455 210', email: 't.mazur@nexlify.pl', depot: 'SZC1', status: 'ACTIVE', nextTripId: 'TR-0415', categories: ['CE'] },
  { id: 'drv-krawczyk', name: 'Adam Krawczyk', phone: '+48 602 118 744', email: 'a.krawczyk@nexlify.pl', depot: 'WAW1', status: 'ACTIVE', nextTripId: 'TR-0418', categories: ['CE'] },
  { id: 'drv-wojcik', name: 'Piotr Wójcik', phone: '+48 605 330 912', email: 'p.wojcik@nexlify.pl', depot: 'WAW1', status: 'ON_ROUTE', nextTripId: 'TR-0416', categories: ['CE'] },
  { id: 'drv-kaczmarek', name: 'Marcin Kaczmarek', phone: '+48 698 004 221', email: 'm.kaczmarek@nexlify.pl', depot: 'POZ1', status: 'INVITED', nextTripId: null, categories: ['CE'] },
];

export const INITIAL_DEPOTS: Depot[] = [
  { code: 'SZC1', name: 'SZC1 · Szczecin', address: 'ul. Gdańska 14, 70-660 Szczecin', lat: 53.4129, lng: 14.5869 },
  { code: 'WAW1', name: 'WAW1 · Warszawa', address: 'ul. Annopol 4, 03-236 Warszawa', lat: 52.3069, lng: 21.0333 },
  { code: 'POZ1', name: 'POZ1 · Poznań', address: 'ul. Głogowska 218, 60-104 Poznań', lat: 52.3842, lng: 16.8754 },
];

// ------------------------------------------------------------------------------------------- pool

const win = (date: string, from: number, to: number) => ({
  windowFrom: `${date}T${String(from).padStart(2, '0')}:00:00+01:00`,
  windowTo: `${date}T${String(to).padStart(2, '0')}:00:00+01:00`,
});

/** Shipments waiting for goods (AWAITING_READINESS) — not in the planner pool yet. */
export const AWAITING_POOL: PoolListShipment[] = [
  {
    id: 'dst-0096',
    number: 'DST/2026/11/0096',
    sender: 'Folmax sp. z o.o.',
    receiver: 'Hurtownia Bracia Nowak',
    poolDate: OPS_TODAY,
    ...win(OPS_TODAY, 12, 16),
    hu: 1,
    weightKg: 180,
    status: 'AWAITING_READINESS',
    risk: 'HIGH',
    units: [],
    kind: 'ORDER',
  },
  {
    id: 'dst-0098',
    number: 'DST/2026/11/0098',
    sender: 'Elektro-Hurt Kraków',
    receiver: 'Max-Bud sp. z o.o.',
    poolDate: OPS_TODAY,
    ...win(OPS_TODAY, 10, 14),
    hu: 2,
    weightKg: 740,
    status: 'AWAITING_READINESS',
    risk: 'LOW',
    units: [],
    kind: 'ORDER',
  },
];

/** Delivery risk per shipment number (ETA engine, 82 SCR-415); others are LOW. */
export const POOL_RISK: Record<string, PoolListShipment['risk']> = {
  'DST/2026/11/0094': 'MEDIUM',
  'DST/2026/11/0096': 'HIGH',
  'DST/2026/11/0097': 'MEDIUM',
};

// ------------------------------------------------------------------------------------------- reports

const runRow = (number: number, date: string, trips: number, shipments: number, cost: number, savings: number) => ({
  id: String(number),
  number,
  date,
  trips,
  shipments,
  cost,
  savings,
});

export const REPORTS: LogisticsReport[] = [
  {
    month: '2026-11',
    to: '2026-11-20',
    savings: 48210,
    savingsShare: 0.32,
    runs: 14,
    trips: 61,
    savedKm: 9840,
    savedKmShare: 0.27,
    fill: 0.76,
    fillDeltaPp: 5,
    ldmFill: 0.68,
    otif: 0.964,
    otifDeltaPp: 1.2,
    costSeries: [
      { month: '2026-06', plan: 54000, solo: 78000 },
      { month: '2026-07', plan: 60000, solo: 86500 },
      { month: '2026-08', plan: 63000, solo: 91200 },
      { month: '2026-09', plan: 81000, solo: 118600 },
      { month: '2026-10', plan: 72000, solo: 104900 },
      { month: '2026-11', plan: 90000, solo: 138200 },
    ],
    emptySeries: [
      { month: '2026-06', current: 22, previous: 31 },
      { month: '2026-07', current: 20, previous: 30 },
      { month: '2026-08', current: 19, previous: 32 },
      { month: '2026-09', current: 17, previous: 29 },
      { month: '2026-10', current: 15, previous: 28 },
      { month: '2026-11', current: 14, previous: 27 },
    ],
    runsList: [
      runRow(1188, '2026-11-20', 4, 25, 9860, 5080),
      runRow(1187, '2026-11-19', 4, 31, 10420, 4960),
      runRow(1185, '2026-11-18', 5, 33, 12110, 5340),
      runRow(1183, '2026-11-17', 3, 19, 7040, 2980),
    ],
  },
  {
    month: '2026-10',
    to: '2026-10-31',
    savings: 44870,
    savingsShare: 0.31,
    runs: 22,
    trips: 94,
    savedKm: 14210,
    savedKmShare: 0.26,
    fill: 0.71,
    fillDeltaPp: 3,
    ldmFill: 0.64,
    otif: 0.952,
    otifDeltaPp: 0.6,
    costSeries: [
      { month: '2026-05', plan: 48000, solo: 70100 },
      { month: '2026-06', plan: 54000, solo: 78000 },
      { month: '2026-07', plan: 60000, solo: 86500 },
      { month: '2026-08', plan: 63000, solo: 91200 },
      { month: '2026-09', plan: 81000, solo: 118600 },
      { month: '2026-10', plan: 72000, solo: 104900 },
    ],
    emptySeries: [
      { month: '2026-05', current: 24, previous: 33 },
      { month: '2026-06', current: 22, previous: 31 },
      { month: '2026-07', current: 20, previous: 30 },
      { month: '2026-08', current: 19, previous: 32 },
      { month: '2026-09', current: 17, previous: 29 },
      { month: '2026-10', current: 15, previous: 28 },
    ],
    runsList: [
      runRow(1171, '2026-10-31', 5, 34, 12480, 5610),
      runRow(1170, '2026-10-30', 4, 28, 10020, 4380),
      runRow(1168, '2026-10-29', 4, 26, 9710, 4120),
    ],
  },
  {
    // Before the first completed trips: E state (82 SCR-401 E).
    month: '2026-09',
    to: null,
    savings: null,
    savingsShare: null,
    runs: 0,
    trips: 0,
    savedKm: null,
    savedKmShare: null,
    fill: null,
    fillDeltaPp: null,
    ldmFill: null,
    otif: null,
    otifDeltaPp: null,
    costSeries: [],
    emptySeries: [],
    runsList: [],
  },
];

// ------------------------------------------------------------------------------------------- live map

/** Live trips on 21.11 (Figma SCR-407). Offsets from "now" are applied at query time. */
export const LIVE_SEED: (Omit<LiveVehicle, 'lastSignalAt'> & { signalAgeS: number })[] = [
  { tripId: 'TR-0415', plate: 'ZS 4521K', route: 1, lat: 52.2297, lng: 19.95, stop: 3, stops: 4, eta: '12:40', delayMin: 0, signalAgeS: 6, km: 402 },
  { tripId: 'TR-0416', plate: 'WPI 4410K', route: 2, lat: 52.1934, lng: 20.9123, stop: 2, stops: 7, eta: '11:55', delayMin: 18, signalAgeS: 4, km: 37 },
  { tripId: 'TR-0417', plate: 'PO 7731C', route: 3, lat: 52.4064, lng: 16.9252, stop: 1, stops: 5, eta: '12:10', delayMin: 0, signalAgeS: 7 * 60, km: 12 },
  { tripId: 'TR-0411', plate: 'WZ 3307M', route: 4, lat: 50.282, lng: 18.85, stop: 4, stops: 5, eta: '13:05', delayMin: 0, signalAgeS: 9, km: 93 },
];

// ------------------------------------------------------------------------------------------- docks

const at = (hhmm: string, date = '2026-11-21') => `${date}T${hhmm}:00+01:00`;

export const DOCK_DOCKS = ['Rampa 1', 'Rampa 2', 'Rampa 3', 'Rampa 4'];

export const INITIAL_DOCK_SLOTS: DockBoardSlot[] = [
  { id: 's1', dock: 'Rampa 1', start: at('06:00'), end: at('08:00'), ref: 'WZ/0188', status: 'LOADED' },
  { id: 's2', dock: 'Rampa 1', start: at('08:30'), end: at('10:00'), ref: 'DST/0087', status: 'IN_LOADING' },
  { id: 's3', dock: 'Rampa 1', start: at('11:00'), end: at('13:00'), ref: 'DST/0091', status: 'CONFIRMED' },
  { id: 's4', dock: 'Rampa 2', start: at('07:00'), end: at('08:30'), ref: 'DST/0079', status: 'SHORT_LOADED' },
  { id: 's5', dock: 'Rampa 2', start: at('09:00'), end: at('11:00'), ref: 'DST/0093', status: 'PROPOSED' },
  { id: 's6', dock: 'Rampa 2', start: at('13:00'), end: at('14:30'), ref: 'PZ/0031', status: 'CONFIRMED' },
  { id: 's7', dock: 'Rampa 3', start: at('06:30'), end: at('07:30'), ref: null, status: 'CANCELLED' },
  { id: 's8', dock: 'Rampa 3', start: at('10:00'), end: at('13:00'), ref: 'DST/0095', status: 'CONFIRMED' },
  { id: 's9', dock: 'Rampa 4', start: at('08:00'), end: at('10:00'), ref: 'PZ/0033', status: 'IN_LOADING' },
  { id: 's10', dock: 'Rampa 4', start: at('14:00'), end: at('16:00'), ref: 'DST/0101', status: 'PROPOSED' },
];

export const INITIAL_DOCK_CONFIRMATIONS: DockConfirmation[] = [
  { id: 'c1', warehouse: 'SZC1 · ChemPol S.A.', dock: 'Rampa 1', start: at('07:00'), end: at('07:45'), tripId: 'TR-0415', status: 'CONFIRMED' },
  { id: 'c2', warehouse: 'WAW1 · PakSerwis sp. z o.o.', dock: 'Rampa 2', start: at('09:30'), end: at('10:00'), tripId: 'TR-0416', status: 'PROPOSED', remindedAt: null },
  { id: 'c3', warehouse: 'POZ1 · Folmax sp. z o.o.', dock: 'Rampa 1', start: at('08:00'), end: at('08:30'), tripId: 'TR-0417', status: 'PROPOSED', infeasible: true, remindedAt: null },
];

// ------------------------------------------------------------------------------------------- transfers

export const INITIAL_POOL_TRANSFERS: PoolTransfer[] = [
  { id: 'mm-0019', number: 'MM/2026/11/0019', from: 'SZC1', to: 'WAW1', pallets: 1, weightKg: 612, ldm: 0.4, dueDate: '2026-11-25', status: 'INSERTED', tripId: 'TR-0412', stopFrom: 1, stopTo: 3, price: 150, insertedAt: '2026-11-21T09:12:00+01:00' },
  { id: 'mm-0017', number: 'MM/2026/11/0017', from: 'SZC1', to: 'WAW1', pallets: 1, weightKg: 576, ldm: 0.4, dueDate: '2026-11-25', status: 'IN_POOL', tripId: 'TR-0415', price: 218.9 },
  { id: 'mm-0021', number: 'MM/2026/11/0021', from: 'WAW1', to: 'KRK1', pallets: 2, weightKg: 1140, ldm: 0.8, dueDate: '2026-11-23', status: 'NOT_INSERTABLE', tripId: null, price: null },
];

/** Transfer revenue already booked this month before the listed rows (zł). */
export const TRANSFER_REVENUE_BASE = 368.9;

// ------------------------------------------------------------------------------------------- at risk

export const INITIAL_AT_RISK: AtRiskShipment[] = [
  {
    id: 'dst-0096',
    number: 'DST/2026/11/0096',
    receiver: 'Hurtownia Bracia Nowak',
    sender: 'Folmax sp. z o.o.',
    ...win(OPS_TODAY, 12, 16),
    slackMin: -25,
    risk: 'HIGH',
    cause: 'towar u Folmax sp. z o.o. nie gotowy',
    tripId: 'TR-0417',
    proposedWindow: { from: '16:00', to: '18:00' },
    replanDate: '2026-11-22',
  },
  {
    id: 'dst-0094',
    number: 'DST/2026/11/0094',
    receiver: 'Max-Bud sp. z o.o.',
    sender: 'ChemPol S.A.',
    ...win(OPS_TODAY, 14, 16),
    slackMin: 12,
    risk: 'MEDIUM',
    cause: 'korek A2 (+18 min)',
    tripId: 'TR-0415',
    proposedWindow: { from: '15:00', to: '17:00' },
    replanDate: '2026-11-22',
  },
];

// ------------------------------------------------------------------------------------------- settings

export const PLANNING_SETTINGS: PlanningSettings = {
  runTime: '15:00',
  cutOff: '14:00',
  margin: 0.12,
  dShare: 0.5,
  forecastFill: 0.72,
  timeLimitS: 60,
};

/** Crew-rate defaults from the logistic service configuration (`updatedAt: null` = never changed). */
export const DEFAULT_CREW_RATES: CrewRates = {
  overnightAllowance: 180,
  secondDriverPerHour: 45,
  overtimeFactor: 1.5,
  updatedAt: null,
};

// ------------------------------------------------------------------------------------------- stores

export const vehicleTypesFixtures = createFixtureCollection<VehicleTypeSpec>(() => INITIAL_VEHICLE_TYPES);
export const vehiclesFixtures = createFixtureCollection<FleetVehicle>(() => INITIAL_VEHICLES);
export const driversFixtures = createFixtureCollection<FleetDriver>(() => INITIAL_DRIVERS);
export const depotsFixtures = createFixtureCollection<Depot>(() => INITIAL_DEPOTS);
export const awaitingPoolFixtures = createFixtureCollection<PoolListShipment>(() => AWAITING_POOL);
export const dockSlotFixtures = createFixtureCollection<DockBoardSlot>(() => INITIAL_DOCK_SLOTS);
export const dockConfirmationFixtures = createFixtureCollection<DockConfirmation>(() => INITIAL_DOCK_CONFIRMATIONS);
export const transferFixtures = createFixtureCollection<PoolTransfer>(() => INITIAL_POOL_TRANSFERS);
export const atRiskFixtures = createFixtureCollection<AtRiskShipment>(() => INITIAL_AT_RISK);
/** Single-row store so the PUT fixture persists in-session (and `resetAllFixtures` restores the defaults). */
export const crewRatesFixtures = createFixtureCollection<CrewRates>(() => [DEFAULT_CREW_RATES]);
