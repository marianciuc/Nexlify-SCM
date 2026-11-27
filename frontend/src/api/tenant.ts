import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

/** Tenant that scopes query keys: the signed-in user's company (never sent as a header, ADR-024). */
export function useTenantId(): string | undefined {
  const companyId = useAuthStore((state) => state.userData?.companyId);
  const envTenant = useEnvironmentStore((state) => state.currentTenant?.id);
  return companyId ?? envTenant;
}
