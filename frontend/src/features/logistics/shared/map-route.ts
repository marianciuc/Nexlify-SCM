import type { PlanTrip } from '@/api/logistics';
import type { MapDepot, MapRoute } from '@/components/domain/logistics';

export type RouteLegKind = 'outbound' | 'between' | 'return';

/** One drawn segment. Depot legs are dashed; stop-to-stop legs are solid (with the route's own dash). */
export interface RouteLeg {
  kind: RouteLegKind;
  dashed: boolean;
  from: { lat: number; lng: number };
  to: { lat: number; lng: number };
}

/**
 * Plan trips → MapPanel routes. The depot is the vehicle base: planned km includes the leg out to the
 * first stop and the leg back from the last stop, so the map has to draw both.
 */
export function tripsToMapRoutes(trips: PlanTrip[]): MapRoute[] {
  return trips.map(trip => ({
    id: trip.id,
    number: trip.route,
    name: `${trip.id} · ${trip.plate}`,
    km: trip.km,
    depot: trip.depot
      ? { id: trip.depot.code, name: trip.depot.name, lat: trip.depot.lat, lng: trip.depot.lng }
      : undefined,
    stops: trip.stops.map(s => ({
      id: `${trip.id}-${s.seq}`,
      name: s.company,
      lat: s.lat,
      lng: s.lng,
      eta: s.eta,
      kind: s.kind,
    })),
  }));
}

/** Ordered legs of one route, including the depot out-and-back when the base coordinates are known. */
export function buildRouteLegs(route: Pick<MapRoute, 'depot' | 'stops'>): RouteLeg[] {
  const stops = route.stops;
  if (stops.length === 0) return [];
  const first = stops[0];
  const last = stops[stops.length - 1];
  if (!first || !last) return [];
  const legs: RouteLeg[] = [];
  const depot = route.depot;
  if (depot) {
    legs.push({ kind: 'outbound', dashed: true, from: depot, to: first });
  }
  for (let i = 0; i < stops.length - 1; i++) {
    const from = stops[i];
    const to = stops[i + 1];
    if (from && to) legs.push({ kind: 'between', dashed: false, from, to });
  }
  if (depot) {
    legs.push({ kind: 'return', dashed: true, from: last, to: depot });
  }
  return legs;
}

/** One marker per base. Trips that share a depot (same code, or the same point) keep a single pin. */
export function collectRouteDepots(routes: MapRoute[]): MapDepot[] {
  const seen = new Set<string>();
  const depots: MapDepot[] = [];
  for (const route of routes) {
    const depot = route.depot;
    if (!depot) continue;
    const key = depot.id ?? `${depot.lat.toFixed(4)},${depot.lng.toFixed(4)}`;
    if (seen.has(key)) continue;
    seen.add(key);
    depots.push({
      id: key,
      name: depot.name ?? key,
      lat: depot.lat,
      lng: depot.lng,
    });
  }
  return depots;
}
