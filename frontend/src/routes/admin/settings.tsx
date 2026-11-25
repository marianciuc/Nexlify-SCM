import { createFileRoute } from '@tanstack/react-router';

import { PlatformSettingsScreen } from '@/features/platform/settings/PlatformSettingsScreen';

/** SCR-732 Ustawienia platformy — `/admin/settings`, role ADM (vault 82); read-only (🗓️ editing later). */
export const Route = createFileRoute('/admin/settings')({
  component: PlatformSettingsScreen,
  staticData: { crumb: { label: 'admin.nav.settingsCrumb' } },
});
