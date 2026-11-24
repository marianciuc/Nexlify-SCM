import { Link } from '@tanstack/react-router';
import { ArrowLeft } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { NewProductDraft } from '@/api/catalog';
import type { UnsavedChangesGuardOptions } from '@/components/shell/useUnsavedChangesGuard';
import { WizardPage, type WizardPageProps } from '@/patterns/WizardPage';

import { backLinkClass } from '../common';

import { stepNumber, wizardSteps, type NewProductStep } from './draft';

export interface CatalogWizardCtx {
  step: NewProductStep;
  draft: NewProductDraft;
  update: (patch: (draft: NewProductDraft) => NewProductDraft) => void;
  go: (step: NewProductStep) => void;
  guard: UnsavedChangesGuardOptions;
  saveDraft: () => void;
}

export const CatalogWizardContext = React.createContext<CatalogWizardCtx | null>(null);
export const useCatalogWizard = () => React.useContext(CatalogWizardContext)!;

/** WizardPage with the Nowy produkt stepper, "Krok n z 4 · …" subtitle and the back link (Figma SCR-207…211). */
export function CatalogWizardPage({
  title,
  subtitle,
  back,
  backTo,
  ...rest
}: Omit<WizardPageProps, 'header' | 'steps' | 'guard'> & { title: React.ReactNode; subtitle: React.ReactNode; back: string; backTo: NewProductStep }) {
  const { t } = useTranslation();
  const { step, go, guard, draft } = useCatalogWizard();
  const steps = wizardSteps(step, {
    product: t('supplier.sales.wizard.steps.product'),
    price: t('supplier.sales.wizard.steps.price'),
    stock: t('supplier.sales.wizard.steps.stock'),
    review: t('supplier.sales.wizard.steps.review'),
  });
  const productStep: NewProductStep = draft.mode === 'offer' ? 'offer' : 'proposal';
  const order = ['product', 'price', 'stock', 'review'] as const;
  return (
    <WizardPage
      header={{
        eyebrow: (
          <Link to='/supplier/catalog/new' search={{ step: backTo }} className={backLinkClass}>
            <ArrowLeft aria-hidden className='size-4' />
            {back}
          </Link>
        ),
        title,
        subtitle: `${t('supplier.sales.wizard.step', { current: stepNumber(step), total: 4 })} · ${subtitle}`,
      }}
      steps={steps}
      onStepSelect={(index) => go(order[index] === 'product' ? productStep : (order[index] as NewProductStep))}
      guard={guard}
      {...rest}
    />
  );
}
