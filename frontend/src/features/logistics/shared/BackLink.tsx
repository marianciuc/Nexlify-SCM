import { Link, type LinkProps } from '@tanstack/react-router';
import { ArrowLeft } from 'lucide-react';
import type * as React from 'react';

/** Figma PageHeader back link (ghost sm, ArrowLeft, primary text) above the title, as on SCR-406. */
export function BackLink({ children, ...link }: LinkProps & { children: React.ReactNode }) {
  return (
    <Link
      {...link}
      className='type-body-strong inline-flex w-fit items-center gap-1.5 rounded-sm text-primary outline-none hover:underline focus-visible:ring-2 focus-visible:ring-ring'
    >
      <ArrowLeft aria-hidden className='size-4' />
      {children}
    </Link>
  );
}

/** Muted info note under a card (Figma SCR-410 / 414 / 418). */
export function OpsNote({ icon: Icon, children }: { icon: React.ComponentType<{ className?: string; 'aria-hidden'?: boolean }>; children: React.ReactNode }) {
  return (
    <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
      <Icon aria-hidden className='mt-px size-4 shrink-0' />
      <span>{children}</span>
    </p>
  );
}
