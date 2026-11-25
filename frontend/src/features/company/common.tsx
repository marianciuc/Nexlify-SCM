import type { TFunction } from 'i18next';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { DIALOG_SIZE_CLASS, type DialogSize, type OperationError } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { cn } from '@/lib/utils';

/**
 * Mutation error → Alert copy (85 §5: what happened + why / what to do). Known API codes are looked up
 * under `company.errors.<CODE>`; anything else gets the generic text with the correlation id.
 */
export function companyError(t: TFunction, error: unknown): OperationError | null {
  if (!error) return null;
  if (isApiError(error)) {
    const key = `company.errors.${error.code}`;
    if (t(`${key}.title`, { defaultValue: '' })) return { title: t(`${key}.title`), description: t(`${key}.description`) };
    return {
      title: t('company.errors.generic.title'),
      description: error.correlationId
        ? t('company.errors.generic.descriptionWithId', { id: error.correlationId })
        : t('company.errors.generic.description'),
    };
  }
  return { title: t('company.errors.generic.title'), description: t('company.errors.generic.description') };
}

/** Clipboard copy with the "Skopiowano…" toast (DLG-809, DLG-814). */
export function useCopyToClipboard() {
  const { t } = useTranslation();
  return React.useCallback(
    async (value: string, message: string) => {
      try {
        await navigator.clipboard.writeText(value);
        toast.success(message);
      } catch {
        toast.error(t('company.errors.copyFailed'));
      }
    },
    [t]
  );
}

export interface CheckRowProps {
  checked: boolean;
  onCheckedChange: (checked: boolean) => void;
  label: React.ReactNode;
  /** Text after the dash: "katalog, koszyk, zamówienia". */
  description?: React.ReactNode;
  mono?: boolean;
  disabled?: boolean;
}

/** Checkbox + label row of the dialog option lists (roles, scopes, webhook events). */
export function CheckRow({ checked, onCheckedChange, label, description, mono, disabled }: CheckRowProps) {
  const id = React.useId();
  return (
    <div className='flex items-start gap-2'>
      <Checkbox id={id} checked={checked} disabled={disabled} onCheckedChange={(value) => onCheckedChange(value === true)} className='mt-0.5' />
      <label htmlFor={id} className={cn('type-body text-foreground', mono && 'font-mono', disabled && 'opacity-50')}>
        {label}
        {description ? <span className='font-sans'>{` — ${String(description)}`}</span> : null}
      </label>
    </div>
  );
}

export interface InfoDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: React.ReactNode;
  description?: React.ReactNode;
  size?: DialogSize;
  /** Footer buttons (right-aligned). */
  footer: React.ReactNode;
  /** `false` hides the ✕ and blocks Escape / backdrop — the user must use a footer action (DLG-809). */
  dismissible?: boolean;
  children: React.ReactNode;
}

/** Dialog without a form (same chrome as FormDialog): key / secret reveal, row details. */
export function InfoDialog({ open, onOpenChange, title, description, size = 'md', footer, dismissible = true, children }: InfoDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        data-slot='info-dialog'
        showCloseButton={dismissible}
        className={cn('flex max-h-[calc(100dvh-2rem)] flex-col gap-0 p-0', DIALOG_SIZE_CLASS[size])}
        onInteractOutside={(e) => !dismissible && e.preventDefault()}
        onEscapeKeyDown={(e) => !dismissible && e.preventDefault()}
      >
        <DialogHeader className='gap-1.5 px-6 pt-6 pb-4 pr-12'>
          <DialogTitle className='type-heading-3'>{title}</DialogTitle>
          {description ? <DialogDescription className='type-body'>{description}</DialogDescription> : null}
        </DialogHeader>
        <div className='grid min-h-0 flex-1 gap-4 overflow-y-auto px-6 pb-2'>{children}</div>
        <DialogFooter className='items-center gap-2 px-6 py-6 sm:space-x-0'>{footer}</DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** Mono value in a muted well (API key, server response, signature header). */
export function CodeWell({ children, className, label }: { children: React.ReactNode; className?: string; label?: string }) {
  return (
    <pre aria-label={label} className={cn('type-mono overflow-x-auto rounded-md border border-border bg-muted px-4 py-3.5 whitespace-pre-wrap break-all text-foreground', className)}>
      {children}
    </pre>
  );
}
