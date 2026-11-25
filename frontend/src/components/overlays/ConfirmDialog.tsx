import { Info, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

/** Figma `AlertDialog` (16:1184) Type: Default / Destructive. */
export type ConfirmDialogType = 'default' | 'destructive';

export interface ConfirmDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  type?: ConfirmDialogType;
  /** The question with its object: "Anulować zamówienie ZAM/2026/11/0142?" */
  title: React.ReactNode;
  /** Consequences: what happens and whether it can be undone (vault 85 §1, §6). */
  description: React.ReactNode;
  /** Verb + object repeating the action: "Anuluj zamówienie" — never "OK" / "Tak". */
  confirmLabel: React.ReactNode;
  /** Safe action, repeating the verb: "Nie anuluj". Defaults to "Nie, wróć". */
  cancelLabel?: React.ReactNode;
  /** May return a promise: the confirm button shows a spinner and the dialog closes when it resolves. */
  onConfirm: () => void | Promise<unknown>;
  /** Extra body (e.g. a reason field). */
  children?: React.ReactNode;
  /** Called when the safe action is clicked (e.g. DLG-105 "Zgłoś spór" opens another dialog). */
  onCancel?: () => void;
}

/**
 * Confirmation on Radix AlertDialog: focus starts on the safe action, clicking the backdrop does not close,
 * Escape = cancel. The dialog stays open (and the error surfaces in the caller) if `onConfirm` rejects.
 */
export function ConfirmDialog({
  open,
  onOpenChange,
  type = 'default',
  title,
  description,
  confirmLabel,
  cancelLabel,
  onConfirm,
  children,
  onCancel,
}: ConfirmDialogProps) {
  const { t } = useTranslation();
  const [pending, setPending] = React.useState(false);
  const destructive = type === 'destructive';
  const Icon = destructive ? TriangleAlert : Info;

  const confirm = async () => {
    try {
      const result = onConfirm();
      if (result instanceof Promise) {
        setPending(true);
        await result;
      }
      onOpenChange(false);
    } catch {
      // keep the dialog open; the caller shows the error
    } finally {
      setPending(false);
    }
  };

  return (
    <AlertDialog open={open} onOpenChange={next => (pending ? undefined : onOpenChange(next))}>
      <AlertDialogContent data-slot='confirm-dialog' data-type={type} className='gap-0 rounded-lg p-0 shadow-lg sm:max-w-110'>
        <AlertDialogHeader className='flex-row items-start gap-4 space-y-0 px-6 pt-6 text-left'>
          <span
            aria-hidden='true'
            className={cn(
              'swatch-outline flex size-9 shrink-0 items-center justify-center rounded-sm',
              destructive
                ? 'bg-status-danger-bg text-status-danger-fg [--swatch:var(--status-danger-border)]'
                : 'bg-status-info-bg text-status-info-fg [--swatch:var(--status-info-border)]'
            )}
          >
            <Icon className='size-4.5' />
          </span>
          <div className='grid gap-1.5'>
            <AlertDialogTitle className='type-heading-3'>{title}</AlertDialogTitle>
            <AlertDialogDescription className='type-body'>{description}</AlertDialogDescription>
            {children}
          </div>
        </AlertDialogHeader>
        <AlertDialogFooter className='mt-6 gap-2 border-t border-border bg-muted/40 px-6 py-4 sm:space-x-0'>
          <AlertDialogCancel disabled={pending} className='mt-0' onClick={onCancel}>
            {cancelLabel ?? t('dialog.back')}
          </AlertDialogCancel>
          <Button
            type='button'
            variant={destructive ? 'destructive' : 'default'}
            loading={pending}
            onClick={() => void confirm()}
          >
            {confirmLabel}
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

ConfirmDialog.displayName = 'ConfirmDialog';
