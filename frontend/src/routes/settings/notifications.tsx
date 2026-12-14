import { createFileRoute } from '@tanstack/react-router';

import { NotificationPreferencesScreen } from '@/features/shell/account/NotificationPreferencesScreen';

/** SCR-015 Ustawienia powiadomień (ALL). */
export const Route = createFileRoute('/settings/notifications')({
  component: NotificationPreferencesScreen,
  staticData: { crumb: { label: 'shell.preferences.crumb' } },
});
