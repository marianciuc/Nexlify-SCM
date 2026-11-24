import { Slot } from '@radix-ui/react-slot';
import { CircleAlert } from 'lucide-react';
import * as React from 'react';
import type {
  ControllerFieldState,
  ControllerRenderProps,
  FieldPath,
  FieldValues,
  UseFormStateReturn,
  Control,
} from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import {
  FormControl,
  FormField as RhfFormField,
  FormItem,
  FormLabel,
  useFormField,
} from '@/components/ui/form';
import { Label } from '@/components/ui/label';
import { cn } from '@/lib/utils';

/** Figma `FormField` (9:633): State Default / Error / Disabled. */
export interface FieldChromeProps {
  label?: React.ReactNode;
  /** Shows the red `*` and sets `aria-required` on the control. */
  required?: boolean;
  /** Helper under the control; replaced by the error message while invalid (Figma). */
  hint?: React.ReactNode;
  disabled?: boolean;
  className?: string;
  labelClassName?: string;
}

function RequiredMark() {
  const { t } = useTranslation();
  return (
    <>
      <span aria-hidden='true' className='text-destructive'>
        *
      </span>
      <span className='sr-only'>({t('form.required')})</span>
    </>
  );
}

const labelRowClass = 'flex items-start gap-0.5 type-body-strong';

/** Error line: icon + text (never colour alone), linked from the control via `aria-describedby`. */
function ErrorLine({ id, children, className }: { id: string; children: React.ReactNode; className?: string }) {
  return (
    <p id={id} data-slot='form-message' className={cn('flex items-start gap-1.5 type-caption text-destructive', className)}>
      <CircleAlert aria-hidden='true' className='mt-px size-3.5 shrink-0' />
      <span>{children}</span>
    </p>
  );
}

function RhfErrorLine({ className }: { className?: string }) {
  const { error, formMessageId } = useFormField();
  if (!error?.message) return null;
  return (
    <ErrorLine id={formMessageId} className={className}>
      {String(error.message)}
    </ErrorLine>
  );
}

function RhfHint({ hint, className }: { hint?: React.ReactNode; className?: string }) {
  const { error, formDescriptionId } = useFormField();
  if (!hint || error?.message) return null;
  return (
    <p id={formDescriptionId} data-slot='form-description' className={cn('type-caption text-muted-foreground', className)}>
      {hint}
    </p>
  );
}

export interface FormFieldRenderArgs<TFieldValues extends FieldValues, TName extends FieldPath<TFieldValues>> {
  field: ControllerRenderProps<TFieldValues, TName>;
  fieldState: ControllerFieldState;
  formState: UseFormStateReturn<TFieldValues>;
}

export interface FormFieldProps<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
> extends FieldChromeProps {
  control: Control<TFieldValues>;
  name: TName;
  /** Renders the control; it receives `id`, `aria-describedby`, `aria-invalid`, `aria-required` via Slot. */
  render: (args: FormFieldRenderArgs<TFieldValues, TName>) => React.ReactElement;
  hintClassName?: string;
  messageClassName?: string;
}

/**
 * react-hook-form field: label (+ required mark), control, hint or error (icon + text).
 * Built on `ui/form` so ids and `aria-describedby` stay consistent with shadcn.
 */
function FormField<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
>({
  control,
  name,
  label,
  required,
  hint,
  disabled,
  className,
  labelClassName,
  hintClassName,
  messageClassName,
  render,
}: FormFieldProps<TFieldValues, TName>) {
  return (
    <RhfFormField
      control={control}
      name={name}
      disabled={disabled}
      render={args => (
        <FormItem className={cn('content-start gap-1.5', className)} data-disabled={disabled || undefined}>
          {label ? (
            <FormLabel
              className={cn(labelRowClass, 'data-[error=true]:text-foreground', disabled && 'opacity-50', labelClassName)}
            >
              {label}
              {required ? <RequiredMark /> : null}
            </FormLabel>
          ) : null}
          <FormControl aria-required={required || undefined}>{render(args)}</FormControl>
          <RhfHint hint={hint} className={hintClassName} />
          <RhfErrorLine className={messageClassName} />
        </FormItem>
      )}
    />
  );
}

FormField.displayName = 'FormField';

export interface FieldProps extends FieldChromeProps {
  /** Error message for controlled (non react-hook-form) usage. */
  error?: React.ReactNode;
  /** Explicit id for the control; generated when omitted. */
  id?: string;
  children: React.ReactElement;
}

/**
 * The same chrome without react-hook-form (controlled components, filters, gallery).
 * The child control receives `id`, `aria-describedby`, `aria-invalid`, `aria-required`.
 */
function Field({ label, required, hint, error, disabled, id, className, labelClassName, children }: FieldProps) {
  const autoId = React.useId();
  const controlId = id ?? `${autoId}-control`;
  const hintId = `${controlId}-hint`;
  const errorId = `${controlId}-error`;
  const describedBy = [error ? errorId : hint ? hintId : null].filter(Boolean).join(' ') || undefined;

  return (
    <div data-slot='field' className={cn('grid content-start gap-1.5', className)} data-disabled={disabled || undefined}>
      {label ? (
        <Label htmlFor={controlId} className={cn(labelRowClass, disabled && 'opacity-50', labelClassName)}>
          {label}
          {required ? <RequiredMark /> : null}
        </Label>
      ) : null}
      <Slot
        id={controlId}
        aria-describedby={describedBy}
        aria-invalid={error ? true : undefined}
        aria-required={required || undefined}
      >
        {children}
      </Slot>
      {error ? (
        <ErrorLine id={errorId}>{error}</ErrorLine>
      ) : hint ? (
        <p id={hintId} className='type-caption text-muted-foreground'>
          {hint}
        </p>
      ) : null}
    </div>
  );
}

Field.displayName = 'Field';

export { FormField, Field };
