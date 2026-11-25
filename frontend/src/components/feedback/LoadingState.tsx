import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';

export type LoadingStatePreset = 'text' | 'row' | 'card' | 'chart' | 'map';

export interface LoadingStateProps {
  /** Figma Skeleton `Type` (11:886): Text, Row, Card, Chart, Map. */
  preset?: LoadingStatePreset;
  /** How many times the preset repeats (rows of a list, cards of a grid). */
  count?: number;
  /** Screen-reader label; defaults to "Wczytywanie…". */
  label?: string;
  className?: string;
}

/** Figma bones are `muted`; the shadcn Skeleton default (`accent`) is overridden here. */
function Bone({ className }: { className?: string }) {
  return <Skeleton className={cn('shrink-0 rounded-sm bg-muted', className)} />;
}

const CHART_BARS = ['h-[60px]', 'h-[90px]', 'h-[40px]', 'h-[120px]', 'h-[80px]', 'h-[140px]', 'h-[100px]', 'h-[70px]'];

function PresetBlock({ preset }: { preset: LoadingStatePreset }) {
  switch (preset) {
    case 'row':
      return (
        <div className='flex h-10 items-center gap-4 border-b border-border px-3'>
          <Bone className='size-4' />
          <Bone className='h-3 w-[120px]' />
          <Bone className='hidden h-3 w-[200px] sm:block' />
          <Bone className='h-5 w-[72px]' />
          <Bone className='ml-auto h-3 w-[80px]' />
        </div>
      );
    case 'card':
      return (
        <div className='flex flex-col gap-2 rounded-lg border border-border bg-card px-4 py-3.5'>
          <Bone className='h-2.5 w-24' />
          <Bone className='h-8 w-[140px]' />
          <Bone className='h-2.5 w-full max-w-[200px]' />
        </div>
      );
    case 'chart':
      return (
        <div className='flex h-[180px] items-end gap-3 rounded-lg border border-border bg-card p-4'>
          {CHART_BARS.map((h, i) => (
            <Bone key={i} className={cn('w-6 rounded-[1px]', h)} />
          ))}
        </div>
      );
    case 'map':
      return <Bone className='h-[220px] w-full rounded-lg' />;
    case 'text':
    default:
      return (
        <div className='flex flex-col gap-2'>
          <Bone className='h-3 w-full max-w-[240px]' />
          <Bone className='h-3 w-full max-w-[200px]' />
          <Bone className='h-3 w-full max-w-[160px]' />
        </div>
      );
  }
}

/** Skeleton presets in the shape of the target content — no full-page spinner (Figma Skeleton 11:886). */
export function LoadingState({ preset = 'text', count = 1, label, className }: LoadingStateProps) {
  const { t } = useTranslation();
  return (
    <div
      data-slot='loading-state'
      data-preset={preset}
      role='status'
      aria-busy='true'
      className={cn(
        preset === 'card' && count > 1 ? 'grid gap-3 sm:grid-cols-2 lg:grid-cols-4' : 'flex flex-col',
        preset !== 'row' && 'gap-3',
        className
      )}
    >
      <span className='sr-only'>{label ?? t('components.loading.label')}</span>
      {Array.from({ length: Math.max(1, count) }, (_, i) => (
        <PresetBlock key={i} preset={preset} />
      ))}
    </div>
  );
}
LoadingState.displayName = 'LoadingState';
