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

/**
 * WorkspaceCard (22:3634) as an enamel swatch card: workspace tile + RAL code, name, scope, "Otwórz →".
 * Hover / focus = border in the workspace enamel (no lift); Disabled = outline swatch + the reason.
 */
export function WorkspaceCard({ workspace, to, disabledReason, onOpen, className }: WorkspaceCardProps) {
  const { t } = useTranslation();
  const def = WORKSPACES[workspace];
  const accent = WORKSPACE_ACCENT[workspace];
  const Icon = def.icon;
  const disabled = !to || Boolean(disabledReason);

  const body = (
    <>
      <span aria-hidden className='flex w-full items-center gap-3'>
        <span
          className={cn(
            'flex size-10 items-center justify-center rounded-sm',
            disabled ? 'swatch-outline text-muted-foreground' : [accent.bg, accent.fg]
          )}
          style={disabled ? ({ '--swatch': accent.swatch } as React.CSSProperties) : undefined}
        >
          <Icon className='size-5' />
        </span>
        <span className='type-label ml-auto text-muted-foreground'>RAL {accent.ral}</span>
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

  const base = 'flex h-full flex-col items-start gap-3 rounded-lg border bg-card p-5 text-left';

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
        'border-border outline-none transition-[border-color,box-shadow] duration-(--dur-fast) ease-(--ease-out) hover:border-(--ws-accent) hover:ring-1 hover:ring-(--ws-accent) focus-visible:border-(--ws-accent) focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
        className
      )}
      style={{ '--ws-accent': `var(--${def.marker})` } as React.CSSProperties}
    >
      {body}
    </Link>
  );
}
WorkspaceCard.displayName = 'WorkspaceCard';
