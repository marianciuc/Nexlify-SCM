import * as React from 'react';

import { cn } from '@/lib/utils';

export interface MobileBottomBarProps {
  /** Primary action — a full-width 48 px Button (`size="lg"` + `className="h-12 flex-1"`). */
  children: React.ReactNode;
  /** Figma `Type=Split`: a secondary 48 px icon button on the left (e.g. call the recipient). */
  secondary?: React.ReactNode;
  className?: string;
}

/**
 * Driver bottom action bar, 72 px white plate with a top rule (Figma MobileBottomBar 17:3039, Single / Split).
 * Every child is a ≥ 48 px touch target; the primary action carries the signal-yellow fill.
 */
export function MobileBottomBar({ children, secondary, className }: MobileBottomBarProps) {
  return (
    <div
      data-slot='mobile-bottom-bar'
      data-type={secondary ? 'split' : 'single'}
      className={cn(
        'sticky bottom-0 z-30 flex min-h-18 shrink-0 items-center gap-3 border-t border-border bg-card px-4 pb-[env(safe-area-inset-bottom)] [&>*]:min-h-12 [&>*]:min-w-12 [&>*:last-child]:flex-1',
        className
      )}
    >
      {secondary}
      {children}
    </div>
  );
}
