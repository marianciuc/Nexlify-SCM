import * as React from 'react';
import type { Control, FieldPath, FieldValues } from 'react-hook-form';

import { FormField } from '@/components/forms/FormField';
import { Input, type InputProps } from '@/components/ui/input';

export interface FormFieldInputProps<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
> extends Omit<InputProps, 'name' | 'defaultValue'> {
  control: Control<TFieldValues>;
  name: TName;
  label?: React.ReactNode;
  /** Helper text under the field (Figma FormField helper). */
  description?: React.ReactNode;
  /** Leading icon (alias of the Input `prefix` adornment). */
  icon?: React.ReactNode;
  required?: boolean;
  containerClassName?: string;
  labelClassName?: string;
}

/** Text input on `FormField`: label, required mark, hint, error (icon + text) linked via aria-describedby. */
export function FormFieldInput<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
>({
  control,
  name,
  label,
  description,
  icon,
  prefix,
  required,
  disabled,
  containerClassName,
  labelClassName,
  type = 'text',
  ...props
}: FormFieldInputProps<TFieldValues, TName>) {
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
      render={({ field }) => (
        <Input
          {...field}
          {...props}
          type={type}
          prefix={prefix ?? icon}
          errorIcon
          disabled={disabled}
          value={field.value ?? ''}
        />
      )}
    />
  );
}
