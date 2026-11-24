/**
 * Legacy status badge API, kept so existing routes compile. Everything renders through `StatusChip`
 * and the single registry in `components/status/status-meta.ts` — new code should use those directly.
 */
import {STATUS_META, type StatusTone} from '@/components/status/status-meta';
import {StatusChip, type StatusChipSize} from '@/components/status/StatusChip';
import type {OrderStatus} from '@/types/scm-domain';

export type {StatusTone};

/** Accepts both plain `t` and the typed `useLocale().t` (method syntax → bivariant parameter). */
type Translate = {bivarianceHack(key: string): string}['bivarianceHack'];

export interface StatusBadgeProps {
    tone: StatusTone;
    label: string;
    className?: string;
    /** Compact spacing for use inside dense tables */
    size?: StatusChipSize;
}

/** @deprecated use `<StatusChip tone label />` or `<StatusChip machine status />`. */
export function StatusBadge({tone, label, className, size = 'md'}: StatusBadgeProps) {
    return <StatusChip tone={tone} label={label} size={size} className={className} />;
}

/** Map OrderStatus → tone + label key (label resolved by i18n). Derived from the status registry. */
export const ORDER_STATUS_META: Record<OrderStatus, {tone: StatusTone; labelKey: string}> = STATUS_META.order;

/** @deprecated use `<StatusChip machine="order" status={status} />`. */
export function OrderStatusBadge({status, t, size}: {status: OrderStatus; t: Translate; size?: StatusChipSize}) {
    return <StatusChip machine="order" status={status} label={t(ORDER_STATUS_META[status].labelKey)} size={size} />;
}

export const STOCK_STATUS_META = {
    IN_STOCK: {tone: 'success' as StatusTone, labelKey: 'buyer.catalog.stock.in'},
    LOW_STOCK: {tone: 'warning' as StatusTone, labelKey: 'buyer.catalog.stock.low'},
    OUT_OF_STOCK: {tone: 'danger' as StatusTone, labelKey: 'buyer.catalog.stock.out'},
};

export function StockStatusBadge({
    status,
    t,
    size,
}: {
    status: keyof typeof STOCK_STATUS_META;
    t: Translate;
    size?: StatusChipSize;
}) {
    const meta = STOCK_STATUS_META[status];
    return <StatusChip tone={meta.tone} label={t(meta.labelKey)} size={size} />;
}
