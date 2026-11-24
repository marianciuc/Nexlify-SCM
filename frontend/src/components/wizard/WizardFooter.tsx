import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

export interface WizardFooterProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  /** Hidden on the first step. */
  onBack?: () => void;
  onSaveDraft?: () => void;
  /** Omit when the next button submits a form (`nextType="submit"`). */
  onNext?: () => void;
  /** Last step: the real verb ("Złóż zamówienie", "Opublikuj zapytanie"). Default "Dalej". */
  nextLabel?: React.ReactNode;
  nextType?: 'button' | 'submit';
  /** `form` attribute of the next button when the form lives elsewhere on the page. */
  form?: string;
  nextDisabled?: boolean;
  nextLoading?: boolean;
  savingDraft?: boolean;
  /** Extra content on the left (e.g. summary total). */
  start?: React.ReactNode;
  /** `sticky` (default) pins the bar to the bottom of the scroll container (Figma action-bar 69 px). */
  sticky?: boolean;
}

/** Wizard action bar: Wstecz / Zapisz szkic / Dalej. */
export function WizardFooter({
  onBack,
  onSaveDraft,
  onNext,
  nextLabel,
  nextType = 'button',
  form,
  nextDisabled,
  nextLoading,
  savingDraft,
  start,
  sticky = true,
  className,
  ...props
}: WizardFooterProps) {
  const { t } = useTranslation();
  const busy = Boolean(nextLoading || savingDraft);

  return (
    <div
      data-slot='wizard-footer'
      className={cn(
        'flex items-center gap-2 border-t bg-background px-6 py-4',
        sticky && 'sticky bottom-0 z-10',
        className
      )}
      {...props}
    >
      {onBack ? (
        <Button type='button' variant='outline' onClick={onBack} disabled={busy}>
          {t('form.wizard.back')}
        </Button>
      ) : null}
      <div className='mr-auto flex min-w-0 items-center gap-2'>{start}</div>
      {onSaveDraft ? (
        <Button type='button' variant='ghost' onClick={onSaveDraft} loading={savingDraft} disabled={nextLoading}>
          {t('form.wizard.saveDraft')}
        </Button>
      ) : null}
      <Button
        type={nextType}
        form={form}
        onClick={onNext}
        loading={nextLoading}
        disabled={nextDisabled || savingDraft}
      >
        {nextLabel ?? t('form.wizard.next')}
      </Button>
    </div>
  );
}

WizardFooter.displayName = 'WizardFooter';
