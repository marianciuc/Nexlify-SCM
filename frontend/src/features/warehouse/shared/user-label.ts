import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import useAuthStore from '@/service/auth/auth-store';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** `GET /api/v1/companies/me/users/directory`: id and display name of every member of the company (any member may read). */
export interface DirectoryEntry {
  id: string;
  name: string;
}

export const userDirectoryKey = ['company', 'users-directory'] as const;

/**
 * Turns the user reference of an API answer (`createdBy`, `postedBy`, `decidedBy`, `addedBy`, movement `actor`) into
 * text a person can read. Sources, in order: `SYSTEM` is "System"; an e-mail or a name (import jobs) is shown as it is;
 * the signed-in user is known; the company's users directory (readable by every role) gives the name; a user that is
 * not in it gets the short fallback "Użytkownik #abcd".
 */
export function useUserLabel(): (ref: string | null | undefined) => string {
  const { t } = useTranslation();
  const me = useAuthStore(state => state.userData);
  const directory = useQuery<DirectoryEntry[]>({
    queryKey: userDirectoryKey,
    enabled: !fixturesEnabled(),
    queryFn: () => http<DirectoryEntry[]>('/api/v1/companies/me/users/directory'),
    staleTime: 5 * 60_000,
    retry: false,
  });
  const byId = new Map((directory.data ?? []).map(e => [e.id, e.name]));

  return ref => {
    if (!ref) return '—';
    if (ref === 'SYSTEM') return t('warehouse.user.system'); // posted by the platform itself (nightly jobs, seeds)
    if (!UUID.test(ref)) return ref; // an e-mail or a name (import jobs)
    if (me?.id === ref) {
      const name = `${me.firstName} ${me.lastName}`.trim();
      return name || me.email || t('warehouse.user.fallback', { id: ref.slice(-4) });
    }
    const name = byId.get(ref)?.trim();
    if (name) return name;
    return t('warehouse.user.fallback', { id: ref.slice(-4) });
  };
}
