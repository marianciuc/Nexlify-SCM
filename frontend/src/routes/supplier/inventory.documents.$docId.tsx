import { createFileRoute } from '@tanstack/react-router';

import { DocumentDetailScreen } from '@/features/warehouse/documents/DocumentDetailScreen';

export interface DocumentDetailSearch {
  /** URL-addressable overlay: DLG-010 PDF preview, DLG-011 storno. */
  dialog?: string;
  /** Fixture scenario: `autoWz` (S1), `cancelled` (S2). */
  scenario?: string;
}

/** SCR-310 Dokument — szczegóły; `docId` = URL-encoded document number. */
export const Route = createFileRoute('/supplier/inventory/documents/$docId')({
  validateSearch: (search: Record<string, unknown>): DocumentDetailSearch => ({
    dialog: typeof search.dialog === 'string' ? search.dialog : undefined,
    scenario: typeof search.scenario === 'string' ? search.scenario : undefined,
  }),
  component: DocumentDetailRoute,
});

function DocumentDetailRoute() {
  const { docId } = Route.useParams();
  return <DocumentDetailScreen docId={docId} />;
}
