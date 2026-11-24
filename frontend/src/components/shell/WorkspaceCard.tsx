import { Link } from '@tanstack/react-router';
import { ArrowRight } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { WORKSPACES, type WorkspaceId } from '@/lib/access';
import { cn } from '@/lib/utils';

import { WORKSPACE_ACCENT } from './workspace-accent';

export interface WorkspaceCardProps {
  workspace: WorkspaceId;
  /** Landing route; omitted together with `disabledReason` for the Disabled state. */
  to?: string;
  /** Disabled: the user lacks the role / capability — the reason is always shown (Figma). */
  disabledReason?: React.ReactNode;
  onOpen?: (workspace: WorkspaceId) => void;
  className?: string;
}

/** Figma WorkspaceCard (22:3634): accent tile 40 + name + scope + "Otwórz →"; Hover = 2 px ws border + shadow. */
export function WorkspaceCard({ workspace, to, disabledReason, onOpen, className }: WorkspaceCardProps) {
  const { t } = useTranslation();
  const def = WORKSPACES[workspace];
  const accent = WORKSPACE_ACCENT[workspace];
  const Icon = def.icon;
  const disabled = !to || Boolean(disabledReason);

  const body = (
    <>
      <span aria-hidden className={cn('flex size-10 items-center justify-center rounded-lg text-white', accent.bg, disabled && 'opacity-50')}>
        <Icon className='size-5' />
      </span>
      <span className='flex flex-col gap-1'>
        <span className='type-heading-3 text-card-foreground'>{t(`${def.i18nKey}.title`)}</span>
        <span className='type-body text-muted-foreground'>{t(`shell.workspaceScope.${workspace}`)}</span>
      </span>
      {disabled ? (
        <span className='type-caption text-muted-foreground'>{disabledReason}</span>
      ) : (
        <span className='type-body-strong flex items-center gap-1 text-primary'>
          {t('shell.workspacePicker.open')}
          <ArrowRight aria-hidden className='size-3.5' />
        </span>
      )}
    </>
  );

  const base = 'flex h-full flex-col items-start gap-3 rounded-xl border bg-card p-5 text-left';

  if (disabled) {
    return (
      <div data-slot='workspace-card' data-state='disabled' aria-disabled className={cn(base, 'border-border opacity-80', className)}>
        {body}
      </div>
    );
  }

  return (
    <Link
      to={to}
      data-slot='workspace-card'
      data-workspace={workspace}
      onClick={() => onOpen?.(workspace)}
      className={cn(
        base,
        'border-border outline-none transition-[border-color,box-shadow] hover:border-(--ws-accent) hover:shadow-md hover:ring-1 hover:ring-(--ws-accent) focus-visible:border-(--ws-accent) focus-visible:shadow-md focus-visible:ring-1 focus-visible:ring-(--ws-accent)',
        className
      )}
      style={{ '--ws-accent': `var(--${def.marker})` } as React.CSSProperties}
    >
      {body}
    </Link>
  );
}
WorkspaceCard.displayName = 'WorkspaceCard';
