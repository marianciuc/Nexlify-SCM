import { ArrowLeft, WifiOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { UserMenu } from '@/components/auth/UserMenu';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

export interface MobileHeaderProps {
  title: React.ReactNode;
  subtitle?: React.ReactNode;
  /** Renders the 48 px ← button. */
  onBack?: () => void;
  /** Figma MobileHeader `Network` (17:3008): Offline shows the warning chip. */
  offline?: boolean;
  /** Replaces the ⋮ user menu. */
  actions?: React.ReactNode;
  className?: string;
}

/**
 * Driver app header, 56 px on the RAL 5010 rail blue (PAT-08): ← back, title + subtitle, Offline chip,
 * ⋮ menu (48 px targets). Buttons inside take the rail ink, hover fill and signal-yellow focus ring.
 */
export function MobileHeader({ title, subtitle, onBack, offline, actions, className }: MobileHeaderProps) {
  const { t } = useTranslation();
  return (
    <header
      data-slot='mobile-header'
      className={cn(
        'sticky top-0 z-30 flex h-14 shrink-0 items-center gap-1 border-b border-sidebar-border bg-sidebar px-1 text-sidebar-accent-foreground',
        '**:data-[slot=button]:text-sidebar-accent-foreground **:data-[slot=button]:hover:bg-sidebar-accent **:data-[slot=button]:hover:text-sidebar-accent-foreground',
        '**:data-[slot=button]:focus-visible:ring-sidebar-ring **:data-[slot=button]:focus-visible:outline-sidebar-ring',
        className
      )}
    >
      {onBack ? (
        <Button variant='ghost' size='icon-lg' onClick={onBack} aria-label={t('components.pageHeader.back')}>
          <ArrowLeft aria-hidden />
        </Button>
      ) : (
        <span className='w-3' aria-hidden />
      )}
      <div className='flex min-w-0 flex-1 flex-col'>
        <h1 className='type-heading-3 truncate text-sidebar-accent-foreground'>{title}</h1>
        {subtitle ? <p className='type-caption truncate text-sidebar-foreground/80'>{subtitle}</p> : null}
      </div>
      {offline ? <StatusChip tone='warning' icon={WifiOff} label={t('shell.mobile.offline')} size='md' /> : null}
      {actions ?? <UserMenu variant='icon' />}
    </header>
  );
}
