import * as React from 'react';
import type { Control, FieldPath, FieldValues } from 'react-hook-form';

import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { FormField } from '@/components/forms/FormField';
import { Textarea } from '@/components/ui/textarea';

export interface FormFieldTextareaProps<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
> extends Omit<React.ComponentProps<'textarea'>, 'name' | 'defaultValue'> {
  control: Control<TFieldValues>;
  name: TName;
  label?: React.ReactNode;
  description?: React.ReactNode;
  required?: boolean;
  containerClassName?: string;
  labelClassName?: string;
  /** Shows "n / maxLength" in the bottom-right corner (Figma Textarea counter). Requires `maxLength`. */
  showCount?: boolean;
}

/** Textarea on `FormField` (Figma Textarea rows 3 / 6). */
export function FormFieldTextarea<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
>({
  control,
  name,
  label,
  description,
  required,
  disabled,
  containerClassName,
  labelClassName,
  rows = 3,
  showCount,
  ...props
}: FormFieldTextareaProps<TFieldValues, TName>) {
  return (
    <FormField
      control={control}
      name={name}
      label={label}
      hint={description}
      required={required}
      disabled={disabled}
      className={containerClassName}
      labelClassName={labelClassName}
      render={({ field }) =>
        showCount && props.maxLength ? (
          <CountedTextarea {...field} {...props} maxLength={props.maxLength} disabled={disabled} rows={rows} value={field.value ?? ''} />
        ) : (
          <Textarea {...field} {...props} disabled={disabled} rows={rows} value={field.value ?? ''} />
        )
      }
    />
  );
}
