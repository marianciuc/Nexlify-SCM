import { useNavigate } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { proposalFixtures, type CatalogProduct, type NewProductDraft, type SubmitNewProductResult } from '@/api/catalog';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { toast } from '@/components/overlays/toast';

import { emptyDraft, initialDraft, type NewProductStep } from './draft';
import { FindStep, initialFindQuery } from './FindStep';
import { OfferStep } from './OfferStep';
import { PriceStep } from './PriceStep';
import { ProposalStep } from './ProposalStep';
import { ReviewStep } from './ReviewStep';
import { StockStep } from './StockStep';
import { CatalogWizardContext, type CatalogWizardCtx } from './wizard-context';

/**
 * SCR-206…211 Nowy produkt (`/supplier/catalog/new?step=`), PF-03. The draft lives here while the steps change
 * (same route, only `?step` moves), so Wstecz / Dalej keep the entered data.
 */
export function NewProductScreen({ step, from }: { step: NewProductStep; from?: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [draft, setDraft] = React.useState<NewProductDraft>(() => {
    // "Popraw i wyślij ponownie" (SCR-212.02) reopens a rejected proposal's draft.
    const saved = from && fixturesEnabled() ? proposalFixtures.find((p) => p.id === from)?.draft : null;
    return saved ?? initialDraft();
  });
  const [dirty, setDirty] = React.useState(false);
  const [leaving, setLeaving] = React.useState<string | null>(null);

  const go = React.useCallback(
    (next: NewProductStep) => void navigate({ to: '/supplier/catalog/new', search: (prev) => ({ ...prev, step: next, dialog: undefined }) }),
    [navigate],
  );
  const update = React.useCallback((patch: (d: NewProductDraft) => NewProductDraft) => {
    setDraft(patch);
    setDirty(true);
  }, []);
  // There is no server-side draft endpoint for the catalog wizard (note 82 wants one): in live mode the "save draft"
  // actions are hidden instead of pretending to save; the fixture demo keeps the in-memory draft.
  const drafts = fixturesEnabled();
  const saveDraft = React.useCallback(() => {
    setDirty(false);
    toast.success(t('supplier.sales.wizard.draftSaved'));
  }, [t]);

  // Navigate away only after the guard sees `dirty === false`.
  React.useEffect(() => {
    if (leaving && !dirty) void navigate({ to: '/supplier/catalog/proposals', search: { sent: leaving } });
  }, [leaving, dirty, navigate]);

  const ctx = React.useMemo<CatalogWizardCtx>(
    () => ({
      step,
      draft,
      update,
      go,
      saveDraft: drafts ? saveDraft : undefined,
      guard: { when: dirty && !leaving, onSaveDraft: drafts ? async () => setDirty(false) : undefined },
    }),
    [step, draft, update, go, saveDraft, drafts, dirty, leaving],
  );

  const useExisting = (product: CatalogProduct) => {
    update((d) => ({
      ...d,
      mode: 'offer',
      masterProduct: product,
      offer: { ...d.offer, sku: '' },
      price: { ...d.price, netPrice: product.fromPrice ?? '', unitCost: '', tiers: [{ minQty: 1, unitPrice: product.fromPrice ?? '' }] },
      bestSimilarity: 1,
    }));
    go('offer');
  };

  const onSubmitted = (result: SubmitNewProductResult) => {
    setDirty(false);
    setLeaving(result.proposalId);
  };

  const [findQuery] = React.useState(initialFindQuery);

  return (
    <CatalogWizardContext.Provider value={ctx}>
      {step === 'find' ? (
        <FindStep
          initialGtin={findQuery.gtin}
          initialName={findQuery.name}
          onMine={useExisting}
          onNew={(query) => {
            update((d) => {
              const base = fixturesEnabled() ? d : { ...emptyDraft(), product: { ...emptyDraft().product, gtin: query.gtin, name: query.name } };
              return {
                ...base,
                mode: 'proposal',
                masterProduct: null,
                product: { ...base.product, gtin: query.gtin || base.product.gtin },
                bestSimilarity: query.bestSimilarity,
              };
            });
            go('proposal');
          }}
        />
      ) : step === 'offer' ? (
        <OfferStep />
      ) : step === 'proposal' ? (
        <ProposalStep onUseExisting={useExisting} />
      ) : step === 'price' ? (
        <PriceStep />
      ) : step === 'stock' ? (
        <StockStep />
      ) : (
        <ReviewStep onSubmitted={onSubmitted} />
      )}
    </CatalogWizardContext.Provider>
  );
}
