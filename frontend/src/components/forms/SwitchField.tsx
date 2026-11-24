import { Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Switch } from '@/components/ui/switch';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';
import { cn } from '@/lib/utils';

export interface SwitchFieldProps extends Omit<React.ComponentProps<typeof Switch>, 'locked' | 'children'> {
  label: React.ReactNode;
  description?: React.ReactNode;
  /**
   * Figma State=Locked: forced by platform policy. The reason is shown in a tooltip on the lock icon
   * and read by screen readers via `aria-describedby`.
   */
  lockedReason?: string;
}

/** Switch with label (immediate effect — no Save button) and the Locked state. */
export function SwitchField({ label, description, lockedReason, size = 'default', className, id, ...props }: SwitchFieldProps) {
  const { t } = useTranslation();
  const autoId = React.useId();
  const switchId = id ?? `${autoId}-switch`;
  const reasonId = `${switchId}-reason`;
  const descriptionId = `${switchId}-description`;
  const locked = Boolean(lockedReason);
  const describedBy = [description ? descriptionId : null, locked ? reasonId : null].filter(Boolean).join(' ') || undefined;

  return (
    <div
      data-slot='switch-field'
      data-state={locked ? 'Locked' : props.disabled ? 'Disabled' : undefined}
      className={cn('flex items-start gap-2', (locked || props.disabled) && 'text-muted-foreground', className)}
    >
      <Switch id={switchId} size={size} locked={locked} aria-describedby={describedBy} className='mt-0.5' {...props} />
      <div className='grid gap-0.5'>
        <span className='flex items-center gap-1.5'>
          <label
            htmlFor={switchId}
            className={cn('type-body text-foreground', (locked || props.disabled) && 'cursor-not-allowed opacity-70', props.disabled && !locked && 'opacity-50')}
          >
            {label}
          </label>
          {locked ? (
            <Tooltip>
              <TooltipTrigger asChild>
                <button
                  type='button'
                  aria-label={`${t('form.locked')}: ${lockedReason}`}
                  className='inline-flex rounded-sm text-muted-foreground outline-none focus-visible:ring-2 focus-visible:ring-ring'
                >
                  <Lock aria-hidden='true' className='size-3.5' />
                </button>
              </TooltipTrigger>
              <TooltipContent>{lockedReason}</TooltipContent>
            </Tooltip>
          ) : null}
        </span>
        {description ? (
          <span id={descriptionId} className='type-caption text-muted-foreground'>
            {description}
          </span>
        ) : null}
        {locked ? (
          <span id={reasonId} className='sr-only'>
            {lockedReason}
          </span>
        ) : null}
      </div>
    </div>
  );
}

SwitchField.displayName = 'SwitchField';
