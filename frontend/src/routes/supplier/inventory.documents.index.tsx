import { createFileRoute } from '@tanstack/react-router';

import { DocumentsListScreen } from '@/features/warehouse/documents/DocumentsListScreen';

/** SCR-306 Dokumenty magazynowe (`?scenario=empty` → E1). */
export const Route = createFileRoute('/supplier/inventory/documents/')({
  component: DocumentsListScreen,
});
