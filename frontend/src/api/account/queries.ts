import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import useAuthStore from '@/service/auth/auth-store';

import {
  INVITATIONS,
  RATE_LIMIT_EMAIL_PREFIX,
  SESSIONS,
  TAKEN_EMAILS,
  TAKEN_TAX_IDS,
  TAX_ID_REGISTRY,
  companyStatusFixture,
  fixtureError,
  preferencesFixtures,
} from './fixtures';
import { normalizeNip } from './nip';
import type {
  CompanyStatus,
  InvitationInfo,
  NotificationPreferences,
  RegisterCompanyInput,
  RegisterCompanyResult,
  TaxIdLookup,
  UserSession,
} from './types';

/** Local key factory (kept here so the shared `query-keys.ts` is not touched by parallel phases). */
export const accountKeys = {
  companyStatus: (companyId: string | undefined) => ['account', 'company-status', companyId] as const,
  preferences: (userId: string | undefined) => ['account', 'notification-preferences', userId] as const,
  sessions: (userId: string | undefined) => ['account', 'sessions', userId] as const,
  invitation: (token: string) => ['account', 'invitation', token] as const,
};

/** Company verification status for the SCR-009 banner. TODO(api): GET /api/v1/companies/me (note 37). */
export function useCompanyStatusQuery() {
  const user = useAuthStore((state) => state.userData);
  return useQuery<CompanyStatus>({
    queryKey: accountKeys.companyStatus(user?.companyId),
    enabled: Boolean(user),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => companyStatusFixture(user?.companyName, user?.companyId));
      return http<CompanyStatus>('/api/v1/companies/me');
    },
    staleTime: 5 * 60 * 1000,
  });
}

/** SCR-015 matrix. TODO(api): GET /api/v1/notifications/preferences (note 12 §3). */
export function useNotificationPreferencesQuery() {
  const userId = useAuthStore((state) => state.userData?.id);
  return useQuery<NotificationPreferences>({
    queryKey: accountKeys.preferences(userId),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => preferencesFixtures.all()[0]!);
      return http<NotificationPreferences>('/api/v1/notifications/preferences');
    },
  });
}

export function useSaveNotificationPreferencesMutation() {
  const queryClient = useQueryClient();
  const userId = useAuthStore((state) => state.userData?.id);
  return useMutation({
    // Business errors (TAX_ID_TAKEN, 429…) are final answers — never retried silently.
    retry: false,
    mutationFn: async (next: NotificationPreferences) => {
      if (!fixturesEnabled()) {
        return http<NotificationPreferences>('/api/v1/notifications/preferences', { method: 'PUT', body: next });
      }
      return fixtureResponse(() => {
        preferencesFixtures.set([next]);
        return next;
      });
    },
    onSuccess: (saved) => queryClient.setQueryData(accountKeys.preferences(userId), saved),
  });
}

/** SCR-016 "Sesje". TODO(api): Keycloak account sessions via the auth service. */
export function useSessionsQuery() {
  const userId = useAuthStore((state) => state.userData?.id);
  return useQuery<UserSession[]>({
    queryKey: accountKeys.sessions(userId),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(SESSIONS);
      return http<UserSession[]>('/api/v1/auth/sessions');
    },
  });
}

/** DLG-002: GDPR export (NFR-007) — the link arrives by e-mail. TODO(api): POST /api/v1/users/me/export. */
export function useRequestDataExportMutation() {
  return useMutation({
    // Business errors (TAX_ID_TAKEN, 429…) are final answers — never retried silently.
    retry: false,
    mutationFn: async () => {
      if (fixturesEnabled()) return fixtureResponse({ requested: true });
      return http<{ requested: boolean }>('/api/v1/users/me/export', { method: 'POST' });
    },
  });
}

/** SCR-005 step 1: registry lookup. TODO(api): GET /api/v1/companies/validate-tax-id?nip= (note 37). */
export function useTaxIdLookupMutation() {
  return useMutation({
    // Business errors (TAX_ID_TAKEN, 429…) are final answers — never retried silently.
    retry: false,
    mutationFn: async (rawNip: string): Promise<TaxIdLookup> => {
      const nip = normalizeNip(rawNip);
      if (!fixturesEnabled()) return http<TaxIdLookup>('/api/v1/companies/validate-tax-id', { query: { nip }, auth: false });
      return fixtureResponse(() => {
        if (TAKEN_TAX_IDS.includes(nip)) throw fixtureError(409, 'TAX_ID_TAKEN', 'TAX_ID_TAKEN', 'nip');
        return (
          TAX_ID_REGISTRY.find((entry) => entry.nip === nip) ?? {
            nip,
            name: '',
            address: '',
            vatActive: true,
          }
        );
      });
    },
  });
}

/** SCR-005 submit. Real API: POST /api/v1/companies/register (CreateCompanyRequest; admin fields TODO(api)). */
export function useRegisterCompanyMutation() {
  return useMutation({
    // Business errors (TAX_ID_TAKEN, 429…) are final answers — never retried silently.
    retry: false,
    mutationFn: async (input: RegisterCompanyInput): Promise<RegisterCompanyResult> => {
      const nip = normalizeNip(input.nip);
      if (!fixturesEnabled()) {
        return http<RegisterCompanyResult>('/api/v1/companies/register', {
          method: 'POST',
          auth: false,
          // TODO(api): admin name/phone, capabilities and consents are not in CreateCompanyRequest yet.
          body: {
            name: input.companyName,
            tax_id: nip,
            email: input.email,
            address: { street: input.address },
            admin: { name: input.adminName, phone: input.phone },
            capabilities: input.capabilities === 'BUY_SELL' ? ['BUY', 'SELL'] : ['BUY'],
          },
        });
      }
      return fixtureResponse(() => {
        const email = input.email.trim().toLowerCase();
        if (email.startsWith(RATE_LIMIT_EMAIL_PREFIX)) throw fixtureError(429, 'TOO_MANY_REQUESTS', '300');
        if (TAKEN_TAX_IDS.includes(nip)) throw fixtureError(409, 'TAX_ID_TAKEN', 'TAX_ID_TAKEN', 'nip');
        if (TAKEN_EMAILS.includes(email)) throw fixtureError(409, 'EMAIL_TAKEN', 'EMAIL_TAKEN', 'email');
        return { companyId: `cmp-${nip}`, email: input.email.trim() };
      });
    },
  });
}

/** SCR-008: invitation (Keycloak UPDATE_PASSWORD action). TODO(api): Keycloak theme in production. */
export function useInvitationQuery(token: string) {
  return useQuery<InvitationInfo>({
    queryKey: accountKeys.invitation(token),
    queryFn: async () => {
      if (!fixturesEnabled()) return http<InvitationInfo>(`/api/v1/auth/invitations/${encodeURIComponent(token)}`, { auth: false });
      return fixtureResponse(() => INVITATIONS.find((item) => item.token === token) ?? { ...INVITATIONS[0]!, token });
    },
    retry: false,
  });
}

export function useSetPasswordMutation() {
  return useMutation({
    // Business errors (TAX_ID_TAKEN, 429…) are final answers — never retried silently.
    retry: false,
    mutationFn: async ({ token, password }: { token: string; password: string }) => {
      if (!fixturesEnabled()) {
        return http(`/api/v1/auth/invitations/${encodeURIComponent(token)}/password`, {
          method: 'POST',
          auth: false,
          body: { password },
        });
      }
      return fixtureResponse(() => {
        if (INVITATIONS.find((item) => item.token === token)?.expired) throw fixtureError(410, 'INVITATION_EXPIRED');
        return { ok: true };
      });
    },
  });
}

/** Keycloak account console (SCR-016 "Zmień hasło"). TODO(api): read the issuer from /auth/config. */
export function keycloakAccountUrl(): string {
  return 'http://localhost:9090/realms/nexlify/account';
}
