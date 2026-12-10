/* Dev gallery — planning-result map with one long haul and overlapping Szczecin trips. */
import { Route as RouteIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { PlanStop, PlanTrip, RunGeometry } from '@/api/logistics';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { MapPanel } from '@/components/domain/logistics';
import { RunTripsSection } from '@/features/logistics/run/RunTripsSection';
import { useLogisticsFormat } from '@/features/logistics/shared/format';
import { applyTripGeometry, tripsToMapRoutes } from '@/features/logistics/shared/map-route';
import { formatDelta } from '@/lib/format';

const SZC = { code: 'SZC1', name: 'SZC1 · Szczecin', lat: 53.4129, lng: 14.5869 };
const WAW = { code: 'WAW1', name: 'WAW1 · Warszawa', lat: 52.3069, lng: 21.0333 };

function stop(
  seq: number,
  kind: PlanStop['kind'],
  company: string,
  place: string,
  eta: string,
  lat: number,
  lng: number,
  pallets: number
): PlanStop {
  return {
    seq,
    kind,
    company,
    place,
    windowFrom: '07:00',
    windowTo: '16:00',
    eta,
    pallets,
    lat,
    lng,
  };
}

/** Realistic plan: four local trips piled on Szczecin, one Warszawa → Kraków → Katowice → Warszawa. */
const DEMO_TRIPS: PlanTrip[] = [
  {
    id: 'TR-2101',
    route: 1,
    vehicleType: 'VAN',
    plate: 'ZS 4521K',
    driver: 'Tomasz Mazur',
    km: 46,
    durationMin: 95,
    cost: 640,
    weightKg: 820,
    weightCapacityKg: 1200,
    ldm: 1.6,
    ldmCapacity: 2.4,
    crewMode: 'SOLO',
    restMinutes: 0,
    stops: [
      stop(1, 'PICKUP', 'ChemPol S.A.', 'Szczecin, ul. Gdańska 12', '07:10', 53.4285, 14.5528, 4),
      stop(2, 'DELIVERY', 'Market Police', 'Police, ul. Grzybowa 5', '08:05', 53.5523, 14.5718, 2),
      stop(
        3,
        'DELIVERY',
        'Hurtownia Gumieńce',
        'Szczecin, ul. Ku Słońcu 40',
        '08:50',
        53.398,
        14.508,
        2
      ),
    ],
    slots: [],
    costShares: [],
    depot: SZC,
  },
  {
    id: 'TR-2102',
    route: 2,
    vehicleType: 'VAN',
    plate: 'ZS 1180T',
    driver: 'Ewa Dąbrowska',
    km: 33,
    durationMin: 70,
    cost: 480,
    weightKg: 540,
    weightCapacityKg: 1200,
    ldm: 1.1,
    ldmCapacity: 2.4,
    crewMode: 'SOLO',
    restMinutes: 0,
    stops: [
      stop(1, 'PICKUP', 'AgroPak sp. j.', 'Szczecin, ul. Struga 14', '07:20', 53.441, 14.538, 3),
      stop(
        2,
        'DELIVERY',
        'Delikatesy Niebuszewo',
        'Szczecin, ul. Niemierzyńska 22',
        '07:55',
        53.458,
        14.548,
        1
      ),
      stop(
        3,
        'DELIVERY',
        'Sklep Pogodno',
        'Szczecin, ul. Wawrzyniaka 8',
        '08:30',
        53.449,
        14.512,
        2
      ),
    ],
    slots: [],
    costShares: [],
    depot: SZC,
  },
  {
    id: 'TR-2103',
    route: 3,
    vehicleType: 'TRUCK',
    plate: 'PO 7731C',
    driver: 'Piotr Wójcik',
    km: 78,
    durationMin: 140,
    cost: 980,
    weightKg: 4200,
    weightCapacityKg: 12000,
    ldm: 3.2,
    ldmCapacity: 7.2,
    crewMode: 'SOLO',
    restMinutes: 0,
    stops: [
      stop(
        1,
        'PICKUP',
        'Polmlek sp. z o.o.',
        'Szczecin, ul. Energetyków 8',
        '06:40',
        53.4,
        14.59,
        6
      ),
      stop(
        2,
        'DELIVERY',
        'Market Goleniów',
        'Goleniów, ul. Szczecińska 18',
        '07:35',
        53.5638,
        14.8285,
        2
      ),
      stop(
        3,
        'DELIVERY',
        'Szpital Stargard',
        'Stargard, ul. Wojska Polskiego 12',
        '08:40',
        53.3364,
        15.0499,
        2
      ),
      stop(
        4,
        'DELIVERY',
        'Hurtownia Gryfino',
        'Gryfino, ul. Flisacza 3',
        '09:25',
        53.2526,
        14.4883,
        2
      ),
    ],
    slots: [],
    costShares: [],
    depot: SZC,
  },
  {
    id: 'TR-2104',
    route: 4,
    vehicleType: 'VAN',
    plate: 'WZ 3307M',
    driver: 'Jan Kowalczyk',
    km: 27,
    durationMin: 55,
    cost: 390,
    weightKg: 610,
    weightCapacityKg: 1200,
    ldm: 1.2,
    ldmCapacity: 2.4,
    crewMode: 'SOLO',
    restMinutes: 0,
    stops: [
      stop(
        1,
        'PICKUP',
        'Kartonex sp. z o.o.',
        'Szczecin, ul. Kolumba 80',
        '08:00',
        53.42,
        14.548,
        3
      ),
      stop(2, 'DELIVERY', 'Market Mierzyn', 'Mierzyn, ul. Welecka 4', '08:35', 53.4305, 14.455, 1),
      stop(3, 'DELIVERY', 'Sklep Bezrzecze', 'Bezrzecze, ul. Polna 9', '09:05', 53.462, 14.478, 2),
    ],
    slots: [],
    costShares: [],
    depot: SZC,
  },
  {
    id: 'TR-2105',
    route: 5,
    vehicleType: 'SEMI',
    plate: 'WZ 7261A',
    driver: 'Adam Krawczyk',
    km: 726,
    durationMin: 640,
    cost: 4120,
    weightKg: 16800,
    weightCapacityKg: 24000,
    ldm: 9.4,
    ldmCapacity: 13.6,
    crewMode: 'SOLO',
    restMinutes: 0,
    stops: [
      stop(
        1,
        'PICKUP',
        'Elektro-Hurt Warszawa',
        'Warszawa, ul. Annopol 22',
        '06:15',
        52.292,
        21.028,
        18
      ),
      stop(
        2,
        'DELIVERY',
        'Hotel Radisson Kraków',
        'Kraków, ul. Pawia 18',
        '10:40',
        50.067,
        19.945,
        8
      ),
      stop(
        3,
        'DELIVERY',
        'Market Katowice',
        'Katowice, ul. Chorzowska 107',
        '12:20',
        50.2649,
        19.0238,
        10
      ),
    ],
    slots: [],
    costShares: [],
    depot: WAW,
  },
];

/** Quadratic bend standing in for a GraphHopper polyline. The gallery has no routing service. */
function bend(
  from: { lat: number; lng: number },
  to: { lat: number; lng: number },
  side: number
): { lat: number; lng: number }[] {
  const dLat = to.lat - from.lat;
  const dLng = to.lng - from.lng;
  const len = Math.hypot(dLat, dLng) || 1;
  const mag = len * 0.16 * side;
  const ctrl = {
    lat: (from.lat + to.lat) / 2 + (-dLng / len) * mag,
    lng: (from.lng + to.lng) / 2 + (dLat / len) * mag,
  };
  const steps = 16;
  const points: { lat: number; lng: number }[] = [];
  for (let i = 0; i <= steps; i++) {
    const t = i / steps;
    const u = 1 - t;
    points.push({
      lat: u * u * from.lat + 2 * u * t * ctrl.lat + t * t * to.lat,
      lng: u * u * from.lng + 2 * u * t * ctrl.lng + t * t * to.lng,
    });
  }
  return points;
}

function demoGeometry(routes: ReturnType<typeof tripsToMapRoutes>): RunGeometry {
  return {
    trips: routes.map(route => ({
      id: route.id,
      profile: route.number === 5 ? 'truck' : 'car',
      legs: buildLegs(route),
    })),
  };
}

function buildLegs(route: ReturnType<typeof tripsToMapRoutes>[number]): RunGeometry['trips'][number]['legs'] {
  const stops = route.stops;
  const depot = route.depot;
  const side = route.number % 2 === 0 ? 1 : -1;
  const legs: RunGeometry['trips'][number]['legs'] = [];
  const push = (
    kind: 'outbound' | 'between' | 'return',
    from: { lat: number; lng: number },
    to: { lat: number; lng: number }
  ) => {
    legs.push({ kind, road: true, points: bend(from, to, side) });
  };
  if (stops.length === 0) return legs;
  const first = stops[0];
  const last = stops[stops.length - 1];
  if (!first || !last) return legs;
  if (depot) push('outbound', depot, first);
  for (let i = 0; i < stops.length - 1; i++) {
    const from = stops[i];
    const to = stops[i + 1];
    if (from && to) push('between', from, to);
  }
  if (depot) push('return', last, depot);
  return legs;
}

function PlanResultMap() {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const [focused, setFocused] = React.useState<string | null>(null);
  const [selected, setSelected] = React.useState<string | null>(null);
  const [view, setView] = React.useState<'map' | 'table'>('map');
  const km = DEMO_TRIPS.reduce((sum, trip) => sum + trip.km, 0);
  const naiveKm = 1240;
  const routes = React.useMemo(() => {
    const base = tripsToMapRoutes(DEMO_TRIPS).map(route => ({
      ...route,
      detail: route.km === undefined ? undefined : fmt.km(route.km),
    }));
    return applyTripGeometry(base, demoGeometry(base));
  }, [fmt]);

  return (
    <div data-shot='plan-result' className='flex flex-col gap-4'>
      <KpiGrid columns={2} label='Wynik planowania'>
        <KpiCard
          label={
            <span className='flex flex-col gap-0.5'>
              <span>{t('logistics.run.kpi.km')}</span>
              <span className='type-caption font-sans font-normal normal-case tracking-normal text-muted-foreground'>
                {t('logistics.run.kpi.kmScope')}
              </span>
            </span>
          }
          icon={RouteIcon}
          value={fmt.km(km)}
          delta={{
            value: formatDelta(((km - naiveKm) / naiveKm) * 100, { maximumFractionDigits: 0 }),
            direction: 'down',
            positive: true,
          }}
          comparison={t('logistics.run.kpi.vsNaive')}
        />
      </KpiGrid>
      <div className='grid items-start gap-4 xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]'>
        <MapPanel
          mode='routes'
          routes={routes}
          highlightedRouteId={focused ?? selected}
          onHighlightRoute={setFocused}
          selectedRouteId={selected}
          view={view}
          onViewChange={setView}
          height={560}
          label={t('logistics.run.mapLabel', { date: '20 lis 2026' })}
          onRouteSelect={setSelected}
        />
        <RunTripsSection
          trips={DEMO_TRIPS}
          focusedId={focused}
          selectedId={selected}
          onFocus={setFocused}
          onOpen={setSelected}
          view={view}
          onViewChange={setView}
        />
      </div>
    </div>
  );
}

export default {
  title: 'Plan result map',
  Component: PlanResultMap,
};
