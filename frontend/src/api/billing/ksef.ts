/**
 * KSeF settings of the company (`/api/v1/billing/ksef/settings`): the switch, the context NIP, the connection test.
 * The certificate and its key are generated and sealed by the server and never returned (fingerprint and validity only).
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { reject } from '@/api/trade/counterparties';

import { ksefConnectionResultFixtures, ksefSettingsFixtures } from './direct-invoices-fixtures';
import type { KsefConnectionResult, KsefSettingsInput, KsefSettingsView } from './direct-invoices-types';

const URL = '/api/v1/billing/ksef/settings';
const key = (tenant: string | undefined) => ['billing', 'direct', tenant, 'ksef-settings'] as const;

export function useKsefSettings(enabled = true) {
  const tenant = useTenantId();
  return useQuery({
    enabled,
    queryKey: key(tenant),
    queryFn: async (): Promise<KsefSettingsView> => {
      if (!fixturesEnabled()) return http<KsefSettingsView>(URL);
      return fixtureResponse(() => ksefSettingsFixtures.all()[0]!);
    },
  });
}

export function useSaveKsefSettings() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: KsefSettingsInput): Promise<KsefSettingsView> => {
      if (!fixturesEnabled()) return http<KsefSettingsView>(URL, { method: 'PUT', body: input });
      return fixtureResponse(() => {
        const current = ksefSettingsFixtures.all()[0]!;
        if (input.version != null && input.version !== current.version) {
          throw reject(409, 'CONCURRENT_UPDATE', 'The settings were changed by another request');
        }
        if (input.enabled === true && !current.enabled && input.acknowledgeSharedEnvironment !== true) {
          throw reject(422, 'KSEF_SHARED_ENV_NOT_ACKNOWLEDGED', 'Confirm the shared TEST environment');
        }
        const enabling = input.enabled === true && !current.enabled;
        const next: KsefSettingsView = {
          ...current,
          enabled: input.enabled ?? current.enabled,
          sendWithoutNip: input.sendWithoutNip ?? current.sendWithoutNip,
          contextNip: input.contextNip === undefined ? current.contextNip : input.contextNip?.trim() || current.companyNip,
          certificateFingerprint: current.certificateFingerprint ?? (enabling ? '0123456789ABCDEF'.repeat(4) : null),
          certificateValidTo: current.certificateValidTo ?? (enabling ? '2028-12-07T00:00:00Z' : null),
          version: current.version + 1,
        };
        ksefSettingsFixtures.set([next]);
        return next;
      });
    },
    onSuccess: data => queryClient.setQueryData(key(tenant), data),
  });
}

/** Signs in to KSeF with the company's credentials: 200 with `ok: false` and a code when that fails. */
export function useTestKsefConnection() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (): Promise<KsefConnectionResult> => {
      if (!fixturesEnabled()) return http<KsefConnectionResult>(`${URL}/test`, { method: 'POST' });
      return fixtureResponse(() => {
        if (!ksefSettingsFixtures.all()[0]!.enabled) throw reject(409, 'KSEF_NOT_ENABLED', 'KSeF is not enabled for this company');
        return { ...ksefConnectionResultFixtures.all()[0]!, checkedAt: new Date().toISOString() };
      });
    },
    // the server stores the latest check with the settings
    onSettled: () => queryClient.invalidateQueries({ queryKey: key(tenant) }),
  });
}
