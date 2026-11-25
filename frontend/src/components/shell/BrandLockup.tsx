import * as React from 'react';

import { NexlifyIcon } from '@/components/brand/NexlifyLogo';
import { cn } from '@/lib/utils';

export interface BrandLockupProps {
  /** Hide the wordmark + SCM tag (collapsed sidebar, 64 px). */
  compact?: boolean;
  /** Ground: `light` (ink wordmark, default) or `rail` (white wordmark on the RAL 5010 rail / auth panel). */
  tone?: 'light' | 'rail';
  className?: string;
}

/** Brand lockup: fan-deck mark (RAL 1003 · 5015 · 6024) + "Nexlify" (Barlow 700, −2 %) + mono SCM tag. */
export function BrandLockup({ compact, tone = 'light', className }: BrandLockupProps) {
  const onRail = tone === 'rail';
  return (
    <span data-slot='brand-lockup' data-tone={tone} className={cn('inline-flex items-center gap-2.5', className)}>
      <NexlifyIcon size={22} />
      {!compact && (
        <>
          <span className={cn('text-xl leading-6 font-bold tracking-[-0.02em]', onRail ? 'text-sidebar-accent-foreground' : 'text-foreground')}>Nexlify</span>
          <span className={cn('font-mono text-[0.625rem] leading-none font-medium', onRail ? 'text-sidebar-foreground/70' : 'text-muted-foreground')}>SCM</span>
        </>
      )}
    </span>
  );
}
BrandLockup.displayName = 'BrandLockup';
