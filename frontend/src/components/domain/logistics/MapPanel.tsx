import { createColumnHelper } from '@tanstack/react-table';
import L from 'leaflet';
import {
  Columns3,
  Loader,
  Map as MapIcon,
  MapPin,
  Minus,
  Plus,
  Truck,
  Warehouse,
} from 'lucide-react';
import * as React from 'react';
import { createPortal } from 'react-dom';
import { useTranslation } from 'react-i18next';

import { DataTable } from '@/components/data/DataTable';
import { TextCell } from '@/components/data/DataTableCells';
import { SegmentedFilter } from '@/components/data/SegmentedFilter';
import { Button } from '@/components/ui/button';
import { buildRouteLegs, collectRouteDepots } from '@/features/logistics/shared/map-route';
import { EMPTY_VALUE } from '@/lib/format';
import { cn } from '@/lib/utils';

import { MapLegend } from './MapLegend';
import {
  DEPOT_LEG_DASH,
  STRAIGHT_DEPOT_DASH,
  STRAIGHT_LEG_DASH,
  routeBgClass,
  routeColorVar,
} from './route-colors';

/** Figma MapPanel `Mode`. */
export type MapPanelMode = 'routes' | 'vehicles' | 'single' | 'loading' | 'tilesUnavailable';
export type MapPanelView = 'map' | 'table';

export interface LatLng {
  lat: number;
  lng: number;
}

export interface MapRouteStop extends LatLng {
  id: string;
  name: string;
  /** Preformatted ETA / window, e.g. `10:40`. */
  eta?: string;
  /** Pickup is a disc, delivery a square — the number is on both. */
  kind?: 'PICKUP' | 'DELIVERY';
}

export interface MapRoute {
  id: string;
  /** Route number 1…8 (colour route/N + number on every stop). */
  number: number;
  /** e.g. `TR-0411 · WX 12341`. */
  name: string;
  /** Trip length in km, including the return to the depot. */
  km?: number;
  /** Preformatted length for the legend, e.g. `726 km`. */
  detail?: string;
  depot?: LatLng & { id?: string; name?: string };
  stops: MapRouteStop[];
  /**
   * Per-leg polylines from GraphHopper, same order as the depot out, the stops and the depot back.
   * Absent while geometry is still loading. `road: false` is the straight chord.
   */
  roads?: {
    kind: 'outbound' | 'between' | 'return';
    road: boolean;
    points: LatLng[];
  }[];
}

export interface MapVehicle extends LatLng {
  id: string;
  /** e.g. `WX 12342`. */
  name: string;
  /** Route number for the colour. */
  route?: number;
  /** Second line, e.g. `TR-0412 · 62 km/h`. */
  detail?: string;
  eta?: string;
}

export interface MapDelivery {
  path: LatLng[];
  vehicle?: LatLng & { name?: string };
  /** `title` replaces the default "ETA {eta}" heading of the pin tooltip (e.g. an address name on SCR-805). */
  destination: LatLng & { name: string; eta: string; detail?: string; title?: string };
  /** Colour of the path (default route 1). */
  route?: number;
  /** `false` when the path is a straight chord because road geometry was unavailable. */
  road?: boolean;
}

/** Extra depot / base marker (warehouse icon), e.g. SCR-412 Bazy. */
export interface MapDepot extends LatLng {
  id: string;
  name: string;
  detail?: string;
}

/** Service zone drawn as a circle around a point, e.g. the "Dostawa własna" radius around the depot. */
export interface MapZone extends LatLng {
  id: string;
  /** Circle radius in metres. */
  radiusMeters: number;
  name: string;
}

export interface MapPanelProps {
  mode: MapPanelMode;
  /** Zone circles drawn in every map mode (the map fits them) and listed in the table view. */
  zones?: MapZone[];
  /** Depot markers drawn in every map mode and listed in the table view. */
  depots?: MapDepot[];
  routes?: MapRoute[];
  vehicles?: MapVehicle[];
  delivery?: MapDelivery;
  /** Routes toggled off in the legend (RouteLegendItem Hidden). */
  hiddenRouteIds?: string[];
  /** Route hovered in the legend or the trip list. Others are muted. */
  highlightedRouteId?: string | null;
  /** Hover of a legend chip or a trip row. */
  onHighlightRoute?: (routeId: string | null) => void;
  /** Selected trip: the map fits this route. Hover still highlights without moving the frame. */
  selectedRouteId?: string | null;
  /** Controlled Map/Table view. */
  view?: MapPanelView;
  defaultView?: MapPanelView;
  onViewChange?: (view: MapPanelView) => void;
  /** Canvas height in px (Figma 440). */
  height?: number;
  /** Tile URL template (OSM by default). */
  tileUrl?: string;
  /** Called once when tiles keep failing — the panel then shows TilesUnavailable by itself. */
  onTilesUnavailable?: () => void;
  /** Accessible name of the map region, e.g. "Plan tras na 25.11". */
  label?: string;
  /** Mode=Routes: clicking a route line or stop marker selects the route (e.g. opens DRW-401). */
  onRouteSelect?: (routeId: string) => void;
  className?: string;
}

const NO_ROUTES: MapRoute[] = [];
const NO_VEHICLES: MapVehicle[] = [];
const NO_DEPOTS: MapDepot[] = [];
const NO_ZONES: MapZone[] = [];
const NO_HIDDEN: string[] = [];
const OSM_TILES = 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png';
const TILE_FAILURE_LIMIT = 3;

interface TableRow {
  id: string;
  route?: number;
  routeName?: string;
  stop?: number;
  name: string;
  eta?: string;
  detail?: string;
}

function toRows(
  mode: MapPanelMode,
  routes: MapRoute[],
  vehicles: MapVehicle[],
  delivery: MapDelivery | undefined,
  hidden: Set<string>,
  labels: { pickup: string; delivery: string; depotOut: string; depotBack: string }
): TableRow[] {
  if (mode === 'vehicles') {
    return vehicles.map(v => ({
      id: v.id,
      route: v.route,
      name: v.name,
      eta: v.eta,
      detail: v.detail,
    }));
  }
  if (mode === 'single') {
    if (!delivery) return [];
    const d = delivery.destination;
    return [
      {
        id: 'destination',
        route: delivery.route ?? 1,
        routeName: delivery.vehicle?.name,
        name: d.name,
        eta: d.eta,
        detail: d.detail,
      },
    ];
  }
  return routes
    .filter(r => !hidden.has(r.id))
    .flatMap(r => {
      const stops = r.stops.map((s, i) => ({
        id: `${r.id}:${s.id}`,
        route: r.number,
        routeName: r.name,
        stop: i + 1,
        name: s.name,
        eta: s.eta,
        detail:
          s.kind === 'PICKUP' ? labels.pickup : s.kind === 'DELIVERY' ? labels.delivery : undefined,
      }));
      if (!r.depot) return stops;
      const name = r.depot.name ?? labels.depotOut;
      return [
        {
          id: `${r.id}:depot-out`,
          route: r.number,
          routeName: r.name,
          name,
          detail: labels.depotOut,
        },
        ...stops,
        {
          id: `${r.id}:depot-back`,
          route: r.number,
          routeName: r.name,
          name,
          detail: labels.depotBack,
        },
      ];
    });
}

/** Marker content rendered through a React portal into Leaflet's divIcon element. */
interface MarkerPortal {
  key: string;
  el: HTMLElement;
  node: React.ReactNode;
}

function divIcon(el: HTMLElement, size: number, anchor: 'center' | 'bottom' = 'center') {
  return L.divIcon({
    html: el,
    className: 'ops-map-marker',
    iconSize: [size, size],
    iconAnchor: anchor === 'center' ? [size / 2, size / 2] : [size / 2, size],
  });
}

function escapeHtml(text: string): string {
  return text.replace(
    /[&<>"']/g,
    c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c] as string
  );
}

/**
 * Map panel (Figma MapPanel 19:2703): Leaflet + OSM with routes in route/1…8 and numbered stops,
 * vehicles, or a single delivery with ETA. Always has the Mapa/Tabela switch — the table shows the
 * same data (84: "Pokaż jako tabelę", WCAG 1.1.1). Loading and TilesUnavailable fall back to the table.
 */
export function MapPanel({
  mode,
  routes = NO_ROUTES,
  vehicles = NO_VEHICLES,
  depots = NO_DEPOTS,
  zones = NO_ZONES,
  delivery,
  hiddenRouteIds = NO_HIDDEN,
  highlightedRouteId = null,
  onHighlightRoute,
  selectedRouteId = null,
  view: viewProp,
  defaultView = 'map',
  onViewChange,
  height = 440,
  tileUrl = OSM_TILES,
  onTilesUnavailable,
  label,
  onRouteSelect,
  className,
}: MapPanelProps) {
  const { t } = useTranslation();
  const onRouteSelectRef = React.useRef(onRouteSelect);
  onRouteSelectRef.current = onRouteSelect;
  const [legendHover, setLegendHover] = React.useState<string | null>(null);
  const activeHighlight = highlightedRouteId ?? legendHover;
  const highlightRoute = (id: string | null) => {
    setLegendHover(id);
    onHighlightRoute?.(id);
  };
  const selectable = onRouteSelect !== undefined;
  const [innerView, setInnerView] = React.useState<MapPanelView>(defaultView);
  const view = viewProp ?? innerView;
  const setView = (next: MapPanelView) => {
    if (viewProp === undefined) setInnerView(next);
    onViewChange?.(next);
  };

  const [tilesFailed, setTilesFailed] = React.useState(false);
  const effectiveMode: MapPanelMode = tilesFailed && mode !== 'loading' ? 'tilesUnavailable' : mode;
  const showMap =
    view === 'map' &&
    (effectiveMode === 'routes' || effectiveMode === 'vehicles' || effectiveMode === 'single');

  const hidden = React.useMemo(() => new Set(hiddenRouteIds), [hiddenRouteIds]);
  const containerRef = React.useRef<HTMLDivElement>(null);
  const mapRef = React.useRef<L.Map | null>(null);
  const [mapReady, setMapReady] = React.useState(0);
  const [portals, setPortals] = React.useState<MarkerPortal[]>([]);
  const tilesUnavailableRef = React.useRef(onTilesUnavailable);
  tilesUnavailableRef.current = onTilesUnavailable;

  // Map instance + tiles (re-created when the map view is shown again).
  React.useEffect(() => {
    if (!showMap || !containerRef.current) return;
    const map = L.map(containerRef.current, {
      center: [52.1, 19.4],
      zoom: 6,
      zoomControl: false,
      attributionControl: false,
      scrollWheelZoom: false,
    });
    mapRef.current = map;
    let loaded = 0;
    let failed = 0;
    L.tileLayer(tileUrl, { maxZoom: 19 })
      .on('tileload', () => {
        loaded += 1;
      })
      .on('tileerror', () => {
        failed += 1;
        if (loaded === 0 && failed === TILE_FAILURE_LIMIT) {
          setTilesFailed(true);
          tilesUnavailableRef.current?.();
        }
      })
      .addTo(map);
    setMapReady(n => n + 1);
    return () => {
      map.remove();
      mapRef.current = null;
      setPortals([]);
    };
  }, [showMap, tileUrl]);

  // Data layers.
  React.useEffect(() => {
    const map = mapRef.current;
    if (!map || !showMap) return;
    const group = L.layerGroup().addTo(map);
    const next: MarkerPortal[] = [];

    const addPortal = (key: string, node: React.ReactNode) => {
      const el = document.createElement('span');
      next.push({ key, el, node });
      return el;
    };
    const tintLine = (line: L.Polyline, route: number) => {
      const path = line.getElement() as SVGElement | undefined;
      if (path) path.style.stroke = routeColorVar(route);
    };

    if (effectiveMode === 'routes') {
      const visible = routes.filter(r => !hidden.has(r.id));
      const anyHighlighted =
        activeHighlight !== null && visible.some(r => r.id === activeHighlight);
      const drawLeg = (route: MapRoute, points: L.LatLngTuple[], dash?: string) => {
        const dim = anyHighlighted && route.id !== activeHighlight;
        const emphasized = route.id === activeHighlight;
        const dashed = Boolean(dash);
        let weight = 3;
        if (dashed) weight = emphasized ? 4 : 2.5;
        else if (emphasized) weight = 5;
        const casing = L.polyline(points, {
          weight: weight + (dashed ? 3 : 4),
          opacity: dim ? 0.2 : 0.9,
          lineCap: 'round',
          lineJoin: 'round',
          interactive: false,
          ...(dash ? { dashArray: dash } : {}),
        }).addTo(group);
        const casingPath = casing.getElement() as SVGElement | undefined;
        if (casingPath) casingPath.style.stroke = 'var(--card)';
        const line = L.polyline(points, {
          weight,
          opacity: dim ? 0.35 : 1,
          lineCap: 'round',
          lineJoin: 'round',
          ...(dash ? { dashArray: dash } : {}),
          interactive: selectable,
        }).addTo(group);
        if (selectable) line.on('click', () => onRouteSelectRef.current?.(route.id));
        tintLine(line, route.number);
        if (emphasized) line.bringToFront();
      };
      for (const route of visible) {
        const dim = anyHighlighted && route.id !== activeHighlight;
        const emphasized = route.id === activeHighlight;
        if (route.roads && route.roads.length > 0) {
          for (const leg of route.roads) {
            if (leg.points.length < 2) continue;
            const depot = leg.kind !== 'between';
            const dash = leg.road
              ? depot
                ? DEPOT_LEG_DASH
                : undefined
              : depot
                ? STRAIGHT_DEPOT_DASH
                : STRAIGHT_LEG_DASH;
            drawLeg(
              route,
              leg.points.map(p => [p.lat, p.lng] as L.LatLngTuple),
              dash
            );
          }
        } else {
          const through = route.stops.map(s => [s.lat, s.lng] as L.LatLngTuple);
          if (through.length >= 2) drawLeg(route, through);
          for (const leg of buildRouteLegs(route)) {
            if (!leg.dashed) continue;
            drawLeg(
              route,
              [
                [leg.from.lat, leg.from.lng],
                [leg.to.lat, leg.to.lng],
              ],
              DEPOT_LEG_DASH
            );
          }
        }
        route.stops.forEach((stop, i) => {
          const kind =
            stop.kind === 'PICKUP'
              ? t('ops.map.pickup')
              : stop.kind === 'DELIVERY'
                ? t('ops.map.delivery')
                : '';
          const title = t('ops.map.stopMarker', {
            route: route.number,
            stop: i + 1,
            kind: kind ? `, ${kind}` : '',
            name: stop.name,
          });
          const el = addPortal(
            `${route.id}:${stop.id}`,
            <span
              className={cn(
                'flex size-5 items-center justify-center border-2 border-background text-xs font-medium text-primary-foreground shadow-xs',
                stop.kind === 'DELIVERY' ? 'rounded-sm' : 'rounded-full',
                routeBgClass(route.number),
                dim && 'opacity-40'
              )}
            >
              {i + 1}
            </span>
          );
          const marker = L.marker([stop.lat, stop.lng], {
            icon: divIcon(el, 20),
            title,
            alt: title,
            keyboard: true,
            zIndexOffset: emphasized ? 500 : 0,
          }).addTo(group);
          if (selectable) marker.on('click keypress', () => onRouteSelectRef.current?.(route.id));
        });
      }
      for (const depot of collectRouteDepots(visible)) {
        const title = t('ops.map.depotMarker', { name: depot.name });
        const el = addPortal(
          `route-depot-${depot.id}`,
          <span className='flex size-6 items-center justify-center rounded-md border-2 border-background bg-foreground text-background shadow-xs'>
            <Warehouse className='size-3.5' aria-hidden />
          </span>
        );
        L.marker([depot.lat, depot.lng], {
          icon: divIcon(el, 24),
          title,
          alt: title,
          keyboard: true,
          zIndexOffset: 1000,
        }).addTo(group);
      }
    }

    if (effectiveMode === 'vehicles') {
      for (const v of vehicles) {
        const title = t('ops.map.vehicleMarker', { name: v.name });
        const el = addPortal(
          v.id,
          <span
            className={cn(
              'flex size-8 items-center justify-center rounded-full border-2 border-background text-primary-foreground shadow-sm',
              routeBgClass(v.route ?? 1)
            )}
          >
            <Truck className='size-4' aria-hidden />
          </span>
        );
        L.marker([v.lat, v.lng], { icon: divIcon(el, 32), title, alt: title, keyboard: true })
          .bindTooltip(escapeHtml([v.name, v.detail].filter(Boolean).join(' · ')), {
            direction: 'top',
            offset: [0, -16],
          })
          .addTo(group);
      }
    }

    if (effectiveMode === 'single' && delivery) {
      const route = delivery.route ?? 1;
      const pts = delivery.path.map(p => [p.lat, p.lng] as L.LatLngTuple);
      const line = L.polyline(pts, {
        weight: 3,
        lineCap: 'round',
        interactive: false,
        ...(delivery.road === false ? { dashArray: STRAIGHT_LEG_DASH } : {}),
      }).addTo(group);
      tintLine(line, route);
      if (delivery.vehicle) {
        const title = t('ops.map.vehicleMarker', { name: delivery.vehicle.name ?? '' });
        const el = addPortal(
          'vehicle',
          <span
            className={cn(
              'flex size-8 items-center justify-center rounded-full border-2 border-background text-primary-foreground shadow-sm',
              routeBgClass(route)
            )}
          >
            <Truck className='size-4' aria-hidden />
          </span>
        );
        L.marker([delivery.vehicle.lat, delivery.vehicle.lng], {
          icon: divIcon(el, 32),
          title,
          alt: title,
        }).addTo(group);
      }
      const d = delivery.destination;
      const title = t('ops.map.destination', { name: d.name });
      const el = addPortal(
        'destination',
        <span className='flex size-7 items-end justify-center text-destructive'>
          <MapPin className='size-7 fill-background' aria-hidden />
        </span>
      );
      L.marker([d.lat, d.lng], {
        icon: divIcon(el, 28, 'bottom'),
        title,
        alt: title,
        zIndexOffset: 1000,
      })
        .bindTooltip(
          `<span class="type-body-strong block">${escapeHtml(d.title ?? `ETA ${d.eta}`)}</span>${d.detail ? `<span class="type-caption block text-muted-foreground">${escapeHtml(d.detail)}</span>` : ''}`,
          { permanent: true, direction: 'top', offset: [0, -30], className: 'ops-map-tooltip' }
        )
        .addTo(group);
    }

    for (const z of zones) {
      L.circle([z.lat, z.lng], {
        radius: z.radiusMeters,
        weight: 2,
        fillOpacity: 0.08,
        interactive: false,
        className: 'ops-map-zone',
      }).addTo(group);
    }

    for (const d of depots) {
      const el = addPortal(
        `depot-${d.id}`,
        <span className='flex size-6 items-center justify-center rounded-md bg-foreground text-background shadow-xs'>
          <Warehouse className='size-3.5' aria-hidden />
        </span>
      );
      L.marker([d.lat, d.lng], {
        icon: divIcon(el, 24),
        title: d.name,
        alt: d.name,
        keyboard: true,
      })
        .bindTooltip(escapeHtml([d.name, d.detail].filter(Boolean).join(' · ')), {
          direction: 'top',
          offset: [0, -14],
        })
        .addTo(group);
    }

    setPortals(next);
    return () => {
      group.remove();
    };
  }, [
    mapReady,
    showMap,
    effectiveMode,
    routes,
    vehicles,
    depots,
    zones,
    delivery,
    hidden,
    activeHighlight,
    selectable,
    t,
  ]);

  // Fit the whole plan on load, and the selected trip when one is open. Hover does not move the frame.
  const boundsKey = `${selectedRouteId ?? '*'}|${hiddenRouteIds.join(',')}|${routes
    .map(
      r =>
        `${r.id}:${r.depot?.lat ?? ''}:${r.depot?.lng ?? ''}:${r.stops.length}:${
          r.roads?.reduce((n, leg) => n + leg.points.length, 0) ?? 0
        }`
    )
    .join(';')}|${vehicles.length}|${depots.length}|${zones.map(z => `${z.lat}:${z.lng}:${z.radiusMeters}`).join(',')}|${delivery ? delivery.path.length : ''}`;
  React.useEffect(() => {
    const map = mapRef.current;
    if (!map || !showMap) return;
    const pts: L.LatLngTuple[] = [];
    if (effectiveMode === 'routes') {
      const selected = selectedRouteId
        ? routes.find(r => r.id === selectedRouteId && !hidden.has(r.id))
        : undefined;
      const source = selected ? [selected] : routes.filter(r => !hidden.has(r.id));
      for (const route of source) {
        if (route.depot) pts.push([route.depot.lat, route.depot.lng]);
        for (const stop of route.stops) pts.push([stop.lat, stop.lng]);
        for (const leg of route.roads ?? []) {
          for (const p of leg.points) pts.push([p.lat, p.lng]);
        }
      }
    } else if (effectiveMode === 'vehicles') {
      for (const v of vehicles) pts.push([v.lat, v.lng]);
    } else if (effectiveMode === 'single' && delivery) {
      for (const p of delivery.path) pts.push([p.lat, p.lng]);
      pts.push([delivery.destination.lat, delivery.destination.lng]);
      if (delivery.vehicle) pts.push([delivery.vehicle.lat, delivery.vehicle.lng]);
    }
    for (const d of depots) pts.push([d.lat, d.lng]);
    for (const z of zones) {
      const zoneBounds = L.latLng(z.lat, z.lng).toBounds(z.radiusMeters * 2);
      pts.push([zoneBounds.getNorth(), zoneBounds.getWest()], [zoneBounds.getSouth(), zoneBounds.getEast()]);
    }
    if (pts.length === 0) return;
    const zoomed = effectiveMode === 'routes' && selectedRouteId != null;
    const fit = () => {
      const current = mapRef.current;
      if (!current) return;
      current.invalidateSize();
      current.fitBounds(L.latLngBounds(pts), {
        // Clear of the Map/Tabela + zoom controls (top right), the legend (bottom) and the ETA card.
        paddingTopLeft: [28, effectiveMode === 'single' ? 96 : 52],
        paddingBottomRight: [96, effectiveMode === 'routes' ? 120 : 48],
        maxZoom: zoomed ? 14 : 13,
      });
    };
    fit();
    const frame = requestAnimationFrame(fit);
    return () => cancelAnimationFrame(frame);
    // boundsKey already folds the inputs that should move the frame.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mapReady, showMap, effectiveMode, boundsKey]);

  const rows = React.useMemo(
    () =>
      toRows(
        effectiveMode === 'tilesUnavailable' ? mode : effectiveMode,
        routes,
        vehicles,
        delivery,
        hidden,
        {
          pickup: t('ops.map.pickup'),
          delivery: t('ops.map.delivery'),
          depotOut: t('ops.map.depotOut'),
          depotBack: t('ops.map.depotBack'),
        }
      )
        .concat(depots.map(d => ({ id: `depot-${d.id}`, name: d.name, detail: d.detail })))
        .concat(zones.map(z => ({ id: `zone-${z.id}`, name: z.name }))),
    [effectiveMode, mode, routes, vehicles, depots, zones, delivery, hidden, t]
  );
  const columns = React.useMemo(() => {
    const col = createColumnHelper<TableRow>();
    return [
      col.accessor('route', {
        header: t('ops.map.col.route'),
        meta: { label: t('ops.map.col.route'), mobile: 'title' },
        cell: c =>
          c.row.original.route === undefined ? (
            <TextCell>{EMPTY_VALUE}</TextCell>
          ) : (
            <span className='flex items-center gap-2'>
              <span
                aria-hidden
                className={cn(
                  'type-caption-strong flex size-5 shrink-0 items-center justify-center rounded-full text-primary-foreground',
                  routeBgClass(c.row.original.route)
                )}
              >
                {c.row.original.route}
              </span>
              <span className='truncate'>{c.row.original.routeName ?? c.row.original.route}</span>
            </span>
          ),
      }),
      col.accessor('stop', {
        header: t('ops.map.col.stop'),
        meta: { type: 'number', label: t('ops.map.col.stop'), width: '128px' },
        cell: c => c.getValue() ?? EMPTY_VALUE,
      }),
      col.accessor('name', {
        header: effectiveMode === 'vehicles' ? t('ops.map.col.vehicle') : t('ops.map.col.name'),
        meta: { label: t('ops.map.col.name'), mobile: 'subtitle' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.accessor('detail', {
        header: t('ops.map.col.details'),
        meta: { label: t('ops.map.col.details') },
        cell: c => <TextCell>{c.getValue() ?? EMPTY_VALUE}</TextCell>,
      }),
      col.accessor('eta', {
        header: t('ops.map.col.eta'),
        meta: { type: 'number', label: t('ops.map.col.eta'), width: '120px', mobile: 'trailing' },
        cell: c => c.getValue() ?? EMPTY_VALUE,
      }),
    ];
  }, [t, effectiveMode]);

  const toggle = (
    <SegmentedFilter
      label={t('ops.map.viewLabel')}
      value={view}
      onValueChange={setView}
      options={[
        { value: 'map', label: t('ops.map.viewMap') },
        { value: 'table', label: t('ops.map.viewTable') },
      ]}
    />
  );

  if (view === 'table') {
    return (
      <div
        data-slot='map-panel'
        data-mode={effectiveMode}
        data-view='table'
        className={cn('flex flex-col gap-3', className)}
      >
        <div className='flex justify-end'>{toggle}</div>
        <DataTable
          label={label ?? t('ops.map.tableLabel')}
          columns={columns}
          data={rows}
          density='compact'
          loading={effectiveMode === 'loading'}
          // Only the columns the current data has (stops for routes, details for vehicles/delivery).
          columnVisibility={{
            stop: rows.some(r => r.stop !== undefined),
            detail: rows.some(r => r.detail !== undefined),
          }}
        />
      </div>
    );
  }

  return (
    <section
      data-slot='map-panel'
      data-mode={effectiveMode}
      data-view='map'
      aria-label={label ?? t('ops.map.mapLabel')}
      className={cn(
        'relative isolate overflow-hidden rounded-lg border border-border',
        // Leaflet's stylesheet is unlayered, so tooltip overrides need `!`.
        '[&_.ops-map-tooltip]:rounded-md! [&_.ops-map-tooltip]:border-border! [&_.ops-map-tooltip]:bg-popover! [&_.ops-map-tooltip]:px-3! [&_.ops-map-tooltip]:py-2! [&_.ops-map-tooltip]:font-sans! [&_.ops-map-tooltip]:text-popover-foreground! [&_.ops-map-tooltip]:shadow-md! [&_.ops-map-tooltip]:before:hidden',
        className
      )}
      style={{ height, background: 'var(--muted)' }}
    >
      {showMap && (
        <div
          ref={containerRef}
          className='absolute inset-0 z-0 dark:[&_.leaflet-tile-pane]:[filter:invert(1)_hue-rotate(180deg)_brightness(0.85)_contrast(0.9)]'
          style={{ background: 'var(--muted)' }}
        />
      )}
      {portals.map(p => createPortal(p.node, p.el, p.key))}

      {effectiveMode === 'loading' && (
        <div
          role='status'
          className='type-body absolute inset-0 flex items-center justify-center gap-2 text-muted-foreground'
        >
          <Loader className='size-4 motion-safe:animate-spin' aria-hidden />
          {t('ops.map.loading')}
        </div>
      )}

      {effectiveMode === 'tilesUnavailable' && (
        <div
          role='status'
          className='absolute inset-0 flex flex-col items-center justify-center gap-2 px-6 text-center'
        >
          <MapIcon className='size-7 text-muted-foreground' aria-hidden />
          <p className='type-heading-3 text-foreground'>{t('ops.map.unavailableTitle')}</p>
          <p className='type-body text-muted-foreground'>{t('ops.map.unavailableBody')}</p>
          <Button
            variant='outline'
            size='sm'
            className='mt-1 text-sm'
            onClick={() => setView('table')}
          >
            <Columns3 aria-hidden />
            {t('ops.map.showTable')}
          </Button>
        </div>
      )}

      {effectiveMode !== 'tilesUnavailable' && (
        <div className='absolute top-3 right-3 z-[1000] flex flex-col items-end gap-3'>
          {toggle}
          {showMap && (
            <div className='flex flex-col overflow-hidden rounded-md border border-border bg-background shadow-xs'>
              <button
                type='button'
                aria-label={t('ops.map.zoomIn')}
                onClick={() => mapRef.current?.zoomIn()}
                className='flex size-8 cursor-pointer items-center justify-center text-foreground outline-none hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset'
              >
                <Plus className='size-4' aria-hidden />
              </button>
              <button
                type='button'
                aria-label={t('ops.map.zoomOut')}
                onClick={() => mapRef.current?.zoomOut()}
                className='flex size-8 cursor-pointer items-center justify-center border-t border-border text-foreground outline-none hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset'
              >
                <Minus className='size-4' aria-hidden />
              </button>
            </div>
          )}
        </div>
      )}

      {showMap && effectiveMode === 'routes' && routes.length > 0 ? (
        <MapLegend
          routes={routes.filter(r => !hidden.has(r.id))}
          highlightedId={activeHighlight}
          selectedId={selectedRouteId}
          onHighlight={highlightRoute}
          onSelect={id => onRouteSelectRef.current?.(id)}
        />
      ) : null}

      <p className='type-caption pointer-events-none absolute right-2 bottom-1 z-[1000] text-muted-foreground'>
        {t('ops.map.attribution')}
      </p>
    </section>
  );
}
