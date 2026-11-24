import * as React from 'react';

import { NexlifyIcon } from '@/components/brand/NexlifyLogo';
import { cn } from '@/lib/utils';

export interface BrandLockupProps {
  /** Hide the wordmark + SCM tag (collapsed sidebar, 64 px). */
  compact?: boolean;
  className?: string;
}

/** Figma Brand/Logo `Lockup SCM` (7:18): mark 32 + "Nexlify" (20/28 semibold, −2 %) + mono SCM tag. */
export function BrandLockup({ compact, className }: BrandLockupProps) {
  return (
    <span data-slot='brand-lockup' className={cn('inline-flex items-center gap-2.5', className)}>
      <NexlifyIcon size={32} />
      {!compact && (
        <>
          <span className='text-xl leading-7 font-semibold tracking-[-0.02em] text-foreground'>Nexlify</span>
          <span className='type-mono-strong rounded-sm border border-border px-1.5 py-px text-muted-foreground'>SCM</span>
        </>
      )}
    </span>
  );
}
BrandLockup.displayName = 'BrandLockup';
