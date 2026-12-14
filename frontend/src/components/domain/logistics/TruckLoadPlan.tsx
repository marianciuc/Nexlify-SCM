import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

import { routeColorVar } from './route-colors';

/** Figma TruckLoadPlan `Vehicle`. */
export type TruckVehicle = 'VAN' | 'TRUCK' | 'SEMI';

/** One pallet place. `null` = still waiting to be loaded (dashed frame). */
export interface TruckPallet {
  /** Unloading stop number (1 = first stop) — drives colour (route/N) and the printed number. */
  stop: number;
  /** Loaded against LIFO order (destructive outline). */
  wrongOrder?: boolean;
}

interface VehicleLayout {
  rows: number;
  cols: number;
  slotW: number;
}

/** Pallet grid per vehicle: rows across the width, columns from the cab to the doors. */
export const TRUCK_LAYOUT: Record<TruckVehicle, VehicleLayout> = {
  VAN: { rows: 2, cols: 3, slotW: 76 },
  TRUCK: { rows: 2, cols: 8, slotW: 56 },
  SEMI: { rows: 3, cols: 11, slotW: 56 },
};

const SLOT_H = 40;
const GAP = 4;
const PAD = 6;
const CAB_W = 36;
const STROKE = 2;

export interface TruckLoadPlanProps {
  vehicle: TruckVehicle;
  /**
   * Pallet places in row-major order (row 0 left → right, starting at the cab). Missing entries are
   * treated as empty places; extra entries are ignored.
   */
  slots: (TruckPallet | null)[];
  /** Caption above the plan (defaults to the vehicle description). */
  caption?: string;
  /** Hide the legend under the plan. */
  hideLegend?: boolean;
  className?: string;
}

/**
 * Top-down load plan (Figma TruckLoadPlan 19:3062, DRW-401 / SCR-319): pallets coloured and numbered by
 * unloading stop, last stop nearest the cab (LIFO). SVG so it scales down on narrow screens.
 */
export function TruckLoadPlan({
  vehicle,
  slots,
  caption,
  hideLegend = false,
  className,
}: TruckLoadPlanProps) {
  const { t } = useTranslation();
  const { rows, cols, slotW } = TRUCK_LAYOUT[vehicle];
  const cargoW = PAD * 2 + cols * slotW + (cols - 1) * GAP + STROKE;
  const cargoH = PAD * 2 + rows * SLOT_H + (rows - 1) * GAP + STROKE;
  const width = CAB_W + cargoW;
  const height = cargoH;
  const cabH = Math.min(100, cargoH);
  const title = caption ?? t(`ops.truck.vehicle.${vehicle}`);

  const places = Array.from({ length: rows * cols }, (_, i) => slots[i] ?? null);

  return (
    <figure
      data-slot='truck-load-plan'
      data-vehicle={vehicle}
      className={cn('flex min-w-0 flex-col gap-2', className)}
    >
      <figcaption className='type-caption-strong text-muted-foreground'>{title}</figcaption>
      <svg
        role='img'
        aria-label={`${t('ops.truck.label')}: ${title}`}
        viewBox={`0 0 ${width} ${height}`}
        width={width}
        height={height}
        className='h-auto max-w-full'
      >
        <rect
          x={0.5}
          y={(height - cabH) / 2 + 0.5}
          width={CAB_W - 1}
          height={cabH - 1}
          rx={8}
          className='fill-secondary stroke-border'
        >
          <title>{t('ops.truck.cab')}</title>
        </rect>
        <rect
          x={CAB_W + STROKE / 2}
          y={STROKE / 2}
          width={cargoW - STROKE}
          height={cargoH - STROKE}
          rx={6}
          strokeWidth={STROKE}
          className='fill-none stroke-foreground'
        />
        {places.map((pallet, i) => {
          const row = Math.floor(i / cols);
          const col = i % cols;
          const x = CAB_W + STROKE / 2 + PAD + col * (slotW + GAP);
          const y = STROKE / 2 + PAD + row * (SLOT_H + GAP);
          const n = i + 1;
          if (!pallet) {
            return (
              <rect
                key={i}
                data-slot='truck-slot'
                data-state='pending'
                x={x + 0.5}
                y={y + 0.5}
                width={slotW - 1}
                height={SLOT_H - 1}
                rx={6}
                strokeDasharray='4 3'
                className='fill-none stroke-border'
              >
                <title>{t('ops.truck.slotEmpty', { n })}</title>
              </rect>
            );
          }
          const label = pallet.wrongOrder
            ? t('ops.truck.slotWrong', { n, stop: pallet.stop })
            : t('ops.truck.slot', { n, stop: pallet.stop });
          return (
            <g key={i} data-slot='truck-slot' data-state={pallet.wrongOrder ? 'wrong' : 'loaded'}>
              <title>{label}</title>
              <rect
                x={x + (pallet.wrongOrder ? 1 : 0)}
                y={y + (pallet.wrongOrder ? 1 : 0)}
                width={slotW - (pallet.wrongOrder ? 2 : 0)}
                height={SLOT_H - (pallet.wrongOrder ? 2 : 0)}
                rx={6}
                strokeWidth={pallet.wrongOrder ? 2 : 0}
                className={pallet.wrongOrder ? 'stroke-destructive' : undefined}
                style={{ fill: routeColorVar(pallet.stop) }}
              />
              <text
                x={x + slotW / 2}
                y={y + SLOT_H / 2}
                textAnchor='middle'
                dominantBaseline='central'
                className='fill-primary-foreground text-xs font-medium'
              >
                {pallet.stop}
              </text>
            </g>
          );
        })}
      </svg>
      {!hideLegend && (
        <ul className='type-caption flex flex-wrap gap-x-3 gap-y-1 text-muted-foreground'>
          <li className='flex items-center gap-1'>
            <span aria-hidden className='size-2.5 shrink-0 rounded-sm bg-route-1' />
            {t('ops.truck.legendStop')}
          </li>
          <li className='flex items-center gap-1'>
            <span aria-hidden className='size-2.5 shrink-0 rounded-sm bg-border' />
            {t('ops.truck.pending')}
          </li>
          <li className='flex items-center gap-1'>
            <span aria-hidden className='size-2.5 shrink-0 rounded-sm bg-destructive' />
            {t('ops.truck.wrongOrder')}
          </li>
        </ul>
      )}
    </figure>
  );
}
