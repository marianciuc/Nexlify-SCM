import * as React from 'react';
import type { Control, FieldPath, FieldValues } from 'react-hook-form';

import { Checkbox } from '@/components/ui/checkbox';
import {
  FormControl,
  FormDescription,
  FormField,
  FormItem,
  FormLabel,
  FormMessage,
} from '@/components/ui/form';
import { cn } from '@/lib/utils';

export interface FormFieldCheckboxProps<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
> {
  control: Control<TFieldValues>;
  name: TName;
  label?: React.ReactNode;
  description?: React.ReactNode;
  disabled?: boolean;
  containerClassName?: string;
  labelClassName?: string;
  className?: string;
}

/**
 * Checkbox row: control left, label + hint right (Figma Checkbox). Uses the `ui/form` primitives directly
 * because the label sits beside the control, not above it as in `FormField`.
 */
export function FormFieldCheckbox<
  TFieldValues extends FieldValues = FieldValues,
  TName extends FieldPath<TFieldValues> = FieldPath<TFieldValues>,
>({
  control,
  name,
  label,
  description,
  disabled,
  containerClassName,
  labelClassName,
  className,
}: FormFieldCheckboxProps<TFieldValues, TName>) {
  return (
    <FormField
      control={control}
      name={name}
      render={({ field }) => (
        <FormItem className={cn('flex flex-row items-start gap-2 space-y-0', containerClassName)}>
          <FormControl>
            <Checkbox
              ref={field.ref}
              checked={!!field.value}
              onCheckedChange={field.onChange}
              onBlur={field.onBlur}
              disabled={disabled}
              className={cn('mt-0.5', className)}
            />
          </FormControl>
          <div className='grid gap-0.5'>
            {label && (
              <FormLabel className={cn('type-body cursor-pointer data-[error=true]:text-foreground', labelClassName)}>
                {label}
              </FormLabel>
            )}
            {description && (
              <FormDescription className='type-caption text-muted-foreground'>{description}</FormDescription>
            )}
            <FormMessage className='type-caption' />
          </div>
        </FormItem>
      )}
    />
  );
}
