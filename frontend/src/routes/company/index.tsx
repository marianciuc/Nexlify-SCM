import { createFileRoute } from '@tanstack/react-router';

import { redirectToWorkspaceLanding } from '@/lib/workspace-routing';

export const Route = createFileRoute('/company/')({
  beforeLoad: () => redirectToWorkspaceLanding('company'),
});
