/**
 * Route palette (`--route-1…8`, Figma variables route/1…8). Colour is never the only signal — every
 * route mark also carries its number (RouteLegendItem, MapPanel markers, TruckLoadPlan pallets).
 */
export type RouteNumber = 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8;

/** Static class lists so Tailwind generates every utility. */
const ROUTE_BG = [
  'bg-route-1',
  'bg-route-2',
  'bg-route-3',
  'bg-route-4',
  'bg-route-5',
  'bg-route-6',
  'bg-route-7',
  'bg-route-8',
] as const;

/** Wraps any positive integer into 1…8 (route 9 reuses colour 1, its number still differs). */
export function routeSlot(route: number): RouteNumber {
  const n = Math.max(1, Math.floor(route));
  return (((n - 1) % 8) + 1) as RouteNumber;
}

/** `bg-route-N` utility for a route/stop number. */
export function routeBgClass(route: number): string {
  return ROUTE_BG[routeSlot(route) - 1] ?? ROUTE_BG[0];
}

/** CSS colour reference usable in inline styles and SVG (`fill`/`stroke` via `style`). */
export function routeColorVar(route: number): string {
  return `var(--route-${routeSlot(route)})`;
}

/**
 * Dotted out-and-back between the depot and the first or last stop. Customer legs stay solid so this
 * pattern only means "the kilometres that leave the stops and come back to the base".
 */
export const DEPOT_LEG_DASH = '2 7';

/** Straight stop-to-stop chord used when the road polyline is missing. Longer gaps than the depot dots. */
export const STRAIGHT_LEG_DASH = '8 6';

/** Straight depot chord: the depot dots, then a longer gap, so it is not read as a road back to the base. */
export const STRAIGHT_DEPOT_DASH = '2 3 8 5';
