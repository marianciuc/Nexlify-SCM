import type {LucideIcon} from 'lucide-react';
import * as React from 'react';
import {useTranslation} from 'react-i18next';

import {cn} from '@/lib/utils';

import {
    getStatusMeta,
    type StatusCode,
    type StatusMachine,
    type StatusTone,
    swatchForm,
    TONE_ICON,
    TONE_SWATCH,
} from './status-meta';
import {SwatchTile} from './SwatchTile';

/** Figma `StatusChip` (11:558): Tone (7) × Size (sm 20 px in tables, md 24 px in page headers). */
export type StatusChipSize = 'sm' | 'md';

/** Swatch-led chip: no tinted plate — the tile carries tone + form, the label is set in the tone's ink. */
const TONE_CLASS: Record<StatusTone, string> = {
    neutral: 'text-status-neutral-fg',
    info: 'text-status-info-fg',
    progress: 'text-status-progress-fg',
    warning: 'text-status-warning-fg',
    success: 'text-status-success-fg',
    danger: 'text-status-danger-fg',
    muted: 'text-status-muted-fg',
};

const SIZE_CLASS: Record<StatusChipSize, string> = {
    sm: 'h-5 gap-1.5',
    md: 'h-6 gap-2',
};

/** Tile ≥ 12 px so the form (hatch / outline / struck) reads at 1x. */
const TILE_SIZE: Record<StatusChipSize, string> = {
    sm: 'size-3',
    md: 'size-3.5',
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
 * Status chip: enamel swatch tile + text (vault 81 §3). The tile is the primary carrier — its colour is the tone and
 * its FORM (solid / hatched / outline / struck) is the non-colour signal; the label follows in the tone's ink.
 * Only solid tiles keep a tiny contrast icon; on the other forms the pattern itself must read.
 *
 * - `<StatusChip machine="order" status="AWAITING_PAYMENT" />` — tone, icon and label from `status-meta.ts`.
 * - `<StatusChip tone="warning" label="Niski stan" />` — ad-hoc chip outside a state machine.
 */
export function StatusChip<M extends StatusMachine>(props: StatusChipProps<M>) {
    const {t} = useTranslation();
    const {size = 'sm', className, ...rest} = props;

    let tone: StatusTone;
    let code: string | undefined;
    let Icon: LucideIcon;
    let label: React.ReactNode;
    let spanProps: React.ComponentProps<'span'>;

    if (props.machine !== undefined) {
        const {machine, status, label: override, ...other} = rest as MachineChipProps<M>;
        const meta = getStatusMeta(machine, status);
        tone = meta?.tone ?? 'neutral';
        code = status;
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

    const form = swatchForm(tone, code);

    return (
        <span
            data-slot="status-chip"
            data-tone={tone}
            data-form={form}
            className={cn(
                'inline-flex w-fit shrink-0 items-center whitespace-nowrap bg-transparent type-caption font-medium',
                SIZE_CLASS[size],
                TONE_CLASS[tone],
                className
            )}
            {...spanProps}
        >
            <SwatchTile
                form={form}
                swatch={TONE_SWATCH[tone]}
                icon={form === 'solid' ? Icon : undefined}
                className={TILE_SIZE[size]}
            />
            <span className={form === 'struck' ? 'line-through decoration-1' : undefined}>{label}</span>
        </span>
    );
}

StatusChip.displayName = 'StatusChip';
