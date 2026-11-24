import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

/** Tenant that scopes query keys and the `X-Tenant-Id` header: the signed-in user's company. */
export function useTenantId(): string | undefined {
  const companyId = useAuthStore((state) => state.userData?.companyId);
  const envTenant = useEnvironmentStore((state) => state.currentTenant?.id);
  return companyId ?? envTenant;
}
