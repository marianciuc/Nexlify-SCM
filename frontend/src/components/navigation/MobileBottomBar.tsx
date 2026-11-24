import * as React from 'react';

import { cn } from '@/lib/utils';

export interface MobileBottomBarProps {
  /** Primary action — a full-width 48 px Button (`size="lg"` + `className="h-12 flex-1"`). */
  children: React.ReactNode;
  /** Figma `Type=Split`: a secondary 48 px icon button on the left (e.g. call the recipient). */
  secondary?: React.ReactNode;
  className?: string;
}

/** Driver bottom action bar, 72 px (Figma MobileBottomBar 17:3039, Single / Split), touch targets ≥ 48 px. */
export function MobileBottomBar({ children, secondary, className }: MobileBottomBarProps) {
  return (
    <div
      data-slot='mobile-bottom-bar'
      data-type={secondary ? 'split' : 'single'}
      className={cn(
        'sticky bottom-0 z-30 flex h-18 shrink-0 items-center gap-3 border-t border-border bg-background px-4 pb-[env(safe-area-inset-bottom)] [&>*:last-child]:flex-1',
        className
      )}
    >
      {secondary}
      {children}
    </div>
  );
}
