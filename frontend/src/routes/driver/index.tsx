import { createFileRoute } from '@tanstack/react-router';

import { redirectToWorkspaceLanding } from '@/lib/workspace-routing';

export const Route = createFileRoute('/driver/')({
  beforeLoad: () => redirectToWorkspaceLanding('driver'),
});
