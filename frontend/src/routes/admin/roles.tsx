import { createFileRoute } from '@tanstack/react-router';

import { PlatformRolesScreen, type RolesSearch } from '@/features/platform/roles/PlatformRolesScreen';

/** SCR-731 Role platformy — `/admin/roles`, role ADM (vault 82) + DLG-731 / DLG-732. */
export const Route = createFileRoute('/admin/roles')({
  validateSearch: (search: Record<string, unknown>): RolesSearch => ({
    dialog: typeof search.dialog === 'string' ? search.dialog : undefined,
    staff: typeof search.staff === 'string' ? search.staff : undefined,
  }),
  component: RolesPage,
  staticData: { crumb: { label: 'admin.nav.rolesCrumb' } },
});

function RolesPage() {
  return <PlatformRolesScreen search={Route.useSearch()} />;
}
