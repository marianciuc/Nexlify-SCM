import { CircleHelp } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { EmptyState, type EmptyStateProps } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState, type LoadingStatePreset } from '@/components/feedback/LoadingState';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

export type StateFrameType = 'loading' | 'empty' | 'error' | 'noPermission' | 'offline' | 'notFound';

export interface StateFrameProps {
  /** Figma PAT-09 State templates: Loading 28:3283, Empty 28:3653, Error 28:3845, NoPermission 28:4040 (+ Offline, NotFound). */
  type: StateFrameType;
  title?: React.ReactNode;
  description?: React.ReactNode;
  /** Empty: icon in the muted circle. */
  icon?: EmptyStateProps['icon'];
  /** Replaces the default buttons (empty: CTA; error: retry; noPermission/notFound: back). */
  actions?: React.ReactNode;
  /** Error: support reference shown in mono with copy (85 §5 5xx). */
  correlationId?: string | null;
  onRetry?: () => void;
  onBack?: () => void;
  /** NoPermission: missing role name ("Ta funkcja wymaga roli {role}"). */
  requiredRole?: string;
  /** NoPermission: "Kto może nadać uprawnienia?" expandable explanation (84 SCR-010.02). */
  permissionHint?: React.ReactNode;
  /** Loading skeleton shape and repeat count (Table rows by default). */
  loadingPreset?: LoadingStatePreset;
  loadingCount?: number;
  /** `page` (whole content area) or `section` (inside a card / table). */
  size?: 'page' | 'section';
  className?: string;
}

/**
 * State template of a screen (PAT-09). Thin switch over LoadingState / EmptyState / ErrorState so every
 * screen shows L / E / X the same way; never replaced by fixtures on error (spec §4.3).
 */
export function StateFrame({
  type,
  title,
  description,
  icon,
  actions,
  correlationId,
  onRetry,
  onBack,
  requiredRole,
  permissionHint,
  loadingPreset = 'row',
  loadingCount = 6,
  size = 'page',
  className,
}: StateFrameProps) {
  const { t } = useTranslation();
  const [hintOpen, setHintOpen] = React.useState(false);
  const hintId = React.useId();
  const inline = size === 'section' ? 'inline' : 'page';

  let content: React.ReactNode;
  if (type === 'loading') {
    content = <LoadingState preset={loadingPreset} count={loadingCount} />;
  } else if (type === 'empty') {
    content = <EmptyState size={inline} icon={icon} title={title} description={description} actions={actions} />;
  } else {
    const errorType = type === 'error' ? 'error' : type;
    let resolvedActions = actions;
    if (!resolvedActions && type === 'noPermission' && permissionHint) {
      resolvedActions = (
        <>
          <Button variant='outline' aria-expanded={hintOpen} aria-controls={hintId} onClick={() => setHintOpen((v) => !v)}>
            <CircleHelp aria-hidden />
            {t('shell.states.whoGrants')}
          </Button>
          {onBack ? <Button onClick={onBack}>{t('components.error.backToDashboard')}</Button> : null}
        </>
      );
    }
    content = (
      <>
        <ErrorState
          type={errorType}
          size={inline}
          title={title}
          description={description}
          correlationId={correlationId}
          requiredRole={requiredRole}
          onRetry={onRetry}
          onBack={onBack}
          action={resolvedActions}
        />
        {type === 'noPermission' && permissionHint && hintOpen ? (
          <p id={hintId} className='type-body mx-auto max-w-[480px] rounded-md border border-border bg-muted px-4 py-3 text-muted-foreground'>
            {permissionHint}
          </p>
        ) : null}
      </>
    );
  }

  return (
    <div
      data-slot='state-frame'
      data-type={type}
      aria-busy={type === 'loading' || undefined}
      className={cn('flex w-full flex-col', size === 'page' && type !== 'loading' && 'py-6', className)}
    >
      {content}
    </div>
  );
}
StateFrame.displayName = 'StateFrame';
