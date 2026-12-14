import { createFileRoute } from '@tanstack/react-router';

import { DocumentsScreen } from '@/features/logistics/documents/DocumentsScreen';

interface DocumentsSearch {
  trip?: string;
  dialog?: string;
}

/** SCR-416 Dokumenty przewozowe (`?trip=TR-0408`; DLG-010 preview via ?dialog=DLG-010). */
export const Route = createFileRoute('/logistics/documents')({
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
