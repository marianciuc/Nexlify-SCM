import { createFileRoute } from '@tanstack/react-router';

import { SharedShell, requireSignedIn } from '@/features/shell/SharedShell';

export const Route = createFileRoute('/notifications')({
  beforeLoad: requireSignedIn,
  component: SharedShell,
  staticData: { crumb: { label: 'shell.notifications.title' } },
});
