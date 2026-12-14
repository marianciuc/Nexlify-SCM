import { CircleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { cn } from '@/lib/utils';

/** Figma `Dialog` (16:1127) Size: sm 400 / md 560 / lg 720 / xl 960. */
export type DialogSize = 'sm' | 'md' | 'lg' | 'xl';

export const DIALOG_SIZE_CLASS: Record<DialogSize, string> = {
  sm: 'sm:max-w-100',
  md: 'sm:max-w-140',
  lg: 'sm:max-w-180',
  xl: 'sm:max-w-240',
};

export interface OperationError {
  /** "Nie udało się zapisać ceny" (vault 85 §5: what happened). */
  title: React.ReactNode;
  /** Why and what to do; include the correlation id for 5xx. */
  description?: React.ReactNode;
}

export interface FormDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: React.ReactNode;
  description?: React.ReactNode;
  size?: DialogSize;
  /** Primary action verb + object ("Zapisz adres"). Enter in any field submits. Omit for a read-only dialog. */
  submitLabel?: React.ReactNode;
  /** Defaults to "Anuluj". */
  cancelLabel?: React.ReactNode;
  /** Called on submit (button or Enter). Pass react-hook-form's `form.handleSubmit(onValid)` directly. */
  onSubmit?: (event: React.FormEvent<HTMLFormElement>) => void;
  /** Submit in flight: spinner on the submit button, both buttons disabled, dialog cannot be dismissed. */
  submitting?: boolean;
  submitDisabled?: boolean;
  /** `data-testid` of the submit button (E2E hooks of dialogs with several variants). */
  submitTestId?: string;
  /** Destructive primary action (e.g. "Zgłoś spór"). */
  destructive?: boolean;
  /** Operation error from the API, shown as an Alert above the fields (field errors stay under fields). */
  error?: OperationError | null;
  /** Extra footer content on the left (e.g. "Zapisz szkic"). */
  footerStart?: React.ReactNode;
  children: React.ReactNode;
  className?: string;
}

/**
 * Dialog with a form: title, description, operation-error Alert slot, body, footer "Anuluj / {verb}".
 * The body is a real `<form>`, so Enter submits and the browser's validation hooks work.
 */
export function FormDialog({
  open,
  onOpenChange,
  title,
  description,
  size = 'md',
  submitLabel,
  cancelLabel,
  onSubmit,
  submitting = false,
  submitDisabled = false,
  submitTestId,
  destructive = false,
  error,
  footerStart,
  children,
  className,
}: FormDialogProps) {
  const { t } = useTranslation();
  const formId = React.useId();

  return (
    <Dialog open={open} onOpenChange={next => (submitting ? undefined : onOpenChange(next))}>
      <DialogContent
        data-slot='form-dialog'
        data-size={size}
        className={cn('flex max-h-[calc(100dvh-2rem)] flex-col gap-0 p-0', DIALOG_SIZE_CLASS[size], className)}
        onInteractOutside={e => submitting && e.preventDefault()}
        onEscapeKeyDown={e => submitting && e.preventDefault()}
      >
        <DialogHeader className='gap-1.5 px-6 pt-6 pb-4 pr-12'>
          <DialogTitle className='type-heading-3'>{title}</DialogTitle>
          {description ? <DialogDescription className='type-body'>{description}</DialogDescription> : null}
        </DialogHeader>
        <form
          id={formId}
          noValidate
          onSubmit={e => {
            e.preventDefault();
            if (!submitting) onSubmit?.(e);
          }}
          className='grid min-h-0 flex-1 gap-4 overflow-y-auto px-6 pb-2'
          aria-busy={submitting || undefined}
        >
          {error ? (
            <Alert variant='destructive' className='rounded-md border-status-danger-border bg-status-danger-bg text-status-danger-fg'>
              <CircleAlert aria-hidden='true' />
              <AlertTitle className='line-clamp-none'>{error.title}</AlertTitle>
              {error.description ? (
                <AlertDescription className='text-status-danger-fg/90'>{error.description}</AlertDescription>
              ) : null}
            </Alert>
          ) : null}
          {children}
        </form>
        <DialogFooter className='mt-4 items-center gap-2 border-t border-border bg-muted/40 px-6 py-4 sm:space-x-0'>
          {footerStart ? <div className='mr-auto flex items-center gap-2'>{footerStart}</div> : null}
          <DialogClose asChild>
            <Button type='button' variant='outline' disabled={submitting}>
              {cancelLabel ?? t('dialog.cancel')}
            </Button>
          </DialogClose>
          {submitLabel ? (
            <Button
              type='submit'
              form={formId}
              variant={destructive ? 'destructive' : 'default'}
              loading={submitting}
              disabled={submitDisabled}
              data-testid={submitTestId}
            >
              {submitLabel}
            </Button>
          ) : null}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

FormDialog.displayName = 'FormDialog';
