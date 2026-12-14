import React from 'react';

import { cn } from '@/lib/utils';

export interface NexlifyLogoProps extends React.SVGProps<SVGSVGElement> {
  /**
   * 'icon': the fan-deck mark — three enamel strips (RAL 1003 · 5015 · 6024)
   * 'mark': the same strips as a bare SVG (forwards SVG props)
   * 'full': mark + "Nexlify" wordmark & SCM tag
   */
  variant?: 'icon' | 'mark' | 'full';
  size?: 'sm' | 'md' | 'lg' | 'xl';
  showSubtitle?: boolean;
  /** Ground the logo sits on: `light` (ink wordmark, default) or `rail` (white wordmark on RAL 5010). */
  tone?: 'light' | 'rail';
}

/** Height of the mark per size; the wordmark follows it. */
const SIZE_MAP = {
  sm: { icon: 18, word: 'text-base' },
  md: { icon: 22, word: 'text-xl' },
  lg: { icon: 28, word: 'text-2xl' },
  xl: { icon: 36, word: 'text-3xl' },
};

/** Mark geometry: three 5-unit strips, 2-unit gaps, 24 high — a fan-deck swatch stack seen edge-on. */
const MARK_WIDTH = 19;
const MARK_HEIGHT = 24;

function Strips() {
  return (
    <>
      <rect x='0' y='0' width='5' height='24' rx='1' className='fill-enamel-1003' />
      <rect x='7' y='0' width='5' height='24' rx='1' className='fill-enamel-5015' />
      <rect x='14' y='0' width='5' height='24' rx='1' className='fill-enamel-6024' />
    </>
  );
}

/** The Nexlify mark: signal yellow, sky blue and traffic green enamel strips. `size` = height in px. */
export const NexlifyIcon: React.FC<{ className?: string; size?: number }> = ({ className, size = 24 }) => (
  <svg
    viewBox={`0 0 ${MARK_WIDTH} ${MARK_HEIGHT}`}
    width={Math.round((size * MARK_WIDTH) / MARK_HEIGHT)}
    height={size}
    fill='none'
    xmlns='http://www.w3.org/2000/svg'
    className={cn('shrink-0 select-none', className)}
    aria-hidden='true'
  >
    <Strips />
  </svg>
);

export const NexlifyLogo: React.FC<NexlifyLogoProps> = ({ variant = 'icon', size = 'md', showSubtitle = false, tone = 'light', className, ...props }) => {
  const currentSize = SIZE_MAP[size] || SIZE_MAP.md;

  if (variant === 'icon') {
    return <NexlifyIcon size={currentSize.icon} className={className} />;
  }

  if (variant === 'mark') {
    return (
      <svg
        viewBox={`0 0 ${MARK_WIDTH} ${MARK_HEIGHT}`}
        width={Math.round((currentSize.icon * MARK_WIDTH) / MARK_HEIGHT)}
        height={currentSize.icon}
        fill='none'
        xmlns='http://www.w3.org/2000/svg'
        className={cn('shrink-0 select-none', className)}
        {...props}
      >
        <Strips />
      </svg>
    );
  }

  const onRail = tone === 'rail';
  // variant === 'full'
  return (
    <div className={cn('inline-flex items-center gap-2.5 select-none', className)}>
      <NexlifyIcon size={currentSize.icon} />
      <div className='flex flex-col leading-none'>
        <div className='flex items-baseline gap-2'>
          <span className={cn('font-sans leading-none font-bold tracking-[-0.02em]', currentSize.word, onRail ? 'text-sidebar-accent-foreground' : 'text-foreground')}>
            Nexlify
          </span>
          <span className={cn('font-mono text-[0.625rem] leading-none font-medium tracking-normal', onRail ? 'text-sidebar-foreground/70' : 'text-muted-foreground')}>
            SCM
          </span>
        </div>
        {showSubtitle && (
          <span className={cn('type-label mt-1', onRail ? 'text-sidebar-foreground/70' : 'text-muted-foreground')}>Supply Chain Platform</span>
        )}
      </div>
    </div>
  );
};

export default NexlifyLogo;
