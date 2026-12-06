import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { companyKeys } from '@/api/company';
import type { Employee } from '@/api/company';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useCan } from '@/lib/access';
import useAuthStore from '@/service/auth/auth-store';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Turns the user reference of an API answer (`createdBy`, `postedBy`, `decidedBy`, `addedBy`) into text a person
 * can read. The backend sends a user id (an e-mail for import jobs). Sources, in order: an e-mail is shown as it is;
 * the signed-in user is known; a COMPANY_ADMIN can read the company's employees (`GET /companies/me/users`, the only
 * directory a role can reach); everything else gets a short stable fallback "Użytkownik #abcd".
 * Missing piece on the backend: a directory endpoint readable by warehouse roles (id → name) or names inside the views.
 */
export function useUserLabel(): (ref: string | null | undefined) => string {
  const { t } = useTranslation();
  const me = useAuthStore(state => state.userData);
  const canListEmployees = useCan('company.users');
  const employees = useQuery<Employee[]>({
    queryKey: companyKeys.employees(),
    enabled: canListEmployees && !fixturesEnabled(),
    queryFn: () => http<Employee[]>('/api/v1/companies/me/users'),
    staleTime: 5 * 60_000,
    retry: false,
  });
  const byId = new Map((employees.data ?? []).map(e => [e.id, e]));

  return ref => {
    if (!ref) return '—';
    if (ref === 'SYSTEM') return t('warehouse.user.system'); // posted by the platform itself (nightly jobs, seeds)
    if (!UUID.test(ref)) return ref; // an e-mail (import jobs) or already a name
    if (me?.id === ref) {
      const name = `${me.firstName} ${me.lastName}`.trim();
      return name || me.email || t('warehouse.user.fallback', { id: ref.slice(-4) });
    }
    const employee = byId.get(ref);
    if (employee) return employee.name?.trim() || employee.email;
    return t('warehouse.user.fallback', { id: ref.slice(-4) });
  };
}
