import { onFixtureEvents, type FixtureShipmentRef, type FixtureTripStop } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';

import type { DriverHandlingUnit, DriverStop, DriverTrip } from './types';

/** Figma demo data (86.05): TR-0412, ZS 4521K SEMI, plomba PL-2026-118842, ChemPol SZC1 → 4 recipients. */

const unit = (
  n: number,
  sscc: string,
  weightKg: number,
  forStop: number,
  scanned: boolean
): DriverHandlingUnit => ({
  sscc,
  label: `Paleta ${n}`,
  weightKg,
  forStop,
  scanned,
});

/** Units loaded at the pickup (SCR-502: "Zeskanowano 7 z 9"). */
const PICKUP_UNITS: DriverHandlingUnit[] = [
  unit(1, '00590123450000012345', 412, 2, true),
  unit(2, '00590123450000012352', 380, 3, true),
  unit(3, '00590123450000012383', 106, 3, true),
  unit(4, '00590123450000012390', 248, 4, true),
  unit(5, '00590123450000012406', 205, 5, true),
  unit(6, '00590123450000012413', 238, 5, true),
  unit(7, '00590123450000012420', 226, 5, true),
  unit(8, '00590123450000012369', 295, 5, false),
  unit(9, '00590123450000012376', 310, 5, false),
];

/** Delivery stops unload the units destined for them (not scanned yet). */
const unitsFor = (stop: number): DriverHandlingUnit[] =>
  PICKUP_UNITS.filter(u => u.forStop === stop).map(u => ({ ...u, scanned: false }));

const base = {
  foreignScans: [] as string[],
  damages: [],
};

function seedStops(): DriverStop[] {
  return [
    {
      ...base,
      id: 'stp-0412-1',
      sequence: 1,
      type: 'pickup',
      name: 'ChemPol S.A.',
      site: 'SZC1',
      address: 'ul. Gdańska 14, Szczecin',
      windowFrom: '07:00',
      windowTo: '08:00',
      pallets: PICKUP_UNITS.length,
      weightKg: PICKUP_UNITS.reduce((s, u) => s + u.weightKg, 0),
      contact: { name: 'Magazyn SZC1', phone: '+48 91 433 20 10' },
      status: 'current',
      units: PICKUP_UNITS.map(u => ({ ...u })),
      foreignScans: ['00590123450000099999'],
      lat: 53.4285,
      lng: 14.5528,
      eta: '07:00',
      legKm: 0,
      legMinutes: 0,
    },
    {
      ...base,
      id: 'stp-0412-2',
      sequence: 2,
      type: 'delivery',
      name: 'Delikatesy Centrum',
      address: 'ul. Piotrkowska 120, Łódź',
      windowFrom: '08:00',
      windowTo: '12:00',
      pallets: 1,
      weightKg: 412,
      contact: { name: 'K. Wiśniewska', phone: '+48 42 630 11 22' },
      shipmentNumber: 'DST/2026/11/0085',
      status: 'upcoming',
      units: unitsFor(2),
      lat: 51.7592,
      lng: 19.4573,
      eta: '11:40',
      legKm: 412,
      legMinutes: 290,
    },
    {
      ...base,
      id: 'stp-0412-3',
      sequence: 3,
      type: 'delivery',
      name: 'Hurtownia Bracia Nowak',
      address: 'ul. Szyszkowa 35, Warszawa',
      windowFrom: '12:00',
      windowTo: '16:00',
      pallets: 2,
      weightKg: 486,
      contact: { name: 'J. Nowak', phone: '+48 601 220 418' },
      shipmentNumber: 'DST/2026/11/0087',
      status: 'upcoming',
      units: unitsFor(3),
      lat: 52.1969,
      lng: 20.9336,
      eta: '13:25',
      legKm: 128,
      legMinutes: 112,
    },
    {
      ...base,
      id: 'stp-0412-4',
      sequence: 4,
      type: 'delivery',
      name: 'Max-Bud sp. z o.o.',
      address: 'ul. Okrężna 9, Grodzisk Maz.',
      windowFrom: '14:00',
      windowTo: '17:00',
      pallets: 1,
      weightKg: 248,
      contact: { name: 'P. Zieliński', phone: '+48 22 755 10 40' },
      shipmentNumber: 'DST/2026/11/0091',
      status: 'upcoming',
      units: unitsFor(4),
      lat: 52.1093,
      lng: 20.6255,
      eta: '14:20',
      legKm: 32,
      legMinutes: 40,
    },
    {
      ...base,
      id: 'stp-0412-5',
      sequence: 5,
      type: 'delivery',
      name: 'Społem Mokotów',
      address: 'ul. Puławska 99, Warszawa',
      windowFrom: '15:00',
      windowTo: '18:00',
      pallets: 5,
      weightKg: 1274,
      contact: { name: 'A. Lewandowska', phone: '+48 22 844 52 00' },
      shipmentNumber: 'DST/2026/11/0094',
      status: 'upcoming',
      units: unitsFor(5),
      lat: 52.1935,
      lng: 21.0215,
      eta: '15:30',
      legKm: 40,
      legMinutes: 48,
    },
  ];
}

function todayIso(): string {
  const d = new Date();
  return new Date(d.getFullYear(), d.getMonth(), d.getDate(), 7).toISOString();
}

export function seedDriverTrip(): DriverTrip {
  return {
    id: 'trp-0412',
    number: 'TR-0412',
    date: todayIso(),
    vehiclePlate: 'ZS 4521K',
    vehicleType: 'SEMI',
    plannedSeal: 'PL-2026-118842',
    depot: 'SZC1',
    startTime: '07:00',
    distanceKm: 612,
    durationMinutes: 470,
    status: 'PLANNED',
    odometer: 184312,
    stops: seedStops(),
    documents: [
      {
        id: 'doc-cmr',
        kind: 'CMR',
        number: 'CMR · TR-0412',
        detail: 'Przewozowy · 3 odbiorców',
        state: 'signed',
      },
      {
        id: 'doc-plan',
        kind: 'LOAD_PLAN',
        number: 'Plan załadunku',
        detail: '9 palet · 2 420 kg · LDM 4,8',
        state: 'pdf',
      },
      {
        id: 'doc-wz-118',
        kind: 'WZ',
        number: 'WZ/SZC1/2026/11/0118',
        detail: 'ChemPol S.A. → Hurtownia Bracia Nowak',
        state: 'pdf',
      },
      {
        id: 'doc-wz-119',
        kind: 'WZ',
        number: 'WZ/SZC1/2026/11/0119',
        detail: 'ChemPol S.A. → Delikatesy Centrum',
        state: 'pdf',
      },
      {
        id: 'doc-adr',
        kind: 'ADR',
        number: 'List przewozowy ADR',
        detail: 'Brak towarów ADR w kursie',
        state: 'na',
      },
    ],
  };
}

/** Today's trip of the signed-in driver (one item; empty = "Nie masz dziś kursu"). */
export const driverTripFixtures = createFixtureCollection<DriverTrip>(() => [seedDriverTrip()]);

/** HU blocked by the warehouse — scanning one shows HU_LOCKED (SCR-503 X3). */
export const DRIVER_LOCKED_HU = ['00590123450000012437'];

/** The signed-in demo driver (Kierowca persona). */
export const DRIVER_NAME = 'Tomasz Mazur';

const mergeShipments = (current: FixtureShipmentRef[] = [], added: FixtureShipmentRef[]) => [
  ...current,
  ...added.filter(a => !current.some(c => c.orderNumber === a.orderNumber)),
];

/** A stop of the approved plan that today's seeded trip does not have yet. */
function stopFromPlan(plan: FixtureTripStop, tripId: string, sequence: number): DriverStop {
  return {
    ...base,
    id: `stp-${tripId.slice(3)}-${sequence}`,
    sequence,
    type: plan.kind === 'PICKUP' ? 'pickup' : 'delivery',
    name: plan.company,
    address: plan.place ?? '',
    windowFrom: plan.windowFrom,
    windowTo: plan.windowTo,
    pallets: plan.pallets,
    weightKg: 0,
    shipmentNumber: plan.kind === 'DELIVERY' ? plan.shipments[0]?.shipmentNumber : undefined,
    shipments: plan.shipments,
    status: 'upcoming',
    units: [],
    lat: plan.lat,
    lng: plan.lng,
    eta: plan.eta,
    legKm: 0,
    legMinutes: 0,
  };
}

onFixtureEvents({
  // TripsApproved: the trip of the driver's vehicle carries the planned orders on its stops (SCR-501).
  'trips.approved': e => {
    const trip = driverTripFixtures.all()[0];
    if (!trip || trip.status !== 'PLANNED') return;
    const plan = e.trips.find(t => t.plate === trip.vehiclePlate);
    if (!plan) return;
    let stops = trip.stops;
    for (const planned of plan.stops) {
      if (planned.shipments.length === 0) continue;
      const type = planned.kind === 'PICKUP' ? 'pickup' : 'delivery';
      const index = stops.findIndex(s => s.type === type && s.name === planned.company);
      stops =
        index >= 0
          ? stops.map((s, i) =>
              i === index
                ? {
                    ...s,
                    shipments: mergeShipments(s.shipments, planned.shipments),
                    shipmentNumber:
                      type === 'delivery'
                        ? (planned.shipments[0]?.shipmentNumber ?? s.shipmentNumber)
                        : s.shipmentNumber,
                  }
                : s
            )
          : [...stops, stopFromPlan(planned, plan.tripId, stops.length + 1)];
    }
    driverTripFixtures.set([{ ...trip, number: plan.tripId, stops }]);
  },
});
