import * as React from 'react';
import { Cell, Pie, PieChart } from 'recharts';

import { ChartContainer, ChartTooltip, ChartTooltipContent, type ChartConfig } from '@/components/ui/chart';
import { formatPercent } from '@/lib/format';

import { CHART_RAL, CHART_TOOLTIP_CLASS, CHART_TOOLTIP_LABEL_CLASS, chartColorVar, type ChartColor } from './chart-types';
import { ChartCard, type ChartCardProps } from './ChartCard';

export interface DonutSlice {
  key: string;
  label: string;
  value: number;
  color?: ChartColor;
}

export interface DonutChartCardProps extends Omit<ChartCardProps, 'children' | 'legend'> {
  slices: DonutSlice[];
  /** Big number in the centre (kpi style), e.g. "1 284". */
  centerValue?: React.ReactNode;
  /** Caption under the centre value, e.g. "pozycji". */
  centerLabel?: React.ReactNode;
  valueFormatter?: (value: number) => string;
  /** Plot diameter (Figma 180). */
  size?: number;
}

/** Figma Chart Type=Donut — share of categories, centre total, legend with percentages on the right. */
export function DonutChartCard({
  slices,
  centerValue,
  centerLabel,
  valueFormatter,
  size = 180,
  ...card
}: DonutChartCardProps) {
  const total = slices.reduce((sum, s) => sum + s.value, 0);
  const colorOf = (s: DonutSlice, i: number): ChartColor => s.color ?? (((i % 5) + 1) as ChartColor);
  const config: ChartConfig = Object.fromEntries(
    slices.map((s, i) => [s.key, { label: s.label, color: chartColorVar(colorOf(s, i)) }])
  );
  const share = (v: number) => (total > 0 ? formatPercent(v / total, { maximumFractionDigits: 0 }) : '—');

  return (
    <ChartCard {...card} height={size}>
      <div className='flex flex-wrap items-center justify-center gap-6 sm:justify-start sm:gap-8'>
        <div className='relative shrink-0' style={{ width: size, height: size }}>
          <ChartContainer config={config} className='aspect-square size-full' initialDimension={{ width: size, height: size }}>
            <PieChart>
              <ChartTooltip
                content={
                  <ChartTooltipContent
                    className={CHART_TOOLTIP_CLASS}
                    labelClassName={CHART_TOOLTIP_LABEL_CLASS}
                    nameKey='key'
                    hideLabel
                    formatter={valueFormatter ? (v) => valueFormatter(Number(v)) : undefined}
                  />
                }
              />
              <Pie
                data={slices}
                dataKey='value'
                nameKey='key'
                innerRadius='62%'
                outerRadius='100%'
                stroke='var(--card)'
                strokeWidth={1.5}
                startAngle={90}
                endAngle={-270}
                isAnimationActive={false}
              >
                {slices.map((s, i) => (
                  <Cell key={s.key} fill={chartColorVar(colorOf(s, i))} />
                ))}
              </Pie>
            </PieChart>
          </ChartContainer>
          {(centerValue ?? centerLabel) && (
            <div className='pointer-events-none absolute inset-0 flex flex-col items-center justify-center'>
              {centerValue && <span className='type-kpi text-foreground'>{centerValue}</span>}
              {centerLabel && <span className='type-caption text-muted-foreground'>{centerLabel}</span>}
            </div>
          )}
        </div>
        <ul className='flex flex-col gap-2'>
          {slices.map((s, i) => (
            <li key={s.key} className='type-body flex items-center gap-2 whitespace-nowrap text-foreground'>
              <span
                aria-hidden
                className='swatch-solid size-3 shrink-0 rounded-[1px]'
                style={{ '--swatch': chartColorVar(colorOf(s, i)) } as React.CSSProperties}
              />
              <span>
                {s.label} <span className='type-mono text-muted-foreground'>{share(s.value)}</span>
                {valueFormatter && <span className='sr-only'> ({valueFormatter(s.value)})</span>}
              </span>
              <span aria-hidden className='type-label text-muted-foreground/70'>
                {CHART_RAL[colorOf(s, i)]}
              </span>
            </li>
          ))}
        </ul>
      </div>
    </ChartCard>
  );
}
DonutChartCard.displayName = 'DonutChartCard';
