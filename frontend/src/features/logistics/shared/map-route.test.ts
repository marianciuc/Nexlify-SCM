import { describe, expect, it } from 'vitest';

import type { PlanTrip } from '@/api/logistics';

import {
  applyTripGeometry,
  buildRouteLegs,
  collectRouteDepots,
  straightFallbackRoads,
  tripsToMapRoutes,
} from './map-route';

function trip(overrides: Partial<PlanTrip> = {}): PlanTrip {
  return {
    id: 'TR-2105',
    route: 5,
    vehicleType: 'SEMI',
    plate: 'WZ 7261A',
    driver: null,
    km: 726,
    durationMin: 640,
    cost: 4120,
    weightKg: 1,
    weightCapacityKg: 2,
    ldm: 1,
    ldmCapacity: 2,
    stops: [
      {
        seq: 1,
        kind: 'PICKUP',
        company: 'Elektro-Hurt Warszawa',
        windowFrom: '06:00',
        windowTo: '08:00',
        eta: '06:15',
        pallets: 1,
        lat: 52.292,
        lng: 21.028,
      },
      {
        seq: 2,
        kind: 'DELIVERY',
        company: 'Hotel Radisson Kraków',
        windowFrom: '10:00',
        windowTo: '14:00',
        eta: '10:40',
        pallets: 1,
        lat: 50.067,
        lng: 19.945,
      },
      {
        seq: 3,
        kind: 'DELIVERY',
        company: 'Market Katowice',
        windowFrom: '12:00',
        windowTo: '16:00',
        eta: '12:20',
        pallets: 1,
        lat: 50.2649,
        lng: 19.0238,
      },
    ],
    slots: [],
    costShares: [],
    ...overrides,
  };
}

const WAW = { code: 'WAW1', name: 'WAW1 · Warszawa', lat: 52.3069, lng: 21.0333 };
const SZC = { code: 'SZC1', name: 'SZC1 · Szczecin', lat: 53.4129, lng: 14.5869 };

describe('tripsToMapRoutes', () => {
  it('passes the depot into the map route so the drawn path can include the return', () => {
    const [route] = tripsToMapRoutes([trip({ depot: WAW })]);

    expect(route?.depot).toEqual({
      id: 'WAW1',
      name: 'WAW1 · Warszawa',
      lat: 52.3069,
      lng: 21.0333,
    });
    expect(route?.km).toBe(726);
    expect(route?.name).toBe('TR-2105 · WZ 7261A');
    expect(route?.stops.map(s => s.kind)).toEqual(['PICKUP', 'DELIVERY', 'DELIVERY']);
    expect(route?.stops.map(s => s.id)).toEqual(['TR-2105-1', 'TR-2105-2', 'TR-2105-3']);
  });

  it('omits the depot when the trip has no base coordinates', () => {
    const [missing, explicitNull] = tripsToMapRoutes([trip(), trip({ id: 'TR-1', depot: null })]);

    expect(missing?.depot).toBeUndefined();
    expect(explicitNull?.depot).toBeUndefined();
  });
});

function onlyRoute(trips: PlanTrip[]) {
  const route = tripsToMapRoutes(trips)[0];
  if (!route) throw new Error('expected a route');
  return route;
}

describe('buildRouteLegs', () => {
  const route = onlyRoute([trip({ depot: WAW })]);

  it('draws the depot outbound and the return, and keeps stop-to-stop solid', () => {
    const legs = buildRouteLegs(route);

    expect(legs.map(leg => leg.kind)).toEqual(['outbound', 'between', 'between', 'return']);
    expect(legs.map(leg => leg.dashed)).toEqual([true, false, false, true]);
    expect(legs[0]).toMatchObject({
      from: { lat: WAW.lat, lng: WAW.lng },
      to: { lat: 52.292, lng: 21.028 },
    });
    expect(legs[1]).toMatchObject({
      from: { lat: 52.292, lng: 21.028 },
      to: { lat: 50.067, lng: 19.945 },
    });
    expect(legs[2]).toMatchObject({
      from: { lat: 50.067, lng: 19.945 },
      to: { lat: 50.2649, lng: 19.0238 },
    });
    expect(legs[3]).toMatchObject({
      from: { lat: 50.2649, lng: 19.0238 },
      to: { lat: WAW.lat, lng: WAW.lng },
    });
  });

  it('with one stop still closes the loop at the depot', () => {
    const first = trip().stops[0];
    if (!first) throw new Error('expected a stop');
    const single = onlyRoute([trip({ depot: WAW, stops: [first] })]);

    expect(buildRouteLegs(single).map(leg => leg.kind)).toEqual(['outbound', 'return']);
  });

  it('without a depot only connects the stops', () => {
    const bare = onlyRoute([trip()]);
    const legs = buildRouteLegs(bare);

    expect(legs.every(leg => leg.kind === 'between' && !leg.dashed)).toBe(true);
    expect(legs).toHaveLength(2);
  });

  it('returns no legs when the trip has no stops', () => {
    const empty = onlyRoute([trip({ depot: WAW, stops: [] })]);

    expect(buildRouteLegs(empty)).toEqual([]);
  });
});

describe('applyTripGeometry', () => {
  it('replaces chords with the road polyline and keeps a failed leg straight', () => {
    const route = onlyRoute([trip({ depot: WAW })]);
    const [withRoads] = applyTripGeometry([route], {
      trips: [
        {
          id: route.id,
          profile: 'truck',
          legs: [
            {
              kind: 'outbound',
              road: true,
              points: [
                { lat: WAW.lat, lng: WAW.lng },
                { lat: 52.1, lng: 20.4 },
                { lat: 52.292, lng: 21.028 },
              ],
            },
            {
              kind: 'between',
              road: false,
              points: [
                { lat: 52.292, lng: 21.028 },
                { lat: 50.067, lng: 19.945 },
              ],
            },
          ],
        },
      ],
    });

    expect(withRoads?.roads?.[0]?.road).toBe(true);
    expect(withRoads?.roads?.[0]?.points[1]).toEqual({ lat: 52.1, lng: 20.4 });
    expect(withRoads?.roads?.[0]?.points).toHaveLength(3);
    expect(withRoads?.roads?.[1]).toMatchObject({ road: false });
    expect(withRoads?.km).toBe(726);
  });

  it('marks every chord as not a road when geometry failed for the run', () => {
    const route = onlyRoute([trip({ depot: WAW })]);
    const [fallback] = [route].map(straightFallbackRoads);

    expect(fallback?.roads?.every(leg => !leg.road)).toBe(true);
    expect(fallback?.roads?.map(leg => leg.kind)).toEqual(['outbound', 'between', 'between', 'return']);
    expect(fallback?.roads?.[0]?.points).toEqual([
      { lat: WAW.lat, lng: WAW.lng },
      { lat: 52.292, lng: 21.028 },
    ]);
  });

  it('leaves the route unchanged when geometry has not arrived', () => {
    const route = onlyRoute([trip({ depot: WAW })]);

    expect(applyTripGeometry([route], undefined)[0]?.roads).toBeUndefined();
  });
});

describe('collectRouteDepots', () => {
  it('draws one marker per base when several trips share it', () => {
    const routes = tripsToMapRoutes([
      trip({ id: 'TR-1', route: 1, depot: SZC }),
      trip({ id: 'TR-2', route: 2, depot: SZC }),
      trip({ id: 'TR-5', route: 5, depot: WAW }),
    ]);

    expect(collectRouteDepots(routes)).toEqual([
      { id: 'SZC1', name: 'SZC1 · Szczecin', lat: SZC.lat, lng: SZC.lng },
      { id: 'WAW1', name: 'WAW1 · Warszawa', lat: WAW.lat, lng: WAW.lng },
    ]);
  });
});

