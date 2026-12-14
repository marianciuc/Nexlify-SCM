import { CircleCheck, CircleDashed, CircleX, Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

/** Figma `DocumentChecklist` (22:3224) `Type`: KYB documents (SCR-803) / onboarding steps (SCR-801). */
export type DocumentChecklistType = 'KYB' | 'Onboarding';
export type ChecklistItemStatus = 'done' | 'missing' | 'rejected';

export interface ChecklistItem {
  id: string;
  title: React.ReactNode;
  /** File + decision, step summary, or the rejection reason (shown in danger colour when rejected). */
  description?: React.ReactNode;
  status: ChecklistItemStatus;
  /** Overrides the default action label (KYB: Prześlij / Prześlij ponownie, Onboarding: Uzupełnij). */
  actionLabel?: string;
}

export interface DocumentChecklistProps extends Omit<React.ComponentProps<'ul'>, 'children'> {
  type: DocumentChecklistType;
  items: ReadonlyArray<ChecklistItem>;
  /** Action for missing / rejected items. Without it no buttons are rendered. */
  onAction?: (id: string) => void;
  /** Opens an uploaded file (done / rejected items) — the title becomes a link-style button (e.g. DLG-010 preview). */
  onOpen?: (id: string) => void;
  disabled?: boolean;
}

const ICON = {
  done: { Icon: CircleCheck, className: 'text-status-success-fg' },
  missing: { Icon: CircleDashed, className: 'text-muted-foreground' },
  rejected: { Icon: CircleX, className: 'text-status-danger-fg' },
} as const;

/** Required documents / onboarding steps: uploaded ✓, missing (action), rejected (reason + re-upload). */
export function DocumentChecklist({ type, items, onAction, onOpen, disabled, className, ...props }: DocumentChecklistProps) {
  const { t } = useTranslation();
  const kyb = type === 'KYB';
  return (
    <ul
      data-slot='document-checklist'
      data-type={type}
      className={cn('w-full max-w-[520px] overflow-hidden rounded-lg border border-border bg-card', className)}
      {...props}
    >
      {items.map((item, i) => {
        const { Icon, className: iconClass } = ICON[item.status];
        const rejected = item.status === 'rejected';
        const label =
          item.actionLabel ?? (kyb ? t(rejected ? 'domain.checklist.reupload' : 'domain.checklist.upload') : t('domain.checklist.complete'));
        return (
          <li
            key={item.id}
            data-status={item.status}
            className={cn('flex items-center gap-3 px-4 py-3', i < items.length - 1 && 'border-b border-border', rejected && 'bg-status-danger-bg')}
          >
            <Icon aria-hidden='true' className={cn('size-5 shrink-0', iconClass)} />
            <div className='flex min-w-0 flex-1 flex-col'>
              {onOpen && item.status !== 'missing' ? (
                <button
                  type='button'
                  onClick={() => onOpen(item.id)}
                  className='w-fit rounded-sm text-left type-body-strong text-foreground underline-offset-4 outline-none hover:underline focus-visible:ring-2 focus-visible:ring-ring'
                >
                  {item.title}
                  <span className='sr-only'>{` — ${t(`domain.checklist.status.${item.status}`)}`}</span>
                </button>
              ) : (
                <span className='type-body-strong text-foreground'>
                  {item.title}
                  <span className='sr-only'>{` — ${t(`domain.checklist.status.${item.status}`)}`}</span>
                </span>
              )}
              {item.description ? (
                <span className={cn('type-caption', rejected ? 'text-status-danger-fg' : 'text-muted-foreground')}>{item.description}</span>
              ) : null}
            </div>
            {item.status !== 'done' && onAction ? (
              <Button type='button' variant='outline' size='sm' className='type-body-strong' disabled={disabled} onClick={() => onAction(item.id)}>
                {kyb ? <Upload aria-hidden='true' /> : null}
                {label}
              </Button>
            ) : null}
          </li>
        );
      })}
    </ul>
  );
}

DocumentChecklist.displayName = 'DocumentChecklist';
