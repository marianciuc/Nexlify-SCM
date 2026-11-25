import { createFileRoute } from '@tanstack/react-router';

import { RequestWizardScreen, type WizardStepNumber } from '@/features/buyer/rfq/wizard/RequestWizardScreen';

interface NewRequestSearch {
  /** 1…4; defaults to 1 (links from the catalog / cart open the first step). */
  step?: WizardStepNumber;
  /** Server draft being continued (SCR-113.03 Kontynuuj szkic). */
  draft?: string;
  dialog?: string;
  scenario?: string;
}

/**
 * SCR-114…117 Nowe zapytanie — kreator (BUY, OWN): `?step=1..4`; DLG-110 / DLG-111 / DLG-112 via `?dialog=`,
 * DLG-012 guards leaving with unsaved changes.
 */
export const Route = createFileRoute('/buyer/requests/new')({
  validateSearch: (search: Record<string, unknown>): NewRequestSearch => {
    const step = Number(search.step);
    return {
      ...(step >= 1 && step <= 4 ? { step: Math.trunc(step) as WizardStepNumber } : {}),
      ...(typeof search.draft === 'string' && search.draft ? { draft: search.draft } : {}),
      ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
      ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    };
  },
  component: NewRequestRoute,
  staticData: { crumb: { label: 'buyer.rfq.wizard.crumb' } },
});

function NewRequestRoute() {
  const { step, draft } = Route.useSearch();
  return <RequestWizardScreen step={step ?? 1} draftId={draft} />;
}
