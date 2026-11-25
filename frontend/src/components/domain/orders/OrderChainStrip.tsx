import { useGSAP } from '@gsap/react';
import gsap from 'gsap';
import * as React from 'react';

import { type StatusTone, SWATCH_TILE_HATCH, TONE_SWATCH } from '@/components/status/status-meta';
import { cn } from '@/lib/utils';

gsap.registerPlugin(useGSAP);

/** Stage state: done (passed), active (current filter / stage), pending (in progress), idle (untouched). */
export type OrderChainStageState = 'done' | 'active' | 'pending' | 'idle';

export interface OrderChainStage {
  key: string;
  label: string;
  /** Stage code shown in mono, e.g. `05`. */
  code: string;
  /** Orders in the stage (mono, right-aligned). */
  count?: number;
  /** Enamel of the stage (status tone). */
  tone: StatusTone;
  /**
   * RAL code of the stage enamel, printed small top-right, e.g. "RAL 2009". A known code also paints the stage in
   * that enamel (otherwise the tone's enamel is used).
   */
  ral?: string;
  state?: OrderChainStageState;
}

export interface OrderChainStripProps extends Omit<React.ComponentProps<'ol'>, 'children' | 'onSelect'> {
  stages: ReadonlyArray<OrderChainStage>;
  /** Selected stage — rendered as the solid enamel plate with the signal marker. */
  activeKey?: string;
  /** Makes every stage a toggle button (`aria-pressed`). Without it the strip is a static list. */
  onSelect?: (key: string) => void;
  className?: string;
}

/** Solid-fill ink per enamel: yellow enamels take dark ink, the rest take the ground colour. */
const ACTIVE_INK: Record<StatusTone, string> = {
  neutral: 'text-background',
  info: 'text-background',
  progress: 'text-background',
  warning: 'text-signal-foreground',
  success: 'text-background',
  danger: 'text-background',
  muted: 'text-foreground',
};

/**
 * RAL code → enamel token, so the printed code and the painted colour never disagree. Status enamels use their
 * lifted (dark-mode aware) tokens; orange 2009 uses chart-2 (the same enamel, lifted at night).
 */
const RAL_SWATCH: Record<string, string> = {
  '5015': 'var(--status-info-border)',
  '4005': 'var(--status-progress-border)',
  '1003': 'var(--status-warning-border)',
  '6024': 'var(--status-success-border)',
  '3020': 'var(--status-danger-border)',
  '2009': 'var(--chart-2)',
  '5010': 'var(--chart-1)',
  '4006': 'var(--enamel-4006)',
  '1005': 'var(--enamel-1005)',
  '7016': 'var(--enamel-7016)',
};

const stageSwatch = (stage: OrderChainStage): string =>
  (stage.ral && RAL_SWATCH[stage.ral.replace(/\D/g, '')]) || TONE_SWATCH[stage.tone];

function prefersReducedMotion(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  );
}

/**
 * Selection marker: one signal-yellow bar under the strip that travels to the selected plate
 * (220 ms expo-out + one damped settle of its width); reduced motion = instant.
 */
function useChainMarker(
  scopeRef: React.RefObject<HTMLDivElement | null>,
  markerRef: React.RefObject<HTMLSpanElement | null>,
  activeIndex: number,
  stageCount: number
) {
  const placed = React.useRef(false);
  const seat = React.useCallback(
    (animate: boolean) => {
      const scope = scopeRef.current;
      const marker = markerRef.current;
      if (!scope || !marker) return;
      const item = activeIndex >= 0 ? scope.querySelectorAll<HTMLElement>('li[data-state]')[activeIndex] : undefined;
      if (!item) {
        gsap.set(marker, { autoAlpha: 0 });
        placed.current = false;
        return;
      }
      const x = item.offsetLeft;
      const width = item.offsetWidth;
      if (!animate || !placed.current || prefersReducedMotion()) {
        gsap.set(marker, { x, width, autoAlpha: 1, scaleX: 1 });
        placed.current = true;
        return;
      }
      gsap
        .timeline({ defaults: { overwrite: 'auto' } })
        .to(marker, { x, width, autoAlpha: 1, duration: 0.22, ease: 'expo.out' }, 0)
        .fromTo(marker, { scaleX: 1.08 }, { scaleX: 1, duration: 0.28, ease: 'power3.out' }, 0);
    },
    [scopeRef, markerRef, activeIndex]
  );

  useGSAP(() => seat(true), { dependencies: [seat, stageCount], scope: scopeRef });

  // Plates flex with the container: re-seat (no animation) when the strip resizes.
  React.useEffect(() => {
    const scope = scopeRef.current;
    if (!scope || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => seat(false));
    observer.observe(scope);
    return () => observer.disconnect();
  }, [scopeRef, seat]);
}

/**
 * The order chain — Nexlify's signature strip of joined enamel stage plates (RFQ → offer → order → picking →
 * in transit → delivered → invoice). Each plate carries an enamel swatch band on top, the stage code in mono with
 * the enamel's RAL code, the label and the count. Form encodes state: active = solid enamel plate, pending =
 * hatched band (the hatch never sits under text), done/idle = solid / muted rule on a white plate. The current
 * selection is marked by a signal-yellow bar under the strip that travels between plates.
 * Scrolls horizontally on narrow widths.
 */
export function OrderChainStrip({ stages, activeKey, onSelect, className, ...props }: OrderChainStripProps) {
  const interactive = Boolean(onSelect);
  const scopeRef = React.useRef<HTMLDivElement>(null);
  const markerRef = React.useRef<HTMLSpanElement>(null);
  const activeIndex = stages.findIndex(stage =>
    activeKey !== undefined ? stage.key === activeKey : stage.state === 'active'
  );
  useChainMarker(scopeRef, markerRef, activeIndex, stages.length);

  return (
    <div
      ref={scopeRef}
      data-slot='order-chain'
      className={cn('relative w-full snap-x overflow-x-auto pb-[3px] [scrollbar-width:thin]', className)}
    >
      <ol data-slot='order-chain-strip' className='flex min-w-full rounded-md border border-border bg-card' {...props}>
        {stages.map((stage, index) => {
          const active = index === activeIndex;
          const state: OrderChainStageState = active
            ? 'active'
            : stage.state === 'active'
              ? 'idle'
              : (stage.state ?? 'idle');
          const form = state === 'active' ? 'solid' : state === 'pending' ? 'hatched' : 'outline';
          const swatch = stageSwatch(stage);

          const body = (
            <>
              {/* Swatch band: the only place the hatch lives, so code / label / count sit on a clean plate. */}
              <span
                aria-hidden='true'
                data-slot='order-chain-band'
                className={cn(
                  'absolute inset-x-0 top-0',
                  state === 'pending'
                    ? 'h-2 border-b border-[var(--swatch)]'
                    : state === 'idle'
                      ? 'h-[3px] bg-[var(--swatch)] opacity-45'
                      : 'h-[3px] bg-[var(--swatch)]'
                )}
                style={state === 'pending' ? SWATCH_TILE_HATCH : undefined}
              />
              <span className='flex items-center justify-between gap-2'>
                <span className={cn('type-mono text-xs', state === 'active' ? 'opacity-90' : 'text-muted-foreground')}>
                  {stage.code}
                </span>
                {stage.ral ? (
                  <span
                    data-slot='order-chain-ral'
                    className={cn(
                      'font-mono text-[10px] leading-3 tracking-tight whitespace-nowrap',
                      state === 'active' ? 'opacity-80' : 'text-muted-foreground'
                    )}
                  >
                    {stage.ral}
                  </span>
                ) : null}
              </span>
              <span className='flex items-end justify-between gap-2'>
                <span className={cn('type-body-strong min-w-0 truncate', state === 'idle' && 'text-muted-foreground')}>
                  {stage.label}
                </span>
                {stage.count !== undefined ? (
                  <span
                    data-slot='order-chain-count'
                    className={cn(
                      'shrink-0 font-mono text-xl leading-6 font-semibold [font-variant-numeric:tabular-nums_slashed-zero]',
                      state === 'idle' && 'text-muted-foreground'
                    )}
                  >
                    {stage.count}
                  </span>
                ) : null}
              </span>
            </>
          );

          const plate = cn(
            'relative flex h-full w-full flex-col gap-1.5 px-3 pt-4 pb-2.5 text-left',
            state === 'active' ? cn('swatch-solid border-0', ACTIVE_INK[stage.tone]) : 'text-foreground'
          );

          return (
            <li
              key={stage.key}
              data-state={state}
              data-tone={stage.tone}
              data-form={form}
              aria-current={!interactive && active ? 'step' : undefined}
              className={cn('min-w-[8.5rem] flex-1 shrink-0 snap-start', index > 0 && 'border-l border-border')}
              style={{ '--swatch': swatch } as React.CSSProperties}
            >
              {interactive ? (
                <button
                  type='button'
                  aria-pressed={active}
                  onClick={() => onSelect?.(stage.key)}
                  className={cn(
                    plate,
                    'cursor-pointer outline-none transition-colors duration-[140ms] ease-[var(--ease-out)]',
                    state !== 'active' && 'hover:bg-accent/40',
                    'focus-visible:z-10 focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring'
                  )}
                >
                  {body}
                </button>
              ) : (
                <div className={plate}>{body}</div>
              )}
            </li>
          );
        })}
      </ol>
      <span
        ref={markerRef}
        aria-hidden='true'
        data-slot='order-chain-marker'
        className='invisible absolute bottom-0 left-0 h-[3px] w-0 origin-center bg-signal'
      />
    </div>
  );
}

OrderChainStrip.displayName = 'OrderChainStrip';
