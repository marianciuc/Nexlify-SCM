/**
 * Planner fixtures (Figma page 04 Logistyka demo set: ChemPol S.A., Hurtownia Bracia Nowak, DST/2026/11/0087,
 * TR-0412, ZAM/2026/11/0142). Runs are created by "Uruchom planowanie"; history #1185–#1187 and the trips they
 * produced (TR-0408…TR-0411) are seeded so the pool → run → approve → kursy story is clickable (PF-01).
 */
import { onFixtureEvents } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';

import type {
  DriverOption,
  FleetVehicleOption,
  PlanningParams,
  PlanningRun,
  PlanPallet,
  PlanStop,
  PlanTrip,
  PlanVehicleType,
  PoolShipment,
  StopShipment,
  Trip,
  TripStop,
} from './planning-types';

export const PLANNING_DEFAULT_DATE = '2026-11-20';

export const DEFAULT_PLANNING_PARAMS: PlanningParams = {
  timeLimitS: 60,
  depot: 'SZC1+WAW1+POZ1',
  vehicleTypes: ['SEMI', 'TRUCK', 'VAN'],
  includeBackhauls: true,
};

export const PLANNING_DEPOTS = [
  { id: 'SZC1+WAW1+POZ1', label: 'SZC1 · Szczecin + WAW1 · Warszawa + POZ1 · Poznań' },
  { id: 'SZC1', label: 'SZC1 · Szczecin' },
  { id: 'WAW1', label: 'WAW1 · Warszawa' },
  { id: 'POZ1', label: 'POZ1 · Poznań' },
];

export const PLANNING_TIME_LIMITS = [10, 30, 60, 120];

export const VEHICLE_CAPACITY: Record<
  PlanVehicleType,
  { weightKg: number; ldm: number; pallets: number }
> = {
  SEMI: { weightKg: 24000, ldm: 13.6, pallets: 33 },
  TRUCK: { weightKg: 12000, ldm: 7.2, pallets: 16 },
  VAN: { weightKg: 1200, ldm: 2.4, pallets: 6 },
};

export const PLANNING_FLEET: FleetVehicleOption[] = [
  { plate: 'ZS 4521K', type: 'SEMI', description: 'ciągnik + naczepa' },
  { plate: 'KR 9902A', type: 'SEMI', description: 'ciągnik + naczepa' },
  { plate: 'WGM 5520K', type: 'SEMI', description: 'ciągnik + naczepa' },
  { plate: 'WGM 2210P', type: 'TRUCK', description: 'solówka 12 t' },
  { plate: 'GD 1180T', type: 'TRUCK', description: 'solówka 12 t' },
  { plate: 'WZ 3307M', type: 'TRUCK', description: 'solówka 12 t' },
  { plate: 'PO 7731C', type: 'VAN', description: 'bus 3,5 t' },
  { plate: 'WPI 4410K', type: 'VAN', description: 'bus 3,5 t' },
];

export const PLANNING_DRIVERS: DriverOption[] = [
  { id: 'drv-mazur', name: 'Tomasz Mazur' },
  { id: 'drv-krawczyk', name: 'Adam Krawczyk' },
  { id: 'drv-wojcik', name: 'Piotr Wójcik' },
  { id: 'drv-kowalczyk', name: 'Jan Kowalczyk' },
  { id: 'drv-zielinski', name: 'Marek Zieliński' },
  { id: 'drv-dabrowska', name: 'Ewa Dąbrowska' },
];

// ------------------------------------------------------------------------------------------- pool

// DST/2026/11/0087 (ChemPol S.A. → Hurtownia Bracia Nowak, the Figma order ZAM/2026/11/0142) is not seeded: it enters
// the pool when the warehouse confirms the paid order ready for pickup (DLG-314, see `onFixtureEvents` below).

const SENDERS = [
  'Budmat sp. z o.o.',
  'Drewnex S.A.',
  'AgroPak sp. j.',
  'Polmlek sp. z o.o.',
  'Kartonex sp. z o.o.',
];
const RECEIVERS = [
  'Market Kutno',
  'Delikatesy Centrum',
  'Szpital Wojewódzki',
  'Hotel Radisson',
  'Hurtownia Bracia Nowak',
  'Max-Bud sp. z o.o.',
];
const LANES = [
  'Poznań → Łódź',
  'Wrocław → Warszawa',
  'Kraków → Katowice',
  'Szczecin → Bydgoszcz',
  'Łódź → Warszawa',
];

function deliveryWindow(
  date: string,
  from: number,
  to: number
): Pick<PoolShipment, 'windowFrom' | 'windowTo'> {
  const hh = (h: number) => String(h).padStart(2, '0');
  return {
    windowFrom: `${date}T${hh(from)}:00:00+01:00`,
    windowTo: `${date}T${hh(to)}:00:00+01:00`,
  };
}

function pool(date: string, count: number, first: number): PoolShipment[] {
  const next = date === PLANNING_DEFAULT_DATE ? '2026-11-21' : date;
  const named: PoolShipment[] =
    date === PLANNING_DEFAULT_DATE
      ? [
          {
            id: 'dst-0088',
            number: 'DST/2026/11/0088',
            sender: 'ChemPol S.A.',
            receiver: 'Delikatesy Centrum',
            lane: 'Szczecin → Łódź',
            poolDate: date,
            date,
            ...deliveryWindow(date, 8, 12),
            hu: 1,
            weightKg: 212,
            ldm: 0.4,
            status: 'READY_FOR_PLANNING',
          },
          {
            id: 'dst-0091',
            number: 'DST/2026/11/0091',
            sender: 'PakSerwis sp. z o.o.',
            receiver: 'Hurtownia Bracia Nowak',
            lane: 'Poznań → Warszawa',
            poolDate: date,
            date: next,
            ...deliveryWindow(next, 8, 12),
            hu: 1,
            weightKg: 92,
            ldm: 0.4,
            status: 'READY_FOR_PLANNING',
          },
          {
            id: 'dst-0094',
            number: 'DST/2026/11/0094',
            sender: 'Folmax sp. z o.o.',
            receiver: 'Szpital Wojewódzki',
            lane: 'Łódź → Szczecin',
            poolDate: date,
            date,
            ...deliveryWindow(date, 10, 14),
            hu: 6,
            weightKg: 1020,
            ldm: 2.4,
            status: 'READY_FOR_PLANNING',
          },
          {
            id: 'dst-0095',
            number: 'DST/2026/11/0095',
            sender: 'Elektro-Hurt Kraków',
            receiver: 'Hotel Radisson',
            lane: 'Kraków → Szczecin',
            poolDate: date,
            date: next,
            ...deliveryWindow(next, 8, 12),
            hu: 3,
            weightKg: 144,
            ldm: 1.2,
            status: 'READY_FOR_PLANNING',
          },
          {
            id: 'dst-0097',
            number: 'DST/2026/11/0097',
            sender: 'Folmax sp. z o.o.',
            receiver: 'Bałtyk Hurt Gdańsk',
            lane: 'Łódź → Gdańsk',
            poolDate: date,
            date,
            ...deliveryWindow(date, 8, 9),
            hu: 1,
            weightKg: 310,
            ldm: 0.4,
            status: 'READY_FOR_PLANNING',
          },
        ]
      : [];
  const rest = Array.from({ length: count - named.length }, (_, i): PoolShipment => {
    const n = first + i;
    const big = i % 3 === 0;
    return {
      id: `dst-${date}-${n}`,
      number: `DST/2026/11/${String(n).padStart(4, '0')}`,
      sender: SENDERS[i % SENDERS.length]!,
      receiver: RECEIVERS[i % RECEIVERS.length]!,
      lane: LANES[i % LANES.length]!,
      poolDate: date,
      date,
      ...deliveryWindow(date, 8 + (i % 4) * 2, 12 + (i % 4) * 2),
      hu: big ? 2 : 1,
      weightKg: big ? 640 : 180 + (i % 5) * 40,
      ldm: big || i % 4 === 1 || i === 2 ? 0.8 : 0.4,
      status: 'READY_FOR_PLANNING',
    };
  });
  return [...named, ...rest];
}

export const INITIAL_POOL: PoolShipment[] = [
  // 25 seeded + DST/2026/11/0087 after DLG-314 = the 26 shipments of the Figma pool.
  ...pool(PLANNING_DEFAULT_DATE, 25, 101),
  ...pool('2026-11-21', 9, 140),
];

// ------------------------------------------------------------------------------------------- trips

type StopSeed = [
  kind: PlanStop['kind'],
  company: string,
  place: string,
  from: string,
  to: string,
  eta: string,
  pallets: number,
  lat: number,
  lng: number,
  forDate?: string,
];

interface TripTemplate {
  route: number;
  vehicleType: PlanVehicleType;
  plate: string;
  km: number;
  durationMin: number;
  cost: number;
  weightKg: number;
  ldm: number;
  stops: StopSeed[];
  slots?: (PlanPallet | null)[];
  costShares: { order: string; share: number }[];
  /** Vehicle base. Omitted when the template has no base the kilometre figure was built around. */
  depot?: { code: string; name: string; lat: number; lng: number };
}

const FIXTURE_DEPOTS = {
  SZC1: { code: 'SZC1', name: 'SZC1 · Szczecin', lat: 53.4129, lng: 14.5869 },
  POZ1: { code: 'POZ1', name: 'POZ1 · Poznań', lat: 52.3842, lng: 16.8754 },
} as const;

const TEMPLATES: TripTemplate[] = [
  {
    route: 1,
    vehicleType: 'SEMI',
    plate: 'ZS 4521K',
    km: 612,
    durationMin: 470,
    cost: 2840,
    weightKg: 18720,
    ldm: 8.3,
    stops: [
      [
        'PICKUP',
        'ChemPol S.A.',
        'SZC1 · Szczecin, ul. Gdańska 7',
        '07:00',
        '08:00',
        '07:00',
        4,
        53.4285,
        14.5528,
      ],
      [
        'DELIVERY',
        'Delikatesy Centrum',
        'Bydgoszcz, ul. Fordońska 120',
        '08:00',
        '12:00',
        '11:10',
        1,
        53.1235,
        18.0084,
      ],
      [
        'DELIVERY',
        'Hurtownia Bracia Nowak',
        'Warszawa, ul. Kolejowa 5',
        '12:00',
        '16:00',
        '13:25',
        2,
        52.2297,
        20.9836,
      ],
      [
        'DELIVERY',
        'Max-Bud sp. z o.o.',
        'Warszawa, al. Krakowska 110',
        '14:00',
        '18:00',
        '14:45',
        1,
        52.1885,
        20.9536,
      ],
      [
        'PICKUP',
        'PakSerwis sp. z o.o.',
        'Pruszków, ul. Przejazdowa 21',
        '15:00',
        '17:00',
        '15:35',
        3,
        52.1704,
        20.8125,
        '21.11',
      ],
    ],
    // Figma DRW-401: 33 places, stop 1 at the cab, one pallet against LIFO order.
    slots: [
      ...[1, 1, 1, 2, 2, 2, 3, 3, 3, 4].map(stop => ({ stop })),
      null,
      ...[1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4].map(stop => ({ stop })),
      { stop: 1 },
      { stop: 1, wrongOrder: true },
      ...[1, 2, 2, 2, 3, 3, 3, 4, 4].map(stop => ({ stop })),
    ],
    depot: FIXTURE_DEPOTS.SZC1,
    costShares: [
      { order: 'ZAM/2026/11/0142', share: 0.029 },
      { order: 'ZAM/2026/11/0139', share: 0.214 },
      { order: 'ZAM/2026/11/0145', share: 0.087 },
      { order: 'ZAM/2026/11/0151', share: 0.412 },
      { order: 'ZAM/2026/11/0153', share: 0.258 },
    ],
  },
  {
    route: 2,
    vehicleType: 'TRUCK',
    plate: 'WGM 2210P',
    km: 488,
    durationMin: 390,
    cost: 2410,
    weightKg: 7680,
    ldm: 5.0,
    stops: [
      [
        'PICKUP',
        'PakSerwis sp. z o.o.',
        'POZ1 · Poznań, ul. Głogowska 300',
        '06:30',
        '07:30',
        '06:45',
        6,
        52.4064,
        16.9252,
      ],
      [
        'DELIVERY',
        'Delikatesy Centrum',
        'Konin, ul. Przemysłowa 4',
        '08:00',
        '12:00',
        '08:50',
        1,
        52.223,
        18.2511,
      ],
      [
        'DELIVERY',
        'Market Kutno',
        'Kutno, ul. Łęczycka 18',
        '09:00',
        '13:00',
        '10:05',
        1,
        52.2306,
        19.3646,
      ],
      [
        'DELIVERY',
        'Polmlek sp. z o.o.',
        'Łowicz, ul. Poznańska 32',
        '10:00',
        '14:00',
        '11:00',
        1,
        52.1077,
        19.945,
      ],
      [
        'DELIVERY',
        'Hurtownia Bracia Nowak',
        'Warszawa, ul. Kolejowa 5',
        '12:00',
        '16:00',
        '12:35',
        1,
        52.2347,
        21.0122,
      ],
      [
        'DELIVERY',
        'Szpital Wojewódzki',
        'Warszawa, ul. Banacha 1',
        '12:00',
        '16:00',
        '13:20',
        1,
        52.2107,
        20.9852,
      ],
      [
        'DELIVERY',
        'Hotel Radisson',
        'Warszawa, ul. Grzybowska 24',
        '13:00',
        '17:00',
        '14:10',
        1,
        52.236,
        20.9977,
      ],
    ],
    depot: FIXTURE_DEPOTS.POZ1,
    costShares: [
      { order: 'ZAM/2026/11/0137', share: 0.31 },
      { order: 'ZAM/2026/11/0148', share: 0.27 },
      { order: 'ZAM/2026/11/0150', share: 0.42 },
    ],
  },
  {
    route: 3,
    vehicleType: 'VAN',
    plate: 'PO 7731C',
    km: 402,
    durationMin: 340,
    cost: 2160,
    weightKg: 972,
    ldm: 1.3,
    stops: [
      [
        'PICKUP',
        'Folmax sp. z o.o.',
        'Łódź, ul. Rokicińska 166',
        '07:00',
        '08:00',
        '07:10',
        4,
        51.7592,
        19.456,
      ],
      [
        'DELIVERY',
        'Apteka Zdrowie',
        'Zgierz, ul. Długa 12',
        '08:00',
        '11:00',
        '08:05',
        1,
        51.8552,
        19.4061,
      ],
      [
        'DELIVERY',
        'Szpital Wojewódzki',
        'Bełchatów, ul. Czapliniecka 123',
        '09:00',
        '13:00',
        '09:30',
        1,
        51.3687,
        19.3564,
      ],
      [
        'DELIVERY',
        'Market Kutno',
        'Piotrków Tryb., ul. Słowackiego 5',
        '10:00',
        '14:00',
        '10:20',
        1,
        51.4047,
        19.7031,
      ],
      [
        'DELIVERY',
        'Max-Bud sp. z o.o.',
        'Radomsko, ul. Reymonta 8',
        '11:00',
        '15:00',
        '11:25',
        1,
        51.067,
        19.4448,
      ],
      [
        'DELIVERY',
        'Delikatesy Centrum',
        'Częstochowa, al. NMP 40',
        '12:00',
        '16:00',
        '12:30',
        1,
        50.8118,
        19.1203,
      ],
    ],
    costShares: [
      { order: 'ZAM/2026/11/0144', share: 0.55 },
      { order: 'ZAM/2026/11/0149', share: 0.45 },
    ],
  },
  {
    route: 4,
    vehicleType: 'SEMI',
    plate: 'KR 9902A',
    km: 410,
    durationMin: 370,
    cost: 2450,
    weightKg: 22080,
    ldm: 12.0,
    stops: [
      [
        'PICKUP',
        'Elektro-Hurt Kraków',
        'Kraków, ul. Półłanki 18',
        '06:00',
        '07:00',
        '06:10',
        18,
        50.0647,
        19.945,
      ],
      [
        'DELIVERY',
        'Hotel Radisson',
        'Bielsko-Biała, ul. Warszawska 2',
        '08:00',
        '12:00',
        '07:35',
        2,
        49.8224,
        19.0584,
      ],
      [
        'DELIVERY',
        'Market Kutno',
        'Katowice, ul. Chorzowska 107',
        '08:00',
        '12:00',
        '08:40',
        3,
        50.2649,
        19.0238,
      ],
      [
        'DELIVERY',
        'Budmat sp. z o.o.',
        'Gliwice, ul. Pszczyńska 44',
        '09:00',
        '13:00',
        '09:20',
        3,
        50.2945,
        18.6714,
      ],
      [
        'DELIVERY',
        'Delikatesy Centrum',
        'Opole, ul. Oleska 51',
        '10:00',
        '14:00',
        '10:30',
        3,
        50.6751,
        17.9213,
      ],
      [
        'DELIVERY',
        'Hurtownia Bracia Nowak',
        'Wrocław, ul. Krakowska 180',
        '11:00',
        '15:00',
        '11:45',
        4,
        51.1079,
        17.0385,
      ],
      [
        'DELIVERY',
        'Max-Bud sp. z o.o.',
        'Legnica, ul. Jaworzyńska 20',
        '12:00',
        '16:00',
        '12:40',
        3,
        51.207,
        16.1619,
      ],
      [
        'PICKUP',
        'Drewnex S.A.',
        'Wrocław, ul. Długa 64',
        '13:00',
        '17:00',
        '13:50',
        6,
        51.118,
        16.99,
        '21.11',
      ],
    ],
    costShares: [
      { order: 'ZAM/2026/11/0131', share: 0.36 },
      { order: 'ZAM/2026/11/0138', share: 0.33 },
      { order: 'ZAM/2026/11/0146', share: 0.31 },
    ],
  },
];

const tripId = (n: number) => `TR-${String(n).padStart(4, '0')}`;

function toStop(seed: StopSeed, i: number): PlanStop {
  const [kind, company, place, windowFrom, windowTo, eta, pallets, lat, lng, forDate] = seed;
  return {
    seq: i + 1,
    kind,
    company,
    place,
    windowFrom,
    windowTo,
    eta,
    pallets,
    lat,
    lng,
    ...(forDate ? { forDate } : {}),
  };
}

/** Pallets numbered by delivery order, filled from the cab (column-major) — fixture load plan. */
function loadSlots(type: PlanVehicleType, stops: PlanStop[]): (PlanPallet | null)[] {
  const rows = type === 'SEMI' ? 3 : 2;
  const cols = type === 'SEMI' ? 11 : type === 'TRUCK' ? 8 : 3;
  const pallets: number[] = [];
  stops
    .filter(s => s.kind === 'DELIVERY')
    .forEach((s, i) => pallets.push(...Array<number>(s.pallets).fill(i + 1)));
  const slots: (PlanPallet | null)[] = Array.from({ length: rows * cols }, () => null);
  pallets.slice(0, rows * cols).forEach((stop, i) => {
    const col = Math.floor(i / rows);
    const row = i % rows;
    slots[row * cols + col] = { stop };
  });
  return slots;
}

/** Trips of a planning result, numbered from `firstNumber`. */
export function buildPlanTrips(firstNumber: number): PlanTrip[] {
  return TEMPLATES.map((tpl, i) => {
    const stops = tpl.stops.map(toStop);
    const cap = VEHICLE_CAPACITY[tpl.vehicleType];
    return {
      id: tripId(firstNumber + i),
      route: tpl.route,
      vehicleType: tpl.vehicleType,
      plate: tpl.plate,
      driver: null,
      km: tpl.km,
      durationMin: tpl.durationMin,
      cost: tpl.cost,
      weightKg: tpl.weightKg,
      weightCapacityKg: cap.weightKg,
      ldm: tpl.ldm,
      ldmCapacity: cap.ldm,
      stops,
      slots: tpl.slots ?? loadSlots(tpl.vehicleType, stops),
      costShares: tpl.costShares,
      ...(tpl.depot ? { depot: tpl.depot } : {}),
      // Every template fits one driver's day (≤ 9 h driving, ≤ 13 h shift), as the planner would decide.
      crewMode: 'SOLO',
      restMinutes: 0,
    };
  });
}

/** Result numbers shared by every fixture run (Figma SCR-403: 9 860 zł, −34 %, 1 912 km, −28 %, 1 236 kg, −29 %). */
export const RESULT_TOTALS = { soloCost: 14940, naiveKm: 2655, co2Kg: 1236, naiveCo2Kg: 1741 };

export const UNASSIGNED_0097 = {
  number: 'DST/2026/11/0097',
  summary: 'Folmax → Gdańsk',
  reason: 'okno 8–9 niemożliwe do spełnienia z dostępną flotą',
};

function seededRun(
  number: number,
  date: string,
  createdAt: string,
  status: PlanningRun['status'],
  firstTrip: number,
  extra: Partial<PlanningRun> = {}
): PlanningRun {
  return {
    id: String(number),
    number,
    date,
    status,
    trigger: 'SCHEDULED',
    matrixSource: 'GRAPHHOPPER',
    createdAt,
    computedAt: createdAt.replace(':00:00', ':02:00'),
    params: DEFAULT_PLANNING_PARAMS,
    shipmentsCount: 31,
    trips: buildPlanTrips(firstTrip),
    unassigned: [],
    ...RESULT_TOTALS,
    ...extra,
  };
}

export const INITIAL_RUNS: PlanningRun[] = [
  seededRun(1187, '2026-11-19', '2026-11-18T15:00:00+01:00', 'APPROVED', 408),
  seededRun(1186, '2026-11-19', '2026-11-18T11:20:00+01:00', 'REJECTED', 404, {
    trigger: 'MANUAL',
    computedAt: '2026-11-18T11:21:00+01:00',
    rejectReason: 'LOW_FILL',
    rejectComment: 'TR-0406 jedzie z wypełnieniem 38 % — spróbuj z limitem 3 pojazdów.',
  }),
  seededRun(1185, '2026-11-14', '2026-11-13T15:00:00+01:00', 'APPROVED', 399, {
    shipmentsCount: 34,
  }),
];

// ------------------------------------------------------------------------------------------- kursy

function tripStops(
  stops: PlanStop[],
  done: number,
  actual: string[],
  failedAt?: number
): TripStop[] {
  return stops.map((s, i) => {
    const isDone = i < done;
    const failed = failedAt === i;
    return {
      ...s,
      status: failed
        ? 'DELIVERY_FAILED'
        : !isDone
          ? 'PENDING'
          : s.kind === 'PICKUP'
            ? 'PICKED_UP'
            : 'DELIVERED',
      actual: isDone ? (actual[i] ?? s.eta) : null,
      ...(failed ? { failureReason: 'Odbiorca nieobecny — zamknięte w oknie dostawy' } : {}),
      ...(isDone && !failed && s.kind === 'DELIVERY'
        ? {
            pod: {
              receivedBy: s.company === 'Hurtownia Bracia Nowak' ? 'Jan Nowak' : 'Anna Lis',
              at: `2026-11-19T${actual[i] ?? s.eta}:00+01:00`,
              seal: 'PL-2026-118842',
              sealOk: true,
              shortages: null,
              photos: 2,
            },
          }
        : {}),
    };
  });
}

function seededTrip(
  plan: PlanTrip,
  init: Omit<
    Trip,
    | 'id'
    | 'plate'
    | 'vehicleType'
    | 'vehicleDescription'
    | 'plannedKm'
    | 'plannedDurationMin'
    | 'stops'
  > & { done: number; actual: string[]; failedAt?: number; plate?: string }
): Trip {
  const plate = init.plate ?? plan.plate;
  const { done, actual, failedAt, ...rest } = init;
  return {
    id: plan.id,
    plate,
    vehicleType: plan.vehicleType,
    vehicleDescription: PLANNING_FLEET.find(v => v.plate === plate)?.description ?? '',
    plannedKm: plan.km,
    plannedDurationMin: plan.durationMin,
    crewMode: plan.crewMode,
    restMinutes: plan.restMinutes,
    stops: tripStops(plan.stops, done, actual, failedAt),
    ...rest,
  };
}

const RUN_1187_TRIPS = buildPlanTrips(408);

export const INITIAL_TRIPS: Trip[] = [
  seededTrip(RUN_1187_TRIPS[0]!, {
    date: '2026-11-19',
    driver: 'Tomasz Mazur',
    depot: 'SZC1',
    status: 'COMPLETED',
    runId: '1187',
    actualKm: 618,
    actualDurationMin: 521,
    done: 5,
    actual: ['07:04', '11:18', '13:31', '14:52', '15:41'],
    position: { lat: 52.1704, lng: 20.8125 },
  }),
  seededTrip(RUN_1187_TRIPS[1]!, {
    date: '2026-11-19',
    driver: 'Adam Krawczyk',
    depot: 'POZ1',
    status: 'COMPLETED',
    runId: '1187',
    actualKm: 497,
    actualDurationMin: 412,
    done: 7,
    actual: ['06:48', '08:55', '10:12', '11:06', '12:41', '13:24', '14:16'],
    failedAt: 3,
    position: { lat: 52.236, lng: 20.9977 },
  }),
  seededTrip(RUN_1187_TRIPS[3]!, {
    date: '2026-11-19',
    driver: 'Marek Zieliński',
    depot: 'KRK1',
    status: 'IN_PROGRESS',
    runId: '1187',
    actualKm: null,
    actualDurationMin: null,
    done: 3,
    actual: ['06:12', '07:41', '08:52'],
    position: { lat: 50.282, lng: 18.85 },
  }),
  seededTrip(RUN_1187_TRIPS[2]!, {
    date: '2026-11-20',
    plate: 'WGM 5520K',
    driver: 'Jan Kowalczyk',
    depot: 'WAW1',
    status: 'APPROVED',
    runId: null,
    actualKm: null,
    actualDurationMin: null,
    done: 0,
    actual: [],
  }),
].map(t => (t.plate === 'WGM 5520K' ? { ...t, vehicleType: 'SEMI' as const } : t));

export const poolFixtures = createFixtureCollection<PoolShipment>(() => INITIAL_POOL);
export const runsFixtures = createFixtureCollection<PlanningRun>(() => INITIAL_RUNS);
export const tripFixtures = createFixtureCollection<Trip>(() => INITIAL_TRIPS);
export const planningParamsFixtures = createFixtureCollection<PlanningParams & { id: 'params' }>(
  () => [{ id: 'params', ...DEFAULT_PLANNING_PARAMS }]
);

// ------------------------------------------------------------------------------------------- hand-offs

/** Shipment number of the Figma demo order (DST/2026/11/0087); later shipments continue after the pool. */
const DEMO_SHIPMENT = 'DST/2026/11/0087';

function nextShipmentNumber(): string {
  const used = poolFixtures.all().map(s => s.number);
  if (!used.includes(DEMO_SHIPMENT)) return DEMO_SHIPMENT;
  const max = Math.max(...used.map(n => Number(n.slice(-4)) || 0));
  return `DST/2026/11/${String(max + 1).padStart(4, '0')}`;
}

const warsawHour = (iso: string) =>
  Number(
    new Intl.DateTimeFormat('en-GB', {
      timeZone: 'Europe/Warsaw',
      hour: '2-digit',
      hourCycle: 'h23',
    }).format(new Date(iso))
  );

/**
 * Pool shipments carrying purchase orders are put on the proposed trips: on the trip that already picks up at the
 * sender and delivers to the receiver (the Figma TR-0412 serves ChemPol → Hurtownia Bracia Nowak), otherwise as a
 * pickup + delivery pair at the end of the first trip.
 */
export function attachPoolShipments(trips: PlanTrip[], pool: PoolShipment[]): PlanTrip[] {
  let result = trips;
  for (const shipment of pool) {
    if (!shipment.orderNumber) continue;
    const ref: StopShipment = {
      orderNumber: shipment.orderNumber,
      shipmentNumber: shipment.number,
    };
    const add = (stop: PlanStop): PlanStop => ({
      ...stop,
      shipments: [...(stop.shipments ?? []), ref],
    });
    const target =
      result.find(
        t =>
          t.stops.some(s => s.kind === 'PICKUP' && s.company === shipment.sender) &&
          t.stops.some(s => s.kind === 'DELIVERY' && s.company === shipment.receiver)
      ) ?? result[0];
    if (!target) continue;
    const pickup = target.stops.findIndex(
      s => s.kind === 'PICKUP' && s.company === shipment.sender
    );
    const delivery = target.stops.findIndex(
      s => s.kind === 'DELIVERY' && s.company === shipment.receiver
    );
    const window = (iso: string) => `${String(warsawHour(iso)).padStart(2, '0')}:00`;
    let stops = target.stops;
    if (pickup >= 0 && delivery >= 0) {
      stops = stops.map((s, i) => (i === pickup || i === delivery ? add(s) : s));
    } else {
      const last = stops[stops.length - 1];
      if (!last) continue;
      const extra = (kind: PlanStop['kind'], company: string, place: string): PlanStop => ({
        seq: 0,
        kind,
        company,
        place,
        windowFrom: kind === 'PICKUP' ? last.windowFrom : window(shipment.windowFrom),
        windowTo: kind === 'PICKUP' ? last.windowTo : window(shipment.windowTo),
        eta: last.eta,
        pallets: shipment.hu,
        lat: last.lat,
        lng: last.lng,
        shipments: [ref],
      });
      stops = [
        ...stops,
        extra('PICKUP', shipment.sender, shipment.lane.split(' → ')[0] ?? ''),
        extra('DELIVERY', shipment.receiver, shipment.lane.split(' → ')[1] ?? ''),
      ].map((s, i) => ({ ...s, seq: i + 1 }));
    }
    const costShares = target.costShares.some(c => c.order === shipment.orderNumber)
      ? target.costShares
      : [...target.costShares, { order: shipment.orderNumber, share: 0.03 }];
    result = result.map(t => (t.id === target.id ? { ...t, stops, costShares } : t));
  }
  return result;
}

onFixtureEvents({
  // DLG-314 ShipmentReady: the order's shipment enters the pool of the default planning day (SCR-402).
  'shipment.ready': e => {
    if (poolFixtures.find(s => s.orderNumber === e.orderNumber)) return;
    const date = PLANNING_DEFAULT_DATE;
    const hu = Math.max(1, e.handlingUnits);
    poolFixtures.set([
      {
        id: `dst-${e.orderNumber}`,
        number: nextShipmentNumber(),
        sender: e.sender,
        receiver: e.receiver,
        lane: `${e.senderCity} → ${e.receiverCity}`,
        poolDate: date,
        date,
        ...deliveryWindow(date, warsawHour(e.window.start), warsawHour(e.window.end)),
        hu,
        weightKg: Math.round(e.weightKg),
        ldm: hu * 0.4,
        status: 'READY_FOR_PLANNING',
        orderNumber: e.orderNumber,
      },
      ...poolFixtures.all(),
    ]);
  },
  // Driver progress on the planner's kursy (SCR-405 / SCR-406).
  'stop.pickedUp': e =>
    tripFixtures.update(
      t => t.id === e.tripId,
      t => ({
        ...t,
        status: t.status === 'APPROVED' ? 'IN_PROGRESS' : t.status,
        stops: t.stops.map(s =>
          s.kind === 'PICKUP' && s.company === e.company && s.status === 'PENDING'
            ? { ...s, status: 'PICKED_UP', actual: hhmmNow() }
            : s
        ),
      })
    ),
  'stop.delivered': e =>
    tripFixtures.update(
      t => t.id === e.tripId,
      t => ({
        ...t,
        stops: t.stops.map(s =>
          s.kind === 'DELIVERY' && s.company === e.company && s.status === 'PENDING'
            ? {
                ...s,
                status: 'DELIVERED',
                actual: hhmmNow(),
                pod: {
                  receivedBy: e.signerName,
                  at: new Date().toISOString(),
                  seal: e.seal ?? '—',
                  sealOk: true,
                  shortages: null,
                  photos: e.photos,
                },
              }
            : s
        ),
      })
    ),
});

function hhmmNow(): string {
  return new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Europe/Warsaw',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date());
}
