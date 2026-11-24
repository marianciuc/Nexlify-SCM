import { Check, Clock, LoaderCircle, X, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { cn } from '@/lib/utils';

export type ChecklistState = 'ok' | 'running' | 'todo' | 'error';

const STATE_CHIP: Record<ChecklistState, { tone: StatusTone; icon: LucideIcon; labelKey: string }> = {
  ok: { tone: 'success', icon: Check, labelKey: 'shell.checklist.ok' },
  running: { tone: 'progress', icon: LoaderCircle, labelKey: 'shell.checklist.running' },
  todo: { tone: 'muted', icon: Clock, labelKey: 'shell.checklist.todo' },
  error: { tone: 'danger', icon: X, labelKey: 'shell.checklist.error' },
};

export interface ChecklistItem {
  id: string;
  icon: LucideIcon;
  label: React.ReactNode;
  caption?: React.ReactNode;
  /** Standard chip (OK / Trwa / Czeka / Błąd)… */
  state?: ChecklistState;
  /** …or a custom one ("Teraz", "5 min", "Platforma"). */
  chip?: { tone: StatusTone; label: React.ReactNode; icon?: LucideIcon };
}

export interface StatusChecklistProps {
  items: ChecklistItem[];
  /** `plain` rows (SCR-004) or a muted inset panel (SCR-006 "Co dalej", SCR-008 rules). */
  variant?: 'plain' | 'inset';
  title?: React.ReactNode;
  className?: string;
  /** Announce changes (login progress). */
  live?: boolean;
}

/**
 * Row list with an icon tile, a label and a status chip — SCR-004 login steps, SCR-006 next steps,
 * SCR-008 password rules. The chip always carries text (never colour alone).
 */
export function StatusChecklist({ items, variant = 'plain', title, className, live }: StatusChecklistProps) {
  const { t } = useTranslation();
  return (
    <div
      data-slot='status-checklist'
      className={cn(variant === 'inset' && 'rounded-lg bg-muted px-3 py-2', className)}
      aria-live={live ? 'polite' : undefined}
    >
      {title ? <p className='type-body-strong px-1 pt-1 pb-2 text-foreground'>{title}</p> : null}
      <ul className='divide-y divide-border'>
        {items.map((item) => {
          const Icon = item.icon;
          const standard = item.state ? STATE_CHIP[item.state] : null;
          return (
            <li key={item.id} className='flex items-center gap-3 py-2.5'>
              <span
                aria-hidden
                className={cn(
                  'flex size-7 shrink-0 items-center justify-center rounded-md text-muted-foreground',
                  variant === 'inset' ? 'bg-transparent' : 'bg-muted'
                )}
              >
                <Icon className='size-4' />
              </span>
              <span className='flex min-w-0 flex-1 flex-col'>
                <span className='type-body-strong text-foreground'>{item.label}</span>
                {item.caption ? <span className='type-caption text-muted-foreground'>{item.caption}</span> : null}
              </span>
              {item.chip ? (
                <StatusChip tone={item.chip.tone} label={item.chip.label} icon={item.chip.icon} />
              ) : standard ? (
                <StatusChip
                  tone={standard.tone}
                  label={t(standard.labelKey)}
                  icon={standard.icon}
                  className={item.state === 'running' ? '[&>svg]:animate-spin motion-reduce:[&>svg]:animate-none' : undefined}
                />
              ) : null}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
StatusChecklist.displayName = 'StatusChecklist';
