import { createFileRoute } from '@tanstack/react-router';

import { DocumentsScreen } from '@/features/driver/documents/DocumentsScreen';

/** SCR-508 Dokumenty kursu (+ DLG-010 via ?dialog=DLG-010). */
export const Route = createFileRoute('/driver/documents')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: DocumentsScreen,
  staticData: { crumb: { label: 'documents' } },
});
