/**
 * "Dostawa własna na rynku" (WS-6 §5.12): `GET/PUT /api/v1/logistics/self-delivery` of the signed-in partner fleet.
 * A non-partner gets 403 FLEET_ACCESS_DENIED; enabling without a depot, an active vehicle and an active driver is
 * 422 SELF_DELIVERY_NOT_READY (`missing`). Prices are decimal strings, as on the wire.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';

/** Mirrors `SelfDeliveryDtos.SelfDeliveryView` of the logistic service. */
export interface SelfDeliveryView {
  enabled: boolean;
  depotCode: string | null;
  radiusKm: number;
  basePriceNet: string;
  pricePerKmNet: string;
  leadDays: number;
  version: number;
  updatedAt: string | null;
  updatedBy: string | null;
}

/** Mirrors `SelfDeliveryDtos.SelfDeliveryInput`: null/absent fields keep the stored value. */
export interface SelfDeliveryInput {
  enabled?: boolean;
  depotCode?: string;
  /** 5…300 */
  radiusKm?: number;
  /** `\d{1,10}(\.\d{1,2})?` */
  basePriceNet?: string;
  /** `\d{1,6}(\.\d{1,2})?` */
  pricePerKmNet?: string;
  /** 0…14 */
  leadDays?: number;
  version?: number;
}

/** Server defaults of a fleet that never saved the settings (§5.12: 50 km, 1 day). */
export const DEFAULT_SELF_DELIVERY: SelfDeliveryView = {
  enabled: false,
  depotCode: null,
  radiusKm: 50,
  basePriceNet: '60.00',
  pricePerKmNet: '2.20',
  leadDays: 1,
  version: 0,
  updatedAt: null,
  updatedBy: null,
};

export const selfDeliveryFixtures = createFixtureCollection<SelfDeliveryView>(() => [DEFAULT_SELF_DELIVERY]);

const selfDeliveryKey = (tenant: string | undefined) => ['logistics', 'self-delivery', tenant] as const;
const URL = '/api/v1/logistics/self-delivery';

export function useSelfDeliveryQuery(enabled = true) {
  const tenant = useTenantId();
  return useQuery<SelfDeliveryView>({
    queryKey: selfDeliveryKey(tenant),
    enabled,
    queryFn: () =>
      !fixturesEnabled()
        ? http<SelfDeliveryView>(URL)
        : fixtureResponse(() => selfDeliveryFixtures.all()[0] ?? DEFAULT_SELF_DELIVERY),
  });
}

export function useSaveSelfDeliveryMutation() {
  const tenant = useTenantId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: SelfDeliveryInput) =>
      !fixturesEnabled()
        ? http<SelfDeliveryView>(URL, { method: 'PUT', body: input })
        : fixtureResponse(() => {
            const current = selfDeliveryFixtures.all()[0] ?? DEFAULT_SELF_DELIVERY;
            const saved: SelfDeliveryView = {
              enabled: input.enabled ?? current.enabled,
              depotCode: input.depotCode ?? current.depotCode,
              radiusKm: input.radiusKm ?? current.radiusKm,
              basePriceNet: input.basePriceNet ?? current.basePriceNet,
              pricePerKmNet: input.pricePerKmNet ?? current.pricePerKmNet,
              leadDays: input.leadDays ?? current.leadDays,
              version: current.version + 1,
              updatedAt: new Date().toISOString(),
              updatedBy: null,
            };
            selfDeliveryFixtures.set([saved]);
            return saved;
          }),
    onSuccess: data => queryClient.setQueryData(selfDeliveryKey(tenant), data),
  });
}
