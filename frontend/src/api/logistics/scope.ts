/**
 * Who the caller works for in the logistic service (WS-6): `GET /api/v1/logistics/scope`. The carrier is always
 * derived from the JWT on the server; the answer only drives the banner and the partner screens.
 */
import { useQuery } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import useAuthStore from '@/service/auth/auth-store';

import { vehiclesFixtures } from './ops-fixtures';

/** Mirrors `ScopeView` of the logistic service (`carrier/ScopeView.java`); money is a string ("39.00"). */
export interface ScopeView {
  kind: 'PLATFORM' | 'PARTNER';
  carrierId: string;
  /** Carrier pickup-point name; null until the carrier has one (the banner then uses the session's company name). */
  companyName: string | null;
  module: { enabled: boolean };
  activeVehicles: number;
  pricePerVehicle: string;
}

export const carrierScopeKey = (tenant: string | undefined) => ['logistics', 'scope', tenant] as const;

/** `useCarrierScope()`: the carrier kind, name, TRANSPORT module state and fleet price of the signed-in company. */
export function useCarrierScope() {
  const tenant = useTenantId();
  return useQuery<ScopeView>({
    queryKey: carrierScopeKey(tenant),
    queryFn: () =>
      !fixturesEnabled()
        ? http<ScopeView>('/api/v1/logistics/scope')
        : fixtureResponse(() => {
            const user = useAuthStore.getState().userData;
            const platform = user?.companyCapabilities?.includes('PLATFORM') ?? true;
            return {
              kind: platform ? 'PLATFORM' : 'PARTNER',
              carrierId: user?.companyId ?? '00000000-0000-0000-0000-000000000001',
              companyName: platform ? null : (user?.companyName ?? null),
              module: { enabled: true },
              activeVehicles: vehiclesFixtures.all().filter(v => v.status !== 'RETIRED').length,
              pricePerVehicle: '39.00',
            } satisfies ScopeView;
          }),
  });
}
