import { createFileRoute } from '@tanstack/react-router';

import { ProfileScreen } from '@/features/shell/account/ProfileScreen';

type ProfileSearch = { dialog?: string };

/** SCR-016 Mój profil (ALL); DLG-002 is URL-addressable (`?dialog=DLG-002`). */
export const Route = createFileRoute('/settings/profile')({
  validateSearch: (search: Record<string, unknown>): ProfileSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: ProfileScreen,
  staticData: { crumb: { label: 'shell.profile.title' } },
});
