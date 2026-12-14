import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

// ================================================================ SCR-301 Magazyny / DLG-301 Magazyn
// TODO(api): no warehouse master-data endpoints in the backend yet; fixture mode serves the Figma demo data.

export interface SellerWarehouse {
  /** = code (used in document numbering, immutable after the first document). */
  id: string;
  code: string;
  name: string;
  /** Street + city, as typed (`ul. Gdańska 14, Szczecin`). */
  address: string;
  /** `null` = geocoding failed (422 GEO_MISSING) and no pin was set. */
  lat: number | null;
  lng: number | null;
  docks: number;
  /** `pn–pt 06:00–22:00`. */
  hours: string;
  /** Comma-separated zone codes (read-only: zones are managed in the locations panel). */
  zones: string;
  /** Stock value at cost, decimal string (💰). */
  stockValue: string;
  /** Fill rate 0–100. */
  fillPct: number;
}

export interface SellerWarehouseInput {
  /** Present when editing. */
  id?: string;
  code: string;
  name: string;
  address: string;
  docks: number;
  hours: string;
  /** Pin set by hand (DLG-301.02); wins over geocoding. */
  pin?: { lat: number; lng: number } | null;
}

const INITIAL_WAREHOUSES: SellerWarehouse[] = [
  {
    id: 'SZC1',
    code: 'SZC1',
    name: 'Magazyn Szczecin',
    address: 'ul. Gdańska 14, Szczecin',
    lat: 53.4106,
    lng: 14.5853,
    docks: 4,
    hours: 'pn–pt 06:00–22:00',
    zones: 'PRZYJĘCIA, A, C, D',
    stockValue: '184600.00',
    fillPct: 78,
  },
  {
    id: 'WAW1',
    code: 'WAW1',
    name: 'Magazyn Warszawa',
    address: 'ul. Annopol 3, Warszawa',
    lat: 52.3081,
    lng: 21.0234,
    docks: 2,
    hours: 'pn–pt 07:00–19:00',
    zones: 'PRZYJĘCIA, B, E',
    stockValue: '62300.00',
    fillPct: 54,
  },
  {
    id: 'POZ1',
    code: 'POZ1',
    name: 'Magazyn Poznań',
    address: 'ul. Gołężycka 27, Poznań',
    lat: 52.4421,
    lng: 16.9423,
    docks: 1,
    hours: 'pn–pt 07:00–15:00',
    zones: 'PRZYJĘCIA',
    stockValue: '18900.00',
    fillPct: 31,
  },
];

export const warehouseFixtures = createFixtureCollection<SellerWarehouse>(() => INITIAL_WAREHOUSES);

/** Fixture geocoder: city centres only — anything else needs a hand-set pin (422 GEO_MISSING). */
const CITY_CENTRES: Record<string, { lat: number; lng: number }> = {
  szczecin: { lat: 53.4285, lng: 14.5528 },
  warszawa: { lat: 52.2297, lng: 21.0122 },
  poznań: { lat: 52.4064, lng: 16.9252 },
  kraków: { lat: 50.0647, lng: 19.945 },
  gdańsk: { lat: 54.352, lng: 18.6466 },
  wrocław: { lat: 51.1079, lng: 17.0385 },
  łódź: { lat: 51.7592, lng: 19.456 },
};

function geocode(address: string): { lat: number; lng: number } | null {
  const lower = address.toLowerCase();
  const city = Object.keys(CITY_CENTRES).find(name => lower.includes(name));
  return city ? CITY_CENTRES[city]! : null;
}

export function useSellerWarehousesQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.warehouses(tenant), fixtureScenario()],
    queryFn: async (): Promise<SellerWarehouse[]> => {
      if (!fixturesEnabled()) return http<SellerWarehouse[]>('/api/v1/warehouses'); // TODO(api)
      return fixtureResponse(() => {
        const scenario = fixtureScenario();
        if (scenario === 'empty') return [];
        const all = warehouseFixtures.all();
        // SCR-301 X1: the last warehouse was saved without coordinates.
        return scenario === 'geoMissing'
          ? all.map(w => (w.code === 'POZ1' ? { ...w, lat: null, lng: null } : w))
          : all;
      });
    },
  });
}

export function useSaveSellerWarehouseMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: SellerWarehouseInput): Promise<SellerWarehouse> => {
      if (!fixturesEnabled()) {
        return http<SellerWarehouse>(
          input.id ? `/api/v1/warehouses/${encodeURIComponent(input.id)}` : '/api/v1/warehouses',
          { method: input.id ? 'PUT' : 'POST', body: input }
        ); // TODO(api)
      }
      return fixtureResponse(() => {
        const code = input.code.trim().toUpperCase();
        const existing = input.id ? warehouseFixtures.find(w => w.id === input.id) : undefined;
        if (!existing && warehouseFixtures.find(w => w.code === code)) {
          throw new ApiError({
            status: 409,
            code: 'WAREHOUSE_CODE_TAKEN',
            detail: 'Warehouse code already used',
            errors: [{ field: 'code', message: code }],
          });
        }
        const addressChanged = !existing || existing.address !== input.address.trim();
        const point =
          input.pin ??
          (fixtureScenario() === 'geoMissing'
            ? null
            : addressChanged
              ? geocode(input.address)
              : existing.lat !== null && existing.lng !== null
                ? { lat: existing.lat, lng: existing.lng }
                : geocode(input.address));
        if (!point) {
          throw new ApiError({ status: 422, code: 'GEO_MISSING', detail: 'Address not geocoded' });
        }
        const saved: SellerWarehouse = {
          id: existing?.id ?? code,
          code: existing?.code ?? code,
          name: input.name.trim(),
          address: input.address.trim(),
          lat: point.lat,
          lng: point.lng,
          docks: input.docks,
          hours: input.hours.trim(),
          zones: existing?.zones ?? 'PRZYJĘCIA',
          stockValue: existing?.stockValue ?? '0.00',
          fillPct: existing?.fillPct ?? 0,
        };
        if (existing)
          warehouseFixtures.update(
            w => w.id === existing.id,
            () => saved
          );
        else warehouseFixtures.set([...warehouseFixtures.all(), saved]);
        return saved;
      });
    },
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.warehouses(tenant) }),
  });
}
