import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';

import { createFixtureCollection, fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { batchFixtures } from './batches';

// ================================================================ Strefy i lokalizacje magazynu
// `/api/v1/inventory/warehouses/{id}/zones|locations`, `/batches/{id}/move` (LocationController).
// Managing the structure and moving a batch need the BIN_LOCATIONS plan feature (402 FEATURE_NOT_IN_PLAN otherwise).

export type ZoneKind = 'STORAGE' | 'RECEIVING' | 'SHIPPING' | 'QUARANTINE';
export const ZONE_KINDS: ZoneKind[] = ['STORAGE', 'RECEIVING', 'SHIPPING', 'QUARANTINE'];

export interface ZoneView {
  id: string;
  warehouseId: string;
  code: string;
  name: string;
  kind: ZoneKind;
}

export interface ZoneInput {
  /** Present when editing. */
  id?: string;
  warehouseId: string;
  code: string;
  name: string;
  kind: ZoneKind;
}

export interface LocationView {
  id: string;
  warehouseId: string;
  zoneId: string | null;
  zoneCode: string | null;
  code: string;
  active: boolean;
  isDefault: boolean;
}

export interface LocationInput {
  /** Present when editing. */
  id?: string;
  warehouseId: string;
  code: string;
  zoneId?: string | null;
  active?: boolean;
}

export interface Placement {
  batchId: string;
  locationId: string;
  location: string;
}

export const LOCATION_CODE = /^[A-Z0-9][A-Z0-9-]{0,31}$/;

// ---------------------------------------------------------------- fixtures

const zone = (
  warehouseId: string,
  code: string,
  name: string,
  kind: ZoneKind = 'STORAGE'
): ZoneView => ({
  id: `${warehouseId}-${code}`,
  warehouseId,
  code,
  name,
  kind,
});

const INITIAL_ZONES: ZoneView[] = [
  zone('SZC1', 'PRZYJĘCIA', 'Przyjęcia', 'RECEIVING'),
  zone('SZC1', 'A', 'chemia'),
  zone('SZC1', 'C', 'chemia gospodarcza'),
  zone('SZC1', 'D', 'opakowania'),
  zone('WAW1', 'PRZYJĘCIA', 'Przyjęcia', 'RECEIVING'),
  zone('WAW1', 'B', 'chemia'),
  zone('WAW1', 'E', 'opakowania'),
  zone('POZ1', 'PRZYJĘCIA', 'Przyjęcia', 'RECEIVING'),
];

const location = (warehouseId: string, code: string, isDefault = false): LocationView => {
  const prefix = isDefault ? 'PRZYJĘCIA' : code.split('-')[0]!;
  const found = INITIAL_ZONES.find(z => z.warehouseId === warehouseId && z.code === prefix);
  return {
    id: `${warehouseId}:${code}`,
    warehouseId,
    zoneId: found?.id ?? null,
    zoneCode: found?.code ?? null,
    code,
    active: true,
    isDefault,
  };
};

const INITIAL_LOCATIONS: LocationView[] = [
  location('SZC1', 'PRZYJĘCIA', true),
  ...['A-03-1', 'A-03-2', 'A-04-1', 'C-11-1', 'C-11-2', 'C-12-1', 'D-01-2', 'D-01-3'].map(c =>
    location('SZC1', c)
  ),
  location('WAW1', 'PRZYJĘCIA', true),
  ...['B-02-4', 'D-02-1', 'E-04-1'].map(c => location('WAW1', c)),
  location('POZ1', 'PRZYJĘCIA', true),
];

export const zoneFixtures = createFixtureCollection<ZoneView>(() => INITIAL_ZONES);
export const locationFixtures = createFixtureCollection<LocationView>(() => INITIAL_LOCATIONS);

const reject = (
  status: number,
  code: string,
  detail: string,
  fields: Record<string, string> = {}
) =>
  new ApiError({
    status,
    code,
    detail,
    errors: Object.entries(fields).map(([field, message]) => ({ field, message })),
  });

// ---------------------------------------------------------------- queries

const BASE = '/api/v1/inventory';

export function useZonesQuery(warehouseId: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(warehouseId),
    queryKey: [...queryKeys.warehouse.locations(tenant, warehouseId ?? ''), 'zones'],
    queryFn: async (): Promise<ZoneView[]> => {
      if (!fixturesEnabled())
        return http<ZoneView[]>(`${BASE}/warehouses/${encodeURIComponent(warehouseId!)}/zones`);
      return fixtureResponse(() => zoneFixtures.all().filter(z => z.warehouseId === warehouseId));
    },
  });
}

export function useLocationsQuery(warehouseId: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(warehouseId),
    queryKey: [...queryKeys.warehouse.locations(tenant, warehouseId ?? ''), 'locations'],
    queryFn: async (): Promise<LocationView[]> => {
      if (!fixturesEnabled()) {
        return http<LocationView[]>(
          `${BASE}/warehouses/${encodeURIComponent(warehouseId!)}/locations`
        );
      }
      return fixtureResponse(() =>
        locationFixtures.all().filter(l => l.warehouseId === warehouseId)
      );
    },
  });
}

// ---------------------------------------------------------------- mutations

type Tenant = Parameters<typeof queryKeys.warehouse.locations>[0];

/** The warehouses list prints the zones of each warehouse, so it refetches with the structure. */
export function invalidateLocationScreens(queryClient: QueryClient, tenant: Tenant) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.locations(tenant) }),
    queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.warehouses(tenant) }),
  ]);
}

function useInvalidateLocations() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () => invalidateLocationScreens(queryClient, tenant);
}

export function useSaveZoneMutation() {
  const invalidate = useInvalidateLocations();
  return useMutation({
    mutationFn: async ({ id, warehouseId, ...body }: ZoneInput): Promise<ZoneView> => {
      if (!fixturesEnabled()) {
        const base = `${BASE}/warehouses/${encodeURIComponent(warehouseId)}/zones`;
        return http<ZoneView>(id ? `${base}/${encodeURIComponent(id)}` : base, {
          method: id ? 'PUT' : 'POST',
          body,
        });
      }
      return fixtureResponse(() => {
        const code = body.code.trim().toUpperCase();
        if (!LOCATION_CODE.test(code))
          throw reject(400, 'VALIDATION_FAILED', 'Invalid code', { code });
        if (
          zoneFixtures.find(z => z.warehouseId === warehouseId && z.code === code && z.id !== id)
        ) {
          throw reject(409, 'LOCATION_CODE_EXISTS', `Code already used in this warehouse: ${code}`);
        }
        const saved: ZoneView = {
          id: id ?? fixtureId('zone'),
          warehouseId,
          code,
          name: body.name.trim(),
          kind: body.kind,
        };
        return zoneFixtures.upsert(saved, z => z.id);
      });
    },
    onSuccess: invalidate,
  });
}

export function useSaveLocationMutation() {
  const invalidate = useInvalidateLocations();
  return useMutation({
    mutationFn: async ({ id, warehouseId, ...body }: LocationInput): Promise<LocationView> => {
      if (!fixturesEnabled()) {
        const base = `${BASE}/warehouses/${encodeURIComponent(warehouseId)}/locations`;
        return http<LocationView>(id ? `${base}/${encodeURIComponent(id)}` : base, {
          method: id ? 'PUT' : 'POST',
          body,
        });
      }
      return fixtureResponse(() => {
        const code = body.code.trim().toUpperCase();
        if (!LOCATION_CODE.test(code))
          throw reject(400, 'VALIDATION_FAILED', 'Invalid code', { code });
        if (
          locationFixtures.find(
            l => l.warehouseId === warehouseId && l.code === code && l.id !== id
          )
        ) {
          throw reject(409, 'LOCATION_CODE_EXISTS', `Code already used in this warehouse: ${code}`);
        }
        const existing = id ? locationFixtures.find(l => l.id === id) : undefined;
        const zoneRow = body.zoneId ? zoneFixtures.find(z => z.id === body.zoneId) : undefined;
        const saved: LocationView = {
          id: id ?? fixtureId('loc'),
          warehouseId,
          zoneId: zoneRow?.id ?? null,
          zoneCode: zoneRow?.code ?? null,
          code: existing?.isDefault ? existing.code : code,
          active: body.active ?? existing?.active ?? true,
          isDefault: existing?.isDefault ?? false,
        };
        return locationFixtures.upsert(saved, l => l.id);
      });
    },
    onSuccess: invalidate,
  });
}

/** Moves a batch to another location of its warehouse (writes a RELOCATE line on the batch card). */
export function useMoveBatchMutation() {
  const invalidate = useInvalidateLocations();
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({
      batchId,
      locationId,
    }: {
      batchId: string;
      locationId: string;
    }): Promise<Placement> => {
      if (!fixturesEnabled()) {
        return http<Placement>(`${BASE}/batches/${encodeURIComponent(batchId)}/move`, {
          method: 'POST',
          body: { locationId },
        });
      }
      return fixtureResponse(() => {
        const target = locationFixtures.find(l => l.id === locationId && l.active);
        const batch = batchFixtures.find(b => b.id === batchId);
        if (!target || !batch || target.warehouseId !== batch.warehouseCode) {
          throw reject(404, 'LOCATION_NOT_FOUND', 'Location not found');
        }
        batchFixtures.update(
          b => b.id === batchId,
          b => ({ ...b, location: target.code })
        );
        return { batchId, locationId, location: target.code };
      });
    },
    onSuccess: async () => {
      await invalidate();
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.batches(tenant) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
      ]);
    },
  });
}

/** Zones of every warehouse of the company (labels of stocktake scopes, which carry only a zone id). */
export function useAllZonesQuery(warehouseIds: string[]) {
  const tenant = useTenantId();
  return useQuery({
    enabled: warehouseIds.length > 0,
    queryKey: [...queryKeys.warehouse.locations(tenant), 'all-zones', [...warehouseIds].sort()],
    queryFn: async (): Promise<ZoneView[]> => {
      if (!fixturesEnabled()) {
        const lists = await Promise.all(
          warehouseIds.map(id =>
            http<ZoneView[]>(`${BASE}/warehouses/${encodeURIComponent(id)}/zones`)
          )
        );
        return lists.flat();
      }
      return fixtureResponse(() =>
        zoneFixtures.all().filter(z => warehouseIds.includes(z.warehouseId))
      );
    },
  });
}
