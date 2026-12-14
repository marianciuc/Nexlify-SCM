import { createFileRoute } from '@tanstack/react-router';

import { STOCK_DOC_FORM_TYPES, type StockDocFormType } from '@/api/warehouse/documents';
import { DocumentFormScreen } from '@/features/warehouse/documents/DocumentFormScreen';

export interface NewDocumentSearch {
  /** SCR-307 `PZ` (default), SCR-308 `RW` / `PW` / `MM`, SCR-309 `PZK`. */
  type: StockDocFormType;
  /** Draft to continue. */
  draft?: string;
  /** PZK: preselected PZ. */
  pz?: string;
  /** URL-addressable overlay: DLG-305, DLG-306, DLG-307. */
  dialog?: string;
  /** Fixture scenario: `demo`, `invalid`, `periodClosed`, `alreadyPosted`, `batchConsumed`, `issued`. */
  scenario?: string;
}

const text = (value: unknown) => (typeof value === 'string' && value ? value : undefined);

/** Entry forms of stock documents — one route, the form follows `?type=`. */
export const Route = createFileRoute('/supplier/inventory/documents/new')({
  validateSearch: (search: Record<string, unknown>): NewDocumentSearch => ({
    type: STOCK_DOC_FORM_TYPES.includes(search.type as StockDocFormType) ? (search.type as StockDocFormType) : 'PZ',
    draft: text(search.draft),
    pz: text(search.pz),
    dialog: text(search.dialog),
    scenario: text(search.scenario),
  }),
  component: NewDocumentRoute,
  staticData: { crumb: { label: 'warehouse.stockDocs.crumbs.new' } },
});

function NewDocumentRoute() {
  const { type, draft, pz } = Route.useSearch();
  return <DocumentFormScreen type={type} draftId={draft} pzId={pz} />;
}
