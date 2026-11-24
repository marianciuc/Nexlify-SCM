import type {LucideIcon} from 'lucide-react';
import * as React from 'react';
import {useTranslation} from 'react-i18next';

import {cn} from '@/lib/utils';

import {getStatusMeta, type StatusCode, type StatusMachine, type StatusTone, TONE_ICON} from './status-meta';

/** Figma `StatusChip` (11:558): Tone (7) × Size (sm 20 px in tables, md 24 px in page headers). */
export type StatusChipSize = 'sm' | 'md';

const TONE_CLASS: Record<StatusTone, string> = {
    neutral: 'bg-status-neutral-bg text-status-neutral-fg border-status-neutral-border',
    info: 'bg-status-info-bg text-status-info-fg border-status-info-border',
    progress: 'bg-status-progress-bg text-status-progress-fg border-status-progress-border',
    warning: 'bg-status-warning-bg text-status-warning-fg border-status-warning-border',
    success: 'bg-status-success-bg text-status-success-fg border-status-success-border',
    danger: 'bg-status-danger-bg text-status-danger-fg border-status-danger-border',
    muted: 'bg-status-muted-bg text-status-muted-fg border-status-muted-border',
};

const SIZE_CLASS: Record<StatusChipSize, string> = {
    sm: 'h-5 gap-1 px-1.5 [&>svg]:size-3',
    md: 'h-6 gap-1.5 px-2 [&>svg]:size-3.5',
};

interface ToneChipProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    tone: StatusTone;
    /** Visible text — always rendered (colour is never the only signal). */
    label: React.ReactNode;
    /** Defaults to the tone icon from the Figma set. */
    icon?: LucideIcon;
    size?: StatusChipSize;
    machine?: never;
    status?: never;
}

interface MachineChipProps<M extends StatusMachine> extends Omit<React.ComponentProps<'span'>, 'children'> {
    machine: M;
    status: StatusCode<M>;
    /** Optional override of the registry label (e.g. a count suffix). */
    label?: React.ReactNode;
    size?: StatusChipSize;
    tone?: never;
    icon?: never;
}

export type StatusChipProps<M extends StatusMachine = StatusMachine> = ToneChipProps | MachineChipProps<M>;

/**
 * Status chip: tone + icon + text (vault 81 §3).
 *
 * - `<StatusChip machine="order" status="AWAITING_PAYMENT" />` — tone, icon and label from `status-meta.ts`.
 * - `<StatusChip tone="warning" label="Niski stan" />` — ad-hoc chip outside a state machine.
 */
export function StatusChip<M extends StatusMachine>(props: StatusChipProps<M>) {
    const {t} = useTranslation();
    const {size = 'sm', className, ...rest} = props;

    let tone: StatusTone;
    let Icon: LucideIcon;
    let label: React.ReactNode;
    let spanProps: React.ComponentProps<'span'>;

    if (props.machine !== undefined) {
        const {machine, status, label: override, ...other} = rest as MachineChipProps<M>;
        const meta = getStatusMeta(machine, status);
        tone = meta?.tone ?? 'neutral';
        Icon = meta?.icon ?? TONE_ICON.neutral;
        label = override ?? (meta ? t(meta.labelKey) : status);
        spanProps = other;
    } else {
        const {tone: tn, icon, label: text, ...other} = rest as ToneChipProps;
        tone = tn;
        Icon = icon ?? TONE_ICON[tn];
        label = text;
        spanProps = other;
    }

    return (
        <span
            data-slot="status-chip"
            data-tone={tone}
            className={cn(
                'inline-flex w-fit shrink-0 items-center whitespace-nowrap rounded-full border type-caption-strong [&>svg]:shrink-0',
                SIZE_CLASS[size],
                TONE_CLASS[tone],
                className
            )}
            {...spanProps}
        >
            <Icon aria-hidden="true" />
            <span>{label}</span>
        </span>
    );
}

StatusChip.displayName = 'StatusChip';
