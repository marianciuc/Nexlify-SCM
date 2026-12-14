import * as React from 'react';
import type { Control, FieldPath, FieldValues } from 'react-hook-form';

import { FormField } from '@/components/forms/FormField';
import { Input, type InputProps } from '@/components/ui/input';
import { cn } from '@/lib/utils';

export interface FormFieldNumberProps<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
> extends Omit<InputProps, 'name' | 'defaultValue' | 'type'> {
  control: Control<TFieldValues>;
  name: TName;
  label?: React.ReactNode;
  description?: React.ReactNode;
  /** Leading icon (alias of the Input `prefix` adornment). */
  icon?: React.ReactNode;
  required?: boolean;
  containerClassName?: string;
  labelClassName?: string;
}

/** Numeric input on `FormField`; casts to `number` (empty → `undefined`). Units via `suffix` ("zł", "szt."). */
export function FormFieldNumber<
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
  className,
  ...props
}: FormFieldNumberProps<TFieldValues, TName>) {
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
          {...props}
          name={field.name}
          ref={field.ref}
          onBlur={field.onBlur}
          type='number'
          prefix={prefix ?? icon}
          errorIcon
          disabled={disabled}
          value={field.value !== undefined && field.value !== null ? field.value : ''}
          onChange={e => {
            const val = e.target.value;
            if (val === '') {
              field.onChange(undefined);
            } else {
              const parsed = Number(val);
              field.onChange(isNaN(parsed) ? val : parsed);
            }
          }}
          className={cn('tabular-nums', className)}
        />
      )}
    />
  );
}
