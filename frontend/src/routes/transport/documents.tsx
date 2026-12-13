import { createFileRoute } from '@tanstack/react-router';

import { DocumentsScreen } from '@/features/logistics/documents/DocumentsScreen';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

interface DocumentsSearch {
  trip?: string;
  dialog?: string;
}

/** Dokumenty przewozowe of the partner fleet's trips: the `/logistics` screen (decision 11). */
export const Route = createFileRoute('/transport/documents')({
  beforeLoad: ({ location }) => requireWorkspaceAccess('transport', location),
  validateSearch: (search: Record<string, unknown>): DocumentsSearch => ({
    ...(typeof search.trip === 'string' && search.trip ? { trip: search.trip } : {}),
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  }),
  component: DocumentsPage,
  staticData: { crumb: { label: 'logistics.documents.title' } },
});

function DocumentsPage() {
  const { trip } = Route.useSearch();
  return <DocumentsScreen tripId={trip} />;
}
