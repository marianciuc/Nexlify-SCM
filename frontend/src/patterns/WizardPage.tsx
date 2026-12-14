import * as React from 'react';

import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader, type PageHeaderProps } from '@/components/layout/PageHeader';
import { useUnsavedChangesGuard, type UnsavedChangesGuardOptions } from '@/components/shell/useUnsavedChangesGuard';
import { WizardFooter, type WizardFooterProps } from '@/components/wizard/WizardFooter';
import { WizardStepper, type WizardStep } from '@/components/wizard/WizardStepper';
import { cn } from '@/lib/utils';

export interface WizardPageProps {
  /** Title + "Krok 2 z 3 · szkic zapisany 11:42"; actions = Anuluj / Zapisz szkic. */
  header: Omit<PageHeaderProps, 'type'>;
  steps: WizardStep[];
  onStepSelect?: (index: number) => void;
  /** Full-width content between the stepper and the form (step alerts, e.g. "Znaleźliśmy 1 podobny produkt"). */
  notice?: React.ReactNode;
  /** Form column (736). */
  children: React.ReactNode;
  /** Summary column (360), e.g. "Podsumowanie" or "Jak to działa". */
  summary?: React.ReactNode;
  /** Sticky action bar Wstecz / Zapisz szkic / Dalej (69 px). */
  footer: WizardFooterProps;
  /** DLG-012 guard while the step has unsaved changes. */
  guard?: UnsavedChangesGuardOptions;
  className?: string;
}

/** PAT-04 Wizard (26:2322): header, WizardStepper, form 736 + summary 360, sticky footer, DLG-012 guard. */
export function WizardPage({ header, steps, onStepSelect, notice, children, summary, footer, guard, className }: WizardPageProps) {
  const { dialog } = useUnsavedChangesGuard(guard ?? { when: false });
  return (
    <div data-slot='wizard-page' className={cn('flex min-w-0 flex-col gap-5', className)}>
      <PageHeader type='list' {...header} />
      <WizardStepper steps={steps} onStepSelect={onStepSelect} />
      {notice}
      <DetailLayout aside={summary} stickyAside>
        {children}
      </DetailLayout>
      <WizardFooter {...footer} />
      {dialog}
    </div>
  );
}
